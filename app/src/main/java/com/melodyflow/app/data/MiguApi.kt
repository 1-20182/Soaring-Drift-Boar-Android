package com.melodyflow.app.data

import com.melodyflow.app.model.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.security.MessageDigest

/**
 * 咪咕音乐 API — jadeite 直连实现（2026-09-21 青听逆向接入）。
 *
 * 逆向依据：「青听音乐逆向还原报告」§5 咪咕（小粉源）：
 *  - 签名 `createMgSignature`：SECRET = "6cdc...963" + "B7AA0D21511ED807EE5846EC87D20"，
 *    sign = MD5(text + SECRET + timestamp_ms)，text 为**未** URL 编码的原始关键词。
 *  - 搜索 `GET https://jadeite.migu.cn/music_search/v3/search/searchAll`，
 *    header 必带 uiVersion/deviceId/timestamp/sign/channel，成功码 code=="000000"。
 *  - 结果在 `songResultData.resultList[]`（数组含子数组，取带 copyrightId 的元素）。
 *  - 歌词 lyricUrl 字段直接指向 LRC 文本（https://tyqk.migu.cn/...）。
 *
 * 真机实测（2026-09-21）：搜索带签名返回 code=000000 真实咪咕结果；播放地址无公开直连接口
 * （青听也是走它家聚合后端 qt.haitangw.net 下发，本项目不依赖外部私有服务器），故 getSongUrl
 * 不做——咪咕曲播放交 getOtherSource 跨源到网易云同名，或 meting 兜底。
 *
 * 天花板：签名 SECRET 固定，咪咕若轮换密钥则全部失效（升级路径：抓包更新常量）。
 */
object MiguApi {
    private const val TAG = "MiguApi"
    private const val SEARCH_HOST = "https://jadeite.migu.cn/music_search/v3/search/searchAll"
    private const val DEVICE_ID = "963B7AA0D21511ED807EE5846EC87D20"
    private const val DEVICE_TAIL = "B7AA0D21511ED807EE5846EC87D20" // deviceId 尾 20 位，内嵌进 SECRET
    private const val SECRET_FIXED = "6cdc72a439cef99a3418d2a78aa28c73yyapp2d16148780a1dcc7408e06336b98cfd50963"
    private val SECRET = SECRET_FIXED + DEVICE_TAIL
    private const val UA =
        "Mozilla/5.0 (Linux; U; Android 11.0.0; zh-cn; MI 11) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/66.0.3359.220 Mobile Safari/537.36"

    private val gson = com.google.gson.Gson()

    private fun md5(input: String): String {
        val md = MessageDigest.getInstance("MD5")
        val bytes = md.digest(input.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun searchUrl(keyword: String, page: Int = 0, pageSize: Int = 30): String {
        val sw = java.net.URLEncoder.encode(
            "{\"song\":1,\"album\":0,\"singer\":0,\"tagSong\":1,\"mvSong\":0,\"bestShow\":1,\"songlist\":0,\"lyricSong\":0}",
            "UTF-8"
        )
        return "$SEARCH_HOST?isCorrect=0&isCopyright=1&searchSwitch=$sw&pageSize=$pageSize" +
            "&text=${URLEncoder.encode(keyword, "UTF-8")}&pageNo=$page&sort=0&sid=USS"
    }

    /** 搜索歌曲。返回原始响应（sign 头已按逆向算法生成）。 */
    suspend fun search(client: OkHttpClient, keyword: String, page: Int = 0, pageSize: Int = 30): String {
        return withContext(Dispatchers.IO) {
            try {
                val ts = System.currentTimeMillis()
                val sign = md5("$keyword$SECRET$ts")
                val req = Request.Builder()
                    .url(searchUrl(keyword, page, pageSize))
                    .header("User-Agent", UA)
                    .header("uiVersion", "A_music_3.6.1")
                    .header("deviceId", DEVICE_ID)
                    .header("timestamp", ts.toString())
                    .header("sign", sign)
                    .header("channel", "0146921")
                    .build()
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

    /** 解析咪咕搜索响应：songResultData.resultList 为嵌套数组，取含 copyrightId 的对象。 */
    fun parseSearchResult(raw: String): List<Song> {
        return try {
            val json = gson.fromJson(raw.trimStart('\uFEFF', '\uFFFD', ' '), com.google.gson.JsonObject::class.java)
                ?: return emptyList()
            if (json.get("code")?.asString != "000000") {
                android.util.Log.w(TAG, "migu code=${json.get("code")?.asString}")
                return emptyList()
            }
            val sr = json.getAsJsonObject("songResultData") ?: return emptyList()
            val resultList = sr.getAsJsonArray("resultList") ?: return emptyList()
            // resultList 每项可能是对象或子数组（[obj,...]）
            val items = mutableListOf<com.google.gson.JsonObject>()
            for (e in resultList) {
                when {
                    e.isJsonObject -> items.add(e.asJsonObject)
                    e.isJsonArray -> e.asJsonArray.forEach { if (it.isJsonObject) items.add(it.asJsonObject) }
                }
            }
            val songs = mutableListOf<Song>()
            for (s in items) {
                try {
                    val contentId = s.get("contentId")?.asString ?: continue
                    if (s.get("copyrightId")?.asString.isNullOrBlank()) continue
                    val name = s.get("songName")?.asString
                        ?: s.get("name")?.asString ?: continue
                    if (name.isBlank()) continue
                    val artist = s.get("singerName")?.asString
                        ?: (s.getAsJsonArray("singerList")?.firstOrNull()?.asJsonObject?.get("name")?.asString)
                        ?: ""
                    val album = s.get("album")?.asString ?: s.get("albumName")?.asString ?: ""
                    val lrc = s.get("lyricUrl")?.asString ?: ""
                    val pic = s.get("albumImgs")?.asJsonObject?.let { img ->
                        val e = img.get("P4")?.asString ?: img.get("P3")?.asString ?: img.get("P2")?.asString
                        e?.let { if (it.startsWith("//")) "https:$it" else if (it.startsWith("http://")) it.replace("http://", "https://") else it }
                    } ?: s.get("albumImage")?.asString
                        // ponytail: jadeite 大量条目只有 `img` 字段（d.musicapp.migu.cn/...webp），
                        // 原实现不读它 → 咪咕封面全占位。兜底转到 img。
                        ?: s.get("img")?.asString ?: ""
                    songs.add(
                        Song(
                            id = contentId,
                            name = name,
                            artist = artist.ifBlank { "未知歌手" },
                            album = album,
                            pic = pic,
                            lrc = lrc,
                            source = "migu"
                        )
                    )
                } catch (_: Exception) {}
            }
            android.util.Log.i(TAG, "parsed ${songs.size} songs")
            songs
        } catch (e: Exception) {
            android.util.Log.w(TAG, "parseSearchResult failed: ${e.message}")
            emptyList()
        }
    }

    /** 取咪咕 LRC 歌词：搜索时 lyricUrl 字段直接指向 LRC 文本。失败/无词返回 null。 */
    suspend fun getLyric(client: OkHttpClient, lyricUrl: String): String? {
        if (lyricUrl.isBlank()) return null
        return withContext(Dispatchers.IO) {
            try {
                val req = Request.Builder()
                    .url(lyricUrl.replace("http://", "https://"))
                    .header("User-Agent", UA)
                    .build()
                client.newCall(req).execute().use { it.body?.string() }
            } catch (e: Exception) {
                android.util.Log.w(TAG, "getLyric failed: ${e.message}")
                null
            }
        }
    }
}