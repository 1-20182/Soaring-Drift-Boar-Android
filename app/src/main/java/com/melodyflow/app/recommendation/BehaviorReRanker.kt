package com.melodyflow.app.recommendation

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.melodyflow.app.db.AIRecommendationDao
import com.melodyflow.app.db.AIRecommendationEntity
import com.melodyflow.app.db.FeedbackDao
import com.melodyflow.app.db.FavoriteDao
import com.melodyflow.app.db.HistoryDao
import com.melodyflow.app.db.ListeningLogDao
import com.melodyflow.app.model.AIRecommendedSong
import com.melodyflow.app.util.Logger

/**
 * 行为重排器：基于本地 Room 行为表对 CandidateAligner 对齐后的候选做个性化重排。
 *
 * 加权规则（与用户原始 spec 一致）：
 * - 收藏歌手：+40%
 * - 收藏流派 / 完整播放≥2 次的流派：+25%
 * - 用户主动跳过的歌曲/歌手：直接过滤
 * - 近 30 天已推荐过的歌曲：直接过滤
 *
 * 完全离线无网络开销，仅查询本地 Room 表。
 */
class BehaviorReRanker(
    private val favoriteDao: FavoriteDao,
    private val historyDao: HistoryDao,
    private val listeningLogDao: ListeningLogDao,
    private val feedbackDao: FeedbackDao,
    private val aiRecommendationDao: AIRecommendationDao,
    private val genreMapping: GenreMapping = GenreMapping
) {

    data class ReRankConfig(
        val favoriteArtistBonus: Float = 0.40f,
        val favoriteGenreBonus: Float = 0.25f,
        val frequentGenreBonus: Float = 0.25f,    // 完整播放≥2次的流派
        val dislikeSongPenalty: Float = -0.60f,
        val dislikeArtistPenalty: Float = -0.60f,
        val dislikeGenrePenalty: Float = -0.50f,
        val recentRecommendationFilterDays: Int = 30,
        val minPlayCountForGenre: Int = 2
    )

    /** 重排结果：保留候选 + 被过滤数量 */
    data class ReRankResult(
        val ranked: List<AIRecommendedSong>,
        val filteredOutCount: Int
    )

    val defaultConfig = ReRankConfig()
    private val gson = Gson()

    /**
     * 对候选做行为重排 + 30 天去重过滤。
     * @param candidates 已对齐的可播放候选
     * @return 重排后的列表（已剔除近 30 天推过的、用户负反馈过的）
     */
    suspend fun reRank(
        candidates: List<AIRecommendedSong>,
        config: ReRankConfig = defaultConfig
    ): ReRankResult {
        if (candidates.isEmpty()) return ReRankResult(emptyList(), 0)

        // 1. 拉行为数据（一次性查全部，避免 N+1）
        val favorites = runCatching { favoriteDao.getAllOnce() }.getOrDefault(emptyList())
        val history = runCatching { historyDao.getAllOnce() }.getOrDefault(emptyList())

        val favoriteArtists = favorites.map { it.artist }.filter { it.isNotBlank() }.toSet()
        val favoriteGenres = favorites.mapNotNull { genreMapping.inferGenre(it.artist, it.album) }.toSet()
        val frequentGenres = history
            .filter { it.playCount >= config.minPlayCountForGenre }
            .mapNotNull { genreMapping.inferGenre(it.artist, it.album) }
            .toSet()

        val dislikedSongIds = runCatching { feedbackDao.getAllDislikedSongIds() }.getOrDefault(emptyList()).toSet()
        val dislikedArtists = runCatching { feedbackDao.getAllDislikedArtists() }.getOrDefault(emptyList()).toSet()
        val dislikedGenres = runCatching { feedbackDao.getAllDislikedGenres() }.getOrDefault(emptyList()).toSet()

        val sinceMs = System.currentTimeMillis() - config.recentRecommendationFilterDays * 24L * 3600 * 1000
        val recentRecommendationEntities = runCatching {
            aiRecommendationDao.getRecentRecommendations(sinceMs)
        }.getOrDefault(emptyList())
        val recentRecommendedSongIds = parseRecentSongIds(recentRecommendationEntities)

        // 2. 过滤
        val filtered = candidates.filter { c ->
            val sid = c.songId
            val notDislikedBySong = sid == null || sid !in dislikedSongIds
            val notDislikedByArtist = c.artist.isBlank() || c.artist !in dislikedArtists
            val notDislikedByGenre = c.genre.isNullOrBlank() || c.genre !in dislikedGenres
            val notRecentlyRecommended = sid == null || sid !in recentRecommendedSongIds
            notDislikedBySong && notDislikedByArtist && notDislikedByGenre && notRecentlyRecommended
        }

        // 3. 加分排序
        val ranked = filtered.sortedByDescending { c ->
            var score = 0f
            if (c.artist.isNotBlank() && c.artist in favoriteArtists) score += config.favoriteArtistBonus
            if (!c.genre.isNullOrBlank() && c.genre in favoriteGenres) score += config.favoriteGenreBonus
            if (!c.genre.isNullOrBlank() && c.genre in frequentGenres) score += config.frequentGenreBonus
            score
        }

        return ReRankResult(ranked, candidates.size - ranked.size)
    }

    /**
     * 解析 [AIRecommendationEntity.songsJson] 提取所有 songId，用于「近 30 天推过」去重。
     * songsJson 是 List<AIRecommendedSong> 的 JSON 序列化字符串。
     */
    private fun parseRecentSongIds(entities: List<AIRecommendationEntity>): Set<String> {
        if (entities.isEmpty()) return emptySet()
        val ids = mutableSetOf<String>()
        val type = object : TypeToken<List<AIRecommendedSong>>() {}.type
        entities.forEach { entity ->
            runCatching {
                val songs: List<AIRecommendedSong> = gson.fromJson(entity.songsJson, type) ?: emptyList()
                songs.mapNotNull { it.songId }.forEach { ids.add(it) }
            }.onFailure {
                Logger.w("BehaviorReRanker", "parse songsJson failed for entity ${entity.id}: ${it.message}")
            }
        }
        return ids
    }
}
