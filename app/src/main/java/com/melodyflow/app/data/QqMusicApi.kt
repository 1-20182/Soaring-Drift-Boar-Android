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
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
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
            try {
                // CQ-7: execute().use{} 自动关闭响应，连接回流连接池，消除连接泄漏
                client.newCall(request).execute().use { resp ->
                    val body = resp.body?.string() ?: "{}"
                    android.util.Log.i(TAG, "search '$keyword' -> code=${resp.code}, len=${body.length}, preview=${body.take(200)}")
                    body
                }
            } catch (e: Exception) {
                android.util.Log.e(TAG, "search '$keyword' failed: ${e.message}", e)
                "{}"
            }
        }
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
    suspend fun getPlaylist(client: OkHttpClient, disstid: String, begin: Int = 0, num: Int = 100): String {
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
                    addProperty("song_begin", begin)
                    addProperty("song_num", num)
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
            client.newCall(request).execute().use { it.body?.string() } ?: "{}"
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
            val raw = client.newCall(request).execute().use { response ->
                response.body?.string() ?: ""
            }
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

    /**
     * ponytail: 从 cookie 提取 skey/p_skey 计算正确的 g_tk。
     * ptlogin2 扫码登录返回 p_skey，旧版接口返回 skey。
     * g_tk=5381 是未登录态，带登录态的请求必须用正确的 g_tk 否则接口拒绝授权。
     */
    private fun computeGtkFromCookie(cookie: String): Int {
        val skeyMatch = Regex("""(?:^|;\s*)p_skey=([^;]+)""").find(cookie)
            ?: Regex("""(?:^|;\s*)skey=([^;]+)""").find(cookie)
            ?: return 5381
        return computeGtk(skeyMatch.groupValues[1])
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
        // ponytail: 必须带 Cookie——账号查询是鉴权请求，musicuGet（GET 无 Cookie）会一直挂起不响应。
        // 根因：登录成功后卡在"正在获取登录信息"，原因即此请求没带刚换到的 cookie。
        return musicuGetWithAuth(client, data, cookie, "https://y.qq.com")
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
        client.newCall(request).execute().use { it.body?.string() } ?: "{}"
    }

    // ponytail: 带认证的歌单请求，需要 Cookie 才能拉取用户歌单内容
    private suspend fun musicuGetWithAuth(client: OkHttpClient, data: JsonObject, cookie: String, referer: String = "https://y.qq.com"): String = withContext(Dispatchers.IO) {
        val jsonStr = gson.toJson(data)
        val encodedData = java.net.URLEncoder.encode(jsonStr, "UTF-8")
        val gtk = computeGtkFromCookie(cookie)
        val url = "$MUSICU_URL?g_tk=$gtk&format=json&inCharset=utf8&outCharset=utf-8&data=$encodedData"
        val request = buildGetRequest(url, referer, cookie.ifBlank { null })
        client.newCall(request).execute().use { it.body?.string() } ?: "{}"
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
        val gtk = computeGtkFromCookie(cookie)
        val request = Request.Builder()
            .url("$MUSICU_URL?g_tk=$gtk&format=json&inCharset=utf8&outCharset=utf-8")
            .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36")
            .header("Referer", referer)
            .header("Cookie", cookie)
            .post(body)
            .build()
        client.newCall(request).execute().use { it.body?.string() } ?: "{}"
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
        // ponytail: ptlogin2 扫码登录可能返回空 p_uin（QQ Connect 流程副作用），
        // 但 pt2gguin 始终包含 o+QQ号。fallback 链: p_uin → uin → wxuin → pt2gguin
        val uinMatch = Regex("""(?:^|;\s*)p_uin=([^;]+)""").find(cookie)
            ?: Regex("""(?:^|;\s*)uin=([^;]+)""").find(cookie)
            ?: Regex("""(?:^|;\s*)wxuin=([^;]+)""").find(cookie)
            ?: Regex("""(?:^|;\s*)pt2gguin=([^;]+)""").find(cookie)
        val raw = uinMatch?.groupValues?.get(1) ?: ""
        val result = raw.trimStart('o', '_')
        android.util.Log.i(TAG, "extractUinFromCookie: raw='$raw', result='$result', cookieLen=${cookie.length}")
        return result
    }

    private fun extractAuthstFromCookie(cookie: String): String {
        // ponytail: ptlogin2 扫码返回 p_skey，作为 authst 后备（QQ 音乐 musicu 接口用 authst 鉴权）
        val match = Regex("""(?:^|;\s*)qqmusic_key=([^;]+)""").find(cookie)
            ?: Regex("""(?:^|;\s*)qm_keyst=([^;]+)""").find(cookie)
            ?: Regex("""(?:^|;\s*)authst=([^;]+)""").find(cookie)
            ?: Regex("""(?:^|;\s*)p_skey=([^;]+)""").find(cookie)
        return match?.groupValues?.get(1) ?: ""
    }

    // ===== 二维码登录（ptlogin2 协议）=====
    // ponytail: 借鉴 mouxiaoshi/qq-muisc-spider(Python) + jsososo/QQMusicApi(Node)，
    // 走腾讯统一 ptlogin2 协议（QQ空间/互联同源，稳定10+年），appid=716027609 是QQ音乐Web端OAuth硬编码。
    // 天花板：appid 理论上可变；升级路径：从 y.qq.com 登录页 HTML 自动抓 appid/daid。

    /** ptqrtoken 算法：hash33(qrsig)，复刻腾讯 JS */
    private fun hash33(s: String): Int {
        var e = 0
        for (i in s.indices) {
            e += (e shl 5) + s[i].code
        }
        return Int.MAX_VALUE and e
    }

    /** 获取二维码图片。返回 (pngBytes, qrsig) 或 null。 */
    suspend fun requestQrCode(client: OkHttpClient): Pair<ByteArray, String>? {
        return withContext(Dispatchers.IO) {
            try {
                // ponytail: pt_3rd_aid=100497308 必须带——这是 QQ 音乐电脑版网站快捷登录同款参数，
                // 缺它扫出来的码是『QQ 互联』通用授权而非 QQ 音乐登录码（curl 抓 href 比对确认）。
                // 出码带 pta 后，轮询必须同带 pta 且 u1 指向 graph.qq.com（见 pollQrStatus），否则 403。
                val url = "https://ssl.ptlogin2.qq.com/ptqrshow?appid=716027609&e=2&l=M&s=3&d=72&v=4&t=${java.util.Random().nextInt() and 0x7fffffff}&daid=383&pt_3rd_aid=100497308"
                val request = Request.Builder().url(url)
                    .header("Referer", "https://y.qq.com/")
                    .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36")
                    .build()
                client.newCall(request).execute().use { resp ->
                    val bytes = resp.body?.bytes() ?: return@use null
                    val qrsig = resp.headers("Set-Cookie")
                        .firstOrNull { it.startsWith("qrsig=") }
                        ?.substringAfter("qrsig=")
                        ?.substringBefore(";") ?: return@use null
                    if (bytes.isNotEmpty() && qrsig.isNotBlank()) Pair(bytes, qrsig) else null
                }
            } catch (e: Exception) {
                android.util.Log.e(TAG, "requestQrCode failed: ${e.message}", e)
                null
            }
        }
    }

    /** 轮询扫码状态。返回 QrStatus。 */
    suspend fun pollQrStatus(client: OkHttpClient, qrsig: String): QrStatus {
        return withContext(Dispatchers.IO) {
            try {
                val ptqrtoken = hash33(qrsig)
                val ts = System.currentTimeMillis() / 1000
                // ponytail: u1 指向 graph.qq.com/oauth2.0/login_jump（QQ 互联回调），而非 y.qq.com。
                // 腾讯已服务端封禁 u1=y.qq.com 的 ptqrlogin（一律 403），互联路线实测 200。
                // 扫码确认后走 QQ 互联授权，后续用 authorizeQqLogin 的 code 换 QQ 音乐正式 cookie。
                // u1=graph 时成功回调 URL 里含 ptsigx+uin（authorizeQqLogin 用它们走 check_sig）。
                val u1 = java.net.URLEncoder.encode("https://graph.qq.com/oauth2.0/login_jump", "UTF-8")
                val url = "https://ssl.ptlogin2.qq.com/ptqrlogin?ptqrtoken=$ptqrtoken&login_sig=&u1=$u1&ptredirect=0&h=1&t=1&g=1&from_ui=1&ptlang=2052&aid=716027609&daid=383&pt_3rd_aid=100497308&action=0-0-$ts&js_ver=21010623&js_type=1&pt_uistyle=40"
                val request = Request.Builder().url(url)
                    .header("Referer", "https://xui.ptlogin2.qq.com/")
                    .header("Cookie", "qrsig=$qrsig")
                    .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36")
                    .build()
                client.newCall(request).execute().use { resp ->
                    val body = resp.body?.string() ?: return@use QrStatus.WAITING
                    // ponytail: 每次打印 ptqrlogin 原始响应——定位「扫码后仍 WAITING」时服务器到底回了什么
                    //（6x=等待/65=过期/67=已扫/0=成功/其它=未知分支会落到 else→WAITING 且无日志）。短截避免刷屏
                    android.util.Log.i(TAG, "pollQrStatus raw http=${resp.code} len=${body.length} body=${body.take(110).replace("\"", "'")}")
                    // ptuiCB('66','0',...) 未扫 / ('67',...) 已扫待确认 / ('0',...,url) 成功
                    when {
                        body.contains("'66'") -> QrStatus.WAITING
                        body.contains("'67'") -> QrStatus.SCANNED
                        body.contains("'0'") -> {
                            // ponytail: ptuiCB('0','0','https://...','0','登录成功！',...)
                            // 正则 '([^']+)' 的 findAll 每个匹配的 groupValues[1] 才是引号内内容（不含引号）
                            // 之前误用 .value（=groupValues[0]，含引号）导致 URL 前多一个 '，OkHttp 解析失败
                            val urlMatch = Regex("""'([^']+)'""").findAll(body).toList()
                            val cbUrl = urlMatch.getOrNull(2)?.groupValues?.get(1) ?: ""
                            android.util.Log.i(TAG, "pollQrStatus SUCCESS: extractedUrl=$cbUrl")
                            QrStatus.SUCCESS(cbUrl)
                        }
                        body.contains("'65'") -> QrStatus.EXPIRED
                        else -> QrStatus.WAITING
                    }
                }
            } catch (e: Exception) {
                android.util.Log.e(TAG, "pollQrStatus failed: ${e.message}", e)
                QrStatus.WAITING
            }
        }
    }

    /**
     * QQ 互联授权链换正式 QQ 音乐 cookie（纯 HTTP，无 WebView）。扫码确认后调用。
     *
     * 四步：
     * 1. check_sig：手动跟随 callbackUrl（含 ptsigx+uin）重定向链，收集 Set-Cookie（主要是 p_skey）。
     * 2. authorize：POST graph.qq.com/oauth2.0/authorize，302 Location 里拿授权 code。
     * 3. QQLogin：POST u6.y.qq.com/cgi-bin/musics.fcg（QQConnectLogin.LoginServer/QQLogin）用 code 换 musickey/musicid。
     * 4. 拼装正式 cookie 字符串返回。
     *
     * ponytail: 老路线把 cookie 落在 y.qq.com 域，腾讯已服务端封禁 u1=y.qq.com 的 ptqrshow/ptqrlogin（一律 403）。
     * 互联路线 u1=graph.qq.com/oauth2.0/login_jump 实测 200，扫码确认走 QQ 互联授权，再用 code 换音乐 cookie，登录完成即刻返回。
     * Ceiling: callbackUrl 有 TTL，失效需重扫；升级路径：接 QQ 音乐开放平台 SDK。
     */
    suspend fun authorizeQqLogin(client: OkHttpClient, callbackUrl: String): String? {
        return withContext(Dispatchers.IO) {
            try {
                val ua = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
                val noRedirectClient = client.newBuilder()
                    .followRedirects(false)
                    .followSslRedirects(false)
                    .build()
                val cleanUrl = callbackUrl.trim().trim('\uFEFF', '\uFFFD', '\u200B', '\u00A0')

                // ---- Step 1: check_sig —— 手动跟随重定向链收集 p_skey/uin ----
                // 出码带 pt_3rd_aid 且 u1=graph 时，ptqrlogin 成功回调即 check_sig 入口 URL。
                val collectedCookies = mutableMapOf<String, String>()
                var currentUrl = cleanUrl.toHttpUrlOrNull()
                    ?: run { android.util.Log.e(TAG, "authorizeQqLogin: invalid callback URL"); return@withContext null }
                var done = false
                for (hop in 0 until 10) {
                    if (done) break
                    val ck = collectedCookies.entries.joinToString("; ") { "${it.key}=${it.value}" }
                    val req = Request.Builder().url(currentUrl)
                        .header("Referer", "https://xui.ptlogin2.qq.com/")
                        .header("User-Agent", ua)
                        .apply { if (ck.isNotEmpty()) header("Cookie", ck) }
                        .build()
                    noRedirectClient.newCall(req).execute().use { r ->
                        // ponytail: 只收非空值——ptlogin2 会先设 p_uin 再清空（过期删除），空值覆盖会失配 extractUinFromCookie
                        r.headers("Set-Cookie").forEach { c ->
                            val kv = c.substringBefore(";")
                            val eqIdx = kv.indexOf('=')
                            if (eqIdx > 0) {
                                val value = kv.substring(eqIdx + 1)
                                if (value.isNotEmpty()) collectedCookies[kv.substring(0, eqIdx)] = value
                            }
                        }
                        android.util.Log.i(TAG, "check_sig hop$hop: http=${r.code} cookies=${collectedCookies.keys}")
                        // ponytail: p_skey 一到手即停，不跟随 check_sig 的 302 重定向链（跳 graph login_jump 会挂起/慢，
                        // 本键已在首跳收集到）。与参考实现(_authorize_qq_qr)一致：只读 check_sig 单次响应的 cookie 即去 authorize。
                        val hasPskey = collectedCookies.containsKey("p_skey") || collectedCookies.containsKey("skey")
                        if (hasPskey) {
                            done = true
                        } else if (r.code in 301..399) {
                            val loc = r.header("Location")
                            val next = loc?.let { currentUrl.resolve(it) }
                            if (next != null) currentUrl = next else done = true
                        } else done = true
                    }
                }
                val pSkey = collectedCookies["p_skey"] ?: collectedCookies["skey"] ?: ""
                if (pSkey.isBlank()) {
                    android.util.Log.w(TAG, "authorizeQqLogin: no p_skey after check_sig, keys=${collectedCookies.keys}")
                    return@withContext null
                }
                val gtk = computeGtk(pSkey)

                // ---- Step 2: authorize —— 换授权 code ----
                val form = okhttp3.FormBody.Builder()
                    .add("response_type", "code")
                    .add("client_id", "100497308")
                    .add("redirect_uri", "https://y.qq.com/portal/wx_redirect.html?login_type=1&surl=https%3A%2F%2Fy.qq.com%2F%23&use_customer_cb=0")
                    .add("scope", "")
                    .add("state", "state")
                    .add("switch", "")
                    .add("from_ptlogin", "1")
                    .add("src", "1")
                    .add("update_auth", "1")
                    .add("openapi", "80901010")
                    .add("g_tk", gtk.toString())
                    .add("auth_time", (System.currentTimeMillis() / 1000).toString())
                    .add("ui", java.util.UUID.randomUUID().toString())
                    .build()
                val authReq = Request.Builder()
                    .url("https://graph.qq.com/oauth2.0/authorize")
                    .header("Referer", "https://graph.qq.com/")
                    .header("User-Agent", ua)
                    .header("Cookie", collectedCookies.entries.joinToString("; ") { "${it.key}=${it.value}" })
                    .post(form)
                    .build()
                var authCode: String? = null
                noRedirectClient.newCall(authReq).execute().use { r ->
                    val loc = r.header("Location")
                    android.util.Log.i(TAG, "authorize http=${r.code} location=${loc?.take(130)}")
                    authCode = loc?.let { Regex("[?&]code=([^&#]+)").find(it)?.groupValues?.get(1) }
                }
                if (authCode.isNullOrBlank()) {
                    android.util.Log.w(TAG, "authorizeQqLogin: no code in authorize redirect")
                    return@withContext null
                }

                // ---- Step 3: QQLogin —— 用 code 换正式音乐 cookie ----
                val data = JsonObject().apply {
                    add("comm", JsonObject().apply {
                        addProperty("g_tk", 0)
                        addProperty("uin", 0)
                        addProperty("format", "json")
                        addProperty("inCharset", "utf-8")
                        addProperty("outCharset", "utf-8")
                        addProperty("notice", 0)
                        addProperty("platform", "h5")
                        addProperty("needNewCode", 1)
                        addProperty("ct", 23)
                        addProperty("cv", 0)
                        // ponytail: QQ 互联授权登录必须标 tmeLoginType=2，缺失时 QQLogin 返回 code=2000 无 data。
                        // 与 qqmusicapi-python 的 _authorize_qq_qr 一致（comm={"tmeLoginType":2}）。此前 code=2000 即缺此字段。
                        addProperty("tmeLoginType", 2)
                    })
                    add("req_0", JsonObject().apply {
                        addProperty("module", "QQConnectLogin.LoginServer")
                        addProperty("method", "QQLogin")
                        add("param", JsonObject().apply { addProperty("code", authCode) })
                    })
                }
                val req = Request.Builder()
                    // ponytail: QQLogin 必须走无签名的 musicu.fcg（u.y.qq.com/cgi-bin/musicu.fcg）。
                    // 参考实现 build_api_kwargs：sign=false→musicu.fcg，sign=true 才走 musics.fcg。
                    // 之前打到 u6.y.qq.com/cgi-bin/musics.fcg（签名端点）发无签名 JSON → 一律 code=2000。
                    .url("https://u.y.qq.com/cgi-bin/musicu.fcg")
                    .header("User-Agent", ua)
                    .header("Referer", "https://y.qq.com/")
                    .header("Content-Type", "application/json")
                    .post(gson.toJson(data).toRequestBody("application/json".toMediaType()))
                    .build()
                val raw = client.newCall(req).execute().use { it.body?.string() } ?: return@withContext null
                android.util.Log.i(TAG, "QQLogin raw=${raw.take(220)}")
                val json = gson.fromJson(raw.trimStart('\uFEFF', '\uFFFD', ' '), JsonObject::class.java)
                val idata = json?.getAsJsonObject("req_0")?.getAsJsonObject("data")
                    ?: run { android.util.Log.w(TAG, "QQLogin no data in response: ${raw.take(160)}"); return@withContext null }
                val musickey = idata.get("musickey")?.asString ?: ""
                val musicid = idata.get("musicid")?.asString ?: ""
                if (musickey.isBlank() || musicid.isBlank()) {
                    android.util.Log.w(TAG, "QQLogin no musickey/musicid: ${raw.take(160)}")
                    return@withContext null
                }
                val cookie = buildMusicCookie(
                    musickey, musicid,
                    idata.get("refresh_key")?.asString ?: "",
                    idata.get("encryptUin")?.asString ?: ""
                )
                android.util.Log.i(TAG, "authorizeQqLogin done: musicid=$musicid cookieLen=${cookie.length}")
                cookie
            } catch (e: Exception) {
                android.util.Log.e(TAG, "authorizeQqLogin failed: ${e.message}", e)
                null
            }
        }
    }

    /** 用 QQ 互联授权拿到的 musickey/musicid 拼装 QQ 音乐正式 cookie（qm_keyst/qqmusic_key/uin/euin…）。 */
    private fun buildMusicCookie(musickey: String, musicid: String, refreshKey: String, encryptUin: String): String {
        val parts = mutableListOf<String>()
        fun put(k: String, v: String) { if (v.isNotBlank()) parts.add("$k=$v") }
        put("qm_keyst", musickey)
        put("qqmusic_key", musickey)
        put("p_lskey", musickey)
        put("uin", "o$musicid")
        put("wxuin", "o$musicid")
        put("euin", encryptUin)
        put("refresh_key", refreshKey)
        return parts.joinToString("; ")
    }

    sealed class QrStatus {
        object WAITING : QrStatus()
        object SCANNED : QrStatus()
        object EXPIRED : QrStatus()
        data class SUCCESS(val callbackUrl: String) : QrStatus()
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
                    // ponytail: QQ搜索API的 albumname/albummid 是直接字符串字段，不是嵌套对象
                    // 旧代码用 getAsJsonObject(...).get("name") 会抛 IllegalStateException 导致全部解析失败
                    val album = s.get("albumname")?.asString
                        ?: s.getAsJsonObject("album")?.get("name")?.asString ?: ""
                    val albumMid = s.get("albummid")?.asString
                        ?: s.getAsJsonObject("album")?.get("mid")?.asString ?: ""
                    val pic = if (albumMid.isNotBlank()) "https://y.gtimg.cn/music/photo_new/T002R300x300M000${albumMid}.jpg" else ""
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
            android.util.Log.d("QqMusicApi", "parseSongUrl: mid=$mid, purl=${purl.take(20)}, sipCount=${data?.getAsJsonArray("sip")?.size()}")
            // ponytail: purl 为空说明无权播放全曲（未登录/非VIP），旧代码用 vkey 拼 C400 试听 URL（~30s 片段），
            // 导致播 45s 后 onCompletion 自动切歌。返回 null 触发跨源回退找全曲。
            if (purl.isBlank()) {
                android.util.Log.w("QqMusicApi", "parseSongUrl: empty purl for $mid (no auth/VIP), returning null to avoid trial URL")
                return null
            }
            val sip = data?.getAsJsonArray("sip")?.firstOrNull()?.asString ?: "https://dl.stream.qqmusic.qq.com/"
            // ponytail: Android 9+ 禁止明文 HTTP，QQ API 可能返回 http:// 前缀
            val safeSip = sip.replace("http://", "https://")
            "$safeSip$purl"
        } catch (e: Exception) { android.util.Log.w("QqMusicApi", "parseSongUrl failed for $mid", e); null }
    }

    // ponytail: QQ 直连获取播放 URL——走 musicu.fcg 的 music.vkey.Get 模块换 vkey+purl
    // 天花板：匿名请求只能拿到免费歌曲的 purl，VIP 歌曲需 Cookie 鉴权（purl 为空时返回 null 触发跨源回退）
    suspend fun getSongUrl(client: OkHttpClient, mid: String): String? {
        return withContext(Dispatchers.IO) {
            try {
                val cookie = QqAuthManager.getCookie()
                val uin = extractUinFromCookie(cookie)
                val comm = buildComm(uin, getAuthst())
                val data = JsonObject().apply {
                    add("req_0", JsonObject().apply {
                        addProperty("module", "music.vkey.Get")
                        addProperty("method", "CgiGetVkey")
                        add("param", JsonObject().apply {
                            add("filename", com.google.gson.JsonArray().apply {
                                add("M500$mid.mp3")
                                add("C400$mid.m4a")
                            })
                            addProperty("guid", "10000")
                            addProperty("songmid", mid)
                            addProperty("songtype", 0)
                            addProperty("uin", uin.ifBlank { "0" })
                            addProperty("loginflag", if (uin.isNotBlank()) 1 else 0)
                            addProperty("platform", "20")
                        })
                    })
                    add("comm", comm)
                }
                val raw = musicuPostWithAuth(client, data, cookie)
                parseSongUrl(raw, mid)
            } catch (e: Exception) {
                android.util.Log.w("QqMusicApi", "getSongUrl failed for mid=$mid: ${e.message}")
                null
            }
        }
    }

    fun parsePlaylist(raw: String): List<com.melodyflow.app.model.Song> {
        return parsePlaylistWithTotal(raw).first
    }

    // ponytail: 返回 (songs, totalSongCount) 用于分页循环
    fun parsePlaylistWithTotal(raw: String): Pair<List<com.melodyflow.app.model.Song>, Int> {
        return try {
            val json = gson.fromJson(raw.trimStart('\uFEFF', '\uFFFD', ' '), JsonObject::class.java)
            val reqData = json?.getAsJsonObject("req_0")?.getAsJsonObject("data")
            // ponytail: directList(data.songlist) 是完整歌曲列表，dirinfo.songlist 通常只有1首(封面用)；优先 directList
            val dirInfo = reqData?.getAsJsonObject("dirinfo")
            val dirList = dirInfo?.getAsJsonArray("songlist")
            val directList = reqData?.getAsJsonArray("songlist")
            val list = if (directList != null && directList.size() > 0) directList else dirList ?: return Pair(emptyList(), 0)
            // ponytail: 从 dirinfo.songnum 获取总歌曲数
            val total = dirInfo?.get("songnum")?.asInt ?: list.size()
            val songs = list.mapNotNull { element ->
                try {
                    val s = element.asJsonObject
                    val mid = s.get("mid")?.asString ?: return@mapNotNull null
                    val name = s.get("name")?.asString ?: s.get("title")?.asString ?: ""
                    val singer = s.getAsJsonArray("singer")?.joinToString("/") { it.asJsonObject.get("name")?.asString ?: "" } ?: ""
                    val album = s.getAsJsonObject("album")?.get("name")?.asString ?: ""
                    val albumMid = s.getAsJsonObject("album")?.get("mid")?.asString ?: ""
                    val pic = if (albumMid.isNotBlank()) "https://y.gtimg.cn/music/photo_new/T002R300x300M000${albumMid}.jpg" else ""
                    val duration = s.get("interval")?.asLong?.times(1000) ?: 0L
                    val id = s.get("id")?.asString ?: mid
                    com.melodyflow.app.model.Song(
                        id = id, name = name, artist = singer, album = album,
                        pic = pic, duration = duration, source = "tencent",
                        url = "", lrc = "", mid = mid
                    )
                } catch (e: Exception) { android.util.Log.w("QqMusicApi", "parsePlaylist item failed", e); null }
            }
            Pair(songs, total)
        } catch (e: Exception) { android.util.Log.e("QqMusicApi", "parsePlaylist failed", e); Pair(emptyList(), 0) }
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
                // ponytail: mid 为空的歌曲无法播放（getSongUrl 依赖 mid 换 vkey），跳过而非塞空串
                val mid = midMap[songId] ?: return@mapNotNull null
                val name = s.get("title")?.asString ?: ""
                val singer = s.get("singerName")?.asString ?: ""
                val albumMid = s.get("albumMid")?.asString ?: ""
                val pic = s.get("cover")?.asString?.replace("http://", "https://")
                    ?: if (albumMid.isNotBlank()) "https://y.gtimg.cn/music/photo_new/T002R300x300M000${albumMid}.jpg" else ""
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
            val raw = client.newCall(request).execute().use { it.body?.string() } ?: return@withContext emptyMap()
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
            val raw = client.newCall(request).execute().use { it.body?.string() } ?: return@withContext emptyMap()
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
                    val pic = if (albumMid.isNotBlank()) "https://y.gtimg.cn/music/photo_new/T002R300x300M000${albumMid}.jpg" else ""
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
            val pic = if (albumMid.isNotBlank()) "https://y.gtimg.cn/music/photo_new/T002R300x300M000${albumMid}.jpg"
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
                    val pic = if (albumMid.isNotBlank()) "https://y.gtimg.cn/music/photo_new/T002R300x300M000${albumMid}.jpg" else ""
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
