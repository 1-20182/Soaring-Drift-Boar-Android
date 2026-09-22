package com.melodyflow.app.recommend

import android.content.Context
import com.melodyflow.app.data.ApiResult
import com.melodyflow.app.data.MusicRepository
import com.melodyflow.app.db.MusicDatabase
import com.melodyflow.app.model.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

/**
 * 编排：查 top 歌手 → 逐歌手拉候选 → 排除已播 → 跑选择器。
 *
 * ponytail(v13 加载提速)：此前逐歌手串行搜索（8 次网络往返）拖慢首页，改为
 *  ① 当日缓存（SharedPreferences 按日期戳，当天二次进入秒出；点播新歌次日自然重算）
 *  ② 歌手候选并行拉取（coroutineScope + async）。
 */
class DailyRecommendCoordinator(private val context: Context) {

    private val repo = MusicRepository.getInstance(context)
    private val db = MusicDatabase.getInstance(context)

    companion object {
        private const val PREFS = "daily_recommend"
        private const val KEY_DATE = "cache_date"
        private const val KEY_DATA = "cache_data"
    }

    suspend fun fetchDaily(target: Int = 20): List<Song> = withContext(Dispatchers.IO) {
        val cached = readCache()
        if (cached != null) return@withContext cached

        val since = System.currentTimeMillis() - 30L * 24 * 3600 * 1000 // 近30天
        val topArtists = db.listeningLogDao().getTopArtistsByLog(since, limit = 8)
        val playedIds = db.historyDao().getAllOnce().map { it.id }.toSet()

        // 歌手候选并行拉取（此前串行 8 次往返是首页慢的主因）
        val fetched = coroutineScope {
            topArtists.take(8).map { a ->
                async {
                    val res = repo.search(a.artist.trim())
                    a.artist to (res as? ApiResult.Success)?.data.orEmpty()
                }
            }.awaitAll().toMap(LinkedHashMap())
        }

        val cold = repo.search("热门")
        val fallback = (cold as? ApiResult.Success)?.data ?: emptyList()

        val picked = DailyRecommendEngine.pick(topArtists, fetched, playedIds, fallback, target)
        writeCache(picked)
        picked
    }

    /** 当日缓存：命中直接返回（首页今日推荐秒开） */
    private fun readCache(): List<Song>? = try {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val today = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US)
            .format(java.util.Date())
        if (prefs.getString(KEY_DATE, "") == today) {
            val json = prefs.getString(KEY_DATA, null)
            json?.let { com.google.gson.Gson().fromJson(it, Array<Song>::class.java).toList() }
        } else null
    } catch (_: Exception) { null }

    private fun writeCache(songs: List<Song>) {
        try {
            if (songs.isNotEmpty()) {
                val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                val today = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US)
                    .format(java.util.Date())
                prefs.edit()
                    .putString(KEY_DATE, today)
                    .putString(KEY_DATA, com.google.gson.Gson().toJson(songs))
                    .apply()
            }
        } catch (_: Exception) {}
    }
}
