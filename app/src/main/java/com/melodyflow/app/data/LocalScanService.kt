package com.melodyflow.app.data

import android.content.ContentUris
import android.content.Context
import android.media.MediaMetadataRetriever
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.melodyflow.app.db.LocalSongDao
import com.melodyflow.app.db.LocalSongEntity
import com.melodyflow.app.db.MusicDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class LocalScanService private constructor(context: Context) {

    private val localSongDao: LocalSongDao = MusicDatabase.getInstance(context).localSongDao()
    private val appContext = context.applicationContext

    companion object {
        @Volatile
        private var INSTANCE: LocalScanService? = null

        fun getInstance(context: Context): LocalScanService {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: LocalScanService(context.applicationContext).also { INSTANCE = it }
            }
        }

        val SUPPORTED_EXTENSIONS = setOf("mp3", "flac", "wav", "aac", "ogg", "m4a", "wma", "opus")
    }

    /**
     * Get default scan directories
     */
    fun getDefaultScanDirectories(): List<File> {
        val dirs = mutableListOf<File>()

        // Standard Music directory
        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC)?.let { dirs.add(it) }

        // Downloads directory
        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)?.let { dirs.add(it) }

        // 悠音流根目录：缓存/下载等统一存放处，纳入默认扫描
        File(Environment.getExternalStorageDirectory(), "悠音流").let { dirs.add(it) }

        return dirs.filter { it.exists() && it.isDirectory }
    }

    /**
     * Get custom scan directories from SharedPreferences
     */
    fun getCustomScanDirectories(): List<File> {
        val prefs = appContext.getSharedPreferences("melodyflow_settings", 0)
        val paths = prefs.getStringSet("scan_directories", emptySet()) ?: emptySet()
        return paths.mapNotNull { path ->
            val file = File(path)
            if (file.exists() && file.isDirectory) file else null
        }
    }

    /**
     * Perform incremental scan - only scan files that are new or modified.
     * On Android 10+ (scoped storage) uses MediaStore; legacy File scan otherwise.
     */
    suspend fun incrementalScan(onProgress: ((Int, Int) -> Unit)? = null): Int {
        val n = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            scanViaMediaStore(incremental = true, onProgress)
        } else {
            legacyFileScan(incremental = true, onProgress)
        }
        scheduleBpmAnalysis()
        return n
    }

    /**
     * Perform full scan - rescan all regardless of modification time.
     */
    suspend fun fullScan(onProgress: ((Int, Int) -> Unit)? = null): Int {
        val n = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            scanViaMediaStore(incremental = false, onProgress)
        } else {
            legacyFileScan(incremental = false, onProgress)
        }
        scheduleBpmAnalysis()
        return n
    }

    /**
     * FEAT-B：扫描结束后后台补算新入库曲目的 BPM（每轮上限 20 首，解码失败标 -1 不重试）。
     * 挂到受管 appCoroutineScope，不阻塞扫描返回；运行中的分析器自身有 running 重入闸。
     */
    private fun scheduleBpmAnalysis() {
        (appContext as? com.melodyflow.app.MelodyFlowApp)?.appCoroutineScope()?.launch {
            runCatching { com.melodyflow.app.audio.BpmLibraryAnalyzer.analyzePending(appContext) }
                .onSuccess { if (it > 0) android.util.Log.i("LocalScanService", "BPM 分析完成 $it 首") }
        }
    }

    /**
     * ponytail: MediaStore 扫描（Android 10+/API 29+）。
     * scoped storage 下 READ_MEDIA_AUDIO 只暴露 content:// URI，File.listFiles() 拿不到任何文件，
     * 这是本地歌单为空、无法扫描的根因。content:// URI 可直接被 MediaPlayer.setDataSource(Context, Uri)
     * 播放（MusicService 已配套支持），filePath 因此存 URI 字符串。
     */
    private suspend fun scanViaMediaStore(incremental: Boolean, onProgress: ((Int, Int) -> Unit)?): Int =
        withContext(Dispatchers.IO) {
            val collection = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
            val projection = arrayOf(
                MediaStore.Audio.Media._ID,
                MediaStore.Audio.Media.TITLE,
                MediaStore.Audio.Media.DISPLAY_NAME,
                MediaStore.Audio.Media.ARTIST,
                MediaStore.Audio.Media.ALBUM,
                MediaStore.Audio.Media.DURATION,
                MediaStore.Audio.Media.SIZE,
                MediaStore.Audio.Media.DATE_MODIFIED,
                MediaStore.Audio.Media.IS_MUSIC
            )
            val selection = "${MediaStore.Audio.Media.IS_MUSIC} != 0"
            val rows = mutableListOf<LocalSongEntity>()
            val allPaths = mutableListOf<String>()
            appContext.contentResolver.query(collection, projection, selection, null, null)?.use { c ->
                val idCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val titleCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                val displayNameCol = c.getColumnIndex(MediaStore.Audio.Media.DISPLAY_NAME)
                val artistCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                val albumCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
                val durCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                val sizeCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)
                val dateCol = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_MODIFIED)
                while (c.moveToNext()) {
                    val uri = ContentUris.withAppendedId(collection, c.getLong(idCol)).toString()
                    allPaths.add(uri)
                    // ponytail: 部分文件无 TITLE 元数据（返回 null），此时退回 DISPLAY_NAME（文件名），
                    // 而非旧逻辑的 uri 数字 ID——那会让"乐库只有数字"（BUG-14）。
                    // 显示名也空时才用全文件路径取末段。
                    val title = c.getString(titleCol)
                        ?: displayNameCol.takeIf { it >= 0 }?.let { c.getString(it) }
                        ?: uri.substringAfterLast('/')
                    rows.add(
                        LocalSongEntity(
                            filePath = uri,
                            title = title,
                            artist = c.getString(artistCol) ?: "未知艺术家",
                            album = c.getString(albumCol) ?: "未知专辑",
                            duration = c.getLong(durCol),
                            fileSize = c.getLong(sizeCol),
                            lastModified = c.getLong(dateCol) * 1000L
                        )
                    )
                }
            }
            var scanned = 0
            for (row in rows) {
                if (incremental) {
                    val existing = localSongDao.getByPath(row.filePath)
                    if (existing != null && existing.lastModified == row.lastModified) continue
                }
                localSongDao.insert(row)
                scanned++
            }
            localSongDao.deleteNotInPaths(allPaths)
            scanned
        }

    /** 旧版文件扫描（Android 9 及以下，READ_EXTERNAL_STORAGE 下 File API 仍可用） */
    private suspend fun legacyFileScan(incremental: Boolean, onProgress: ((Int, Int) -> Unit)?): Int =
        withContext(Dispatchers.IO) {
            val directories = getDefaultScanDirectories() + getCustomScanDirectories()
            val audioFiles = findAudioFiles(directories)
            var scanned = 0

            for (file in audioFiles) {
                if (incremental) {
                    val existing = localSongDao.getByPath(file.absolutePath)
                    if (existing != null && existing.lastModified == file.lastModified()) {
                        continue
                    }
                }
                val entity = extractMetadata(file)
                if (entity != null) {
                    localSongDao.insert(entity)
                    scanned++
                }
                onProgress?.invoke(scanned, audioFiles.size)
            }

            // Remove entries for files that no longer exist
            val allPaths = audioFiles.map { it.absolutePath }
            localSongDao.deleteNotInPaths(allPaths)

            scanned
        }

    private fun findAudioFiles(directories: List<File>): List<File> {
        val result = mutableListOf<File>()
        for (dir in directories) {
            scanDirectory(dir, result)
        }
        return result
    }

    private fun scanDirectory(dir: File, result: MutableList<File>) {
        try {
            dir.listFiles()?.forEach { file ->
                if (file.isDirectory) {
                    scanDirectory(file, result)
                } else if (file.isFile) {
                    val ext = file.extension.lowercase()
                    if (ext in SUPPORTED_EXTENSIONS) {
                        result.add(file)
                    }
                }
            }
        } catch (e: Exception) {
            // Permission denied or other IO error, skip
        }
    }

    private fun extractMetadata(file: File): LocalSongEntity? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)

            val title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                ?: file.nameWithoutExtension
            val artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                ?: "未知艺术家"
            val album = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
                ?: "未知专辑"
            val durationStr = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
            val duration = durationStr?.toLongOrNull() ?: 0L

            LocalSongEntity(
                filePath = file.absolutePath,
                title = title,
                artist = artist,
                album = album,
                duration = duration,
                fileSize = file.length(),
                lastModified = file.lastModified()
            )
        } catch (e: Exception) {
            // Failed to extract metadata, create basic entry
            LocalSongEntity(
                filePath = file.absolutePath,
                title = file.nameWithoutExtension,
                artist = "未知艺术家",
                album = "未知专辑",
                duration = 0L,
                fileSize = file.length(),
                lastModified = file.lastModified()
            )
        } finally {
            try { retriever.release() } catch (_: Exception) {}
        }
    }
}
