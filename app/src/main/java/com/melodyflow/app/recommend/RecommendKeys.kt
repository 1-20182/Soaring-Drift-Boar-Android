package com.melodyflow.app.recommend

import com.melodyflow.app.model.Song
import java.util.Locale

/**
 * 推荐链路的文本归一化与「这是不是一首正经歌」判定（纯函数，无 IO，可 JVM 单测）。
 *
 * 为什么需要它（2026-11-28 真机取证结论，见 `design/RECOMMEND-DIAGNOSIS.md`）：
 *
 * 1. **歌手字段是多歌手拼接串**（`派伟俊/mac ova seas`、`无实物艺术团/郭一凡`），
 *    画像与配额都把它当成一个独立歌手 → 同一个人被拆成好几份、亲和度被摊薄，
 *    召回还拿这个复合串去当搜索关键词（"无实物艺术团/郭一凡"）。
 *    这里统一按分隔符拆成「真实歌手」列表。
 * 2. **同一首歌的变体满天飞**：真机第一次生成的 30 首里，《左转灯》以
 *    `Sped Up` / 重复条目 / `Cover 派伟俊` / `[Free] Type Beat` / `Mushup` 出现 6 次。
 *    只按 `song.id` 去重救不了 —— 变体的 id 本来就不同。所以需要：
 *    - [baseTitle]：剥掉括号里的版本尾巴，把变体归到同一个「基准歌名」；
 *    - [isLowQuality]：把翻唱 / 加速 / Type Beat / 伴奏 / 铃声这类**搬运产物**挡在召回之外。
 *
 * 注意：这里的判定刻意「宁可错杀搬运，不误杀正式作品」——版本标记只认非正式发行的词
 * （cover / sped up / type beat / 伴奏 / 铃声 …）；`live` / `acoustic` / `remaster`
 * 这类正式发行版本**不算**垃圾，保留。
 */
object RecommendKeys {

    /** 多歌手分隔符：`A/B`、`A、B`、`A & B`、`A;B`、`A×B`、`A feat. B` */
    private val ARTIST_SEPARATORS = Regex("""[/／,，;；、&＆×]""")

    /** `feat.` / `ft.` 之后的部分单独算一个合作歌手（不要整段丢掉，很多歌是大牌歌手 feat. 新人） */
    private val FEAT_PATTERN = Regex("""(?i)\b(feat|ft)\.?\s+""")

    /** 歌名里的 `feat. XXX` 尾巴（含括号形式）：同一首合作曲常有多种写法 */
    private val FEAT_TAIL = Regex("(?i)\\s*[(\\[]?\\s*(feat|ft)\\.?\\s.*$")

    /** 专辑名里的搬运标记（`COVER-ZRZ` / `[Free] … Type Beat` / `伴奏合辑`） */
    private val ALBUM_JUNK = listOf("[free]", "cover", "翻唱", "伴奏", "铃声", "type beat", "karaoke")

    private val VERSION_MARKERS = listOf(
        "cover", "翻唱", "remix", "remix版", "sped up", "slowed", "speed up", "加速版", "慢速版",
        "type beat", "mashup", "mushup", "medley", "串烧", "伴奏", "karaoke", "instrumental version",
        "dj版", "铃声", "手机铃声", "改编版", "同人版", "8d", "reverb", "[free]", "免费beat",
        "demo版", "片段",
    )

    /**
     * 歌手串 → 归一化后的歌手名列表（小写、去空白、去重、保序）。
     *
     * `"派伟俊/mac ova seas"` → `["派伟俊", "mac ova seas"]`
     * `"周杰伦 feat. 某新人"` → `["周杰伦", "某新人"]`
     */
    fun artistParts(artist: String?): List<String> = artistPartsWithRaw(artist).map { it.first }

    /**
     * 同 [artistParts]，但同时给出「原样写的名字」——推荐理由要显示 `Mac Ova Seas`
     * 而不是小写 key，否则用户看到的是一串被压低的英文。
     */
    fun artistPartsWithRaw(artist: String?): List<Pair<String, String>> {
        if (artist.isNullOrBlank()) return emptyList()
        val out = LinkedHashMap<String, String>(4)
        artist.split(ARTIST_SEPARATORS).forEach { raw ->
            val featSplit = FEAT_PATTERN.split(raw.trim())
            featSplit.forEach { piece ->
                val clean = normalizeArtist(piece)
                if (clean.isNotEmpty()) out.putIfAbsent(clean, piece.trim())
            }
        }
        return out.map { it.key to it.value }
    }

    /** 单歌手归一化：trim + 小写（画像 key 与歌手匹配必须同口径） */
    fun normalizeArtist(value: String?): String =
        value?.trim()?.lowercase(Locale.ROOT).orEmpty()

    /**
     * 这首歌的歌手列表里是否有 [query] 这个人。
     *
     * 用「含」而不是「等」：`洛天依Official` 应当命中 `洛天依`，`Mili` 应当命中 `mili`。
     * 但要求长度 ≥2，避免 `a` 这种单字母歌手把半个曲库都算命中。
     */
    fun artistMatches(artist: String?, query: String): Boolean {
        val q = normalizeArtist(query)
        if (q.length < 2) return false
        return artistParts(artist).any { part ->
            part == q || part.contains(q) || (part.length >= 2 && q.contains(part))
        }
    }

    /**
     * 「同一伙人」聚类：把**经常一起出现在同一首歌里**的歌手并成一族。
     *
     * 为什么需要（核验反馈，2026-11-28）：`派伟俊` 与 `mac ova seas` 几乎每首都合作，
     * 分别限 3 首 → 合起来仍是 6 首（20%），用户听到的还是"同一伙人反复出现"。
     * 只按单人计数治不了这种团伙式刷屏。
     *
     * 做法：并查集 —— 同一首歌里出现的歌手两两相交（传递闭包）。
     * 只用**候选池**来算：池子里没有的合作关系不该影响今天的配额。
     *
     * @return 歌手（归一化小写）→ 该族代表（字典序最小的成员，稳定可复现）
     */
    fun clustersOf(songs: List<Song>): Map<String, String> {
        val parent = HashMap<String, String>()
        fun find(x: String): String {
            var cur = x
            while (true) {
                val p = parent[cur] ?: return cur
                if (p == cur) return cur
                cur = p
            }
        }
        fun union(a: String, b: String) {
            val ra = find(a)
            val rb = find(b)
            if (ra == rb) return
            // 稳定合并：字典序小的当代表，保证同一批候选每次算出的族一致
            if (ra < rb) parent[rb] = ra else parent[ra] = rb
        }
        songs.forEach { song ->
            val parts = artistParts(song.artist)
            if (parts.isEmpty()) return@forEach
            parts.forEach { parent.putIfAbsent(it, it) }
            val head = parts.first()
            parts.drop(1).forEach { union(head, it) }
        }
        // 压平 + 路径压缩
        return parent.keys.associateWith { find(it) }
    }

    /** 这首歌属于哪些「伙」（去重后的族代表） */
    fun clustersOfSong(song: Song, clusterOf: Map<String, String>): Set<String> =
        artistParts(song.artist).mapTo(LinkedHashSet()) { clusterOf[it] ?: it }

    /** 歌名里的第一个歌手（用于拼推荐理由「你常听 XX」） */
    fun displayArtist(artist: String?): String =
        artist.orEmpty().split(ARTIST_SEPARATORS).firstOrNull()?.trim().orEmpty()

    private val BRACKETS = listOf(
        Regex("""\([^()]*\)"""),
        Regex("""\[[^\[\]]*]"""),
        Regex("""【[^【】]*】"""),
        Regex("""（[^（）]*）"""),
    )

    private val PUNCT = Regex("""[\s\-–—_.,，。、;；:：!！?？'"“”‘’·•*+&＆/／|·…~]+""")

    /**
     * 歌名基准化：去掉**所有**括注（版本/合作/语言标注都在括号里）+ 标点空白。
     *
     * - `左转灯 (1000 Times+1) (Sped Up)` → `左转灯`
     * - `左转灯 (Cover 派伟俊 & mac ova seas)` → `左转灯`
     * - `晴天（Live）` → `晴天`
     *
     * 用途：同一首歌的不同变体必须在表里只出现一次（真机 30 首里曾有 6 首是《左转灯》变体）。
     */
    fun baseTitle(name: String?): String {
        if (name.isNullOrBlank()) return ""
        var s = name.lowercase(Locale.ROOT).trim()
        // ① 先砍「歌名 - 版本」的尾巴（`晴天 - Remastered` / `晴天 - Live`）。
        //    只在有空格的连字符处砍：`群可-Melody Remix-（…）` 这种中文标题里的连字符不算分隔。
        listOf(" - ", " – ", " — ").forEach { sep ->
            val idx = s.indexOf(sep)
            if (idx > 0) s = s.substring(0, idx)
        }
        // ② 砍掉 `feat. 合作者` 尾巴：`Forget it （feat. Mac Ova Seas）` 与
        //    `Forget it Feat.SETI` 是同一首（真机表里两首都出现过，靠这一步归一）
        s = FEAT_TAIL.replace(s, " ")
        // ③ 反复剥括号：`(a) (b)` 一层层来
        repeat(3) {
            BRACKETS.forEach { regex -> s = s.replace(regex, " ") }
        }
        // 剥完括号还常留一个「XX版」尾巴（`晴天 现场版` 不好剥，至少把连字符段去掉）
        s = PUNCT.replace(s, "")
        return s
    }

    /** 标题是不是「非正式发行」变体（翻唱/加速/Type Beat/伴奏…） */
    fun isVersionVariant(name: String?): Boolean {
        if (name.isNullOrBlank()) return false
        val lower = name.lowercase(Locale.ROOT)
        if (VERSION_MARKERS.any { lower.contains(it) }) return true
        // 「DJ 阿 lo 版」这类土味改编：`dj` 后面跟任意东西再带「版」都算搬运
        // （真机抓到 `有我呢 (DJ阿lo版)` 与正式版同时出现在表里）
        return lower.contains("dj") && lower.contains("版")
    }

    /**
     * 这首候选值不值得进推荐池。
     *
     * 真机证据：歌手名搜索会连带返回 `<歌名> (Cover XXX)`、`[Free] XXX Type Beat`、
     * `XXX (Sped Up)` 等搬运产物 —— 它们既是「不对口味」的元凶，也是「重复太多」的元凶
     * （同一首歌的 6 个变体各占一行）。这类一律不进池。
     */
    fun isLowQuality(song: Song): Boolean {
        if (song.name.isBlank() || song.id.isBlank()) return true
        if (isVersionVariant(song.name)) return true
        val album = song.album.lowercase(Locale.ROOT)
        // 专辑名也会出卖搬运：真机里出现过 `album=COVER-ZRZ` / `[Free] XXX Type Beat`
        return ALBUM_JUNK.any { album.contains(it) }
    }
}
