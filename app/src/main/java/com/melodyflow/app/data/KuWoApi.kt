package com.melodyflow.app.data

import com.melodyflow.app.model.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder

/**
 * 酷我音乐 API — Android 直连实现（2026-09-21 青听逆向接入）。
 *
 * 逆向依据：「青听音乐逆向还原报告」§1 酷我（小窝源）——curl 实机验证全部通过：
 *  - 搜索 `http://search.kuwo.cn/r.s`（client=kt，字段 abslist[]/SONGNAME/ARTIST/DURATION/MUSICRID）
 *  - 播放地址 `http://antiserver.kuwo.cn/anti.s?type=convert_url&rid=<rid>&format=mp3&response=url`
 *    （返回 CDN 直链，如 kw-bj.kuwo.cn/....mp3，无需签名）
 *  - 歌词 `https://wapi.kuwo.cn/openapi/v1/www/lyric/getlyric?musicId=<rid>&httpsStatus=1`
 *    （返回 {data.lrclist[]}，每项 {time, lineLyric}，完整 LRC 由上层组装）
 *
 * 天花板：antiserver 的 format 仅控制容器类型，不保证无损；真无损需 VIP 态并走 music.pay
 * 鉴权接口（未实现）。kuwo 无需签名，可用性完全取决于官方接口稳定性。
 */
object KuWoApi {
    private const val TAG = "KuWoApi"
    private const val SEARCH_HOST = "http://search.kuwo.cn/r.s"
    private const val PLAY_HOST = "http://antiserver.kuwo.cn/anti.s"
    private const val LYRIC_HOST = "https://wapi.kuwo.cn/openapi/v1/www/lyric/getlyric"
    private const val UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36"

    /** 酷我音质档（供播放器切换/跨源对比展示；播放侧 antiserver 以容器区分） */
    enum class Quality(val level: String, val label: String, val format: String) {
        STANDARD("standard", "标准", "mp3"),
        LOSSLESS("lossless", "无损FLAC", "flac"),
    }

    private val gson = com.google.gson.Gson()

    private fun headers(builder: Request.Builder): Request.Builder =
        builder.header("User-Agent", UA)

    /** 搜索歌曲。返回原始响应。 */
    suspend fun search(client: OkHttpClient, keyword: String, page: Int = 0, num: Int = 30): String {
        return withContext(Dispatchers.IO) {
            try {
                val enc = URLEncoder.encode(keyword, "UTF-8")
                val url = "$SEARCH_HOST?client=kt&all=$enc&pn=$page&rn=$num&uid=794762570" +
                    "&ver=kwplayer_ar_9.2.2.1&vipver=1&show_copyright_off=1&newver=1&ft=music" +
                    "&cluster=0&strategy=2012&encoding=utf8&rformat=json&vermerge=1&mobi=1&issubtitle=1"
                val req = headers(Request.Builder().url(url)).build()
                client.newCall(req).execute().use { resp ->
                    val b = resp.body?.string() ?: "{}"
                    android.util.Log.i(TAG, "search '$keyword' -> code=${resp.code}, len=${b.length}")
                    b
                }
            } catch (e: Exception) {
                android.util.Log.e(TAG, "search failed: ${e.message}")
                "{}"
            }
        }
    }

    /** 解析搜索响应（abslist[]），id=MUSICRID（含 MUSIC_ 前缀的原始 rid）。 */
    fun parseSearchResult(raw: String): List<Song> {
        return try {
            val json = gson.fromJson(raw.trimStart('\uFEFF', '\uFFFD', ' '), com.google.gson.JsonObject::class.java)
                ?: return emptyList()
            val list = json.getAsJsonArray("abslist") ?: return emptyList()
            list.mapNotNull { element ->
                try {
                    val s = element.asJsonObject
                    val rid = s.get("MUSICRID")?.asString ?: return@mapNotNull null
                    // kuwo 的MUSICRID 常带 MUSIC_ 前缀（如 MUSIC_228908），antiserver 需纯数字
                    val playRid = rid.removePrefix("MUSIC_")
                    if (playRid.isBlank()) return@mapNotNull null
                    val name = s.get("SONGNAME")?.asString ?: ""
                    if (name.isBlank()) return@mapNotNull null
                    val artist = s.get("ARTIST")?.asString ?: ""
                    val album = s.get("ALBUM")?.asString ?: ""
                    val durationSec = s.get("DURATION")?.asLong ?: 0L
                    // 封面：ARTISTPIC 常为空。优先用 web_albumpic_short（形如 `120/s3s94/93/xxx.jpg`）拼专辑封面，
                    // 规避旧 `albumcover/500/$aid` 已 404 挂掉的路径；再回退艺人封面 short；最后才用 ALBUMID 拼。
                    var pic = s.get("web_albumpic_short")?.asString
                        ?.let { "https://img1.kuwo.cn/star/albumcover/$it" } ?: ""
                    if (pic.isBlank()) {
                        s.get("web_artistpic_short")?.asString?.let { ap ->
                            pic = "https://img1.kuwo.cn/star/albumcover/$ap"
                        }
                    }
                    if (pic.isBlank()) {
                        s.get("ALBUMID")?.asLong?.let { aid ->
                            pic = "https://img1.kuwo.cn/star/albumcover/500/$aid.jpg"
                        }
                    }
                    Song(
                        id = playRid,
                        name = name,
                        artist = artist.ifBlank { "未知歌手" },
                        album = album,
                        pic = pic,
                        duration = durationSec * 1000L,
                        source = "kuwo"
                    )
                } catch (_: Exception) { null }
            }
        } catch (e: Exception) {
            android.util.Log.w(TAG, "parseSearchResult failed: ${e.message}")
            emptyList()
        }
    }

    /** 取播放地址（antiserver convert_url 返回 CDN 直链）。失败返回 null。 */
    suspend fun getPlayUrl(client: OkHttpClient, rid: String, quality: Quality = Quality.STANDARD): String? {
        if (rid.isBlank()) return null
        return withContext(Dispatchers.IO) {
            try {
                // kuwo CDN 对 mp3/flac 容器均已验证可播；flac 对不支持解码的老设备可能有兼容问题，
                // 默认走 mp3 稳；Stage 2 音质切换时用户显式选无损才用 flac。
                val url = "$PLAY_HOST?type=convert_url&rid=$rid&format=${quality.format}" +
                    "&response=url&t=60000&br=${if (quality == Quality.LOSSLESS) "flac" else "128kmp3"}"
                val req = headers(Request.Builder().url(url))
                    .header("Referer", "http://www.kuwo.cn/")
                    .build()
                client.newCall(req).execute().use { resp ->
                    val body = resp.body?.string()?.trim() ?: return@withContext null
                    if (body.startsWith("http") && resp.isSuccessful) {
                        android.util.Log.i(TAG, "KuWo play url for $rid: ${body.take(60)}")
                        body
                    } else {
                        android.util.Log.w(TAG, "KuWo play url not http for $rid: ${body.take(40)}")
                        null
                    }
                }
            } catch (e: Exception) {
                android.util.Log.w(TAG, "getPlayUrl failed for $rid: ${e.message}")
                null
            }
        }
    }

    /** 取歌词（wapi 返回 lrclist[]），组装成 LRC 文本。失败/无词返回 null。 */
    suspend fun getLyric(client: OkHttpClient, rid: String): String? {
        if (rid.isBlank()) return null
        return withContext(Dispatchers.IO) {
            try {
                val url = "$LYRIC_HOST?musicId=$rid&httpsStatus=1"
                val req = headers(Request.Builder().url(url)).build()
                val body = client.newCall(req).execute().use { it.body?.string() } ?: return@withContext null
                val json = gson.fromJson(body, com.google.gson.JsonObject::class.java) ?: return@withContext null
                if (json.get("code")?.asInt != 200) return@withContext null
                val lrclist = json.getAsJsonObject("data")?.getAsJsonArray("lrclist") ?: return@withContext null
                if (lrclist.size() == 0) return@withContext null
                val sb = StringBuilder()
                for (e in lrclist) {
                    val line = e.asJsonObject
                    val time = line.get("time")?.asString ?: continue
                    val text = line.get("lineLyric")?.asString ?: ""
                    if (text.isBlank()) continue
                    sb.append(timeToLrcTimestamp(time)).append(text).append('\n')
                }
                if (sb.isEmpty()) return@withContext null
                android.util.Log.i(TAG, "KuWo lyric for $rid -> ${sb.length} chars")
                sb.toString()
            } catch (e: Exception) {
                android.util.Log.w(TAG, "getLyric failed for $rid: ${e.message}")
                null
            }
        }
    }

    /** kuwo time 为秒字符串（如 "2.25"），转 LRC [mm:ss.xx]。internal 供单测覆盖。 */
    internal fun timeToLrcTimestamp(secStr: String): String {
        val sec = secStr.toDoubleOrNull() ?: return ""
        val totalMs = (sec * 1000).toLong()
        val m = totalMs / 60000
        val s = (totalMs % 60000) / 1000
        val ms = totalMs % 1000 / 10
        return String.format("[%02d:%02d.%02d]", m, s, ms)
    }
}