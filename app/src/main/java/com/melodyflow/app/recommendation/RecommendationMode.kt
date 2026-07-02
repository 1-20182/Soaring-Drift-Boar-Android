package com.melodyflow.app.recommendation

/**
 * AI 推荐场景模式。
 *
 * 每个 mode 对应不同的推荐策略与 prompt 后缀，由 [AIService.buildRecommendationPrompt] 注入。
 * - DAILY：混合常听风格 + 探索性新内容
 * - SIMILAR：以最近播放曲目为种子，保证风格连贯
 * - RADIO：按情绪/场景分类，标签匹配
 */
enum class RecommendationMode(val displayName: String) {
    DAILY("每日推荐") {
        override fun promptSuffix() = "混合用户常听歌手与风格，并保留 15-20% 探索性新内容。"
        override val exploreRatio = 0.18f
    },
    SIMILAR("相似歌曲") {
        override fun promptSuffix() = "基于当前/最近播放曲目，优先同歌手、同专辑、同风格，保证风格连贯。"
        override val exploreRatio = 0.05f
    },
    RADIO("场景电台") {
        override fun promptSuffix() = "按情绪/场景（工作/放松/运动/助眠/派对/学习）分类，用标签匹配。"
        override val exploreRatio = 0.10f
    };

    abstract fun promptSuffix(): String
    abstract val exploreRatio: Float
}
