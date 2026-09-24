package com.melodyflow.app.ui.soundtrail

import com.melodyflow.app.db.ArtistPlayCount
import java.util.Locale
import com.melodyflow.app.db.DailyListenStat
import com.melodyflow.app.db.HourPlayCount
import com.melodyflow.app.db.SourceCount
import com.melodyflow.app.db.TopSongDetail

/** 音迹报告 — 全量数据容器，Activity 一次加载后传给 Adapter */
data class SoundTrailData(
    val totalDurationMs: Long,
    val totalSongs: Int,
    val totalPlays: Int,
    val totalArtists: Int,
    val topArtist: ArtistPlayCount?,
    val top5Artists: List<ArtistPlayCount>,
    val top5Songs: List<TopSongDetail>,
    val hourlyDistribution: List<HourPlayCount>,
    val dailyStats: List<DailyListenStat>,
    val sourceDistribution: List<SourceCount>,
    val peakHour: Int,
    val periodLabel: String,
    val periodIndex: Int = PERIOD_WEEK,
    val userName: String = "游客"
) {
    val totalHours: Int get() = (totalDurationMs / 3_600_000).toInt()
    val totalDays: Int get() = (totalDurationMs / 86_400_000).toInt()

    val top5Ratio: Float get() {
        if (totalPlays == 0) return 0f
        return top5Artists.sumOf { it.playCount }.toFloat() / totalPlays
    }

    val sourceDiversity: Int get() = sourceDistribution.size

    val newSongRatio: Float get() {
        if (totalPlays == 0) return 0f
        return totalSongs.toFloat() / totalPlays
    }

    val isNightOwl: Boolean get() = peakHour in 22..23 || peakHour in 0..6

    val personalityCode: String get() {
        val e = if (sourceDiversity > 3) 'E' else 'I'
        val n = if (newSongRatio > 0.5f) 'N' else 'S'
        val v = if (isNightOwl) 'V' else 'T'
        val c = if (top5Ratio < 0.6f) 'C' else 'R'
        return "$e$n$v$c"
    }

    val personalityTitle: String get() = PERSONALITY_MAP[personalityCode] ?: "音乐旅人"

    // ===== 每日图表数据 =====

    val dailyHours: List<Float> get() = dailyStats.map { it.totalDuration / 3_600_000f }

    val dailyPeakIdx: Int get() {
        val hours = dailyHours
        if (hours.isEmpty()) return 0
        return hours.indexOf(hours.maxOrNull() ?: 0f).coerceAtLeast(0)
    }

    val dailyAvgHours: Float get() {
        if (dailyStats.isEmpty()) return 0f
        return dailyHours.average().toFloat()
    }

    val dailyPeakLabel: String get() {
        if (dailyStats.isEmpty()) return ""
        val idx = dailyPeakIdx
        val date = dailyStats[idx].date
        return when (periodIndex) {
            PERIOD_WEEK -> {
                val parts = date.split("-")
                if (parts.size >= 3) {
                    val day = parts[2].toIntOrNull() ?: return date
                    val weekdays = arrayOf("一","二","三","四","五","六","日")
                    val cal = java.util.Calendar.getInstance()
                    cal.set(parts[0].toInt(), parts[1].toInt() - 1, day)
                    val dow = (cal.get(java.util.Calendar.DAY_OF_WEEK) + 5) % 7
                    "周${weekdays[dow]}"
                } else date
            }
            PERIOD_MONTH -> "${dailyStats[idx].date.substring(5)}日"
            else -> "${dailyStats[idx].date.substring(5)}月"
        }
    }

    val dailyInsight: String get() {
        if (dailyStats.isEmpty()) return "暂无数据"
        return when (periodIndex) {
            PERIOD_WEEK -> {
                val avg = String.format(Locale.getDefault(), "%.1f", dailyAvgHours)
                "你在${dailyPeakLabel}听得最多，平均每天 $avg 小时"
            }
            PERIOD_MONTH -> {
                val avg = String.format(Locale.getDefault(), "%.1f", dailyAvgHours)
                "这个月你平均每天听歌 $avg 小时，${dailyPeakLabel}是你的音乐日"
            }
            else -> "${dailyPeakLabel}是你最沉浸在音乐中的月份"
        }
    }

    companion object {
        val PERSONALITY_MAP = mapOf(
            "ENVC" to "趋势引领者",
            "ENVR" to "潮流捕手",
            "ENTC" to "灵魂探索者",
            "ENTR" to "氛围建筑师",
            "ISVC" to "暗夜先锋",
            "ISVR" to "深夜守夜人",
            "ISTC" to "内省收藏家",
            "ISTR" to "经典守护者"
        )

        const val PERIOD_WEEK = 0
        const val PERIOD_MONTH = 1
        const val PERIOD_YEAR = 2

        // 11 种卡片类型
        const val CARD_HERO = 0
        const val CARD_TOTAL_TIME = 1
        const val CARD_TRACKS_PLAYED = 2
        const val CARD_TOP_ARTIST = 3
        const val CARD_TOP5_ARTISTS = 4
        const val CARD_GENRE_MAP = 5
        const val CARD_HEATMAP = 6
        const val CARD_DAILY_LISTENING = 7
        const val CARD_NIGHT_OWL = 8
        const val CARD_PERSONALITY = 9
        const val CARD_ENDING = 10
        const val CARD_COUNT = 11

        // ===== 每张卡片的渐变色对 (startColor, endColor) — 丰富色调 =====
        data class GradientPair(val start: Int, val end: Int)

        fun cardGradient(position: Int): GradientPair = when (position) {
            // token-audit-exempt-begin 内容数据：音迹 11 张卡片各自的渐变身份色（数据可视化配色）
            CARD_HERO -> GradientPair(0xFF00F5D4.toInt(), 0xFF5B9FD4.toInt())
            CARD_TOTAL_TIME -> GradientPair(0xFFD4A853.toInt(), 0xFFF59E0B.toInt())
            CARD_TRACKS_PLAYED -> GradientPair(0xFF4ADE80.toInt(), 0xFF00F5D4.toInt())
            CARD_TOP_ARTIST -> GradientPair(0xFFCDB6E8.toInt(), 0xFFA78BFA.toInt())
            CARD_TOP5_ARTISTS -> GradientPair(0xFF5B9FD4.toInt(), 0xFF3B82F6.toInt())
            CARD_GENRE_MAP -> GradientPair(0xFFFF6B9D.toInt(), 0xFFEC4899.toInt())
            CARD_HEATMAP -> GradientPair(0xFFFBBF24.toInt(), 0xFFD4A853.toInt())
            CARD_DAILY_LISTENING -> GradientPair(0xFF06B6D4.toInt(), 0xFF00F5D4.toInt())
            CARD_NIGHT_OWL -> GradientPair(0xFF6366F1.toInt(), 0xFF818CF8.toInt())
            CARD_PERSONALITY -> GradientPair(0xFFF43F5E.toInt(), 0xFFFB7185.toInt())
            CARD_ENDING -> GradientPair(0xFFD4A853.toInt(), 0xFFFFD700.toInt())
            else -> GradientPair(0xFF00F5D4.toInt(), 0xFF5B9FD4.toInt())
            // token-audit-exempt-end
        }

        /** 主强调色（单色，用于图表/文字着色） */
        fun cardAccent(position: Int): Int = cardGradient(position).start
    }
}
