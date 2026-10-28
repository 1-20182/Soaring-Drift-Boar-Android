package com.melodyflow.app.recommend

import java.util.Locale

/**
 * 「曲风 / 类型」标签提取器（纯函数，无 IO，可 JVM 单测）。
 *
 * 为什么需要它：推荐原来只有「歌手亲和度」一个维度 —— 爱听 A 歌手就全推 A 歌手，
 * 但用户真正说的是「我最近爱听说唱 / 民谣 / 纯音乐」。曲库数据里**没有 genre 字段**
 * （Song 只有 name/artist/album/source），所以这里用**名称关键词**做类型推断：
 *
 * - 优先匹配歌单名（推荐歌单、收藏歌单名常直接写「民谣」「说唱｜燃」「纯音乐」）；
 * - 其次专辑名、歌名（「XX OST」「动画主题曲」「粤语版」这类信息都在标题里）；
 * - 歌手名只做弱匹配（「某某乐队」→ 摇滚）。
 *
 * 命中即打标，一首歌可同时属于多个标签（「国风 + 说唱」很常见）。
 * 词典顺序无关，长词优先（`acg` 不应吞掉 `acgc` 之类）。
 */
object MusicTagger {

    /** 标签 → 关键词（全部小写；中文按原样匹配） */
    private val DICT: List<Pair<String, List<String>>> = listOf(
        "民谣" to listOf("民谣", "folk", "木吉他", "校园", "旅行", "独立唱作"),
        "说唱" to listOf("说唱", "rap", "嘻哈", "hiphop", "hip-hop", "饶舌", "trap", "rapper"),
        "摇滚" to listOf("摇滚", "rock", "乐队", "band", "朋克", "punk", "金属", "metal", "grunge"),
        "电子" to listOf("电子", "electro", "edm", "dj", "remix", "电音", "house", "synth", "techno"),
        "纯音乐" to listOf("纯音乐", "轻音乐", "器乐", "instrumental", "钢琴曲", "piano", "吉他曲",
            "白噪音", "助眠", "学习", "专注", "bgm", "背景音乐"),
        "国风" to listOf("国风", "古风", "戏腔", "京剧", "昆曲", "琵琶", "二胡", "古筝", "汉服"),
        "ACG" to listOf("acg", "二次元", "动漫", "动画", "番剧", "游戏", "ost", "原声", "vocaloid",
            "初音", "galgame", "同人"),
        "日系" to listOf("日语", "日系", "jpop", "j-pop", "日本", "和风"),
        "韩系" to listOf("韩语", "韩系", "kpop", "k-pop", "韩国", "korea"),
        "欧美" to listOf("欧美", "英文", "english", "billboard", "us pop", "west"),
        "粤语" to listOf("粤语", "港乐", "cantopop", "广东话", "tvb"),
        "爵士" to listOf("爵士", "jazz", "蓝调", "blues", "soul", "灵魂乐", "bossa"),
        "古典" to listOf("古典", "classical", "交响", "奏鸣曲", "协奏曲", "巴赫", "莫扎特", "贝多芬"),
        "影视" to listOf("影视", "电影", "电视剧", "主题曲", "插曲", "片尾曲", "综艺"),
        "燃系" to listOf("燃", "战斗", "热血", "高燃", "健身", "跑步", "鼓点", "史诗"),
        "治愈" to listOf("治愈", "放松", "舒缓", "安静", "深夜", "睡前", "雨天", "咖啡", "lofi"),
        "怀旧" to listOf("怀旧", "经典", "老歌", "90后", "80后", "回忆", "金曲", "千禧"),
        "流行" to listOf("流行", "pop", "热歌", "抖音", "热播", "hits", "榜单"),
    )

    /** 单次收藏计入的标签权重（相对一次播放） */
    const val FAVORITE_WEIGHT = 3.0

    /** 画像里最多保留多少个标签 */
    const val MAX_TAGS = 8

    /**
     * 从若干文本里提取标签集合。
     *
     * @param texts 歌名 / 专辑名 / 歌手名 / 歌单名（可空）
     */
    fun tagsOf(vararg texts: String?): Set<String> {
        if (texts.isEmpty()) return emptySet()
        val hay = buildString {
            texts.forEach { t ->
                if (!t.isNullOrBlank()) {
                    append(t.lowercase(Locale.ROOT)).append(' ')
                }
            }
        }
        if (hay.isBlank()) return emptySet()
        val out = LinkedHashSet<String>(4)
        DICT.forEach { (tag, words) ->
            if (words.any { hay.contains(it) }) out += tag
        }
        return out
    }

    /**
     * 聚合标签画像。
     *
     * @param samples 每条 = (文本集合, 权重)。收藏给 [FAVORITE_WEIGHT]，播放给分桶加权次数。
     * @return 归一化到 (0,1] 的标签列表，按分数降序，最多 [MAX_TAGS] 个。
     */
    fun aggregate(samples: List<Pair<Set<String>, Double>>): List<TasteTag> {
        if (samples.isEmpty()) return emptyList()
        val raw = LinkedHashMap<String, Double>()
        samples.forEach { (tags, weight) ->
            if (weight <= 0.0) return@forEach
            tags.forEach { tag ->
                raw[tag] = (raw[tag] ?: 0.0) + weight
            }
        }
        val max = raw.values.maxOrNull() ?: return emptyList()
        if (max <= 0.0) return emptyList()
        return raw.entries
            .sortedByDescending { it.value }
            .take(MAX_TAGS)
            .map { TasteTag(name = it.key, score = it.value / max) }
    }
}
