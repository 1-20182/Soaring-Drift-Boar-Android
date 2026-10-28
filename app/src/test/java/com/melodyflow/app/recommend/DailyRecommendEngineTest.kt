package com.melodyflow.app.recommend

import com.melodyflow.app.model.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DailyRecommendEngineTest {

    // 注意：Song.album 无默认值（见 model/Song.kt 真实签名），测试构造必须显式传
    private fun song(id: String, artist: String, album: String = "专辑-$artist") =
        Song(id = id, name = "歌$id", artist = artist, album = album, pic = "",
            url = "", source = "netease")

    private fun profile(
        artists: List<Pair<String, Double>> = emptyList(),
        favoriteArtists: Set<String> = emptySet(),
        favoriteSongs: List<Song> = emptyList(),
        playedIds: Set<String> = emptySet(),
    ) = TasteProfile(
        artists = artists.map { TasteArtist(it.first, it.second) },
        favoriteArtists = favoriteArtists,
        favoriteSongs = favoriteSongs,
        playedIds = playedIds,
        signature = "test",
    )

    @Test
    fun `excludes_played_ids_and_duplicate_ids`() {
        val candidates = listOf(song("a1", "甲"), song("a2", "甲"), song("a1", "甲"), song("a3", "甲"))
        val out = DailyRecommendEngine.rank(
            candidates, profile(listOf("甲" to 1.0)), excludedIds = setOf("a1"), limit = 10
        )
        assertEquals(listOf("a2", "a3"), out.map { it.id })
    }

    @Test
    fun `higher_affinity_artist_ranks_first`() {
        val candidates = listOf(song("b1", "乙"), song("a1", "甲"))
        val out = DailyRecommendEngine.rank(candidates, profile(listOf("甲" to 1.0, "乙" to 0.5)), limit = 10)
        assertEquals(listOf("a1", "b1"), out.map { it.id })
    }

    @Test
    fun `rotates_between_artists_instead_of_flooding_one`() {
        val candidates = (1..2).map { song("a$it", "甲") } +
            (1..2).map { song("b$it", "乙") } +
            (1..2).map { song("c$it", "丙") }
        val out = DailyRecommendEngine.rank(
            candidates,
            profile(listOf("甲" to 1.0, "乙" to 0.5, "丙" to 0.2)),
            limit = 6,
            perArtistQuota = 2,
        )
        assertEquals(listOf("a1", "b1", "c1", "a2", "b2", "c2"), out.map { it.id })
    }

    @Test
    fun `per_album_quota_limits_same_album`() {
        val candidates = (1..3).map { song("x$it", "甲", "专辑X") } +
            (1..3).map { song("y$it", "甲", "专辑Y") }
        val out = DailyRecommendEngine.rank(
            candidates, profile(listOf("甲" to 1.0)), limit = 4, perAlbumQuota = 2
        )
        assertEquals(2, out.count { it.album == "专辑X" })
        assertEquals(2, out.count { it.album == "专辑Y" })
    }

    @Test
    fun `quota_relaxes_when_candidates_are_scarce`() {
        val candidates = (1..10).map { song("id$it", "甲") }
        val out = DailyRecommendEngine.rank(
            candidates, profile(listOf("甲" to 1.0)), limit = 5, perArtistQuota = 2
        )
        assertEquals(5, out.size)
    }

    @Test
    fun `favorite_artist_outweighs_server_order`() {
        val candidates = listOf(song("s1", "甲"), song("s2", "乙"))
        val out = DailyRecommendEngine.rank(
            candidates, profile(favoriteArtists = setOf("乙")), limit = 10
        )
        assertEquals(listOf("s2", "s1"), out.map { it.id })
    }

    @Test
    fun `favorite_album_outweighs_server_order`() {
        val candidates = listOf(song("s1", "乙", "普通专"), song("s2", "丙", "神专"))
        val out = DailyRecommendEngine.rank(
            candidates, profile(favoriteSongs = listOf(song("f1", "丁", "神专"))), limit = 10
        )
        assertEquals(listOf("s2", "s1"), out.map { it.id })
    }

    @Test
    fun `cold_start_keeps_server_order`() {
        val candidates = (1..5).map { song("f$it", "热门") }
        val out = DailyRecommendEngine.rank(candidates, TasteProfile.EMPTY, limit = 3)
        assertEquals(listOf("f1", "f2", "f3"), out.map { it.id })
    }

    @Test
    fun `never_exceeds_limit`() {
        val candidates = (1..50).map { song("id$it", "甲") }
        val out = DailyRecommendEngine.rank(candidates, profile(listOf("甲" to 1.0)), limit = 20)
        assertTrue(out.size <= 20)
        assertEquals(out.size, out.map { it.id }.distinct().size)
    }

    @Test
    fun `empty_candidates_returns_empty`() {
        assertTrue(DailyRecommendEngine.rank(emptyList(), TasteProfile.EMPTY).isEmpty())
    }
}
