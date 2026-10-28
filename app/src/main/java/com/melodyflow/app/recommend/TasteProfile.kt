package com.melodyflow.app.recommend

import com.melodyflow.app.model.Song

/**
 * 用户口味画像（纯数据快照，无 IO / 无 Android 依赖，可直接 JVM 单测）。
 *
 * 权重口径（2026-10 推荐算法重构）：
 * - **收藏是最强显式信号**：用户所有收藏按 [FAVORITE_WEIGHT] 计入对应歌手亲和度；
 * - 播放日志按时间分桶衰减（近 7 天 ×3 / 近 30 天 ×2 / 90 天 ×1，DAO 侧聚合）；
 * - 历史表只作弱补充，用于召回「点开过但没听完」的歌手。
 *
 * [artists] 已归一化到 (0, 1]：最偏爱的歌手为 1.0，其余按比例缩放。
 */
data class TasteProfile(
    /** 按亲和度降序的歌手列表 */
    val artists: List<TasteArtist>,
    /** 收藏过的歌手集合（打分时额外加成） */
    val favoriteArtists: Set<String>,
    /** 用户全部收藏曲目：既参与画像，也作为专属歌单的口味种子 */
    val favoriteSongs: List<Song>,
    /** 历史表里出现过的歌曲 id（候选去重） */
    val playedIds: Set<String>,
    /** 曲风/类型画像（民谣 / 说唱 / 纯音乐 …），由 [MusicTagger] 从名称关键词聚合 */
    val tags: List<TasteTag> = emptyList(),
    /** 收藏 + 播放画像指纹：变化即让当日缓存失效重算 */
    val signature: String,
) {
    companion object {
        /** 一首收藏 ≈ 4 次完整播放的画像权重 */
        const val FAVORITE_WEIGHT = 4.0

        val EMPTY = TasteProfile(
            artists = emptyList(),
            favoriteArtists = emptySet(),
            favoriteSongs = emptyList(),
            playedIds = emptySet(),
            tags = emptyList(),
            signature = "empty",
        )
    }
}

/** 曲风标签亲和度（name 如「说唱」「民谣」，score 已归一化到 (0,1]）。 */
data class TasteTag(
    val name: String,
    val score: Double,
)

data class TasteArtist(
    val name: String,
    /** 归一化亲和度 (0, 1] */
    val score: Double,
    val favorite: Boolean = false,
)
