package com.melodyflow.app.data

import android.content.Context
import com.melodyflow.app.model.MusicSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.system.measureTimeMillis

/** 单个音源的连通性探测结果。 */
data class SourceStatus(
    val source: MusicSource,
    val ok: Boolean,
    val elapsedMs: Long,
    val detail: String
) {
    val stateLabel: String get() = if (ok) "连通" else "失败"
}

/**
 * 音源连通性探测（阶段3「连通性页」）：
 * 复用现有 MusicRepository.search + getSongUrl——搜索返回有结果且能取到可播 URL 即判连通。
 * 不做任何新网络实现，纯复用已有链路，保证「测到的就是真能播的」。
 */
object SourceConnectivityProbe {

    private const val PROBE_KEYWORD = "晴天"

    /** 探测一个源（IO 线程执行）。返回 null 仅当源无搜索/播放实现（封存占位源）。 */
    suspend fun probe(context: Context, source: MusicSource): SourceStatus? = withContext(Dispatchers.IO) {
        val repo = MusicRepository.getInstance(context.applicationContext)
        var detail = "待测"
        var ok = false
        var elapsedMs = 0L
        elapsedMs = measureTimeMillis {
            val searchResult = try {
                repo.search(PROBE_KEYWORD, source)
            } catch (e: Exception) {
                detail = "搜索异常：${e.message}"
                return@measureTimeMillis
            }
            when (searchResult) {
                is ApiResult.Success -> {
                    val songs = searchResult.data
                    val first = songs.firstOrNull()
                    if (first == null) {
                        detail = "搜索无结果（${PROBE_KEYWORD}）"
                        ok = false
                    } else {
                        val url = try {
                            repo.getSongUrl(first.id, source, first.mid)
                        } catch (e: Exception) {
                            detail = "播放异常：${e.message}"
                            null
                        }
                        if (url.isNullOrBlank()) {
                            detail = "搜索ok·取播失败（${first.name}）"
                            ok = false
                        } else {
                            detail = "搜索ok·播放ok（${first.name}）"
                            ok = true
                        }
                    }
                }
                is ApiResult.Error -> {
                    detail = "搜索失败：${searchResult.exception.message}"
                    ok = false
                }
                is ApiResult.Loading -> {
                    detail = "加载中"
                    ok = false
                }
            }
        }
        SourceStatus(source, ok, elapsedMs, detail)
    }
}