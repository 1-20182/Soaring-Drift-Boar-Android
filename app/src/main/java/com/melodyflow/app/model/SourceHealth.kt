package com.melodyflow.app.model

import android.content.Context
import com.melodyflow.app.data.ApiResult
import com.melodyflow.app.data.MusicRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 音源可用性自检。
 *
 * 背景：搜索接口可能整条链路失效（meting 镜像挂掉 / 源被封），
 * 表现是「搜索 ret=0」「推荐全是兜底」「封面补不全」——都是同一个上游问题。
 *
 * 这里对每个源发一次真实搜索，探出到底谁还能用，并把结果落盘，
 * [MusicSourceManager.getVisibleSources] 会据此只暴露可用源。
 */
object SourceHealth {

    private const val PREFS = "source_health"
    private const val KEY_OK = "ok_sources"
    private const val KEY_CHECKED_AT = "checked_at"

    data class Result(
        val server: String,
        val name: String,
        val ok: Boolean,
        val count: Int,
        val ms: Long,
        val error: String = ""
    )

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** 上次探测通过的源（没探测过时返回 null，表示"未知，不做限制"）。 */
    fun healthyServers(ctx: Context): Set<String>? {
        val p = prefs(ctx)
        if (!p.contains(KEY_CHECKED_AT)) return null
        return p.getStringSet(KEY_OK, emptySet()) ?: emptySet()
    }

    fun saveResults(ctx: Context, okServers: Set<String>) {
        prefs(ctx).edit()
            .putStringSet(KEY_OK, okServers)
            .putLong(KEY_CHECKED_AT, System.currentTimeMillis())
            .apply()
    }

    /**
     * 逐源探测：切到该源 → 搜一个通用词 → 看有没有结果 → 切回原源。
     * 单源 6 秒超时，整体串行（并发会让镜像限流，探测结果反而不准）。
     */
    suspend fun probe(
        ctx: Context,
        repo: MusicRepository,
        keyword: String = "love",
        only: List<MusicSource>? = null
    ): List<Result> = withContext(Dispatchers.IO) {
        val original = MusicSourceManager.getCurrentSource()
        val targets = (only ?: MusicSourceManager.getVisibleSources())
            .filter { it != MusicSource.CUSTOM }   // 自定义源依赖用户配置，不参与自动判定

        val out = ArrayList<Result>(targets.size)
        for (src in targets) {
            val t0 = System.currentTimeMillis()
            MusicSourceManager.setCurrentSource(src)
            var count = 0
            var err = ""
            val res = withTimeoutOrNull(6000L) {
                runCatching { repo.search(keyword) }
                    .onFailure { err = it.message ?: it.javaClass.simpleName }
                    .getOrNull()
            }
            if (res == null) {
                if (err.isEmpty()) err = "timeout"
            } else {
                count = (res as? ApiResult.Success)?.data?.size ?: 0
                if (count == 0 && err.isEmpty()) err = "empty"
            }
            out += Result(
                server = src.server,
                name = src.displayName,
                ok = count > 0,
                count = count,
                ms = System.currentTimeMillis() - t0,
                error = err
            )
        }
        // 探测完恢复用户原本选的源
        runCatching { MusicSourceManager.setCurrentSource(original) }
        out
    }
}
