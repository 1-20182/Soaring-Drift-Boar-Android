package com.melodyflow.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ponytail: 核心解析逻辑自检——不依赖网络/mock，用真实 API 返回结构的样本 JSON 验证
 * parseSearchResult / parseSongUrl 的字段提取与边界行为。
 *
 * 覆盖用户指定的三条核心路径中可离线验证的部分：
 * - parseSearchResult（QQ + 酷狗）：字段映射正确性
 * - parseSongUrl（getSongUrl 的解析段）：空 purl 返回 null（VIP 试听 URL 回归 bug）
 * getSongUrl/getCrossSourceUrl 本身是网络 suspend 函数，靠设备实测覆盖，不在单测范围。
 */
class MusicApiParseTest {

    // ===== QQ 音乐 parseSearchResult =====

    @Test
    fun qq_parseSearchResult_extractsAllFields() {
        // ponytail: 样本对照 QQ musicu.fcg 搜索返回的 data.song.list 结构
        val raw = """
            {"data":{"song":{"list":[
                {"songmid":"002Zkt5S2mABwj","songname":"晴天","songid":1000,
                 "singer":[{"name":"周杰伦"}],"albumname":"叶惠美","albummid":"002Neh8l0RxIVZ","interval":269}
            ]}}}
        """.trimIndent()
        val songs = QqMusicApi.parseSearchResult(raw)
        assertEquals(1, songs.size)
        val s = songs[0]
        assertEquals("晴天", s.name)
        assertEquals("周杰伦", s.artist)
        assertEquals("叶惠美", s.album)
        assertEquals("002Zkt5S2mABwj", s.mid)
        assertEquals("1000", s.id)
        assertEquals("tencent", s.source)
        assertEquals(269000L, s.duration)
        assertTrue(s.pic.contains("T002R300x300M000002Neh8l0RxIVZ"))
    }

    @Test
    fun qq_parseSearchResult_skipsEntryMissingSongmid() {
        val raw = """{"data":{"song":{"list":[
            {"songname":"无mid曲"},{"songmid":"002X","songname":"有效曲"}]}}}"""
        val songs = QqMusicApi.parseSearchResult(raw)
        assertEquals(1, songs.size)
        assertEquals("有效曲", songs[0].name)
    }

    // ===== 酷狗 parseSearchResult =====

    @Test
    fun kugou_parseSearchResult_extractsAllFields() {
        val raw = """
            {"data":{"lists":[
                {"FileHash":"abc123def","OriSongName":"晴天","SingerName":"周杰伦",
                 "AlbumName":"叶惠美","Duration":269,
                 "Image":"http://imge.kugou.com/stdmusic/{size}/20200103/xxx.jpg"}
            ]}}
        """.trimIndent()
        val songs = KuGouApi.parseSearchResult(raw)
        assertEquals(1, songs.size)
        val s = songs[0]
        assertEquals("晴天", s.name)
        assertEquals("周杰伦", s.artist)
        assertEquals("叶惠美", s.album)
        assertEquals("abc123def", s.id) // 酷狗用 hash 作 id
        assertEquals("kugou", s.source)
        assertEquals(269000L, s.duration)
        // ponytail: 封面 {size}→150 + http→https
        assertTrue(s.pic.contains("/150/"))
        assertTrue(s.pic.startsWith("https://"))
    }

    @Test
    fun kugou_parseSearchResult_emptyList_returnsEmpty() {
        val raw = """{"data":{"lists":[]}}"""
        assertTrue(KuGouApi.parseSearchResult(raw).isEmpty())
    }

    // ===== QQ parseSongUrl（getSongUrl 解析段）=====

    @Test
    fun qq_parseSongUrl_emptyPurl_returnsNull() {
        // ponytail: 回归 bug——VIP/未登录歌曲 purl 为空，旧代码拼试听 URL 导致 45s 切歌。
        // 必须返回 null 触发跨源回退。
        val raw = """{"req_0":{"data":{"midurlinfo":[{"songmid":"002Z","purl":""}],
                  "sip":["https://dl.stream.qqmusic.qq.com/"]}}}"""
        assertNull(QqMusicApi.parseSongUrl(raw, "002Z"))
    }

    @Test
    fun qq_parseSongUrl_validPurl_returnsHttpsUrl() {
        val raw = """{"req_0":{"data":{"midurlinfo":[{"songmid":"002Z",
                  "purl":"M500002Z.mp3"}],"sip":["http://dl.stream.qqmusic.qq.com/"]}}}"""
        val url = QqMusicApi.parseSongUrl(raw, "002Z")
        assertNotNull(url)
        // ponytail: http sip 必须升级为 https（Android 9+ 明文禁令）
        assertTrue(url!!.startsWith("https://dl.stream.qqmusic.qq.com/M500002Z.mp3"))
    }

    @Test
    fun qq_parseSongUrl_noMatchingMid_returnsNull() {
        val raw = """{"req_0":{"data":{"midurlinfo":[{"songmid":"other","purl":"x.mp3"}]}}}"""
        assertNull(QqMusicApi.parseSongUrl(raw, "002Z"))
    }

    // ===== 健壮性：畸形输入 =====

    @Test
    fun parseSearchResult_malformedJson_returnsEmpty() {
        assertTrue(QqMusicApi.parseSearchResult("not json").isEmpty())
        assertTrue(KuGouApi.parseSearchResult("").isEmpty())
        assertTrue(QqMusicApi.parseSearchResult("""{"unexpected":1}""").isEmpty())
    }
}
