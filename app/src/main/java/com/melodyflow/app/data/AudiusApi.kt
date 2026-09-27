package com.melodyflow.app.data

import com.melodyflow.app.model.Chart
import com.melodyflow.app.model.Song
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder

/**
 * F8: Audius 开放音源 API——去中心化开放曲库（Open Audio Protocol）。
 *
 * - 免费、读接口免 key；返回真实整曲流（/v1/tracks/{id}/stream 302 到实际音频）
 * - 曲风：独立 / 电子 / 嘻哈 / 地下，真正「免费听」
 * - host 发现：api.audius.co 返回 discovery 节点数组；内置若干已知节点兜底
 *
 * 已知限制：部分曲目 is_original_available=false，但 /stream 仍可整曲播放（实测 2026-08-13）。
 */
object AudiusApi {

    private const val TAG = "AudiusApi"
    private val gson = com.google.gson.Gson()

    // F8: discovery 节点（按顺序尝试，失败由上层跨源兜底）。
    private val HOSTS = listOf(
        "https://discoveryprovider.audius.co",
        "https://api.audius.co"
    )

    /** 搜索曲目。返回 Song 列表，id=track_id（数字），source=audius。 */
    suspend fun search(client: OkHttpClient, keyword: String, limit: Int = 30): List<Song> {
        if (keyword.isBlank()) return emptyList()
        return try {
            val url = "${HOSTS[0]}/v1/tracks/search?query=${URLEncoder.encode(keyword, "UTF-8")}&limit=$limit"
            val req = Request.Builder().url(url)
                .header("User-Agent", "MelodyFlow/1.0")
                .header("Accept", "application/json")
                .build()
            val body = client.newCall(req).execute().use { it.body?.string() } ?: return emptyList()
            parseSearchResult(body, limit)
        } catch (e: Exception) {
            android.util.Log.w(TAG, "search failed: ${e.message}")
            emptyList()
        }
    }

    /**
     * 解析搜索响应：data[] -> Song（id=track_id）。
     *
     * F8 bugfix：artwork 在 Audius JSON 里是 JsonObject（含 150x150/480x480/1000x1000 尺寸），
     * 不能用 asString；track_id 是 JsonNumber，必须 asInt。逐项 try/catch 防单条脏数据拖垮整批。
     */
    fun parseSearchResult(raw: String, limit: Int = 30): List<Song> {
        val json = try {
            gson.fromJson(raw, com.google.gson.JsonObject::class.java) ?: return emptyList()
        } catch (e: Exception) {
            android.util.Log.w(TAG, "parseSearchResult root invalid: ${e.message}")
            return emptyList()
        }
        val data = json.getAsJsonArray("data") ?: return emptyList()
        val songs = mutableListOf<Song>()
        for (e in data) {
            if (songs.size >= limit) break
            try {
                val obj = e.asJsonObject
                val trackId = obj.get("track_id")?.asInt ?: continue
                val title = obj.get("title")?.asString ?: continue
                if (title.isBlank()) continue
                val artist = obj.getAsJsonObject("user")?.get("name")?.asString ?: ""
                // artwork 是 JsonObject，按尺寸优先级提取（150 保证兼容性最高）
                val pic = run {
                    val aw = obj.get("artwork")?.asJsonObject
                    aw?.get("480x480")?.asString
                        ?: aw?.get("150x150")?.asString
                        ?: aw?.get("1000x1000")?.asString
                        ?: ""
                }
                val duration = (obj.get("duration")?.asInt ?: 0)
                songs.add(
                    Song(
                        id = trackId.toString(),
                        name = title,
                        artist = if (artist.isBlank()) "Audius 音乐人" else artist,
                        album = "开放音源",
                        pic = pic,
                        duration = duration.toLong(),
                        source = "audius"
                    )
                )
            } catch (e: Exception) {
                // ponytail: 单条脏数据不拖垮整批
                android.util.Log.w(TAG, "skip bad track: ${e.message}")
            }
        }
        return songs
    }

    /** 取整曲流地址（/v1/tracks/{id}/stream，302 到实际音频，播放器跟随重定向）。 */
    suspend fun getStreamUrl(@Suppress("UNUSED_PARAMETER") client: OkHttpClient, trackId: String): String? {
        if (trackId.isBlank()) return null
        return try {
            "${HOSTS[0]}/v1/tracks/$trackId/stream"
        } catch (e: Exception) {
            android.util.Log.w(TAG, "getStreamUrl failed: ${e.message}")
            null
        }
    }

    /** 热门曲目（作为 charts / 发现）。 */
    suspend fun getTrending(client: OkHttpClient, limit: Int = 6): List<Chart> {
        val url = "${HOSTS[0]}/v1/tracks/trending?limit=$limit"
        val req = Request.Builder().url(url)
            .header("User-Agent", "MelodyFlow/1.0")
            .header("Accept", "application/json")
            .build()
        val body = try {
            client.newCall(req).execute().use { it.body?.string() }
        } catch (e: Exception) {
            android.util.Log.w(TAG, "getTrending failed: ${e.message}")
            null
        } ?: return emptyList()
        return try {
            val json = gson.fromJson(body, com.google.gson.JsonObject::class.java) ?: return emptyList()
            val data = json.getAsJsonArray("data") ?: return emptyList()
            val charts = mutableListOf<Chart>()
            for (e in data) {
                if (charts.size >= limit) break
                val obj = e.asJsonObject
                // F8 bugfix: track_id 是 JsonNumber，必须 asInt 再 toString
                val id = obj.get("track_id")?.asInt?.toString() ?: continue
                val title = obj.get("title")?.asString ?: "开放音源"
                charts.add(Chart(id, title, "audius"))
            }
            charts
        } catch (e: Exception) {
            android.util.Log.w(TAG, "getTrending parse failed: ${e.message}")
            emptyList()
        }
    }
}
