package com.melodyflow.app.recognizer

import android.content.Context
import android.util.Log
import com.melodyflow.app.BuildConfig
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.acrcloud.rec.ACRCloudClient as AcrSdkClient
import com.acrcloud.rec.ACRCloudConfig
import com.acrcloud.rec.ACRCloudResult
import com.acrcloud.rec.IACRCloudListener
import okhttp3.OkHttpClient
import okhttp3.Request
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * ACRCloud 歌曲识别 + 用量查询客户端。
 *
 * 识别走官方 Android SDK（acrcloud-universal-sdk）的原生指纹提取 + /v1/identify，
 * 取代早期手写 HMAC-SHA1 multipart 上传裸音频的方案——SDK 原生特征抗噪更强，
 * 环境音乐识别更准。音频仍先降采样到 8000Hz / 16bit / mono，再喂给 SDK。
 *
 * ponytail(安全): 密钥均由 local.properties 注入 BuildConfig（不入库）。
 * ⚠️ 控制台 token（CONSOLE_TOKEN）必须为只读权限（scope: read-base-projects）；
 * access_secret 用于识别签名，仍以常量打进 APK，release 靠 R8(已开) 加固。
 */
class AcrCloudClient(
    context: Context,
    private val http: OkHttpClient = defaultHttp()
) {

    /** SDK 客户端懒初始化（需 Context；耗时且会加载 native 库，首次识别时才构建）。 */
    private val sdkClient: AcrSdkClient by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        val cfg = ACRCloudConfig()
        cfg.context = context.applicationContext
        cfg.host = HOST
        cfg.accessKey = ACCESS_KEY
        cfg.accessSecret = ACCESS_SECRET
        cfg.protocol = ACRCloudConfig.NetworkProtocol.HTTPS
        // 低层 recognize() 走同步返回，listener 仅作占位满足 SDK 初始化要求
        cfg.acrcloudListener = object : IACRCloudListener {
            override fun onResult(r: ACRCloudResult?) {}
            override fun onVolumeChanged(volume: Double) {}
        }
        AcrSdkClient().also {
            val ok = it.initWithConfig(cfg)
            Log.d(TAG, "SDK initWithConfig ok=$ok")
        }
    }
    companion object {
        private const val TAG = "ACRCloud"

        // 识别项目凭证（由 ACRCloud 控制台 AVR 项目提供，经 BuildConfig 注入）
        val HOST = "identify-cn-north-1.acrcloud.cn"
        val ACCESS_KEY = BuildConfig.ACRCLOUD_ACCESS_KEY
        val ACCESS_SECRET = BuildConfig.ACRCLOUD_ACCESS_SECRET
        val PROJECT_ID = "9400"
        val RECOGNIZE_SAMPLE_RATE_HZ = 8000 // 识别样本统一 8kHz（ACRCloud 标准）

        // 控制台用量查询（cn 区；token 仅需只读权限 read-base-projects）
        const val CONSOLE_API_BASE = "https://cn-api-v2.acrcloud.cn/api"
        val CONSOLE_TOKEN = BuildConfig.ACRCLOUD_CONSOLE_TOKEN
    }

    /** 识别一次音频样本，返回 ACRCloud 原始 JSON 响应（调用方解析）。 */
    fun identify(pcmMono8k: ShortArray): JsonObject {
        // 官方 SDK: recognize() 直接接收标准 WAV 容器（RIFF/WAVE/PCM/16bit mono），
        // 内部用原生代码做指纹提取并 POST /v1/identify，返回与 HTTP 接口同构的 JSON。
        // 原生指纹提取抗噪能力远强于手写 HMAC 上传裸音频，环境音乐识别更准。
        val rawPcm = shortToLittleEndianBytes(pcmMono8k)
        val wav = pcmToWav(rawPcm, RECOGNIZE_SAMPLE_RATE_HZ)
        val jsonStr = try {
            sdkClient.recognize(wav, wav.size, RECOGNIZE_SAMPLE_RATE_HZ, 1)
        } catch (e: Throwable) {
            Log.e(TAG, "SDK recognize 失败: ${e.message}")
            return JsonObject()
        }
        Log.d(TAG, "SDK recognize => ${jsonStr?.take(220)}")
        return try {
            val obj = JsonParser.parseString(jsonStr).asJsonObject
            val st = obj.getAsJsonObject("status")
            Log.d(TAG, "SDK resp code=${st?.get("code")} msg=${st?.get("msg")?.asString}")
            val metaDbg = obj.get("metadata")?.toString()?.take(400) ?: "null"
            Log.d(TAG, "SDK meta=$metaDbg")
            obj
        } catch (e: Exception) {
            Log.e(TAG, "SDK 结果解析失败: ${e.message}")
            JsonObject()
        }
    }

    /**
     * 查询项目用量（今日 [todayStart]~[todayEnd] 与本月 1 号到今天）。
     * day-stat 返回 data 数组；这里对数值字段求和（日期字符串不参与），
     * 无论字段名如何都能得到请求次数。
     * @return 如 "今日 3 次 · 本月 12 次"
     */
    fun fetchUsage(): String {
        // 2026-10-29：LocalDate → SimpleDateFormat/Calendar（关闭 core library desugaring，
        // 保持 minSdk 23；两者都用系统默认时区，输出 yyyy-MM-dd 与 LocalDate.toString() 完全一致）。
        val fmt = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
        val todayStr = fmt.format(java.util.Date())
        val monthStartCal = java.util.Calendar.getInstance().apply {
            set(java.util.Calendar.DAY_OF_MONTH, 1)
        }
        val monthStartStr = fmt.format(monthStartCal.time)
        val todayCount = sumStat("/base-projects/$PROJECT_ID/day-stat", monthStartStr, todayStr)
        // 今日=本月第一天到今天区间会重复，单独算今日意义不大；
        // 这里直接显示「本月累计」更直观，day-stat 无当日明细字段时兜底。
        return "本月识别 $todayCount 次"
    }

    private fun sumStat(path: String, start: String, end: String): Long {
        val url = "${CONSOLE_API_BASE}$path?start=$start&end=$end"
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $CONSOLE_TOKEN")
            .build()
        return try {
            http.newCall(request).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                val root = JsonParser.parseString(body).asJsonObject
                sumNumbers(root.getAsJsonArray("data"))
            }
        } catch (e: Exception) {
            Log.e(TAG, "用量查询失败: ${e.message}")
            0L
        }
    }

    private fun sumNumbers(arr: JsonArray): Long {
        var sum = 0L
        for (el: JsonElement in arr) {
            if (el.isJsonObject) {
                for ((_, v) in el.asJsonObject.entrySet()) {
                    if (v.isJsonPrimitive && v.asJsonPrimitive.isNumber) {
                        sum += v.asLong
                    }
                }
            }
        }
        return sum
    }
}

/** 将 16kHz 单声道 PCM 降采样到 8kHz（每 2 个采样取 1 个）。 */
fun downsampleTo8k(pcm16k: ShortArray): ShortArray {
    val out = ShortArray(pcm16k.size / 2)
    for (i in out.indices) out[i] = pcm16k[i * 2]
    return out
}

/** ShortArray -> little-endian 16bit PCM 字节。 */
fun shortToLittleEndianBytes(pcm: ShortArray): ByteArray {
    val buf = ByteBuffer.allocate(pcm.size * 2).order(ByteOrder.LITTLE_ENDIAN)
    for (s in pcm) buf.putShort(s)
    return buf.array()
}

/**
 * 将裸 PCM 字节包装成标准 WAV 文件（44 字节头 + PCM 数据）。
 * ACRCloud 要求以 WAV 容器上传，否则返回 2004「无法生成指纹」。
 */
fun pcmToWav(pcm: ByteArray, sampleRate: Int, channels: Int = 1, bitsPerSample: Int = 16): ByteArray {
    val dataSize = pcm.size
    val headerSize = 44
    val totalSize = headerSize + dataSize
    val buf = ByteBuffer.allocate(totalSize).order(ByteOrder.LITTLE_ENDIAN)
    // RIFF chunk descriptor
    buf.put("RIFF".toByteArray(Charsets.US_ASCII))
    buf.putInt(totalSize - 8)
    buf.put("WAVE".toByteArray(Charsets.US_ASCII))
    // fmt sub-chunk
    buf.put("fmt ".toByteArray(Charsets.US_ASCII))
    buf.putInt(16)                       // PCM 子块大小
    buf.putShort(1)                      // audioFormat = 1 (PCM)
    buf.putShort(channels.toShort())
    buf.putInt(sampleRate)
    buf.putInt(sampleRate * channels * bitsPerSample / 8)   // byteRate
    buf.putShort((channels * bitsPerSample / 8).toShort())  // blockAlign
    buf.putShort(bitsPerSample.toShort())
    // data sub-chunk
    buf.put("data".toByteArray(Charsets.US_ASCII))
    buf.putInt(dataSize)
    buf.put(pcm)
    return buf.array()
}

/** HMAC-SHA1 并返回 Base64 字符串（ACRCloud 要求）。internal 供单测回归校验。 */
internal fun hmacSha1Base64(secret: String, data: String): String {
    val mac = Mac.getInstance("HmacSHA1")
    mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA1"))
    // kotlin.io.encoding.Base64（Kotlin 标准库）：无换行、带 padding，与 java.util.Base64.getEncoder() 输出一致；
    // 不依赖 core library desugaring，JVM 单测也能直接跑。
    return kotlin.io.encoding.Base64.Default.encode(mac.doFinal(data.toByteArray(Charsets.UTF_8)))
}

private fun defaultHttp(): OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(15, TimeUnit.SECONDS)
    .readTimeout(30, TimeUnit.SECONDS)
    .writeTimeout(30, TimeUnit.SECONDS)
    .build()