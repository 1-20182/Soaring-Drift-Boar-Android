package com.melodyflow.app.recommend

import com.melodyflow.app.model.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「尝点新东西」的分档规则（用户口径：熟悉 40% / 同类曲风 40% / 全新 20%）。
 *
 * 关键点：它**不是按总分排序**，而是先分档、再各取名额 —— 高分歌曲再多也只能占自己那一档的名额，
 * 这是它对抗信息茧房的方式。
 */
class ExploreEngineTest {

    private fun song(id: String, artist: String, album: String = "专辑") = Song(
        id = id, name = "歌$id", artist = artist, album = album, pic = "", url = "", source = "netease",
    )

    private fun profile(
        artists: List<Pair<String, Double>> = emptyList(),
        favoriteSongs: List<Song> = emptyList(),
        tags: List<TasteTag> = emptyList(),
    ) = TasteProfile(
        artists = artists.map { TasteArtist(it.first, it.second) },
        favoriteArtists = artists.map { it.first }.toSet(),
        favoriteSongs = favoriteSongs,
        playedIds = emptySet(),
        tags = tags,
        signature = "test",
    )

    /** 候选池：10 首「画像里的歌手的新歌」（熟悉）+ 10 首同标签新人 + 10 首完全陌生；每首不同歌手、不同专辑 */
    private fun pool(): List<Song> =
        (1..10).map { song("fam$it", "熟悉歌手$it", "熟悉专辑$it") } +
            (1..10).map { song("adj$it", "陌生歌手$it", "民谣合辑$it") } +
            (1..10).map { song("new$it", "路人$it", "随手专辑$it") }

    /** 画像：10 个"熟悉歌手"（亲和度 0.9）+ 一个明确偏爱的歌手 + 一个收藏专辑 + 一个曲风标签 */
    private fun tasteProfile() = profile(
        artists = (1..10).map { "熟悉歌手$it" to 0.9 } + listOf("喜欢的人" to 1.0),
        favoriteSongs = listOf(song("fav1", "收藏歌手", "收藏专辑")),
        tags = listOf(TasteTag("民谣", 1.0)),
    )

    @Test
    fun `splits_buckets_by_quota`() {
        val batch = ExploreEngine.plan(pool(), tasteProfile(), limit = 10, seed = 20261030L)
        val counts = batch.counts()
        assertEquals(10, batch.picks.size)
        assertEquals(4, counts[ExploreReason.FAMILIAR])   // 40%
        assertEquals(4, counts[ExploreReason.ADJACENT])   // 40%
        assertEquals(2, counts[ExploreReason.FRESH])      // 20%
    }

    @Test
    fun `classifies_artist_hit_as_familiar_and_tag_hit_as_adjacent`() {
        val batch = ExploreEngine.plan(pool(), tasteProfile(), limit = 30, seed = 5L)
        val byId = batch.picks.associate { it.song.id to it.reason }
        assertEquals(ExploreReason.FAMILIAR, byId["fam1"])    // 命中收藏专辑
        assertEquals(ExploreReason.ADJACENT, byId["adj1"])    // 标签命中、歌手不认识
        assertEquals(ExploreReason.FRESH, byId["new1"])       // 谁都不认识
    }

    @Test
    fun `artist_in_profile_counts_as_familiar`() {
        val candidates = listOf(song("byLiked", "喜欢的人", "从没见过的专辑"))
        val batch = ExploreEngine.plan(candidates, tasteProfile(), limit = 5, seed = 1L)
        assertEquals(ExploreReason.FAMILIAR, batch.picks.single().reason)
    }

    @Test
    fun `artist_quota_stops_one_artist_from_flooding`() {
        // 真机第一版：熟悉档 15 首只来自 3 个歌手（一个人 5 首）。配额后同一歌手最多 2 首。
        val spam = (1..6).map { song("spam$it", "刷屏歌手", "收藏专辑") }
        val others = (1..12).map { song("ok$it", "别的歌手$it", "收藏专辑") }
        val batch = ExploreEngine.plan(spam + others, tasteProfile(), limit = 6, seed = 2L)
        assertTrue(
            "同一歌手出了 ${batch.picks.count { it.song.artist == "刷屏歌手" }} 首，配额没生效",
            batch.picks.count { it.song.artist == "刷屏歌手" } <= ExploreEngine.DEFAULT_PER_ARTIST_QUOTA,
        )
    }

    @Test
    fun `favorite_album_counts_as_familiar`() {
        val candidates = listOf(song("sameAlbum", "从没听过的歌手", "收藏专辑"))
        val batch = ExploreEngine.plan(candidates, tasteProfile(), limit = 5, seed = 1L)
        assertEquals(ExploreReason.FAMILIAR, batch.picks.single().reason)
    }

    @Test
    fun `short_bucket_is_filled_round_robin_not_by_one_bucket`() {
        // 真机第一版：同类曲风只有 2 首候选，缺的 13 个名额全被「全新」吃掉 → 6/2/16。
        // 现在按档位轮流补：全新的占比不会被"候选多"这一件事无限放大。
        val candidates = (1..10).map { song("fam$it", "熟悉歌手$it", "熟悉专辑$it") } +
            (1..2).map { song("adj$it", "陌生歌手$it", "民谣合辑$it") } +
            (1..30).map { song("new$it", "路人$it", "随手专辑$it") }
        val batch = ExploreEngine.plan(candidates, tasteProfile(), limit = 10, seed = 8L)
        val counts = batch.counts()
        assertEquals(10, batch.picks.size)
        assertEquals(2, counts[ExploreReason.ADJACENT])              // 只有 2 首候选，就只出 2 首
        assertTrue("全新档被补成了 ${counts[ExploreReason.FRESH]} 首（配比失衡）", counts[ExploreReason.FRESH]!! <= 4)
    }

    @Test
    fun `excludes_given_ids_and_duplicates`() {
        val candidates = listOf(song("a", "喜欢的人"), song("b", "喜欢的人"), song("a", "喜欢的人"))
        val batch = ExploreEngine.plan(candidates, tasteProfile(), excludedIds = setOf("a"), limit = 5)
        assertEquals(listOf("b"), batch.picks.map { it.song.id })
    }

    @Test
    fun `backfills_from_other_buckets_when_a_bucket_is_short`() {
        // 只有"熟悉"这一档有候选：4 个名额用完后，余量应按口味分补齐，而不是留空
        val candidates = (1..10).map { song("only$it", "喜欢的人") }
        val batch = ExploreEngine.plan(candidates, tasteProfile(), limit = 10, seed = 7L)
        assertEquals(10, batch.picks.size)
        assertTrue(batch.picks.all { it.reason == ExploreReason.FAMILIAR })
    }

    @Test
    fun `seed_rotates_picks_within_a_bucket`() {
        // 同档内 10 首风格分相同时，换 seed 应当换出一组（手动「换一批」的意义）
        val batch1 = ExploreEngine.plan(pool(), tasteProfile(), limit = 6, seed = 111L)
        val batch2 = ExploreEngine.plan(pool(), tasteProfile(), limit = 6, seed = 222L)
        assertTrue(
            "换 seed 后结果完全一样，手动刷新就白点了",
            batch1.picks.map { it.song.id } != batch2.picks.map { it.song.id },
        )
    }

    @Test
    fun `same_seed_is_reproducible`() {
        val a = ExploreEngine.plan(pool(), tasteProfile(), limit = 12, seed = 333L)
        val b = ExploreEngine.plan(pool(), tasteProfile(), limit = 12, seed = 333L)
        assertEquals(a.picks.map { it.song.id }, b.picks.map { it.song.id })
    }

    @Test
    fun `empty_inputs_are_safe`() {
        assertTrue(ExploreEngine.plan(emptyList(), TasteProfile.EMPTY).picks.isEmpty())
        assertTrue(ExploreEngine.plan(pool(), TasteProfile.EMPTY, limit = 0).picks.isEmpty())
    }

    @Test
    fun `cold_start_profile_puts_everything_in_fresh_bucket`() {
        val batch = ExploreEngine.plan(pool(), TasteProfile.EMPTY, limit = 10, seed = 3L)
        assertEquals(10, batch.picks.size)
        assertTrue(batch.picks.all { it.reason == ExploreReason.FRESH })
    }

    @Test
    fun `songs_returns_grouped_order`() {
        val batch = ExploreEngine.plan(pool(), tasteProfile(), limit = 30, seed = 9L)
        val reasons = batch.songs().map { song -> batch.picks.first { it.song.id == song.id }.reason.ordinal }
        assertEquals(reasons.sorted(), reasons)   // 熟悉 → 同类曲风 → 全新
    }
}
