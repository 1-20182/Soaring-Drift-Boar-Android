package com.melodyflow.app.data

import android.content.Context
import android.util.Base64
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.melodyflow.app.db.*
import com.melodyflow.app.model.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Cache
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.HttpException
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.converter.scalars.ScalarsConverterFactory
import java.io.File
import java.security.Key
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

sealed class ApiResult<out T> {
    data class Success<T>(val data: T) : ApiResult<T>()
    data class Error(val exception: Exception) : ApiResult<Nothing>()
    data object Loading : ApiResult<Nothing>()
}

/** ponytail: 跨源音质对比结果——从 URL 特征推断音质等级（非精确比特率） */
data class QualityInfo(
    val source: MusicSource,
    val available: Boolean,
    val qualityLabel: String,
    val bitrate: Int,
    val url: String?
)

class MusicRepository private constructor(context: Context) {

    private val db = MusicDatabase.getInstance(context)
    // D1: 收藏+历史集群已拆至 LibraryRepository（MusicRepository 保留同名方法委托，调用方零改动）
    private val libraryRepo = LibraryRepository(db)
    private val cacheManager = CacheManager.getInstance(context)
    private val gson = Gson()

    // ============================================================
    // Pending playlist state (replaces SongListHolder static variable)
    // ============================================================

    private val _pendingPlaylist = MutableStateFlow<List<Song>?>(null)
    val pendingPlaylistFlow: StateFlow<List<Song>?> = _pendingPlaylist.asStateFlow()

    fun setPendingPlaylist(songs: List<Song>?) {
        _pendingPlaylist.value = songs
    }

    fun getPendingPlaylist(): List<Song>? = _pendingPlaylist.value

    init {
        MusicSourceManager.init(context)
    }

    private val chartCache = java.util.concurrent.ConcurrentHashMap<String, Pair<List<Song>, Long>>()
    private val chartCacheValidityMs = 5 * 60 * 1000L
    private val CHART_CACHE_MAX = 200 // 有界 LRU：防止长时间运行 chartCache 无限增长导致内存压力（对齐桌面 METING_CACHE_MAX）
    // 2026-09-25：封面专用缓存（"server:id" → 图片 URL）。空串也会写入，用于记录"取过但没拿到"，
    // 避免失败项被反复重试；配合 [chartCoverInFlight] 把并发的同一 id 合流成一次真实请求。
    private val chartCoverCache = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val chartCoverInFlight = java.util.concurrent.ConcurrentHashMap<String, CompletableDeferred<String?>>()
    private fun cachePlaylist(id: String, songs: List<Song>) {
        chartCache[id] = Pair(songs, System.currentTimeMillis())
        if (chartCache.size > CHART_CACHE_MAX) {
            val oldest = chartCache.entries.minByOrNull { it.value.second }?.key
            if (oldest != null) chartCache.remove(oldest)
        }
    }

    // ponytail: 我的歌单列表缓存（netease:uid / tencent:uin），复用同 TTL，回访资料库秒开免重复打第三方源
    private val playlistListCache =
        java.util.concurrent.ConcurrentHashMap<String, Pair<List<com.melodyflow.app.model.Chart>, Long>>()
    private fun playlistListFresh(key: String): List<com.melodyflow.app.model.Chart>? {
        val hit = playlistListCache[key] ?: return null
        if (System.currentTimeMillis() - hit.second < chartCacheValidityMs) return hit.first
        playlistListCache.remove(key)
        return null
    }

    private val networkSemaphore = Semaphore(5)

    private val client: OkHttpClient

    fun getOkClient(): OkHttpClient = client

    private val retrofit: Retrofit

    private val api: MusicApiService
    private val neteaseApi: NeteaseApiService
    // SIZE(2026-11-23)：qishuiApi 只赋值从未调用（汽水请求全部走 client.newCall 手写 HTTP），
    // 之前还在 init 里 Retrofit.create() 它 —— R8 全量模式把这个「无调用方的接口」的方法整体剔除，
    // create() 反射代理在运行时 check-cast 必炸 ClassCastException（真机 31506 必现崩溃，retrace
    // 定位到 MusicRepository.<init> 301 行）。现删除该无用属性与其 Retrofit 实例；
    // 若未来真要用汽水 Retrofit 接口，必须同时给 proguard 加 -keep 接口方法。
    private lateinit var neteaseOkClient: OkHttpClient

    /**
     * 官方歌曲详情专用 client（沿用 neteaseOkClient 的 Cookie 注入，只放宽超时）。
     *
     * 3s 读超时是为 163api 宕机时快速失败设计的；批量详情一次 50 首、响应 10~20KB，
     * 弱网下经常超过 3s → 被判失败 → 封面/专辑补不上。这里给到 5s 连接 / 8s 读取。
     */
    private val neteaseDetailClient: OkHttpClient by lazy {
        neteaseOkClient.newBuilder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .build()
    }

    // Meting API Token - 默认使用 "token"
    private val METING_TOKEN = "token"

    init {
        val clientBuilder = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)

        val httpCacheDir = File(context.cacheDir, "http_cache")
        httpCacheDir.mkdirs()
        clientBuilder.cache(Cache(httpCacheDir, 10 * 1024 * 1024L))

        clientBuilder.addInterceptor { chain ->
            val originalRequest = chain.request()
            val builder = originalRequest.newBuilder()
                .header("Accept", "application/json, text/plain, */*")
            // ponytail: R2 — 不覆盖已有 User-Agent（LRCLIB 等要求带可识别 UA，否则有被限流风险）
            if (originalRequest.header("User-Agent").isNullOrBlank()) {
                builder.header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
            }
            // ponytail: 不覆盖已有 Referer（QQ 音乐接口校验 Referer）
            if (originalRequest.header("Referer").isNullOrBlank()) {
                builder.header("Referer", "https://y.music.163.com/")
            }
            chain.proceed(builder.build())
        }

        // ponytail: Meting 多源 fallback——连接失败/超时/返回 error JSON 时自动切换到下一个服务器
        // 天花板：peekBody 只读前 1KB 检查 error 字段；正常响应体不消耗
        clientBuilder.addInterceptor { chain ->
            val original = chain.request()
            if (!original.url.encodedPath.contains("meting")) {
                return@addInterceptor chain.proceed(original)
            }

            fun buildUrl(baseUrl: String): okhttp3.HttpUrl {
                val host = baseUrl.removePrefix("https://").removePrefix("http://").trimEnd('/')
                return original.url.newBuilder()
                    .host(host)
                    .scheme(if (baseUrl.startsWith("https")) "https" else "http")
                    .build()
            }

            // ponytail: 检查响应是否是 Meting error JSON（如 {"error":"unknown type"}）
            fun isMetingError(response: okhttp3.Response): Boolean {
                if (!response.isSuccessful) return true
                return try {
                    response.peekBody(1024).string().contains("\"error\"")
                } catch (_: Exception) { false }
            }

            val activeBase = activeMetingBaseUrl
            try {
                val response = chain.proceed(original.newBuilder().url(buildUrl(activeBase)).build())
                if (!isMetingError(response)) return@addInterceptor response
                response.close()
            } catch (_: Exception) { }

            for (baseUrl in baseUrlPriority) {
                if (baseUrl == activeBase) continue
                try {
                    val response = chain.proceed(original.newBuilder().url(buildUrl(baseUrl)).build())
                    if (!isMetingError(response)) {
                        activeMetingBaseUrl = baseUrl
                        android.util.Log.i("MusicRepo", "Meting fallback to: $baseUrl")
                        return@addInterceptor response
                    }
                    response.close()
                } catch (_: Exception) { continue }
            }
            // 全部失败，用活跃源返回原始响应（让上层看到错误）
            chain.proceed(original.newBuilder().url(buildUrl(activeBase)).build())
        }

        // ponytail: K2 — 磁盘缓存命中率修复。实测 Meting search/lrc/pic 与 QQ search 均不返回
        // Cache-Control，OkHttp 判定新鲜度为 0 从不写盘（10MB http_cache 只写不读）。
        // 用 network interceptor 在响应落盘前按白名单注入 max-age：
        // - type=url 播放链接是 302 签名时效地址，绝不缓存
        // - 其余幂等只读接口按类型给 TTL；上游已有缓存头则不覆盖
        clientBuilder.addNetworkInterceptor { chain ->
            val request = chain.request()
            if (!request.url.encodedPath.contains("meting")) {
                return@addNetworkInterceptor chain.proceed(request)
            }
            val maxAgeSeconds = when (request.url.queryParameter("type")) {
                "pic", "lrc" -> 6 * 60 * 60L // 封面/歌词基本不变：6 小时
                "playlist", "toplist", "song" -> 10 * 60L // 歌单/榜单/单曲信息：10 分钟
                "search" -> 5 * 60L // 搜索结果：5 分钟
                else -> null // url/name/artist 或未知类型：不缓存
            }
            if (maxAgeSeconds == null) return@addNetworkInterceptor chain.proceed(request)
            val response = chain.proceed(request)
            if (response.code != 200 && response.code != 203) return@addNetworkInterceptor response
            if (!response.header("Cache-Control").isNullOrBlank()) return@addNetworkInterceptor response
            response.newBuilder()
                .header("Cache-Control", "public, max-age=$maxAgeSeconds")
                .removeHeader("Pragma")
                .removeHeader("Expires")
                .build()
        }

        clientBuilder.addInterceptor(
            HttpLoggingInterceptor().apply {
                level = if (com.melodyflow.app.BuildConfig.DEBUG) HttpLoggingInterceptor.Level.BASIC else HttpLoggingInterceptor.Level.NONE
            }
        )

        client = clientBuilder.build()

        // 使用公共 Meting API
        retrofit = Retrofit.Builder()
            .baseUrl(BASE_URL)
            .client(client)
            .addConverterFactory(ScalarsConverterFactory.create())
            .addConverterFactory(GsonConverterFactory.create())
            .build()

        api = retrofit.create(MusicApiService::class.java)

        // ponytail: 163api 独立 Retrofit 实例——不同 BASE_URL，需要 Cookie 注入
        // 强制 HTTP/1.1：163api 代理的 HTTP/2 实现不稳定（StreamReset INTERNAL_ERROR），降级避免分页大歌单中断
        // 短超时 3s：163api 宕机时快速 fallback 到 music.163.com 官方 API，避免用户等 10 秒
        neteaseOkClient = client.newBuilder()
            .connectTimeout(3, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(3, java.util.concurrent.TimeUnit.SECONDS)
            .protocols(listOf(okhttp3.Protocol.HTTP_1_1))
            .addInterceptor { chain ->
                val cookie = NeteaseAuthManager.getCookie()
                val request = if (cookie.isNotBlank()) {
                    chain.request().newBuilder()
                        .header("Cookie", cookie)
                        .build()
                } else chain.request()
                chain.proceed(request)
            }
            .build()

        val neteaseRetrofit = Retrofit.Builder()
            .baseUrl(NeteaseApiService.BASE_URL)
            .client(neteaseOkClient)
            .addConverterFactory(ScalarsConverterFactory.create())
            .addConverterFactory(GsonConverterFactory.create())
            .build()

        neteaseApi = neteaseRetrofit.create(NeteaseApiService::class.java)

        // SIZE(2026-11-23)：原「汽水音乐 API Retrofit 实例」整段移除 —— qishuiApi 属性零调用方，
        // 汽水音乐的歌单/播放地址全部走下方 client.newCall + 手写 UA 的 HTTP 直连
        // （getQishuiPlaylists / getQishuiPlaylistDetail / getQishuiSongUrl），Retrofit 层是死代码。
        // 详见 qishuiApi 属性声明处的注释（R8 剔除无调用接口方法 → create() 必崩）。
    }

    /**
     * ponytail: 网易云歌曲收藏/取消收藏 — 调用 163api like 接口。
     * 需要 Cookie（NeteaseAuthManager），否则返回 false。
     */
    suspend fun likeNeteaseSong(songId: String, like: Boolean): Boolean = withContext(Dispatchers.IO) {
        try {
            val cookie = NeteaseAuthManager.getCookie()
            if (cookie.isBlank()) {
                android.util.Log.w("MusicRepo", "likeNeteaseSong: no cookie, songId=$songId")
                return@withContext false
            }
            // ponytail: like 接口用独立短超时 client，避免被 524 长超时拖垮批量同步
            val likeClient = client.newBuilder()
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(10, TimeUnit.SECONDS)
                .build()
            val likeRetrofit = Retrofit.Builder()
                .baseUrl(NeteaseApiService.BASE_URL)
                .client(likeClient)
                .addConverterFactory(ScalarsConverterFactory.create())
                .addConverterFactory(GsonConverterFactory.create())
                .build()
            val likeApi = likeRetrofit.create(NeteaseApiService::class.java)
            val response = likeApi.likeSong(songId, like, System.currentTimeMillis()).string()
            val body = response.trimStart('\uFEFF', '\uFFFD', ' ')
            val json = gson.fromJson(body, com.google.gson.JsonObject::class.java)
            val code = json?.get("code")?.asInt ?: -1
            android.util.Log.d("MusicRepo", "likeNeteaseSong: songId=$songId, code=$code")
            if (code != 200) {
                android.util.Log.w("MusicRepo", "likeNeteaseSong FAILED: songId=$songId, code=$code, message=${json?.get("message")?.asString}")
            }
            code == 200
        } catch (e: Exception) {
            android.util.Log.w("MusicRepo", "likeNeteaseSong error: $songId - ${e.message}")
            false
        }
    }

    // ===== 歌单同步：创建/查找歌单 =====

    /**
     * 网易云：创建歌单，返回歌单 ID；失败返回 null
     */
    suspend fun createNeteasePlaylist(name: String): String? = withContext(Dispatchers.IO) {
        try {
            val cookie = NeteaseAuthManager.getCookie()
            if (cookie.isBlank()) return@withContext null
            val response = neteaseApi.createPlaylist(name, 10, System.currentTimeMillis()).string()
            val body = response.trimStart('\uFEFF', '\uFFFD', ' ')
            android.util.Log.d("MusicRepo", "createNeteasePlaylist full resp: $body")
            val json = gson.fromJson(body, com.google.gson.JsonObject::class.java)
            val code = json?.get("code")?.asInt ?: -1
            if (code == 200) {
                val pid = json.getAsJsonObject("playlist")?.get("id")?.asString
                android.util.Log.d("MusicRepo", "createNeteasePlaylist: name=$name, pid=$pid")
                pid
            } else if (code == 301) {
                android.util.Log.w("MusicRepo", "createNeteasePlaylist: cookie expired (301)")
                null
            } else {
                android.util.Log.w("MusicRepo", "createNeteasePlaylist failed: code=$code, body=${body.take(300)}")
                null
            }
        } catch (e: Exception) {
            android.util.Log.w("MusicRepo", "createNeteasePlaylist error: ${e.message}")
            null
        }
    }

    /**
     * 网易云：查找用户歌单中指定名称的歌单 ID；未找到返回 null
     */
    suspend fun findNeteasePlaylistByName(uid: Long, name: String): String? = withContext(Dispatchers.IO) {
        try {
            val cookie = NeteaseAuthManager.getCookie()
            if (cookie.isBlank()) return@withContext null
            val response = neteaseApi.getUserPlaylists(uid, 50, System.currentTimeMillis()).string()
            val body = response.trimStart('\uFEFF', '\uFFFD', ' ')
            android.util.Log.d("MusicRepo", "findNeteasePlaylistByName resp: ${body.take(300)}")
            val json = gson.fromJson(body, com.google.gson.JsonObject::class.java)
            val playlists = json?.getAsJsonArray("playlist") ?: return@withContext null
            android.util.Log.d("MusicRepo", "findNeteasePlaylistByName: found ${playlists.size()} playlists")
            for (element in playlists) {
                val p = element.asJsonObject
                val pName = p.get("name")?.asString ?: ""
                val pId = p.get("id")?.asString ?: ""
                val subscribed = p.get("subscribed")?.asBoolean ?: false
                val creatorUid = p.getAsJsonObject("creator")?.get("userId")?.asLong ?: 0L
                android.util.Log.d("MusicRepo", "  playlist: id=$pId, name=$pName, subscribed=$subscribed, creatorUid=$creatorUid")
                // 只匹配用户自建歌单（非订阅，且创建者 uid 匹配）
                if (pName == name && !subscribed && creatorUid == uid) {
                    return@withContext pId
                }
            }
            null
        } catch (e: Exception) {
            android.util.Log.w("MusicRepo", "findNeteasePlaylistByName error: ${e.message}")
            null
        }
    }

    /**
     * 网易云：添加歌曲到指定歌单（批量，逗号分隔 ID）
     */
    suspend fun addSongsToNeteasePlaylist(playlistId: String, songIds: List<String>): Boolean = withContext(Dispatchers.IO) {
        try {
            val cookie = NeteaseAuthManager.getCookie()
            if (cookie.isBlank() || songIds.isEmpty()) return@withContext false
            // ponytail: 163api /playlist/tracks 需要分批添加，每批最多 50 首
            var allOk = true
            songIds.chunked(50).forEach { batch ->
                val tracks = batch.joinToString(",")
                val response = neteaseApi.playlistTracks("add", playlistId, tracks, System.currentTimeMillis()).string()
                val body = response.trimStart('\uFEFF', '\uFFFD', ' ')
                android.util.Log.d("MusicRepo", "addSongsToNeteasePlaylist resp: ${body.take(500)}")
                val json = gson.fromJson(body, com.google.gson.JsonObject::class.java)
                val code = json?.get("code")?.asInt ?: -1
                val bodyCode = json?.getAsJsonObject("body")?.get("code")?.asInt
                val effectiveCode = bodyCode ?: code
                // code 200 = 添加成功; code 502 = 歌单歌曲重复（已添加过，算成功）
                if (effectiveCode == 200 || effectiveCode == 502) {
                    android.util.Log.d("MusicRepo", "addSongsToNeteasePlaylist batch ok: count=${batch.size}, code=$effectiveCode")
                } else if (effectiveCode == 301) {
                    // ponytail: Cookie 对 POST 接口已过期——立即中止，避免后续批次全部失败
                    android.util.Log.w("MusicRepo", "addSongsToNeteasePlaylist: cookie expired (301), aborting")
                    return@withContext false
                } else {
                    val msg = json?.get("message")?.asString ?: ""
                    android.util.Log.w("MusicRepo", "addSongsToNeteasePlaylist batch failed: code=$effectiveCode, msg=$msg")
                    allOk = false
                }
            }
            allOk
        } catch (e: Exception) {
            android.util.Log.w("MusicRepo", "addSongsToNeteasePlaylist error: ${e.message}")
            false
        }
    }

    /**
     * 获取网易云用户 UID
     */
    suspend fun getNeteaseUid(): Long? = withContext(Dispatchers.IO) {
        try {
            val cookie = NeteaseAuthManager.getCookie()
            if (cookie.isBlank()) return@withContext null
            val response = neteaseApi.getUserAccount().string()
            val body = response.trimStart('\uFEFF', '\uFFFD', ' ')
            android.util.Log.d("MusicRepo", "getNeteaseUid resp: ${body.take(300)}")
            val json = gson.fromJson(body, com.google.gson.JsonObject::class.java)
            val uid = json?.getAsJsonObject("account")?.get("id")?.asLong
            android.util.Log.d("MusicRepo", "getNeteaseUid: uid=$uid")
            uid
        } catch (e: Exception) {
            android.util.Log.w("MusicRepo", "getNeteaseUid error: ${e.message}")
            null
        }
    }

    /**
     * QQ音乐：创建歌单并返回 dirId，失败返回 null
     */
    suspend fun createQqPlaylist(name: String): Long? {
        val cookie = QqAuthManager.getCookie()
        return QqMusicApi.createPlaylist(getOkClient(), name, cookie)
    }

    /**
     * QQ音乐：查找指定名称歌单的 (tid, dirId)；未找到返回 null
     */
    suspend fun findQqPlaylistByName(name: String): Pair<String, Long>? {
        val cookie = QqAuthManager.getCookie()
        val uin = QqAuthManager.getUin().ifBlank { QqMusicApi.extractUinFromCookie(cookie) }
        return QqMusicApi.findPlaylistByName(getOkClient(), uin, cookie, name)
    }

    /**
     * QQ音乐：添加歌曲到指定歌单
     */
    suspend fun addSongsToQqPlaylist(dirId: Long, songIds: List<Long>): Boolean {
        val cookie = QqAuthManager.getCookie()
        return QqMusicApi.addSongsToPlaylist(getOkClient(), dirId, songIds, cookie)
    }

    // ===== 评论 =====

    /**
     * 获取歌曲热门评论（前 50 条）。
     * 当前仅网易云 163api 支持 comment/music 端点。
     * ponytail: 返回原始 JSON 字符串，由调用端解析展示；若失败返回 null。
     */
    suspend fun getHotComments(songId: String): String? = withContext(Dispatchers.IO) {
        // ponytail: 本地/URI 路径不取评论
        if (songId.startsWith("content:", ignoreCase = true) || songId.startsWith("file:", ignoreCase = true) || songId.startsWith("/")) {
            android.util.Log.i("MusicRepo", "Local path detected, skipping comments")
            return@withContext null
        }
        // ponytail: 163api comment/music 实测常超时（HTTP 554）导致评论拉取失败 → 失败回落官方 music.163.com。
        // 官方 /api/v1/resource/comments/R_SO_4_{id} 返回结构与 163api 一致（code/hotComments），解析端无需改动。
        try {
            val body = neteaseApi.getSongComments(id = songId, limit = 50).string()
            if (body.isNullOrBlank()) {
                android.util.Log.w("MusicRepo", "Empty comment response for $songId")
            } else {
                android.util.Log.i("MusicRepo", "Got comments for $songId: ${body.take(100)}...")
                return@withContext body
            }
        } catch (e: Exception) {
            android.util.Log.w("MusicRepo", "163api comments failed for $songId: ${e.message}")
        }

        // 官方链路兜底——复用歌单的 neteaseOkClient（带 Cookie + 强制 HTTP/1.1）
        try {
            val cookie = NeteaseAuthManager.getCookie()
            val req = okhttp3.Request.Builder()
                .url("https://music.163.com/api/v1/resource/comments/R_SO_4_$songId?limit=50&offset=0")
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
                .header("Referer", "https://music.163.com")
                .apply { if (cookie.isNotBlank()) header("Cookie", cookie) }
                .build()
            val body = neteaseOkClient.newCall(req).execute().use { it.body?.string() }
            if (body.isNullOrBlank()) {
                android.util.Log.w("MusicRepo", "Official comments empty for $songId")
                return@withContext null
            }
            android.util.Log.i("MusicRepo", "Got official comments for $songId: ${body.take(100)}...")
            body
        } catch (e: Exception) {
            android.util.Log.w("MusicRepo", "Failed to get comments for $songId: ${e.message}")
            null
        }
    }

    companion object {
        @Volatile
        private var INSTANCE: MusicRepository? = null
        private val ID_FROM_URL = Regex("id=(\\d+)")
        // C2: LRC 时间戳标签 [mm:ss.xx]，用于剥离后判断纯音乐占位文本
        private val TIMESTAMP_TAG_REGEX = Regex("\\[[^\\]]*\\]")
        // ponytail: 多 Meting API 源 fallback——单一服务器挂掉时自动切换到下一个
        // 天花板：源列表静态；升级路径：运行时动态发现新源
        // qijieya 居首：综合测得延迟最低，且 server=netease 支持解析网易云 VIP 歌曲（VIP 统一走网易云管道）
        private const val CUSTOM_SOURCE_PREFS = "melodyflow_custom_source"
        private const val KEY_CUSTOM_METING = "meting_base_url"

        // ponytail: 仅启用齐杰(qijieya)音源。实测其最稳定、对 VIP 曲返回完整版；
        // 其余镜像(injahow/jinghuashang)对 VIP 常返回 ~481KB 试听导致 30s 跳歌，先封存。
        val METING_BASE_URLS = listOf(
            "https://api.qijieya.cn/"
            // "https://api.injahow.cn/",        // 封存：VIP 返回试听片段
            // "https://meting.jinghuashang.cn/" // 封存：VIP 返回试听片段
        )
        val BASE_URL = METING_BASE_URLS[0]

        /**
         * 网易云官方 `v3/song/detail` 的 `c` 参数（**对象数组**，不是裸 id 数组）。
         *
         * 2026-10-28：裸数组 `[1,2]` 官方一律回 `{"msg":"参数错误!","code":400}`，
         * 整个「按 id 批量补封面」链路因此长期失效。抽成纯函数并由单测钉死格式。
         */
        @JvmStatic
        fun officialDetailIdsParam(ids: List<String>): String =
            ids.joinToString(",", prefix = "[", postfix = "]") { "{\"id\":$it}" }

        /**
         * 试听片段大小上限（字节）。30s 试听 @128k≈480KB、@192k≈720KB、@320k≈1.2MB；
         * 900KB 能拦住 128k/192k 档试听，同时放过 1 分钟内 @128k 的真实短曲。
         * 320k 档试听由 MusicService onPrepared 时长校验兜底。
         */
        const val TRIAL_CLIP_MAX_BYTES = 900_000L
        /** 运行时优先序列：自定义服务器居首（若有），否则默认源。fallback 链/切源以此为准。 */
        @Volatile @JvmStatic var baseUrlPriority: List<String> = METING_BASE_URLS
        @Volatile @JvmStatic var activeMetingBaseUrl = METING_BASE_URLS[0]

        /** 读取用户自定义 Meting/聚合服务器地址列表（多行/逗号分隔持久化，未设置返回空列表）。 */
        @JvmStatic
        fun getCustomMetingUrls(context: Context): List<String> {
            val raw = context.getSharedPreferences(CUSTOM_SOURCE_PREFS, Context.MODE_PRIVATE)
                .getString(KEY_CUSTOM_METING, null)?.trim().orEmpty()
            return raw.split(Regex("[\r\n,;]+"))
                .map { it.trim().trimEnd('/') }
                .filter { it.startsWith("http://") || it.startsWith("https://") }
                .map { "$it/" }
                .distinct()
        }

        /** 读取用户自定义 Meting/聚合服务器地址（返回列表首个，未设置返回 null）。保留以兼容既有调用方。 */
        @JvmStatic
        fun getCustomMetingUrl(context: Context): String? = getCustomMetingUrls(context).firstOrNull()

        /** 保存自定义服务器地址（可多行/逗号分隔多个 Meting 兼容地址；置空即恢复默认）并立即装配优先链。 */
        @JvmStatic
        fun setCustomMetingUrl(context: Context, url: String?) {
            val normalized = url?.split(Regex("[\r\n,;]+"))
                ?.map { it.trim().trimEnd('/') }
                ?.filter { it.startsWith("http://") || it.startsWith("https://") }
                ?.distinct()
                ?.joinToString("\n") ?: ""
            context.getSharedPreferences(CUSTOM_SOURCE_PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_CUSTOM_METING, normalized).apply()
            syncCustomMetingUrl(context)
        }

        /** 依据自定义地址列表装配 baseUrlPriority，并让首个自定义源成为当前活跃源（若有）。 */
        @JvmStatic
        fun syncCustomMetingUrl(context: Context) {
            val customs = getCustomMetingUrls(context)
            baseUrlPriority = if (customs.isNotEmpty()) {
                customs + METING_BASE_URLS.filter { b -> customs.none { it.trimEnd('/') == b.trimEnd('/') } }
            } else METING_BASE_URLS
            // 用户设了自定义 → 直接优先走首个（否则请求先命中默认源，自定义永远不生效）；
            // 未设 → 仅当原活跃源被剔除时回退到首源，不打断手动切换结果。
            activeMetingBaseUrl = if (customs.isNotEmpty()) customs.first()
            else if (activeMetingBaseUrl !in baseUrlPriority) baseUrlPriority.first()
            else activeMetingBaseUrl
            android.util.Log.i("MusicRepo", "Meting baseUrlPriority: $baseUrlPriority")
        }

        @JvmStatic
        fun switchMetingSource(): Boolean {
            val currentIdx = baseUrlPriority.indexOf(activeMetingBaseUrl)
            val nextIdx = (currentIdx + 1) % baseUrlPriority.size
            activeMetingBaseUrl = baseUrlPriority[nextIdx]
            android.util.Log.i("MusicRepo", "Switched Meting source to: $activeMetingBaseUrl")
            return nextIdx != 0 // false = 已转一圈回到起点
        }

        fun getInstance(context: Context): MusicRepository {
            return INSTANCE ?: synchronized(this) {
                syncCustomMetingUrl(context)
                INSTANCE ?: MusicRepository(context.applicationContext).also { INSTANCE = it }
            }
        }

        private fun extractIdFromUrl(url: String): String? {
            return ID_FROM_URL.find(url)?.groupValues?.getOrNull(1)
        }

        /**
         * 生成 Meting API 认证 Token
         * Token 计算公式: HMAC-SHA1(METING_TOKEN, server + type + id)
         */
        fun generateAuthToken(token: String, server: String, type: String, id: String): String {
            return try {
                val message = "$server$type$id"
                val keySpec = SecretKeySpec(token.toByteArray(), "HmacSHA1")
                val mac = Mac.getInstance("HmacSHA1")
                mac.init(keySpec)
                val hmacBytes = mac.doFinal(message.toByteArray())

                // 转换为十六进制字符串
                hmacBytes.joinToString("") { "%02x".format(it) }
            } catch (e: Exception) {
                // 如果 HMAC 计算失败，返回空字符串
                android.util.Log.e("MusicRepo", "Failed to generate auth token", e)
                ""
            }
        }
    }

    /**
     * 生成指定音乐源的认证 Token
     */
    private fun generateAuthToken(server: String, type: String, id: String): String {
        return generateAuthToken(METING_TOKEN, server, type, id)
    }

    // ============================================================
    // Search
    // ============================================================

    // K6: 搜索内存缓存——同一关键词同一音源 5 分钟内命中直接返回，不再重复请求
    // （搜索结果变化不快，弱网/手滑重复搜索时能省下完整网络往返）
    private data class SearchCacheEntry(val results: List<Song>, val timestamp: Long)
    private val searchCache = java.util.concurrent.ConcurrentHashMap<String, SearchCacheEntry>()
    private val searchCacheLock = Any()
    private val SEARCH_CACHE_TTL_MS = 5 * 60 * 1000L

    /**
     * 搜索。
     *
     * @param bypassCache true = 跳过搜索结果缓存，强制真实网络往返。
     *   **连通性探测必须传 true**：否则只要该关键词此前搜过，探测就连一个包都不发、
     *   断网 / 端点挂掉照样报「连通」（2026-09-25 修，这是旧探测"鸡肋"的根因）。
     */
    suspend fun search(
        keyword: String,
        source: MusicSource? = null,
        bypassCache: Boolean = false
    ): ApiResult<List<Song>> {
        return withContext(Dispatchers.IO) {
            val currentSource = source ?: MusicSourceManager.getCurrentSource()
            // K6: 缓存键 = 音源 + 关键词。命中且未过期直接返回；过期则移除后重取。
            val cacheKey = "${currentSource.server}|$keyword"
            if (!bypassCache) synchronized(searchCacheLock) {
                searchCache[cacheKey]?.let { entry ->
                    if (System.currentTimeMillis() - entry.timestamp < SEARCH_CACHE_TTL_MS) {
                        android.util.Log.i("MusicRepo", "Search cache hit for $cacheKey (${entry.results.size} results)")
                        return@withContext ApiResult.Success(entry.results)
                    }
                    searchCache.remove(cacheKey)
                }
            }
            val result = try {
                when (currentSource) {
                    MusicSource.QQ -> {
                        val raw = QqMusicApi.search(client, keyword)
                        val results = QqMusicApi.parseSearchResult(raw)
                        android.util.Log.i("MusicRepo", "QQ search returned ${results.size} results")
                        ApiResult.Success(results)
                    }
                    MusicSource.KUGOU -> {
                        // ponytail: 酷狗直连 gateway.kugou.com（Meting server=kugou 不稳定）
                        val raw = KuGouApi.search(client, keyword)
                        val results = KuGouApi.parseSearchResult(raw)
                        android.util.Log.i("MusicRepo", "KuGou search returned ${results.size} results")
                        ApiResult.Success(results)
                    }
                    // G5: B站音源直连搜索（视频当音乐）
                    MusicSource.BILI -> {
                        val results = BiliApi.search(client, keyword)
                        android.util.Log.i("MusicRepo", "Bili search returned ${results.size} results")
                        ApiResult.Success(results)
                    }
                    // 2026-09-21: 酷我直连搜索（KuWoApi，青听逆向）
                    MusicSource.KUWO -> {
                        val raw = KuWoApi.search(client, keyword)
                        val results = KuWoApi.parseSearchResult(raw)
                        android.util.Log.i("MusicRepo", "KuWo search returned ${results.size} results")
                        ApiResult.Success(results)
                    }
                    // 2026-09-21: 咪咕 jadeite 直连搜索（青听逆向 §5，签名 MD5）——替换原 meting server=migu（已失效退化网易云）
                    MusicSource.MIGU -> {
                        val raw = MiguApi.search(client, keyword)
                        val results = MiguApi.parseSearchResult(raw)
                        android.util.Log.i("MusicRepo", "Migu direct search returned ${results.size} results")
                        ApiResult.Success(results)
                    }
                    else -> {
                        // 网易云搜索（汽水也走此分支，Meting server=qishui）
                        val seenIds = mutableSetOf<String>()
                        val neteaseResults = api.search(
                            server = currentSource.metingServerTag,
                            keyword = keyword
                        )
                        android.util.Log.i("MusicRepo", "${currentSource.displayName} search returned ${neteaseResults.size} results")
                        var results = neteaseResults.map { it.toSong(currentSource) }
                            .filter { seenIds.add(it.id) }
                        // 2026-09-25：meting（api.qijieya.cn）返回空时兜到**官方免签名搜索**。
                        // 只对纯网易云生效——汽水走同一分支但语义不同，不套用网易云搜索。
                        if (results.isEmpty() && currentSource == MusicSource.NETEASE) {
                            android.util.Log.w("MusicRepo", "Meting search empty for '$keyword', fallback to Netease official search")
                            seenIds.clear()
                            results = searchNeteaseOfficial(keyword).filter { seenIds.add(it.id) }
                            android.util.Log.i("MusicRepo", "Netease official search returned ${results.size} results")
                        }
                        if (currentSource == MusicSource.NETEASE) {
                            results = enrichAlbumData(results)
                        }
                        android.util.Log.i("MusicRepo", "Total results: ${results.size}")
                        ApiResult.Success(results)
                    }
                }
            } catch (e: Exception) {
                android.util.Log.e("MusicRepo", "Search failed", e)
                ApiResult.Error(e)
            }
            // K6: 仅成功结果入缓存（失败不缓存，让下次重试）；探测请求（bypassCache）不回写，
            // 免得把探测结果塞进正常搜索路径的缓存。
            if (result is ApiResult.Success && !bypassCache) {
                synchronized(searchCacheLock) {
                    searchCache[cacheKey] = SearchCacheEntry(result.data, System.currentTimeMillis())
                }
            }
            result
        }
    }

    /**
     * 网易云**官方**搜索（免登录、免镜像、**免 eapi 加密**）：`music.163.com/api/search/get/web`。
     *
     * 来源：`E:\参考\qingmusic_extract\REVERSE_ENGINEERING.md` §4（青听音乐用的网易云官方接口族）。
     * 逆向文档里的 eapi 版（§4.1）需要 AES-ECB + MD5 加密链，而这个 web 版**免签名**且实测
     * 200 / 4981B，所以选它做 meting 搜索的兜底 —— 零加密实现成本，覆盖「镜像/聚合层全挂」的极端情况。
     *
     * 返回 `result.songs[]`：`id / name / artists[].name / album.name / album.picUrl / duration(ms)`。
     * 业务码须为 200；任何异常返回空列表（让上层维持"搜索无结果"语义，不抛错）。
     */
    private suspend fun searchNeteaseOfficial(keyword: String, limit: Int = 30, offset: Int = 0): List<Song> =
        withContext(Dispatchers.IO) {
            runCatching {
                val encoded = java.net.URLEncoder.encode(keyword, "UTF-8")
                val req = okhttp3.Request.Builder()
                    .url("https://music.163.com/api/search/get/web?s=$encoded&type=1&limit=$limit&offset=$offset")
                    .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
                    .header("Referer", "https://music.163.com")
                    .build()
                val body = neteaseOkClient.newCall(req).execute().use { it.body?.string() ?: "" }
                if (body.isBlank()) return@runCatching emptyList<Song>()
                val obj = gson.fromJson(body.trimStart('\uFEFF', '\uFFFD', ' '), com.google.gson.JsonObject::class.java)
                val code = obj.get("code")?.takeIf { it.isJsonPrimitive }?.asInt ?: -1
                if (code != 200) return@runCatching emptyList<Song>()
                val arr = obj.get("result")?.takeIf { it.isJsonObject }?.asJsonObject
                    ?.get("songs")?.takeIf { it.isJsonArray }?.asJsonArray
                    ?: return@runCatching emptyList<Song>()
                arr.mapNotNull { el ->
                    val o = el.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
                    val id = o.get("id")?.takeIf { it.isJsonPrimitive }?.asString ?: return@mapNotNull null
                    val name = o.get("name")?.takeIf { it.isJsonPrimitive }?.asString ?: return@mapNotNull null
                    val artist = o.get("artists")?.takeIf { it.isJsonArray }?.asJsonArray
                        ?.mapNotNull { a -> a.takeIf { it.isJsonObject }?.asJsonObject?.get("name")?.takeIf { it.isJsonPrimitive }?.asString }
                        ?.joinToString("/")
                        .orEmpty()
                    val albumObj = o.get("album")?.takeIf { it.isJsonObject }?.asJsonObject
                    Song(
                        id = id,
                        name = name,
                        artist = artist,
                        album = albumObj?.get("name")?.takeIf { it.isJsonPrimitive }?.asString ?: "",
                        pic = (albumObj?.get("picUrl")?.takeIf { it.isJsonPrimitive }?.asString ?: "")
                            .replace("http://", "https://"),
                        duration = o.get("duration")?.takeIf { it.isJsonPrimitive }?.asLong ?: 0L,
                        source = MusicSource.NETEASE.server
                    )
                }
            }.getOrElse { emptyList() }
        }

    /**
     * 批量取封面：输入形如 `[123,456]` 的网易云 id 数组，返回 `id -> picUrl`。
     *
     * 用途：收藏记录 / 官方搜索兜底拿到的歌只有 id/歌名/歌手（`pic` 为空），列表全靠占位符。
     * 一次请求最多补 50 首，成本很低（官方接口，免登录）。
     */
    suspend fun fetchCoversByNeteaseIds(idsArg: String): Map<String, String> = withContext(Dispatchers.IO) {
        val out = LinkedHashMap<String, String>()
        runCatching {
            val ids = parseNeteaseIds(idsArg)
            if (ids.isEmpty()) return@runCatching
            val raw = fetchNeteaseSongDetailOfficial(ids) ?: return@runCatching
            val root = gson.fromJson(raw, com.google.gson.JsonObject::class.java) ?: return@runCatching
            val songs = root.get("songs")?.takeIf { it.isJsonArray }?.asJsonArray ?: return@runCatching
            songs.forEach { el ->
                val o = el.takeIf { it.isJsonObject }?.asJsonObject ?: return@forEach
                val id = o.get("id")?.asString
                val pic = o.getAsJsonObject("al")?.get("picUrl")?.asString
                if (!id.isNullOrBlank() && !pic.isNullOrBlank()) out[id] = pic
            }
        }
        out
    }

    /** `[123,456]` / `123,456` → `["123","456"]`；非纯数字 id（QQ/酷我/B站）直接丢弃。 */
    private fun parseNeteaseIds(raw: String): List<String> =
        raw.split(',')
            .map { it.trim().trim('[', ']').trim('"') }
            .filter { it.isNotEmpty() && it.all { c -> c.isDigit() } }
            .take(50)

    /**
     * 网易云**官方**歌曲详情（免登录、免镜像）：`music.163.com/api/v3/song/detail`。
     *
     * 返回体（`songs[].al.name` / `al.picUrl` / `dt`）与镜像 `song/detail` 结构一致，
     * 所以本方法只回原始 JSON 字符串、不建模型 —— 调用方的解析逻辑可以原样复用。
     *
     * ⚠️ 2026-10-28 修正（列表封面补不上/补得极慢的根因）：`c` 必须是**对象数组**
     * `[{"id":1},{"id":2}]`。旧实现传的是裸 id 数组 `[1,2]`，官方一律回
     * `{"msg":"参数错误!","code":400}`（curl 实测）→ 本方法及其全部调用方
     * （[fetchCoversByNeteaseIds] 按 id 批量补封面、[enrichAlbumData] 补专辑/封面/时长）
     * **长期 100% 空转**，封面只能靠前端逐首文本搜索碰运气。
     *
     * @return 原始 JSON；失败 / 非 200 / 响应里没有 `songs[]` 一律返回 null，
     *         让调用方继续走镜像兜底（旧实现返回错误 JSON 导致 `?:` 兜底永远不触发）。
     */
    private suspend fun fetchNeteaseSongDetailOfficial(ids: List<String>): String? = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext null
        runCatching {
            // 只认对象数组：裸 id 数组 = 400 参数错误
            val c = officialDetailIdsParam(ids)
            val encoded = java.net.URLEncoder.encode(c, "UTF-8")
            val req = okhttp3.Request.Builder()
                .url("https://music.163.com/api/v3/song/detail?c=$encoded")
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
                .header("Referer", "https://music.163.com")
                .build()
            // 用放宽超时的专用 client：neteaseOkClient 是 3s（为 163api 快速失败而设），
            // 50 首批量详情在弱网下常超过 3s → 直接判失败，封面又补不上。
            val body = neteaseDetailClient.newCall(req).execute().use { it.body?.string() ?: "" }
            if (body.isBlank()) return@runCatching null
            val obj = runCatching {
                gson.fromJson(body.trimStart('\uFEFF', '\uFFFD', ' '), com.google.gson.JsonObject::class.java)
            }.getOrNull() ?: return@runCatching null
            if (obj.get("songs")?.takeIf { it.isJsonArray } == null) {
                android.util.Log.w("MusicRepo", "official song/detail no songs[]: ${body.take(80)}")
                return@runCatching null
            }
            body
        }.getOrNull()
    }

    /**
     * ponytail: 用 163api song/detail 补充搜索结果的 album 字段。
     * Meting search 不返回 album，163api song/detail 的 songs[].al 包含专辑名和封面。
     */
    private suspend fun enrichAlbumData(songs: List<Song>): List<Song> {
        if (songs.isEmpty()) return songs
        try {
            val songIds = songs.map { it.id }.filter { it.isNotBlank() && !it.startsWith("song_") }
            if (songIds.isEmpty()) return songs
            val batch = songIds.take(50)
            val idsArg = "[${batch.joinToString(",")}]"
            // 2026-09-25：镜像 song/detail 已整站 502（日志 `enrichAlbumData failed` 的根因，搜索结果因此
            // 长期缺专辑名/封面/时长）→ 改为**官方免签名接口优先**，失败才落镜像（保留以支持用户自填镜像域名）。
            val body = (fetchNeteaseSongDetailOfficial(batch)
                ?: neteaseApi.getSongDetail(idsArg).string())
                .trimStart('\uFEFF', '\uFFFD', ' ')
            // ponytail: Gson 宽松解析
            val json = try { gson.fromJson(body, com.google.gson.JsonObject::class.java) } catch (_: Exception) { null } ?: return songs
            val songsArr = json.get("songs")?.takeIf { it.isJsonArray }?.asJsonArray ?: return songs
            val albumMap = mutableMapOf<String, Pair<String, String>>()
            val durationMap = mutableMapOf<String, Long>()
            for (songJson in songsArr) {
                val obj = songJson.takeIf { it.isJsonObject }?.asJsonObject ?: continue
                val id = obj.get("id")?.asString ?: continue
                val al = obj.getAsJsonObject("al")
                val albumName = al?.get("name")?.asString ?: ""
                val albumPic = al?.get("picUrl")?.asString ?: ""
                // 2026-10-28：原来只在「专辑名非空」时入表 → 只缺封面、专辑名已有的歌
                // （官方搜索兜底就是这种）永远拿不到封面。封面有值也入表。
                if (albumName.isNotBlank() || albumPic.isNotBlank()) {
                    albumMap[id] = albumName to albumPic
                }
                // ponytail: dt = 歌曲时长(ms)。Meting search 不带时长，补齐后 MusicService
                // 才能用「已知应更长而实际 <90s」判定试听片段。
                val dt = obj.get("dt")?.asLong ?: 0L
                if (dt > 0) durationMap[id] = dt
            }
            return songs.map { song ->
                val albumData = albumMap[song.id]
                var s = song
                if (albumData != null) {
                    // 2026-10-28：album 与 pic 分开补。旧写法把 pic 挂在 `album.isBlank()` 守卫里，
                    // 「专辑名已有、只缺封面」的歌（官方 web 搜索的 album 只有 picId 没有 picUrl）
                    // 即使接口通了也补不到封面。
                    if (s.album.isBlank() && albumData.first.isNotBlank()) {
                        s = s.copy(album = albumData.first)
                    }
                    if (s.pic.isBlank() && albumData.second.isNotBlank()) {
                        s = s.copy(pic = albumData.second)
                    }
                }
                if (s.duration <= 0L) {
                    durationMap[s.id]?.let { s = s.copy(duration = it) }
                }
                s
            }
        } catch (e: Exception) {
            android.util.Log.w("MusicRepo", "enrichAlbumData failed: ${e.message}")
            return songs
        }
    }

    suspend fun searchArtist(query: String, source: MusicSource? = null): ApiResult<List<Song>> {
        return withContext(Dispatchers.IO) {
            try {
                // ponytail: Meting API 的 type=artist 需要歌手 ID 而非名字（实测返回 "unknown song"），
                // 不支持关键词搜索。改用 type=search 搜歌曲，再按 artist 字段过滤包含 query 的结果。
                // 天花板：依赖 type=search 的 limit（默认 30），若该歌手歌曲超出 limit 会被截断；
                // 升级路径：接入网易云 cloudsearch type=100 专门搜索歌手。
                val currentSource = source ?: MusicSourceManager.getCurrentSource()
                val results = api.search(
                    server = currentSource.metingServerTag,
                    keyword = query
                ).map { it.toSong(currentSource) }
                    .filter { song ->
                        song.artist.contains(query, ignoreCase = true)
                    }
                ApiResult.Success(results)
            } catch (e: Exception) {
                android.util.Log.e("MusicRepo", "Search artist failed", e)
                ApiResult.Error(e)
            }
        }
    }

    /**
     * 网易云**官方歌单搜索**（`type=1000`，免登录、免镜像）。
     *
     * 为什么需要（2026-11-28 核验反馈）：推荐里的「曲风召回」原来是拿标签当**歌名关键词**搜
     * （`search("电子")`），搜出来的是标题里带「电子」的歌 —— 真机实测 10 首候选里大半是
     * 伴奏工程/土味改编，被质量闸挡掉后只剩 2~4 首，等于「爱听电子但电子歌全漏掉」。
     * 改走**歌单**：先按标签搜歌单（歌单名本身就是曲风标签），再取歌单曲目，
     * 营业额是"整张歌单都属这个曲风"，比标题关键词靠谱得多。
     *
     * @return 歌单列表（`Chart`，`isPlaylist=true`，带封面）；任何异常都返回空表
     */
    suspend fun searchPlaylistsOfficial(keyword: String, limit: Int = 6): List<com.melodyflow.app.model.Chart> =
        withContext(Dispatchers.IO) {
            runCatching {
                val encoded = java.net.URLEncoder.encode(keyword, "UTF-8")
                val req = okhttp3.Request.Builder()
                    .url("https://music.163.com/api/search/get/web?s=$encoded&type=1000&limit=$limit&offset=0")
                    .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
                    .header("Referer", "https://music.163.com")
                    .build()
                val body = neteaseOkClient.newCall(req).execute().use { it.body?.string() ?: "" }
                if (body.isBlank()) return@runCatching emptyList()
                val obj = gson.fromJson(body.trimStart('﻿', '�', ' '), com.google.gson.JsonObject::class.java)
                val code = obj.get("code")?.takeIf { it.isJsonPrimitive }?.asInt ?: -1
                if (code != 200) {
                    // 405 = 上游限流（「操作频繁」）。必须报出来：否则调用方只看到"0 个歌单"，
                    // 会误以为该曲风没有歌单（2026-11-28 真机排查时踩过）。
                    android.util.Log.w(
                        "MusicRepo",
                        "searchPlaylistsOfficial '$keyword' code=$code msg=" +
                            (obj.get("msg")?.takeIf { it.isJsonPrimitive }?.asString ?: ""),
                    )
                    return@runCatching emptyList()
                }
                PlaylistSearchParser.parse(body, gson)
            }.getOrElse {
                android.util.Log.w("MusicRepo", "searchPlaylistsOfficial failed: ${it.message}")
                emptyList()
            }
        }

    suspend fun searchAlbum(query: String, source: MusicSource? = null): ApiResult<List<Song>> {
        return withContext(Dispatchers.IO) {
            try {
                // ponytail: 同 searchArtist——Meting API 不支持按关键词搜专辑（无 type=album 关键词搜索）。
                // 用 type=search 搜歌曲后按 album 字段过滤，再由 UI 层按 album 聚合成专辑卡片。
                // 天花板：limit=30 截断，专辑歌曲超出 limit 会缺；升级路径：cloudsearch type=10。
                val currentSource = source ?: MusicSourceManager.getCurrentSource()
                val results = api.search(
                    server = currentSource.metingServerTag,
                    keyword = query
                ).map { it.toSong(currentSource) }
                    .filter { song ->
                        song.album.contains(query, ignoreCase = true)
                    }
                ApiResult.Success(results)
            } catch (e: Exception) {
                android.util.Log.e("MusicRepo", "Search album failed", e)
                ApiResult.Error(e)
            }
        }
    }

    // ============================================================
    // Song URL — Meting API URL 字符串（全曲，无视会员）
    // ============================================================
    // ponytail: Meting /url 端点返回 HTTP 302 重定向到 CDN 音频流，不是 URL 字符串。
    // 原始设计：直接返回 Meting API URL 字符串给 MediaPlayer，MediaPlayer 原生处理 302 重定向。
    // 不通过 OkHttp/Retrofit 解析响应（会拿到二进制音频数据导致 MediaPlayer 崩溃）。
    // 天花板：依赖 api.qijieya.cn 可用性；升级路径：自建 Meting 服务器。

    /**
     * ponytail: 按优先级串行解析（type=url）。
     * 依次探测 baseUrlPriority 各镜像，命中「完整音频」即返回并复用。此前多镜像并发竞速，
     * 实测 injahow/jinghuashang 对 VIP 曲会返回 ~481KB 试听片段（qijieya 返回完整版），
     * 快而坏的镜像先胜出就导致「播试听/跳歌」。串行取首个完整音频 = 比对服务器哪个能用用哪个。
     * 探针只拉 0-0 字节判类型/总大小，不下载正文；短超时让全挂场景快速 null，交由跨源回退。
     * 天花板：依赖首个（qijieya）可用性；升级路径：自建 Meting 服务器 / 对坏镜像动态封禁。
     */
    private suspend fun raceMetingUrl(path: String): String? = withContext(Dispatchers.IO) {
        val bases = baseUrlPriority.distinct()
        // ponytail: 探针专用短超时 client——只取 0 字节包头判断音频类型与总大小，
        // 镜像不可达时快速落空继续试下一个，避免 30s readTimeout 卡住起播。
        val probeClient = client.newBuilder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .build()
        for (base in bases) {
            val req = okhttp3.Request.Builder().url("${base.trimEnd('/')}/$path")
                .header("Range", "bytes=0-0")
                .header("User-Agent", "Mozilla/5.0").build()
            try {
                probeClient.newCall(req).execute().use { resp ->
                    val ct = resp.header("Content-Type") ?: ""
                    val looksAudio = (resp.code == 200 || resp.code == 206) &&
                        ct.startsWith("audio", ignoreCase = true)
                    if (!looksAudio) return@use
                    // 试听片段拦截：<TRIAL_CLIP_MAX_BYTES 判为 VIP 试听拒收，落到下一个镜像；
                    // 全部镜像均试听则返回 null，交由 MusicService 跨源找完整版，杜绝 30s 片段开播。
                    val total = resp.header("Content-Range")?.substringAfterLast('/')?.toLongOrNull()
                        ?: if (resp.code == 200) resp.header("Content-Length")?.toLongOrNull() else null
                    if (total != null && total in 1 until TRIAL_CLIP_MAX_BYTES) {
                        android.util.Log.w("MusicRepo", "Probe $base returned trial-sized audio ($total bytes < $TRIAL_CLIP_MAX_BYTES), skip")
                        return@use
                    }
                    activeMetingBaseUrl = base
                    return@withContext "${base.trimEnd('/')}/$path"
                }
            } catch (_: Exception) {
                // 该镜像不可达/超时，继续试下一个
            }
        }
        null
    }

    /**
     * 网易云**官方**播放链接（免登录、免镜像）：`music.163.com/api/song/enhance/player/url`。
     *
     * 来源：`E:\参考\qingmusic_extract\REVERSE_ENGINEERING.md` §4「网易云 eapi 加密算法」同族的官方接口，
     * 青听音乐在用。2026-09-25 实测：普通歌 200 / 1137B，VIP-only 歌 `code=-110` + `url=null`。
     *
     * 为什么必须放在镜像之前：镜像 `musicapi.qijieya.cn` 本机实测整站 521，旧顺序（镜像 song/url → Meting）
     * 每次取播都要先白等一轮超时。官方接口不经任何第三方，是镜像挂掉时唯一可用的直连。
     *
     * 拒收规则（实测标定，非猜测）：
     *  - `code != 200` → 拒（VIP-only 返回 -110）
     *  - `url` 空 / 非 http → 拒
     *  - `freeTrialInfo` 非 null → 拒（免费号拿 VIP 歌的试听片段）
     * 实测 VIP-only 歌直接不给 url，因此不存在「试听当整曲」的风险面；此处仍保留三查作纵深防御。
     *
     * @param br 码率：320000 = 320k mp3（默认）。更高码率（999000 flac）需有版权/VIP，否则同样 code=-110。
     */
    suspend fun getOfficialNeteaseSongUrl(id: String, br: Int = 320000): String? = withContext(Dispatchers.IO) {
        runCatching {
            val req = okhttp3.Request.Builder()
                .url("https://music.163.com/api/song/enhance/player/url?id=$id&ids=%5B$id%5D&br=$br")
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
                .header("Referer", "https://music.163.com")
                .build()
            val body = neteaseOkClient.newCall(req).execute().use { it.body?.string() ?: "" }
            if (body.isBlank()) return@runCatching null
            val obj = gson.fromJson(body.trimStart('\uFEFF', '\uFFFD', ' '), com.google.gson.JsonObject::class.java)
            val d0 = obj.getAsJsonArray("data")?.firstOrNull()?.asJsonObject ?: return@runCatching null
            val code = d0.get("code")?.takeIf { it.isJsonPrimitive }?.asInt ?: -1
            if (code != 200) return@runCatching null
            d0.get("freeTrialInfo")?.takeIf { !it.isJsonNull }?.let { return@runCatching null }
            val url = d0.get("url")?.takeIf { it.isJsonPrimitive }?.asString?.trim()
            url?.takeIf { it.startsWith("http", ignoreCase = true) }
        }.getOrNull()
    }

    suspend fun getSongUrl(id: String, source: MusicSource? = null, mid: String? = null): String? {
        return withContext(Dispatchers.IO) {
            // ponytail: 本地/URI 路径不解析——直接返回 null，避免 content:// 当 id 发向 meting
            if (id.startsWith("content:", ignoreCase = true) || id.startsWith("file:", ignoreCase = true) || id.startsWith("/")) {
                android.util.Log.i("MusicRepo", "Local path detected as id, skipping URL resolution: ${id.take(50)}")
                return@withContext null
            }
            val currentSource = source ?: MusicSourceManager.getCurrentSource()
            try {
                // ponytail: 汽水走 vid→douyin 解析，不走 Meting
                if (currentSource == MusicSource.QISHUI) return@withContext null

                // ponytail: 网易云整曲优先——163api song/url 直出 CDN 整曲 URL（含会员 VIP 歌），
                // Meting 对 VIP 只返回约 30s 试播片段（见 CacheManager 时长校验）。
                // 163api 失败/返回空 URL 时回退下方 Meting 并发解析，零回归。
                if (currentSource == MusicSource.NETEASE) {
                    // 官方直连优先：不经第三方，应在最前。普通歌直接返回完整 CDN 链。
                    getOfficialNeteaseSongUrl(id)?.let {
                        android.util.Log.i("MusicRepo", "Netease OFFICIAL full URL for $id: ${it.take(60)}")
                        return@withContext it
                    }
                    // 2026-09-28 链路清理：原「163api song/url（musicapi.qijieya.cn）」这一层已实测**整站 521**
                    // （网关活着、后端全挂），每轮取播都要白等约 385ms 才落到 Meting —— 已整块移除。
                    // 实测（《大象的葬礼》徐佳莹）：官方直连对 VIP 歌返回 `code=-110`（url=null）拿不到；
                    // 此后的 **齐杰 Meting**（api.qijieya.cn/meting/?server=netease）才是网易 VIP 曲的
                    // 唯一可播通道（实测 `206 audio/mpeg` → 重定向到 m801.music.126.net）。
                    // fall through 到下方 Meting 解析。
                }

                // G5: B站音源直连 DASH 音频流（不走 Meting）
                if (currentSource == MusicSource.BILI) {
                    return@withContext BiliApi.getPlayUrl(client, id)
                }

                // 2026-09-21: 酷我直连 CDN 直链（不在公网 Meting 上，必须直连）
                if (currentSource == MusicSource.KUWO) {
                    // ponytail(阶段2): 全局音质偏好→KuWoApi.Quality（pref 读 getSongUrl，切歌/重播自然生效）
                    val quality = if (PlaybackQualityStore.getLevel(currentSource.server) == "lossless")
                        KuWoApi.Quality.LOSSLESS else KuWoApi.Quality.STANDARD
                    val directUrl = KuWoApi.getPlayUrl(client, id, quality)
                    if (directUrl != null) {
                        android.util.Log.i("MusicRepo", "KuWo direct URL for $id (${quality.level}): ${directUrl.take(60)}")
                        return@withContext directUrl
                    }
                    // ponytail(阶段2): flac 对多数歌需 VIP 拿不到 URL → 自动回退标准 mp3，
                    // 避免「切到无损 → 0 URL → 跨源空转」导致这首歌没声。偏好仍记 lossless，
                    // 仅本曲降级标准；用户可再切回试。
                    if (quality == KuWoApi.Quality.LOSSLESS) {
                        val standardUrl = KuWoApi.getPlayUrl(client, id, KuWoApi.Quality.STANDARD)
                        if (standardUrl != null) {
                            android.util.Log.i("MusicRepo", "KuWo lossless failed, fell back to standard for $id: ${standardUrl.take(60)}")
                            return@withContext standardUrl
                        }
                    }
                    // 2026-09-28：酷我已关闭可见性（见 MusicSource.UNSEALED_USABLE）。此分支仅为
                    // **历史歌**（song.source=="kuwo"）保留兜底。直连失败不再 fall through 到
                    // meting=kuwo —— 齐杰 Meting 无 server=kuwo，那一步必然白等一轮超时。
                    // 直接返回 null，让 MusicService 立刻走跨源回退（网易/QQ/酷狗/咪咕）。
                    android.util.Log.w("MusicRepo", "KuWo direct failed for $id, return null for cross-source fallback")
                    return@withContext null
                }

                // ponytail: 酷狗走 gateway.kugou.com 直连——Meting server=kugou 不稳定（搜索端已绕开）
                if (currentSource == MusicSource.KUGOU) {
                    val raw = com.melodyflow.app.data.KuGouApi.getSongUrl(client, id)
                    val directUrl = com.melodyflow.app.data.KuGouApi.parseSongUrl(raw)
                    if (!directUrl.isNullOrBlank()) {
                        android.util.Log.i("MusicRepo", "KuGou direct URL for $id: ${directUrl.take(50)}")
                        return@withContext directUrl
                    }
                    // 直连失败回退 Meting
                    android.util.Log.w("MusicRepo", "KuGou direct failed, fallback to Meting for $id")
                }

                // ponytail: QQ 走 musicu.fcg 直连换 vkey——匿名请求可能被拒(code 500003)，有 Cookie 时可成功
                // 天花板：匿名请求只能拿免费歌曲，VIP 歌曲需 Cookie（purl 为空时 parseSongUrl 返回 null 触发跨源回退）
                if (currentSource == MusicSource.QQ) {
                    val effectiveMid = mid?.takeIf { it.isNotBlank() } ?: id
                    // 1. 尝试 QQ 直连
                    try {
                        val directUrl = com.melodyflow.app.data.QqMusicApi.getSongUrl(client, effectiveMid)
                        if (!directUrl.isNullOrBlank()) {
                            android.util.Log.i("MusicRepo", "QQ direct URL for mid=$effectiveMid: ${directUrl.take(50)}")
                            return@withContext directUrl
                        }
                    } catch (_: Exception) { }

                    // 2. 直连失败——多镜像并发向 Meting 要音频（谁先返回可播 URL 用谁）
                    // ponytail: 只认 200/206 + audio Content-Type，VIP 被拒返回的 403/HTML 一律判失败，
                    // 不再把坏 URL 当成功，跨源回退及时触发。
                    val metingUrl = raceMetingUrl("meting/?server=tencent&type=url&id=$effectiveMid")
                    if (metingUrl != null) {
                        android.util.Log.i("MusicRepo", "QQ Meting has valid audio for mid=$effectiveMid: ${metingUrl.take(60)}")
                        return@withContext metingUrl
                    }
                    android.util.Log.w("MusicRepo", "No Meting audio for QQ mid=$effectiveMid (VIP?), returning null for cross-source fallback")
                    // ponytail: 返回 null 让 MusicService 走 tryCrossSource() 跨源回退找网易云同名曲
                    return@withContext null
                }

                // 网易云 + QQ/酷狗直连失败回退：统一走 Meting URL 代理（302 重定向到 CDN）——多镜像并发取最快可播链
                // MediaPlayer 原生跟随 302，无需在此解析响应
                val effectiveId = if (currentSource == MusicSource.QQ) (mid?.takeIf { it.isNotBlank() } ?: id) else id
                val url = raceMetingUrl("meting/?server=${currentSource.metingServerTag}&type=url&id=$effectiveId")
                if (url != null) {
                    android.util.Log.i("MusicRepo", "Meting concurrent URL for $id from ${currentSource.server}: ${url.take(60)}")
                }
                url
            } catch (e: Exception) {
                android.util.Log.e("MusicRepo", "Failed to get URL for $id from ${currentSource.server}", e)
                null
            }
        }
    }
    
    /**
     * A1: 预解析最终可播放音频直链。
     *
     * Meting type=url 返回 302 重定向到 CDN 音频；部分 ROM（MIUI）的 MediaPlayer
     * 不跟随跨域 302，会把 text/html 的 302 响应体当成媒体去解码 -> MediaPlayer Error(1,-1010)。
     * 这里用 OkHttp 主动跟随重定向，拿到最终直链音频 URL 再交给 MediaPlayer，
     * 彻底规避重定向导致的 -1010。最终 URL 仍带 CDN 签名时效，与旧行为一致。
     *
     * - 非 http(s)（本地/缓存文件）直接原样返回，零开销。
     * - 跟随后用 Content-Type 以 audio 开头（或已知音频扩展名）校验；校验失败回退原始 URL（保持旧行为，不引入回归）。
     */
    suspend fun resolvePlayableUrl(rawUrl: String): String = withContext(Dispatchers.IO) {
        if (!rawUrl.startsWith("http", ignoreCase = true)) return@withContext rawUrl
        try {
            val request = okhttp3.Request.Builder()
                .url(rawUrl)
                .header("Range", "bytes=0-0")
                .header("User-Agent", "Mozilla/5.0")
                .build()
            val response = client.newCall(request).execute()
            try {
                val finalUrl = response.request.url.toString()
                val ct = response.header("Content-Type") ?: ""
                val audioExt = Regex("\\.(mp3|m4a|aac|flac|ogg|wav|wma|opus|webm|mka)(\\?.*)?$", RegexOption.IGNORE_CASE)
                val isAudio = ct.startsWith("audio", ignoreCase = true) ||
                    finalUrl.matches(audioExt)
                if (response.isSuccessful && isAudio) {
                    android.util.Log.i("MusicRepo", "resolvePlayableUrl: $rawUrl -> $finalUrl (ct=$ct)")
                    finalUrl
                } else {
                    android.util.Log.w("MusicRepo", "resolvePlayableUrl: 非音频($ct) 回退原始 URL")
                    rawUrl
                }
            } finally {
                response.close()
            }
        } catch (e: Exception) {
            android.util.Log.w("MusicRepo", "resolvePlayableUrl 失败 ${rawUrl.take(40)}: ${e.message}, 回退")
            rawUrl
        }
    }

    // Try both sources for song URL
    suspend fun getSongUrlWithFallback(id: String, mid: String? = null): Pair<String?, MusicSource> {
        val currentSource = MusicSourceManager.getCurrentSource()
        
        // First try current source
        var url = getSongUrl(id, currentSource, mid)
        if (!url.isNullOrBlank()) {
            return url to currentSource
        }
        
        // Fallback to other source
        val otherSource = MusicSourceManager.getOtherSource(currentSource)
        url = getSongUrl(id, otherSource, mid)
        return url to if (!url.isNullOrBlank()) otherSource else currentSource
    }

    /**
     * Get song details by song ID using getSongInfo API.
     * This uses the same API that gets song URLs, which returns full song details.
     */
    suspend fun getSongDetailById(songId: String, source: MusicSource? = null): Song? {
        return withContext(Dispatchers.IO) {
            try {
                android.util.Log.i("MusicRepo", "Getting song detail for ID: $songId")
                
                val currentSource = source ?: MusicSourceManager.getCurrentSource()
                
                // Try using getSongInfo API (same as getting song URL)
                val results = api.getSongInfo(
                    server = currentSource.metingServerTag,
                    id = songId
                )
                android.util.Log.i("MusicRepo", "API returned ${results.size} results")
                
                val result = results.firstOrNull()
                
                if (result != null && result.title.isNotBlank()) {
                    android.util.Log.i("MusicRepo", "Got song from API: title=${result.title}, artist=${result.artist}, author=${result.author}, pic=${result.pic}")
                    
                    // 从 URL 中提取歌曲 ID
                    val extractedId = extractIdFromUrl(result.url) ?: songId
                    
                    return@withContext Song(
                        id = extractedId,
                        name = result.title,
                        artist = result.artist.ifBlank { result.author.ifBlank { "未知艺术家" } },
                        album = result.album,
                        pic = result.pic,
                        url = result.url,
                        lrc = result.lrc.ifBlank { null },
                        duration = result.duration,
                        isCached = false,
                        source = currentSource.name
                    )
                }
                
                android.util.Log.w("MusicRepo", "Could not get song detail for $songId")
                
                // 如果当前源没有结果，尝试另一个源
                val otherSource = MusicSourceManager.getOtherSource(currentSource)
                val fallbackResults = api.getSongInfo(
                    server = otherSource.server,
                    id = songId
                )
                
                val fallbackResult = fallbackResults.firstOrNull()
                if (fallbackResult != null && fallbackResult.title.isNotBlank()) {
                    android.util.Log.i("MusicRepo", "Got song from fallback source ${otherSource.server}: title=${fallbackResult.title}")
                    val extractedId = extractIdFromUrl(fallbackResult.url) ?: songId
                    
                    return@withContext Song(
                        id = extractedId,
                        name = fallbackResult.title,
                        artist = fallbackResult.artist.ifBlank { fallbackResult.author.ifBlank { "未知艺术家" } },
                        album = fallbackResult.album,
                        pic = fallbackResult.pic,
                        url = fallbackResult.url,
                        lrc = fallbackResult.lrc.ifBlank { null },
                        duration = fallbackResult.duration,
                        isCached = false,
                        source = otherSource.name
                    )
                }
                
                null
            } catch (e: Exception) {
                android.util.Log.e("MusicRepo", "Error getting song detail for $songId", e)
                null
            }
        }
    }

    /**
     * Get multiple candidate URLs for a song.
     * First tries Meting API proxy URL, then Netease direct URL as fallback.
     */
    suspend fun getSongUrlCandidates(id: String, source: MusicSource? = null, mid: String? = null): List<String> {
        val currentSource = source ?: MusicSourceManager.getCurrentSource()
        val urls = mutableListOf<String>()
        val metingUrl = getSongUrl(id, currentSource, mid)
        if (!metingUrl.isNullOrBlank()) urls.add(metingUrl)
        return urls
    }

    /**
     * Get song URL candidates with fallback - optimized for speed
     * Try current source first, if fails try other source
     */
    suspend fun getSongUrlCandidatesWithFallback(id: String, mid: String? = null): List<String> {
        val urls = mutableListOf<String>()
        val startTime = System.currentTimeMillis()
        
        val currentSource = MusicSourceManager.getCurrentSource()
        val otherSource = MusicSourceManager.getOtherSource(currentSource)
        
        // Try current source first - fastest
        val currentUrl = getSongUrlWithRetry(id, currentSource, mid = mid)
        if (!currentUrl.isNullOrBlank()) {
            urls.add(currentUrl)
        }
        
        // Only try other source if current failed
        if (urls.isEmpty()) {
            val otherUrl = getSongUrlWithRetry(id, otherSource, mid = mid)
            if (!otherUrl.isNullOrBlank()) {
                urls.add(otherUrl)
            }
        }
        
        val elapsed = System.currentTimeMillis() - startTime
        android.util.Log.i("MusicRepo", "getSongUrlCandidatesWithFallback for $id: ${urls.size} URLs found in ${elapsed}ms")
        return urls
    }
    
    /**
     * Get song URL from a specific source only
     */
    suspend fun getSongUrlFromSource(id: String, source: MusicSource, mid: String? = null): List<String> {
        val urls = mutableListOf<String>()
        val startTime = System.currentTimeMillis()
        
        val url = getSongUrlWithRetry(id, source, mid = mid)
        if (!url.isNullOrBlank()) {
            urls.add(url)
        }
        
        val elapsed = System.currentTimeMillis() - startTime
        android.util.Log.i("MusicRepo", "getSongUrlFromSource for $id from ${source.server}: ${urls.size} URLs found in ${elapsed}ms")
        return urls
    }
    
    /**
     * Get song URL with retry support - optimized for speed
     */
    private suspend fun getSongUrlWithRetry(id: String, source: MusicSource, maxRetries: Int = 1, mid: String? = null): String? {
        var lastError: String? = null
        
        for (attempt in 0..maxRetries) {
            try {
                if (attempt > 0) {
                    android.util.Log.i("MusicRepo", "Retry ${attempt} for song $id from ${source.server}")
                    delay(100L) // Fast retry
                }
                val url = getSongUrl(id, source, mid)
                if (!url.isNullOrBlank()) {
                    return url
                }
            } catch (e: Exception) {
                lastError = e.message
                android.util.Log.w("MusicRepo", "getSongUrlWithRetry attempt ${attempt} failed for $id from ${source.server}: ${e.message}")
            }
        }
        
        android.util.Log.w("MusicRepo", "All ${maxRetries + 1} attempts failed for $id from ${source.server}: $lastError")
        return null
    }

    /**
     * Download a song to a local file. Returns true if successful (file > 1KB and not HTML).
     * Optimized for speed with minimal retries.
     */
    suspend fun downloadSongToFile(url: String, outputFile: java.io.File, maxRetries: Int = 2): Boolean = withContext(Dispatchers.IO) {
        var lastError: Exception? = null
        
        for (attempt in 0..maxRetries) {
            try {
                if (attempt > 0) {
                    android.util.Log.i("MusicRepo", "Retry download attempt ${attempt} for ${outputFile.name}")
                    delay(200L) // Fast retry
                }
                
                val request = okhttp3.Request.Builder()
                    .url(url)
                    .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
                    .build()
                    
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        android.util.Log.w("MusicRepo", "Download attempt ${attempt} failed: HTTP ${response.code} for $url")
                        lastError = Exception("HTTP ${response.code}")
                        return@withContext false
                    }
                    
                    if (response.body == null) {
                        android.util.Log.w("MusicRepo", "Download attempt ${attempt}: Empty response body for $url")
                        lastError = Exception("Empty response body")
                        return@withContext false
                    }
                    
                    val contentType = response.header("Content-Type") ?: ""
                    if (contentType.contains("text/html") || contentType.contains("application/json")) {
                        android.util.Log.w("MusicRepo", "Download attempt ${attempt}: Invalid content type $contentType for $url")
                        lastError = Exception("Invalid content type: $contentType")
                        return@withContext false
                    }
                    
                    val body = response.body ?: return@withContext false
                    val contentLength = body.contentLength()
                    
                    body.byteStream().use { input ->
                        java.io.FileOutputStream(outputFile).use { output ->
                            val buffer = ByteArray(8192)
                            var bytesRead: Int
                            while (input.read(buffer).also { bytesRead = it } != -1) {
                                output.write(buffer, 0, bytesRead)
                            }
                        }
                    }
                    
                    val fileSize = outputFile.length()
                    val minSize = if (contentLength > 0) (contentLength * 0.1).toLong().coerceAtLeast(1024) else 1024
                    
                    if (fileSize < minSize) {
                        android.util.Log.w("MusicRepo", "Download attempt ${attempt}: File too small ($fileSize bytes) for $url")
                        lastError = Exception("File too small: $fileSize bytes")
                        outputFile.delete()
                        return@withContext false
                    }
                    
                    android.util.Log.i("MusicRepo", "Download successful: ${outputFile.name} (${fileSize} bytes)")
                    return@withContext true
                }
            } catch (e: java.net.SocketTimeoutException) {
                android.util.Log.w("MusicRepo", "Download attempt ${attempt} timed out: ${e.message}")
                lastError = e
                outputFile.delete()
            } catch (e: java.net.UnknownHostException) {
                android.util.Log.w("MusicRepo", "Download attempt ${attempt}: Network error (Unknown host): ${e.message}")
                lastError = e
                outputFile.delete()
            } catch (e: Exception) {
                android.util.Log.w("MusicRepo", "Download attempt ${attempt} failed: ${e.message}")
                lastError = e
                outputFile.delete()
            }
        }
        
        android.util.Log.e("MusicRepo", "All download attempts failed for $url: ${lastError?.message}")
        false
    }

    // ============================================================
    // Song info
    // ============================================================

    suspend fun getSongInfo(id: String, source: MusicSource? = null): ApiResult<Song?> {
        return withContext(Dispatchers.IO) {
            try {
                val currentSource = source ?: MusicSourceManager.getCurrentSource()
                val results = api.getSongInfo(
                    server = currentSource.metingServerTag,
                    id = id
                )
                val song = results.firstOrNull()?.toSong(currentSource)
                ApiResult.Success(song)
            } catch (e: Exception) {
                android.util.Log.e("MusicRepo", "getSongInfo failed", e)
                ApiResult.Error(e)
            }
        }
    }

    // ============================================================
    // Lyrics
    // ============================================================

    suspend fun getLyrics(id: String, source: MusicSource? = null, existingLrc: String? = null, mid: String? = null, title: String? = null, artist: String? = null): String? {
        // ponytail: 本地/URI 路径不取歌词——content:// 发向 meting 必然空响应，直接跳过
        if (id.startsWith("content:", ignoreCase = true) || id.startsWith("file:", ignoreCase = true) || id.startsWith("/")) {
            android.util.Log.i("MusicRepo", "Local path detected as lyrics id, skipping: ${id.take(50)}")
            return null
        }

        // ponytail: 咪咕直连——Song.lrc 存的是 lyricUrl（LRC 文本地址），非缓存文本。MetingPlugin 把 song.lrc 传进
        // existingLrc 参数，此处识别 http URL 直接下载 LRC，miss 则继续走通用歌词链（跨源/LRCLIB 兜底）。
        if (existingLrc?.startsWith("http", ignoreCase = true) == true) {
            val miguLrc = MiguApi.getLyric(client, existingLrc)
            if (!miguLrc.isNullOrBlank()) {
                android.util.Log.i("MusicRepo", "Migu lyric from lyricUrl for $id -> ${miguLrc.length} chars")
                return miguLrc
            }
        }

        // C2 补全（最后入口）：existingLrc 是已缓存的歌词。占位歌词（纯音乐/暂无歌词）此前会被
        // LyricsCache 缓存（非空即缓存），下次进播放页从缓存直接 return，LRCLIB 兜底仍到不了。
        // 识别为占位后不返回，继续走 meting → R1 跨源 → LRCLIB 全链兜底。
        if (!existingLrc.isNullOrBlank() && !isInstrumentalPlaceholder(existingLrc)) {
            return existingLrc
        }

        val currentSource = source ?: MusicSourceManager.getCurrentSource()

        // ponytail: 新音源直连原生歌词——kw/kg 优先用各自官方接口（比 meting 聚合更准、覆盖更广）。
        // mg 已在上面 existingLrc→lyricUrl 下载；bili 无官方歌词接口，落 meting/LRCLIB 兜底。
        when (currentSource) {
            MusicSource.KUWO -> {
                val kuwo = KuWoApi.getLyric(client, id)
                if (!kuwo.isNullOrBlank()) {
                    android.util.Log.i("MusicRepo", "Lyric from KuWo native for $id")
                    return kuwo
                }
            }
            MusicSource.KUGOU -> {
                val kugou = KuGouApi.getLyric(client, id, title ?: "", artist ?: "")
                if (kugou.isNotBlank()) {
                    android.util.Log.i("MusicRepo", "Lyric from KuGou native for $id")
                    return kugou
                }
            }
            else -> {}
        }

        // ponytail(精简): 停用 KuGou/QqMusic 单独歌词接口 + 跨源歌词回退——统一走下方 meting 通用（index）
        // 与 LRCLIB 兜底。meting server 已覆盖 netease/tencent/kugou/migu，单接口冗余。

        val metingResult = try {
            val rawJson = api.getLrc(
                server = currentSource.metingServerTag,
                id = id
            )
            parseLrcFromMeting(rawJson)
        } catch (e: Exception) {
            android.util.Log.e("MusicRepo", "Failed to get lyrics from ${currentSource.server}", e)
            null
        }

        // C2: 网易云无词曲返回「纯音乐，请欣赏」占位（带时间戳），被当成有效歌词会提前 return，
        // 导致 LRCLIB 兜底永不到达（真机回归实证：穷举 13 曲风 100+ 首 0 首命中兜底）。
        // 识别为占位后继续走 R1 跨源 + LRCLIB 兜底。
        if (!metingResult.isNullOrBlank() && !isInstrumentalPlaceholder(metingResult)) return metingResult

        val isNetease = currentSource.server.equals("netease", ignoreCase = true)

        // 1) 网易云官方（覆盖最广：按 id 或标题+歌手反查；多数歌曲命中，优先于社区库）
        val officialLyric = getNeteaseOfficialLyric(
            neteaseId = if (isNetease) id else null,
            title = title, artist = artist
        )
        if (!officialLyric.isNullOrBlank()) {
            android.util.Log.i("MusicRepo", "Lyric from Netease official for $title")
            return officialLyric
        }

        // 2) LRCLIB 开源社区库（标题+歌手，带时间戳 syncedLyrics），补官方漏掉的冷门曲
        if (!title.isNullOrBlank()) {
            try {
                val lrclibLyric = getLyricsFromLrclib(title, artist ?: "")
                if (!lrclibLyric.isNullOrBlank()) {
                    android.util.Log.i("MusicRepo", "Lyric from LRCLIB fallback for $title")
                    return lrclibLyric
                }
            } catch (e: Exception) {
                android.util.Log.w("MusicRepo", "LRCLIB fallback failed for $title: ${e.message}")
            }
        }

        // 3) QQ 音乐官方（仅当前源为 QQ 且带 mid 时；返回 Base64 编码 LRC，需解码）
        val qqLyric = getQqOfficialLyric(if (isNetease) null else mid)
        if (!qqLyric.isNullOrBlank()) {
            android.util.Log.i("MusicRepo", "Lyric from QQ official for $title")
            return qqLyric
        }

        return null
    }

    /**
     * ponytail: 官方链路兜底 —— 网易云官方歌词接口 music.163.com/api/song/lyric。
     * 仅当 Meting 聚合 + LRCLIB 社区库都未命中时调用：按网易云 id（或标题+歌手反查）取官方主歌词（lrc.lyric），
     * 命中占位（纯音乐）则跳过；极少情况主 lrc 空但 yrc 词级时间戳有内容时回退到 yrc。
     */
    private suspend fun getNeteaseOfficialLyric(
        neteaseId: String? = null,
        title: String? = null,
        artist: String? = null
    ): String? = withContext(Dispatchers.IO) {
        val id = resolveNeteaseId(neteaseId, title, artist) ?: return@withContext null
        try {
            val url = "https://music.163.com/api/song/lyric?id=$id&lv=-1&tv=-1&rv=-1&yv=-1"
            val req = okhttp3.Request.Builder().url(url)
                .header("User-Agent", "Mozilla/5.0")
                .header("Referer", "https://music.163.com/")
                .build()
            client.newCall(req).execute().use { resp ->
                val json = resp.body?.string() ?: return@withContext null
                val wrapper = gson.fromJson(json, NeteaseLyricWrapper::class.java)
                val main = wrapper?.lrc?.lyric?.takeIf { it.isNotBlank() && !isInstrumentalPlaceholder(it) }
                if (main != null) return@withContext main
            }
        } catch (e: Exception) {
            android.util.Log.w("MusicRepo", "Netease official lyric failed for id=$id: ${e.message}")
        }
        return@withContext null
    }

    /**
     * 腾讯 QQ 音乐官方歌词兜底（c.y.qq.com/lyric/fcgi-bin/fcg_query_lyric_new.fcg）。
     * 仅当当前音源为 QQ 且歌曲带 songmid 时调用；接口返回的 lyric 字段为 Base64 编码的 LRC，需解码。
     * 命中占位（纯音乐）则跳过，继续上层结果。
     */
    private suspend fun getQqOfficialLyric(mid: String?): String? = withContext(Dispatchers.IO) {
        if (mid.isNullOrBlank()) return@withContext null
        try {
            val url = "https://c.y.qq.com/lyric/fcgi-bin/fcg_query_lyric_new.fcg?songmid=$mid" +
                "&pcachetime=${System.currentTimeMillis()}&g_tk=5381&loginUin=0&hostUin=0" +
                "&inCharset=utf8&outCharset=utf-8&notice=0&platform=yqq&needNewCode=0&format=json"
            val req = okhttp3.Request.Builder().url(url)
                .header("User-Agent", "Mozilla/5.0")
                .header("Referer", "https://y.qq.com/")
                .build()
            client.newCall(req).execute().use { resp ->
                val json = resp.body?.string() ?: return@withContext null
                val obj = gson.fromJson(json, com.google.gson.JsonObject::class.java) ?: return@withContext null
                val lyricB64 = obj.get("lyric")?.takeIf { it.isJsonPrimitive }?.asString
                if (lyricB64.isNullOrBlank()) return@withContext null
                val decoded = runCatching {
                    String(android.util.Base64.decode(lyricB64, android.util.Base64.DEFAULT))
                }.getOrNull() ?: return@withContext null
                decoded.takeIf { it.isNotBlank() && !isInstrumentalPlaceholder(it) }
            }
        } catch (e: Exception) {
            android.util.Log.w("MusicRepo", "QQ official lyric failed for mid=$mid: ${e.message}")
            null
        }
    }

    /**
     * ponytail: C2 — LRCLIB（https://lrclib.net）免 key 开源歌词兜底。
     * 优先取带时间戳的 syncedLyrics；仅在全部 Meting 源失败后调用。
     */
    private suspend fun getLyricsFromLrclib(title: String, artist: String): String? = withContext(Dispatchers.IO) {
        if (title.isBlank()) return@withContext null
        val ua = "MelodyFlow/3.9.0"
        val enc = { s: String -> java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20") }
        try {
            // 1) get 精确匹配
            val getUrl = "https://lrclib.net/api/get?artist_name=${enc(artist)}&track_name=${enc(title)}"
            val getReq = okhttp3.Request.Builder().url(getUrl).header("User-Agent", ua).build()
            client.newCall(getReq).execute().use { resp ->
                val json = resp.body?.string()
                if (!json.isNullOrBlank()) {
                    val track = gson.fromJson(json, LrclibTrack::class.java)
                    val synced = track?.syncedLyrics?.takeIf { it.isNotBlank() }
                    if (synced != null) return@withContext synced
                }
            }
            // 2) search 兜底，挑首个带 syncedLyrics 的结果
            val searchUrl = "https://lrclib.net/api/search?artist_name=${enc(artist)}&track_name=${enc(title)}"
            val searchReq = okhttp3.Request.Builder().url(searchUrl).header("User-Agent", ua).build()
            client.newCall(searchReq).execute().use { resp ->
                val json = resp.body?.string()
                if (!json.isNullOrBlank()) {
                    // ponytail: R4 — LRCLIB 异常时返回错误对象而非数组，fromJson 会得到 null（平台类型），
                    // firstOrNull 直接 NPE。补 emptyArray() 兜底，走正常空结果路径而不是异常路径。
                    val list = gson.fromJson(json, Array<LrclibTrack>::class.java) ?: emptyArray()
                    val hit = list.firstOrNull { !it.syncedLyrics.isNullOrBlank() }
                    if (hit?.syncedLyrics != null) return@withContext hit.syncedLyrics
                }
            }
        } catch (e: Exception) {
            android.util.Log.w("MusicRepo", "LRCLIB request failed for $title/$artist: ${e.message}")
        }
        return@withContext null
    }

    /**
     * ponytail: F3 — LRCLIB 手动歌词匹配候选搜索。
     * 自动兜底（getLyricsFromLrclib 取首个命中）不准时，播放页手动匹配弹窗调用本方法
     * 展示候选列表供用户选择。仅返回带 syncedLyrics 的项（无时间戳纯文本无逐行滚动价值）。
     */
    suspend fun searchLrclibTracks(track: String, artist: String): List<LrclibTrack> = withContext(Dispatchers.IO) {
        if (track.isBlank()) return@withContext emptyList()
        val ua = "MelodyFlow/3.9.0"
        val enc = { s: String -> java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20") }
        try {
            val url = "https://lrclib.net/api/search?artist_name=${enc(artist)}&track_name=${enc(track)}"
            val req = okhttp3.Request.Builder().url(url).header("User-Agent", ua).build()
            client.newCall(req).execute().use { resp ->
                val json = resp.body?.string()
                if (json.isNullOrBlank()) return@withContext emptyList()
                // 异常时 LRCLIB 返回错误对象而非数组——R4 同款 emptyArray() 兜底
                gson.fromJson(json, Array<LrclibTrack>::class.java)
                    ?.filter { !it.syncedLyrics.isNullOrBlank() }
                    ?: emptyList()
            }
        } catch (e: Exception) {
            android.util.Log.w("MusicRepo", "LRCLIB search failed for $track/$artist: ${e.message}")
            emptyList()
        }
    }

    /**
     * ponytail: F1 — 歌词增强（翻译 + 罗马音）。
     * 一次请求同时取网易云 tlyric 与 romalrc（URL 带 tv=-1&rv=-1），按时间戳分别对齐原文。
     * 非网易云音源先用标题+歌手解析出网易云 id 再取（仅一次搜索 + 一次请求）。
     * 任一缺失返回 null，调用方照常只显示原文。
     */
    suspend fun getLyricExtras(
        neteaseId: String? = null,
        title: String? = null,
        artist: String? = null
    ): Triple<String?, String?, String?> = withContext(Dispatchers.IO) {
        val id = resolveNeteaseId(neteaseId, title, artist) ?: return@withContext Triple(null, null, null)
        try {
            // G1: 加 yv=-1 让响应携带 yrc（词级时间戳歌词）；lv/tv/rv 分别取原文/翻译/罗马音
            val url = "https://music.163.com/api/song/lyric?id=$id&lv=-1&tv=-1&rv=-1&yv=-1"
            val req = okhttp3.Request.Builder().url(url)
                .header("User-Agent", "Mozilla/5.0")
                .header("Referer", "https://music.163.com/")
                .build()
            client.newCall(req).execute().use { resp ->
                val json = resp.body?.string()
                if (json.isNullOrBlank()) return@withContext Triple(null, null, null)
                val wrapper = gson.fromJson(json, NeteaseLyricExtras::class.java)
                val translation = wrapper?.tlyric?.lyric?.takeIf { it.isNotBlank() }
                val romanization = wrapper?.romalrc?.lyric?.takeIf { it.isNotBlank() }
                val yrc = wrapper?.yrc?.lyric?.takeIf { it.isNotBlank() }
                Triple(translation, romanization, yrc)
            }
        } catch (e: Exception) {
            android.util.Log.w("MusicRepo", "Netease lyric extras failed for id=$id: ${e.message}")
            Triple(null, null, null)
        }
    }

    /**
     * ponytail: F1 — 解析网易云 song id：传入的 id 优先，否则用标题+歌手反查。
     * 反查结果不缓存（同曲反复播放的重复请求由上游歌词磁盘缓存兜底，R5 留后续）。
     */
    private suspend fun resolveNeteaseId(neteaseId: String?, title: String?, artist: String?): String? {
        neteaseId?.takeIf { it.isNotBlank() }?.let { return it }
        if (title.isNullOrBlank()) return null
        return try {
            val query = "$title ${artist ?: ""}".trim()
            val results = api.search(server = "netease", type = "search", keyword = query, limit = 5)
            val match = results.firstOrNull { it.title == title && (artist.isNullOrBlank() || it.artist == artist) }
                ?: results.firstOrNull()
            match?.let { extractIdFromUrlCached(it.url) }
        } catch (e: Exception) {
            android.util.Log.w("MusicRepo", "Netease id resolve failed for $title: ${e.message}")
            null
        }
    }

    /**
     * C2: 识别「纯音乐」占位歌词。
     *
     * 网易云等平台对无词曲目返回带时间戳的占位文本（典型「纯音乐，请欣赏」），
     * 结构与正常 LRC 相同，极易被当成有效歌词。判定策略（防误杀）：
     * 去掉时间戳后的非空行 ≤3 行，且每行都命中占位关键词才判为占位；
     * 正常歌词动辄几十行，绝不可能误判。
     */
    private fun isInstrumentalPlaceholder(lrc: String): Boolean {
        val contentLines = lrc.lines()
            .map { it.replace(TIMESTAMP_TAG_REGEX, "").trim() }
            .filter { it.isNotEmpty() }
        if (contentLines.isEmpty()) return true
        if (contentLines.size > 3) return false
        return contentLines.all { line ->
            line.contains("纯音乐") || line.contains("请欣赏") ||
                line.contains("instrumental", ignoreCase = true) ||
                line.contains("纯音", ignoreCase = true) ||
                line.contains("暂无歌词") || line.contains("没有歌词")
        }
    }

    private fun parseLrcFromMeting(rawJson: String): String? {
        return try {
            // 如果是纯文本歌词（直接返回的 LRC 格式）
            if (rawJson.trimStart().startsWith("[") && rawJson.contains("]")) {
                return rawJson.trim()
            }
            
            // 尝试解析为 JSON 数组
            val type = object : TypeToken<List<LyricResponse>>() {}.type
            val responses: List<LyricResponse> = gson.fromJson(rawJson, type)
            for (resp in responses) {
                val text = if (resp.lrc.isNotBlank()) resp.lrc else resp.lyric
                if (text.isNotBlank()) {
                    return text
                        .replace("\\/", "/")
                        .replace("\\n", "\n")
                        .replace("\\\\n", "\n")
                }
            }
            if (rawJson.contains("[") && rawJson.contains("]")) {
                rawJson
            } else null
        } catch (e: Exception) {
            android.util.Log.e("MusicRepo", "Failed to parse lyrics", e)
            // 尝试直接返回，可能是纯文本歌词
            if (rawJson.trimStart().startsWith("[") && rawJson.contains("]")) {
                rawJson.trim()
            } else null
        }
    }

    /**
     * Check if URL is accessible (fast HEAD request)
     */
    suspend fun isUrlAccessible(url: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val request = okhttp3.Request.Builder()
                .url(url)
                .head()
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
                .build()
            
            client.newCall(request).execute().use { response ->
                response.isSuccessful
            }
        } catch (e: Exception) {
            android.util.Log.w("MusicRepo", "URL check failed for ${url.take(50)}: ${e.message}")
            // If HEAD fails, try to use URL anyway - let MediaPlayer decide
            true
        }
    }

    // ============================================================
    // Chart / Playlist
    // ============================================================

    suspend fun getPlaylist(id: String, source: MusicSource? = null): List<Song> {
        val cached = chartCache[id]
        if (cached != null && System.currentTimeMillis() - cached.second < chartCacheValidityMs) {
            // ponytail: 空列表不缓存（可能是之前请求失败的脏数据）
            if (cached.first.isEmpty()) {
                chartCache.remove(id)
            } else {
                return cached.first
            }
        }
        return try {
            val currentSource = source ?: MusicSourceManager.getCurrentSource()
            // ponytail: 汽水音乐走 luna/playlist/detail（vid→douyin 解析播放），不走 Meting
            if (currentSource == MusicSource.QISHUI) {
                val songs = when (val r = getQishuiPlaylistDetail(id)) {
                    is ApiResult.Success -> r.data
                    else -> emptyList()
                }
                cachePlaylist(id, songs)
                return songs
            }
            if (currentSource == MusicSource.QQ) {
                // ponytail: id=="0" 是 QQ 音乐"我喜欢"特殊歌单，走 getMyFavorite（分页循环）
                val songs = if (id == "0") {
                    android.util.Log.d("MusicRepo", "getPlaylist QQ: id=0, fetching QQ favorite songs")
                    fetchQqPlaylistPaged(id, isFavorite = true)
                } else {
                    // 排行榜 topId（小数字 < 1000）和歌单 disstid（大数字）走不同 API
                    val isToplist = id.toIntOrNull()?.let { it < 1000 } == true
                    android.util.Log.d("MusicRepo", "getPlaylist QQ: id=$id, isToplist=$isToplist")
                    if (isToplist) {
                        val raw = QqMusicApi.getToplist(client, id.toInt())
                        QqMusicApi.parseToplist(client, raw)
                    } else {
                        fetchQqPlaylistPaged(id, isFavorite = false)
                    }
                }
                android.util.Log.d("MusicRepo", "getPlaylist QQ: parsed ${songs.size} songs")
                cachePlaylist(id, songs)
                songs
            } else {
                // ponytail: 网易云歌单获取策略——Meting 最多1000首，163api 分页获取全部
                // 策略：先 Meting 快速拿前1000首，再用 163api 从 offset=1000 分页获取剩余
                val songs = if (currentSource == MusicSource.NETEASE) {
                    withContext(Dispatchers.IO) {
                        val allSongs = mutableListOf<com.melodyflow.app.model.Song>()
                        // 1. 先走 Meting（快速，最多1000首）
                        val metingSongs = try {
                            api.getPlaylist(
                                server = currentSource.metingServerTag,
                                id = id,
                                limit = 2000
                            ).map { it.toSong(currentSource) }
                        } catch (e: Exception) {
                            android.util.Log.e("MusicRepo", "getPlaylist netease: Meting failed: ${e.message}", e)
                            emptyList()
                        }

                        if (metingSongs.isNotEmpty()) {
                            allSongs.addAll(metingSongs)
                            android.util.Log.d("MusicRepo", "getPlaylist netease: Meting got ${metingSongs.size}")
                        }

                        // 2. 如果 Meting 拿到1000首（可能还有更多），用 163api 从 offset=1000 继续获取
                        if (metingSongs.size >= 1000) {
                            var offset = 1000
                            val limit = 500
                            val maxRetries = 2
                            while (true) {
                                var batch: List<com.melodyflow.app.model.Song>? = null
                                for (retry in 0..maxRetries) {
                                    batch = try {
                                        val json = fetchPlaylistTracksJson(id, limit, offset)
                                        val obj = gson.fromJson(json.trimStart('\uFEFF', '\uFFFD', ' '), com.google.gson.JsonObject::class.java)
                                        val code = obj.get("code")?.asInt ?: 200
                                        if (code != 200) {
                                            android.util.Log.w("MusicRepo", "getPlaylist netease: 163api code=$code at offset=$offset")
                                            break
                                        }
                                        val arr = obj.getAsJsonArray("songs") ?: break
                                        if (arr.size() == 0) break
                                        arr.mapNotNull { element ->
                                            try {
                                                val s = element.asJsonObject
                                                val songId = s.get("id")?.asLong?.toString() ?: return@mapNotNull null
                                                val name = s.get("name")?.asString ?: ""
                                                val artists = s.getAsJsonArray("ar")?.mapNotNull { ar ->
                                                    ar.asJsonObject.get("name")?.asString
                                                }?.joinToString(" / ") ?: ""
                                                val album = s.getAsJsonObject("al")?.get("name")?.asString ?: ""
                                                val pic = s.getAsJsonObject("al")?.get("picUrl")?.asString?.let {
                                                    if (it.startsWith("http://")) it.replace("http://", "https://") else it
                                                } ?: ""
                                                com.melodyflow.app.model.Song(
                                                    id = songId, name = name, artist = artists,
                                                    album = album, pic = pic, source = "netease"
                                                )
                                            } catch (_: Exception) { null }
                                        }
                                    } catch (e: Exception) {
                                        android.util.Log.w("MusicRepo", "getPlaylist netease: 163api retry=$retry at offset=$offset failed: ${e.message}")
                                        if (retry < maxRetries) {
                                            kotlinx.coroutines.delay(1000L * (retry + 1))
                                        }
                                        null
                                    }
                                    if (batch != null) break
                                }
                                if (batch.isNullOrEmpty()) break
                                allSongs.addAll(batch)
                                android.util.Log.d("MusicRepo", "getPlaylist netease: 163api got ${batch.size} at offset=$offset, total=${allSongs.size}")
                                if (batch.size < limit) break
                                offset += limit
                            }
                        }

                        // 3. Meting 返回空则纯走 163api 分页
                        if (allSongs.isEmpty()) {
                            var offset = 0
                            val limit = 500
                            val maxRetries = 2
                            while (true) {
                                var batch: List<com.melodyflow.app.model.Song>? = null
                                for (retry in 0..maxRetries) {
                                    batch = try {
                                        val json = fetchPlaylistTracksJson(id, limit, offset)
                                        val obj = gson.fromJson(json.trimStart('\uFEFF', '\uFFFD', ' '), com.google.gson.JsonObject::class.java)
                                        val code = obj.get("code")?.asInt ?: 200
                                        if (code != 200) break
                                        val arr = obj.getAsJsonArray("songs") ?: break
                                        if (arr.size() == 0) break
                                        arr.mapNotNull { element ->
                                            try {
                                                val s = element.asJsonObject
                                                val songId = s.get("id")?.asLong?.toString() ?: return@mapNotNull null
                                                val name = s.get("name")?.asString ?: ""
                                                val artists = s.getAsJsonArray("ar")?.mapNotNull { ar ->
                                                    ar.asJsonObject.get("name")?.asString
                                                }?.joinToString(" / ") ?: ""
                                                val album = s.getAsJsonObject("al")?.get("name")?.asString ?: ""
                                                val pic = s.getAsJsonObject("al")?.get("picUrl")?.asString?.let {
                                                    if (it.startsWith("http://")) it.replace("http://", "https://") else it
                                                } ?: ""
                                                com.melodyflow.app.model.Song(
                                                    id = songId, name = name, artist = artists,
                                                    album = album, pic = pic, source = "netease"
                                                )
                                            } catch (_: Exception) { null }
                                        }
                                    } catch (e: Exception) {
                                        android.util.Log.w("MusicRepo", "getPlaylist netease: 163api pure retry=$retry at offset=$offset failed: ${e.message}")
                                        if (retry < maxRetries) {
                                            kotlinx.coroutines.delay(1000L * (retry + 1))
                                        }
                                        null
                                    }
                                    if (batch != null) break
                                }
                                if (batch.isNullOrEmpty()) break
                                allSongs.addAll(batch)
                                android.util.Log.d("MusicRepo", "getPlaylist netease: 163api pure got ${batch.size} at offset=$offset, total=${allSongs.size}")
                                if (batch.size < limit) break
                                offset += limit
                            }
                        }

                        android.util.Log.d("MusicRepo", "getPlaylist netease: final total=${allSongs.size}")
                        allSongs
                    }
                } else {
                    withContext(Dispatchers.IO) {
                        api.getPlaylist(
                            server = currentSource.metingServerTag,
                            id = id
                        ).map { it.toSong(currentSource) }
                    }
                }
                cachePlaylist(id, songs)
                songs
            }
        } catch (e: Exception) {
            android.util.Log.e("MusicRepo", "get playlist failed", e)
            cached?.first ?: emptyList()
        }
    }

    suspend fun getChart(server: String, id: String): List<Song> {
        if (server == "qishui") {
            return when (val result = getQishuiPlaylistDetail(id)) {
                is ApiResult.Success -> result.data
                else -> emptyList()
            }
        }
        // ponytail: 用 chart 自身的 server 匹配 MusicSource，而非 getCurrentSource()
        val source = MusicSource.entries.find { it.server == server }
        return getPlaylist(id, source)
    }

    /**
     * 封面专用**轻量**接口：只解析一张图，绝不拉整榜。
     *
     * 原链路（`ChartCover` → `getChart`/`getPlaylistTracksWithAuth` → `getPlaylist`）固定带
     * `limit = 2000`，最终只为排序取 `firstOrNull()` 的封面。2026-09-25 logcat 实测：首页 8 张卡
     * 并发时同一个 `id=3778678` 被请求 3 次、每次 `limit=2000`（上万首的无用流量；回退期内
     * 排行榜与歌单墙同源，重复更严重）。这里做三件事：
     *
     *  1. `limit = 1` —— 请求体从数百 KB 降到 KB 级；
     *  2. 结果按 `server:id` 做**进程级缓存**（含失败，避免反复重试）；
     *  3. [chartCoverInFlight] 把**并发**的同一 id 合流成一次真实请求（缓存只解决"先后重复"）。
     *
     * 注意不复用 `getPlaylist`：它带 chartCache，若用 limit=1 的结果写进去，
     * 会把"只有 1 首"的残缺列表当成完整歌单返回给播放链路。
     */
    suspend fun getChartCoverUrl(server: String, id: String): String? {
        val key = "$server:$id"
        chartCoverCache[key]?.let { return it.ifEmpty { null } }
        val mine = CompletableDeferred<String?>()
        val running = chartCoverInFlight.putIfAbsent(key, mine)
        if (running != null) return running.await()
        val url = runCatching { fetchChartCover(server, id) }.getOrNull().orEmpty()
        chartCoverCache[key] = url
        chartCoverInFlight.remove(key)
        val result = url.ifEmpty { null }
        mine.complete(result)
        return result
    }

    /**
     * 真正取封面的那一跳。分三种源：
     *  - 汽水走自有详情；
     *  - 网易优先走官方 v6 歌单详情（[fetchNeteasePlaylistCover]，38KB、不返回曲目、自带 coverImgUrl），
     *    失败再退回 Meting；
     *  - 其余源走 Meting `limit=1`。失败一律空串，由上层落占位图。
     */
    private suspend fun fetchChartCover(server: String, id: String): String {
        if (server == "qishui") {
            val r = getQishuiPlaylistDetail(id)
            return (r as? ApiResult.Success)?.data?.firstOrNull()?.getCoverUrl().orEmpty()
        }
        if (server == "netease") {
            fetchNeteasePlaylistCover(id)?.let { return it }
        }
        val source = MusicSource.entries.find { it.server == server } ?: MusicSource.NETEASE
        val songs = withContext(Dispatchers.IO) {
            runCatching { api.getPlaylist(server = source.metingServerTag, id = id, limit = 1) }
                .getOrElse { emptyList() }
                .map { it.toSong(source) }
        }
        return songs.firstOrNull()?.getCoverUrl().orEmpty()
    }

    /**
     * 官方 v6 歌单详情取封面：`n=0` 表示不返回 trackIds/tracks，响应从 `n=1` 的 617KB 降到 38KB，
     * 只需 `playlist.coverImgUrl` 一个字段。3s 超时（复用 neteaseOkClient）；任何异常返回 null，
     * 由 [fetchChartCover] 继续回退到 Meting。
     */
    private suspend fun fetchNeteasePlaylistCover(id: String): String? = withContext(Dispatchers.IO) {
        runCatching {
            val req = okhttp3.Request.Builder()
                .url("https://music.163.com/api/v6/playlist/detail?id=$id&n=0&s=0")
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
                .header("Referer", "https://music.163.com")
                .build()
            val body = neteaseOkClient.newCall(req).execute().use { it.body?.string() ?: "" }
            if (body.isBlank()) return@runCatching null
            val obj = gson.fromJson(body.trimStart('\uFEFF', '\uFFFD', ' '), com.google.gson.JsonObject::class.java)
            obj.getAsJsonObject("playlist")
                ?.get("coverImgUrl")?.asString
                ?.replace("http://", "https://")
        }.getOrNull()
    }

    /**
     * QQ 音乐歌单分页获取（统一处理"我喜欢"和普通歌单）。
     *
     * ponytail: 修复两个根因——
     * 1. 旧终止条件 `allSongs.size >= total` 在 dirinfo.songnum 缺失时，
     *    total 回退为当前批 list.size()，导致只拉第一页就停。
     *    修复：双判断——既看服务端 total，也看批次 size < batchSize（已到末页）。
     * 2. 旧代码无重试，网络抖动一次就 break。修复：与网易云对齐，maxRetries=2 + 退避。
     * ceiling: 超大歌单（>10000首）循环耗时；升级路径：并发分页拉取。
     */
    private suspend fun fetchQqPlaylistPaged(id: String, isFavorite: Boolean, onBatch: ((List<Song>) -> Unit)? = null): List<Song> = withContext(Dispatchers.IO) {
        val allSongs = mutableListOf<Song>()
        var begin = 0
        // ponytail: QQ 音乐 aiDissInfo 接口 song_num 实际上限约 100，
        // 请求 500 时服务器仍只返回 100，导致 songs.size < batchSize 误判为末页提前终止
        val batchSize = 100
        val maxRetries = 2
        var knownTotal = -1 // -1 表示尚未从服务端拿到 total
        while (true) {
            var batch: Pair<List<Song>, Int>? = null
            for (retry in 0..maxRetries) {
                batch = try {
                    val raw = if (isFavorite) QqMusicApi.getMyFavorite(client, begin, batchSize)
                              else QqMusicApi.getPlaylist(client, id, begin, batchSize)
                    QqMusicApi.parsePlaylistWithTotal(raw)
                } catch (e: Exception) {
                    android.util.Log.w("MusicRepo", "fetchQqPaged retry=$retry at begin=$begin failed: ${e.message}")
                    if (retry < maxRetries) kotlinx.coroutines.delay(1000L * (retry + 1))
                    null
                }
                if (batch != null) break
            }
            if (batch == null) {
                android.util.Log.w("MusicRepo", "fetchQqPaged: give up at begin=$begin after $maxRetries retries, total=${allSongs.size}")
                break
            }
            val (songs, total) = batch
            if (knownTotal < 0) knownTotal = total
            allSongs.addAll(songs)
            // PERF-03(2026-09-13)：分批回调——详情页渐进渲染，首批 100 首秒开，无需等全量拉完
            if (songs.isNotEmpty()) onBatch?.invoke(songs)
            android.util.Log.d("MusicRepo", "fetchQqPaged: got ${songs.size} at begin=$begin, total=${allSongs.size}/$knownTotal")
            // ponytail: 双终止条件——
            // 1) 批次为空或小于 batchSize = 已到末页（不依赖服务端 total 是否准确）
            // 2) 累计 >= 服务端 total（服务端报告的总数，仅在第一次拿到有效值后生效）
            val reachedLastPage = songs.isEmpty() || songs.size < batchSize
            val reachedServerTotal = knownTotal > 0 && allSongs.size >= knownTotal
            if (reachedLastPage || reachedServerTotal) break
            begin += batchSize
        }
        allSongs
    }

    // ============================================================
    // Favorites（D1: 委托 LibraryRepository）
    // ============================================================

    fun getFavorites(): Flow<List<FavoriteEntity>> = libraryRepo.getFavorites()

    suspend fun addFavorite(song: Song) = libraryRepo.addFavorite(song)

    suspend fun removeFavorite(songId: String) = libraryRepo.removeFavorite(songId)

    fun isFavorite(songId: String): Flow<Boolean> = libraryRepo.isFavorite(songId)

    suspend fun isFavoriteSync(songId: String): Boolean = libraryRepo.isFavoriteSync(songId)

    suspend fun clearFavorites() = libraryRepo.clearFavorites()

    /** ponytail: 直接获取所有收藏（非 Flow），供 FavoriteSyncManager 使用 */
    suspend fun getAllFavoritesDirect(): List<FavoriteEntity> = libraryRepo.getAllFavoritesDirect()

    /** 收藏条数（COUNT，不拉整表）。资料库计数请用它，勿再用 getAllFavoritesDirect().size。 */
    suspend fun getFavoriteCount(): Int = libraryRepo.getFavoriteCount()

    // ============================================================
    // History（D1: 委托 LibraryRepository）
    // ============================================================

    fun getHistory(): Flow<List<HistoryEntity>> = libraryRepo.getHistory()
    /** 一次性获取播放历史（非 Flow），供歌单添加等一次性场景使用 */
    suspend fun getHistoryOnce(): List<HistoryEntity> = libraryRepo.getHistoryOnce()

    /** 本地曲库 Flow（首页「继续播放」行「本地音乐」方块订阅，实时反映扫描/删除结果） */
    fun getLocalSongs(): Flow<List<com.melodyflow.app.db.LocalSongEntity>> = libraryRepo.getLocalSongs()

    /** 播放历史条数（COUNT，不拉整表）。 */
    suspend fun getHistoryCount(): Int = libraryRepo.getHistoryCount()

    /** 多端同步：把对端推来的收藏/历史按 id 合并落库（REPLACE / 忽略冲突） */
    suspend fun storeSyncedFavorites(items: List<FavoriteEntity>) = libraryRepo.upsertFavoritesFromSync(items)
    suspend fun storeSyncedHistory(items: List<HistoryEntity>) = libraryRepo.upsertHistoryFromSync(items)

    // ponytail: 从历史记录恢复完整 Song（含 source/mid），首页点击最近播放时优先使用
    suspend fun getHistorySongById(songId: String): Song? = libraryRepo.getHistorySongById(songId)

    suspend fun addToHistory(song: Song) = libraryRepo.addToHistory(song)

    suspend fun clearHistory() = libraryRepo.clearHistory()

    // ============================================================
    // Playlist / Import
    // ============================================================

    suspend fun getPlaylistSongs(playlistId: String, source: MusicSource? = null): List<Song> {
        return try {
            withContext(Dispatchers.IO) {
                val currentSource = source ?: MusicSourceManager.getCurrentSource()
                api.getPlaylist(
                    server = currentSource.metingServerTag,
                    id = playlistId
                ).map { it.toSong(currentSource) }
            }
        } catch (e: Exception) {
            android.util.Log.e("MusicRepo", "get playlist songs failed", e)
            emptyList()
        }
    }

    /** 兼容旧调用面：只抓任意 ?id=数字。新代码请走 [resolvePlaylistLink] / [PlaylistImportParser.parseLink]。 */
    fun parsePlaylistUrl(url: String): String? =
        Regex("[?&]id=(\\d+)").find(url.trim())?.groupValues?.getOrNull(1)

    /** 兼容旧签名：平台识别委托给 [PlaylistImportParser]（2026-11-17 起单一真源）。 */
    fun parsePlaylistUrlWithSource(input: String): PlaylistImportParser.LinkParseResult.Platform? =
        PlaylistImportParser.parseLink(input) as? PlaylistImportParser.LinkParseResult.Platform

    /**
     * 歌单导入 · 链接解析（2026-11-17）。
     *
     * 1. 文本里抓 URL，正则识别平台（网易云/QQ/酷狗）；网易云短链 163cn.tv 先跟随 302
     *    再重解析（分享卡片给的就是短链，离线时明确报错，不假装能导）。
     * 2. 平台识别失败但 URL 带 ?id=数字 → 兜底按当前音源处理（沿用旧 parsePlaylistUrl 语义）。
     *
     * @return Platform(source,id) / ShortLink(url)（已是短链且跟随失败的网络错误也归到这里）/
     *         UnsupportedPlatform / NotALink。
     */
    suspend fun resolvePlaylistLink(input: String): PlaylistImportParser.LinkParseResult {
        val first = PlaylistImportParser.parseLink(input)
        if (first !is PlaylistImportParser.LinkParseResult.ShortLink) return first
        return withContext(Dispatchers.IO) {
            try {
                val req = Request.Builder()
                    .url(first.url)
                    .header("User-Agent", "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36")
                    .head()
                    .build()
                client.newCall(req).execute().use { resp ->
                    val location = resp.header("location")
                    if (!resp.isRedirect && location.isNullOrBlank()) {
                        return@use PlaylistImportParser.LinkParseResult.ShortLink(first.url)
                    }
                    val target = resp.request.url.toString()
                    val real = location?.let {
                        // location 可能是相对路径，拼回绝对地址
                        if (it.startsWith("http")) it else resp.request.url.resolve(it)?.toString() ?: target
                    } ?: target
                    val parsed = PlaylistImportParser.parseLink(real)
                    if (parsed is PlaylistImportParser.LinkParseResult.Platform ||
                        parsed is PlaylistImportParser.LinkParseResult.FallbackId
                    ) parsed
                    else PlaylistImportParser.LinkParseResult.ShortLink(first.url)
                }
            } catch (e: Exception) {
                android.util.Log.w("MusicRepo", "resolvePlaylistLink short-url failed: ${e.message}")
                PlaylistImportParser.LinkParseResult.ShortLink(first.url)
            }
        }
    }

    /**
     * 歌单导入 · 按「平台 + 歌单 id」拉曲目清单。
     *
     * 只走已验证存在的通道（2026-11-17 curl 实测）：
     * - 网易云 / QQ / 酷狗：Meting `type=playlist`（[MusicApiService.getPlaylist]，qijieya 镜像自动回退）；
     *   网易云在此之外沿用 [getPlaylist] 的 163api 分页补全（同一通道，带 5 分钟缓存）。
     * - 酷我 / 咪咕 / B站：无公开歌单直连接口，明确返回 null（上层提示不支持，不假装能导）。
     *
     * @return 曲目列表（已按 toSong 转换、保源顺序）；拉取失败 / 平台不支持 → null（区别于「拉到 0 首」的空表）。
     */
    suspend fun fetchImportTracks(source: MusicSource, playlistId: String): List<Song>? {
        if (playlistId.isBlank()) return null
        return try {
            when (source) {
                MusicSource.NETEASE -> getPlaylist(playlistId, MusicSource.NETEASE)
                MusicSource.QQ -> getPlaylist(playlistId, MusicSource.QQ)
                MusicSource.KUGOU -> withContext(Dispatchers.IO) {
                    api.getPlaylist(server = MusicSource.KUGOU.metingServerTag, id = playlistId)
                        .map { it.toSong(MusicSource.KUGOU) }
                }
                else -> null
            }
        } catch (e: Exception) {
            android.util.Log.e("MusicRepo", "fetchImportTracks $source/$playlistId failed", e)
            null
        }
    }

    /**
     * 歌单导入 · 逐首匹配（M3U/TXT/JSON 的歌名 → 真实曲目）。
     *
     * 并发 5 路（复用全局 networkSemaphore 节流），每首在当前音源搜索后取第一条；
     * **只认同名匹配**（normalizeForMatch 相等，歌手做包含校验）——宁缺毋滥，绝不静默拿错歌。
     * 有直链 URL 的条目（M3U 资源行）直接构造成 direct 歌曲，不搜索。
     *
     * @param onProgress (已完成, 总数)
     * @return 与输入同序的结果对；未匹配项 second = null。
     */
    suspend fun matchImportTracks(
        tracks: List<PlaylistImportParser.ParsedTrack>,
        onProgress: (Int, Int) -> Unit = { _, _ -> }
    ): List<Pair<PlaylistImportParser.ParsedTrack, Song?>> {
        val total = tracks.size
        if (total == 0) return emptyList()
        var done = 0
        return coroutineScope {
            tracks.map { track ->
                async(Dispatchers.IO) {
                    networkSemaphore.withPermit {
                        val song: Song? = try {
                            if (track.isDirectUrl) {
                                // M3U 直链：URL 即流地址（直链一般非 http 明文受限，不做 https 升级）
                                Song(
                                    id = PlaylistImportParser.directIdFor(track.url),
                                    name = track.name, artist = track.artist, album = track.album,
                                    pic = "", url = track.url, isCached = false, source = "direct"
                                )
                            } else {
                                val keyword = if (track.artist.isNotBlank())
                                    "${track.artist} ${track.name}" else track.name
                                // search() 返回的就是 List<Song>（已转好源），无需再 toSong
                                val list = (search(keyword) as? ApiResult.Success<List<Song>>)?.data ?: emptyList()
                                val hit = list.firstOrNull { cand ->
                                        normalizeForMatch(cand.name) == normalizeForMatch(track.name) &&
                                            (track.artist.isBlank() ||
                                                normalizeForMatch(cand.artist).contains(normalizeForMatch(track.artist)) ||
                                                normalizeForMatch(track.artist).contains(normalizeForMatch(cand.artist)))
                                    }
                                    ?: list.firstOrNull {
                                        normalizeForMatch(it.name) == normalizeForMatch(track.name)
                                    }
                                hit
                            }
                        } catch (e: Exception) {
                            android.util.Log.w("MusicRepo", "matchImportTracks[${track.name}] failed: ${e.message}")
                            null
                        } finally {
                            done++
                            onProgress(done, total)
                        }
                        track to song
                    }
                }
            }.awaitAll()
        }
    }

    // ============================================================
    // Charts data
    // ============================================================

    /**
     * 网易云官方榜单封面（2026-09-25 用 `music.163.com/api/v6/playlist/detail?id=X&n=0&s=0` 实测抓取）。
     *
     * 为什么硬编码而不是运行时取：
     *  - 这 6 个是**固定 ID 的官方榜单**，封面 URL 是内容寻址的 CDN 路径（p1.music.126.net/<hash>.jpg）；
     *    歌单封面若更新，旧 URL 依然可解析，退化为「图略旧」而非「空白」，不会破图。
     *  - 收益是首页 8 张榜单卡**零网络请求**出图，彻底消灭旧实现
     *    `meting type=playlist&limit=2000`（每张卡拉整个榜单数千首仅为取首曲封面）。
     *  - 需要最新封面时的升级路径：走 [fetchChartCover] 的 v6 详情接口（38KB/次），已实现但仅在
     *    picUrl 为空时触发。
     */
    private val NETEASE_CHART_COVERS = mapOf(
        "3778678" to "https://p1.music.126.net/0SUEG8yDACfx0Bw2MYFv4Q==/109951170048519512.jpg",
        "3779629" to "https://p1.music.126.net/5guhqPBTcIrrhLBotgaT6w==/109951170048511751.jpg",
        "19723756" to "https://p1.music.126.net/rIi7Qzy2i2Y_1QD7cd0MYA==/109951170048506929.jpg",
        "2884035" to "https://p1.music.126.net/BaP9nrocNTL3gGThysv4eQ==/109951170091896587.jpg",
        "60198" to "https://p1.music.126.net/rwRsVIJHQ68gglhA6TNEYA==/109951165611413732.jpg",
        "180106" to "https://p1.music.126.net/fhAqiflLy3eU-ldmBQByrg==/109951165613082765.jpg"
    )

    /** 建一个已带封面的网易榜单条目；封面来自 [NETEASE_CHART_COVERS]，未登记则留空走运行时回退。 */
    private fun neteaseChart(id: String, name: String): Chart =
        Chart(id, name, "netease").apply { picUrl = NETEASE_CHART_COVERS[id] }

    suspend fun getCharts(): List<Chart> = withContext(Dispatchers.IO) {
        val currentSource = MusicSourceManager.getCurrentSource()
        when (currentSource) {
            // 2026-09-25 修正两处 ID↔名称错配：60198 实际是「美国Billboard榜」、180106 实际是
            // 「UK排行榜周榜」（旧文案写「说唱榜」「DJ榜」，与官方歌单对不上）。
            MusicSource.NETEASE -> listOf(
                neteaseChart("3778678", "热歌榜"),
                neteaseChart("3779629", "新歌榜"),
                neteaseChart("19723756", "飙升榜"),
                neteaseChart("2884035", "原创榜"),
                neteaseChart("60198", "美国Billboard榜"),
                neteaseChart("180106", "UK排行榜周榜")
            )
            MusicSource.QQ -> listOf(
                Chart("4", "热歌榜", "tencent"),
                Chart("26", "新歌榜", "tencent"),
                Chart("27", "飙升榜", "tencent"),
                Chart("62", "华语榜", "tencent"),
                Chart("5", "流行指数榜", "tencent"),
                Chart("3", "巅峰榜", "tencent")
            )
            // Route2: 自定义源回网易云榜单（网易元标签），空则回退占位
            MusicSource.CUSTOM -> listOf(
                neteaseChart("3778678", "热歌榜"),
                neteaseChart("3779629", "新歌榜"),
                neteaseChart("19723756", "飙升榜")
            )
            MusicSource.QISHUI -> {
                // ponytail: 汽水音乐无固定榜单ID——从歌单广场拉真实歌单作为首页榜单。
                // 旧实现用分类ID("8"等)当 playlist_id 查询，必然返回空。
                // 此处取歌单广场推荐(category_id=0)前6个，点击后 getQishuiPlaylistDetail 用真实 playlist_id 工作。
                when (val r = getQishuiPlaylists(0)) {
                    is ApiResult.Success -> r.data.take(6)
                    else -> emptyList()
                }
            }
            // ponytail: 酷狗榜单 global_collection_id 未抓包确认，返回空列表避免错误数据；
            // 升级路径：抓包酷狗榜单页拿到 gid 后填入
            MusicSource.KUGOU -> emptyList()
            // ponytail: 咪咕无榜单ID，返回空
            MusicSource.MIGU -> emptyList()
            // G5: B站无榜单ID，返回空
            MusicSource.BILI -> emptyList()
            // 2026-09-21: 酷我无榜单ID，返回空
            MusicSource.KUWO -> emptyList()
            // Round 8: 封存源（Audius/电台）无榜单，返回空（getCurrentSource 已回退，正常不可达）
            MusicSource.AUDIUS -> emptyList()
            MusicSource.RADIO -> emptyList()
        }
    }

    // ============================================================
    // SearchResult -> Song conversion
    // ============================================================

    // 预编译正则表达式，避免重复创建
    private val ID_PATTERN = Regex("id=(\\d+)")
    
    private fun extractIdFromUrlCached(url: String): String? {
        return ID_PATTERN.find(url)?.groupValues?.getOrNull(1)
    }

    private fun SearchResult.toSong(source: MusicSource): Song {
        // Extract song ID from URL, fallback to title hash if not found
        val songId = extractIdFromUrlCached(url) ?: 
            if (title.isNotBlank()) "song_${title.hashCode()}" 
            else "song_${System.nanoTime()}"
        
        // Use artist field, fallback to author field if empty
        val artistName = if (artist.isNotBlank()) artist else author
        
        return Song(
            id = songId,
            name = title,
            artist = artistName,
            album = album,
            pic = pic,
            url = url,
            lrc = if (lrc.isBlank()) null else lrc,
            duration = duration,
            isCached = false,
            source = source.server
        )
    }

    // ============================================================
    // NetEase 163api methods
    // ============================================================

    suspend fun getQrKey(): String = withContext(Dispatchers.IO) {
        networkSemaphore.withPermit {
            neteaseApi.getQrKey(System.currentTimeMillis()).string()
        }
    }

    suspend fun getQrImage(key: String): String = withContext(Dispatchers.IO) {
        networkSemaphore.withPermit {
            neteaseApi.getQrImage(key, true, System.currentTimeMillis()).string()
        }
    }

    suspend fun checkQrLogin(key: String): String = withContext(Dispatchers.IO) {
        networkSemaphore.withPermit {
            neteaseApi.checkQrLogin(key, System.currentTimeMillis()).string()
        }
    }

    // ponytail: 163api 对验证码错误/风控等返回 HTTP 4xx/5xx，body 里有 JSON 错误信息。
    // Retrofit suspend ResponseBody 在非 2xx 时抛 HttpException，需要从 errorBody 提取。
    private fun extractBody(e: HttpException): String {
        return e.response()?.errorBody()?.string() ?: "{\"code\":${e.code()},\"message\":\"${e.message()}\"}"
    }

    suspend fun loginByPhone(phone: String, password: String): String = withContext(Dispatchers.IO) {
        networkSemaphore.withPermit {
            try {
                val md5 = MessageDigest.getInstance("MD5").digest(password.toByteArray())
                    .joinToString("") { "%02x".format(it) }
                neteaseApi.loginByPhone(phone, md5, timestamp = System.currentTimeMillis()).string()
            } catch (e: HttpException) { extractBody(e) }
        }
    }

    /** ponytail: 传入已 MD5 的密码，跳过二次哈希——用于 Cookie 自动刷新 */
    suspend fun loginByPhoneWithMd5(phone: String, passwordMd5: String): String = withContext(Dispatchers.IO) {
        networkSemaphore.withPermit {
            try {
                neteaseApi.loginByPhone(phone, passwordMd5, timestamp = System.currentTimeMillis()).string()
            } catch (e: HttpException) { extractBody(e) }
        }
    }

    suspend fun sendCaptcha(phone: String): String = withContext(Dispatchers.IO) {
        networkSemaphore.withPermit {
            try {
                neteaseApi.sendCaptcha(phone, timestamp = System.currentTimeMillis()).string()
            } catch (e: HttpException) { extractBody(e) }
        }
    }

    suspend fun loginByPhoneCaptcha(phone: String, captcha: String): String = withContext(Dispatchers.IO) {
        networkSemaphore.withPermit {
            try {
                neteaseApi.loginByPhoneCaptcha(phone, captcha, timestamp = System.currentTimeMillis()).string()
            } catch (e: HttpException) { extractBody(e) }
        }
    }

    suspend fun loginAnonymous(): String = withContext(Dispatchers.IO) {
        networkSemaphore.withPermit {
            try {
                neteaseApi.loginAnonymous(System.currentTimeMillis()).string()
            } catch (e: HttpException) { extractBody(e) }
        }
    }

    suspend fun logout() = withContext(Dispatchers.IO) {
        try {
            neteaseApi.logout()
        } catch (_: Exception) { }
    }

    suspend fun getNeteaseAccount(cookie: String): String = withContext(Dispatchers.IO) {
        // ponytail: 临时 cookie 覆盖——登录后还没存到 AuthManager，需要手动带 cookie 请求
        val request = okhttp3.Request.Builder()
            .url("${NeteaseApiService.BASE_URL}user/account?timestamp=${System.currentTimeMillis()}")
            .header("Cookie", cookie)
            .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
            .header("Referer", "https://y.music.163.com/")
            .build()
        try {
            neteaseOkClient.newCall(request).execute().use { it.body?.string() ?: "{}" }
        } catch (_: Exception) { "{}" }
    }

    // ============================================================
    // weapi 直连登录——绕过 163api 代理风控
    // ============================================================

    private suspend fun weapiPost(endpoint: String, jsonParams: String): String = withContext(Dispatchers.IO) {
        networkSemaphore.withPermit {
            val body = WeapiCrypto.buildFormBody(jsonParams)
            val request = okhttp3.Request.Builder()
                .url("https://music.163.com/weapi/$endpoint")
                .post(body)
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
                .header("Referer", "https://music.163.com")
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("Cookie", "__remember_me=true")
                .build()
            // ponytail: R3 — use{} 确保 Response 关闭，同时取出 body 与 Set-Cookie
            val (responseBody, setCookies) = client.newCall(request).execute().use { response ->
                (response.body?.string() ?: "{}") to response.headers("Set-Cookie")
            }

            // ponytail: weapi 直连的 cookie 在 Set-Cookie 头里，提取所有关键 cookie 拼接
            val cookieParts = mutableListOf<String>()
            for (cookieHeader in setCookies) {
                // 提取 cookie 名=值 部分（分号前的内容）
                val cookieValue = cookieHeader.substringBefore(";").trim()
                if (cookieValue.contains("=")) {
                    cookieParts.add(cookieValue)
                }
            }
            val fullCookie = cookieParts.joinToString("; ")

            // 把 cookie 注入返回 JSON 的 cookie 字段，与 163api 格式保持一致
            if (fullCookie.isNotBlank()) {
                try {
                    val obj = gson.fromJson(responseBody.trimStart('\uFEFF', '\uFFFD', ' '), com.google.gson.JsonObject::class.java)
                    obj.addProperty("cookie", fullCookie)
                    gson.toJson(obj)
                } catch (_: Exception) { responseBody }
            } else {
                responseBody
            }
        }
    }

    /** weapi 直连：手机号+密码登录 */
    suspend fun loginByPhoneWeapi(phone: String, password: String): String = withContext(Dispatchers.IO) {
        val md5 = MessageDigest.getInstance("MD5").digest(password.toByteArray())
            .joinToString("") { "%02x".format(it) }
        val params = """{"phone":"$phone","password":"$md5","countrycode":"86","csrf_token":""}"""
        weapiPost("login/cellphone", params)
    }

    /** weapi 直连：发送验证码 */
    suspend fun sendCaptchaWeapi(phone: String): String = withContext(Dispatchers.IO) {
        val params = """{"cellphone":"$phone","ctcode":"86","csrf_token":""}"""
        weapiPost("sms/captcha/sent", params)
    }

    /** weapi 直连：验证码登录（走 login/cellphone + captcha 参数，而非 captcha/verify） */
    suspend fun loginByCaptchaWeapi(phone: String, captcha: String): String = withContext(Dispatchers.IO) {
        val params = """{"phone":"$phone","captcha":"$captcha","countrycode":"86","csrf_token":""}"""
        weapiPost("login/cellphone", params)
    }

    /** weapi 直连：获取用户账号信息 */
    suspend fun getNeteaseAccountWeapi(cookie: String): String = withContext(Dispatchers.IO) {
        networkSemaphore.withPermit {
            val params = """{"csrf_token":""}"""
            val body = WeapiCrypto.buildFormBody(params)
            val request = okhttp3.Request.Builder()
                .url("https://music.163.com/weapi/w/nuser/account/get")
                .post(body)
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
                .header("Referer", "https://music.163.com")
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("Cookie", cookie)
                .build()
            try {
                client.newCall(request).execute().use { it.body?.string() ?: "{}" }
            } catch (_: Exception) { "{}" }
        }
    }

    /** weapi 直连：每日推荐歌曲 */
    suspend fun getRecommendSongsWeapi(): ApiResult<List<Song>> = withContext(Dispatchers.IO) {
        try {
            val cookie = NeteaseAuthManager.getCookie()
            val params = """{"csrf_token":""}"""
            val result = weapiPostWithCookie("/weapi/v2/discovery/recommend/songs", params, cookie)
            val obj = gson.fromJson(result.trimStart('\uFEFF', '\uFFFD', ' '), com.google.gson.JsonObject::class.java)
            // ponytail: data 可能是 JsonObject（含 dailyRecommend）也可能是 JsonArray，不能直接 getAsJsonArray
            val dataElement = obj.get("data")
            val songsArray = when {
                dataElement?.isJsonObject == true -> dataElement.asJsonObject.getAsJsonArray("dailyRecommend")
                dataElement?.isJsonArray == true -> dataElement.asJsonArray
                else -> null
            } ?: return@withContext ApiResult.Success(emptyList())
            val songs = songsArray.mapNotNull { element ->
                try {
                    val s = element.asJsonObject
                    val id = s.get("id")?.asString ?: return@mapNotNull null
                    val name = s.get("name")?.asString ?: ""
                    val artists = s.getAsJsonArray("artists")?.joinToString("/") { it.asJsonObject.get("name")?.asString ?: "" } ?: ""
                    val album = s.getAsJsonObject("album")?.get("name")?.asString ?: ""
                    val pic = s.getAsJsonObject("album")?.get("picUrl")?.asString?.let { if (it.startsWith("http://")) it.replace("http://", "https://") else it } ?: ""
                    val duration = s.get("duration")?.asLong ?: 0L
                    Song(id = id, name = name, artist = artists, album = album, pic = pic, duration = duration, source = "netease")
                } catch (_: Exception) { null }
            }
            ApiResult.Success(songs)
        } catch (e: Exception) {
            ApiResult.Error(e)
        }
    }

    /** weapi 直连：推荐歌单 */
    suspend fun getRecommendPlaylistsWeapi(): ApiResult<List<com.melodyflow.app.model.Chart>> = withContext(Dispatchers.IO) {
        try {
            val cookie = NeteaseAuthManager.getCookie()
            val params = """{"csrf_token":""}"""
            val result = weapiPostWithCookie("/weapi/v1/discovery/recommend/resource", params, cookie)
            val obj = gson.fromJson(result.trimStart('\uFEFF', '\uFFFD', ' '), com.google.gson.JsonObject::class.java)
            val arr = obj.getAsJsonArray("recommend") ?: return@withContext ApiResult.Success(emptyList())
            val playlists = arr.mapNotNull { element ->
                try {
                    val p = element.asJsonObject
                    val id = p.get("id")?.asString ?: return@mapNotNull null
                    val name = p.get("name")?.asString ?: ""
                    val chart = com.melodyflow.app.model.Chart(id, name, "netease")
                    p.get("picUrl")?.asString?.let { chart.picUrl = it }
                    chart
                } catch (_: Exception) { null }
            }
            ApiResult.Success(playlists)
        } catch (e: Exception) {
            ApiResult.Error(e)
        }
    }

    /** weapi 直连：个性电台（私人FM） */
    suspend fun getPersonalFmWeapi(): ApiResult<List<Song>> = withContext(Dispatchers.IO) {
        try {
            val cookie = NeteaseAuthManager.getCookie()
            val params = """{"csrf_token":""}"""
            val result = weapiPostWithCookie("/weapi/v1/radio/get", params, cookie)
            val obj = gson.fromJson(result.trimStart('\uFEFF', '\uFFFD', ' '), com.google.gson.JsonObject::class.java)
            val arr = obj.getAsJsonArray("data") ?: return@withContext ApiResult.Success(emptyList())
            // ponytail: V23 诊断——2026-09 服务端观察到单次只回 1 首（首页卡显示"共 1 首"），
            // 记录 data 实际条数，便于区分"服务端少给"与"客户端解析丢"。
            android.util.Log.i("MusicRepo", "personalFm data size=${arr.size()} rawLen=${result.length}")
            val songs = arr.mapNotNull { element ->
                try {
                    val s = element.asJsonObject
                    val id = s.get("id")?.asString ?: return@mapNotNull null
                    val name = s.get("name")?.asString ?: ""
                    val artists = s.getAsJsonArray("artists")?.joinToString("/") { it.asJsonObject.get("name")?.asString ?: "" } ?: ""
                    // ponytail: 私人FM用 album 或 al 字段，两者都尝试
                    val albumObj = s.getAsJsonObject("album") ?: s.getAsJsonObject("al")
                    val album = albumObj?.get("name")?.asString ?: ""
                    // ponytail: Android 9+ 禁止明文 HTTP，网易云返回 http:// 封面
                    val pic = (albumObj?.get("picUrl")?.asString ?: s.get("picUrl")?.asString ?: "").replace("http://", "https://")
                    val duration = s.get("duration")?.asLong ?: 0L
                    Song(id = id, name = name, artist = artists, album = album, pic = pic, duration = duration, source = "netease")
                } catch (e: Exception) { android.util.Log.w("MusicRepo", "parseFmItem failed", e); null }
            }
            ApiResult.Success(songs)
        } catch (e: Exception) {
            ApiResult.Error(e)
        }
    }

    /**
     * ponytail: V23 私人FM批量拉取——2026-09 起服务端 `/weapi/v1/radio/get` 单次可能只回 1 首
     * （用户反馈"只能获取到一首歌，之前能连续获取多首"）。客户端改为连续请求多次、
     * 按 id 去重合并，凑满 [minCount] 首或用尽 [maxAttempts] 次为止，保证电台队列可连续续播。
     */
    suspend fun getPersonalFmBatch(minCount: Int = 6, maxAttempts: Int = 8): ApiResult<List<Song>> = withContext(Dispatchers.IO) {
        val merged = LinkedHashMap<String, Song>()
        var firstError: Exception? = null
        var lastSize = 0
        repeat(maxAttempts) { attempt ->
            if (merged.size >= minCount) return@repeat
            when (val r = getPersonalFmWeapi()) {
                is ApiResult.Success -> {
                    lastSize = r.data.size
                    r.data.forEach { if (it.id.isNotBlank()) merged.putIfAbsent(it.id, it) }
                }
                is ApiResult.Error -> if (firstError == null) firstError = r.exception
                else -> {}
            }
            if (merged.size < minCount && attempt < maxAttempts - 1) {
                try { delay(250) } catch (_: Exception) {}
            }
        }
        android.util.Log.i("MusicRepo", "personalFmBatch attempts=$maxAttempts lastSize=$lastSize merged=${merged.size}")
        if (merged.isNotEmpty()) ApiResult.Success(merged.values.toList())
        else firstError?.let { ApiResult.Error(it) } ?: ApiResult.Success(emptyList())
    }

    /** weapi 直连带 Cookie 的通用 POST */
    private suspend fun weapiPostWithCookie(endpoint: String, jsonParams: String, cookie: String): String = withContext(Dispatchers.IO) {
        networkSemaphore.withPermit {
            val body = WeapiCrypto.buildFormBody(jsonParams)
            val request = okhttp3.Request.Builder()
                .url("https://music.163.com$endpoint")
                .post(body)
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
                .header("Referer", "https://music.163.com")
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("Cookie", cookie.ifBlank { "__remember_me=true" })
                .build()
            try {
                client.newCall(request).execute().use { it.body?.string() ?: "{}" }
            } catch (_: Exception) { "{}" }
        }
    }

    // ============================================================
    // QQ 音乐 API
    // ============================================================

    suspend fun getQqUserPlaylists(): ApiResult<List<com.melodyflow.app.model.Chart>> = withContext(Dispatchers.IO) {
        try {
            val cookie = QqAuthManager.getCookie()
            // ponytail: 优先用登录时已清洗好的数字 uin（ptlogin2 副作用可能使 cookie 里没有可解析的 p_uin），
            // 缺失时才回退从 cookie 提取，避免「已登录却取不到 uin → 歌单空白」。
            val uin = QqAuthManager.getUin().ifBlank { QqMusicApi.extractUinFromCookie(cookie) }
            if (uin.isNotBlank()) playlistListFresh("tencent:$uin")?.let {
                android.util.Log.d("MusicRepo", "getQqUserPlaylists: cache hit uin=$uin (${it.size})")
                return@withContext ApiResult.Success(it)
            }
            // ponytail: 不打印 uin/cookie 键名列表（QQ 号属准身份标识，logcat 可被共享设备读取），只报有无
            android.util.Log.i("MusicRepo", "getQqUserPlaylists: hasCookie=${cookie.isNotBlank()}, hasUin=${uin.isNotBlank()}")
            if (cookie.isBlank() || uin.isBlank()) {
                android.util.Log.w("MusicRepo", "getQqUserPlaylists: cookie or uin blank, returning empty")
                return@withContext ApiResult.Success(emptyList())
            }
            val raw = QqMusicApi.getUserPlaylists(client, uin, cookie)
            android.util.Log.i("MusicRepo", "getQqUserPlaylists: raw response len=${raw.length}, preview=${raw.take(200)}")
            val playlists = QqMusicApi.parseUserPlaylists(raw).toMutableList()
            android.util.Log.i("MusicRepo", "getQqUserPlaylists: parsed ${playlists.size} playlists")
            // ponytail: 新接口 PlaylistBaseRead 已包含"我喜欢"歌单（dirId=201，带真实 tid）
            // 如果新接口未返回"我喜欢"，手动插入 id="0" 作为后备（走 getMyFavorite）
            if (playlists.none { it.name == "我喜欢" }) {
                val fav = com.melodyflow.app.model.Chart("0", "我喜欢", "tencent").also {
                    it.isPlaylist = true
                }
                playlists.add(0, fav)
            }
            if (uin.isNotBlank()) playlistListCache["tencent:$uin"] = playlists.toList() to System.currentTimeMillis()
            ApiResult.Success(playlists.toList())
        } catch (e: Exception) {
            android.util.Log.e("MusicRepo", "getQqUserPlaylists failed", e)
            ApiResult.Error(e)
        }
    }

    suspend fun getQqUserAccount(cookie: String): Triple<String, String, String>? {
        // ponytail: 兜底 8s 超时——账号查询一旦挂起会让登录界面永久卡在"正在获取登录信息"，
        // 且旧实现未带 Cookie 导致请求不响应。超时后返回 null，上层回退保存"QQ音乐用户"+uin，登录仍能完成。
        return withTimeoutOrNull(8000L) {
            try {
                val raw = QqMusicApi.getUserAccount(client, cookie)
                QqMusicApi.parseUserAccount(raw)
            } catch (_: Exception) { null }
        }
    }

    suspend fun getQqRadio(): ApiResult<List<Song>> = withContext(Dispatchers.IO) {
        try {
            val raw = QqMusicApi.getRadio(client)
            val songs = QqMusicApi.parseRadio(raw)
            // ponytail: radioId=99（猜你喜欢）需要登录，失败时回退到 radioId=101（随心听）
            if (songs.isEmpty()) {
                android.util.Log.w("MusicRepository", "QQ radio id=99 returned empty, falling back to id=101")
                val fallbackRaw = QqMusicApi.getRadio(client, radioId = 101)
                ApiResult.Success(QqMusicApi.parseRadio(fallbackRaw))
            } else {
                ApiResult.Success(songs)
            }
        } catch (e: Exception) {
            ApiResult.Error(e)
        }
    }

    // V22: QQ 每日推荐 — 返回歌单推荐卡片，提取第一个歌单的歌曲
    suspend fun getQqDailyRecommend(): ApiResult<List<Song>> = withContext(Dispatchers.IO) {
        try {
            val raw = QqMusicApi.getDailyRecommend(client)
            val items = QqMusicApi.parseDailyRecommend(raw)
            // ponytail: 每日推荐返回歌单卡片，取第一个歌单获取实际歌曲
            val playlistItem = items.firstOrNull { it.source == "tencent_playlist" }
            if (playlistItem != null) {
                try {
                    val playlistRaw = QqMusicApi.getPlaylist(client, playlistItem.id)
                    val playlistSongs = QqMusicApi.parsePlaylist(playlistRaw)
                    if (playlistSongs.isNotEmpty()) {
                        return@withContext ApiResult.Success(playlistSongs)
                    }
                } catch (e: Exception) {
                    android.util.Log.w("MusicRepository", "Failed to fetch QQ daily playlist ${playlistItem.id}: ${e.message}")
                }
            }
            // 歌单获取失败或无歌单卡片，回退到电台
            android.util.Log.w("MusicRepository", "QQ daily recommend fallback to radio")
            val fallbackRaw = QqMusicApi.getRadio(client)
            ApiResult.Success(QqMusicApi.parseRadio(fallbackRaw))
        } catch (e: Exception) {
            // 回退到电台
            try {
                val raw = QqMusicApi.getRadio(client)
                ApiResult.Success(QqMusicApi.parseRadio(raw))
            } catch (e2: Exception) {
                ApiResult.Error(e2)
            }
        }
    }

    suspend fun getRecommendSongs(): ApiResult<List<Song>> = withContext(Dispatchers.IO) {
        try {
            val json = neteaseApi.getRecommendSongs(System.currentTimeMillis()).string()
            val obj = gson.fromJson(json.trimStart('\uFEFF', '\uFFFD', ' '), com.google.gson.JsonObject::class.java)
            val songsArray = obj.getAsJsonObject("data")?.getAsJsonArray("dailyRecommend")
                ?: obj.getAsJsonArray("data")
                ?: return@withContext ApiResult.Success(emptyList())
            val songs = songsArray.mapNotNull { element ->
                try {
                    val s = element.asJsonObject
                    val id = s.get("id")?.asString ?: return@mapNotNull null
                    val name = s.get("name")?.asString ?: ""
                    val artists = s.getAsJsonArray("artists")?.joinToString("/") { it.asJsonObject.get("name")?.asString ?: "" } ?: ""
                    val album = s.getAsJsonObject("album")?.get("name")?.asString ?: ""
                    val pic = s.getAsJsonObject("album")?.get("picUrl")?.asString?.let { if (it.startsWith("http://")) it.replace("http://", "https://") else it } ?: ""
                    val duration = s.get("duration")?.asLong ?: 0L
                    Song(id = id, name = name, artist = artists, album = album, pic = pic, duration = duration, source = "netease")
                } catch (_: Exception) { null }
            }
            ApiResult.Success(songs)
        } catch (e: Exception) {
            ApiResult.Error(e)
        }
    }

    /**
     * 网易云官方「推荐歌单」——`music.163.com/api/personalized/playlist`（**免登录**）。
     *
     * 为什么新增这条：原先唯一来源是 `163api.qijieya.cn` 镜像。该镜像 2026-09-25 实测**整站 502**
     * （连根路径都挂，`/recommend/resource` 与 `/personalized` 全 502）→ 首页歌单墙 + 搜索热门歌单 100% 空。
     * 网易云官方这个端点实测 200、无需 Cookie，且响应**直接带 picUrl** —— 顺带省掉下游
     * 「为一张封面去拉整个歌单」的重请求（见 `ChartCover`）。
     *
     * 走 [neteaseOkClient]（3s 超时 + 强制 HTTP/1.1 + Cookie 注入），失败由上层级联兜底。
     */
    suspend fun getPersonalizedOfficial(limit: Int = 18): ApiResult<List<com.melodyflow.app.model.Chart>> =
        withContext(Dispatchers.IO) {
            try {
                val req = okhttp3.Request.Builder()
                    .url("https://music.163.com/api/personalized/playlist?limit=$limit")
                    .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
                    .header("Referer", "https://music.163.com")
                    .build()
                val body = neteaseOkClient.newCall(req).execute().use { it.body?.string() ?: "{}" }
                val obj = gson.fromJson(body.trimStart('\uFEFF', '\uFFFD', ' '), com.google.gson.JsonObject::class.java)
                val arr = obj.getAsJsonArray("result") ?: return@withContext ApiResult.Success(emptyList())
                val charts = arr.mapNotNull { element ->
                    try {
                        val p = element.asJsonObject
                        val id = p.get("id")?.asString ?: return@mapNotNull null
                        val chart = com.melodyflow.app.model.Chart(id, p.get("name")?.asString ?: "", "netease")
                        chart.isPlaylist = true
                        p.get("picUrl")?.asString
                            ?.replace("http://", "https://")
                            ?.let { chart.picUrl = it }
                        chart
                    } catch (_: Exception) {
                        null
                    }
                }
                ApiResult.Success(charts)
            } catch (e: Exception) {
                ApiResult.Error(e)
            }
        }

    suspend fun getRecommendPlaylists(): ApiResult<List<com.melodyflow.app.model.Chart>> = withContext(Dispatchers.IO) {
        // 2026-09-25 重排级联顺序。原顺序 = 镜像 discovery → 镜像 personalized → 内置榜单，
        // 前两级**同属同一镜像**，镜像一挂就是串行白等两轮，且第三级才轮到能用的（实测每次首屏
        // 因此多花 ~1s 才出推荐歌单）。现按"实测可用性"排序，把能用的放最前：
        //   ① 官方 music.163.com/api/personalized/playlist —— 免登录、实测 200/199ms、自带 picUrl。
        //      直接从网络拿，不经任何第三方镜像，是当前唯一稳定可用的一级。
        //   ② 镜像 personalized（用户 2026-09-25 换源到 musicapi.qijieya.cn）——尊重换源指令保留；
        //      该域名本机实测全端点 521（Cloudflare 源站不可用），故不占首位以免每次白等。
        //   ③ weapi 直连 music.163.com（需 Cookie；登录用户拿到的是"自己的"推荐）
        //   ④ 内置榜单兜底（纯本地、零网络）
        // 已删除原第 ④ 级「镜像 /recommend/resource」：与第 ② 级同主机同镜像，② 失败它必然也失败，
        // 纯属多一轮串行等待。
        getPersonalizedOfficial().let {
            if (it is ApiResult.Success && it.data.isNotEmpty()) {
                return@withContext ApiResult.Success(it.data.take(18))
            }
        }
        getPersonalized().let {
            if (it is ApiResult.Success && it.data.isNotEmpty()) {
                return@withContext ApiResult.Success(it.data.take(18))
            }
        }
        getRecommendPlaylistsWeapi().let {
            if (it is ApiResult.Success && it.data.isNotEmpty()) {
                return@withContext ApiResult.Success(it.data.take(18))
            }
        }
        // ponytail: 全链路失败时最后退回内置榜单（meting 可播），避免首页歌单墙/搜索热门歌单留空白；
        // 天花板：降级内容为榜单而非用户歌单，属源故障期可接受的展示退化。
        ApiResult.Success(runCatching { getCharts() }.getOrElse { emptyList() })
    }

    suspend fun getPersonalized(): ApiResult<List<com.melodyflow.app.model.Chart>> = withContext(Dispatchers.IO) {
        try {
            val json = neteaseApi.getPersonalized(12).string()
            val obj = gson.fromJson(json.trimStart('\uFEFF', '\uFFFD', ' '), com.google.gson.JsonObject::class.java)
            val arr = obj.getAsJsonArray("result") ?: return@withContext ApiResult.Success(emptyList())
            val playlists = arr.mapNotNull { element ->
                try {
                    val p = element.asJsonObject
                    val id = p.get("id")?.asString ?: return@mapNotNull null
                    val name = p.get("name")?.asString ?: ""
                    val chart = com.melodyflow.app.model.Chart(id, name, "netease")
                    p.get("picUrl")?.asString?.let { chart.picUrl = it }
                    chart
                } catch (_: Exception) { null }
            }
            ApiResult.Success(playlists)
        } catch (e: Exception) {
            ApiResult.Error(e)
        }
    }

    suspend fun getUserPlaylists(uid: Long): ApiResult<List<com.melodyflow.app.model.Chart>> = withContext(Dispatchers.IO) {
        val cacheKey = "netease:$uid"
        if (uid > 0) playlistListFresh(cacheKey)?.let {
            android.util.Log.d("MusicRepository", "getUserPlaylists: cache hit uid=$uid (${it.size})")
            return@withContext ApiResult.Success(it)
        }
        try {
            // ponytail: 官方链路优先——music.163.com/api/user/playlist + Cookie，镜像(163api)在官方异常时才兜底
            val json = try {
                val cookie = NeteaseAuthManager.getCookie()
                val req = okhttp3.Request.Builder()
                    .url("https://music.163.com/api/user/playlist?uid=$uid&limit=30&offset=0")
                    .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
                    .header("Referer", "https://music.163.com")
                    .apply { if (cookie.isNotBlank()) header("Cookie", cookie) }
                    .build()
                val s = neteaseOkClient.newCall(req).execute().use { it.body?.string() ?: "{}" }
                s
            } catch (e: Exception) {
                android.util.Log.w("MusicRepository", "getUserPlaylists: official failed (${e.message}), fallback to 163api")
                val r = neteaseApi.getUserPlaylists(uid, 30, System.currentTimeMillis())
                val s = r.string()
                r.close()
                s
            }
            android.util.Log.i("MusicRepository", "getUserPlaylists: uid=$uid jsonLen=${json.length} preview=${json.take(120)}")
            val obj = gson.fromJson(json.trimStart('\uFEFF', '\uFFFD', ' '), com.google.gson.JsonObject::class.java)
            val code = obj.get("code")?.asInt ?: 200
            if (code != 200) {
                android.util.Log.e("MusicRepository", "getUserPlaylists: API returned code=$code msg=${obj.get("msg")?.asString}")
                return@withContext ApiResult.Success(emptyList())
            }
            val arr = obj.getAsJsonArray("playlist") ?: return@withContext ApiResult.Success(emptyList())
            val playlists = arr.mapNotNull { element ->
                try {
                    val p = element.asJsonObject
                    val id = p.get("id")?.asString ?: return@mapNotNull null
                    val name = p.get("name")?.asString ?: ""
                    val chart = com.melodyflow.app.model.Chart(id, name, "netease")
                    // ponytail: coverImgUrl 是字符串不是对象，且 API 返回 http:// 需转 https://
                    p.get("coverImgUrl")?.asString?.let { url ->
                        chart.picUrl = if (url.startsWith("http://")) url.replace("http://", "https://") else url
                    }
                    chart
                } catch (_: Exception) { null }
            }
            if (uid > 0) playlistListCache[cacheKey] = playlists to System.currentTimeMillis()
            ApiResult.Success(playlists)
        } catch (e: Exception) {
            ApiResult.Error(e)
        }
    }

    /**
     * 网易云：拉取当前登录用户的歌单。uid 缺失时先用 weapi 账号接口解析出真实 uid，
     * 避免某些登录方式（cookie/账号解析失败时 uid 落 0）导致「已登录但歌单空白」。
     */
    suspend fun getCurrentNeteaseUserPlaylists(): ApiResult<List<com.melodyflow.app.model.Chart>> =
        withContext(Dispatchers.IO) {
            var uid = NeteaseAuthManager.getUid()
            if (uid == 0L) {
                val cookie = NeteaseAuthManager.getCookie()
                if (!cookie.isBlank()) {
                    runCatching {
                        getNeteaseAccountWeapi(cookie).trimStart('\uFEFF', '\uFFFD', ' ')
                    }.getOrNull()?.let { json ->
                        runCatching {
                            val obj = gson.fromJson(json, com.google.gson.JsonObject::class.java)
                            obj?.getAsJsonObject("account")?.get("id")?.asLong
                                ?: obj?.getAsJsonObject("profile")?.get("userId")?.asLong
                        }.getOrNull()?.let {
                            if (it != null && it != 0L) {
                                uid = it
                                NeteaseAuthManager.saveLogin(cookie, it, NeteaseAuthManager.getNickname(),
                                    NeteaseAuthManager.getAvatar(), NeteaseAuthManager.getLoginType())
                            }
                        }
                    }
                }
            }
            if (uid == 0L) return@withContext ApiResult.Success(emptyList())
            getUserPlaylists(uid)
        }

    /**
     * ponytail: 获取歌单歌曲 JSON — 163api 失败时直连网易云官方 API（字段格式兼容）。
     * 复用 neteaseOkClient（带 Cookie + 强制 HTTP/1.1）。Response 用 use{} 防泄漏。
     */
    private suspend fun fetchPlaylistTracksJson(id: String, limit: Int, offset: Int): String = withContext(Dispatchers.IO) {
        try {
            val r = neteaseApi.getPlaylistTracks(id, limit, offset)
            val s = r.string()
            r.close()
            s
        } catch (e: Exception) {
            android.util.Log.w("MusicRepo", "fetchPlaylistTracksJson: 163api failed (offset=$offset, ${e.message}), fallback to music.163.com")
            val cookie = NeteaseAuthManager.getCookie()
            val req = okhttp3.Request.Builder()
                .url("https://music.163.com/api/playlist/track/all?id=$id&limit=$limit&offset=$offset")
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
                .header("Referer", "https://music.163.com")
                .apply { if (cookie.isNotBlank()) header("Cookie", cookie) }
                .build()
            neteaseOkClient.newCall(req).execute().use { it.body?.string() ?: "{}" }
        }
    }

    /** ponytail: Meting API 优先获取歌单歌曲（快，单次请求），空结果回退 163api（慢，需分页+Cookie，但可获取私有歌单） */
    suspend fun getPlaylistTracksWithAuth(server: String, id: String): ApiResult<List<com.melodyflow.app.model.Song>> = withContext(Dispatchers.IO) {
        try {
            if (server == "netease") {
                // ponytail: 网易云歌单【官方链路优先】——music.163.com/api/playlist/track/all + Cookie，
                // 用户自建/私有歌单也能拿，拒绝 Meting/镜像对自建歌单返回空就放弃的问题。
                val cookie = NeteaseAuthManager.getCookie()
                val official = mutableListOf<com.melodyflow.app.model.Song>()
                if (cookie.isNotBlank()) {
                    // 主路径：v6/playlist/detail 的 trackIds 是全量，再 v3/song/detail 分批补全歌曲元数据——
                    // （v6 的 tracks 数组对自建歌单只回头部几十首，track/all 对这类歌单 404，所以要按 id 补全）
                    val trackIds = fetchNeteaseV6TrackIds(id)
                    if (trackIds.isNotEmpty()) {
                        trackIds.chunked(200).forEach { chunk ->
                            official.addAll(fetchNeteaseSongsByIds(chunk))
                        }
                    }
                    if (official.isEmpty()) {
                        // v6 trackIds 空 → 退 v6/playlist/detail.tracks（受限兜底）
                        official.addAll(fetchNeteaseV6Detail(id))
                    }
                    if (official.isEmpty()) {
                        // 再兜底 track/all 分页
                        var offset = 0
                        val limit = 100
                        while (true) {
                            val batch = fetchNeteaseOfficialTracks(id, limit, offset)
                            if (batch.isEmpty()) break
                            official.addAll(batch)
                            if (batch.size < limit) break
                            offset += limit
                        }
                    }
                    android.util.Log.i("MusicRepository", "getPlaylistTracksWithAuth: official netease got ${official.size} songs (id=$id)")
                }
                if (official.isNotEmpty()) return@withContext ApiResult.Success(official)
                // 官方拿不到（未登录/官方被拦）→ 回退 Meting + 163api（公开歌单）
                val metingSongs = getPlaylist(id, MusicSource.NETEASE)
                if (metingSongs.isNotEmpty()) {
                    android.util.Log.i("MusicRepository", "getPlaylistTracksWithAuth: Meting fallback got ${metingSongs.size} songs")
                    return@withContext ApiResult.Success(metingSongs)
                }
                android.util.Log.w("MusicRepository", "getPlaylistTracksWithAuth: netease all methods failed for id=$id")
                ApiResult.Success(emptyList())
            } else {
                val songs = getChart(server, id)
                ApiResult.Success(songs)
            }
        } catch (e: Exception) {
            android.util.Log.e("MusicRepository", "getPlaylistTracksWithAuth failed", e)
            ApiResult.Error(e)
        }
    }

    /**
     * PERF-03(2026-09-13)：大歌单渐进加载——与 [getPlaylistTracksWithAuth] 同链路，
     * 但每拿到一批（网易云 ~100 首 / QQ 每页 100 首）立即通过 [onBatch] 回调，
     * 详情页首批秒开、后台继续补齐，不再让用户盯着「加载中」等全量。
     * 返回值 ApiResult.Success(总数) / Error。不写 chartCache（渐进路径专用）。
     */
    suspend fun getPlaylistTracksWithAuthProgressive(
        server: String,
        id: String,
        onBatch: (List<com.melodyflow.app.model.Song>) -> Unit
    ): ApiResult<Int> = withContext(Dispatchers.IO) {
        try {
            if (server == "netease") {
                val cookie = NeteaseAuthManager.getCookie()
                var total = 0
                var any = false
                if (cookie.isNotBlank()) {
                    val trackIds = fetchNeteaseV6TrackIds(id)
                    if (trackIds.isNotEmpty()) {
                        // 100/批：首批更快上屏；逐批回调
                        trackIds.chunked(100).forEach { chunk ->
                            val batch = fetchNeteaseSongsByIds(chunk)
                            if (batch.isNotEmpty()) {
                                any = true
                                total += batch.size
                                onBatch(batch)
                            }
                        }
                    }
                    if (!any) {
                        val batch = fetchNeteaseV6Detail(id)
                        if (batch.isNotEmpty()) { any = true; total += batch.size; onBatch(batch) }
                    }
                    if (!any) {
                        var offset = 0
                        val limit = 100
                        while (true) {
                            val batch = fetchNeteaseOfficialTracks(id, limit, offset)
                            if (batch.isEmpty()) break
                            any = true
                            total += batch.size
                            onBatch(batch)
                            if (batch.size < limit) break
                            offset += limit
                        }
                    }
                }
                if (!any) {
                    // 未登录/官方被拦 → Meting 兜底（一次性）
                    val metingSongs = getPlaylist(id, MusicSource.NETEASE)
                    if (metingSongs.isNotEmpty()) { total += metingSongs.size; onBatch(metingSongs) }
                }
                ApiResult.Success(total)
            } else if (server == "tencent") {
                // QQ：复用分页加载并逐页回调（路由与 getPlaylist 的 QQ 分支一致）
                val songs = if (id == "0") {
                    fetchQqPlaylistPaged(id, isFavorite = true, onBatch = onBatch)
                } else {
                    val isToplist = id.toIntOrNull()?.let { it < 1000 } == true
                    if (isToplist) {
                        val raw = QqMusicApi.getToplist(client, id.toInt())
                        val batch = QqMusicApi.parseToplist(client, raw)
                        if (batch.isNotEmpty()) onBatch(batch)
                        batch
                    } else {
                        fetchQqPlaylistPaged(id, isFavorite = false, onBatch = onBatch)
                    }
                }
                ApiResult.Success(songs.size)
            } else {
                // 汽水/其它源：一次性
                val songs = getChart(server, id)
                if (songs.isNotEmpty()) onBatch(songs)
                ApiResult.Success(songs.size)
            }
        } catch (e: Exception) {
            android.util.Log.e("MusicRepository", "getPlaylistTracksWithAuthProgressive failed", e)
            ApiResult.Error(e)
        }
    }

    /** ponytail: 网易云官方 track/all（带 Cookie），解析成 Song 列表，失败/空返回空 */
    private suspend fun fetchNeteaseOfficialTracks(id: String, limit: Int, offset: Int): List<com.melodyflow.app.model.Song> =
        withContext(Dispatchers.IO) {
            try {
                val cookie = NeteaseAuthManager.getCookie()
                val req = okhttp3.Request.Builder()
                    .url("https://music.163.com/api/playlist/track/all?id=$id&limit=$limit&offset=$offset")
                    .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
                    .header("Referer", "https://music.163.com")
                    .apply { if (cookie.isNotBlank()) header("Cookie", cookie) }
                    .build()
                val json = neteaseOkClient.newCall(req).execute().use { it.body?.string() ?: "{}" }
                val obj = gson.fromJson(json.trimStart('\uFEFF', '\uFFFD', ' '), com.google.gson.JsonObject::class.java)
                    ?: return@withContext emptyList()
                val code = obj.get("code")?.asInt ?: 200
                if (code != 200) {
                    android.util.Log.w("MusicRepository", "fetchNeteaseOfficialTracks: code=$code offset=$offset")
                    return@withContext emptyList()
                }
                val arr = obj.getAsJsonArray("songs") ?: return@withContext emptyList()
                arr.mapNotNull { element ->
                    try {
                        val s = element.asJsonObject
                        val songId = s.get("id")?.asLong?.toString() ?: return@mapNotNull null
                        val name = s.get("name")?.asString ?: ""
                        val artists = s.getAsJsonArray("ar").mapNotNull { ar ->
                            ar.asJsonObject.get("name")?.asString
                        }?.joinToString(" / ") ?: ""
                        val album = s.getAsJsonObject("al")?.get("name")?.asString ?: ""
                        val pic = s.getAsJsonObject("al")?.get("picUrl")?.asString?.let {
                            if (it.startsWith("http://")) it.replace("http://", "https://") else it
                        } ?: ""
                        com.melodyflow.app.model.Song(
                            id = songId, name = name, artist = artists,
                            album = album, pic = pic, source = "netease"
                        )
                    } catch (_: Exception) { null }
                }
            } catch (e: Exception) {
                android.util.Log.w("MusicRepository", "fetchNeteaseOfficialTracks failed ($offset): ${e.message}")
                emptyList()
            }
        }

    /** ponytail: 官方 v6/playlist/detail 一次拿全歌单（playlist.tracks），带 Cookie，用户自建/私有歌单的可靠入口 */
    private suspend fun fetchNeteaseV6Detail(id: String): List<com.melodyflow.app.model.Song> =
        withContext(Dispatchers.IO) {
            try {
                val cookie = NeteaseAuthManager.getCookie()
                val req = okhttp3.Request.Builder()
                    .url("https://music.163.com/api/v6/playlist/detail?id=$id")
                    .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
                    .header("Referer", "https://music.163.com")
                    .apply { if (cookie.isNotBlank()) header("Cookie", cookie) }
                    .build()
                val json = neteaseOkClient.newCall(req).execute().use { it.body?.string() ?: "{}" }
                val obj = gson.fromJson(json.trimStart('\uFEFF', '\uFFFD', ' '), com.google.gson.JsonObject::class.java)
                    ?: return@withContext emptyList()
                val code = obj.get("code")?.asInt ?: 200
                if (code != 200) {
                    android.util.Log.w("MusicRepository", "fetchNeteaseV6Detail: code=$code (id=$id) preview=${json.take(80)}")
                    return@withContext emptyList()
                }
                val pl = obj.getAsJsonObject("playlist") ?: return@withContext emptyList()
                val arr = pl.getAsJsonArray("tracks") ?: return@withContext emptyList()
                arr.mapNotNull { element ->
                    try {
                        val s = element.asJsonObject
                        val songId = s.get("id")?.asLong?.toString() ?: return@mapNotNull null
                        val name = s.get("name")?.asString ?: ""
                        val artists = s.getAsJsonArray("ar").mapNotNull { ar ->
                            ar.asJsonObject.get("name")?.asString
                        }.joinToString(" / ")
                        val album = s.getAsJsonObject("al")?.get("name")?.asString ?: ""
                        val pic = s.getAsJsonObject("al")?.get("picUrl")?.asString?.let {
                            if (it.startsWith("http://")) it.replace("http://", "https://") else it
                        } ?: ""
                        com.melodyflow.app.model.Song(
                            id = songId, name = name, artist = artists,
                            album = album, pic = pic, source = "netease"
                        )
                    } catch (_: Exception) { null }
                }
            } catch (e: Exception) {
                android.util.Log.w("MusicRepository", "fetchNeteaseV6Detail failed ($id): ${e.message}")
                emptyList()
            }
        }

    /**
     * ponytail: 官方 v6/playlist/detail 只回 playlist.tracks（自建歌单仅头部几十首），
     * 但 playlist.trackIds 是全量。此函数只取 trackIds（全部歌曲 id），供 v3/song/detail 分批补全元数据。
     * 天花板：对超长歌单（几千首）v3/song/detail 需分批（MAX_SONG_DETAIL_BATCH），见调用方 chunked()。
     */
    private suspend fun fetchNeteaseV6TrackIds(id: String): List<String> =
        withContext(Dispatchers.IO) {
            try {
                val cookie = NeteaseAuthManager.getCookie()
                val req = okhttp3.Request.Builder()
                    .url("https://music.163.com/api/v6/playlist/detail?id=$id")
                    .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
                    .header("Referer", "https://music.163.com")
                    .apply { if (cookie.isNotBlank()) header("Cookie", cookie) }
                    .build()
                val json = neteaseOkClient.newCall(req).execute().use { it.body?.string() ?: "{}" }
                val obj = gson.fromJson(json.trimStart('\uFEFF', '\uFFFD', ' '), com.google.gson.JsonObject::class.java)
                    ?: return@withContext emptyList()
                if (obj.get("code")?.asInt != 200) return@withContext emptyList()
                val pl = obj.getAsJsonObject("playlist") ?: return@withContext emptyList()
                val arr = pl.getAsJsonArray("trackIds") ?: return@withContext emptyList()
                arr.mapNotNull { it.asJsonObject.get("id")?.asLong?.toString() }
            } catch (e: Exception) {
                android.util.Log.w("MusicRepository", "fetchNeteaseV6TrackIds failed ($id): ${e.message}")
                emptyList()
            }
        }

    /** ponytail: 官方 v3/song/detail POST 按 id 批量取歌曲元数据（songs[]，字段同 track/all），带 Cookie。 */
    private suspend fun fetchNeteaseSongsByIds(ids: List<String>): List<com.melodyflow.app.model.Song> =
        withContext(Dispatchers.IO) {
            if (ids.isEmpty()) return@withContext emptyList()
            try {
                val cookie = NeteaseAuthManager.getCookie()
                val c = "[${ids.joinToString(",") { "{\"id\":$it}" }}]"
                val idsParam = "[${ids.joinToString(",")}]"
                val form = okhttp3.FormBody.Builder()
                    .add("c", c)
                    .add("ids", idsParam)
                    .build()
                val req = okhttp3.Request.Builder()
                    .url("https://music.163.com/api/v3/song/detail")
                    .post(form)
                    .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
                    .header("Referer", "https://music.163.com")
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .apply { if (cookie.isNotBlank()) header("Cookie", cookie) }
                    .build()
                val json = neteaseOkClient.newCall(req).execute().use { it.body?.string() ?: "{}" }
                val obj = gson.fromJson(json.trimStart('\uFEFF', '\uFFFD', ' '), com.google.gson.JsonObject::class.java)
                    ?: return@withContext emptyList()
                if (obj.get("code")?.asInt != 200) return@withContext emptyList()
                val arr = obj.getAsJsonArray("songs") ?: return@withContext emptyList()
                arr.mapNotNull { element ->
                    try {
                        val s = element.asJsonObject
                        val songId = s.get("id")?.asLong?.toString() ?: return@mapNotNull null
                        val name = s.get("name")?.asString ?: ""
                        val artists = s.getAsJsonArray("ar").mapNotNull { it.asJsonObject.get("name")?.asString }.joinToString(" / ")
                        val album = s.getAsJsonObject("al")?.get("name")?.asString ?: ""
                        val pic = s.getAsJsonObject("al")?.get("picUrl")?.asString?.let {
                            if (it.startsWith("http://")) it.replace("http://", "https://") else it
                        } ?: ""
                        com.melodyflow.app.model.Song(
                            id = songId, name = name, artist = artists,
                            album = album, pic = pic, source = "netease"
                        )
                    } catch (_: Exception) { null }
                }
            } catch (e: Exception) {
                android.util.Log.w("MusicRepository", "fetchNeteaseSongsByIds failed (${ids.size} ids): ${e.message}")
                emptyList()
            }
        }

    /**
     * 轻量取歌单前 N 首歌曲（仅用于资料库堆叠封面卡），避免为 3 张封面去拉取整张上千首大歌单。
     *
     * 策略：
     * 1. 优先 Meting `type=playlist&limit=N` 直取前 N 首，每首带 `pic` 代理 URL（302 跳转真实图，Glide 可加载）；
     * 2. Meting 返回空（私有/大歌单）→ 回退完整 `getPlaylist`（含 163api / QQ 分页兜底，已带 cookie 逻辑）。
     *
     * 返回 Song 列表（最多 N 首），失败时返回空列表（调用方据此走歌单自身封面兜底，不再复制成 3 份一样）。
     */
    suspend fun getPlaylistCovers(server: String, id: String, count: Int = 3): List<com.melodyflow.app.model.Song> = withContext(Dispatchers.IO) {
        try {
            val source = when (server) {
                "netease" -> MusicSource.NETEASE
                "tencent" -> MusicSource.QQ
                else -> MusicSource.entries.find { it.server == server }
            }
            val meting = try {
                api.getPlaylist(server = server, id = id, limit = count)
                    .map { it.toSong(source ?: MusicSource.NETEASE) }
            } catch (e: Exception) {
                android.util.Log.w("MusicRepository", "getPlaylistCovers: Meting failed for $server/$id: ${e.message}")
                emptyList()
            }
            if (meting.isNotEmpty()) return@withContext meting.take(count)
            // Meting 空 → 完整兜底（163api / QQ 分页）
            getPlaylist(id, source).take(count)
        } catch (e: Exception) {
            android.util.Log.e("MusicRepository", "getPlaylistCovers failed for $server/$id", e)
            emptyList()
        }
    }

    // ============================================================
    // NetEase data sync
    // ============================================================

    suspend fun syncNeteaseHistory(): Int = withContext(Dispatchers.IO) {
        try {
            val uid = NeteaseAuthManager.getUid()
            if (uid == 0L) return@withContext 0

            val json = neteaseApi.getUserRecord(uid, 1, System.currentTimeMillis()).string()
            val obj = gson.fromJson(json.trimStart('\uFEFF', '\uFFFD', ' '), com.google.gson.JsonObject::class.java)
            val arr = obj.getAsJsonArray("weekData") ?: obj.getAsJsonArray("allData") ?: return@withContext 0

            var count = 0
            arr.forEach { element ->
                try {
                    val s = element.asJsonObject.getAsJsonObject("song") ?: return@forEach
                    val id = s.get("id")?.asString ?: return@forEach
                    val name = s.get("name")?.asString ?: ""
                    val artists = s.getAsJsonArray("ar")?.joinToString("/") { it.asJsonObject.get("name")?.asString ?: "" } ?: ""
                    val album = s.getAsJsonObject("al")?.get("name")?.asString ?: ""
                    val pic = s.getAsJsonObject("al")?.get("picUrl")?.asString?.let { if (it.startsWith("http://")) it.replace("http://", "https://") else it } ?: ""
                    val entity = HistoryEntity(id = id, name = name, artist = artists, album = album, pic = pic)
                    libraryRepo.insertHistoryDirect(entity)
                    count++
                } catch (_: Exception) { }
            }
            count
        } catch (e: Exception) {
            android.util.Log.e("MusicRepo", "syncNeteaseHistory failed", e)
            0
        }
    }

    // ============================================================
    // Qishui (汽水音乐) API methods
    // ============================================================

    private var qishuiCdid: String = java.util.UUID.randomUUID().toString()

    fun initQishuiDeviceId(context: android.content.Context) {
        qishuiCdid = android.provider.Settings.Secure.getString(
            context.contentResolver,
            android.provider.Settings.Secure.ANDROID_ID
        ) ?: java.util.UUID.randomUUID().toString()
    }

    private fun qishuiDeviceParams(): String {
        // ponytail: 最小设备参数——只传必要字段
        val ts = System.currentTimeMillis()
        return "device_platform=android&os=android&ssmix=a&_rticket=$ts&cdid=$qishuiCdid&channel=xiaomi_8478&aid=8478&app_name=luna&version_code=10090140&version_name=1.9.1&resolution=1080*2030&dpi=440&device_type=MI+6X&device_brand=xiaomi&language=zh&os_api=28&os_version=9&ac=wifi&package=com.luna.music&device_model=MI+6X&tz_name=Asia/Shanghai&tz_offset=28800"
    }

    suspend fun getQishuiPlaylists(categoryId: Int = 0): ApiResult<List<com.melodyflow.app.model.Chart>> = withContext(Dispatchers.IO) {
        try {
            val params = qishuiDeviceParams()
            val url = "${QishuiApiService.BASE_URL}luna/feed/playlist-square?request_tag_from=lynx&$params"
            val jsonBody = """{"category_id":$categoryId}"""
            val mediaType = "application/json; charset=utf-8".toMediaType()
            val body = jsonBody.toRequestBody(mediaType)
            val request = okhttp3.Request.Builder()
                .url(url)
                .post(body)
                .header("User-Agent", "Mozilla/5.0 (iPhone; CPU iPhone OS 9_1 like Mac OS X) AppleWebKit/601.1.46 (KHTML, like Gecko) Version/9.0 Mobile/13B143 Safari/601.1")
                .header("Content-Type", "application/json")
                .build()
            // ponytail: R3 — use{} 确保 Response 关闭
            val json = client.newCall(request).execute().use { it.body?.string() }
                ?: return@withContext ApiResult.Success(emptyList())
            val obj = gson.fromJson(json.trimStart('\uFEFF', '\uFFFD', ' '), com.google.gson.JsonObject::class.java)
            val arr = obj.getAsJsonArray("items") ?: return@withContext ApiResult.Success(emptyList())
            val playlists = arr.mapNotNull { element ->
                try {
                    val item = element.asJsonObject
                    val id = item.get("id")?.asString ?: return@mapNotNull null
                    val playlist = item.getAsJsonObject("entity")?.getAsJsonObject("playlist") ?: return@mapNotNull null
                    val name = playlist.get("title")?.asString ?: ""
                    val chart = com.melodyflow.app.model.Chart(id, name, "qishui")
                    // ponytail: 抖音CDN图片格式为 /obj/{uri}，/img/路径+模板参数会400
                    val urlCover = playlist.getAsJsonObject("url_cover")
                    val coverUrls = urlCover?.getAsJsonArray("urls")
                    val uri = urlCover?.get("uri")?.asString
                    if (coverUrls != null && coverUrls.size() > 0 && uri != null) {
                        val base = coverUrls[0].asString.trimEnd('/')
                        val domain = base.substringBefore("/img/").trimEnd('/')
                        chart.picUrl = "$domain/obj/$uri"
                    }
                    chart
                } catch (_: Exception) { null }
            }
            ApiResult.Success(playlists)
        } catch (e: Exception) {
            ApiResult.Error(e)
        }
    }

    suspend fun getQishuiPlaylistDetail(playlistId: String): ApiResult<List<Song>> = withContext(Dispatchers.IO) {
        try {
            val params = qishuiDeviceParams()
            val url = "${QishuiApiService.BASE_URL}luna/playlist/detail?playlist_id=$playlistId&cursor&$params"
            val request = okhttp3.Request.Builder()
                .url(url)
                .get()
                .header("User-Agent", "Mozilla/5.0 (iPhone; CPU iPhone OS 9_1 like Mac OS X) AppleWebKit/601.1.46 (KHTML, like Gecko) Version/9.0 Mobile/13B143 Safari/601.1")
                .build()
            // ponytail: R3 — use{} 确保 Response 关闭
            val json = client.newCall(request).execute().use { it.body?.string() }
                ?: return@withContext ApiResult.Success(emptyList())
            val obj = gson.fromJson(json.trimStart('\uFEFF', '\uFFFD', ' '), com.google.gson.JsonObject::class.java)
            val arr = obj.getAsJsonArray("media_resources")
            val songs = arr?.mapNotNull { element ->
                try {
                    val item = element.asJsonObject
                    val entity = item.getAsJsonObject("entity") ?: return@mapNotNull null
                    // ponytail: 有的歌单 entity 直接有 track，有的嵌套在 track_wrapper.track
                    val track = entity.getAsJsonObject("track")
                        ?: entity.getAsJsonObject("track_wrapper")?.getAsJsonObject("track")
                        ?: return@mapNotNull null
                    val id = track.get("id")?.asString ?: return@mapNotNull null
                    // ponytail: 有的歌单 track 用 title，有的用 name
                    val name = track.get("title")?.asString ?: track.get("name")?.asString ?: ""
                    val artists = track.getAsJsonArray("artists")
                    val artist = artists?.firstOrNull()?.asJsonObject?.get("name")?.asString ?: ""
                    val albumObj = track.getAsJsonObject("album")
                    val album = albumObj?.get("name")?.asString ?: ""
                    val coverUri = albumObj?.getAsJsonObject("url_cover")?.get("uri")?.asString ?: ""
                    val pic = if (coverUri.isNotBlank()) "https://p3-luna.douyinpic.com/obj/$coverUri" else ""
                    val vid = track.get("vid")?.asString ?: ""
                    val duration = (track.get("duration")?.asLong ?: 0L) / 1000
                    Song(id = id, name = name, artist = artist, album = album, pic = pic, duration = duration, source = "qishui", vid = vid.ifBlank { null })
                } catch (e: Exception) {
                    android.util.Log.e("MusicRepo", "Qishui track parse error", e)
                    null
                }
            } ?: emptyList()
            ApiResult.Success(songs)
        } catch (e: Exception) {
            ApiResult.Error(e)
        }
    }

    suspend fun getQishuiSongUrl(vid: String): String? = withContext(Dispatchers.IO) {
        try {
            val url = "https://www.douyin.com/aweme/v1/play/?video_id=$vid&line=0&is_play_url=1&source=PackSourceEnum_PUBLISH"
            val request = okhttp3.Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0 (iPhone; CPU iPhone OS 9_1 like Mac OS X) AppleWebKit/601.1.46 (KHTML, like Gecko) Version/9.0 Mobile/13B143 Safari/601.1")
                .build()
            // ponytail: R3 — use{} 确保 Response 关闭
            val finalUrl = client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                // ponytail: douyin play API 302→CDN，OkHttp 自动跟随重定向
                response.request.url.toString()
            } ?: return@withContext null
            // 如果最终 URL 还是原始 douyin URL（没重定向），说明解析失败
            if (finalUrl.contains("douyin.com/aweme/")) return@withContext null
            finalUrl
        } catch (e: Exception) {
            android.util.Log.e("MusicRepo", "getQishuiSongUrl failed for vid=$vid", e)
            null
        }
    }

    /**
     * ponytail: 汽水音乐 vid 解析失败时，用歌名+歌手在 Meting 搜索同名歌曲获取播放链接
     * 天花板：Meting 搜索 limit=30，同名歌曲可能搜不到；搜到的可能是不同版本/翻唱
     */
    suspend fun getQishuiFallbackUrl(query: String, @Suppress("UNUSED_PARAMETER") artist: String): String? = withContext(Dispatchers.IO) {
        try {
            val results = api.search(server = MusicSource.NETEASE.server, keyword = query)
            val match = results.firstOrNull { it.title.equals(query.substringBefore(" "), ignoreCase = true) }
                ?: results.firstOrNull()
            match ?: return@withContext null
            // SearchResult.url 是 Meting 代理URL，需要提取 id 再获取真实URL
            val metingSongId = ID_FROM_URL.find(match.url)?.groupValues?.getOrNull(1)
            if (!metingSongId.isNullOrBlank()) {
                getSongUrl(metingSongId, MusicSource.NETEASE)
            } else {
                // url 可能是直接的音频链接
                val directUrl = match.url
                if (directUrl.isNotBlank()) directUrl.replace("\\/", "/") else null
            }
        } catch (e: Exception) {
            android.util.Log.e("MusicRepo", "getQishuiFallbackUrl failed for query=$query", e)
            null
        }
    }

    /**
     * ponytail: 跨源同名曲兜底——当前源 URL 获取失败时，按歌名在所有其他源并行搜索同名曲。
     * 并行执行：总耗时=max(单源) 而非 sum(各源)，VIP 歌曲等待时间从 ~2-3s 降到 ~1s。
     * 每源 5s 超时 + 外层 8s 兜底，避免电台歌曲跨源等 1-2 分钟。
     * 天花板：同名不同歌手会误匹配；awaitAll 等待最慢源完成，未竞速首个成功结果。
     * 升级路径：用 select 竞速，首个成功立即返回并取消其余。
     */
    suspend fun getCrossSourceUrl(song: Song): String? = withContext(Dispatchers.IO) {
        withTimeoutOrNull(8000L) {
            try {
                val currentSrc = MusicSource.entries.find { it.server == song.source || it.name.lowercase() == song.source }
                // Round 8: 跨源兜底只走未封存源（qishui 已封存，由 isSealed 一并排除）
                val otherSources = MusicSource.entries.filter { !it.isSealed && it != currentSrc }
                coroutineScope {
                    val jobs = otherSources.map { src ->
                        async {
                            withTimeoutOrNull(5000L) {
                                try {
                                    android.util.Log.i("MusicRepo", "Cross-source parallel: searching '${song.name}' on ${src.server}")
                                    val results = when (src) {
                                        MusicSource.NETEASE -> {
                                            val res = search(song.name, MusicSource.NETEASE)
                                            (res as? ApiResult.Success)?.data ?: emptyList()
                                        }
                                        MusicSource.QQ -> {
                                            val raw = QqMusicApi.search(client, song.name)
                                            QqMusicApi.parseSearchResult(raw)
                                        }
                                        MusicSource.KUGOU -> {
                                            val raw = KuGouApi.search(client, song.name)
                                            KuGouApi.parseSearchResult(raw)
                                        }
                                        MusicSource.MIGU -> {
                                            // ponytail: migu 走 Meting search（已验证 qijieya 可用），无直连 API
                                            val res = search(song.name, MusicSource.MIGU)
                                            (res as? ApiResult.Success)?.data ?: emptyList()
                                        }
                                        // 2026-09-21: 酷我直连搜索（KuWoApi）
                                        MusicSource.KUWO -> {
                                            val raw = KuWoApi.search(client, song.name)
                                            KuWoApi.parseSearchResult(raw)
                                        }
                                        else -> emptyList()
                                    }
                                    // ponytail: 只认同名同歌手曲（归一化比较）。旧逻辑仅按歌名匹配，
                                    // 会命中同名不同曲（DJ版/翻唱/其他歌手），导致「牛头不对马嘴」。
                                    // 升级：歌名相同且歌手归一化一致（或互为包含）才视为同一首；
                                    // 否则返回 null 走 markSongFailed 跳歌，宁跳不错播。
                                    val match = results.firstOrNull {
                                        normalizeForMatch(it.name) == normalizeForMatch(song.name)
                                            && artistsMatch(it.artist, song.artist)
                                    }
                                    if (match != null) {
                                        val url = getSongUrl(match.id, src, match.mid)
                                        if (!url.isNullOrBlank()) {
                                            android.util.Log.i("MusicRepo", "Cross-source hit: '${song.name}' on ${src.server}, id=${match.id}")
                                        }
                                        url
                                    } else null
                                } catch (e: Exception) {
                                    android.util.Log.w("MusicRepo", "Cross-source ${src.server} failed: ${e.message}")
                                    null
                                }
                            }
                        }
                    }
                    jobs.awaitAll().firstOrNull { !it.isNullOrBlank() }
                }
            } catch (e: Exception) {
                android.util.Log.e("MusicRepo", "getCrossSourceUrl failed for '${song.name}'", e)
                null
            }
        }
    }

    private fun normalizeForMatch(name: String): String {
        var s = name.lowercase().trim()
        s = s.replace(Regex("""[\(\（\[\【].*?[\)\）\]\】]"""), "")
        s = s.replace(Regex("[\\s\\-_·,，.!?！？'\"”’]"), "")
        return s
    }

    // ponytail: 歌手归一化——去括号/符号/空白，小写，用于跨源同名曲的歌手校验
    private fun normalizeArtistForMatch(artist: String): String {
        var s = artist.lowercase().trim()
        s = s.replace(Regex("""[\(\（\[\【].*?[\)\）\]\】]"""), "")
        s = s.replace(Regex("[\\s\\-_·,，.!?！？'\"”’/&、]"), "")
        return s
    }

    // ponytail: 跨源歌手匹配——归一化后相等或互为包含（跨源歌手名可能带组合/括号，如「李晓杰/玉萨」含「李晓杰」）
    // 即视为同一歌手；任一方缺失歌手信息时放宽（避免全失败）。彻底消除同名不同歌手的「牛头不对马嘴」。
    private fun artistsMatch(a: String?, b: String?): Boolean {
        if (a.isNullOrBlank() || b.isNullOrBlank()) return true
        val na = normalizeArtistForMatch(a)
        val nb = normalizeArtistForMatch(b)
        if (na == nb) return true
        return na.contains(nb) || nb.contains(na)
    }

    /**
     * ponytail: 跨源音质对比——用歌名在各源搜索同名曲，获取URL后从URL特征推断音质等级。
     * 天花板：URL推断非精确比特率；网易云默认标准（br字段需改API层暴露）；
     * 酷狗固定128k（高品质需登录）。升级路径：各API返回 br/size 字段后改用精确值。
     */
    suspend fun compareCrossSourceQuality(song: Song): List<QualityInfo> = withContext(Dispatchers.IO) {
        val results = mutableListOf<QualityInfo>()
        for (src in listOf(
            MusicSource.NETEASE, MusicSource.QQ, MusicSource.KUGOU,
            MusicSource.KUWO, MusicSource.MIGU, MusicSource.BILI
        )) {
            try {
                val searchResults = when (src) {
                    MusicSource.NETEASE, MusicSource.MIGU -> {
                        val res = search(song.name, src)
                        (res as? ApiResult.Success)?.data ?: emptyList()
                    }
                    MusicSource.QQ -> {
                        val raw = QqMusicApi.search(client, song.name)
                        QqMusicApi.parseSearchResult(raw)
                    }
                    MusicSource.KUGOU -> {
                        val raw = KuGouApi.search(client, song.name)
                        KuGouApi.parseSearchResult(raw)
                    }
                    MusicSource.KUWO -> {
                        val raw = KuWoApi.search(client, song.name)
                        KuWoApi.parseSearchResult(raw)
                    }
                    MusicSource.BILI -> {
                            BiliApi.search(client, song.name)
                        }
                    else -> emptyList()
                }
                val match = searchResults.firstOrNull {
                    normalizeForMatch(it.name) == normalizeForMatch(song.name)
                } ?: searchResults.firstOrNull()

                if (match == null) {
                    results.add(QualityInfo(src, false, "未找到", 0, null))
                    continue
                }
                val url = getSongUrl(match.id, src, match.mid)
                if (url.isNullOrBlank()) {
                    results.add(QualityInfo(src, false, "无法播放", 0, null))
                    continue
                }
                val (label, bitrate) = inferQualityFromUrl(url, src)
                results.add(QualityInfo(src, true, label, bitrate, url))
            } catch (e: Exception) {
                android.util.Log.w("MusicRepo", "compareQuality ${src.server} failed: ${e.message}")
                results.add(QualityInfo(src, false, "查询失败", 0, null))
            }
        }
        results
    }

    private fun inferQualityFromUrl(url: String, source: MusicSource): Pair<String, Int> {
        return when (source) {
            MusicSource.QQ -> when {
                url.contains("F000") || url.contains(".flac") -> "无损 FLAC" to 999
                url.contains("M900") -> "HQ 320k" to 320
                url.contains("M800") -> "高品 320k" to 320
                url.contains("M500") || url.contains("C400") -> "标准 128k" to 128
                else -> "标准" to 128
            }
            MusicSource.NETEASE -> "标准" to 128
            MusicSource.KUGOU -> "标准 128k" to 128
            MusicSource.KUWO -> if (url.contains(".flac", true)) "无损 FLAC" to 999 else "标准 128k" to 128
            else -> "标准" to 128
        }
    }

    /**
     * ponytail: 本地音乐指纹识别——对无元数据的本地文件，用文件名/title 在当前音源搜索匹配。
     * 返回在线版本的 Song（含封面/歌词/在线 id），用于补充本地文件缺失的信息。
     * 天花板：文件名可能不含歌手，同名不同歌手会误匹配；升级路径：接入 Chromaprint 音频指纹。
     */
    suspend fun identifyLocalSong(entity: com.melodyflow.app.db.LocalSongEntity): Song? = withContext(Dispatchers.IO) {
        val file = java.io.File(entity.filePath)
        val rawQuery = entity.title.ifBlank { file.nameWithoutExtension }
        // 清理文件名常见前缀/后缀（[无损]、【320kbps】、 track编号 等）
        val cleanQuery = rawQuery
            .replace(Regex("\\[.*?\\]|【.*?】"), "")
            .replace(Regex("^\\d+[.\\-_\\s]+"), "")
            .trim()
        if (cleanQuery.isBlank()) return@withContext null

        // ponytail: 三源并行搜索 + 评分取最佳——比单源 firstOrNull 匹配率高得多
        // 天花板：文件名不含歌手，同名不同歌手会误匹配；升级路径：Chromaprint 音频指纹
        val artistHint = entity.artist.takeIf { it.isNotBlank() && it != "未知艺术家" } ?: ""
        val matcher = com.melodyflow.app.util.CrossSourceMatcher
        try {
            coroutineScope {
                val sources = listOf(MusicSource.NETEASE, MusicSource.QQ, MusicSource.KUGOU)
                val deferreds = sources.map { src ->
                    async {
                        try {
                            when (src) {
                                MusicSource.NETEASE -> {
                                    val res = search(cleanQuery, src)
                                    (res as? ApiResult.Success)?.data ?: emptyList()
                                }
                                MusicSource.QQ -> {
                                    val raw = QqMusicApi.search(client, cleanQuery)
                                    QqMusicApi.parseSearchResult(raw)
                                }
                                MusicSource.KUGOU -> {
                                    val raw = KuGouApi.search(client, cleanQuery)
                                    KuGouApi.parseSearchResult(raw)
                                }
                                else -> emptyList()
                            }
                        } catch (e: Exception) {
                            android.util.Log.w("MusicRepo", "identify search ${src.server} failed: ${e.message}")
                            emptyList()
                        }
                    }
                }
                var best: com.melodyflow.app.model.Song? = null
                var bestScore = -1
                deferreds.forEachIndexed { i, deferred ->
                    val src = sources[i]
                    val results = deferred.await()
                    for (candidate in results) {
                        // ponytail: 用 isSameSong 过滤（自适应阈值+无歌手时仅靠标题），
                        // 不再用 flat 60 分阈值——原阈值对无 artist 的本地文件惩罚过重
                        if (matcher.isSameSong(cleanQuery, artistHint, candidate.name, candidate.artist)) {
                            val score = matcher.matchScore(cleanQuery, artistHint, candidate.name, candidate.artist)
                            if (score > bestScore) {
                                bestScore = score
                                best = candidate.copy(source = src.server)
                            }
                        }
                    }
                }
                best
            }
        } catch (e: Exception) {
            android.util.Log.w("MusicRepo", "identifyLocalSong failed for '${entity.title}': ${e.message}")
            null
        }
    }
}