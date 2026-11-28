package com.melodyflow.app.recommend

import com.melodyflow.app.model.Song

/**
 * 用户口味画像（纯数据快照，无 IO / 无 Android 依赖，可直接 JVM 单测）。
 *
 * 权重口径（2026-10-30 重新平衡，见 [FavoriteSampler] 与 [DailyRecommendEngine] 的注释）：
 * - **收藏是最强显式信号**：但不再「按首数无限累加」——[FavoriteSampler] 每个歌手最多计
 *   [FavoriteSampler.MAX_PER_ARTIST] 首、且头部 3 首必须来自不同歌手，再按 [FAVORITE_WEIGHT] 计入；
 * - 播放日志按「完成度 × 时间」加权后**再做 log 压缩**（见 DailyRecommendCoordinator）：
 *   点开就切（<20s）只算 0.15，不再和完整收听（2.0 × 时间桶）一个量级；
 * - 历史表只作**弱补充**，且只补「播放日志里没有的歌手」，避免同一次跳过被算两遍；
 * - 单歌手原始分有上限（不超过总分的 10~20%），防止一个人吃满画像。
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
        /**
         * 一首「被计入画像」的收藏 ≈ 8 次普通播放 / 约 1.3 次近期完整收听的画像权重。
         *
         * 2026-10-30：4.0 → 8.0。原值在「播放次数无上限」的模型里会被刷榜歌手稀释到看不见
         * （收藏 5 首 = 20 分 vs 某歌手 10 次近期完整收听 = 65 分），现在收藏侧加重 + 播放侧
         * log 压缩，收藏歌手才能稳定站在画像顶端。
         */
        const val FAVORITE_WEIGHT = 8.0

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
