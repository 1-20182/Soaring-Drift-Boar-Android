package com.melodyflow.app.recommend

import com.melodyflow.app.db.ArtistPlayCount
import com.melodyflow.app.model.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DailyRecommendEngineTest {

    // 注意：Song.album 无默认值（见 model/Song.kt 真实签名），测试构造必须显式传
    private fun song(id: String, artist: String) =
        Song(id = id, name = "歌$id", artist = artist, album = "", pic = "",
            url = "", source = "netease")

    @Test
    fun `picks_balanced_songs_across_top_artists`() {
        val artists = listOf(
            ArtistPlayCount("周杰伦", 50),
            ArtistPlayCount("林俊杰", 40),
            ArtistPlayCount("你好", 30),
        )
        val fetched = mapOf(
            "周杰伦" to (1..6).map { song("j$it", "周杰伦") },
            "林俊杰" to (1..6).map { song("l$it", "林俊杰") },
            "你好" to (1..3).map { song("h$it", "你好") },
        )
        val out = DailyRecommendEngine.pick(artists, fetched, emptySet(), emptyList(), target = 20)
        // 每人 quota=3，共 3+3+3=9 首
        assertEquals(9, out.size)
    }

    @Test
    fun `excludes_already_played_ids`() {
        val artists = listOf(ArtistPlayCount("甲", 10))
        val fetched = mapOf(
            "甲" to listOf(song("a1", "甲"), song("a2", "甲")),
        )
        val out = DailyRecommendEngine.pick(artists, fetched, setOf("a1"), emptyList())
        assertEquals(listOf("a2"), out.map { it.id })
    }

    @Test
    fun `cold_start_falls_back_to_pool`() {
        val pool = listOf(song("f1", "热门"), song("f2", "热门"), song("f3", "热门"))
        val out = DailyRecommendEngine.pick(
            emptyList(), emptyMap(), emptySet(), pool, target = 3
        )
        assertEquals(listOf("f1", "f2", "f3"), out.map { it.id })
    }

    @Test
    fun `no_duplicate_ids_in_result`() {
        // 甲 quota=3 先取 id1,id2,id3；乙的 id1 撞已选 → 跳过
        val artists = listOf(ArtistPlayCount("甲", 5), ArtistPlayCount("乙", 4))
        val fetched = mapOf(
            "甲" to (1..4).map { song("id$it", "甲") },
            "乙" to listOf(song("id1", "乙")),
        )
        val out = DailyRecommendEngine.pick(artists, fetched, emptySet(), emptyList())
        // 预期结果无重复：3 首来自甲，乙的重复 id1 被去重
        assertEquals(3, out.size)
        assertEquals(out.size, out.map { it.id }.distinct().size)
    }

    @Test
    fun `never_exceeds_target`() {
        val artists = listOf(ArtistPlayCount("甲", 5))
        val fetched = mapOf("甲" to (1..50).map { song("id$it", "甲") })
        val out = DailyRecommendEngine.pick(artists, fetched, emptySet(), emptyList(), target = 20)
        assertTrue(out.size <= 20)
    }
}