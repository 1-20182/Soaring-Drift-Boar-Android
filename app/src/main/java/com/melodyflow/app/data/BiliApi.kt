package com.melodyflow.app.data

import com.melodyflow.app.model.Song
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder

/**
 * G5: B站音频源 API——移植 Listen1 bilibili.js 核心逻辑。
 *
 * - 搜索：B站视频搜索接口，把视频当「音乐」收录（翻唱/同人/纯音乐/现场）
 * - 播放：playurl DASH 音频流（fnval=16），取码率最高的 audio 轨
 *
 * 已知限制（如实记录）：
 * - 无登录 Cookie 时高频请求可能触发 -412 风控，此时返回 null 由上层跨源兜底
 * - 需要正确 Referer/UA，否则 playurl 拒绝
 */
object BiliApi {

    private const val TAG = "BiliApi"
    private val gson = com.google.gson.Gson()

    private fun jsonHeaders(builder: Request.Builder): Request.Builder =
        builder
            .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36")
            .header("Referer", "https://www.bilibili.com/")
            .header("Accept", "application/json, text/javascript, */*; q=0.01")
            .header("Accept-Language", "zh-CN,zh;q=0.9")

    /** 搜索视频（当作音乐条目）。返回 Song 列表，id=bvid、source=bilibili。 */
    suspend fun search(client: OkHttpClient, keyword: String, limit: Int = 30): List<Song> {
        if (keyword.isBlank()) return emptyList()
        return try {
            val url = "https://api.bilibili.com/x/web-interface/search/type?search_type=video&keyword=" +
                URLEncoder.encode(keyword, "UTF-8")
            val req = jsonHeaders(Request.Builder().url(url)).build()
            val body = client.newCall(req).execute().use { it.body?.string() } ?: return emptyList()
            parseSearchResult(body, limit)
        } catch (e: Exception) {
            android.util.Log.w(TAG, "search failed: ${e.message}")
            emptyList()
        }
    }

    /** 解析搜索响应 JSON：data.result[] -> Song（id=bvid）。 */
    fun parseSearchResult(raw: String, limit: Int = 30): List<Song> {
        return try {
            val json = gson.fromJson(raw, com.google.gson.JsonObject::class.java) ?: return emptyList()
            val data = json.getAsJsonObject("data") ?: return emptyList()
            val result = data.getAsJsonArray("result") ?: return emptyList()
            val songs = mutableListOf<Song>()
            for (e in result) {
                if (songs.size >= limit) break
                val obj = e.asJsonObject
                val bvid = obj.get("bvid")?.asString ?: continue
                // 标题含 <em class="keyword"> 高亮标签，剥离后作为歌名
                val title = (obj.get("title")?.asString ?: "")
                    .replace(Regex("<[^>]+>"), "")
                    .trim()
                if (title.isBlank()) continue
                val author = obj.get("author")?.asString ?: ""
                val pic = obj.get("pic")?.asString?.let { if (it.startsWith("//")) "https:$it" else it } ?: ""
                songs.add(
                    Song(
                        id = bvid,
                        name = title,
                        artist = if (author.isBlank()) "B站UP主" else author,
                        album = "B站音乐",
                        pic = pic,
                        source = "bilibili"
                    )
                )
            }
            songs
        } catch (e: Exception) {
            android.util.Log.w(TAG, "parseSearchResult failed: ${e.message}")
            emptyList()
        }
    }

    /** 取 DASH 音频流 URL（码率最高的一轨）。失败/风控返回 null。 */
    suspend fun getPlayUrl(client: OkHttpClient, bvid: String): String? {
        if (bvid.isBlank()) return null
        return try {
            // G5 修复: B站 playurl 必须带 cid——先经 view 接口取 cid（分P视频取第 1 P），
            // 直接调 playurl 不带 cid 会返回 -400 "请求错误"（此前真机实测）。
            val cid = fetchCid(client, bvid) ?: return null
            val url = "https://api.bilibili.com/x/player/playurl?fnval=16&bvid=$bvid&cid=$cid"
            val req = jsonHeaders(Request.Builder().url(url)).build()
            val body = client.newCall(req).execute().use { it.body?.string() } ?: return null
            val json = gson.fromJson(body, com.google.gson.JsonObject::class.java) ?: return null
            // code != 0（如 -412 风控）返回 null
            if (json.get("code")?.asInt != 0) {
                android.util.Log.w(TAG, "playurl code=${json.get("code")?.asInt} for $bvid")
                return null
            }
            val data = json.getAsJsonObject("data") ?: return null
            val dash = data.getAsJsonObject("dash") ?: return null
            val audio = dash.getAsJsonArray("audio") ?: return null
            // 选码率最高的一轨
            var best: String? = null
            var bestBandwidth = -1
            for (e in audio) {
                val obj = e.asJsonObject
                val bw = obj.get("bandwidth")?.asInt ?: 0
                val baseUrl = obj.get("baseUrl")?.asString ?: obj.get("base_url")?.asString
                if (baseUrl != null && bw > bestBandwidth) {
                    bestBandwidth = bw
                    best = baseUrl
                }
            }
            best
        } catch (e: Exception) {
            android.util.Log.w(TAG, "getPlayUrl failed: ${e.message}")
            null
        }
    }

    /** 经 x/web-interface/view 取视频 cid（分P取第一P）。失败/风控返回 null。 */
    private suspend fun fetchCid(client: OkHttpClient, bvid: String): Long? {
        return try {
            val url = "https://api.bilibili.com/x/web-interface/view?bvid=$bvid"
            val req = jsonHeaders(Request.Builder().url(url)).build()
            val body = client.newCall(req).execute().use { it.body?.string() } ?: return null
            val json = gson.fromJson(body, com.google.gson.JsonObject::class.java) ?: return null
            if (json.get("code")?.asInt != 0) {
                android.util.Log.w(TAG, "view code=${json.get("code")?.asInt} for $bvid")
                return null
            }
            val data = json.getAsJsonObject("data") ?: return null
            // 顶层 cid 即第一 P；pages[].cid 兜底
            data.get("cid")?.asLong
                ?: (data.getAsJsonArray("pages")?.firstOrNull()?.asJsonObject?.get("cid")?.asLong)
        } catch (e: Exception) {
            android.util.Log.w(TAG, "fetchCid failed: ${e.message}")
            null
        }
    }
}
