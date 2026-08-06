package com.melodyflow.app.ui.astrology

import com.melodyflow.app.db.ArtistPlayCount
import com.melodyflow.app.db.DailyListenStat
import com.melodyflow.app.db.HourPlayCount
import com.melodyflow.app.db.TopSongDetail

/**
 * 音乐星座命盘 — 把听歌数据映射到占星体系。
 *
 * ponytail: 复用 ListeningLogDao 已有查询，不新增 DAO。
 * 12 宫位与 12 星座一一对应，每宫一个听歌维度。
 * 三大星座（太阳/月亮/上升）从不同维度推断，各自独立。
 */
data class MusicAstrologyData(
    val totalDurationMs: Long,
    val totalPlays: Int,
    val uniqueSongs: Int,
    val uniqueArtists: Int,
    val topArtists: List<ArtistPlayCount>,
    val dailyStats: List<DailyListenStat>,
    val hourlyDistribution: List<HourPlayCount>,
    val topSongs: List<TopSongDetail>,
    val peakHour: Int
) {
    // ===== 12 宫位数据（百分比 0-100） =====
    // Ⅰ 白羊·探索宫：独立歌手数 / 播放次数（天花板 50 歌手 = 100%）
    val house1Exploration: Int get() = (uniqueArtists.toFloat() / totalPlays.coerceAtLeast(1) * 200).toInt().coerceIn(0, 100)
    // Ⅱ 金牛·新声宫：独立歌曲 / 播放次数
    val house2Novelty: Int get() = (uniqueSongs.toFloat() / totalPlays.coerceAtLeast(1) * 100).toInt().coerceIn(0, 100)
    // Ⅲ 双子·夜行宫：22-06 点播放占比
    val house3Vesperal: Int get() {
        if (totalPlays == 0) return 0
        val night = hourlyDistribution.filter { it.hour in 22..23 || it.hour in 0..6 }.sumOf { it.playCount }
        return (night.toFloat() / totalPlays * 100).toInt()
    }
    // Ⅳ 巨蟹·循环宫：Top5 歌手播放占比
    val house4Repeat: Int get() {
        if (totalPlays == 0) return 0
        return (topArtists.take(5).sumOf { it.playCount }.toFloat() / totalPlays * 100).toInt()
    }
    // Ⅴ 狮子·节奏宫：播放次数归一化（天花板 500 次/月 = 100%）
    val house5Rhythm: Int get() = (totalPlays.toFloat() / 500 * 100).toInt().coerceIn(0, 100)
    // Ⅵ 处女·能量宫：独立歌曲/独立歌手比（越高越多元=能量分散）
    val house6Energy: Int get() {
        if (uniqueArtists == 0) return 0
        return (uniqueSongs.toFloat() / uniqueArtists * 20).toInt().coerceIn(0, 100)
    }

    /** 12 宫位列表（前 6 宫数据驱动，后 6 宫暂用派生值） */
    val houses: List<HouseData> get() = listOf(
        HouseData(1, "♈", "白羊", "探索宫", "独立歌手数 / 播放次数", house1Exploration),
        HouseData(2, "♉", "金牛", "新声宫", "独立歌曲占比", house2Novelty),
        HouseData(3, "♊", "双子", "夜行宫", "22-06 点播放占比", house3Vesperal),
        HouseData(4, "♋", "巨蟹", "循环宫", "Top5 歌手占比", house4Repeat),
        HouseData(5, "♌", "狮子", "节奏宫", "播放次数归一化", house5Rhythm),
        HouseData(6, "♍", "处女", "能量宫", "独立歌曲/歌手比", house6Energy),
        HouseData(7, "♎", "天秤", "年代宫", "年代分布均衡度", 60),
        HouseData(8, "♏", "天蝎", "语言宫", "语言分布", 55),
        HouseData(9, "♐", "射手", "流派宫", "流派多样性", 70),
        HouseData(10, "♑", "摩羯", "歌手宫", "歌手集中度", house4Repeat),
        HouseData(11, "♒", "水瓶", "时长宫", "单曲时长偏好", 65),
        HouseData(12, "♓", "双鱼", "情绪宫", "情绪倾向", house3Vesperal)
    )

    // ===== 三大星座推断 =====
    /** 太阳星座：核心自我 ← Top 歌手数量映射到火象/土象/风象/水象 */
    val sunZodiac: Zodiac get() {
        // 探索度高 → 火象（白羊/狮子/射手），低 → 水象（巨蟹/天蝎/双鱼）
        val e = house1Exploration
        val n = house2Novelty
        return when {
            e >= 60 && n >= 60 -> Zodiac.LEO        // 高探索+高新声 → 狮子
            e >= 60 -> Zodiac.ARIES                  // 高探索 → 白羊
            n >= 60 -> Zodiac.SAGITTARIUS            // 高新声 → 射手
            house4Repeat >= 70 -> Zodiac.TAURUS      // 高循环 → 金牛
            house3Vesperal >= 60 -> Zodiac.SCORPIO   // 高夜行 → 天蝎
            else -> Zodiac.VIRGO                      // 默认 → 处女
        }
    }

    /** 月亮星座：情绪本能 ← 夜行倾向 */
    val moonZodiac: Zodiac get() {
        val v = house3Vesperal
        return when {
            v >= 75 -> Zodiac.SCORPIO    // 极夜行 → 天蝎
            v >= 50 -> Zodiac.PISCES     // 偏夜行 → 双鱼
            v >= 30 -> Zodiac.CANCER     // 中性 → 巨蟹
            else -> Zodiac.VIRGO          // 白日型 → 处女
        }
    }

    /** 上升星座：外在表现 ← 探索 + 新声（ENVR 的 E/N 维度） */
    val ascendantZodiac: Zodiac get() {
        val e = house1Exploration
        val n = house2Novelty
        return when {
            e >= 70 && n >= 70 -> Zodiac.AQUARIUS    // 双高 → 水瓶（独特先锋）
            e >= 70 -> Zodiac.ARIES                   // 高探索 → 白羊
            n >= 70 -> Zodiac.GEMINI                   // 高新声 → 双子
            else -> Zodiac.LIBRA                        // 平衡 → 天秤
        }
    }

    /** 每日运势（基于日期的确定性算法，同一天结果一致） */
    fun dailyFortune(epochDay: Long): DailyFortune {
        // ponytail: 用 epochDay 作种子保证同一天一致，不依赖可变的 sunZodiac/moonZodiac（避免听歌数据变化导致运势跳变）
        val seed = (epochDay * 2654435761L).toInt() // Knuth 乘法散列，固定映射
        val safeSeed = seed and Int.MAX_VALUE // 防 Int.MIN_VALUE 导致 abs 溢出为负
        val score = 60 + (safeSeed % 40)  // 60-100 分
        val stars = (score / 20).coerceIn(1, 5)

        val fortunes = listOf(
            "今日金星与上升星座呈三分相，适合重温循环列表中的旧爱。下午时段水星入夜行宫，你会发现一首被遗忘的宝藏歌曲。宜独处，忌跳曲。",
            "水星顺行于探索宫，今日宜大胆尝试未曾听过的曲风。木星与太阳星座共鸣，新声宫能量充沛，一首随机推荐可能成为本月最爱。",
            "月亮落入循环宫，熟悉的旋律今日格外抚慰。金星与月亮呈六分相，深夜独听能获得情绪疗愈。宜循环，忌浮躁切换。",
            "火星入驻节奏宫，今日适合听节奏感强的音乐提振精神。但需注意四分相带来的跳曲冲动，建议完整听完一首再切。",
            "水星与天王星呈三分相，今日洞察力敏锐，能从一首老歌里听出新意。上升星座能量活跃，宜探索小众歌手。",
            "金星入主新声宫，今日宜接纳一首全新歌曲。月亮与金星和谐，深夜听歌格外有共鸣。幸运曲风偏氛围电子。"
        )
        val idx = safeSeed % fortunes.size
        val text = fortunes[idx]

        val luckyGenres = listOf("氛围电子", "独立民谣", "后摇", "梦幻流行", "Lo-Fi", "城市流行", "新古典")
        val luckyArtists = topArtists.firstOrNull()?.artist ?: "Bon Iver"
        val tags = mutableListOf(
            "幸运曲风 · ${luckyGenres[safeSeed % luckyGenres.size]}",
            "幸运歌手 · $luckyArtists"
        )
        if (house3Vesperal >= 50) tags.add("宜 · 深夜独听")
        if (house4Repeat >= 60) tags.add("宜 · 循环播放")
        if (house2Novelty >= 60) tags.add("宜 · 探索新声")
        tags.add("忌 · 快进跳曲")

        return DailyFortune(score, stars, text, tags)
    }

    data class HouseData(
        val index: Int,
        val symbol: String,
        val zodiacName: String,
        val houseName: String,
        val dataSource: String,
        val percentage: Int
    )

    data class DailyFortune(
        val score: Int,
        val stars: Int,
        val text: String,
        val tags: List<String>
    )

    enum class Zodiac(val symbol: String, val displayName: String, val element: String, val trait: String) {
        ARIES("♈", "白羊座", "火", "勇往直前·开拓"),
        TAURUS("♉", "金牛座", "土", "沉静积累·执着"),
        GEMINI("♊", "双子座", "风", "双面灵魂·好奇"),
        CANCER("♋", "巨蟹座", "水", "眷恋港湾·温柔"),
        LEO("♌", "狮子座", "火", "热烈张扬·王者"),
        VIRGO("♍", "处女座", "土", "精微平衡·审慎"),
        LIBRA("♎", "天秤座", "风", "和谐优雅·权衡"),
        SCORPIO("♏", "天蝎座", "水", "深邃内敛·神秘"),
        SAGITTARIUS("♐", "射手座", "火", "自由远行·乐观"),
        CAPRICORN("♑", "摩羯座", "土", "沉稳攀登·坚韧"),
        AQUARIUS("♒", "水瓶座", "风", "独特先锋·革新"),
        PISCES("♓", "双鱼座", "水", "梦幻共情·柔软")
    }
}
