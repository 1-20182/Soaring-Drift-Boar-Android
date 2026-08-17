package com.melodyflow.app.data

import com.melodyflow.app.model.Chart
import com.melodyflow.app.model.Song
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder

/**
 * F8: 网络电台 API——Radio Browser 社区维护目录（62k+ 电台，免 key）。
 *
 * - 返回 url_resolved 直接直播流地址（MP3/HLS/ICy），100% 免费听
 * - 直播流非点播：duration=0，无 seek；作为独立品类（按 tag/国家/语言浏览）
 * - 实测 2026-08-13：de1.api.radio-browser.info 可达，lofi 搜索返回可用流
 *
 * 注意：需发送描述性 User-Agent，否则部分镜像拒绝。
 */
object RadioApi {

    private const val TAG = "RadioApi"
    private const val BASE = "https://de1.api.radio-browser.info/json"
    private val gson = com.google.gson.Gson()
    private const val UA = "MelodyFlow/1.0"

    /** 搜索电台（name/tag/country 模糊匹配）。返回 Song 列表，id=stationuuid，url=流地址，duration=0。 */
    suspend fun search(client: OkHttpClient, keyword: String, limit: Int = 30): List<Song> {
        if (keyword.isBlank()) return emptyList()
        return try {
            val url = "$BASE/stations/search?name=${URLEncoder.encode(keyword, "UTF-8")}" +
                "&limit=$limit&hidebroken=true&order=clickcount&reverse=true"
            val req = Request.Builder().url(url).header("User-Agent", UA).build()
            val body = client.newCall(req).execute().use { it.body?.string() } ?: return emptyList()
            parseStations(body, limit)
        } catch (e: Exception) {
            android.util.Log.w(TAG, "search failed: ${e.message}")
            emptyList()
        }
    }

    /** 解析电台数组 -> Song（id=stationuuid，url=流地址）。 */
    fun parseStations(raw: String, limit: Int = 30): List<Song> {
        return try {
            val arr = gson.fromJson(raw, com.google.gson.JsonArray::class.java) ?: return emptyList()
            val songs = mutableListOf<Song>()
            for (e in arr) {
                if (songs.size >= limit) break
                val obj = e.asJsonObject
                val uuid = obj.get("stationuuid")?.asString ?: continue
                val name = obj.get("name")?.asString ?: continue
                if (name.isBlank()) continue
                val stream = obj.get("url_resolved")?.asString ?: obj.get("url")?.asString ?: continue
                val favicon = obj.get("favicon")?.asString ?: ""
                val tags = obj.get("tags")?.asString ?: ""
                val country = obj.get("country")?.asString ?: ""
                songs.add(
                    Song(
                        id = uuid,
                        name = name,
                        artist = if (country.isBlank()) "网络电台" else country,
                        album = if (tags.isBlank()) "网络电台" else tags.take(40),
                        pic = favicon,
                        duration = 0,
                        source = "radio",
                        url = stream
                    )
                )
            }
            songs
        } catch (e: Exception) {
            android.util.Log.w(TAG, "parseStations failed: ${e.message}")
            emptyList()
        }
    }

    /** 取电台流地址（按 uuid 回查，兜底搜索时未带 url 的情况）。 */
    suspend fun getStationUrl(client: OkHttpClient, uuid: String): String? {
        if (uuid.isBlank()) return null
        return try {
            val url = "$BASE/stations/byuuid/$uuid"
            val req = Request.Builder().url(url).header("User-Agent", UA).build()
            val body = client.newCall(req).execute().use { it.body?.string() } ?: return null
            val arr = gson.fromJson(body, com.google.gson.JsonArray::class.java) ?: return null
            val obj = arr.firstOrNull()?.asJsonObject ?: return null
            obj.get("url_resolved")?.asString ?: obj.get("url")?.asString
        } catch (e: Exception) {
            android.util.Log.w(TAG, "getStationUrl failed: ${e.message}")
            null
        }
    }

    /** 热门电台（按点击量，作为 charts / 发现）。 */
    suspend fun getTopStations(client: OkHttpClient, limit: Int = 6): List<Chart> {
        return try {
            val url = "$BASE/stations/topclick/$limit?hidebroken=true"
            val req = Request.Builder().url(url).header("User-Agent", UA).build()
            val body = client.newCall(req).execute().use { it.body?.string() } ?: return emptyList()
            val arr = gson.fromJson(body, com.google.gson.JsonArray::class.java) ?: return emptyList()
            val charts = mutableListOf<Chart>()
            for (e in arr) {
                if (charts.size >= limit) break
                val obj = e.asJsonObject
                val uuid = obj.get("stationuuid")?.asString ?: continue
                val name = obj.get("name")?.asString ?: "网络电台"
                charts.add(Chart(uuid, name, "radio"))
            }
            charts
        } catch (e: Exception) {
            android.util.Log.w(TAG, "getTopStations failed: ${e.message}")
            emptyList()
        }
    }
}
