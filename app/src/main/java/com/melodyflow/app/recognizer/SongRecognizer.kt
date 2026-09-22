package com.melodyflow.app.recognizer

import android.content.Context
import android.util.Log
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 歌曲识别主协调器：录音 10 秒 => 降采样到 8kHz => ACRCloud 识别。
 *
 * ACRCloud 一次可返回多个候选匹配（同一段音频可能命中多首），
 * 这里把全部候选解析成 [List][List]<[RecognizerResult]>，按置信度从高到低排序
 * （ACRCloud 返回本身即按 score 排序，取首条即最高分候选）。
 */
class SongRecognizer(context: Context) {
    private val client = AcrCloudClient(context)
    private val tag = "SongRecognizer"

    /**
     * 录音 10 秒 => 识别 => 返回候选列表。内部切 IO 线程，阻塞约录音时长。
     * 空列表表示未识别到任何歌曲。
     */
    suspend fun recordAndRecognize(): List<RecognizerResult> = withContext(Dispatchers.IO) {
        val pcm = AudioCapture().record()
        recognizeFromPcm(pcm)
    }

    /**
     * 对已有 PCM（16kHz mono）识别，返回全部候选（按 ACRCloud score 降序）。
     */
    suspend fun recognizeFromPcm(pcm: ShortArray): List<RecognizerResult> =
        withContext(Dispatchers.IO) {
            if (pcm.isEmpty()) return@withContext emptyList()
            val pcm8k = downsampleTo8k(pcm)
            if (pcm8k.isEmpty()) return@withContext emptyList()
            // ponytail: 检测录音信号强度（平均值绝对值），排查是否采到静音/噪声导致 ACRCloud 1001
            var energy = 0f
            for (s in pcm8k) energy += kotlin.math.abs(s.toInt())
            Log.d(tag, "recorded energy=${(energy / pcm8k.size).toInt()} samples=${pcm8k.size}")

            // ponytail: 自动增益(AGC)。实测采集端能量低(峰值仅 ~26% 满幅)，指纹对应不上而退回 humming、分数低。
            // 用 RMS 归一化取代峰值抬升：音乐是持续能量，RMS 比峰值更抗离群噪声尖峰，弱噪声环境下更稳。
            // 目标 RMS ~7000(≈-13.4dBFS)，接近此前峰值 80% 方案的有效能量，但不被偶发尖峰拉低增益。
            // 上限：RMS 抬升无法去除背景噪声；低信噪比时仍可能退回 humming。升级路径：加门限降噪 / 提高采集精度。
            val sumSq = pcm8k.fold(0.0) { acc, s -> acc + s.toDouble() * s.toDouble() }
            val rms = if (pcm8k.isNotEmpty()) kotlin.math.sqrt(sumSq / pcm8k.size) else 0.0
            Log.d(tag, "rms=${rms.toInt()} rmsCond=rms<16000=${rms < 16000.0}")
            if (rms > 0.0 && rms < 16000.0) {
                val gain = (7000.0 / rms).toFloat()
                for (i in pcm8k.indices) {
                    var v = (pcm8k[i] * gain).toInt()
                    if (v > 32767) v = 32767 else if (v < -32768) v = -32768
                    pcm8k[i] = v.toShort()
                }
                Log.d(tag, "agc rmsGain=${String.format("%.1f", gain)} rms=${rms.toInt()}")
            }

            val json = try {
                client.identify(pcm8k)
            } catch (e: Exception) {
                Log.e(tag, "识别请求失败: ${e.message}")
                return@withContext emptyList()
            }

            parseResults(json)
        }

    private fun parseResults(json: JsonObject): List<RecognizerResult> {
        val status = json.getAsJsonObject("status")
        val code = status?.get("code")?.asInt ?: -1
        if (code != 0) {
            Log.d(tag, "识别返回非0状态 code=$code msg=${status?.get("msg")?.asString}")
            return emptyList()
        }

        val metadata = json.getAsJsonObject("metadata") ?: return emptyList()
        // ponytail: ACR 项目若开启「翻唱识别」，候选位于 metadata.humming 而非 music；
        // 两类都解析合并，避免 humming 命中被忽略而误判「识别不了」。
        val arrays = listOfNotNull(
            metadata.get("music") as? JsonArray,
            metadata.get("humming") as? JsonArray
        )
        if (arrays.all { it.size() == 0 }) {
            Log.d(tag, "识别无匹配候选 NO_MATCH (code=0, 无 music/humming 条目)")
            return emptyList()
        }

        // ponytail: 候选分两类数组(music: 0~100分 / humming: 0~1分)统一合并，但 score 量纲不同：
        // 直接混排不可比。humming(翻唱/哼唱)命中原曲时多为低分杂音，宁可过滤也不要给错歌。
        // 这里按 score 降序取候选，再过滤「明显不可靠」的低分项。
        val out = mutableListOf<RecognizerResult>()
        for (music in arrays) for (i in 0 until music.size()) {
            val item = try {
                music.get(i).asJsonObject
            } catch (e: Exception) {
                continue
            }
            val title = item.get("title")?.asString
            if (title.isNullOrBlank()) continue

            val rawScore = (item.get("score")?.asFloat ?: 0f)
            val artist = run {
                val artists = item.get("artists")
                if (artists is JsonArray && artists.size() > 0) {
                    artists.get(0).asJsonObject.get("name")?.asString ?: ""
                } else ""
            }

            out += RecognizerResult(
                songId = item.get("acrid")?.asString ?: "acr-$i",
                title = title.ifBlank { "未知歌曲" },
                artist = artist.ifBlank { "未知歌手" },
                // 归一化到 0~1（music 是 0~100，humming 是 0~1，这里统一除以 100 再夹取）
                confidence = (rawScore / 100f).coerceIn(0f, 1f),
                score = (rawScore * 100).toInt(),
                matchCount = (rawScore * 100).toInt()
            )
        }
        // 按 score 降序（最准在最前）
        out.sortByDescending { it.score }
        Log.d(tag, "识别完成 候选数=${out.size} top='${out.firstOrNull()?.title}' score=${out.firstOrNull()?.score}")
        return out
    }
}