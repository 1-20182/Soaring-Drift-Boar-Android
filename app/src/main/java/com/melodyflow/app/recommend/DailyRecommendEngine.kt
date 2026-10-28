package com.melodyflow.app.recommend

import com.melodyflow.app.model.Song
import java.util.Locale

/**
 * 每日推荐排序引擎：本地多信号打分 + 配额交错混排。
 *
 * 纯函数（无 IO / 网络 / 时间依赖），可直接 JVM 单测。
 *
 * 打分口径（本地算法主导，服务端排序只作微弱先验）：
 * - 歌手亲和度 × [WEIGHT_ARTIST]：画像主信号，来自「全部收藏 + 分桶加权播放」；
 * - 收藏歌手命中 × [WEIGHT_FAVORITE_ARTIST]：显式收藏比隐式播放更可信；
 * - 收藏专辑命中 × [WEIGHT_FAVORITE_ALBUM]：同专辑口味外溢；
 * - 服务端位置 × [WEIGHT_SERVER_ORDER]：仅用于同分时区分先后，不左右排序。
 *
 * 混排：按歌手轮转交错，并受歌手/专辑配额约束，避免单一歌手刷屏；
 * 候选不足时自动放宽配额补齐（保证歌单能凑满）。
 */
object DailyRecommendEngine {

    /** 歌手亲和度权重——本地算法的主导信号 */
    const val WEIGHT_ARTIST = 0.63

    /** 收藏歌手命中权重 */
    const val WEIGHT_FAVORITE_ARTIST = 0.12

    /** 收藏专辑命中权重 */
    const val WEIGHT_FAVORITE_ALBUM = 0.08

    /**
     * 曲风标签命中权重（新增维度）。
     *
     * 为什么给到 0.15：歌手只覆盖「爱听谁」，标签覆盖「爱听哪类」——
     * 用户收藏了一堆说唱、但也爱听纯音乐钢琴，光看歌手会把钢琴曲全漏掉。
     * 标签分 = 候选歌命中的标签分之和 ÷ 命中数量上限，避免「标签多的歌」通吃。
     */
    const val WEIGHT_TAG = 0.15

    /** 服务端排列位置权重——刻意压到极小 */
    // 2026-10-27：0.05 → 0.02。候选只有几首时，0.05 的位置差会压过标签维度的 0.0375 分差，
    // 实测把「同时命中两个标签」的歌顶掉了。服务端顺序只该在其它信号同分时区分先后。
    const val WEIGHT_SERVER_ORDER = 0.02

    const val DEFAULT_LIMIT = 30
    const val DEFAULT_PER_ARTIST_QUOTA = 4
    const val DEFAULT_PER_ALBUM_QUOTA = 2

    fun rank(
        candidates: List<Song>,
        profile: TasteProfile,
        excludedIds: Set<String> = emptySet(),
        limit: Int = DEFAULT_LIMIT,
        perArtistQuota: Int = DEFAULT_PER_ARTIST_QUOTA,
        perAlbumQuota: Int = DEFAULT_PER_ALBUM_QUOTA,
    ): List<Song> {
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
            val artistKey = key(song.artist)
            val albumKey = key(song.album)
            val orderScore = if (total <= 1) 1.0 else 1.0 - index.toDouble() / (total - 1)
            // 标签分：命中标签的亲和度取均值（除以命中数，避免「标签越多分越高」）
            var tagSum = 0.0
            var tagHits = 0
            if (tagAffinity.isNotEmpty()) {
                val songTags = MusicTagger.tagsOf(song.name, song.album, song.artist)
                songTags.forEach { tag ->
                    val w = tagAffinity[tag]
                    if (w != null) {
                        tagSum += w
                        tagHits++
                    }
                }
            }
            val tagScore = if (tagHits > 0) tagSum / tagHits else 0.0
            val score =
                (artistAffinity[artistKey] ?: 0.0) * WEIGHT_ARTIST +
                    (if (artistKey in favoriteArtists) 1.0 else 0.0) * WEIGHT_FAVORITE_ARTIST +
                    (if (albumKey.isNotEmpty() && albumKey in favoriteAlbums) 1.0 else 0.0) * WEIGHT_FAVORITE_ALBUM +
                    tagScore * WEIGHT_TAG +
                    orderScore * WEIGHT_SERVER_ORDER
            scored += Scored(song, score, index)
        }
        if (scored.isEmpty()) return emptyList()

        scored.sortWith(compareByDescending<Scored> { it.score }.thenBy { it.order })

        // 按歌手分组：组顺序即各组最高分歌曲的出现顺序（最偏爱的歌手先出场）
        val groups = LinkedHashMap<String, ArrayDeque<Scored>>()
        for (item in scored) {
            groups.getOrPut(key(item.song.artist)) { ArrayDeque() }.addLast(item)
        }

        val result = ArrayList<Song>(minOf(limit, scored.size))
        val artistUsed = HashMap<String, Int>()
        val albumUsed = HashMap<String, Int>()

        // 阶段一：按歌手轮转交错，遵守歌手/专辑配额，避免单一歌手刷屏
        var progressed = true
        while (result.size < limit && progressed) {
            progressed = false
            for (artistKey in groups.keys) {
                if (result.size >= limit) break
                if ((artistUsed[artistKey] ?: 0) >= perArtistQuota) continue
                val queue = groups[artistKey] ?: continue
                val cursor = queue.iterator()
                while (cursor.hasNext()) {
                    val candidate = cursor.next()
                    val albumKey = key(candidate.song.album)
                    if (albumKey.isNotEmpty() && (albumUsed[albumKey] ?: 0) >= perAlbumQuota) continue
                    cursor.remove()
                    result += candidate.song
                    artistUsed[artistKey] = (artistUsed[artistKey] ?: 0) + 1
                    if (albumKey.isNotEmpty()) {
                        albumUsed[albumKey] = (albumUsed[albumKey] ?: 0) + 1
                    }
                    progressed = true
                    break
                }
            }
        }

        // 阶段二：候选不足 / 配额填不满时放宽，按分数补齐
        if (result.size < limit) {
            val rest = groups.values
                .flatMap { it }
                .sortedWith(compareByDescending<Scored> { it.score }.thenBy { it.order })
            for (item in rest) {
                if (result.size >= limit) break
                result += item.song
            }
        }

        return result
    }

    /** 归一化歌手/专辑名：忽略首尾空白与大小写差异 */
    private fun key(value: String?): String = value?.trim()?.lowercase(Locale.ROOT).orEmpty()

    private data class Scored(val song: Song, val score: Double, val order: Int)
}
