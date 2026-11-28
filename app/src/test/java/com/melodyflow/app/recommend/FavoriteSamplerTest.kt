package com.melodyflow.app.recommend

import com.melodyflow.app.db.FavoriteEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 收藏选样规则（用户 2026-10-30 口径）：
 * - 同一歌手最多计 6 首；
 * - 头部 3 首取最近收藏，且必须来自 3 个不同歌手；
 * - 另外 3 首从「列表尾部 50%」（老收藏）里随机抽；
 * - 同 seed 结果可复现（画像稳定 → 当日缓存/单测可复现）。
 */
class FavoriteSamplerTest {

    private fun favorite(id: String, artist: String) = FavoriteEntity(
        id = id,
        name = "歌$id",
        artist = artist,
        album = "专辑-$artist",
        pic = "",
        url = "",
        addedAt = 0L,
    )

    @Test
    fun `head_picks_three_distinct_artists`() {
        // 列表头部连续三首都是 A：抽样必须跳过重复，取到 3 个不同歌手
        val favorites = listOf(
            favorite("a1", "A"), favorite("a2", "A"), favorite("a3", "A"),
            favorite("b1", "B"), favorite("c1", "C"),
            favorite("d1", "D"), favorite("e1", "E"), favorite("f1", "F"),
            favorite("g1", "G"), favorite("h1", "H"),
        )
        val picked = FavoriteSampler.pick(favorites, seed = 1L)
        assertEquals(FavoriteSampler.HEAD_PICKS + FavoriteSampler.TAIL_PICKS, picked.size)
        assertEquals(listOf("A", "B", "C"), picked.take(3).map { it.artist })
    }

    @Test
    fun `tail_picks_only_from_bottom_half`() {
        val favorites = (1..10).map { favorite("s$it", "歌手$it") }
        val picked = FavoriteSampler.pick(favorites, seed = 42L)
        // 头部 = s1,s2,s3；尾部只能来自下标 >= 5（后 50%）= s6..s10
        val tail = picked.drop(FavoriteSampler.HEAD_PICKS).map { it.id }
        assertEquals(FavoriteSampler.TAIL_PICKS, tail.size)
        assertTrue("尾部抽到了头部区间：$tail", tail.all { it in setOf("s6", "s7", "s8", "s9", "s10") })
    }

    @Test
    fun `same_artist_never_exceeds_cap`() {
        val favorites = (1..12).map { favorite("x$it", "同一个歌手") }
        val picked = FavoriteSampler.pick(favorites, seed = 7L)
        assertTrue(
            "单歌手 ${picked.size} 首超过上限 ${FavoriteSampler.MAX_PER_ARTIST}",
            picked.size <= FavoriteSampler.MAX_PER_ARTIST,
        )
    }

    @Test
    fun `small_library_is_not_duplicated`() {
        val favorites = listOf(favorite("a", "A"), favorite("b", "B"))
        val picked = FavoriteSampler.pick(favorites, seed = 3L)
        assertEquals(listOf("a", "b"), picked.map { it.id })
    }

    @Test
    fun `empty_favorites_returns_empty`() {
        assertTrue(FavoriteSampler.pick(emptyList(), seed = 1L).isEmpty())
    }

    @Test
    fun `same_seed_is_deterministic`() {
        val favorites = (1..20).map { favorite("s$it", "歌手${it % 5}") }
        assertEquals(
            FavoriteSampler.pick(favorites, seed = 20261030L).map { it.id },
            FavoriteSampler.pick(favorites, seed = 20261030L).map { it.id },
        )
    }

    @Test
    fun `blank_artist_is_ignored`() {
        val favorites = listOf(favorite("a", "  "), favorite("b", "B"), favorite("c", "C"), favorite("d", "D"))
        val picked = FavoriteSampler.pick(favorites, seed = 9L)
        assertTrue(picked.none { it.id == "a" })
    }
}
