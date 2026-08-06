package com.melodyflow.app.data

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import com.google.gson.Gson
import com.google.gson.JsonObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.security.MessageDigest

/**
 * 酷狗音乐 API — Android 直连实现。
 *
 * ponytail: 参照 KuGouMusicApi (github.com/MakcRe/KuGouMusicApi) 的 NodeJS 实现，
 * 在 Android 内用 OkHttp 直连酷狗官方 gateway.kugou.com，不部署 NodeJS 服务。
 *
 * 匿名访问能力：搜索 / 128k播放URL / 歌词 / 歌单列表 全部可用。
 * 高品质(320/flac)需登录态，暂不实现。
 *
 * ceiling: 签名算法用固定盐值，酷狗换盐会全部失效；升级路径：从 app 抓包更新盐值。
 * 天花板：SSA 风控可能限频，降频规避即可。
 */
object KuGouApi {
    private const val TAG = "KuGouApi"
    private const val GATEWAY = "https://gateway.kugou.com"
    private const val LYRICS_HOST = "https://lyrics.kugou.com"
    private const val SALT = "OIlwieks28dk2k092lksi2UIkp" // 标准版签名盐值
    private const val URL_KEY_SECRET = "57ae12eb6890223e355ccfcb74edf70d" // getSongUrl 的 key 参数密钥
    private const val APPID = 1005
    private const val CLIENTVER = 20489
    private const val UA = "Android15-1070-11083-46-0-DiscoveryDRADProtocol-wifi"

    private val gson = Gson()
    private var prefs: SharedPreferences? = null

    fun init(context: Context) {
        prefs = context.getSharedPreferences("kugou_auth", Context.MODE_PRIVATE)
    }

    /** dfid：设备指纹，匿名随机生成 24 位字符串，持久化复用（频繁换 dfid 易触发风控） */
    private fun getDfid(): String {
        val existing = prefs?.getString("dfid", null)
        if (!existing.isNullOrBlank()) return existing
        val chars = "0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ"
        val sb = StringBuilder(24)
        val rnd = java.util.Random(System.currentTimeMillis())
        repeat(24) { sb.append(chars[rnd.nextInt(chars.length)]) }
        val dfid = sb.toString()
        prefs?.edit()?.putString("dfid", dfid)?.apply()
        return dfid
    }

    /** mid：设备标识，匿名用 dfid 的 MD5 前 24 位 */
    private fun getMid(): String = md5(getDfid()).substring(0, 24)

    // ===== 签名算法 =====
    // ponytail: MD5(salt + 按 key 字典序拼接的 k=v 串 + body + salt)，32 位小写 hex
    private fun signature(params: Map<String, Any>, body: String = ""): String {
        val sb = StringBuilder(SALT)
        params.toSortedMap().forEach { (k, v) ->
            val vStr = when (v) {
                is Map<*, *>, is List<*>, is JsonObject -> gson.toJson(v)
                else -> v.toString()
            }
            sb.append(k).append("=").append(vStr)
        }
        sb.append(body).append(SALT)
        return md5(sb.toString())
    }

    /** getSongUrl 专用 key 参数 */
    private fun signKey(hash: String, mid: String = getMid()): String {
        return md5(hash + URL_KEY_SECRET + APPID + mid + 0) // userid=0 匿名
    }

    private fun md5(input: String): String {
        val md = MessageDigest.getInstance("MD5")
        val bytes = md.digest(input.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    // ===== 公共参数与请求构建 =====

    private fun commonParams(): Map<String, Any> = mapOf(
        "dfid" to getDfid(),
        "mid" to getMid(),
        "uuid" to "-",
        "appid" to APPID,
        "clientver" to CLIENTVER,
        "clienttime" to (System.currentTimeMillis() / 1000),
        "token" to "",
        "userid" to 0
    )

    private fun buildSignedGet(
        url: String, router: String, businessParams: Map<String, Any>,
        skipSignature: Boolean = false
    ): Request {
        val allParams = commonParams() + businessParams
        val finalParams = if (!skipSignature) {
            allParams + ("signature" to signature(allParams))
        } else {
            allParams
        }
        val query = finalParams.entries.joinToString("&") {
            "${it.key}=${java.net.URLEncoder.encode(it.value.toString(), "UTF-8")}"
        }
        val fullUrl = "$url?$query"
        // ponytail: header 的 dfid/mid/clienttime 从 allParams 取，保持与 query 参数一致
        return Request.Builder()
            .url(fullUrl)
            .header("User-Agent", UA)
            .header("dfid", allParams["dfid"].toString())
            .header("clienttime", allParams["clienttime"].toString())
            .header("mid", allParams["mid"].toString())
            .header("kg-rc", "1")
            .header("kg-thash", "5d816a0")
            .header("kg-rec", "1")
            .header("kg-rf", "B9EDA08A64250DEFFBCADDEE00F8F25F")
            .header("x-router", router)
            .build()
    }

    // ===== 搜索 =====

    suspend fun search(client: OkHttpClient, keyword: String, page: Int = 1, num: Int = 30): String {
        return withContext(Dispatchers.IO) {
            // ponytail: 搜索也用匿名 dfid="-"/mid="undefined"——与 getSongUrl 一致，避免 SSA 风控
            // 天花板：匿名标识可能限频，降频规避即可
            val anonMid = "undefined"
            val params = mapOf(
                "keyword" to keyword,
                "page" to page,
                "pagesize" to num,
                "platform" to "AndroidFilter",
                "iscorrection" to 1,
                "albumhide" to 0,
                "nocollect" to 0,
                "dfid" to "-",       // 覆盖 commonParams 的真实 dfid
                "mid" to anonMid     // 覆盖 commonParams 的真实 mid
            )
            val req = buildSignedGet("$GATEWAY/v3/search/song", "complexsearch.kugou.com", params)
            try {
                val resp = client.newCall(req).execute()
                val body = resp.body?.string() ?: "{}"
                Log.i(TAG, "search '$keyword' -> code=${resp.code}, len=${body.length}, preview=${body.take(200)}")
                body
            } catch (e: Exception) {
                Log.e(TAG, "search '$keyword' failed: ${e.message}", e)
                "{}"
            }
        }
    }

    fun parseSearchResult(raw: String): List<com.melodyflow.app.model.Song> {
        return try {
            val json = gson.fromJson(raw.trimStart('\uFEFF', '\uFFFD', ' '), JsonObject::class.java)
            val list = json?.getAsJsonObject("data")?.getAsJsonArray("lists")
                ?: return emptyList()
            list.mapNotNull { element ->
                try {
                    val s = element.asJsonObject
                    // ponytail: 酷狗搜索返回字段为 FileHash/OriSongName，非 Hash/SongName
                    val hash = (s.get("FileHash") ?: s.get("Hash"))?.asString?.lowercase() ?: return@mapNotNull null
                    val name = (s.get("OriSongName") ?: s.get("SongName"))?.asString ?: ""
                    val singer = s.get("SingerName")?.asString ?: ""
                    val album = s.get("AlbumName")?.asString ?: ""
                    val duration = s.get("Duration")?.asLong?.times(1000) ?: 0L
                    // ponytail: 封面用 Image 字段（带 {size} 占位符），替换为 150 并转 HTTPS
                    // 实测返回: http://imge.kugou.com/stdmusic/{size}/20200103/xxx.jpg
                    // 天花板：部分歌曲 Image 为空，返回空字符串由 UI 用默认占位图兜底
                    val pic = s.get("Image")?.asString?.let { url ->
                        url.replace("{size}", "150").replace("http://", "https://")
                    } ?: ""
                    com.melodyflow.app.model.Song(
                        id = hash,
                        name = name,
                        artist = singer,
                        album = album,
                        pic = pic,
                        duration = duration,
                        source = "kugou",
                        url = "",
                        lrc = ""
                    )
                } catch (_: Exception) { null }
            }
        } catch (e: Exception) {
            Log.w(TAG, "parseSearchResult failed", e)
            emptyList()
        }
    }

    // ===== 歌曲播放 URL =====

    suspend fun getSongUrl(client: OkHttpClient, hash: String): String {
        return withContext(Dispatchers.IO) {
            // ponytail: 参数对照 KuGouMusicApi module/song_url.js：
            // clientver=11430 覆盖 commonParams 的 20489；key+signature 同时存在（notSign 属性名 bug，
            // request.js 检查 notSignature，所以 notSign 不生效，signature 会被生成）
            // ponytail: v5/url 用匿名 dfid="-"/mid="undefined"——真实持久化 dfid 触发 SSA 风控(20028)
            val anonMid = "undefined"
            val params = mapOf(
                "hash" to hash.lowercase(),
                "album_id" to 0,
                "album_audio_id" to 0,
                "area_code" to "1",
                "ssa_flag" to "is_fromtrack",
                "version" to 11430,
                "page_id" to 151369488,
                "quality" to "128",
                "behavior" to "play",
                "pid" to "2",
                "cmd" to 26,
                "pidversion" to "3001",
                "IsFreePart" to "0", // 请求全曲（非试听片段）
                "ppage_id" to "463467626,350369493,788954147",
                "cdnBackup" to "1",
                "module" to "",
                "clientver" to 11430,
                "dfid" to "-",       // 覆盖 commonParams 的真实 dfid，避免 SSA 风控
                "mid" to anonMid,    // 覆盖 commonParams 的真实 mid
                "key" to signKey(hash, anonMid)
            )
            val req = buildSignedGet("$GATEWAY/v5/url", "trackercdn.kugou.com", params)
            client.newCall(req).execute().body?.string() ?: "{}"
        }
    }

    fun parseSongUrl(raw: String): String? {
        return try {
            val json = gson.fromJson(raw.trimStart('\uFEFF', '\uFFFD', ' '), JsonObject::class.java)
            // ponytail: 不检查 status——IsFreePart=1 时 status 可能非1但 url 数组有值
            val urlElem = json?.get("url") ?: return null
            val url = when {
                urlElem.isJsonArray -> urlElem.asJsonArray.firstOrNull()?.asString
                urlElem.isJsonPrimitive -> urlElem.asString
                else -> null
            }
            // ponytail: 酷狗返回 HTTP CDN URL，Android 9+ 禁明文 → 转 HTTPS
            url?.takeIf { it.isNotBlank() }?.replace("http://", "https://")
        } catch (e: Exception) {
            Log.w(TAG, "parseSongUrl failed", e)
            null
        }
    }

    // ===== 歌词（两步：搜索 + 下载） =====

    suspend fun getLyric(client: OkHttpClient, hash: String, songName: String = "", artist: String = "", duration: Long = 0): String {
        return withContext(Dispatchers.IO) {
            try {
                // 步骤1：搜索歌词，拿 id + accesskey
                val searchParams = mapOf(
                    "hash" to hash,
                    "keyword" to "$songName $artist".trim(),
                    "duration" to duration,
                    "client" to "android",
                    "appid" to APPID,
                    "clientver" to CLIENTVER,
                    "man" to "no",
                    "lrctxt" to "1"
                )
                // ponytail: lyrics.kugou.com 不注入默认参数也不签名
                val searchQuery = searchParams.entries.joinToString("&") {
                    "${it.key}=${java.net.URLEncoder.encode(it.value.toString(), "UTF-8")}"
                }
                val searchReq = Request.Builder()
                    .url("$LYRICS_HOST/v1/search?$searchQuery")
                    .header("User-Agent", UA)
                    .build()
                val searchRaw = client.newCall(searchReq).execute().body?.string() ?: "{}"
                val searchJson = gson.fromJson(searchRaw.trimStart('\uFEFF', '\uFFFD', ' '), JsonObject::class.java)
                val candidates = searchJson?.getAsJsonArray("candidates") ?: return@withContext ""
                if (candidates.size() == 0) return@withContext ""
                val first = candidates[0].asJsonObject
                val lyricId = first.get("id")?.asString ?: return@withContext ""
                val accesskey = first.get("accesskey")?.asString ?: return@withContext ""

                // 步骤2：下载歌词，fmt=lrc 直接拿纯文本 LRC，避免 KRC 解密
                val dlParams = mapOf(
                    "id" to lyricId,
                    "accesskey" to accesskey,
                    "fmt" to "lrc",
                    "ver" to "1",
                    "client" to "android",
                    "charset" to "utf8"
                )
                val dlReq = buildSignedGet("$LYRICS_HOST/download", "", dlParams)
                val dlRaw = client.newCall(dlReq).execute().body?.string() ?: "{}"
                val dlJson = gson.fromJson(dlRaw.trimStart('\uFEFF', '\uFFFD', ' '), JsonObject::class.java)
                val status = dlJson?.get("status")?.asInt ?: 0
                if (status != 200) return@withContext ""
                val contentBase64 = dlJson.get("content")?.asString ?: return@withContext ""
                String(java.util.Base64.getDecoder().decode(contentBase64), Charsets.UTF_8)
            } catch (e: Exception) {
                Log.w(TAG, "getLyric failed", e)
                ""
            }
        }
    }

    // ===== 歌单歌曲列表 =====

    suspend fun getPlaylistSongs(client: OkHttpClient, globalCollectionId: String, page: Int = 1, pageSize: Int = 30): String {
        return withContext(Dispatchers.IO) {
            val params = mapOf(
                "global_collection_id" to globalCollectionId,
                "pagesize" to pageSize,
                "begin_idx" to ((page - 1) * pageSize),
                "area_code" to "1",
                "plat" to "1",
                "type" to "1",
                "mode" to "1",
                "personal_switch" to "1",
                "extend_fields" to "abtags,hot_cmt,popularization"
            )
            val req = buildSignedGet("$GATEWAY/pubsongs/v2/get_other_list_file_nofilt", "pubsongs.kugou.com", params)
            client.newCall(req).execute().body?.string() ?: "{}"
        }
    }

    fun parsePlaylistWithTotal(raw: String): Pair<List<com.melodyflow.app.model.Song>, Int> {
        return try {
            val json = gson.fromJson(raw.trimStart('\uFEFF', '\uFFFD', ' '), JsonObject::class.java)
            val total = json?.getAsJsonObject("record")?.get("total")?.asInt ?: 0
            val list = json?.getAsJsonArray("list") ?: return Pair(emptyList(), total)
            val songs = list.mapNotNull { element ->
                try {
                    val s = element.asJsonObject
                    val hash = s.get("hash")?.asString?.lowercase() ?: return@mapNotNull null
                    val name = s.get("songname")?.asString ?: s.get("filename")?.asString ?: ""
                    val singer = s.get("singername")?.asString ?: ""
                    val album = s.get("album_name")?.asString ?: ""
                    val duration = s.get("duration")?.asLong?.times(1000) ?: 0L
                    com.melodyflow.app.model.Song(
                        id = hash, name = name, artist = singer, album = album,
                        pic = "", duration = duration, source = "kugou", url = "", lrc = ""
                    )
                } catch (_: Exception) { null }
            }
            Pair(songs, total)
        } catch (e: Exception) {
            Log.w(TAG, "parsePlaylistWithTotal failed", e)
            Pair(emptyList(), 0)
        }
    }
}
