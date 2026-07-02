package com.melodyflow.app.recommendation

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.melodyflow.app.MelodyFlowApp
import com.melodyflow.app.db.MusicDatabase
import com.melodyflow.app.util.Logger

/**
 * 后台音频特征提取 Worker。
 *
 * 由 [com.melodyflow.app.service.MusicService] 在播放本地缓存歌曲时 enqueue。
 * 仅当歌曲已缓存到本地（[KEY_IS_CACHED]=true 且 [KEY_PATH] 为本地文件）时才提取；
 * 在线流式播放跳过（无本地文件可解码）。
 *
 * 采用 KEEP 策略去重：同一首歌不会重复提取；DAO 层再做一次 getBySongId 兜底。
 */
class AudioFeatureExtractionWorker(
    ctx: Context,
    params: WorkerParameters
) : CoroutineWorker(ctx, params) {

    private val extractor = AudioFeatureExtractor()

    override suspend fun doWork(): Result {
        val songId = inputData.getString(KEY_SONG_ID) ?: return Result.failure()
        val path = inputData.getString(KEY_PATH) ?: return Result.failure()
        val isCached = inputData.getBoolean(KEY_IS_CACHED, false)

        if (!isCached) {
            // 在线流：尝试通过 CacheManager 查找本地缓存文件
            val cachedPath = resolveCachedPath(songId) ?: return Result.success()
            return extractAndStore(songId, cachedPath)
        }
        return extractAndStore(songId, path)
    }

    private suspend fun extractAndStore(songId: String, path: String): Result {
        return try {
            val db = MusicDatabase.getInstance(applicationContext)
            // 兜底去重：已有特征则跳过
            if (db.audioFeatureDao().getBySongId(songId) != null) return Result.success()

            val features = extractor.extractFromFile(path) ?: return Result.success()
            val entity = extractor.toEntity(songId, features)
            db.audioFeatureDao().upsert(entity)
            Logger.d("AudioFeatureWorker", "extracted energy=${features.energy} for $songId")
            Result.success()
        } catch (e: Exception) {
            Logger.w("AudioFeatureWorker", "extract failed for $songId: ${e.message}")
            Result.success() // 失败不重试，避免反复失败占用资源
        }
    }

    /** 通过 CacheManager 查找已缓存到本地的文件路径。 */
    private suspend fun resolveCachedPath(songId: String): String? {
        return try {
            val app = applicationContext as? MelodyFlowApp ?: return null
            val cm = app.cacheManager
            if (cm.isCached(songId)) cm.getCachePath(songId) else null
        } catch (e: Exception) {
            Logger.w("AudioFeatureWorker", "resolveCachedPath failed: ${e.message}")
            null
        }
    }

    companion object {
        const val KEY_SONG_ID = "song_id"
        const val KEY_PATH = "path"
        const val KEY_IS_CACHED = "is_cached"
        const val UNIQUE_PREFIX = "audio_feature_"
    }
}
