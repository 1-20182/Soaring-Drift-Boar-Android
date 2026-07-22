package com.melodyflow.app.data

import android.util.Base64
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * ponytail: QQ音乐内部 API，参考 jsososo/QQMusicApi (GitHub 1300+ stars)。
 * 所有请求走 musicu.fcg 或 c.y.qq.com 旧接口。
 * 天花板：内部 API 未公开文档，可能变更；升级路径：接入 QQ 音乐开放平台 SDK（需商业合作）。
 */
object QqMusicApi {

    private const val MUSICU_URL = "https://u.y.qq.com/cgi-bin/musicu.fcg"
    private val gson = Gson()

    // ===== 搜索 =====
    // ponytail: 搜索用旧接口 c.y.qq.com，比 musicu.fcg 搜索更稳定
    suspend fun search(client: OkHttpClient, keyword: String, page: Int = 1, num: Int = 30): String {
        return withContext(Dispatchers.IO) {
            val url = "https://c.y.qq.com/soso/fcgi-bin/client_search_cp?format=json&n=$num&p=$page&w=${java.net.URLEncoder.encode(keyword, "UTF-8")}&cr=1&g_tk=5381&t=0"
            val request = buildGetRequest(url, "https://y.qq.com")
            client.newCall(request).execute().body?.string() ?: "{}"
        }
    }

    // ===== 歌曲URL（vkey）——已弃用，QQ 播放统一走 meting.mikus.ink 代理 =====
    suspend fun getSongUrl(client: OkHttpClient, mid: String): String {
        val cookie = QqAuthManager.getCookie()
        val uin = QqMusicApi.extractUinFromCookie(cookie).ifBlank { QqAuthManager.getUin().ifBlank { "0" } }
        val authst = getAuthst()
        val filename = "C400${mid}.m4a"
        val data = JsonObject().apply {
            add("req_0", JsonObject().apply {
                addProperty("module", "vkey.GetVkeyServer")
                addProperty("method", "CgiGetVkey")
                add("param", JsonObject().apply {
                    add("filename", gson.fromJson("[\"$filename\"]", JsonArray::class.java))
                    addProperty("guid", "1535153710")
                    add("songmid", gson.fromJson("[\"$mid\"]", JsonArray::class.java))
                    add("songtype", gson.fromJson("[0]", JsonArray::class.java))
                    addProperty("uin", uin)
                    addProperty("loginflag", 1)
                    addProperty("platform", "20")
                })
            })
            add("comm", buildComm(uin, authst))
        }
        return if (cookie.isNotBlank()) musicuGetWithAuth(client, data, cookie) else musicuGet(client, data)
    }

    // ===== 排行榜 =====
    // ponytail: 排行榜用 ToplistInfoServer，歌单用 aiDissInfo——接口不同，topId ≠ disstid
    suspend fun getToplist(client: OkHttpClient, topId: Int): String {
        val cookie = QqAuthManager.getCookie()
        val uin = extractUinFromCookie(cookie)
        val authst = getAuthst()
        val data = JsonObject().apply {
            add("req_0", JsonObject().apply {
                addProperty("module", "musicToplist.ToplistInfoServer")
                addProperty("method", "GetDetail")
                add("param", JsonObject().apply {
                    addProperty("topId", topId)
                    addProperty("offset", 0)
                    addProperty("num", 100)
                    addProperty("period", "")
                })
            })
            add("comm", buildComm(uin, authst))
        }
        return if (cookie.isNotBlank()) musicuGetWithAuth(client, data, cookie, "https://y.qq.com/n/ryqq/") else musicuGet(client, data)
    }

    // ===== 歌单详情 =====
    suspend fun getPlaylist(client: OkHttpClient, disstid: String): String {
        val cookie = QqAuthManager.getCookie()
        val uin = extractUinFromCookie(cookie)
        val authst = getAuthst()
        val data = JsonObject().apply {
            add("req_0", JsonObject().apply {
                addProperty("module", "music.srfDissInfo.aiDissInfo")
                addProperty("method", "uniform_get_Dissinfo")
                add("param", JsonObject().apply {
                    addProperty("disstid", disstid.toLong())
                    addProperty("onlysonglist", 0)
                    addProperty("song_begin", 0)
                    addProperty("song_num", 100)
                    addProperty("userinfo", 1)
                    addProperty("orderlist", 1)
                })
            })
            add("comm", buildComm(uin, authst))
        }
        return musicuGetWithAuth(client, data, cookie, "https://y.qq.com/n/ryqq/")
    }

    // ===== 歌词 =====
    // ponytail: 用旧接口，歌词是 Base64 编码的 LRC
    suspend fun getLyric(client: OkHttpClient, mid: String): String {
        return withContext(Dispatchers.IO) {
            val url = "https://c.y.qq.com/lyric/fcgi-bin/fcg_query_lyric_new.fcg?songmid=$mid&pcachetime=${System.currentTimeMillis()}&g_tk=5381&loginUin=0&hostUin=0&inCharset=utf8&outCharset=utf-8&notice=0&platform=yqq&needNewCode=0&format=json"
            val request = buildGetRequest(url, "https://y.qq.com")
            client.newCall(request).execute().body?.string() ?: "{}"
        }
    }

    // ===== 用户歌单 =====
    // ponytail: 旧接口 fcg_user_created_diss 需要正确 Referer，OkHttp 拦截器不能覆盖
    suspend fun getUserPlaylists(client: OkHttpClient, uin: String, cookie: String): String {
        return withContext(Dispatchers.IO) {
            val url = "https://c.y.qq.com/rsc/fcgi-bin/fcg_user_created_diss?hostUin=0&hostuin=$uin&sin=0&size=200&g_tk=5381&loginUin=$uin&format=json&inCharset=utf8&outCharset=utf-8&notice=0&platform=yqq.json&needNewCode=0"
            val request = buildGetRequest(url, "https://y.qq.com/portal/profile.html", cookie)
            client.newCall(request).execute().body?.string() ?: "{}"
        }
    }

    // ===== 用户账号信息 =====
    suspend fun getUserAccount(client: OkHttpClient, cookie: String): String {
        val uin = extractUinFromCookie(cookie)
        val authst = extractAuthstFromCookie(cookie)
        val data = JsonObject().apply {
            add("req_0", JsonObject().apply {
                addProperty("module", "QQConnectLogin.LoginServer")
                addProperty("method", "QQLogin")
                add("param", JsonObject().apply {
                    addProperty("musicid", uin.toLongOrNull() ?: 0L)
                    addProperty("musickey", authst)
                })
            })
            add("comm", buildComm(uin, authst))
        }
        return musicuGet(client, data)
    }

    // ===== 个性电台 =====
    // ponytail: id=99 是个性电台（推荐），其他 id 是分类电台
    // V22: 必须带 Cookie 才能拿到个性化推荐，否则返回默认歌单（新歌榜）
    suspend fun getRadio(client: OkHttpClient, radioId: Int = 99, num: Int = 15): String {
        val cookie = QqAuthManager.getCookie()
        val uin = QqAuthManager.getUin().ifBlank { extractUinFromCookie(cookie) }
        val authst = getAuthst()
        val data = JsonObject().apply {
            add("songlist", JsonObject().apply {
                addProperty("module", "mb_track_radio_svr")
                addProperty("method", "get_radio_track")
                add("param", JsonObject().apply {
                    addProperty("id", radioId)
                    addProperty("firstplay", 1)
                    addProperty("num", num)
                })
            })
            add("radiolist", JsonObject().apply {
                addProperty("module", "pf.radiosvr")
                addProperty("method", "GetRadiolist")
                add("param", JsonObject().apply {
                    addProperty("ct", "24")
                })
            })
            add("comm", buildComm(uin, authst))
        }
        return if (cookie.isNotBlank()) musicuGetWithAuth(client, data, cookie, "https://y.qq.com/n/ryqq/") else musicuGet(client, data)
    }

    // ===== QQ 音乐每日推荐（需 Cookie）=====
    // ponytail: 类似网易云每日推荐，30 首个性化歌曲。比 radioId=99 更精准。
    // 天花板：每日只更新一次，无法像电台那样无限追加；升级路径：结合 getRadio 做混合源。
    suspend fun getDailyRecommend(client: OkHttpClient): String {
        val cookie = QqAuthManager.getCookie()
        val uin = QqAuthManager.getUin().ifBlank { extractUinFromCookie(cookie) }
        val authst = getAuthst()
        val data = JsonObject().apply {
            add("comm", buildComm(uin, authst))
            add("req_1", JsonObject().apply {
                addProperty("module", "music.recommend.RecommendFeed")
                addProperty("method", "get_recommend_feed")
                add("param", JsonObject().apply {
                    addProperty("cmd", 6)
                    addProperty("qc_flag", 2)
                })
            })
        }
        return if (cookie.isNotBlank()) musicuGetWithAuth(client, data, cookie, "https://y.qq.com/n/ryqq/") else musicuGet(client, data)
    }

    // ===== 通用请求 =====

    private suspend fun musicuGet(client: OkHttpClient, data: JsonObject): String = withContext(Dispatchers.IO) {
        val jsonStr = gson.toJson(data)
        val encodedData = java.net.URLEncoder.encode(jsonStr, "UTF-8")
        val url = "$MUSICU_URL?g_tk=5381&format=json&inCharset=utf8&outCharset=utf-8&data=$encodedData"
        val request = buildGetRequest(url, "https://y.qq.com")
        client.newCall(request).execute().body?.string() ?: "{}"
    }

    // ponytail: 带认证的歌单请求，需要 Cookie 才能拉取用户歌单内容
    private suspend fun musicuGetWithAuth(client: OkHttpClient, data: JsonObject, cookie: String, referer: String = "https://y.qq.com"): String = withContext(Dispatchers.IO) {
        val jsonStr = gson.toJson(data)
        val encodedData = java.net.URLEncoder.encode(jsonStr, "UTF-8")
        val url = "$MUSICU_URL?g_tk=5381&format=json&inCharset=utf8&outCharset=utf-8&data=$encodedData"
        val request = buildGetRequest(url, referer, cookie.ifBlank { null })
        client.newCall(request).execute().body?.string() ?: "{}"
    }

    private fun buildGetRequest(url: String, referer: String, cookie: String? = null): Request {
        return Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36")
            .header("Referer", referer)
            .apply { if (!cookie.isNullOrBlank()) header("Cookie", cookie) }
            .build()
    }

    private fun buildComm(uin: String? = null, authst: String? = null): JsonObject {
        val effectiveUin = uin ?: QqAuthManager.getUin().ifBlank { "0" }
        val effectiveAuthst = authst ?: getAuthst()
        return JsonObject().apply {
            addProperty("ct", 24)
            addProperty("cv", 0)
            addProperty("uin", effectiveUin)
            addProperty("format", "json")
            if (effectiveAuthst.isNotBlank()) addProperty("authst", effectiveAuthst)
        }
    }

    private fun getAuthst(): String {
        val cookie = QqAuthManager.getCookie()
        return if (cookie.isNotBlank()) extractAuthstFromCookie(cookie) else ""
    }

    // ===== Cookie 解析 =====

    fun extractUinFromCookie(cookie: String): String {
        // uin=o1234567890 或 wxuin=xxx 格式
        val uinMatch = Regex("""(?:^|;\s*)uin=([^;]+)""").find(cookie)
        val wxuinMatch = Regex("""(?:^|;\s*)wxuin=([^;]+)""").find(cookie)
        val raw = uinMatch?.groupValues?.get(1) ?: wxuinMatch?.groupValues?.get(1) ?: ""
        return raw.trimStart('o', '_')
    }

    private fun extractAuthstFromCookie(cookie: String): String {
        val match = Regex("""(?:^|;\s*)qqmusic_key=([^;]+)""").find(cookie)
            ?: Regex("""(?:^|;\s*)qm_keyst=([^;]+)""").find(cookie)
            ?: Regex("""(?:^|;\s*)authst=([^;]+)""").find(cookie)
        return match?.groupValues?.get(1) ?: ""
    }

    // ===== 解析方法 =====

    fun parseSearchResult(raw: String): List<com.melodyflow.app.model.Song> {
        return try {
            val json = gson.fromJson(raw.trimStart('\uFEFF', '\uFFFD', ' '), JsonObject::class.java)
            val list = json?.getAsJsonObject("data")?.getAsJsonObject("song")?.getAsJsonArray("list")
                ?: return emptyList()
            list.mapNotNull { element ->
                try {
                    val s = element.asJsonObject
                    val mid = s.get("songmid")?.asString ?: s.get("mid")?.asString ?: return@mapNotNull null
                    val name = s.get("songname")?.asString ?: s.get("name")?.asString ?: ""
                    val singer = s.getAsJsonArray("singer")?.joinToString("/") { it.asJsonObject.get("name")?.asString ?: "" } ?: ""
                    val album = s.getAsJsonObject("albumname")?.get("name")?.asString
                        ?: s.getAsJsonObject("album")?.get("name")?.asString ?: ""
                    val albumMid = s.getAsJsonObject("albummid")?.get("mid")?.asString
                        ?: s.getAsJsonObject("album")?.get("mid")?.asString ?: ""
                    val pic = if (albumMid.isNotBlank()) "https://y.qq.com/music/photo_new/T002R300x300M000${albumMid}.jpg" else ""
                    val duration = s.get("interval")?.asLong?.times(1000) ?: 0L
                    val id = s.get("songid")?.asString ?: s.get("id")?.asString ?: mid
                    com.melodyflow.app.model.Song(
                        id = id, name = name, artist = singer, album = album,
                        pic = pic, duration = duration, source = "tencent",
                        url = "", lrc = "", mid = mid
                    )
                } catch (_: Exception) { null }
            }
        } catch (_: Exception) { emptyList() }
    }

    fun parseSongUrl(raw: String, mid: String): String? {
        return try {
            val json = gson.fromJson(raw.trimStart('\uFEFF', '\uFFFD', ' '), JsonObject::class.java)
            val data = json?.getAsJsonObject("req_0")?.getAsJsonObject("data")
            val midurlinfo = data?.getAsJsonArray("midurlinfo")
            val info = midurlinfo?.firstOrNull {
                it.asJsonObject.get("songmid")?.asString == mid
            }?.asJsonObject
            val purl = info?.get("purl")?.asString ?: ""
            val vkey = info?.get("vkey")?.asString ?: ""
            android.util.Log.d("QqMusicApi", "parseSongUrl: mid=$mid, purl=${purl.take(20)}, vkey=${vkey.take(10)}, sipCount=${data?.getAsJsonArray("sip")?.size()}")
            if (purl.isBlank()) {
                // vkey 方式（旧格式兼容）
                if (vkey.isBlank()) return null
                val sip = data?.getAsJsonArray("sip")?.firstOrNull()?.asString ?: "https://dl.stream.qqmusic.qq.com/"
                // ponytail: Android 9+ 禁止明文 HTTP
                val safeSip = sip.replace("http://", "https://")
                return "${safeSip}C400${mid}.m4a?vkey=$vkey&guid=1535153710&uin=0&fromtag=38"
            }
            val sip = data?.getAsJsonArray("sip")?.firstOrNull()?.asString ?: "https://dl.stream.qqmusic.qq.com/"
            // ponytail: Android 9+ 禁止明文 HTTP，QQ API 可能返回 http:// 前缀
            val safeSip = sip.replace("http://", "https://")
            "$safeSip$purl"
        } catch (e: Exception) { android.util.Log.w("QqMusicApi", "parseSongUrl failed for $mid", e); null }
    }

    fun parsePlaylist(raw: String): List<com.melodyflow.app.model.Song> {
        return try {
            val json = gson.fromJson(raw.trimStart('\uFEFF', '\uFFFD', ' '), JsonObject::class.java)
            val reqData = json?.getAsJsonObject("req_0")?.getAsJsonObject("data")
            // ponytail: directList(data.songlist) 是完整歌曲列表，dirinfo.songlist 通常只有1首(封面用)；优先 directList
            val dirInfo = reqData?.getAsJsonObject("dirinfo")
            val dirList = dirInfo?.getAsJsonArray("songlist")
            val directList = reqData?.getAsJsonArray("songlist")
            val list = if (directList != null && directList.size() > 0) directList else dirList ?: return emptyList()
            list.mapNotNull { element ->
                try {
                    val s = element.asJsonObject
                    val mid = s.get("mid")?.asString ?: return@mapNotNull null
                    val name = s.get("name")?.asString ?: s.get("title")?.asString ?: ""
                    val singer = s.getAsJsonArray("singer")?.joinToString("/") { it.asJsonObject.get("name")?.asString ?: "" } ?: ""
                    val album = s.getAsJsonObject("album")?.get("name")?.asString ?: ""
                    val albumMid = s.getAsJsonObject("album")?.get("mid")?.asString ?: ""
                    val pic = if (albumMid.isNotBlank()) "https://y.qq.com/music/photo_new/T002R300x300M000${albumMid}.jpg" else ""
                    val duration = s.get("interval")?.asLong?.times(1000) ?: 0L
                    val id = s.get("id")?.asString ?: mid
                    com.melodyflow.app.model.Song(
                        id = id, name = name, artist = singer, album = album,
                        pic = pic, duration = duration, source = "tencent",
                        url = "", lrc = "", mid = mid
                    )
                } catch (e: Exception) { android.util.Log.w("QqMusicApi", "parsePlaylist item failed", e); null }
            }
        } catch (e: Exception) { android.util.Log.e("QqMusicApi", "parsePlaylist failed", e); emptyList() }
    }

    // ponytail: 排行榜歌曲缺少 songmid，需批量查询补全；天花板：多一次网络请求
    suspend fun parseToplist(client: OkHttpClient, raw: String): List<com.melodyflow.app.model.Song> {
        return try {
            val json = gson.fromJson(raw.trimStart('\uFEFF', '\uFFFD', ' '), JsonObject::class.java)
            val songArr = json?.getAsJsonObject("req_0")?.getAsJsonObject("data")
                ?.getAsJsonObject("data")?.getAsJsonArray("song")
                ?: return emptyList()
            val items = songArr.mapNotNull { it.asJsonObject }
            if (items.isEmpty()) return emptyList()
            // 批量获取 songmid
            val songIds = items.mapNotNull { it.get("songId")?.asString }.take(100)
            val midMap = batchFetchSongMids(client, songIds)
            items.mapNotNull { s ->
                val songId = s.get("songId")?.asString ?: return@mapNotNull null
                val mid = midMap[songId] ?: ""
                val name = s.get("title")?.asString ?: ""
                val singer = s.get("singerName")?.asString ?: ""
                val albumMid = s.get("albumMid")?.asString ?: ""
                val pic = s.get("cover")?.asString?.replace("http://", "https://")
                    ?: if (albumMid.isNotBlank()) "https://y.qq.com/music/photo_new/T002R300x300M000${albumMid}.jpg" else ""
                com.melodyflow.app.model.Song(
                    id = songId, name = name, artist = singer, album = "",
                    pic = pic, duration = 0, source = "tencent",
                    url = "", lrc = "", mid = mid
                )
            }
        } catch (e: Exception) { android.util.Log.e("QqMusicApi", "parseToplist failed", e); emptyList() }
    }

    // ponytail: 批量通过 songId 获取 songmid（fcg_play_single_song 支持逗号分隔多 ID）
    private suspend fun batchFetchSongMids(client: OkHttpClient, songIds: List<String>): Map<String, String> = withContext(Dispatchers.IO) {
        try {
            val idsParam = songIds.joinToString(",")
            val url = "https://c.y.qq.com/v8/fcg-bin/fcg_play_single_song.fcg?songid=$idsParam&platform=yqq&format=json"
            val request = buildGetRequest(url, "https://y.qq.com")
            val raw = client.newCall(request).execute().body?.string() ?: return@withContext emptyMap()
            val json = gson.fromJson(raw.trimStart('\uFEFF', '\uFFFD', ' '), JsonObject::class.java)
            val arr = json?.getAsJsonArray("data") ?: return@withContext emptyMap()
            val map = mutableMapOf<String, String>()
            for (item in arr) {
                val s = item.asJsonObject
                val id = s.get("id")?.asString ?: continue
                val mid = s.get("mid")?.asString ?: continue
                map[id] = mid
            }
            map
        } catch (e: Exception) { android.util.Log.w("QqMusicApi", "batchFetchSongMids failed", e); emptyMap() }
    }

    fun parseUserPlaylists(raw: String): List<com.melodyflow.app.model.Chart> {
        return try {
            val json = gson.fromJson(raw.trimStart('\uFEFF', '\uFFFD', ' '), JsonObject::class.java)
            // 旧接口 fcg_user_created_diss 返回格式：data.disslist
            val list = json?.getAsJsonObject("data")?.getAsJsonArray("disslist")
                ?: return emptyList()
            list.mapNotNull { element ->
                try {
                    val p = element.asJsonObject
                    val tid = p.get("dissid")?.asString ?: p.get("tid")?.asString ?: return@mapNotNull null
                    // ponytail: tid=0 是虚拟歌单（QZone等），跳过；dir_show=0 的"我喜欢"歌单保留——它有真实 dissid
                    if (tid == "0") return@mapNotNull null
                    val name = p.get("diss_name")?.asString ?: p.get("title")?.asString ?: ""
                    val picUrl = p.get("diss_cover")?.asString ?: p.get("coverImgUrl")?.asString ?: ""
                    com.melodyflow.app.model.Chart(tid, name, "tencent").also { it.picUrl = picUrl; it.isPlaylist = true }
                } catch (_: Exception) { null }
            }
        } catch (_: Exception) { emptyList() }
    }

    fun parseUserAccount(raw: String): Triple<String, String, String>? {
        return try {
            val json = gson.fromJson(raw.trimStart('\uFEFF', '\uFFFD', ' '), JsonObject::class.java)
            val data = json?.getAsJsonObject("req_0")?.getAsJsonObject("data")
            val musicid = data?.get("musicid")?.asString ?: data?.get("str_uin")?.asString ?: ""
            val nickname = data?.get("nick")?.asString ?: data?.get("str_nick")?.asString ?: ""
            val avatar = data?.get("headpic")?.asString ?: data?.get("str_headpic")?.asString ?: ""
            if (musicid.isNotBlank()) Triple(musicid, nickname, avatar) else null
        } catch (_: Exception) { null }
    }

    fun parseRadio(raw: String): List<com.melodyflow.app.model.Song> {
        return try {
            val json = gson.fromJson(raw.trimStart('\uFEFF', '\uFFFD', ' '), JsonObject::class.java)
            val data = json?.getAsJsonObject("songlist")?.getAsJsonObject("data")
            // ponytail: 个性电台返回 "tracks"，不是 "track_list"
            val list = data?.getAsJsonArray("tracks")
                ?: data?.getAsJsonArray("track_list")
                ?: return emptyList()
            list.mapNotNull { element ->
                try {
                    val s = element.asJsonObject
                    val mid = s.get("mid")?.asString ?: return@mapNotNull null
                    val name = s.get("name")?.asString ?: s.get("title")?.asString ?: ""
                    val singer = s.getAsJsonArray("singer")?.joinToString("/") { it.asJsonObject.get("name")?.asString ?: "" } ?: ""
                    val album = s.getAsJsonObject("album")?.get("name")?.asString ?: ""
                    val albumMid = s.getAsJsonObject("album")?.get("mid")?.asString ?: ""
                    val pic = if (albumMid.isNotBlank()) "https://y.qq.com/music/photo_new/T002R300x300M000${albumMid}.jpg" else ""
                    val duration = s.get("interval")?.asLong?.times(1000) ?: 0L
                    val id = s.get("id")?.asString ?: mid
                    com.melodyflow.app.model.Song(
                        id = id, name = name, artist = singer, album = album,
                        pic = pic, duration = duration, source = "tencent",
                        url = "", lrc = "", mid = mid
                    )
                } catch (_: Exception) { null }
            }
        } catch (_: Exception) { emptyList() }
    }

    fun parseLyric(raw: String): String {
        return try {
            val json = gson.fromJson(raw.trimStart('\uFEFF', '\uFFFD', ' '), JsonObject::class.java)
            val lyricBase64 = json?.get("lyric")?.asString ?: return ""
            if (lyricBase64.isBlank()) return ""
            val decoded = String(Base64.decode(lyricBase64, Base64.DEFAULT), Charsets.UTF_8)
            decoded
        } catch (_: Exception) { "" }
    }

    // V22: 解析 QQ 每日推荐响应
    fun parseDailyRecommend(raw: String): List<com.melodyflow.app.model.Song> {
        return try {
            val json = gson.fromJson(raw.trimStart('\uFEFF', '\uFFFD', ' '), JsonObject::class.java)
            val req1Data = json?.getAsJsonObject("req_1")?.getAsJsonObject("data")
            val shelf = req1Data?.getAsJsonArray("v_shelf")
            if (shelf != null && shelf.size() > 0) {
                // 递归兜底
                val found = findTracksRecursive(shelf)
                if (found.isNotEmpty()) return found
            }
            emptyList()
        } catch (_: Exception) { emptyList() }
    }

    // V22: 解析 v_card 歌曲卡片 → Song
    private fun parseCardToSong(card: com.google.gson.JsonObject): com.melodyflow.app.model.Song? {
        return try {
            // v_card 中歌曲数据可能在多个位置：直接字段 或 inner_track
            val track = card.getAsJsonObject("inner_track") ?: card
            val mid = track.get("mid")?.asString ?: return null
            val name = track.get("name")?.asString ?: track.get("title")?.asString ?: return null
            val singer = track.getAsJsonArray("singer")?.joinToString("/") { it.asJsonObject.get("name")?.asString ?: "" }
                ?: track.get("singer_name")?.asString ?: card.get("desc")?.asString ?: ""
            val album = track.getAsJsonObject("album")?.get("name")?.asString ?: ""
            val albumMid = track.getAsJsonObject("album")?.get("mid")?.asString ?: ""
            val pic = if (albumMid.isNotBlank()) "https://y.qq.com/music/photo_new/T002R300x300M000${albumMid}.jpg"
                else card.get("cover")?.asString ?: ""
            val duration = track.get("interval")?.asLong?.times(1000) ?: 0L
            val id = track.get("id")?.asString ?: mid
            com.melodyflow.app.model.Song(
                id = id, name = name, artist = singer, album = album,
                pic = pic, duration = duration, source = "tencent",
                url = "", lrc = "", mid = mid
            )
        } catch (_: Exception) { null }
    }

    // ponytail: 递归搜索 JSON 结构中包含 "mid" 字段的歌曲对象。天花板：O(n) 全扫描，但响应体积有限（~20KB）。
    private fun findTracksRecursive(element: com.google.gson.JsonElement): List<com.melodyflow.app.model.Song> {
        val result = mutableListOf<com.melodyflow.app.model.Song>()
        when {
            element.isJsonObject -> {
                val obj = element.asJsonObject
                // 检查是否是歌曲对象（含 mid + name/title）
                val mid = obj.get("mid")?.asString
                val name = obj.get("name")?.asString ?: obj.get("title")?.asString ?: obj.get("songname")?.asString
                if (mid != null && name != null) {
                    val singer = obj.getAsJsonArray("singer")?.joinToString("/") { it.asJsonObject.get("name")?.asString ?: "" }
                        ?: obj.get("singer_name")?.asString ?: ""
                    val album = obj.getAsJsonObject("album")?.get("name")?.asString ?: obj.get("album_name")?.asString ?: ""
                    val albumMid = obj.getAsJsonObject("album")?.get("mid")?.asString ?: obj.get("albummid")?.asString ?: ""
                    val pic = if (albumMid.isNotBlank()) "https://y.qq.com/music/photo_new/T002R300x300M000${albumMid}.jpg" else ""
                    val duration = obj.get("interval")?.asLong?.times(1000) ?: 0L
                    val id = obj.get("id")?.asString ?: obj.get("songid")?.asString ?: mid
                    result.add(com.melodyflow.app.model.Song(
                        id = id, name = name, artist = singer, album = album,
                        pic = pic, duration = duration, source = "tencent",
                        url = "", lrc = "", mid = mid
                    ))
                    return result // 歌曲 object 不再递归子字段
                }
                // 不是歌曲，递归子对象
                for ((_, v) in obj.entrySet()) {
                    result.addAll(findTracksRecursive(v))
                }
            }
            element.isJsonArray -> {
                for (item in element.asJsonArray) {
                    result.addAll(findTracksRecursive(item))
                }
            }
        }
        return result
    }
}
