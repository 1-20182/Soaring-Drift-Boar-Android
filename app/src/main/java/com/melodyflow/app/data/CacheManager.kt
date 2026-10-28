package com.melodyflow.app.data

import android.content.Context
import android.media.MediaMetadataRetriever
import android.os.Build
import android.os.Environment
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.melodyflow.app.db.CacheDao
import com.melodyflow.app.db.CacheEntity
import com.melodyflow.app.db.MusicDatabase
import com.melodyflow.app.model.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

class CacheManager private constructor(context: Context) {

    // ponytail: 受管 scope 替代 GlobalScope——SupervisorJob 保证子协程异常不扩散，进程退出自然清理
    private val cacheScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val cacheDao: CacheDao = MusicDatabase.getInstance(context).cacheDao()
    /**
     * 缓存根目录：**应用私有外部目录**（Android/data/<pkg>/files/悠音流）。
     *
     * 2026-10-28：原先写在 /sdcard/悠音流（公共存储），导致两个实际问题：
     *  ① 封面 jpg 被系统媒体扫描收录 → 用户相册里混进几百张专辑图；
     *  ② 用户能在相册/文件管理器里删掉它们 → 封面缓存失效、界面变成空图。
     * 换到私有目录后：不进相册、不可被外部误删、卸载随应用一起清理。
     */
    private val externalBaseDir = File(
        context.getExternalFilesDir(null) ?: context.filesDir,
        "悠音流"
    )
    private val cacheDir = File(externalBaseDir, "cache/music")
    private val picCacheDir = File(externalBaseDir, "cache/pic")
    private val lrcCacheDir = File(externalBaseDir, "cache/lrc")
    // ponytail: 缓存元数据备份统一放 悠音流/cache/backup，不落到系统 Downloads
    private val cacheBackupDir = File(externalBaseDir, "cache/backup")
    private val appContext = context.applicationContext

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .followRedirects(false)  // 禁用自动重定向跟随，手动处理
        .build()

    companion object {
        @Volatile
        private var INSTANCE: CacheManager? = null

        fun getInstance(context: Context): CacheManager {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: CacheManager(context.applicationContext).also { INSTANCE = it }
            }
        }
    }

    init {
        // J6: mkdirs 从主线程移入 IO scope——外置存储目录创建是磁盘 IO，
        // 原实现阻塞 Application 启动主线程（getInstance 在首帧热路径上被调用）。
        // 目录不创建成功的窗口内不会有任何读写操作依赖它（migrateDirectory 也会自建目录）。
        cacheScope.launch {
            cacheDir.mkdirs()
            picCacheDir.mkdirs()
            lrcCacheDir.mkdirs()
        }

        // Check if migration from internal cache is needed
        val prefs = appContext.getSharedPreferences("melodyflow_cache", 0)
        if (!prefs.getBoolean("migrated_to_external", false)) {
            cacheScope.launch {
                try {
                    migrateFromInternalCache()
                    prefs.edit().putBoolean("migrated_to_external", true).apply()
                } catch (e: Exception) {
                    // Migration failed, continue with external dir anyway
                    android.util.Log.e("CacheManager", "Migration from internal cache failed", e)
                }
            }
        }
    }

    // ============================================================
    // Storage permission & migration
    // ============================================================

    /**
     * Check if the app has storage permission to write to external public directory.
     * On Android R+ (API 30+), MANAGE_EXTERNAL_STORAGE is required.
     * On older versions, READ/WRITE_EXTERNAL_STORAGE is sufficient.
     */
    fun hasStoragePermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            // ponytail: CQ-3——旧版本也需 WRITE_EXTERNAL_STORAGE，原来是无条件 true（失真）
            android.Manifest.permission.WRITE_EXTERNAL_STORAGE.let {
                appContext.checkSelfPermission(it) == android.content.pm.PackageManager.PERMISSION_GRANTED
            }
        }
    }

    /**
     * ponytail: CQ-1/3 存储闸门——写盘前「权限校验 + 同步 mkdirs()」，失败可观测。
     * 原来 mkdirs 在异步 init 且未判返回值，无权限或目录建不出时静默失败 → 收藏即缓存 ENOENT。
     */
    private fun ensureWritable(dir: File): Boolean {
        if (!hasStoragePermission()) {
            android.util.Log.e("CacheManager", "Storage permission not granted, cannot write ${dir.absolutePath}")
            return false
        }
        if (!dir.exists() && !dir.mkdirs()) {
            android.util.Log.e("CacheManager", "Failed to create dir ${dir.absolutePath}, cache will ENOENT")
            return false
        }
        return true
    }

    /**
     * Migrate cache files from old internal storage to external public directory.
     * Moves music, picture, and lyrics files, then updates DB records with new paths.
     * Returns true if any files were migrated.
     */
    suspend fun migrateFromInternalCache(): Boolean {
        val oldMusicDir = File(appContext.cacheDir, "music_cache")
        val oldPicDir = File(appContext.cacheDir, "pic_cache")
        val oldLrcDir = File(appContext.cacheDir, "lrc_cache")

        var migrated = false

        // Migrate music files
        migrated = migrateDirectory(oldMusicDir, cacheDir) || migrated

        // Migrate picture files
        migrated = migrateDirectory(oldPicDir, picCacheDir) || migrated

        // Migrate lyrics files
        migrated = migrateDirectory(oldLrcDir, lrcCacheDir) || migrated

        // Update DB records with new file paths
        if (migrated) {
            updateDbPathsAfterMigration()
        }

        return migrated
    }

    /**
     * Migrate files from an old directory to a new directory.
     * Moves each file individually; skips if target already exists.
     * Deletes the old directory if it becomes empty.
     */
    private fun migrateDirectory(oldDir: File, newDir: File): Boolean {
        if (!oldDir.exists()) return false

        var migrated = false
        newDir.mkdirs()

        oldDir.listFiles()?.forEach { file ->
            val target = File(newDir, file.name)
            if (!target.exists()) {
                try {
                    file.copyTo(target, overwrite = false)
                    if (target.exists()) {
                        file.delete()
                        migrated = true
                    }
                } catch (e: Exception) {
                    android.util.Log.w("CacheManager", "Failed to migrate ${file.name}", e)
                }
            } else {
                // Target already exists, just delete the old file
                file.delete()
                migrated = true
            }
        }

        // Delete old directory if empty
        if (oldDir.listFiles()?.isEmpty() != false) {
            oldDir.delete()
        }

        return migrated
    }

    /**
     * Update database records to point to the new external storage paths
     * after migration from internal cache.
     */
    private suspend fun updateDbPathsAfterMigration() {
        try {
            val allCaches = cacheDao.getAllOnce()
            for (cache in allCaches) {
                var updated = false
                var newFilePath = cache.filePath
                var newPic = cache.pic
                var newLrc = cache.lrc

                // Update music file path
                if (cache.filePath.contains("music_cache")) {
                    val fileName = File(cache.filePath).name
                    newFilePath = File(cacheDir, fileName).absolutePath
                    updated = true
                }

                // Update picture path
                if (cache.pic.contains("pic_cache")) {
                    val fileName = File(cache.pic).name
                    newPic = File(picCacheDir, fileName).absolutePath
                    updated = true
                }

                // Update lyrics path
                if (cache.lrc.contains("lrc_cache")) {
                    val fileName = File(cache.lrc).name
                    newLrc = File(lrcCacheDir, fileName).absolutePath
                    updated = true
                }

                if (updated) {
                    cacheDao.insert(
                        cache.copy(
                            filePath = newFilePath,
                            pic = newPic,
                            lrc = newLrc
                        )
                    )
                }
            }
        } catch (e: Exception) {
            android.util.Log.e("CacheManager", "Failed to update DB paths after migration", e)
        }
    }

    /**
     * Resolve a relative URL (e.g. "/meting/?type=pic&...") to a full HTTP URL
     * using the MusicRepository BASE_URL. Returns the original string if it's
     * already an absolute URL or blank.
     */
    private fun resolveRelativeUrl(url: String): String {
        if (url.isBlank()) return url
        return if (url.startsWith("http://") || url.startsWith("https://")) {
            url
        } else if (url.startsWith("/")) {
            com.melodyflow.app.data.MusicRepository.BASE_URL.trimEnd('/') + url
        } else {
            url
        }
    }

    /**
     * ponytail: V3.9 缓存文件名 = 可读的「曲目 - 歌手」（不再是平台 ID 数字），
     * 用户在文件管理器里一眼能认出是哪首歌。非法字符替换为下划线，超长截断；
     * 空名回退到平台 ID（保证始终有合法文件名）。
     */
    private fun safeBaseName(song: Song): String {
        val raw = "${song.name} - ${song.artist}".trim().replace(Regex("\\s+"), " ")
        val cleaned = raw.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim()
        return if (cleaned.isEmpty()) song.id else cleaned.take(120)
    }

    // ============================================================
    // Song cache
    // ============================================================

    fun getCachedSongs(): Flow<List<CacheEntity>> = cacheDao.getAll()

    suspend fun getCacheEntity(songId: String): CacheEntity? {
        return withContext(Dispatchers.IO) {
            cacheDao.getBySongId(songId)
        }
    }

    suspend fun isCached(songId: String): Boolean {
        return withContext(Dispatchers.IO) {
            cacheDao.getBySongId(songId) != null
        }
    }

    suspend fun getCachePath(songId: String): String? {
        return withContext(Dispatchers.IO) {
            cacheDao.getBySongId(songId)?.filePath
        }
    }

    suspend fun cacheSong(song: Song, progressCallback: ((Int) -> Unit)? = null): Boolean {
        return withContext(Dispatchers.IO) {
            try {
                // Check if already cached
                val existingCache = cacheDao.getBySongId(song.id)
                // ponytail: 数据库有记录但文件不存在——清除记录重新缓存（防止删文件后"already cached"误判）
                if (existingCache != null && !File(existingCache.filePath).exists()) {
                    cacheDao.deleteBySongId(song.id)
                }
                if (existingCache != null && File(existingCache.filePath).exists()) {
                    android.util.Log.i("CacheManager", "Song ${song.id} already cached")
                    return@withContext true
                }

                // ponytail: 本地/URI 路径不缓存——不存在网络下载，直接跳过
                if (song.url != null && !song.url.startsWith("http", ignoreCase = true)) {
                    android.util.Log.i("CacheManager", "Song ${song.id} has local path, skipping cache")
                    return@withContext false
                }

                // If URL is null, try to resolve it via MusicRepository
                var url = song.url
                if (url.isNullOrBlank()) {
                    android.util.Log.i("CacheManager", "Song ${song.id} has no URL, trying to resolve via API")
                    try {
                        val repository = MusicRepository.getInstance(appContext)
                        url = repository.getSongUrl(song.id, mid = song.mid)
                        if (url.isNullOrBlank()) {
                            android.util.Log.w("CacheManager", "Could not resolve URL for song ${song.id}, skipping")
                            return@withContext false
                        }
                        android.util.Log.i("CacheManager", "Resolved URL for song ${song.id}: ${url.substringBefore('?')}")
                    } catch (e: Exception) {
                        android.util.Log.w("CacheManager", "Failed to resolve URL for song ${song.id}: ${e.message}")
                        return@withContext false
                    }
                }
                android.util.Log.i("CacheManager", "Starting download for ${song.name} (ID: ${song.id})")
                android.util.Log.i("CacheManager", "URL: ${url.substringBefore('?')}")

                // ponytail: CQ-1——写盘前走存储闸门：权限 + 同步建目录，缺任一即明确失败返回，避免 ENOENT
                if (!ensureWritable(cacheDir)) {
                    android.util.Log.e("CacheManager", "Cache dir not writable, cannot cache ${song.id}")
                    return@withContext false
                }

                val request = Request.Builder().url(url)
                    .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
                    .header("Referer", "https://music.163.com/")
                    .header("Accept", "*/*")
                    .build()
                val response = client.newCall(request).execute()

                android.util.Log.i("CacheManager", "Response code: ${response.code}")
                android.util.Log.i("CacheManager", "Response headers: ${response.headers}")
                
                // Check if response is a redirect
                if (response.code == 302 || response.code == 301) {
                    val location = response.header("Location")
                    android.util.Log.i("CacheManager", "Redirect to: ${location?.substringBefore('?')}")
                    if (location != null) {
                        // Follow the redirect manually to get the actual URL
                        val redirectRequest = Request.Builder().url(location)
                            .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
                            .header("Accept", "*/*")
                            .build()
                        val redirectResponse = client.newCall(redirectRequest).execute()
                        android.util.Log.i("CacheManager", "Redirect response code: ${redirectResponse.code}")
                        
                        if (!redirectResponse.isSuccessful || redirectResponse.body == null) {
                            android.util.Log.e("CacheManager", "Redirect request failed: ${redirectResponse.code}")
                            redirectResponse.close()
                            return@withContext false
                        }
                        
                        // CQ-7: 原始 response 已不再需要，关闭后再移交 redirectResponse 给 downloadToFile（其 finally 关闭）
                        response.close()
                        return@withContext downloadToFile(redirectResponse, song, progressCallback)
                    }
                }

                if (!response.isSuccessful || response.body == null) {
                    android.util.Log.e("CacheManager", "Request failed: ${response.code}")
                    response.close()
                    return@withContext false
                }
                
                // Check content type
                val contentType = response.header("Content-Type") ?: ""
                android.util.Log.i("CacheManager", "Content-Type: $contentType")
                
                // If content is JSON, it means the URL is not a direct audio URL
                if (contentType.contains("application/json") || contentType.contains("text/")) {
                    android.util.Log.e("CacheManager", "Received JSON/text instead of audio data")
                    // Try to parse the URL from the response
                    val bodyText = response.body?.string() ?: ""
                    android.util.Log.i("CacheManager", "Response body: ${bodyText.take(200)}")
                    response.close()   // CQ-7: JSON/text 非音频，读完后关闭释放
                    return@withContext false
                }

                return@withContext downloadToFile(response, song, progressCallback)
            } catch (e: Exception) {
                android.util.Log.e("CacheManager", "Download failed for ${song.id}", e)
                false
            }
        }
    }
    
    private suspend fun downloadToFile(
        response: okhttp3.Response,
        song: Song,
        progressCallback: ((Int) -> Unit)? = null
    ): Boolean {
        return withContext(Dispatchers.IO) {
            try {
                val body = response.body ?: return@withContext false
                val contentLength = body.contentLength()
                android.util.Log.i("CacheManager", "Content length: $contentLength bytes")

                // ponytail: 文件名用可读的「曲目 - 歌手」；同名不同歌（碰撞）追加平台 ID 防覆盖
                val base = safeBaseName(song)
                var outputFile = File(cacheDir, "$base.mp3")
                if (outputFile.exists()) {
                    outputFile = File(cacheDir, "$base (${song.id}).mp3")
                }
                val buffer = ByteArray(8192)
                var bytesRead: Int
                var totalRead: Long = 0

                FileOutputStream(outputFile).use { outputStream ->
                    body.source().use { source ->
                        while (source.read(buffer).also { bytesRead = it } != -1) {
                            outputStream.write(buffer, 0, bytesRead)
                            totalRead += bytesRead
                            if (contentLength > 0) {
                                val progress = ((totalRead * 100) / contentLength).toInt()
                                progressCallback?.invoke(progress)
                            }
                        }
                    }
                }

                android.util.Log.i("CacheManager", "Downloaded ${outputFile.length()} bytes to ${outputFile.absolutePath}")

                // ponytail: 校验下载文件的音频时长——Meting 对 VIP 歌只返回约 30 秒试播片段，
                // <90s 视为试播拒绝入库，避免离线播放时拿到残曲。
                val trialDurationMs = try {
                    val retriever = MediaMetadataRetriever()
                    retriever.setDataSource(outputFile.absolutePath)
                    val d = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                    retriever.release()
                    d
                } catch (e: Exception) { 0L }
                // ponytail: 已知真实 <90s 的合法短曲（duration 1..150s）放行，否则收藏短曲会陷入
                // 下载→判残→删→再自动下载 的死循环；时长未知（<=0）保守按残片处理。
                if (trialDurationMs in 1..89_999 && (song.duration >= 150_000L || song.duration <= 0L)) {
                    android.util.Log.w("CacheManager", "Downloaded file for ${song.id} is only ${trialDurationMs}ms (trial clip), rejecting cache entry")
                    outputFile.delete()
                    return@withContext false
                }

                // Cache picture if available
                val picPath = if (song.pic.isNotBlank() && song.pic.startsWith("http")) {
                    try {
                        cachePicture(song, song.pic)
                    } catch (e: Exception) {
                        ""
                    }
                } else {
                    ""
                }

                // Cache lyrics if available
                val lrcPath = if (!song.lrc.isNullOrBlank() && song.lrc.startsWith("http")) {
                    try {
                        cacheLyrics(song, song.lrc)
                    } catch (e: Exception) {
                        ""
                    }
                } else {
                    ""
                }

                cacheDao.insert(
                    CacheEntity(
                        songId = song.id,
                        songName = song.name,
                        artist = song.artist,
                        album = song.album,
                        pic = picPath,
                        lrc = lrcPath,
                        filePath = outputFile.absolutePath,
                        fileSize = outputFile.length()
                    )
                )
                android.util.Log.i("CacheManager", "Cache entry created for ${song.id}")

                // Enforce cache limit after adding new cache entry
                enforceCacheLimit()

                true
            } catch (e: Exception) {
                android.util.Log.e("CacheManager", "Failed to save file for ${song.id}", e)
                false
            } finally {
                // CQ-7: 读完整后关闭 Response 释放连接（redirect 分支的 redirectResponse 也走这里）
                response.close()
            }
        }
    }

    /**
     * Execute a request and follow 3xx redirects manually (client has followRedirects=false).
     * Returns the final response, or null if the request fails or redirect chain exceeds 5 hops.
     */
    private fun executeFollowingRedirects(url: String): okhttp3.Response? {
        var currentUrl = url
        var hops = 0
        while (hops < 5) {
            val request = Request.Builder().url(currentUrl)
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36")
                .header("Accept", "*/*")
                .build()
            val response = client.newCall(request).execute()
            if (response.code == 301 || response.code == 302 || response.code == 307 || response.code == 308) {
                val location = response.header("Location")
                response.close()
                if (location.isNullOrBlank()) return null
                currentUrl = if (location.startsWith("http://") || location.startsWith("https://")) {
                    location
                } else {
                    // Resolve relative redirect Location against the current URL
                    val base = currentUrl.substringBefore("://") + "://" +
                        currentUrl.substringAfter("://").substringBefore("/")
                    if (location.startsWith("/")) base + location else "$base/$location"
                }
                hops++
                continue
            }
            return response
        }
        return null
    }

    private suspend fun cachePicture(song: Song, picUrl: String): String {
        return withContext(Dispatchers.IO) {
            try {
                val response = executeFollowingRedirects(picUrl) ?: return@withContext ""
                if (!response.isSuccessful || response.body == null) {
                    response.close()
                    return@withContext ""
                }

                val outputFile = File(picCacheDir, "${safeBaseName(song)}.jpg")
                val outputStream = FileOutputStream(outputFile)
                response.body?.byteStream()?.use { input ->
                    outputStream.use { output ->
                        input.copyTo(output)
                    }
                }
                outputFile.absolutePath
            } catch (e: Exception) {
                android.util.Log.e("CacheManager", "cache picture failed", e)
                ""
            }
        }
    }

    private suspend fun cacheLyrics(song: Song, lrcUrl: String): String {
        return withContext(Dispatchers.IO) {
            try {
                val response = executeFollowingRedirects(lrcUrl) ?: return@withContext ""
                if (!response.isSuccessful || response.body == null) {
                    response.close()
                    return@withContext ""
                }

                val outputFile = File(lrcCacheDir, "${safeBaseName(song)}.lrc")
                val outputStream = FileOutputStream(outputFile)
                response.body?.byteStream()?.use { input ->
                    outputStream.use { output ->
                        input.copyTo(output)
                    }
                }
                outputFile.absolutePath
            } catch (e: Exception) {
                android.util.Log.e("CacheManager", "cache lyrics failed", e)
                ""
            }
        }
    }

    suspend fun removeCache(songId: String) {
        withContext(Dispatchers.IO) {
            val cache = cacheDao.getBySongId(songId)
            cache?.let {
                // Delete audio file
                val audioFile = File(it.filePath)
                if (audioFile.exists()) {
                    audioFile.delete()
                }
                // Delete picture file
                if (it.pic.isNotBlank()) {
                    val picFile = File(it.pic)
                    if (picFile.exists()) {
                        picFile.delete()
                    }
                }
                // Delete lyrics file
                if (it.lrc.isNotBlank()) {
                    val lrcFile = File(it.lrc)
                    if (lrcFile.exists()) {
                        lrcFile.delete()
                    }
                }
                cacheDao.deleteBySongId(songId)
            }
        }
    }

    /**
     * Clear all cached songs using parallel file deletion.
     */
    suspend fun clearAllCache() {
        withContext(Dispatchers.IO) {
            try {
                val allCachesList = cacheDao.getAll().first()
                coroutineScope {
                    allCachesList.map { cache ->
                        async {
                            // Delete audio file
                            val audioFile = File(cache.filePath)
                            if (audioFile.exists()) {
                                audioFile.delete()
                            }
                            // Delete picture file
                            if (cache.pic.isNotBlank()) {
                                val picFile = File(cache.pic)
                                if (picFile.exists()) {
                                    picFile.delete()
                                }
                            }
                            // Delete lyrics file
                            if (cache.lrc.isNotBlank()) {
                                val lrcFile = File(cache.lrc)
                                if (lrcFile.exists()) {
                                    lrcFile.delete()
                                }
                            }
                        }
                    }.awaitAll()
                }
                cacheDao.clearAll()
                // ponytail: 兜底删除无 DB 记录的孤儿文件——getCacheStats 是目录遍历,
                // 若不删孤儿,清理后统计仍非 0,与"已清空"口径不一致。
                listOf(cacheDir, picCacheDir, lrcCacheDir).forEach { dir ->
                    dir.listFiles()?.forEach { it.delete() }
                }
            } catch (e: Exception) {
                android.util.Log.e("CacheManager", "clear all cache failed", e)
            }
        }
    }

    /**
     * ponytail: 仅清除音乐音频缓存（cache/music 目录下歌曲音频）并清空缓存记录。
     * 用于存储管理页「音乐缓存」单独清理——原 clearAllCache 一键连封面/歌词一起删，用户误删音乐。
     */
    suspend fun clearMusicOnly() {
        withContext(Dispatchers.IO) {
            try {
                cacheDao.clearAll()
                cacheDir.listFiles()?.forEach { it.delete() }
            } catch (e: Exception) {
                android.util.Log.e("CacheManager", "clear music cache failed", e)
            }
        }
    }

    /**
     * ponytail: 仅清除封面图片缓存（cache/pic 目录封面 + Glide 磁盘缓存），不影响音乐与歌词。
     */
    suspend fun clearPicOnly() {
        withContext(Dispatchers.IO) {
            try {
                picCacheDir.listFiles()?.forEach { it.delete() }
                try {
                    com.bumptech.glide.Glide.get(appContext).clearDiskCache()
                } catch (_: Exception) {}
            } catch (e: Exception) {
                android.util.Log.e("CacheManager", "clear pic cache failed", e)
            }
        }
    }

    /**
     * ponytail: 仅清除歌词缓存（cache/lrc 目录歌词），不影响音乐与封面。
     */
    suspend fun clearLrcOnly() {
        withContext(Dispatchers.IO) {
            try {
                lrcCacheDir.listFiles()?.forEach { it.delete() }
            } catch (e: Exception) {
                android.util.Log.e("CacheManager", "clear lrc cache failed", e)
            }
        }
    }

    /** ponytail: 缓存占用统计结果（音乐/封面/歌词字节数） */
    data class CacheStats(
        val musicBytes: Long,
        val picBytes: Long,
        val lrcBytes: Long
    ) {
        val totalBytes: Long get() = musicBytes + picBytes + lrcBytes
    }

    /** ponytail: 统计三类缓存目录总大小（非 Flow，一次性），供存储管理页展示 */
    suspend fun getCacheStats(): CacheStats = withContext(Dispatchers.IO) {
        fun dirSize(dir: File): Long = try {
            if (!dir.exists()) 0L
            else dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        } catch (e: Exception) {
            android.util.Log.w("CacheManager", "dirSize failed for $dir: ${e.message}")
            0L
        }
        CacheStats(
            musicBytes = dirSize(cacheDir),
            // ponytail: 图片占用 = 缓存封面 + Glide 磁盘缓存（image_manager_disk_cache），
            // 与设置页「图片缓存」口径一致，避免同一入口两处数字不一致（91MB vs 0）
            picBytes = dirSize(picCacheDir) + dirSize(File(appContext.cacheDir, "image_manager_disk_cache")),
            lrcBytes = dirSize(lrcCacheDir)
        )
    }

    /**
     * Parallel cleanup of orphaned files: removes files from disk that no longer have DB entries,
     * and removes DB entries whose files no longer exist.
     */
    suspend fun parallelCleanup() {
        withContext(Dispatchers.IO) {
            try {
                val allCachesList = cacheDao.getAll().first()
                coroutineScope {
                    // Remove music_cache files whose DB entry is gone。
                    // ponytail: V3.9 文件名已改为「曲目 - 歌手」，不再等于 songId，
                    // 故用 DB 里真实的 filePath 集合判定孤儿，避免误删全部缓存。
                    val musicPaths = allCachesList.mapNotNull { it.filePath }.toSet()
                    val filesOnDisk = cacheDir.listFiles() ?: emptyArray()
                    filesOnDisk.filter { file ->
                        file.absolutePath !in musicPaths
                    }.map { file ->
                        async { file.delete() }
                    }.awaitAll()

                    // Remove pic_cache orphaned files (no DB entry references them via pic field)
                    val dbPicPaths = allCachesList.map { it.pic }.filter { it.isNotBlank() }.toSet()
                    val picFilesOnDisk = picCacheDir.listFiles() ?: emptyArray()
                    picFilesOnDisk.filter { file ->
                        file.absolutePath !in dbPicPaths
                    }.map { file ->
                        async { file.delete() }
                    }.awaitAll()

                    // Remove lrc_cache orphaned files (no DB entry references them via lrc field)
                    val dbLrcPaths = allCachesList.map { it.lrc }.filter { it.isNotBlank() }.toSet()
                    val lrcFilesOnDisk = lrcCacheDir.listFiles() ?: emptyArray()
                    lrcFilesOnDisk.filter { file ->
                        file.absolutePath !in dbLrcPaths
                    }.map { file ->
                        async { file.delete() }
                    }.awaitAll()

                    // Remove DB entries whose file is gone
                    allCachesList.filter { cache ->
                        !File(cache.filePath).exists()
                    }.map { cache ->
                        async { cacheDao.deleteBySongId(cache.songId) }
                    }.awaitAll()
                }
            } catch (e: Exception) {
                android.util.Log.e("CacheManager", "parallel cleanup failed", e)
            }
        }
    }

    suspend fun getCacheCount(): Int {
        return withContext(Dispatchers.IO) {
            cacheDao.getCount()
        }
    }

    suspend fun getCacheSize(): Long {
        return withContext(Dispatchers.IO) {
            cacheDao.getTotalSize()
        }
    }

    /**
     * Count songs that need info completion.
     */
    suspend fun countNeedsCompletion(): Int {
        return withContext(Dispatchers.IO) {
            cacheDao.countNeedsCompletion()
        }
    }

    // ============================================================
    // Intelligent cache capacity management
    // ============================================================

    /**
     * Enforce cache size limit by evicting oldest non-favorite caches first.
     * Reads the cache limit from shared preferences (default 500 MB).
     * Favorite songs are protected from eviction.
     */
    suspend fun enforceCacheLimit() {
        withContext(Dispatchers.IO) {
            try {
                val limitMb = appContext.getSharedPreferences("melodyflow_settings", 0)
                    .getInt("cache_limit_mb", 500)
                val limitBytes = limitMb * 1024L * 1024L

                val totalSize = cacheDao.getTotalSize()
                if (totalSize <= limitBytes) return@withContext

                // Get all favorite song IDs to protect them from eviction
                val favoriteIds = MusicDatabase.getInstance(appContext)
                    .favoriteDao().getAllFavoriteIds()

                // Get non-favorite caches sorted by cachedAt (oldest first)
                val nonFavoriteCaches = cacheDao.getNonFavoriteCachesOldestFirst(favoriteIds)

                var freedBytes = 0L
                val needToFree = totalSize - limitBytes

                for (cache in nonFavoriteCaches) {
                    if (freedBytes >= needToFree) break
                    freedBytes += cache.fileSize
                    removeCache(cache.songId)
                    android.util.Log.i("CacheManager", "Evicted cache for ${cache.songId} (${cache.fileSize} bytes) to enforce limit")
                }

                if (freedBytes < needToFree && nonFavoriteCaches.isEmpty()) {
                    // All caches are favorites but still over limit; evict oldest favorites as last resort
                    val allCaches = cacheDao.getAllOnce().sortedBy { it.cachedAt }
                    for (cache in allCaches) {
                        if (freedBytes >= needToFree) break
                        freedBytes += cache.fileSize
                        removeCache(cache.songId)
                        android.util.Log.i("CacheManager", "Evicted favorite cache for ${cache.songId} as last resort")
                    }
                }
            } catch (e: Exception) {
                android.util.Log.e("CacheManager", "Failed to enforce cache limit", e)
            }
        }
    }

    // ============================================================
    // Cache metadata consistency check
    // ============================================================

    /**
     * Verify cache consistency between database records and disk files.
     * 1. Removes DB records whose files no longer exist on disk (ghost entries).
     * 2. Removes orphaned files on disk that have no corresponding DB record.
     */
    suspend fun verifyCacheConsistency() {
        withContext(Dispatchers.IO) {
            try {
                // 1. Find DB records without files (ghost entries)
                val allCaches = cacheDao.getAllOnce()
                for (cache in allCaches) {
                    val musicFile = File(cache.filePath)
                    if (!musicFile.exists()) {
                        cacheDao.deleteBySongId(cache.songId)
                        android.util.Log.i("CacheManager", "Removed ghost DB entry for ${cache.songId}")
                    }
                }

                // 2. Find orphaned files in music, pic, lrc directories
                // Re-fetch after ghost entry cleanup to get accurate path set
                val remainingCaches = cacheDao.getAllOnce()
                val allCachedPaths = remainingCaches.flatMap { cache ->
                    listOfNotNull(
                        cache.filePath,
                        cache.pic.ifBlank { null },
                        cache.lrc.ifBlank { null }
                    )
                }.toSet()

                for (dir in listOf(cacheDir, picCacheDir, lrcCacheDir)) {
                    dir.listFiles()?.forEach { file ->
                        if (file.absolutePath !in allCachedPaths) {
                            file.delete()
                            android.util.Log.i("CacheManager", "Removed orphaned file: ${file.absolutePath}")
                        }
                    }
                }
            } catch (e: Exception) {
                android.util.Log.e("CacheManager", "Failed to verify cache consistency", e)
            }
        }
    }

    /**
     * Scan disk for cached files and restore them to database.
     * This is useful after database migration when cache records are lost,
     * or after app reinstall when external storage still contains cached files.
     */
    suspend fun restoreCachedFilesFromDisk(): Int {
        return withContext(Dispatchers.IO) {
            try {
                var restoredCount = 0
                
                // Scan music cache directory
                val musicFiles = cacheDir.listFiles()?.filter { 
                    it.extension == "mp3" && it.length() > 0 
                } ?: emptyList()
                
                for (file in musicFiles) {
                    val songId = file.nameWithoutExtension
                    
                    // Check if already in database
                    if (cacheDao.getBySongId(songId) != null) continue
                    
                    // Find corresponding picture file
                    val picFile = File(picCacheDir, "${songId}.jpg")
                    val picPath = if (picFile.exists()) picFile.absolutePath else ""
                    
                    // Find corresponding lyrics file
                    val lrcFile = File(lrcCacheDir, "${songId}.lrc")
                    val lrcPath = if (lrcFile.exists()) lrcFile.absolutePath else ""
                    
                    // Check if songId looks like a valid Netease ID (all digits)
                    val isValidNeteaseId = songId.matches(Regex("\\d+"))
                    
                    // Create cache entity
                    // If it's a valid Netease ID and no local info, mark as needing completion
                    // If it's not a valid ID, mark as completed to avoid failed API calls
                    cacheDao.insert(
                        CacheEntity(
                            songId = songId,
                            songName = "未知歌曲",
                            artist = "未知艺术家",
                            album = "",
                            pic = picPath,
                            lrc = lrcPath,
                            filePath = file.absolutePath,
                            fileSize = file.length(),
                            infoCompleted = !isValidNeteaseId  // Non-Netease IDs skip API
                        )
                    )
                    restoredCount++
                }
                
                restoredCount
            } catch (e: Exception) {
                android.util.Log.e("CacheManager", "restore cached files from disk failed", e)
                0
            }
        }
    }

    /**
     * Complete missing cache info (song name, artist, cover, lyrics) for cached songs.
     * Uses Meting API to fetch song details.
     * Only processes songs where infoCompleted is false to avoid duplicate API calls.
     */
    suspend fun completeMissingCacheInfo(progressCallback: ((current: Int, total: Int) -> Unit)? = null): Int {
        return withContext(Dispatchers.IO) {
            try {
                val repository = MusicRepository.getInstance(appContext)
                val allCaches = cacheDao.getAll().first()
                
                // Filter caches that need completion (infoCompleted is false OR name is unknown)
                val needsCompletion = allCaches.filter { 
                    !it.infoCompleted || it.songName == "未知歌曲" || it.artist == "未知艺术家" || it.pic.isBlank()
                }
                
                var completedCount = 0
                val total = needsCompletion.size
                
                for ((index, cache) in needsCompletion.withIndex()) {
                    // Report progress
                    progressCallback?.invoke(index + 1, total)
                    
                    try {
                        // Fetch song details from API
                        val songDetail = repository.getSongDetailById(cache.songId)
                        
                        if (songDetail != null && songDetail.name.isNotBlank()) {
                            android.util.Log.i("CacheManager", "Got song detail: ${songDetail.name} by ${songDetail.artist}, pic: ${songDetail.pic}")
                            
                            // Determine new values
                            val newSongName = songDetail.name
                            val newArtist = songDetail.artist.ifBlank { "未知艺术家" }
                            val newAlbum = songDetail.album.ifBlank { cache.album }
                            
                            // Determine cover URL to use (resolve relative URLs from API)
                            var coverUrl = resolveRelativeUrl(songDetail.pic)

                            // Cache cover if missing
                            var newPicPath = cache.pic
                            if (newPicPath.isBlank() && coverUrl.isNotBlank()) {
                                android.util.Log.i("CacheManager", "Caching cover for ${cache.songId}: $coverUrl")
                                // V3.9: 用 CacheEntity 构造 Song 以复用「曲目 - 歌手」命名
                                val cacheSong = com.melodyflow.app.model.Song(
                                    id = cache.songId, name = cache.songName, artist = cache.artist,
                                    album = cache.album, pic = "", url = null, lrc = "", source = "netease"
                                )
                                newPicPath = cachePicture(cacheSong, coverUrl)
                                if (newPicPath.isBlank()) {
                                    android.util.Log.e("CacheManager", "Failed to cache cover for ${cache.songId}")
                                }
                            }

                            // Cache lyrics if missing (resolve relative URLs from API)
                            var newLrcPath = cache.lrc
                            if (newLrcPath.isBlank() && !songDetail.lrc.isNullOrBlank()) {
                                val lrcUrl = resolveRelativeUrl(songDetail.lrc)
                                val cacheSong = com.melodyflow.app.model.Song(
                                    id = cache.songId, name = cache.songName, artist = cache.artist,
                                    album = cache.album, pic = "", url = null, lrc = "", source = "netease"
                                )
                                newLrcPath = cacheLyrics(cacheSong, lrcUrl)
                            }
                            
                            // Update cache entry with infoCompleted = true
                            val updatedCache = cache.copy(
                                songName = newSongName,
                                artist = newArtist,
                                album = newAlbum,
                                pic = newPicPath,
                                lrc = newLrcPath,
                                infoCompleted = true
                            )
                            cacheDao.insert(updatedCache)
                            completedCount++
                            
                            android.util.Log.i("CacheManager", "Completed info for ${cache.songId}: $newSongName by $newArtist")
                        } else {
                            android.util.Log.w("CacheManager", "Could not fetch details for song: ${cache.songId}")
                        }
                    } catch (e: Exception) {
                        android.util.Log.e("CacheManager", "complete cache info failed for ${cache.songId}", e)
                    }
                    
                    // Small delay to avoid overwhelming the API
                    kotlinx.coroutines.delay(100)
                }
                
                completedCount
            } catch (e: Exception) {
                android.util.Log.e("CacheManager", "complete missing cache info failed", e)
                0
            }
        }
    }

    /**
     * Backup cache metadata to a JSON file (without audio files).
     * Returns the file path on success, null on failure.
     */
    suspend fun backupCacheMetadata(): String? {
        return withContext(Dispatchers.IO) {
            try {
                val allCaches = cacheDao.getAll().first()
                
                // Create backup data (without filePath for security)
                val backupData = allCaches.map { cache ->
                    mapOf(
                        "songId" to cache.songId,
                        "songName" to cache.songName,
                        "artist" to cache.artist,
                        "album" to cache.album,
                        "pic" to cache.pic,
                        "lrc" to cache.lrc,
                        // ponytail: V3.9 仅存文件名（不含全路径，规避安全信息外泄），恢复时按此名定位音频
                        "fileName" to File(cache.filePath).name,
                        "fileSize" to cache.fileSize,
                        "cachedAt" to cache.cachedAt,
                        "infoCompleted" to cache.infoCompleted
                    )
                }
                
                val gson = Gson()
                val json = gson.toJson(backupData)
                
                // Save to 悠音流/cache/backup
                val dateFormat = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault())
                val fileName = "melodyflow_cache_backup_${dateFormat.format(Date())}.json"
                cacheBackupDir.mkdirs()
                val backupFile = File(cacheBackupDir, fileName)
                
                FileOutputStream(backupFile).use { fos ->
                    fos.write(json.toByteArray(Charsets.UTF_8))
                }
                
                android.util.Log.i("CacheManager", "Backup saved to: ${backupFile.absolutePath}")
                backupFile.absolutePath
            } catch (e: Exception) {
                android.util.Log.e("CacheManager", "backup cache metadata failed", e)
                null
            }
        }
    }

    /**
     * Restore cache metadata from a backup file.
     * If audio files are missing, they will be automatically re-downloaded.
     */
    suspend fun restoreFromBackup(backupFilePath: String): Int {
        return withContext(Dispatchers.IO) {
            try {
                val file = File(backupFilePath)
                if (!file.exists()) {
                    android.util.Log.e("CacheManager", "Backup file not found: $backupFilePath")
                    return@withContext 0
                }
                
                val json = file.readText()
                val gson = Gson()
                val type = object : TypeToken<List<Map<String, Any?>>>() {}.type
                val backupData: List<Map<String, Any?>> = gson.fromJson(json, type)
                
                var restoredCount = 0
                
                for (data in backupData) {
                    val songId = data["songId"] as? String ?: continue
                    val songName = data["songName"] as? String ?: "未知歌曲"
                    val artist = data["artist"] as? String ?: "未知艺术家"
                    val album = data["album"] as? String ?: ""
                    val pic = data["pic"] as? String ?: ""
                    val lrc = data["lrc"] as? String ?: ""
                    val fileSize = (data["fileSize"] as? Number)?.toLong() ?: 0L
                    val cachedAt = (data["cachedAt"] as? Number)?.toLong() ?: System.currentTimeMillis()
                    val infoCompleted = data["infoCompleted"] as? Boolean ?: false
                    // ponytail: V3.9 优先用备份里记录的「曲目 - 歌手」文件名，老备份无 fileName 时回退到平台 ID
                    val fileName = (data["fileName"] as? String)?.takeIf { it.isNotBlank() } ?: "$songId.mp3"

                    // Check if already in database
                    val existing = cacheDao.getBySongId(songId)
                    if (existing != null) {
                        android.util.Log.i("CacheManager", "Song $songId already exists in database")
                        restoredCount++
                        continue
                    }

                    // Check if audio file still exists
                    val audioFile = File(cacheDir, fileName)
                    if (audioFile.exists()) {
                        // Audio file exists, just restore metadata
                        cacheDao.insert(
                            CacheEntity(
                                songId = songId,
                                songName = songName,
                                artist = artist,
                                album = album,
                                pic = pic,
                                lrc = lrc,
                                filePath = audioFile.absolutePath,
                                fileSize = fileSize,
                                cachedAt = cachedAt,
                                infoCompleted = infoCompleted
                            )
                        )
                        restoredCount++
                        android.util.Log.i("CacheManager", "Restored from existing file: $songName by $artist")
                    } else {
                        // Audio file not found, try to re-download
                        android.util.Log.i("CacheManager", "Audio file not found for $songId, trying to re-download")
                        // url is left null intentionally; cacheSong() will resolve it via MusicRepository API
                        val song = com.melodyflow.app.model.Song(
                            id = songId,
                            name = songName,
                            artist = artist,
                            album = album,
                            pic = pic ?: "",
                            url = null,
                            lrc = lrc ?: "",
                            source = "netease"
                        )
                        if (cacheSong(song)) {
                            restoredCount++
                            android.util.Log.i("CacheManager", "Re-downloaded and restored: $songName by $artist")
                        } else {
                            android.util.Log.w("CacheManager", "Failed to re-download: $songName")
                        }
                    }
                }
                
                restoredCount
            } catch (e: Exception) {
                android.util.Log.e("CacheManager", "restore from backup failed", e)
                0
            }
        }
    }

    /**
     * Scan for backup files in 悠音流/cache/backup and restore all found backups.
     */
    suspend fun scanAndRestoreBackups(): Int {
        return withContext(Dispatchers.IO) {
            try {
                val backupFiles = cacheBackupDir.listFiles()?.filter { 
                    it.name.startsWith("melodyflow_cache_backup_") && it.name.endsWith(".json")
                } ?: emptyList()
                
                var totalRestored = 0
                
                for (file in backupFiles) {
                    val count = restoreFromBackup(file.absolutePath)
                    totalRestored += count
                }
                
                totalRestored
            } catch (e: Exception) {
                android.util.Log.e("CacheManager", "scan and restore backups failed", e)
                0
            }
        }
    }

    /**
     * Get list of available backup files.
     */
    fun getAvailableBackups(): List<String> {
        return try {
            cacheBackupDir.listFiles()?.filter { 
                it.name.startsWith("melodyflow_cache_backup_") && it.name.endsWith(".json")
            }?.sortedByDescending { it.lastModified() }?.map { it.absolutePath } ?: emptyList()
        } catch (e: Exception) {
            android.util.Log.e("CacheManager", "get available backups failed", e)
            emptyList()
        }
    }
}
