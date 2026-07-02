package com.melodyflow.app.recommendation

import com.melodyflow.app.db.AudioFeatureDao
import com.melodyflow.app.model.AIRecommendedSong
import com.melodyflow.app.model.Song
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * 混合相似度引擎，用于 SIMILAR 模式重排。
 *
 * 打分策略：
 * - 种子与候选均有音频特征且 MFCC 非空：MFCC 余弦相似度（60%）+ 元数据（40%）
 * - 均有特征但 MFCC 为空（当前 native 降级路径）：能量相似度（30%）+ 元数据（70%）
 * - 任一缺特征：纯元数据匹配（100%）
 *
 * 元数据相似度：同歌手 +0.5 / 同专辑 +0.3 / 同流派 +0.2，归一化到 0~1。
 */
class SimilarityEngine(private val audioFeatureDao: AudioFeatureDao) {

    data class SimilarityResult(
        val candidate: AIRecommendedSong,
        val score: Float,
        val byAudio: Boolean
    )

    /**
     * 给定种子歌曲，对候选集按相似度降序排序。
     */
    suspend fun rankBySimilarity(
        seed: Song,
        candidates: List<AIRecommendedSong>
    ): List<SimilarityResult> {
        if (candidates.isEmpty()) return emptyList()

        val seedFeature = runCatching { audioFeatureDao.getBySongId(seed.id) }.getOrNull()
        val seedGenre = GenreMapping.inferGenre(seed.artist, seed.album)

        // 预取所有候选特征（避免 N 次 DB 查询）
        val candidateFeatures = candidates.mapNotNull { c ->
            val sid = c.songId ?: return@mapNotNull null
            runCatching { audioFeatureDao.getBySongId(sid) }.getOrNull()?.let { sid to it }
        }.toMap()

        return candidates.map { candidate ->
            val candFeature = candidate.songId?.let { candidateFeatures[it] }
            val metaScore = metadataScore(seed, candidate, seedGenre)

            val score: Float
            val byAudio: Boolean
            if (seedFeature != null && candFeature != null) {
                val seedMfcc = parseMfcc(seedFeature.mfccJson)
                val candMfcc = parseMfcc(candFeature.mfccJson)
                if (seedMfcc.isNotEmpty() && candMfcc.isNotEmpty()) {
                    // 有 MFCC：余弦 60% + 元数据 40%
                    score = cosineMfcc(seedMfcc, candMfcc) * 0.6f + metaScore * 0.4f
                } else {
                    // 无 MFCC（native 降级）：能量 30% + 元数据 70%
                    score = energySimilarity(seedFeature.energy, candFeature.energy) * 0.3f + metaScore * 0.7f
                }
                byAudio = true
            } else {
                score = metaScore
                byAudio = false
            }
            SimilarityResult(candidate, score, byAudio)
        }.sortedByDescending { it.score }
    }

    /** MFCC 余弦相似度，返回 0~1。 */
    private fun cosineMfcc(a: FloatArray, b: FloatArray): Float {
        if (a.isEmpty() || b.isEmpty() || a.size != b.size) return 0f
        var dot = 0.0
        var normA = 0.0
        var normB = 0.0
        for (i in a.indices) {
            dot += a[i] * b[i]
            normA += a[i] * a[i]
            normB += b[i] * b[i]
        }
        if (normA == 0.0 || normB == 0.0) return 0f
        return (dot / (sqrt(normA) * sqrt(normB))).toFloat().coerceIn(0f, 1f)
    }

    /** 能量相似度：1 - |e1-e2|，钳制到 0~1。 */
    private fun energySimilarity(e1: Float, e2: Float): Float {
        return (1f - abs(e1 - e2)).coerceIn(0f, 1f)
    }

    /**
     * 元数据相似度：同歌手 +0.5 / 同专辑 +0.3 / 同流派 +0.2，归一化到 0~1。
     */
    private fun metadataScore(seed: Song, candidate: AIRecommendedSong, seedGenre: String?): Float {
        var score = 0f
        if (seed.artist.equals(candidate.artist, ignoreCase = true)) score += 0.5f
        if (!seed.album.isNullOrBlank() && seed.album.equals(candidate.album, ignoreCase = true)) score += 0.3f
        if (seedGenre != null) {
            val candGenre = candidate.genre ?: GenreMapping.inferGenre(candidate.artist, candidate.album)
            if (seedGenre.equals(candGenre, ignoreCase = true)) score += 0.2f
        }
        return score.coerceIn(0f, 1f)
    }

    private fun parseMfcc(json: String): FloatArray {
        return runCatching {
            com.google.gson.Gson().fromJson(json, FloatArray::class.java) ?: FloatArray(0)
        }.getOrDefault(FloatArray(0))
    }
}
