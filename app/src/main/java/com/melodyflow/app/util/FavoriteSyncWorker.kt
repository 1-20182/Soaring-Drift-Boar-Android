package com.melodyflow.app.util

import android.content.Context
import android.util.Log
import androidx.work.*
import com.melodyflow.app.data.MusicRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/**
 * ponytail: 后台自动同步 Worker — 使用 WorkManager 定期执行收藏反向同步。
 * 天花板：WorkManager 最小间隔 15 分钟，低于此无效；升级路径：无（系统限制）。
 */
class FavoriteSyncWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        try {
            val manager = FavoriteSyncManager
            if (!manager.neteaseSyncEnabled && !manager.qqSyncEnabled) {
                Log.d(TAG, "Both sync disabled, skipping")
                return@withContext Result.success()
            }
            val repo = MusicRepository.getInstance(applicationContext)
            val favorites = repo.getAllFavoritesDirect()
            val result = manager.syncFavorites(favorites, repo)
            Log.d(TAG, "Auto sync done: netease=${result.neteaseSynced}/${result.neteaseFailed}, qq=${result.qqSynced}/${result.qqFailed}")
            Result.success()
        } catch (e: Exception) {
            Log.e(TAG, "Auto sync failed", e)
            Result.retry()
        }
    }

    companion object {
        private const val TAG = "FavoriteSyncWorker"
        private const val WORK_NAME = "favorite_sync_periodic"

        /** 更新或取消自动同步调度 */
        fun scheduleAutoSync(context: Context) {
            val manager = FavoriteSyncManager
            if (!manager.autoSyncEnabled) {
                WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
                Log.d(TAG, "Auto sync cancelled")
                return
            }
            val intervalHours = manager.autoSyncIntervalHours.coerceIn(1, 168)
            val request = PeriodicWorkRequestBuilder<FavoriteSyncWorker>(
                intervalHours.toLong(), TimeUnit.HOURS
            ).setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .setRequiresBatteryNotLow(true)
                    .build()
            ).addTag(WORK_NAME).build()

            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
            Log.d(TAG, "Auto sync scheduled: every ${intervalHours}h")
        }
    }
}
