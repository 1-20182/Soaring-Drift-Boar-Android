package com.melodyflow.app.recommendation

import com.melodyflow.app.data.ApiResult
import com.melodyflow.app.model.AIRecommendedSong
import com.melodyflow.app.model.Song
import com.melodyflow.app.util.Logger
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.atomic.AtomicInteger

/**
 * 候选集对齐器：把 LLM 生成的歌曲名通过 [search] 校验是否在曲库中可播放，
 * 未命中的槽位用同歌手/同风格在线曲目补全。消除「LLM 推的歌搜不到 / 播不了」的伪不准。
 *
 * 流程：
 * 1. 并行 [verify] 校验候选（Semaphore(4) 限流），三级降级：歌名+歌手 → 仅歌名 → 仅歌手取首首
 * 2. 命中回填 songId/url/pic/genre/playable=true
 * 3. 缺位补全：[fillMissing] 先用 top1 歌手拉同歌手曲，不足则 search(topGenre) 补
 */
class CandidateAligner(
    private val search: suspend (String) -> ApiResult<List<Song>>,
    private val searchArtist: suspend (String) -> ApiResult<List<Song>>
) {

    /** 对齐结果：可播放候选 + 缺失数量 */
    data class AlignResult(
        val aligned: List<AIRecommendedSong>,
        val missingCount: Int,
        val totalCount: Int
    )

    private val _progress = MutableStateFlow(0f)
    val progress = _progress.asStateFlow()

    /**
     * 并行校验候选曲库存在性，未命中的槽位用同歌手/同风格在线曲目补全。
     * @param candidates LLM 原始输出（仅含 songName/artist/album/reason）
     * @param limit 最终需要的可播放数量
     * @param topGenre 用于补全的兜底风格（来自场景或 LLM 输出）
     */
    suspend fun align(
        candidates: List<AIRecommendedSong>,
        limit: Int,
        topGenre: String? = null
    ): AlignResult = coroutineScope {
        if (candidates.isEmpty()) return@coroutineScope AlignResult(emptyList(), limit, 0)

        val semaphore = Semaphore(4) // 限流避免压垮 Meting API
        val done = AtomicInteger(0)
        val total = candidates.size

        val verified = candidates.map { candidate ->
            async {
                semaphore.withPermit {
                    val v = verify(candidate)
                    _progress.value = done.incrementAndGet().toFloat() / total
                    v
                }
            }
        }.awaitAll()
            .filterNotNull()
            .take(limit)

        val missing = limit - verified.size
        val filled = if (missing > 0) fillMissing(verified, missing, topGenre) else verified
        AlignResult(filled, missingCount = (limit - filled.size).coerceAtLeast(0), totalCount = total)
    }

    /** 三级降级：歌名+歌手 → 仅歌名 → 仅歌手取首首 */
    private suspend fun verify(candidate: AIRecommendedSong): AIRecommendedSong? {
        if (candidate.songName.isBlank()) return null
        // 一级：歌名 + 歌手
        searchAndMatch("${candidate.songName} ${candidate.artist}".trim(), candidate)?.let { return it }
        // 二级：仅歌名
        searchAndMatch(candidate.songName, candidate)?.let { return it }
        // 三级：仅歌手取首首
        if (candidate.artist.isNotBlank()) {
            runCatching {
                when (val r = searchArtist(candidate.artist)) {
                    is ApiResult.Success -> r.data.firstOrNull()?.let { song ->
                        return candidate.copy(
                            songId = song.id, url = song.url, pic = song.pic,
                            genre = candidate.genre, playable = true,
                            coverUrl = if (candidate.coverUrl.isNullOrBlank()) song.pic else candidate.coverUrl
                        )
                    }
                    else -> {}
                }
            }.onFailure {
                Logger.w("CandidateAligner", "searchArtist fallback failed: ${candidate.artist} - ${it.message}")
            }
        }
        return null
    }

    private suspend fun searchAndMatch(
        query: String, candidate: AIRecommendedSong
    ): AIRecommendedSong? {
        if (query.isBlank()) return null
        val result = runCatching { search(query) }.getOrNull() ?: return null
        if (result !is ApiResult.Success) return null
        // 精确匹配：歌名 contains 且歌手 contains（不区分大小写）
        val hit = result.data.firstOrNull { song ->
            song.name.contains(candidate.songName, ignoreCase = true) &&
                (candidate.artist.isBlank() || song.artist.contains(candidate.artist, ignoreCase = true))
        } ?: result.data.firstOrNull { song ->
            song.name.contains(candidate.songName, ignoreCase = true) ||
            candidate.songName.contains(song.name, ignoreCase = true)
        } ?: return null
        return candidate.copy(
            songId = hit.id, url = hit.url, pic = hit.pic,
            genre = candidate.genre, playable = true,
            coverUrl = if (candidate.coverUrl.isNullOrBlank()) hit.pic else candidate.coverUrl
        )
    }

    /** 缺位补全：从已命中候选 top1 歌手拉同歌手曲；不足则 search(topGenre) 补 */
    private suspend fun fillMissing(
        verified: List<AIRecommendedSong>, need: Int, topGenre: String?
    ): List<AIRecommendedSong> {
        val filled = verified.toMutableList()
        val topArtist = verified.firstOrNull()?.artist?.takeIf { it.isNotBlank() }

        // 同歌手补
        if (topArtist != null) {
            runCatching {
                when (val r = searchArtist(topArtist)) {
                    is ApiResult.Success -> {
                        val existingIds = verified.mapNotNull { it.songId }.toSet()
                        val stillNeed = need - (filled.size - verified.size)
                        r.data.filter { it.id !in existingIds }
                            .take(stillNeed)
                            .forEach { song ->
                                filled.add(AIRecommendedSong(
                                    songName = song.name, artist = song.artist,
                                    album = song.album, reason = "同歌手补全",
                                    songId = song.id, url = song.url, pic = song.pic,
                                    coverUrl = song.pic,
                                    genre = topGenre, playable = true
                                ))
                            }
                    }
                    else -> {}
                }
            }
        }

        // 风格补
        val stillNeed = need - (filled.size - verified.size)
        if (stillNeed > 0 && !topGenre.isNullOrBlank()) {
            runCatching {
                when (val r = search(topGenre)) {
                    is ApiResult.Success -> {
                        val existingIds = filled.mapNotNull { it.songId }.toSet()
                        r.data.filter { it.id !in existingIds }
                            .take(stillNeed)
                            .forEach { song ->
                                filled.add(AIRecommendedSong(
                                    songName = song.name, artist = song.artist,
                                    album = song.album, reason = "$topGenre 风格补全",
                                    songId = song.id, url = song.url, pic = song.pic,
                                    coverUrl = song.pic,
                                    genre = topGenre, playable = true
                                ))
                            }
                    }
                    else -> {}
                }
            }
        }
        return filled
    }
}
