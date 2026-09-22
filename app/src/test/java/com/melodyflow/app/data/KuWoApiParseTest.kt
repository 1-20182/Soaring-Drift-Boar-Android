package com.melodyflow.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 酷我直连解析逻辑自检（2026-09-21 青听逆向接入）：
 * - parseSearchResult：`abslist[]` 字段映射（MUSICRID→去前缀 id、SONGNAME、ARTIST、ALBUM、DURATION）。
 * - MUSIC_ 前缀剥离：MUSIC_228908 → 228908。
 * - timeToLrcTimestamp：秒字符串 → LRC [mm:ss.xx]。
 * 纯 JVM 单测，不依赖网络；getPlayUrl/getLyric 走网络，靠设备实测。
 */
class KuWoApiParseTest {

    @Test
    fun parseSearchResult_extractsAllFields() {
        // ponytail: 样本对照 search.kuwo.cn r.s 实测返回的 abslist 结构
        val raw = """
            {"TOTAL":"2","abslist":[
                {"MUSICRID":"MUSIC_228908","SONGNAME":"晴天","ARTIST":"周杰伦","ALBUM":"叶惠美",
                 "DURATION":"269","ALBUMID":"1293",
                 "web_albumpic_short":"120/s3s94/93/211513640.jpg"}
            ]}
        """.trimIndent()
        val songs = KuWoApi.parseSearchResult(raw)
        assertEquals(1, songs.size)
        val s = songs[0]
        assertEquals("晴天", s.name)
        assertEquals("周杰伦", s.artist)
        assertEquals("叶惠美", s.album)
        // MUSIC_ 前缀剥离，id 为可播放的纯数字
        assertEquals("228908", s.id)
        assertEquals("kuwo", s.source)
        // DURATION 为秒，转成毫秒
        assertEquals(269000L, s.duration)
        // 封面优先走 web_albumpic_short 拼全 URL（复现 2026-09-21 实机占位色块 bug）
        assertEquals("https://img1.kuwo.cn/star/albumcover/120/s3s94/93/211513640.jpg", s.pic)
    }

    @Test
    fun parseSearchResult_blankName_skipped() {
        val raw = """{"abslist":[{"MUSICRID":"MUSIC_1","SONGNAME":"  ","ARTIST":"x"}]}"""
        assertTrue(KuWoApi.parseSearchResult(raw).isEmpty())
    }

    @Test
    fun parseSearchResult_emptyJson_returnsEmpty() {
        assertTrue(KuWoApi.parseSearchResult("{}").isEmpty())
        assertTrue(KuWoApi.parseSearchResult("not json").isEmpty())
    }

    @Test
    fun timeToLrcTimestamp_handlesSecondsFmt() {
        assertEquals("[00:02.25]", KuWoApi.timeToLrcTimestamp("2.25"))
        assertEquals("[00:00.00]", KuWoApi.timeToLrcTimestamp("0.0"))
        assertEquals("[04:40.00]", KuWoApi.timeToLrcTimestamp("280.0"))
        assertEquals("", KuWoApi.timeToLrcTimestamp("abc"))
    }
}