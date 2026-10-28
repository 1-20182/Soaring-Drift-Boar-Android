package com.melodyflow.app.recommend

import com.melodyflow.app.model.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 曲风标签提取与画像聚合（纯函数，JVM 单测）。
 *
 * 为什么值得测：标签是从**名称关键词**猜出来的，词典/命中规则一改就可能把
 * 「纯音乐」误配到「纯音乐节」或把英文歌全标成「欧美」——
 * 这类偏差会直接把推荐带偏，而它又不走网络，单测最容易兜住。
 */
class MusicTaggerTest {

    @Test
    fun `中文歌单名命中民谣与治愈`() {
        val tags = MusicTagger.tagsOf("适合深夜的民谣", "独处 · 治愈系")
        assertTrue("应含民谣: $tags", "民谣" in tags)
        assertTrue("应含治愈: $tags", "治愈" in tags)
    }

    @Test
    fun `英文关键词大小写不敏感`() {
        val tags = MusicTagger.tagsOf("Best RAP Hits", "HIPHOP 2024")
        assertTrue("应含说唱: $tags", "说唱" in tags)
    }

    @Test
    fun `游戏原声同时命中 ACG 与纯音乐`() {
        val tags = MusicTagger.tagsOf("战斗 BGM", "某游戏 OST")
        assertTrue("应含 ACG: $tags", "ACG" in tags)
        assertTrue("应含纯音乐: $tags", "纯音乐" in tags)
    }

    @Test
    fun `不含关键词时返回空集`() {
        val tags = MusicTagger.tagsOf("晴天", "叶惠美", "周杰伦")
        assertTrue("不应乱打标: $tags", tags.isEmpty())
    }

    @Test
    fun `空白与 null 输入安全`() {
        assertTrue(MusicTagger.tagsOf().isEmpty())
        assertTrue(MusicTagger.tagsOf(null, "", "  ").isEmpty())
    }

    @Test
    fun `聚合按权重归一化且降序`() {
        val samples = listOf(
            setOf("说唱") to 3.0,
            setOf("说唱") to 3.0,
            setOf("民谣") to 1.0,
        )
        val tags = MusicTagger.aggregate(samples)
        assertEquals(2, tags.size)
        // 说唱 6 分是最大值 → 归一化为 1.0；民谣 1/6
        assertEquals("说唱", tags[0].name)
        assertEquals(1.0, tags[0].score, 0.0001)
        assertEquals("民谣", tags[1].name)
        assertEquals(1.0 / 6.0, tags[1].score, 0.0001)
    }

    @Test
    fun `聚合跳过非正权重`() {
        val tags = MusicTagger.aggregate(listOf(setOf("摇滚") to 0.0, setOf("爵士") to 2.0))
        assertEquals(1, tags.size)
        assertEquals("爵士", tags[0].name)
    }

    @Test
    fun `聚合最多保留 MAX_TAGS 个`() {
        val samples = (1..20).map { i -> setOf("标签$i") to i.toDouble() }
        val tags = MusicTagger.aggregate(samples)
        assertEquals(MusicTagger.MAX_TAGS, tags.size)
        // 最大的排最前
        assertEquals("标签20", tags[0].name)
    }

    // ---------------- 引擎：标签维度的行为 ----------------

    private fun song(id: String, name: String, artist: String, album: String = "") = Song(
        id = id, name = name, artist = artist, album = album, pic = ""
    )

    @Test
    fun `标签画像能把非收藏歌手的同类型歌推上来`() {
        // 画像：只说唱很重，没有「某说唱歌手」的亲和度
        val profile = TasteProfile(
            artists = emptyList(),
            favoriteArtists = emptySet(),
            favoriteSongs = emptyList(),
            playedIds = emptySet(),
            tags = listOf(TasteTag("说唱", 1.0)),
            signature = "t",
        )
        val candidates = listOf(
            song("1", "普通情歌", "路人甲"),
            song("2", "硬核说唱", "陌生Rapper"),
        )
        val picked = DailyRecommendEngine.rank(candidates, profile, limit = 2)
        assertEquals("说唱应排第一", "2", picked.first().id)
    }

    @Test
    fun `无标签画像时行为与旧版一致（按歌手亲和度）`() {
        val profile = TasteProfile(
            artists = listOf(TasteArtist("林知夏", 1.0, favorite = false)),
            favoriteArtists = emptySet(),
            favoriteSongs = emptyList(),
            playedIds = emptySet(),
            tags = emptyList(),
            signature = "t",
        )
        val candidates = listOf(
            song("1", "别人的歌", "别人"),
            song("2", "她的歌", "林知夏"),
        )
        val picked = DailyRecommendEngine.rank(candidates, profile, limit = 2)
        assertEquals("2", picked.first().id)
    }

    @Test
    fun `同时命中多个标签的歌比只命中低分标签的更靠前`() {
        // 画像里两个标签：说唱 1.0、纯音乐 0.5
        val profile = TasteProfile(
            artists = emptyList(),
            favoriteArtists = emptySet(),
            favoriteSongs = emptyList(),
            playedIds = emptySet(),
            tags = listOf(TasteTag("说唱", 1.0), TasteTag("纯音乐", 0.5)),
            signature = "t",
        )
        // A 只命中低分标签「纯音乐」(0.5)；B 同时命中「说唱」(1.0) 与「纯音乐」(0.5) → 均值 0.75
        // 均值口径保证：命中覆盖面更广更靠前，但「命中数」本身不会无限放大分数
        val a = song("a", "纯音乐合集", "x")
        val b = song("b", "说唱纯音乐", "y")
        val picked = DailyRecommendEngine.rank(listOf(a, b), profile, limit = 2)
        assertEquals("b", picked.first().id)
    }
}
