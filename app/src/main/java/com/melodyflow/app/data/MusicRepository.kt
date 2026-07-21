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
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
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

sealed class ApiResult<out T> {
    data class Success<T>(val data: T) : ApiResult<T>()
    data class Error(val exception: Exception) : ApiResult<Nothing>()
    data object Loading : ApiResult<Nothing>()
}

class MusicRepository private constructor(context: Context) {

    private val db = MusicDatabase.getInstance(context)
    private val favoriteDao = db.favoriteDao()
    private val historyDao = db.historyDao()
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

    private val networkSemaphore = Semaphore(5)

    private val client: OkHttpClient

    private val retrofit: Retrofit

    private val api: MusicApiService
    private val neteaseApi: NeteaseApiService
    private val qishuiApi: QishuiApiService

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
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
                .header("Accept", "application/json, text/plain, */*")
            // ponytail: 不覆盖已有 Referer（QQ 音乐接口校验 Referer）
            if (originalRequest.header("Referer").isNullOrBlank()) {
                builder.header("Referer", "https://y.music.163.com/")
            }
            chain.proceed(builder.build())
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
        val neteaseClient = client.newBuilder()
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
            .client(neteaseClient)
            .addConverterFactory(ScalarsConverterFactory.create())
            .addConverterFactory(GsonConverterFactory.create())
            .build()

        neteaseApi = neteaseRetrofit.create(NeteaseApiService::class.java)

        // ponytail: 汽水音乐 API Retrofit 实例——需要模拟抖音客户端 UA
        val qishuiClient = client.newBuilder()
            .addInterceptor { chain ->
                val request = chain.request().newBuilder()
                    .header("User-Agent", "Mozilla/5.0 (iPhone; CPU iPhone OS 9_1 like Mac OS X) AppleWebKit/601.1.46 (KHTML, like Gecko) Version/9.0 Mobile/13B143 Safari/601.1")
                    .header("Referer", "https://beta-luna.douyin.com/")
                    .build()
                chain.proceed(request)
            }
            .build()

        val qishuiRetrofit = Retrofit.Builder()
            .baseUrl(QishuiApiService.BASE_URL)
            .client(qishuiClient)
            .addConverterFactory(ScalarsConverterFactory.create())
            .addConverterFactory(GsonConverterFactory.create())
            .build()

        qishuiApi = qishuiRetrofit.create(QishuiApiService::class.java)
    }

    companion object {
        @Volatile
        private var INSTANCE: MusicRepository? = null
        private val ID_FROM_URL = Regex("id=(\\d+)")
        const val BASE_URL = "https://api.qijieya.cn/"

        fun getInstance(context: Context): MusicRepository {
            return INSTANCE ?: synchronized(this) {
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

    suspend fun search(keyword: String, source: MusicSource? = null): ApiResult<List<Song>> {
        return withContext(Dispatchers.IO) {
            try {
                val currentSource = source ?: MusicSourceManager.getCurrentSource()
                if (currentSource == MusicSource.QQ) {
                    // ponytail: QQ音乐直连 musicu.fcg（Meting server=tencent 返回空）
                    val raw = QqMusicApi.search(client, keyword)
                    val results = QqMusicApi.parseSearchResult(raw)
                    android.util.Log.i("MusicRepo", "QQ search returned ${results.size} results")
                    ApiResult.Success(results)
                } else {
                    // 网易云搜索
                    val seenIds = mutableSetOf<String>()
                    val neteaseResults = api.search(
                        server = MusicSource.NETEASE.server,
                        keyword = keyword
                    )
                    android.util.Log.i("MusicRepo", "NetEase search returned ${neteaseResults.size} results")
                    var results = neteaseResults.map { it.toSong(MusicSource.NETEASE) }
                        .filter { seenIds.add(it.id) }
                    results = enrichAlbumData(results)
                    android.util.Log.i("MusicRepo", "Total results: ${results.size}")
                    ApiResult.Success(results)
                }
            } catch (e: Exception) {
                android.util.Log.e("MusicRepo", "Search failed", e)
                ApiResult.Error(e)
            }
        }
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
            val idsParam = songIds.take(50).joinToString(",")
            val response = neteaseApi.getSongDetail("[$idsParam]")
            val body = response.string().trimStart('\uFEFF', '\uFFFD', ' ')
            // ponytail: Gson 宽松解析
            val json = try { gson.fromJson(body, com.google.gson.JsonObject::class.java) } catch (_: Exception) { null } ?: return songs
            val songsArr = json.getAsJsonArray("songs") ?: return songs
            val albumMap = mutableMapOf<String, Pair<String, String>>()
            for (songJson in songsArr) {
                val obj = songJson.asJsonObject
                val id = obj.get("id")?.asString ?: continue
                val al = obj.getAsJsonObject("al")
                val albumName = al?.get("name")?.asString ?: ""
                val albumPic = al?.get("picUrl")?.asString ?: ""
                if (albumName.isNotBlank()) {
                    albumMap[id] = albumName to albumPic
                }
            }
            return songs.map { song ->
                val albumData = albumMap[song.id]
                if (albumData != null && song.album.isBlank()) {
                    song.copy(album = albumData.first, pic = song.pic.ifBlank { albumData.second })
                } else song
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
                    server = currentSource.server,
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

    suspend fun searchAlbum(query: String, source: MusicSource? = null): ApiResult<List<Song>> {
        return withContext(Dispatchers.IO) {
            try {
                // ponytail: 同 searchArtist——Meting API 不支持按关键词搜专辑（无 type=album 关键词搜索）。
                // 用 type=search 搜歌曲后按 album 字段过滤，再由 UI 层按 album 聚合成专辑卡片。
                // 天花板：limit=30 截断，专辑歌曲超出 limit 会缺；升级路径：cloudsearch type=10。
                val currentSource = source ?: MusicSourceManager.getCurrentSource()
                val results = api.search(
                    server = currentSource.server,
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
    // Song URL from Meting API
    // ============================================================

    suspend fun getSongUrl(id: String, source: MusicSource? = null, mid: String? = null): String? {
        return withContext(Dispatchers.IO) {
            val currentSource = source ?: MusicSourceManager.getCurrentSource()
            try {
                // ponytail: 统一走 Meting URL 代理（302 重定向到 CDN，支持 VIP 歌曲）
                // 天花板：依赖 meting.mikus.ink 可用性；升级路径：自建 Meting 服务器
                val url = when (currentSource) {
                    MusicSource.QQ -> {
                        val effectiveMid = mid ?: id
                        "https://meting.mikus.ink/api?server=tencent&type=url&id=$effectiveMid"
                    }
                    else -> {
                        // 网易云/其他——也走 Meting URL 代理
                        "https://meting.mikus.ink/api?server=netease&type=url&id=$id"
                    }
                }
                android.util.Log.i("MusicRepo", "Meting URL for $id from ${currentSource.server}: ${url.take(60)}")
                url
            } catch (e: Exception) {
                android.util.Log.e("MusicRepo", "Failed to get URL for $id from ${currentSource.server}", e)
                null
            }
        }
    }
    
    /**
     * Alternative method to get song URL using the URL API endpoint directly.
     * This handles cases where getSongInfo returns different formats.
     */
    private suspend fun getSongUrlAlternative(id: String, source: MusicSource): String? {
        return try {
            android.util.Log.i("MusicRepo", "Trying alternative URL method for $id from ${source.server}")
            val response = api.getUrl(server = source.server, id = id)
            if (!response.isNullOrBlank()) {
                android.util.Log.i("MusicRepo", "Alternative method got URL for $id: ${response.take(50)}...")
                response.replace("\\/", "/")
            } else {
                null
            }
        } catch (e: Exception) {
            android.util.Log.w("MusicRepo", "Alternative URL method failed for $id: ${e.message}")
            null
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
                    server = currentSource.server,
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
                    server = currentSource.server,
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

    suspend fun getLyrics(id: String, source: MusicSource? = null, existingLrc: String? = null, mid: String? = null): String? {
        if (!existingLrc.isNullOrBlank()) {
            return existingLrc
        }

        val currentSource = source ?: MusicSourceManager.getCurrentSource()

        // ponytail: QQ 音乐歌词——meting.mikus.ink 支持 tencent type=lrc（返回纯文本 LRC）
        if (currentSource == MusicSource.QQ && !mid.isNullOrBlank()) {
            try {
                val url = "https://meting.mikus.ink/api?server=tencent&type=lrc&id=$mid"
                val request = okhttp3.Request.Builder().url(url).build()
                val response = client.newCall(request).execute()
                val body = response.body?.string()?.trim()
                if (!body.isNullOrBlank() && body.startsWith("[")) {
                    android.util.Log.i("MusicRepo", "QQ lyric from meting.mikus.ink for $mid")
                    return body
                }
            } catch (e: Exception) {
                android.util.Log.w("MusicRepo", "meting.mikus.ink lyric failed for mid=$mid: ${e.message}")
            }
            // fallback: QQ 直连歌词 API（需 Cookie）
            try {
                val raw = QqMusicApi.getLyric(client, mid)
                val lyric = QqMusicApi.parseLyric(raw)
                if (!lyric.isNullOrBlank()) return lyric
            } catch (e: Exception) {
                android.util.Log.w("MusicRepo", "QQ lyric API failed for mid=$mid", e)
            }
        }

        val metingResult = try {
            val rawJson = api.getLrc(
                server = currentSource.server,
                id = id
            )
            parseLrcFromMeting(rawJson)
        } catch (e: Exception) {
            android.util.Log.e("MusicRepo", "Failed to get lyrics from ${currentSource.server}", e)
            null
        }

        if (!metingResult.isNullOrBlank()) return metingResult

        // Try other source as fallback
        val otherSource = MusicSourceManager.getOtherSource(currentSource)
        return try {
            val rawJson = api.getLrc(
                server = otherSource.server,
                id = id
            )
            parseLrcFromMeting(rawJson)
        } catch (e: Exception) {
            android.util.Log.e("MusicRepo", "Failed to get lyrics from ${otherSource.server}", e)
            null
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
            if (currentSource == MusicSource.QQ) {
                // ponytail: 排行榜 topId（小数字 < 1000）和歌单 disstid（大数字）走不同 API
                val isToplist = id.toIntOrNull()?.let { it < 1000 } == true
                android.util.Log.d("MusicRepo", "getPlaylist QQ: id=$id, isToplist=$isToplist")
                val songs = if (isToplist) {
                    val raw = QqMusicApi.getToplist(client, id.toInt())
                    QqMusicApi.parseToplist(client, raw)
                } else {
                    val raw = QqMusicApi.getPlaylist(client, id)
                    QqMusicApi.parsePlaylist(raw)
                }
                android.util.Log.d("MusicRepo", "getPlaylist QQ: parsed ${songs.size} songs")
                chartCache[id] = Pair(songs, System.currentTimeMillis())
                songs
            } else {
                val songs = withContext(Dispatchers.IO) {
                    api.getPlaylist(
                        server = currentSource.server,
                        id = id
                    ).map { it.toSong(currentSource) }
                }
                chartCache[id] = Pair(songs, System.currentTimeMillis())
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

    // ============================================================
    // Favorites
    // ============================================================

    fun getFavorites(): Flow<List<FavoriteEntity>> = favoriteDao.getAll()

    suspend fun addFavorite(song: Song) {
        favoriteDao.insert(
            FavoriteEntity(
                id = song.id,
                name = song.name,
                artist = song.artist,
                album = song.album,
                pic = song.pic,
                url = song.url,
                vid = song.vid,
                source = song.source,
                mid = song.mid
            )
        )
    }

    suspend fun removeFavorite(songId: String) {
        favoriteDao.deleteById(songId)
    }

    fun isFavorite(songId: String): Flow<Boolean> = favoriteDao.isFavorite(songId)

    suspend fun isFavoriteSync(songId: String): Boolean {
        return favoriteDao.isFavoriteSync(songId)
    }

    suspend fun clearFavorites() {
        favoriteDao.clearAll()
    }

    // ============================================================
    // History
    // ============================================================

    fun getHistory(): Flow<List<HistoryEntity>> = historyDao.getAll()

    // ponytail: 从历史记录恢复完整 Song（含 source/mid），首页点击最近播放时优先使用
    suspend fun getHistorySongById(songId: String): Song? = withContext(Dispatchers.IO) {
        historyDao.getByIdOnce(songId)?.let { entity ->
            Song(
                id = entity.id, name = entity.name, artist = entity.artist,
                album = entity.album, pic = entity.pic, url = entity.url,
                source = entity.source, vid = entity.vid, mid = entity.mid
            )
        }
    }

    suspend fun addToHistory(song: Song) {
        val now = System.currentTimeMillis()
        historyDao.insert(
            HistoryEntity(
                id = song.id,
                name = song.name,
                artist = song.artist,
                album = song.album,
                pic = song.pic,
                url = song.url,
                playedAt = now,
                playCount = 1,
                lastPlayedAt = now,
                vid = song.vid,
                source = song.source,
                mid = song.mid
            )
        )
        // 如果歌曲已存在（insert 被 IGNORE），则更新播放统计
        historyDao.updatePlayStats(song.id, now)
        historyDao.trimOldRecords()
    }

    suspend fun clearHistory() {
        historyDao.clearAll()
    }

    // ============================================================
    // Playlist / Import
    // ============================================================

    suspend fun getPlaylistSongs(playlistId: String, source: MusicSource? = null): List<Song> {
        return try {
            withContext(Dispatchers.IO) {
                val currentSource = source ?: MusicSourceManager.getCurrentSource()
                api.getPlaylist(
                    server = currentSource.server,
                    id = playlistId
                ).map { it.toSong(currentSource) }
            }
        } catch (e: Exception) {
            android.util.Log.e("MusicRepo", "get playlist songs failed", e)
            emptyList()
        }
    }

    fun parsePlaylistUrl(url: String): String? {
        if (url.isBlank()) return null
        val regex = Regex("[?&]id=(\\d+)")
        val match = regex.find(url)
        return match?.groupValues?.getOrNull(1)
    }

    suspend fun batchSearchAndFavorite(
        names: List<String>,
        onProgress: (Int, Int) -> Unit
    ): List<Pair<String, Song?>> {
        return coroutineScope {
            val semaphore = Semaphore(5)
            names.mapIndexed { index, name ->
                async(Dispatchers.IO) {
                    semaphore.withPermit {
                        onProgress(index + 1, names.size)
                        try {
                            val songs = api.search(keyword = name)
                            val song = songs.firstOrNull()
                            if (song != null) {
                                val s = song.toSong(MusicSourceManager.getCurrentSource())
                                addFavorite(s)
                                name to s
                            } else {
                                name to null
                            }
                        } catch (e: Exception) {
                            name to null
                        }
                    }
                }
            }.awaitAll()
        }
    }

    // ============================================================
    // Charts data
    // ============================================================

    fun getCharts(): List<Chart> {
        val currentSource = MusicSourceManager.getCurrentSource()
        return when (currentSource) {
            MusicSource.NETEASE -> listOf(
                Chart("3778678", "热歌榜", "netease"),
                Chart("3779629", "新歌榜", "netease"),
                Chart("19723756", "飙升榜", "netease"),
                Chart("2884035", "原创榜", "netease"),
                Chart("60198", "说唱榜", "netease"),
                Chart("180106", "DJ榜", "netease")
            )
            MusicSource.QQ -> listOf(
                Chart("4", "热歌榜", "tencent"),
                Chart("26", "新歌榜", "tencent"),
                Chart("27", "飙升榜", "tencent"),
                Chart("62", "华语榜", "tencent"),
                Chart("5", "流行指数榜", "tencent"),
                Chart("3", "巅峰榜", "tencent")
            )
            MusicSource.QISHUI -> listOf(
                Chart("0", "每日推荐", "qishui"),
                Chart("8", "华语", "qishui"),
                Chart("9", "欧美", "qishui"),
                Chart("14", "流行", "qishui"),
                Chart("15", "摇滚", "qishui"),
                Chart("16", "电子", "qishui")
            )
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
        client.newCall(request).execute().body?.string() ?: "{}"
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
            val response = client.newCall(request).execute()
            val responseBody = response.body?.string() ?: "{}"

            // ponytail: weapi 直连的 cookie 在 Set-Cookie 头里，提取所有关键 cookie 拼接
            val setCookies = response.headers("Set-Cookie")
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
            client.newCall(request).execute().body?.string() ?: "{}"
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
                    val pic = s.getAsJsonObject("album")?.get("picUrl")?.asString ?: ""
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
            client.newCall(request).execute().body?.string() ?: "{}"
        }
    }

    // ============================================================
    // QQ 音乐 API
    // ============================================================

    suspend fun getQqUserPlaylists(): ApiResult<List<com.melodyflow.app.model.Chart>> = withContext(Dispatchers.IO) {
        try {
            val cookie = QqAuthManager.getCookie()
            // ponytail: QqAuthManager.getUin() 存的是加密 euin，旧接口要数字 uin，从 cookie 提取
            val uin = QqMusicApi.extractUinFromCookie(cookie)
            if (cookie.isBlank() || uin.isBlank()) return@withContext ApiResult.Success(emptyList())
            val raw = QqMusicApi.getUserPlaylists(client, uin, cookie)
            ApiResult.Success(QqMusicApi.parseUserPlaylists(raw))
        } catch (e: Exception) {
            ApiResult.Error(e)
        }
    }

    suspend fun getQqUserAccount(cookie: String): Triple<String, String, String>? {
        return try {
            val raw = QqMusicApi.getUserAccount(client, cookie)
            QqMusicApi.parseUserAccount(raw)
        } catch (_: Exception) { null }
    }

    suspend fun getQqRadio(): ApiResult<List<Song>> = withContext(Dispatchers.IO) {
        try {
            val raw = QqMusicApi.getRadio(client)
            ApiResult.Success(QqMusicApi.parseRadio(raw))
        } catch (e: Exception) {
            ApiResult.Error(e)
        }
    }

    // V22: QQ 每日推荐 — 比 getRadio 更精准的个性化推荐
    suspend fun getQqDailyRecommend(): ApiResult<List<Song>> = withContext(Dispatchers.IO) {
        try {
            val raw = QqMusicApi.getDailyRecommend(client)
            val songs = QqMusicApi.parseDailyRecommend(raw)
            if (songs.isEmpty()) {
                // 每日推荐解析失败时回退到猜你喜欢电台
                val fallbackRaw = QqMusicApi.getRadio(client)
                ApiResult.Success(QqMusicApi.parseRadio(fallbackRaw))
            } else {
                ApiResult.Success(songs)
            }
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
                    val pic = s.getAsJsonObject("album")?.get("picUrl")?.asString ?: ""
                    val duration = s.get("duration")?.asLong ?: 0L
                    Song(id = id, name = name, artist = artists, album = album, pic = pic, duration = duration, source = "netease")
                } catch (_: Exception) { null }
            }
            ApiResult.Success(songs)
        } catch (e: Exception) {
            ApiResult.Error(e)
        }
    }

    suspend fun getRecommendPlaylists(): ApiResult<List<com.melodyflow.app.model.Chart>> = withContext(Dispatchers.IO) {
        try {
            val json = neteaseApi.getRecommendPlaylists(System.currentTimeMillis()).string()
            val obj = gson.fromJson(json.trimStart('\uFEFF', '\uFFFD', ' '), com.google.gson.JsonObject::class.java)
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
        try {
            val json = neteaseApi.getUserPlaylists(uid, 30, System.currentTimeMillis()).string()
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
            ApiResult.Success(playlists)
        } catch (e: Exception) {
            ApiResult.Error(e)
        }
    }

    /** ponytail: 带 Cookie 的 163api 获取歌单歌曲——用户私有歌单需要认证 */
    suspend fun getPlaylistTracksWithAuth(server: String, id: String): ApiResult<List<com.melodyflow.app.model.Song>> = withContext(Dispatchers.IO) {
        try {
            if (server == "netease") {
                val json = neteaseApi.getPlaylistTracks(id, 100, 0).string()
                val obj = gson.fromJson(json.trimStart('\uFEFF', '\uFFFD', ' '), com.google.gson.JsonObject::class.java)
                val code = obj.get("code")?.asInt ?: 200
                if (code != 200) {
                    android.util.Log.e("MusicRepository", "getPlaylistTracksWithAuth: code=$code")
                    return@withContext ApiResult.Success(emptyList())
                }
                val arr = obj.getAsJsonArray("songs") ?: return@withContext ApiResult.Success(emptyList())
                val songs = arr.mapNotNull { element ->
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
                android.util.Log.i("MusicRepository", "getPlaylistTracksWithAuth: got ${songs.size} songs")
                ApiResult.Success(songs)
            } else {
                // QQ 等其他平台走原有逻辑
                val songs = getChart(server, id)
                ApiResult.Success(songs)
            }
        } catch (e: Exception) {
            android.util.Log.e("MusicRepository", "getPlaylistTracksWithAuth failed", e)
            ApiResult.Error(e)
        }
    }

    // ============================================================
    // NetEase data sync
    // ============================================================

    suspend fun syncNeteaseFavorites(): Int = withContext(Dispatchers.IO) {
        try {
            val uid = NeteaseAuthManager.getUid()
            if (uid == 0L) return@withContext 0

            // 获取用户歌单列表
            val playlistJson = neteaseApi.getUserPlaylists(uid, 30, System.currentTimeMillis()).string()
            val playlistObj = gson.fromJson(playlistJson.trimStart('\uFEFF', '\uFFFD', ' '), com.google.gson.JsonObject::class.java)
            val playlistArr = playlistObj.getAsJsonArray("playlist") ?: return@withContext 0

            // 找到"我喜欢的音乐"歌单
            val likedPlaylist = playlistArr.firstOrNull {
                it.asJsonObject.get("name")?.asString?.contains("喜欢") == true ||
                it.asJsonObject.get("specialType")?.asInt == 5
            } ?: return@withContext 0

            val likedId = likedPlaylist.asJsonObject.get("id")?.asString ?: return@withContext 0

            // 获取歌单所有歌曲
            val tracksJson = neteaseApi.getPlaylistTracks(likedId, 200).string()
            val tracksObj = gson.fromJson(tracksJson.trimStart('\uFEFF', '\uFFFD', ' '), com.google.gson.JsonObject::class.java)
            val songsArr = tracksObj.getAsJsonArray("songs") ?: tracksObj.getAsJsonObject("data")?.getAsJsonArray("songs") ?: return@withContext 0

            var count = 0
            songsArr.forEach { element ->
                try {
                    val s = element.asJsonObject
                    val id = s.get("id")?.asString ?: return@forEach
                    val name = s.get("name")?.asString ?: ""
                    val artists = s.getAsJsonArray("ar")?.joinToString("/") { it.asJsonObject.get("name")?.asString ?: "" } ?: ""
                    val album = s.getAsJsonObject("al")?.get("name")?.asString ?: ""
                    val pic = s.getAsJsonObject("al")?.get("picUrl")?.asString ?: ""
                    val entity = FavoriteEntity(id = id, name = name, artist = artists, album = album, pic = pic)
                    try {
                        favoriteDao.insert(entity)
                        count++
                    } catch (_: Exception) { /* ON CONFLICT IGNORE */ }
                } catch (_: Exception) { }
            }
            count
        } catch (e: Exception) {
            android.util.Log.e("MusicRepo", "syncNeteaseFavorites failed", e)
            0
        }
    }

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
                    val pic = s.getAsJsonObject("al")?.get("picUrl")?.asString ?: ""
                    val entity = HistoryEntity(id = id, name = name, artist = artists, album = album, pic = pic)
                    try {
                        historyDao.insert(entity)
                        count++
                    } catch (_: Exception) { }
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
            val response = client.newCall(request).execute()
            val json = response.body?.string() ?: return@withContext ApiResult.Success(emptyList())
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
            val response = client.newCall(request).execute()
            val json = response.body?.string() ?: return@withContext ApiResult.Success(emptyList())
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
            val response = client.newCall(request).execute()
            if (!response.isSuccessful) return@withContext null
            // ponytail: douyin play API 302→CDN，OkHttp 自动跟随重定向
            val finalUrl = response.request.url.toString()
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
}