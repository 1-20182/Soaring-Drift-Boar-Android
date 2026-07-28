package com.melodyflow.app.data

import android.util.Base64
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * ponytail: QQ音乐内部 API，参考 jsososo/QQMusicApi (GitHub 1300+ stars)。
 * 所有请求走 musicu.fcg 或 c.y.qq.com 旧接口。
 * 天花板：内部 API 未公开文档，可能变更；升级路径：接入 QQ 音乐开放平台 SDK（需商业合作）。
 */
object QqMusicApi {

    private const val MUSICU_URL = "https://u.y.qq.com/cgi-bin/musicu.fcg"
    private const val TAG = "QqMusicApi"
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

    // ===== 用户"我喜欢"歌曲 =====
    // ponytail: 后备方法——当 PlaylistBaseRead 未返回"我喜欢"歌单时使用。
    // 注意：disstid 参数应为真实歌单 ID，dirId=201 不是有效的 disstid。
    // 此方法使用 music.srfDissInfo.aiDissInfo 的 dirid 参数模式（非 disstid 模式），
    // 传入 dirid=201 表示"我喜欢"目录。实际测试中 disstid 和 dirid 混用可能有差异。
    // 天花板：需要登录 Cookie，否则返回空；升级路径：优先使用 PlaylistBaseRead 返回的真实 tid
    suspend fun getMyFavorite(client: OkHttpClient, begin: Int = 0, num: Int = 200): String {
        val cookie = QqAuthManager.getCookie()
        val uin = extractUinFromCookie(cookie)
        val authst = getAuthst()
        val data = JsonObject().apply {
            add("req_0", JsonObject().apply {
                addProperty("module", "music.srfDissInfo.aiDissInfo")
                addProperty("method", "uniform_get_Dissinfo")
                add("param", JsonObject().apply {
                    // ponytail: 先尝试用 dirid=201（"我喜欢"目录）作为 disstid
                    // 如果返回空，MusicRepository 会回退到其他方式
                    addProperty("disstid", 201L)
                    addProperty("onlysonglist", 0)
                    addProperty("song_begin", begin)
                    addProperty("song_num", num)
                    addProperty("userinfo", 1)
                    addProperty("orderlist", 1)
                })
            })
            add("comm", buildComm(uin, authst))
        }
        return if (cookie.isNotBlank()) musicuGetWithAuth(client, data, cookie, "https://y.qq.com/n/ryqq/") else musicuGet(client, data)
    }

    // ===== 添加歌曲到"我喜欢" =====
    // ponytail: 使用 music.musicasset.PlaylistDetailWrite.AddSonglist，dirId=201 是"我喜欢"
    // songId 是数字 ID（非 songmid），需要传入 songs 的数字 ID 列表
    // 天花板：单次调用可添加多首（v_songInfo 数组），但 API 可能限制数量；升级路径：分批添加
    suspend fun addSongsToFavorite(client: OkHttpClient, songIds: List<Long>, cookie: String): Boolean {
        return addSongsToPlaylist(client, 201L, songIds, cookie)
    }

    // ===== 添加歌曲到指定歌单 =====
    // ponytail: dirId=201 是"我喜欢"，自建歌单的 dirId 通过 getUserPlaylists 获取
    suspend fun addSongsToPlaylist(client: OkHttpClient, dirId: Long, songIds: List<Long>, cookie: String): Boolean {
        if (cookie.isBlank() || songIds.isEmpty()) return false
        val uin = extractUinFromCookie(cookie)
        val authst = extractAuthstFromCookie(cookie)
        val songInfoArray = JsonArray()
        for (sid in songIds) {
            songInfoArray.add(JsonObject().apply {
                addProperty("songType", 0)
                addProperty("songId", sid)
            })
        }
        val data = JsonObject().apply {
            add("music.musicasset.PlaylistDetailWrite", JsonObject().apply {
                addProperty("method", "AddSonglist")
                addProperty("module", "music.musicasset.PlaylistDetailWrite")
                add("param", JsonObject().apply {
                    addProperty("dirId", dirId)
                    add("v_songInfo", songInfoArray)
                })
            })
            add("comm", buildComm(uin, authst))
        }
        return try {
            val raw = musicuPostWithAuth(client, data, cookie, "https://y.qq.com/n/ryqq/")
            val json = gson.fromJson(raw.trimStart('\uFEFF', '\uFFFD', ' '), JsonObject::class.java)
            val writeResult = json?.getAsJsonObject("music.musicasset.PlaylistDetailWrite")
            val code = writeResult?.get("code")?.asInt ?: -1
            if (code != 0) {
                android.util.Log.w(TAG, "addSongsToPlaylist failed: dirId=$dirId, code=$code")
                false
            } else {
                true
            }
        } catch (e: Exception) {
            android.util.Log.w(TAG, "addSongsToPlaylist error: dirId=$dirId", e)
            false
        }
    }

    // ===== 创建歌单 =====
    // ponytail: 双路径策略 — 先尝试 fcg 接口，失败后尝试 musicu CreateDir
    // 返回新歌单的 dirId（Long），失败返回 null
    // 天花板：两种接口都可能因认证问题失败；升级路径：QQ 音乐开放平台 SDK
    suspend fun createPlaylist(client: OkHttpClient, name: String, cookie: String): Long? {
        if (cookie.isBlank()) return null
        val uin = extractUinFromCookie(cookie)
        val authst = extractAuthstFromCookie(cookie)
        val gTk = computeGtk(authst)

        // 路径1: fcg 接口
        val fcgResult = tryCreatePlaylistFcg(client, name, cookie, gTk)
        if (fcgResult != null && fcgResult > 0) {
            return fcgResult
        }

        // 路径2: musicu CreateDir
        val musicuResult = tryCreatePlaylistMusicu(client, name, cookie, uin, authst, gTk)
        if (musicuResult != null && musicuResult > 0) {
            return musicuResult
        }

        // 路径3: 从已有歌单中查找
        android.util.Log.w(TAG, "createPlaylist: all methods failed, trying fallback lookup")
        return try {
            delay(1000)
            val found = findPlaylistByName(client, uin, cookie, name)
            found?.second
        } catch (_: Exception) { null }
    }

    private suspend fun tryCreatePlaylistFcg(client: OkHttpClient, name: String, cookie: String, gTk: Int): Long? = withContext(Dispatchers.IO) {
        try {
            val formBody = okhttp3.FormBody.Builder()
                .add("songlistname", name)
                .build()
            val request = okhttp3.Request.Builder()
                .url("https://c.y.qq.com/splcloud/fcgi-bin/create_playlist.fcg?g_tk=$gTk")
                .post(formBody)
                .header("Cookie", cookie)
                .header("Referer", "https://y.qq.com/portal/profile.html")
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
                .header("Content-Type", "application/x-www-form-urlencoded")
                .build()
            val response = client.newCall(request).execute()
            val raw = response.body?.string() ?: ""
            android.util.Log.d(TAG, "createPlaylist fcg raw: ${raw.take(500)}")
            val jsonStr = extractJsonFromScript(raw)
            val json = gson.fromJson(jsonStr, JsonObject::class.java)
            val code = json?.get("code")?.asInt ?: -1
            val dirId = json?.get("dirid")?.asLong ?: json?.get("dirId")?.asLong ?: -1L
            if ((code == 0 || code == 1) && dirId > 0) {
                android.util.Log.d(TAG, "createPlaylist fcg ok: name=$name, dirId=$dirId")
                dirId
            } else {
                android.util.Log.w(TAG, "createPlaylist fcg failed: code=$code, dirId=$dirId")
                null
            }
        } catch (e: Exception) {
            android.util.Log.w(TAG, "createPlaylist fcg error: ${e.message}")
            null
        }
    }

    private suspend fun tryCreatePlaylistMusicu(client: OkHttpClient, name: String, cookie: String, uin: String, authst: String, gTk: Int): Long? = withContext(Dispatchers.IO) {
        try {
            val data = JsonObject().apply {
                add("music.musicasset.PlaylistDetailWrite", JsonObject().apply {
                    addProperty("method", "CreateDir")
                    addProperty("module", "music.musicasset.PlaylistDetailWrite")
                    add("param", JsonObject().apply {
                        addProperty("dirName", name)
                    })
                })
                add("comm", JsonObject().apply {
                    addProperty("ct", 24)
                    addProperty("cv", 0)
                    addProperty("uin", uin)
                    addProperty("format", "json")
                    addProperty("g_tk", gTk)
                    if (authst.isNotBlank()) addProperty("authst", authst)
                })
            }
            val raw = musicuPostWithAuth(client, data, cookie, "https://y.qq.com/n/ryqq/")
            android.util.Log.d(TAG, "createPlaylist musicu raw: ${raw.take(500)}")
            val json = gson.fromJson(raw.trimStart('\uFEFF', '\uFFFD', ' '), JsonObject::class.java)
            val writeResult = json?.getAsJsonObject("music.musicasset.PlaylistDetailWrite")
            val code = writeResult?.get("code")?.asInt ?: -1
            if (code == 0) {
                val dirId = writeResult?.getAsJsonObject("data")?.get("dirId")?.asLong ?: -1L
                android.util.Log.d(TAG, "createPlaylist musicu ok: name=$name, dirId=$dirId")
                dirId
            } else {
                android.util.Log.w(TAG, "createPlaylist musicu failed: code=$code")
                null
            }
        } catch (e: Exception) {
            android.util.Log.w(TAG, "createPlaylist musicu error: ${e.message}")
            null
        }
    }

    /** 从 <script> 包裹的回调中提取 JSON，如 addDirCallback({...}) */
    private fun extractJsonFromScript(raw: String): String {
        if (!raw.trimStart().startsWith("<")) return raw.trimStart('\uFEFF', '\uFFFD', ' ')
        val match = Regex("""\{[^}]+\}""").find(raw)
        return match?.value ?: raw.trimStart('\uFEFF', '\uFFFD', ' ')
    }

    /** 计算 QQ 音乐 g_tk（基于 qqmusic_key 的哈希） */
    private fun computeGtk(key: String): Int {
        var hash = 5381
        for (ch in key) {
            hash += (hash shl 5) + ch.code
        }
        return hash and 0x7fffffff
    }

    // ===== 查找用户歌单中指定名称的歌单 =====
    // 返回 (tid, dirId) 对，未找到返回 null
    suspend fun findPlaylistByName(client: OkHttpClient, uin: String, cookie: String, name: String): Pair<String, Long>? {
        val raw = getUserPlaylists(client, uin, cookie)
        return try {
            val json = gson.fromJson(raw.trimStart('\uFEFF', '\uFFFD', ' '), JsonObject::class.java)
            val playlists = json?.getAsJsonObject("music.musicasset.PlaylistBaseRead")
                ?.getAsJsonObject("data")
                ?.getAsJsonArray("v_playlist")
                ?: return null
            for (element in playlists) {
                val p = element.asJsonObject
                val dirName = p.get("dirName")?.asString ?: p.get("title")?.asString ?: ""
                if (dirName == name) {
                    val tid = p.get("tid")?.asString ?: continue
                    val dirId = p.get("dirId")?.asLong ?: continue
                    return Pair(tid, dirId)
                }
            }
            null
        } catch (_: Exception) { null }
    }

    // ===== 用户歌单列表（新接口）=====
    // ponytail: 用 music.musicasset.PlaylistBaseRead 替代旧 fcg_user_created_diss
    // 新接口返回 v_playlist 数组，包含 dirId=201 的"我喜欢"歌单（tid 为真实歌单 ID）
    // 旧接口不返回"我喜欢"，且返回格式不一致
    suspend fun getUserPlaylists(client: OkHttpClient, uin: String, cookie: String): String {
        val authst = extractAuthstFromCookie(cookie)
        val data = JsonObject().apply {
            add("music.musicasset.PlaylistBaseRead", JsonObject().apply {
                addProperty("method", "GetPlaylistByUin")
                addProperty("module", "music.musicasset.PlaylistBaseRead")
                add("param", JsonObject().apply {
                    addProperty("uin", uin)
                })
            })
            add("comm", buildComm(uin, authst))
        }
        return if (cookie.isNotBlank()) musicuPostWithAuth(client, data, cookie, "https://y.qq.com/n/ryqq/") else musicuGet(client, data)
    }

    // ponytail: 解析新接口 getUserPlaylists 返回的歌单列表
    fun parseUserPlaylists(raw: String): List<com.melodyflow.app.model.Chart> {
        return try {
            val json = gson.fromJson(raw.trimStart('\uFEFF', '\uFFFD', ' '), JsonObject::class.java)
            // 新接口返回格式：music.musicasset.PlaylistBaseRead.data.v_playlist
            val playlistData = json?.getAsJsonObject("music.musicasset.PlaylistBaseRead")
                ?.getAsJsonObject("data")
                ?.getAsJsonArray("v_playlist")
                ?: return emptyList()
            playlistData.mapNotNull { element ->
                try {
                    val p = element.asJsonObject
                    val tid = p.get("tid")?.asString ?: return@mapNotNull null
                    val name = p.get("dirName")?.asString ?: p.get("title")?.asString ?: ""
                    val dirId = p.get("dirId")?.asLong ?: 0
                    val songNum = p.get("songNum")?.asInt ?: 0
                    // ponytail: dirId=201 是"我喜欢"歌单
                    val displayName = if (dirId == 201L) "我喜欢" else name
                    com.melodyflow.app.model.Chart(tid, displayName, "tencent").also {
                        it.isPlaylist = true
                        it.picUrl = p.get("coverImgUrl")?.asString ?: ""
                    }
                } catch (_: Exception) { null }
            }
        } catch (_: Exception) { emptyList() }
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
    // ponytail: id=99 是个性电台（猜你喜欢），id=101 是随心听（无需登录即可用）
    // id=99 必须带有效 Cookie 才能拿到个性化推荐，否则返回 code:1000 + tracks:null
    // 当 id=99 失败时自动回退到 id=101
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

    // ponytail: POST 请求 musicu.fcg — 新接口（如 PlaylistBaseRead）需要 POST 而非 GET
    private suspend fun musicuPostWithAuth(client: OkHttpClient, data: JsonObject, cookie: String, referer: String = "https://y.qq.com"): String = withContext(Dispatchers.IO) {
        val jsonStr = gson.toJson(data)
        val body = jsonStr.toRequestBody("application/json".toMediaType())
        val request = Request.Builder()
            .url("$MUSICU_URL?g_tk=5381&format=json&inCharset=utf8&outCharset=utf-8")
            .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36")
            .header("Referer", referer)
            .header("Cookie", cookie)
            .post(body)
            .build()
        client.newCall(request).execute().body?.string() ?: "{}"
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

    // ponytail: 通过 songmid 批量获取数字 songId — 反向同步需要数字 ID 调用 AddSonglist
    suspend fun batchFetchSongIds(client: OkHttpClient, songMids: List<String>): Map<String, Long> = withContext(Dispatchers.IO) {
        if (songMids.isEmpty()) return@withContext emptyMap()
        try {
            val midsParam = songMids.joinToString(",")
            val url = "https://c.y.qq.com/v8/fcg-bin/fcg_play_single_song.fcg?songmid=$midsParam&platform=yqq&format=json"
            val request = buildGetRequest(url, "https://y.qq.com")
            val raw = client.newCall(request).execute().body?.string() ?: return@withContext emptyMap()
            val json = gson.fromJson(raw.trimStart('\uFEFF', '\uFFFD', ' '), JsonObject::class.java)
            val arr = json?.getAsJsonArray("data") ?: return@withContext emptyMap()
            val map = mutableMapOf<String, Long>()
            for (item in arr) {
                val s = item.asJsonObject
                val mid = s.get("mid")?.asString ?: continue
                val id = s.get("id")?.asLong ?: continue
                map[mid] = id
            }
            map
        } catch (e: Exception) { android.util.Log.w("QqMusicApi", "batchFetchSongIds failed", e); emptyMap() }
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
            val songlistObj = json?.getAsJsonObject("songlist")
            // ponytail: code=1000 表示需要登录才能获取推荐，返回空让调用方回退
            val songlistCode = songlistObj?.get("code")?.asInt ?: -1
            if (songlistCode != 0) {
                android.util.Log.w("QqMusicApi", "getRadio returned code=$songlistCode, tracks may be null")
                return emptyList()
            }
            val data = songlistObj?.getAsJsonObject("data")
            // ponytail: 个性电台返回 "tracks"，不是 "track_list"；tracks 可能为 null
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
    // ponytail: 每日推荐 API 返回歌单卡片（v_card, jumptype=10014），不是单首歌曲
    // 返回歌单 ID 列表（disstid），调用方需二次请求获取歌曲
    fun parseDailyRecommend(raw: String): List<com.melodyflow.app.model.Song> {
        return try {
            val json = gson.fromJson(raw.trimStart('\uFEFF', '\uFFFD', ' '), JsonObject::class.java)
            val req1Data = json?.getAsJsonObject("req_1")?.getAsJsonObject("data")
            val shelf = req1Data?.getAsJsonArray("v_shelf") ?: return emptyList()
            val songs = mutableListOf<com.melodyflow.app.model.Song>()
            for (shelfItem in shelf) {
                val niches = shelfItem.asJsonObject?.getAsJsonArray("v_niche") ?: continue
                for (nicheItem in niches) {
                    val cards = nicheItem.asJsonObject?.getAsJsonArray("v_card") ?: continue
                    for (cardItem in cards) {
                        val card = cardItem.asJsonObject
                        // 先尝试直接提取歌曲（某些卡片内嵌 inner_track）
                        val track = card.getAsJsonObject("inner_track")
                        if (track != null && track.has("mid")) {
                            parseCardToSong(card)?.let { songs.add(it) }
                            continue
                        }
                        // 歌单卡片（jumptype=10014, type=500）→ 提取歌单 ID 作为占位
                        val jumptype = card.get("jumptype")?.asInt ?: 0
                        val cardType = card.get("type")?.asInt ?: 0
                        val cardId = card.get("id")?.asString ?: ""
                        val title = card.get("title")?.asString ?: ""
                        val cover = card.get("cover")?.asString ?: ""
                        if (jumptype == 10014 && cardId.isNotBlank()) {
                            // ponytail: 把歌单 ID 包装成 Song 占位，source="tencent_playlist"
                            // 调用方识别后取歌单详情获取真实歌曲
                            songs.add(com.melodyflow.app.model.Song(
                                id = cardId, name = title, artist = "", album = "",
                                pic = cover, duration = 0, source = "tencent_playlist",
                                url = "", lrc = "", mid = ""
                            ))
                        }
                    }
                }
            }
            songs
        } catch (e: Exception) {
            android.util.Log.w("QqMusicApi", "parseDailyRecommend failed: ${e.message}")
            emptyList()
        }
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
