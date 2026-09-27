package com.melodyflow.app.ui.listeningstats

import com.melodyflow.app.db.ArtistPlayCount
import com.melodyflow.app.db.DailyListenStat
import com.melodyflow.app.db.HourPlayCount
import com.melodyflow.app.db.TopSongDetail

/**
 * 听歌统计 — 每日/每周/每月/每年四维数据 + 音乐人格推断。
 *
 * ponytail: 复用 ListeningLogDao 已有查询，不新增 DAO 方法。
 * 人格维度百分比（E/N/V/R）从原始指标派生，落在这个容器里一次性算清，UI 只渲染。
 */
data class ListeningStatsData(
    val periodIndex: Int,
    val periodLabel: String,
    val totalDurationMs: Long,
    val totalPlays: Int,
    val uniqueSongs: Int,
    val uniqueArtists: Int,
    val topSongs: List<TopSongDetail>,
    val topArtists: List<ArtistPlayCount>,
    val dailyStats: List<DailyListenStat>,
    val hourlyDistribution: List<HourPlayCount>,
    val peakHour: Int
) {
    val totalHours: Float get() = totalDurationMs / 3_600_000f
    val dailyAvgHours: Float get() = if (dailyStats.isEmpty()) 0f else (totalHours / dailyStats.size)

    // ===== 音乐人格维度（百分比，0-100） =====
    // E 探索度：独立歌手数 / 播放次数（归一化到 100，天花板 50 歌手 = 100%）
    val explorationPct: Int get() = (uniqueArtists.toFloat() / totalPlays.coerceAtLeast(1) * 200).toInt().coerceIn(0, 100)
    // N 新声率：独立歌曲 / 播放次数（一首歌每次播都算"听过"，独立歌曲占比高 = 偏新声）
    val noveltyPct: Int get() = (uniqueSongs.toFloat() / totalPlays.coerceAtLeast(1) * 100).toInt().coerceIn(0, 100)
    // V 夜行度：22-06 点播放占比
    val vesperalPct: Int get() {
        if (totalPlays == 0) return 0
        val night = hourlyDistribution.filter { it.hour in 22..23 || it.hour in 0..6 }.sumOf { it.playCount }
        return (night.toFloat() / totalPlays * 100).toInt()
    }
    // R 循环度：Top5 歌手播放次数占比（越高越偏循环）
    val repeatPct: Int get() {
        if (totalPlays == 0) return 0
        val top5Sum = topArtists.take(5).sumOf { it.playCount }
        return (top5Sum.toFloat() / totalPlays * 100).toInt()
    }

    val personalityCode: String get() {
        val e = if (explorationPct >= 50) 'E' else 'I'
        val n = if (noveltyPct >= 50) 'N' else 'S'
        val v = if (vesperalPct >= 50) 'V' else 'T'
        val r = if (repeatPct >= 60) 'R' else 'C'
        return "$e$n$v$r"
    }

    val personalityTitle: String get() = PERSONALITY_MAP[personalityCode] ?: "音乐旅人"
    val personalityDescription: String get() = PERSONALITY_DESC[personalityCode] ?: "你在音乐世界里自在游走。"

    // 每日趋势（折线图用）
    val dailyHours: List<Float> get() = dailyStats.map { it.totalDuration / 3_600_000f }
    val dailyPeakIdx: Int get() = dailyHours.indexOf(dailyHours.maxOrNull() ?: 0f).coerceAtLeast(0)
    val dailyTroughIdx: Int get() = dailyHours.indexOf(dailyHours.minOrNull() ?: 0f).coerceAtLeast(0)
    val dailyPeakHours: Float get() = dailyHours.getOrElse(dailyPeakIdx) { 0f }
    val dailyTroughHours: Float get() = dailyHours.getOrElse(dailyTroughIdx) { 0f }

    val isNightOwl: Boolean get() = peakHour in 22..23 || peakHour in 0..6

    companion object {
        val PERSONALITY_MAP = mapOf(
            "ENVC" to "趋势引领者",
            "ENVR" to "潮流捕手",
            "ENTC" to "灵魂探索者",
            "ENTR" to "氛围建筑师",
            "ESVC" to "电台漫游者",
            "ESVR" to "夜话寻声者",
            "ESTC" to "广角收藏家",
            "ESTR" to "经典巡礼者",
            "INVC" to "深耕实验者",
            "INVR" to "夜半钻研者",
            "INTC" to "私密发掘者",
            "INTR" to "死忠朝圣者",
            "ISVC" to "暗夜先锋",
            "ISVR" to "深夜守夜人",
            "ISTC" to "内省收藏家",
            "ISTR" to "经典守护者"
        )

        val PERSONALITY_DESC = mapOf(
            "ENVC" to "你追逐新鲜曲风，夜晚是你的主场，却不执迷单曲循环——每首歌都是一次新发现。",
            "ENVR" to "你在夜色里捕捉潮流，新声与旧爱并肩而行，循环是你的仪式感。",
            "ENTC" to "白天你探索新声，夜晚归于沉默——音乐是你的私密收藏。",
            "ENTR" to "你用声音建造夜晚的建筑，新歌是材料，循环是结构，氛围是你的作品。",
            "ESVC" to "你广泛涉猎歌手，夜晚游走在熟悉的旋律间，不拘泥新歌却总能发现惊喜。",
            "ESVR" to "深夜你循环着心仪歌手的代表作，新旧交替，每首歌都是一段夜话。",
            "ESTC" to "白天你如电台般广撒网收集声音，不追新歌，只收下打动你的那一首。",
            "ESTR" to "你在经典歌单里反复巡礼，白日里一首首老歌陪伴，时光因此而温厚。",
            "INVC" to "你深耕少数歌手的作品集，夜晚是新歌的试验场，每张专辑都被你细细拆解。",
            "INVR" to "深夜你反复品味精选歌手的新作，像学者钻研文本，循环是理解的钥匙。",
            "INTC" to "白日里你安静发掘心头好的新作，不追逐潮流，只与少数声音深度共鸣。",
            "INTR" to "你对挚爱歌手的作品如数家珍，白日里循环回放，每首歌都是一次朝圣。",
            "ISVC" to "你在熟悉的歌手里寻找暗夜的锋芒，不被潮流裹挟，有自己的节奏。",
            "ISVR" to "深夜里你反复听着同一批歌，像守夜人守着灯塔——熟悉，却从不厌倦。",
            "ISTC" to "白日里你安静地收藏着每一段旋律，新歌少而精，旧歌是老友。",
            "ISTR" to "你守着经典的歌单，白日里一遍遍回放，时光在循环里慢下来。"
        )

        const val PERIOD_DAY = 0
        const val PERIOD_WEEK = 1
        const val PERIOD_MONTH = 2
        const val PERIOD_YEAR = 3

        /** 人格对应意象图资源名（assets/personas/） */
        fun personaAsset(code: String): String = "personas/persona-${code.lowercase()}.webp"
    }
}
