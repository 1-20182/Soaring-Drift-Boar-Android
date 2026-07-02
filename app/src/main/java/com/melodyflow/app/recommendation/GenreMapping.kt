package com.melodyflow.app.recommendation

object GenreMapping {

    // Event type → music genre mapping
    val eventTypeToGenre = mapOf(
        "work" to listOf("轻音乐", "古典", "白噪音", "钢琴曲"),
        "leisure" to listOf("流行", "民谣", "爵士", "R&B"),
        "sport" to listOf("电子", "摇滚", "嘻哈", "高BGM"),
        "study" to listOf("古典", "轻音乐", "环境音", "器乐"),
        "sleep" to listOf("轻音乐", "冥想", "大自然", "ASMR"),
        "custom" to listOf("流行", "推荐")
    )

    // Season → music genre mapping
    val seasonToGenre = mapOf(
        "春季" to listOf("民谣", "轻音乐", "流行", "乡村"),
        "夏季" to listOf("电子", "摇滚", "流行", "雷鬼"),
        "秋季" to listOf("爵士", "古典", "民谣", "蓝调"),
        "冬季" to listOf("古典", "流行", "R&B", "圣诞")
    )

    /**
     * 歌手名 → 风格关键词映射（用于 BehaviorReRanker 推断用户常听流派）。
     * 仅收录高频代表性歌手；未命中时降级到 [inferGenreByKeyword] 的全量扫描。
     */
    private val artistKeywordToGenre: Map<String, List<String>> = mapOf(
        "周杰伦" to listOf("流行", "华语", "中国风"),
        "林俊杰" to listOf("流行", "华语"),
        "陈奕迅" to listOf("流行", "粤语"),
        "邓紫棋" to listOf("流行", "华语"),
        "田馥甄" to listOf("流行", "华语", "女声"),
        "毛不易" to listOf("民谣", "华语", "城市民谣"),
        "久石让" to listOf("古典", "轻音乐", "器乐"),
        "坂本龙一" to listOf("古典", "环境音", "钢琴曲"),
        "Yiruma" to listOf("古典", "钢琴曲", "轻音乐"),
        "Adele" to listOf("流行", "灵魂", "女声"),
        "Ed Sheeran" to listOf("流行", "民谣"),
        "Taylor Swift" to listOf("流行", "乡村"),
        "The Beatles" to listOf("摇滚", "经典摇滚"),
        "Coldplay" to listOf("摇滚", "英伦摇滚"),
        "Linkin Park" to listOf("摇滚", "新金属"),
        "Marshmello" to listOf("电子", "EDM"),
        "Alan Walker" to listOf("电子", "EDM"),
        "久石" to listOf("古典", "轻音乐")
    )

    fun getGenresForEventType(eventType: String): List<String> {
        return eventTypeToGenre[eventType] ?: eventTypeToGenre["custom"]!!
    }

    fun getGenresForSeason(season: String): List<String> {
        return seasonToGenre[season] ?: listOf("流行")
    }

    /**
     * 由歌手/专辑名推断风格。优先 [artistKeywordToGenre] 精确匹配，未命中则扫描
     * [eventTypeToGenre] + [seasonToGenre] 的全量关键词（如「钢琴曲」「电子」等）。
     * @return 命中的第一个风格；都未命中返回 null
     */
    fun inferGenre(artist: String?, album: String?): String? {
        if (artist.isNullOrBlank() && album.isNullOrBlank()) return null
        // 1. 精确歌手匹配
        artistKeywordToGenre.entries.firstOrNull { (k, _) ->
            artist?.contains(k, ignoreCase = true) == true
        }?.value?.firstOrNull()?.let { return it }

        // 2. 全量关键词扫描
        val allGenres = eventTypeToGenre.values.flatten() + seasonToGenre.values.flatten()
        return allGenres.firstOrNull { g ->
            (artist?.contains(g, ignoreCase = true) == true) ||
            (album?.contains(g, ignoreCase = true) == true)
        }
    }
}
