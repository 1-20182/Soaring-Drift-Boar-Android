package com.melodyflow.app.recommend

import com.melodyflow.app.model.Song
import java.util.Locale

/**
 * 「尝点新东西」的三档分类。**顺序即展示顺序**（熟悉 → 同类曲风 → 全新）。
 *
 * [key] 会原样下发给前端（`why` 字段），**改名等于改前端契约**。
 */
enum class ExploreReason(val key: String, val label: String) {
    FAMILIAR("familiar", "熟悉的歌手"),
    ADJACENT("adjacent", "同类曲风 · 新人"),
    FRESH("fresh", "全新发现"),
}

/** 一首探索结果 + 它为什么被推给你。 */
data class ExplorePick(val song: Song, val reason: ExploreReason)

/** 一批探索结果（[candidateCount] 只用于日志/诊断）。 */
data class ExploreBatch(
    val picks: List<ExplorePick>,
    val candidateCount: Int = 0,
) {
    /** 各档实际条数（可能因候选不足而少于配额）。 */
    fun counts(): Map<ExploreReason, Int> {
        val out = LinkedHashMap<ExploreReason, Int>()
        ExploreReason.entries.forEach { reason ->
            out[reason] = picks.count { it.reason == reason }
        }
        return out
    }

    /** 整表顺序（熟悉 → 同类曲风 → 全新），播放全部/入队用。 */
    fun songs(): List<Song> = picks.map { it.song }
}

/**
 * 「尝点新东西」：**按档位配额**而不是按总分排序 —— 这是它和「今日推荐」的根本区别。
 *
 * 今日推荐是"你爱听什么就多给你什么"（收敛口味），尝新是"刻意留位置给没听过的东西"
 * （对抗信息茧房）。所以这里先分档、再按档位名额取歌：
 *
 * | 档位 | 配额 | 判定 |
 * |---|---|---|
 * | 熟悉 | 40% | 歌手在画像里（听过/收藏过）或专辑在收藏专辑里 —— 但歌本身没听过、没收藏 |
 * | 同类曲风 · 新人 | 40% | 歌手**不在**画像里，但曲风标签命中你的画像（换个不认识的人唱你爱听的类型）|
 * | 全新发现 | 20% | 歌手不在画像里、标签也不命中（纯粹给你换个世界）|
 *
 * 某一档候选不够时，从其它档的余量按分数补齐（宁缺不硬凑同一个人）。
 * 纯函数：无 IO / 无时间，[seed] 决定档内打散顺序 → 同 seed 可复现，便于单测。
 */
object ExploreEngine {

    const val RATIO_FAMILIAR = 0.40
    const val RATIO_ADJACENT = 0.40
    const val RATIO_FRESH = 0.20

    /** 同一歌手/专辑的出场上限：尝新的意义是"换人"，不能让一个人刷满一档 */
    const val DEFAULT_PER_ARTIST_QUOTA = 2
    const val DEFAULT_PER_ALBUM_QUOTA = 2

    /** 打分构成（档内排序用：档位已决定"要不要给你"，分数只决定"先给你哪首"） */
    private const val W_ARTIST = 0.45
    private const val W_TAG = 0.40
    private const val W_FAVORITE_ALBUM = 0.15

    /** 档内打散权重：让每次「换一批」在同等口味分里换一组，而不是原样重排 */
    private const val W_SHUFFLE = 0.35

    fun plan(
        candidates: List<Song>,
        profile: TasteProfile,
        excludedIds: Set<String> = emptySet(),
        limit: Int = 24,
        seed: Long = 0L,
        /** 同一歌手最多出几首（默认 2）：真机第一版漏了配额，"熟悉"档 15 首只来自 3 个歌手 */
        perArtistQuota: Int = DEFAULT_PER_ARTIST_QUOTA,
        /** 同一专辑最多出几首 */
        perAlbumQuota: Int = DEFAULT_PER_ALBUM_QUOTA,
    ): ExploreBatch {
        if (limit <= 0 || candidates.isEmpty()) return ExploreBatch(emptyList(), candidates.size)

        val artistAffinity = profile.artists.associate { key(it.name) to it.score }
        val favoriteAlbums = profile.favoriteSongs
            .map { key(it.album) }
            .filterTo(HashSet()) { it.isNotEmpty() }
        val tagAffinity = profile.tags.associate { it.name to it.score }

        val seen = HashSet<String>(candidates.size)
        val buckets = LinkedHashMap<ExploreReason, MutableList<Scored>>()
        ExploreReason.entries.forEach { buckets[it] = ArrayList() }

        candidates.forEach { song ->
            if (song.id.isBlank() || song.id in excludedIds || !seen.add(song.id)) return@forEach

            val artistKey = key(song.artist)
            val albumKey = key(song.album)
            val affinity = artistAffinity[artistKey] ?: 0.0
            val albumHit = if (albumKey.isNotEmpty() && albumKey in favoriteAlbums) 1.0 else 0.0

            var tagSum = 0.0
            var tagHits = 0
            if (tagAffinity.isNotEmpty()) {
                MusicTagger.tagsOf(song.name, song.album, song.artist).forEach { tag ->
                    tagAffinity[tag]?.let {
                        tagSum += it
                        tagHits++
                    }
                }
            }
            val tagScore = if (tagHits > 0) tagSum / tagHits else 0.0

            val reason = when {
                // 熟悉：歌手在画像里（听过/收藏过）或命中了收藏专辑
                affinity > 0.0 || albumHit > 0.0 -> ExploreReason.FAMILIAR
                // 同类曲风：人不认识，但类型对味
                tagHits > 0 -> ExploreReason.ADJACENT
                // 全新：人和类型都不在画像里
                else -> ExploreReason.FRESH
            }

            val taste = affinity * W_ARTIST + tagScore * W_TAG + albumHit * W_FAVORITE_ALBUM
            val shuffle = jitter(song.id, seed) * W_SHUFFLE
            buckets.getValue(reason) += Scored(song, taste + shuffle, taste, reason)
        }

        val quotas = LinkedHashMap<ExploreReason, Int>()
        quotas[ExploreReason.FAMILIAR] = (limit * RATIO_FAMILIAR).toInt()
        quotas[ExploreReason.ADJACENT] = (limit * RATIO_ADJACENT).toInt()
        quotas[ExploreReason.FRESH] = limit - quotas.getValue(ExploreReason.FAMILIAR) -
            quotas.getValue(ExploreReason.ADJACENT)

        val picks = ArrayList<ExplorePick>(limit)
        val leftovers = ArrayList<Scored>()
        val taken = HashSet<String>(limit)

        // 全局配额：跨档一起算 —— 不然"熟悉档 2 首 + 同类档 2 首"还是同一个人
        val artistUsed = HashMap<String, Int>()
        val albumUsed = HashMap<String, Int>()

        fun canTake(item: Scored, enforce: Boolean): Boolean {
            if (!enforce) return true
            val artist = key(item.song.artist)
            if (artist.isNotEmpty() && (artistUsed[artist] ?: 0) >= perArtistQuota) return false
            val album = key(item.song.album)
            if (album.isNotEmpty() && (albumUsed[album] ?: 0) >= perAlbumQuota) return false
            return true
        }

        fun take(item: Scored) {
            if (!taken.add(item.song.id)) return
            picks += ExplorePick(item.song, item.reason)
            val artist = key(item.song.artist)
            if (artist.isNotEmpty()) artistUsed[artist] = (artistUsed[artist] ?: 0) + 1
            val album = key(item.song.album)
            if (album.isNotEmpty()) albumUsed[album] = (albumUsed[album] ?: 0) + 1
        }

        buckets.forEach { (reason, list) ->
            list.sortWith(compareByDescending<Scored> { it.score }.thenBy { it.song.id })
            val quota = (quotas[reason] ?: 0).coerceAtLeast(0)
            var filled = 0
            for (item in list) {
                if (filled >= quota || picks.size >= limit) break
                if (!canTake(item, enforce = true)) continue
                take(item)
                filled++
            }
            for (item in list) if (item.song.id !in taken) leftovers += item
        }

        // 补齐一：**按档位轮流补**，而不是让某一档把空缺全吃掉。
        // 真机第一版是"按口味分补齐"，结果「同类曲风」只有 2 首候选时，缺的 13 个名额
        // 全被「全新」吃掉（6/2/16），等于把配比变成了"主要听陌生人"。
        if (picks.size < limit && leftovers.isNotEmpty()) {
            val byReason = LinkedHashMap<ExploreReason, MutableList<Scored>>()
            ExploreReason.entries.forEach { reason ->
                byReason[reason] = leftovers
                    .filter { it.reason == reason }
                    .sortedWith(compareByDescending<Scored> { it.taste }.thenBy { it.song.id })
                    .toMutableList()
            }
            var progressed = true
            while (picks.size < limit && progressed) {
                progressed = false
                for (reason in ExploreReason.entries) {
                    if (picks.size >= limit) break
                    val queue = byReason[reason] ?: continue
                    while (queue.isNotEmpty()) {
                        val item = queue.removeAt(0)
                        if (item.song.id in taken || !canTake(item, enforce = true)) continue
                        take(item)
                        progressed = true
                        break
                    }
                }
            }
        }
        // 补齐二：实在凑不满（冷启动 / 网络差）才松开配额 —— 空页面比"同一个歌手三首"更糟
        if (picks.size < limit) {
            for (item in leftovers) {
                if (picks.size >= limit) break
                take(item)
            }
        }

        // 按档位重排输出顺序（熟悉 → 同类曲风 → 全新），前端分组渲染时不需要再排
        picks.sortBy { it.reason.ordinal }
        return ExploreBatch(picks, candidates.size)
    }

    private fun key(value: String?): String = value?.trim()?.lowercase(Locale.ROOT).orEmpty()

    /** 稳定哈希抖动：同一首歌 + 同 seed 恒定，换 seed 打散（与今日推荐的日抖动同款算法） */
    private fun jitter(songId: String, seed: Long): Double {
        if (seed == 0L) return 0.0
        var h = -0x61c8864680b583ebL
        for (ch in songId) {
            h = h xor ch.code.toLong()
            h *= 0x100000001b3L
        }
        var z = h + seed * -0x61c8864680b583ebL
        z = (z xor (z ushr 30)) * -0x40a7b892e31b1a47L
        z = (z xor (z ushr 27)) * -0x6b2fb644ecceee15L
        z = z xor (z ushr 31)
        return (z ushr 11).toDouble() / (1L shl 53).toDouble()
    }

    private data class Scored(
        val song: Song,
        /** 含打散分：档内排序用 */
        val score: Double,
        /** 纯口味分：跨档补齐时用 */
        val taste: Double,
        val reason: ExploreReason,
    )
}
