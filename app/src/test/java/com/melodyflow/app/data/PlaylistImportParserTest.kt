package com.melodyflow.app.data

import com.melodyflow.app.model.MusicSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 歌单导入解析层单测（2026-11-17）。
 *
 * 全部是纯 JVM 断言：链接正则、M3U/JSON/TXT 解析、去重、降级。
 * 网络链路（Meting 拉歌单 / 短链 302 / 同名匹配）不在此覆盖，靠真机与 curl 实测（见 CHANGELOG）。
 */
class PlaylistImportParserTest {

    // ==================== 链接解析 ====================

    @Test
    fun `netease playlist link with query id`() {
        val r = PlaylistImportParser.parseLink("https://music.163.com/playlist?id=3778678&userid=1")
        assertTrue(r is PlaylistImportParser.LinkParseResult.Platform)
        assertEquals(MusicSource.NETEASE, (r as PlaylistImportParser.LinkParseResult.Platform).source)
        assertEquals("3778678", r.id)
    }

    @Test
    fun `netease hash playlist link`() {
        val r = PlaylistImportParser.parseLink("https://music.163.com/#/playlist?id=5232156076")
        assertEquals("5232156076", (r as PlaylistImportParser.LinkParseResult.Platform).id)
        assertEquals(MusicSource.NETEASE, r.source)
    }

    @Test
    fun `netease short link detected as shortlink`() {
        val r = PlaylistImportParser.parseLink("分享歌单【经典华语】 https://163cn.tv/AbCdEf ")
        assertTrue(r is PlaylistImportParser.LinkParseResult.ShortLink)
    }

    @Test
    fun `qq share card link`() {
        val r = PlaylistImportParser.parseLink(
            "https://i.y.qq.com/n2/m/share/details/taoge.html?hosteruin=123&id=8838493808&appshare=android"
        )
        assertEquals("8838493808", (r as PlaylistImportParser.LinkParseResult.Platform).id)
        assertEquals(MusicSource.QQ, (r as PlaylistImportParser.LinkParseResult.Platform).source)
    }

    @Test
    fun `qq ryqq path link`() {
        val r = PlaylistImportParser.parseLink("https://y.qq.com/n/ryqq/playlist/8838493808")
        assertEquals(MusicSource.QQ, (r as PlaylistImportParser.LinkParseResult.Platform).source)
    }

    @Test
    fun `kugou single page link`() {
        val r = PlaylistImportParser.parseLink("https://www.kugou.com/yy/special/single/123456.html")
        assertEquals(MusicSource.KUGOU, (r as PlaylistImportParser.LinkParseResult.Platform).source)
        assertEquals("123456", (r as PlaylistImportParser.LinkParseResult.Platform).id)
    }

    @Test
    fun `unsupported platforms are explicit`() {
        listOf(
            "https://kuwo.cn/playlist_detail/123",
            "https://music.migu.cn/v3/music/playlist/456",
            "https://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M",
            "https://music.apple.com/cn/playlist/pl.u-xxx"
        ).forEach { url ->
            val r = PlaylistImportParser.parseLink(url)
            assertTrue("应明确不支持：$url", r is PlaylistImportParser.LinkParseResult.UnsupportedPlatform)
        }
    }

    @Test
    fun `fallback bare id link`() {
        val r = PlaylistImportParser.parseLink("https://example.com/list?id=3778678")
        assertTrue(r is PlaylistImportParser.LinkParseResult.FallbackId)
        assertEquals("3778678", (r as PlaylistImportParser.LinkParseResult.FallbackId).id)
    }

    @Test
    fun `not a link`() {
        assertTrue(PlaylistImportParser.parseLink("周杰伦 - 晴天") is PlaylistImportParser.LinkParseResult.NotALink)
        assertTrue(PlaylistImportParser.parseLink("") is PlaylistImportParser.LinkParseResult.NotALink)
    }

    // ==================== M3U ====================

    @Test
    fun `m3u with extinf and playlist title`() {
        val m3u = """
            #EXTM3U
            #PLAYLIST:我的最爱
            #EXTINF:221,周杰伦 - 晴天
            https://cdn.example.com/a.mp3
            #EXTINF:180,陈奕迅 - 好久不见
            /storage/emulated/0/Music/b.flac
            #EXTINF:199,五月天 - 温柔
            https://cdn.example.com/c.mp3?token=x
        """.trimIndent()
        val r = PlaylistImportParser.parseText(m3u) as PlaylistImportParser.TextResult.Ok
        assertEquals("m3u", r.format)
        assertEquals("我的最爱", r.playlistTitle)
        assertEquals(3, r.tracks.size)
        assertEquals("晴天", r.tracks[0].name)
        assertEquals("周杰伦", r.tracks[0].artist)
        assertTrue(r.tracks[1].isDirectUrl)
        assertEquals("温柔", r.tracks[2].name)
        assertEquals(0, r.duplicatesRemoved)
    }

    @Test
    fun `m3u bare resource lines derive names from urls`() {
        val m3u = """
            #EXTM3U
            /Music/周杰伦 - 晴天.mp3
            https://cdn.example.com/七里香.mp3
        """.trimIndent()
        val r = PlaylistImportParser.parseText(m3u) as PlaylistImportParser.TextResult.Ok
        assertEquals("周杰伦 - 晴天", r.tracks[0].name)
        assertEquals("七里香", r.tracks[1].name)
        assertTrue(r.tracks[0].isDirectUrl)
    }

    @Test
    fun `m3u html content fails clearly`() {
        val r = PlaylistImportParser.parseText("<!DOCTYPE html><html><body>404</body></html>")
        assertTrue(r is PlaylistImportParser.TextResult.Fail)
        assertEquals("unsupported", (r as PlaylistImportParser.TextResult.Fail).code)
    }

    // ==================== JSON ====================

    @Test
    fun `json string array`() {
        val r = PlaylistImportParser.parseText("""["周杰伦 - 晴天", "七里香", "陈奕迅 - 好久不见"]""")
            as PlaylistImportParser.TextResult.Ok
        assertEquals("json", r.format)
        assertEquals(3, r.tracks.size)
        assertEquals("晴天", r.tracks[0].name)
        assertEquals("周杰伦", r.tracks[0].artist)
        assertEquals("七里香", r.tracks[1].name)
        assertEquals("", r.tracks[1].artist)
    }

    @Test
    fun `json object array with name artist`() {
        val r = PlaylistImportParser.parseText(
            """[{"name":"晴天","artist":"周杰伦","album":"叶惠美"},
                {"title":"好久不见","singer":"陈奕迅"},
                {"song":"温柔","artists":[{"name":"五月天"}]}]"""
        ) as PlaylistImportParser.TextResult.Ok
        assertEquals(3, r.tracks.size)
        assertEquals("晴天", r.tracks[0].name)
        assertEquals("周杰伦", r.tracks[0].artist)
        assertEquals("叶惠美", r.tracks[0].album)
        assertEquals("好久不见", r.tracks[1].name)
        assertEquals("陈奕迅", r.tracks[1].artist)
        assertEquals("五月天", r.tracks[2].artist)
    }

    @Test
    fun `json netease official export shape`() {
        val r = PlaylistImportParser.parseText(
            """{"playlist":{"name":"云音乐古典精选","tracks":[
                {"name":"月光","ar":[{"name":"德彪西"}],"al":{"name":"Suite Bergamasque"}},
                {"name":"夜曲","artists":[{"name":"萧邦"}],"album":{"name":"Nocturnes"}}]}}"""
        ) as PlaylistImportParser.TextResult.Ok
        assertEquals("云音乐古典精选", r.playlistTitle)
        assertEquals(2, r.tracks.size)
        assertEquals("月光", r.tracks[0].name)
        assertEquals("德彪西", r.tracks[0].artist)
        assertEquals("Suite Bergamasque", r.tracks[0].album)
        assertEquals("萧邦", r.tracks[1].artist)
    }

    @Test
    fun `json broken fails with message`() {
        val r = PlaylistImportParser.parseText("""[{"name":"晴天", """)
        assertTrue(r is PlaylistImportParser.TextResult.Fail)
        assertEquals("bad_json", (r as PlaylistImportParser.TextResult.Fail).code)
    }

    @Test
    fun `json without recognizable tracks fails`() {
        val r = PlaylistImportParser.parseText("""{"foo":"bar"}""")
        assertTrue(r is PlaylistImportParser.TextResult.Fail)
    }

    // ==================== TXT ====================

    @Test
    fun `txt lines with numbered prefixes`() {
        val txt = """
            1. 周杰伦 - 晴天
            2、七里香
            3) 陈奕迅 - 好久不见
            五月天 - 温柔
        """.trimIndent()
        val r = PlaylistImportParser.parseText(txt) as PlaylistImportParser.TextResult.Ok
        assertEquals("text", r.format)
        assertEquals(4, r.tracks.size)
        assertEquals("晴天", r.tracks[0].name)
        assertEquals("七里香", r.tracks[1].name)
        assertEquals("温柔", r.tracks[3].name)
    }

    @Test
    fun `txt url lines fail with m3u hint`() {
        val r = PlaylistImportParser.parseText("https://cdn.example.com/a.mp3\nhttps://cdn.example.com/b.mp3")
        assertTrue(r is PlaylistImportParser.TextResult.Fail)
        assertEquals("unsupported", (r as PlaylistImportParser.TextResult.Fail).code)
    }

    @Test
    fun `empty input fails`() {
        val r = PlaylistImportParser.parseText("   \n  ")
        assertTrue(r is PlaylistImportParser.TextResult.Fail)
        assertEquals("empty", (r as PlaylistImportParser.TextResult.Fail).code)
    }

    // ==================== 去重与工具 ====================

    @Test
    fun `duplicates removed keep first keep order`() {
        val r = PlaylistImportParser.parseText(
            "周杰伦 - 晴天\n晴天 - 周杰伦\n周杰伦 - 晴天\n七里香"
        ) as PlaylistImportParser.TextResult.Ok
        // 第 1 行与第 3 行同「歌名|歌手」→ 第 3 行去重；第 2 行是「歌手=晴天 歌名=周杰伦」，键不同保留
        assertEquals(3, r.tracks.size)
        assertEquals(1, r.duplicatesRemoved)
        assertEquals("晴天", r.tracks[0].name)
        assertEquals("周杰伦", r.tracks[1].name)
        assertEquals("晴天", r.tracks[1].artist)
        assertEquals("七里香", r.tracks[2].name)
    }

    @Test
    fun `direct url dedupe by url`() {
        val m3u = """
            #EXTM3U
            https://cdn.example.com/a.mp3
            https://cdn.example.com/a.mp3
        """.trimIndent()
        val r = PlaylistImportParser.parseText(m3u) as PlaylistImportParser.TextResult.Ok
        assertEquals(1, r.tracks.size)
        assertEquals(1, r.duplicatesRemoved)
    }

    @Test
    fun `direct id is stable sha based`() {
        val id1 = PlaylistImportParser.directIdFor("https://cdn.example.com/a.mp3")
        val id2 = PlaylistImportParser.directIdFor("https://cdn.example.com/a.mp3")
        val id3 = PlaylistImportParser.directIdFor("https://cdn.example.com/b.mp3")
        assertEquals(id1, id2)
        assertTrue(id1 != id3)
        assertTrue(id1.startsWith("direct_"))
    }

    @Test
    fun `split artist title handles dashes`() {
        assertEquals("周杰伦" to "晴天", PlaylistImportParser.splitArtistTitle("周杰伦 - 晴天"))
        assertEquals("周杰伦" to "晴天", PlaylistImportParser.splitArtistTitle("周杰伦 — 晴天"))
        assertEquals("" to "七里香", PlaylistImportParser.splitArtistTitle("七里香"))
        assertEquals("周杰伦" to "2 - 晴天", PlaylistImportParser.splitArtistTitle("周杰伦 - 2 - 晴天"))
    }

    @Test
    fun `strip list prefix`() {
        assertEquals("周杰伦 - 晴天", PlaylistImportParser.stripListPrefix("12. 周杰伦 - 晴天"))
        assertEquals("晴天", PlaylistImportParser.stripListPrefix("、晴天"))
        assertEquals("晴天", PlaylistImportParser.stripListPrefix("- 晴天"))
        assertEquals("晴天", PlaylistImportParser.stripListPrefix("1、晴天"))
    }
}
