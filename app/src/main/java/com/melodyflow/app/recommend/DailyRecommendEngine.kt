package com.melodyflow.app.recommend

import com.melodyflow.app.model.Song
import java.util.Locale

/**
 * 每日推荐排序引擎：本地多信号打分 + 配额交错混排 + 推荐理由。
 *
 * 纯函数（无 IO / 网络 / 不读系统时间），可直接 JVM 单测。
 *
 * 打分口径（本地算法主导，服务端排序只作微弱先验）：
 * - 歌手亲和度 × [WEIGHT_ARTIST]：画像主信号，来自「抽样后的收藏 + 压缩后的加权播放」；
 * - 收藏歌手命中 × [WEIGHT_FAVORITE_ARTIST]：显式收藏比隐式播放更可信；
 * - 收藏专辑命中 × [WEIGHT_FAVORITE_ALBUM]：同专辑口味外溢；
 * - 曲风标签命中 × [WEIGHT_TAG]：覆盖「爱听哪一类」而不只是「爱听谁」；
 * - 服务端位置 × [WEIGHT_SERVER_ORDER]：仅用于同分时区分先后，不左右排序。
 *
 * 权重合计 = 1.00（2026-10-30 重新平衡：显式收藏 0.34 / 隐式播放 0.42）。
 *
 * 2026-11-28「推的歌不对口味 / 重复太多」两处结构性修正（真机取证见
 * `design/RECOMMEND-DIAGNOSIS.md`）：
 * 1. **歌手匹配按「拆分后的单个人」算**（[RecommendKeys.artistParts]）——
 *    真机画像里 `派伟俊`、`派伟俊/mac ova seas`、`派伟俊,mac ova seas` 是三条互相独立的记录，
 *    同一个人被拆成三份，亲和度与歌手配额都跟着失真（一个歌手名字在 30 首里占 7 首仍"没超配额"）。
 * 2. **同曲变体只留一首**（[perTitleQuota]，默认 1）——按 [RecommendKeys.baseTitle] 归一后
 *    《左转灯》《左转灯 (Sped Up)》《左转灯 (Cover …)》算同一首，不再各占一行。
 *
 * 混排：按歌手轮转交错，并受歌手/专辑/同曲配额约束，避免单一歌手或单曲变体刷屏；
 * 候选不足时自动放宽歌手/专辑配额补齐（同曲去重**不放宽** —— 那是质量红线，不是多样性偏好）。
 */
object DailyRecommendEngine {

    /** 歌手亲和度权重——本地算法的主导信号 */
    const val WEIGHT_ARTIST = 0.42

    /** 收藏歌手命中权重 */
    const val WEIGHT_FAVORITE_ARTIST = 0.20

    /** 收藏专辑命中权重 */
    const val WEIGHT_FAVORITE_ALBUM = 0.14

    /**
     * 曲风标签命中权重。
     *
     * 歌手只覆盖「爱听谁」，标签覆盖「爱听哪类」—— 用户收藏了一堆说唱、但也爱听纯音乐钢琴，
     * 光看歌手会把钢琴曲全漏掉。标签分 = 候选歌命中的标签分之和 ÷ 命中数量上限，
     * 避免「标签多的歌」通吃。
     */
    const val WEIGHT_TAG = 0.14

    /** 服务端排列位置权重——刻意压到极小 */
    // 2026-10-27：0.05 → 0.02。候选只有几首时，0.05 的位置差会压过标签维度的 0.0375 分差，
    // 实测把「同时命中两个标签」的歌顶掉了。服务端顺序只该在其它信号同分时区分先后。
    const val WEIGHT_SERVER_ORDER = 0.02

    /**
     * 「每日轮换」抖动权重。
     *
     * 0.08 的量级：比服务端顺序（0.02）大、比收藏专辑（0.14）小 —— 足以让同一档口味的歌
     * 每天/每次手动换一批，但不会把明确偏爱的歌手（0.42 × 亲和度，且画像侧收藏已加重）挤下去。
     *
     * ⚠️ 抖动**不能**当作消除重复的手段：它只打散同分段的顺序，榜首几首（高亲和度）
     * 跨天依旧不动。跨天重复靠 `RecommendHistory`（7 天冷却）解决。
     */
    const val WEIGHT_DAILY_JITTER = 0.08

    /**
     * 「搬运/变体」降权（2026-11-28）。
     *
     * 同一首歌常常同时存在正式版与 `Sped Up` / `Cover` / `Type Beat` / `Remix` 版。
     * 召回侧已经尽量把它们挡掉（[RecommendKeys.isLowQuality]），这里是最后一道：
     * 一旦两者都进了池子，**留正式那一版**。
     *
     * 0.05 的量级：> 服务端顺序 0.02（不会因为搜索结果恰好先出现变体就选中它），
     * < 收藏专辑 0.14（绝不因此压掉真正对口味的结果）。
     */
    const val WEIGHT_VERSION_PENALTY = 0.05

    const val DEFAULT_LIMIT = 30
    const val DEFAULT_PER_ARTIST_QUOTA = 4
    const val DEFAULT_PER_ALBUM_QUOTA = 2

    /** 同一首「基准歌名」最多出现几次（1 = 变体不重复占位） */
    const val DEFAULT_PER_TITLE_QUOTA = 1

    /**
     * 「同一个人」在整张表里最多占多少百分比（按拆分后的每个合作者计）。
     *
     * 用户口径是「同一歌手不超过 10~20%」。**2026-11-28 收紧到 10%**（30 首 → 最多 3 首）：
     * 上一版取 20% 时真机实测正好顶到 6/30，而用户抱怨的第 2 点就是「同一歌手反复出现」，
     * 「刚好等于上限」不算达标 —— 上限只是容忍度，不是目标值。
     *
     * 只算「主歌手」不够：合作曲里 `派伟俊` 常以第二位出现。
     */
    private const val MAX_PERSON_SHARE_PERCENT = 10

    /**
     * 最后兜底阶段允许放宽到多少（仍按合作者计）。
     *
     * 与 [MAX_PERSON_SHARE_PERCENT] 相同 —— 「同一个人最多 3/30」是**结果要求**，
     * 不是「尽量」：放宽这件事只允许发生在**池子里人数不够**的时候（见阶段四的均分兜底）。
     */
    private const val MAX_PERSON_SHARE_PERCENT_EXTENDED = 10

    /**
     * 「同一伙人」上限（占整张表的百分比）。
     *
     * 单人 10% 只治单打独斗的刷屏；`派伟俊 + mac ova seas` 这种几乎每首都合作的组合，
     * 单人各 3 首合起来仍是 6 首 = 20%（核验反馈指出这仍然是「同一伙人反复出现」）。
     * 所以再加一层：**按合作网络聚类**后，同一族在一张表里不超过 15%（30 首 → 4 首）。
     */
    private const val MAX_CLUSTER_SHARE_PERCENT = 15

    /**
     * 写「你常听 X」所需的最低亲和度。
     *
     * 画像已归一化（最偏爱=1.0），0.3 大致是「榜上有名但不靠前」。低于这条线就写「为你挑选」，
     * 不能为了好看硬编一个理由 —— 理由要能解释得通，否则比不给理由更糟。
     */
    private const val ARTIST_REASON_MIN_AFFINITY = 0.3

    fun rank(
        candidates: List<Song>,
        profile: TasteProfile,
        excludedIds: Set<String> = emptySet(),
        limit: Int = DEFAULT_LIMIT,
        perArtistQuota: Int = DEFAULT_PER_ARTIST_QUOTA,
        perAlbumQuota: Int = DEFAULT_PER_ALBUM_QUOTA,
        perTitleQuota: Int = DEFAULT_PER_TITLE_QUOTA,
        /**
         * 当日种子（调用方传 `yyyyMMdd` 的数字形式）。0 = 不轮换（老行为，供单测/兼容）。
         * 同一天内必须恒定，否则缓存与重算结果会打架。
         */
        daySeed: Long = 0L,
    ): List<Song> = rankWithReasons(
        candidates = candidates,
        profile = profile,
        excludedIds = excludedIds,
        limit = limit,
        perArtistQuota = perArtistQuota,
        perAlbumQuota = perAlbumQuota,
        perTitleQuota = perTitleQuota,
        daySeed = daySeed,
    ).map { it.song }

    /**
     * 与 [rank] 同一套排序，但额外吐回「为什么推它」([RecommendReason])。
     *
     * 前端在今日推荐每行下面显示一行小字（`design/RECOMMEND-DIAGNOSIS.md` 的 P3）：
     * 用户能看懂「因为我收藏了这个歌手 / 因为我常听这类」，观感就不再是"随机塞歌"。
     */
    fun rankWithReasons(
        candidates: List<Song>,
        profile: TasteProfile,
        excludedIds: Set<String> = emptySet(),
        limit: Int = DEFAULT_LIMIT,
        perArtistQuota: Int = DEFAULT_PER_ARTIST_QUOTA,
        perAlbumQuota: Int = DEFAULT_PER_ALBUM_QUOTA,
        perTitleQuota: Int = DEFAULT_PER_TITLE_QUOTA,
        daySeed: Long = 0L,
        /**
         * 已经在表里的歌（上层分档补位时传进来）。
         *
         * 用途只有一个：把歌手 / 专辑 / 同曲 / **单人** 四本账一起继承下来。
         * 不传的话，「先按严格排除集排一轮、不够再放宽重排」会让每次重排都从零开始数配额，
         * 跨档累计就突破了上限（真机实测：单人上限 3 首，两档拼起来出现 4 首）。
         */
        pickedSoFar: List<Song> = emptyList(),
        /**
         * 曲风「来源标注」：songId → 它是从哪些曲风歌单里捞出来的。
         *
         * 为什么需要：曲风召回改成走歌单后，歌单里的歌**名字里往往不写曲风字**
         * （「电子合成器浪潮」里的歌名不一定含「电子」），于是引擎给它打 0 标签分、
         * 理由只能写「为你挑选」。把歌单的曲风当**事实标注**带进来，
         * 这些歌才会按曲风正确排序，理由也能写成「电子 · 你常听这类」。
         */
        tagHints: Map<String, Set<String>> = emptyMap(),
        /**
         * 外部传入的「同一伙人」聚类（songId → 族代表）。
         *
         * **必须由调用方一次算好传给所有分档调用**：如果每次调用各自按自己的候选集算，
         * 同一批人在 A 档是一个族、到 B 档被拆成两个族 → 跨档继承的用量被摊薄到不同族上，
         * 上限统计就对不上了（真机实测：cap 4 但结果出现 5）。
         */
        clusterMap: Map<String, String>? = null,
    ): List<RankedSong> {
        if (limit <= 0 || candidates.isEmpty()) return emptyList()

        val artistAffinity = profile.artists.associate { key(it.name) to it.score }
        val favoriteArtists = profile.favoriteArtists.mapTo(HashSet()) { key(it) }
        val favoriteAlbums = profile.favoriteSongs
            .map { key(it.album) }
            .filterTo(HashSet()) { it.isNotEmpty() }
        val tagAffinity = profile.tags.associate { it.name to it.score }

        val total = candidates.size
        val seenIds = HashSet<String>(total)
        val scored = ArrayList<Scored>(total)
        candidates.forEachIndexed { index, song ->
            if (song.id.isBlank() || song.id in excludedIds || !seenIds.add(song.id)) {
                return@forEachIndexed
            }
            // 多歌手串必须拆开比对：`派伟俊/mac ova seas` 里的 `派伟俊` 也是我们认识的歌手
            val partsWithRaw = RecommendKeys.artistPartsWithRaw(song.artist)
            val parts = partsWithRaw.map { it.first }
            val albumKey = key(song.album)
            val orderScore = if (total <= 1) 1.0 else 1.0 - index.toDouble() / (total - 1)

            var affinity = 0.0
            var matchedArtist: String? = null
            var matchedArtistRaw: String? = null
            partsWithRaw.forEach { (part, raw) ->
                val score = artistAffinity[part] ?: 0.0
                if (score > affinity) {
                    affinity = score
                    matchedArtist = part
                    matchedArtistRaw = raw
                }
            }
            val favoriteArtistHit = parts.any { it in favoriteArtists }

            // 标签分：命中标签的亲和度取均值（除以命中数，避免「标签越多分越高」）
            var tagSum = 0.0
            var tagHits = 0
            var bestTag: TasteTag? = null
            if (tagAffinity.isNotEmpty()) {
                val songTags = MusicTagger.tagsOf(song.name, song.album, song.artist) +
                    (tagHints[song.id] ?: emptySet())
                songTags.forEach { tag ->
                    val w = tagAffinity[tag]
                    if (w != null) {
                        tagSum += w
                        tagHits++
                        if (bestTag == null || w > bestTag!!.score) {
                            bestTag = TasteTag(tag, w)
                        }
                    }
                }
            }
            val tagScore = if (tagHits > 0) tagSum / tagHits else 0.0
            val jitter = if (daySeed == 0L) 0.0 else dailyJitter(song.id, daySeed) * WEIGHT_DAILY_JITTER
            val versionPenalty =
                if (RecommendKeys.isVersionVariant(song.name)) WEIGHT_VERSION_PENALTY else 0.0
            val score =
                affinity * WEIGHT_ARTIST +
                    (if (favoriteArtistHit) 1.0 else 0.0) * WEIGHT_FAVORITE_ARTIST +
                    (if (albumKey.isNotEmpty() && albumKey in favoriteAlbums) 1.0 else 0.0) * WEIGHT_FAVORITE_ALBUM +
                    tagScore * WEIGHT_TAG +
                    orderScore * WEIGHT_SERVER_ORDER +
                    jitter -
                    versionPenalty

            val reason = reasonOf(
                song = song,
                matchedArtist = matchedArtist,
                matchedArtistRaw = matchedArtistRaw,
                favoriteArtistHit = favoriteArtistHit,
                favoriteAlbumHit = albumKey.isNotEmpty() && albumKey in favoriteAlbums,
                bestTag = bestTag,
                affinity = affinity,
            )
            val gate = when {
                affinity > 0.0 || favoriteArtistHit ||
                    (albumKey.isNotEmpty() && albumKey in favoriteAlbums) -> 0
                tagHits > 0 || tagHints[song.id].orEmpty().isNotEmpty() -> 1
                else -> 2
            }
            scored += Scored(song, score, index, reason, gate)
        }
        if (scored.isEmpty()) return emptyList()

        // 同分时先排「正式发行」的版本：`歌` 应当排在 `歌 (Sped Up)` / `歌 (Cover …)` 前面，
        // 这样同曲配额留下的就是干净那一版（不引入额外权重，只作为并列时的稳定次序）。
        scored.sortWith(
            compareByDescending<Scored> { it.score }
                .thenBy { if (RecommendKeys.isVersionVariant(it.song.name)) 1 else 0 }
                .thenBy { it.order },
        )

        // 按歌手分组：组顺序即各组最高分歌曲的出现顺序（最偏爱的歌手先出场）。
        // 同时按「质量档位」再分三份 —— 填表时先消化画像相关的那份，再曲风，最后其它。
        val groups = LinkedHashMap<String, ArrayDeque<Scored>>()
        val groupsByGate = arrayOf(
            LinkedHashMap<String, ArrayDeque<Scored>>(),
            LinkedHashMap<String, ArrayDeque<Scored>>(),
            LinkedHashMap<String, ArrayDeque<Scored>>(),
        )
        for (item in scored) {
            // 用「主歌手」（第一个）分组，合作曲不会被拆成两组各占一个配额
            val pk = primaryKey(item.song.artist)
            groups.getOrPut(pk) { ArrayDeque() }.addLast(item)
            groupsByGate[item.gate].getOrPut(pk) { ArrayDeque() }.addLast(item)
        }

        val result = ArrayList<RankedSong>(minOf(limit, scored.size))
        val artistUsed = HashMap<String, Int>()
        val albumUsed = HashMap<String, Int>()
        val titleUsed = HashMap<String, Int>()
        // 「同一个人」出现在多少首里 —— 按**拆分后的每个合作者**计。
        // 用户口径是「同一歌手不超过 10~20%」：光看主歌手不够，说唱/合作曲里
        // `派伟俊` 会以第一位、第二位、第三位反复出现，真机实测按合作者数会占到 26%。
        val personUsed = HashMap<String, Int>()
        // 「同一伙人」（合作网络连通分量）：只按**候选池**里的合作关系算。
        // 单人各 3 首仍可能是"同一伙人"共 6 首（派伟俊 × mac ova seas），所以再兜一层。
        val clusterOf = clusterMap ?: RecommendKeys.clustersOf(candidates)
        val clusterUsed = HashMap<String, Int>()
        val clusterCap = maxOf(1, ceilDiv(limit * MAX_CLUSTER_SHARE_PERCENT, 100))
        fun clusterKeys(song: Song): Set<String> =
            RecommendKeys.clustersOfSong(song, clusterOf)
                .ifEmpty { setOf(primaryKey(song.artist)) }
        // 单人是**独立**上限，不再与 perArtistQuota 取 max —— 否则「歌手配额 4」会把
        // 「同一个人最多 3/30」这条要求直接顶掉（上一版就是这么顶到 6 首的）。
        val personCap = maxOf(1, ceilDiv(limit * MAX_PERSON_SHARE_PERCENT, 100))
        // 继承上一档已经排进去的歌所消耗的配额（歌手 / 专辑 / 同曲 / 单人）
        pickedSoFar.forEach { song ->
            artistUsed[primaryKey(song.artist)] = (artistUsed[primaryKey(song.artist)] ?: 0) + 1
            val albumKey = key(song.album)
            if (albumKey.isNotEmpty()) albumUsed[albumKey] = (albumUsed[albumKey] ?: 0) + 1
            val base = RecommendKeys.baseTitle(song.name)
            if (base.isNotEmpty()) titleUsed[base] = (titleUsed[base] ?: 0) + 1
            RecommendKeys.artistParts(song.artist).forEach { person ->
                personUsed[person] = (personUsed[person] ?: 0) + 1
            }
            clusterKeys(song).forEach { cluster ->
                clusterUsed[cluster] = (clusterUsed[cluster] ?: 0) + 1
            }
        }

        // 池子里一共有多少个不同的人（含合作者）：决定「最后兜底」阶段每人能分到几首
        val distinctPeople = scored.mapNotNull { item ->
            RecommendKeys.artistParts(item.song.artist).firstOrNull()
        }.toHashSet().size.coerceAtLeast(1)

        /** 按歌手轮转交错填表（配额由参数给），返回是否填进了新歌 */
        fun rotate(
            source: Map<String, ArrayDeque<Scored>>,
            artistQuota: Int,
            albumQuota: Int,
            personQuota: Int,
            clusterQuota: Int,
        ) {
            var progressed = true
            while (result.size < limit && progressed) {
                progressed = false
                for (artistKey in source.keys) {
                    if (result.size >= limit) break
                    if ((artistUsed[artistKey] ?: 0) >= artistQuota) continue
                    val queue = source[artistKey] ?: continue
                    val cursor = queue.iterator()
                    while (cursor.hasNext()) {
                        val candidate = cursor.next()
                        val albumKey = key(candidate.song.album)
                        if (albumKey.isNotEmpty() && (albumUsed[albumKey] ?: 0) >= albumQuota) continue
                        // ⚠️ 顺序要紧：先查「同一个人」配额，再 claimTitle。
                        // claimTitle 成功即记账（+1），放在前面会让被后人配额挡下的候选
                        // 把同曲名额白白占掉 —— 之后兜底阶段这些歌就再也进不来了。
                        val people = RecommendKeys.artistParts(candidate.song.artist)
                            .ifEmpty { listOf(artistKey) }
                        if (people.any { (personUsed[it] ?: 0) >= personQuota }) continue
                        val clusters = clusterKeys(candidate.song)
                        if (clusters.any { (clusterUsed[it] ?: 0) >= clusterQuota }) continue
                        if (!claimTitle(candidate.song, titleUsed, perTitleQuota)) continue
                        cursor.remove()
                        result += candidate.toRanked()
                        artistUsed[artistKey] = (artistUsed[artistKey] ?: 0) + 1
                        people.forEach { personUsed[it] = (personUsed[it] ?: 0) + 1 }
                        clusters.forEach { clusterUsed[it] = (clusterUsed[it] ?: 0) + 1 }
                        if (albumKey.isNotEmpty()) {
                            albumUsed[albumKey] = (albumUsed[albumKey] ?: 0) + 1
                        }
                        progressed = true
                        break
                    }
                }
            }
        }

        // 单人上限 = max(配额, 均分)。池子里只有 6 个歌手时，想填满 30 首本来就只能人均 5 首；
        // 有 20 个歌手时 4 首的配额才真正生效。**超过这个上限宁可少几首**（交给上层用补位池补），
        // 也不让一个人把整张表吃掉 —— 真机实测原实现曾经 30 首里 11 首都来自同一个人。
        val artistHardCap = maxOf(perArtistQuota, ceilDiv(limit, groups.size.coerceAtLeast(1)))

        // 阶段一 / 二：按「画像相关 → 曲风 → 其它」三档顺序填充。
        // 每档内部：先按标准配额轮转（交错、限流），不够再逐级放宽歌手配额。
        // 关键点：**上一档没消化完，下一档不开始** —— 否则 30 个陌生歌手各拿 1 首就把表占满，
        // 画像歌手的第 2、3 首永远排不上（真机实测画像命中从 29/30 掉到 2/30）。
        for (gateGroups in groupsByGate) {
            if (result.size >= limit) break
            if (gateGroups.isEmpty()) continue
            val gateHardCap = maxOf(perArtistQuota, ceilDiv(limit, gateGroups.size.coerceAtLeast(1)))
            rotate(gateGroups, perArtistQuota, perAlbumQuota, personCap, clusterCap)
            var relaxedArtistQuota = perArtistQuota
            var relaxedAlbumQuota = perAlbumQuota
            while (result.size < limit && relaxedArtistQuota < gateHardCap) {
                relaxedArtistQuota = minOf(relaxedArtistQuota * 2, gateHardCap)
                relaxedAlbumQuota *= 2
                rotate(gateGroups, relaxedArtistQuota, relaxedAlbumQuota, personCap, clusterCap)
            }
        }

        // 阶段三：再放宽「同一个人」到 20% 并放开专辑配额 —— 池子窄但还没窄到只剩一个人时用。
        if (result.size < limit) {
            val extendedPersonCap = maxOf(personCap, ceilDiv(limit * MAX_PERSON_SHARE_PERCENT_EXTENDED, 100))
            rotate(groups, artistHardCap * 2, Int.MAX_VALUE, extendedPersonCap, clusterCap)
        }

        // 阶段四：最后兜底 —— 放开歌手/专辑配额，但「同一个人」仍按**池子里的人数均分**封顶
        // （池子只有 1 个人时就是 limit，所以不会把独苗用户推荐搞空）。
        // 走到这里还不够，就说明池子真的被排空了 —— 返回少于 limit 首，由上层的补位池去补，
        // **不**用「同一个人刷满整张表」来凑数（那正是用户抱怨的重复感）。
        if (result.size < limit) {
            val evenShare = ceilDiv(limit, distinctPeople)
            val distinctClusters = scored.asSequence()
                .flatMap { clusterKeys(it.song).asSequence() }
                .toHashSet().size.coerceAtLeast(1)
            val evenClusterShare = ceilDiv(limit, distinctClusters)
            // 专辑配额也按「原值 → ×2 → 不限」逐级放开：一上来就不限的话，
            // 「同专辑最多 2 首」会在补位阶段被整张专辑刷掉（单测 per_album_quota 就是这么抓到的）。
            for (albumQuota in intArrayOf(perAlbumQuota, perAlbumQuota * 2, Int.MAX_VALUE)) {
                if (result.size >= limit) break
                rotate(groups, Int.MAX_VALUE, albumQuota, maxOf(personCap, evenShare), maxOf(clusterCap, evenClusterShare))
            }
        }

        return result
    }

    /**
     * 同曲配额计数：拿到名额返回 true 并 +1。
     *
     * 基准歌名为空（纯符号标题）时不参与限制，避免把整批歌判成同一首。
     */
    private fun claimTitle(song: Song, used: HashMap<String, Int>, quota: Int): Boolean {
        if (quota <= 0) return true
        val base = RecommendKeys.baseTitle(song.name)
        if (base.isEmpty()) return true
        val count = used[base] ?: 0
        if (count >= quota) return false
        used[base] = count + 1
        return true
    }

    /**
     * 推荐理由（前端一行小字）。
     *
     * 优先级：显式收藏 > 收藏专辑 > 常听歌手（亲和度 ≥0.5）> 曲风 > 兜底。
     * 语义上「最硬的那个信号」才是诚实的理由 —— 不能给一首冷启动歌写「因为你收藏了 XX」。
     */
    private fun reasonOf(
        song: Song,
        matchedArtist: String?,
        matchedArtistRaw: String? = null,
        favoriteArtistHit: Boolean,
        favoriteAlbumHit: Boolean,
        bestTag: TasteTag?,
        affinity: Double,
    ): RecommendReason {
        val displayArtist = RecommendKeys.displayArtist(song.artist)
        return when {
            favoriteArtistHit -> RecommendReason(
                key = RecommendReason.KEY_FAVORITE_ARTIST,
                label = "你收藏了 ${matchedArtistRaw?.takeIf { it.isNotBlank() } ?: displayArtist}",
            )
            favoriteAlbumHit -> RecommendReason(
                key = RecommendReason.KEY_FAVORITE_ALBUM,
                label = "收藏过《${song.album}》",
            )
            affinity >= ARTIST_REASON_MIN_AFFINITY && matchedArtist != null -> RecommendReason(
                key = RecommendReason.KEY_ARTIST,
                // 理由里必须写「真正命中的那个人」：`娄峻硕/派伟俊` 命中的是派伟俊，
                // 写第一个歌手会变成「你常听 娄峻硕」——用户根本没听过他。
                label = "你常听 ${matchedArtistRaw?.takeIf { it.isNotBlank() } ?: displayArtist}",
            )
            // 画像里有这个人、但亲和度不高 → 「你听过」比「为你挑选」诚实得多
            matchedArtist != null -> RecommendReason(
                key = RecommendReason.KEY_KNOWN,
                label = "你听过 ${matchedArtistRaw?.takeIf { it.isNotBlank() } ?: displayArtist}",
            )
            bestTag != null -> RecommendReason(
                key = RecommendReason.KEY_TAG,
                label = "${bestTag.name} · 你常听这类",
            )
            else -> RecommendReason(key = RecommendReason.KEY_PICK, label = "为你挑选")
        }
    }

    private fun ceilDiv(a: Int, b: Int): Int = (a + b - 1) / b

    /** 归一化歌手/专辑名：忽略首尾空白与大小写差异 */
    private fun key(value: String?): String = value?.trim()?.lowercase(Locale.ROOT).orEmpty()

    /** 分组用的「主歌手」：多歌手串取第一个（`派伟俊/mac ova seas` → `派伟俊`） */
    private fun primaryKey(artist: String?): String =
        RecommendKeys.artistParts(artist).firstOrNull() ?: key(artist)

    /**
     * 当日稳定抖动：同一首歌 + 同一天 → 恒定值（所以当天可缓存、可复现）；
     * 换一天（seed 变化）→ 值整体打散（于是「今日推荐」真的换了一批）。
     *
     * 纯整数哈希（SplitMix 风格），不依赖 Random/时间，返回 [0, 1)。
     */
    private fun dailyJitter(songId: String, daySeed: Long): Double {
        var h = -0x61c8864680b583ebL // FNV-1a 64 起始偏移
        for (ch in songId) {
            h = h xor ch.code.toLong()
            h *= 0x100000001b3L
        }
        var z = h + daySeed * -0x61c8864680b583ebL
        z = (z xor (z ushr 30)) * -0x40a7b892e31b1a47L
        z = (z xor (z ushr 27)) * -0x6b2fb644ecceee15L
        z = z xor (z ushr 31)
        return (z ushr 11).toDouble() / (1L shl 53).toDouble()
    }

    private data class Scored(
        val song: Song,
        val score: Double,
        val order: Int,
        val reason: RecommendReason,
        /**
         * 质量档位（2026-11-28 新增）。曲风召回改走歌单后候选池从 ~150 涨到 ~550，
         * 里头有 300 多个"只在曲风歌单里见过"的歌手。如果让所有歌手平摊轮转，
         * 第一轮就把 30 个位子发给 30 个陌生歌手，画像歌手的第 2、3 首永远排不上
         * （真机实测：画像命中从 29/30 掉到 2/30）。
         *
         * 0 = 画像直接相关（歌手亲和度 / 收藏歌手 / 收藏专辑）
         * 1 = 曲风信号（命中画像标签，或来自对应曲风歌单）
         * 2 = 其它（榜单补位等）
         */
        val gate: Int,
    ) {
        fun toRanked(): RankedSong = RankedSong(song, score, reason)
    }
}

/** 排序结果 + 推荐理由 */
data class RankedSong(val song: Song, val score: Double, val reason: RecommendReason)

/**
 * 推荐理由。`key` 是给前端/日志用的稳定枚举（改名等于改契约），`label` 才是给人看的中文。
 */
data class RecommendReason(val key: String, val label: String) {
    companion object {
        const val KEY_FAVORITE_ARTIST = "fav_artist"
        const val KEY_FAVORITE_ALBUM = "fav_album"
        const val KEY_ARTIST = "artist"

        /** 画像里有这个人但亲和度不高（「你听过 X」） */
        const val KEY_KNOWN = "known"
        const val KEY_TAG = "tag"
        const val KEY_PICK = "pick"

        val PICK = RecommendReason(KEY_PICK, "为你挑选")
    }
}
