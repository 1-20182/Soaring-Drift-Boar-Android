package com.melodyflow.app.recommend

import com.melodyflow.app.model.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 推荐链路文本归一化 / 质量判定的单测。
 *
 * 全部以 2026-11-28 真机取证的真实字符串为用例（见 `design/RECOMMEND-DIAGNOSIS.md`）：
 * 那一轮 30 首推荐里有 6 首是《左转灯》的变体、画像里有 3 条「A/B」复合歌手名。
 */
class RecommendKeysTest {

    private fun song(name: String, artist: String = "某歌手", album: String = "某专辑") =
        Song(id = "id-$name", name = name, artist = artist, album = album, pic = "", source = "netease")

    // ---------------- 歌手拆分 ----------------

    @Test
    fun `splits_composite_artist_names`() {
        assertEquals(listOf("派伟俊", "mac ova seas"), RecommendKeys.artistParts("派伟俊/mac ova seas"))
        assertEquals(listOf("无实物艺术团", "郭一凡"), RecommendKeys.artistParts("无实物艺术团/郭一凡"))
        assertEquals(listOf("a", "b", "c"), RecommendKeys.artistParts("A、B & C"))
        assertEquals(listOf("周杰伦"), RecommendKeys.artistParts(" 周杰伦 "))
    }

    @Test
    fun `splits_feat_into_second_artist`() {
        assertEquals(listOf("周杰伦", "某某"), RecommendKeys.artistParts("周杰伦 feat. 某某"))
        assertEquals(listOf("mili", "新人"), RecommendKeys.artistParts("Mili ft. 新人"))
    }

    @Test
    fun `artist_match_accepts_collab_and_suffix`() {
        assertTrue(RecommendKeys.artistMatches("派伟俊/mac ova seas", "派伟俊"))
        assertTrue(RecommendKeys.artistMatches("洛天依Official", "洛天依"))
        assertTrue(RecommendKeys.artistMatches("Mili", "mili"))
        assertFalse(RecommendKeys.artistMatches("离花诗", "派伟俊"))
        // 单字符查询不做模糊匹配，否则半个曲库都会命中
        assertFalse(RecommendKeys.artistMatches("某人", "a"))
    }

    // ---------------- 歌名基准化 ----------------

    @Test
    fun `base_title_strips_version_brackets`() {
        assertEquals("左转灯", RecommendKeys.baseTitle("左转灯 (1000 Times+1) (Sped Up)"))
        assertEquals("左转灯", RecommendKeys.baseTitle("左转灯 (Cover 派伟俊 & mac ova seas)"))
        assertEquals("晴天", RecommendKeys.baseTitle("晴天（Live）"))
        assertEquals("晴天", RecommendKeys.baseTitle("晴天 - Remastered"))
    }

    @Test
    fun `base_title_keeps_distinct_songs_apart`() {
        assertTrue(RecommendKeys.baseTitle("晴天") != RecommendKeys.baseTitle("七里香"))
    }

    // ---------------- 质量判定 ----------------

    @Test
    fun `version_variants_are_rejected`() {
        listOf(
            "左转灯 (Cover 派伟俊 & mac ova seas)",
            "[Free]\"一千零一\" 派伟俊/Mac Ova Seas & Pop Rap - ATTBEAT",
            "左转灯 (1000 Times+1) (Sped Up)",
            "群可-Melody Remix-（Teddy_Lin remix）",
            "某歌 伴奏",
        ).forEach { name ->
            assertTrue("应当判为搬运/变体：$name", RecommendKeys.isLowQuality(song(name)))
        }
    }

    @Test
    fun `official_releases_are_kept`() {
        listOf(
            "左转灯 (1000 Times+1) - 派伟俊/mac ova seas",
            "晴天 (Live)",
            "我怀念的 - 孙燕姿",
        ).forEach { name ->
            assertFalse("正式发行不该被过滤：$name", RecommendKeys.isLowQuality(song(name)))
        }
    }

    @Test
    fun `blank_title_is_low_quality`() {
        assertTrue(RecommendKeys.isLowQuality(song("")))
    }

    // ---------------- 「同一伙人」聚类 ----------------

    @Test
    fun `clusters_merge_frequent_collaborators`() {
        // 真机：派伟俊 与 mac ova seas 几乎每首都合作；分开限流也挡不住"同一伙人"反复出现
        val pool = listOf(
            song("a", "派伟俊&mac ova seas"),
            song("b", "派伟俊"),
            song("c", "mac ova seas"),
            song("d", "无关歌手"),
        )
        val clusterOf = RecommendKeys.clustersOf(pool)
        assertEquals(clusterOf["派伟俊"], clusterOf["mac ova seas"])
        assertTrue(clusterOf["无关歌手"] != clusterOf["派伟俊"])
    }

    @Test
    fun `clusters_are_transitive`() {
        // A-B 合作、B-C 合作 → A/B/C 同族（传递闭包）
        val pool = listOf(song("1", "A&B"), song("2", "B&C"))
        val clusterOf = RecommendKeys.clustersOf(pool)
        assertEquals(clusterOf["a"], clusterOf["c"])
    }

    @Test
    fun `clusters_are_stable_regardless_of_order`() {
        val pool1 = listOf(song("1", "乙&甲"), song("2", "甲&丙"))
        val pool2 = listOf(song("2", "甲&丙"), song("1", "乙&甲"))
        assertEquals(RecommendKeys.clustersOf(pool1), RecommendKeys.clustersOf(pool2))
    }
}
