package com.melodyflow.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 咪咕 jadeite 直连解析逻辑自检（2026-09-21 青听逆向接入 §5）：
 * - parseSearchResult：`songResultData.resultList[]`（嵌套数组，取 copyrightId 元素）字段映射
 *   （contentId、songName、singerName、lyricUrl、albumImgs.P4）。code 非 "000000" 返回空。
 * - song 的 lrc 字段存 lyricUrl，供 getLyrics 直连下载。
 * 纯 JVM 单测，不依赖网络；search（签名 MD5）/getLyric 走网络，靠设备实测。
 */
class MiguApiParseTest {

    @Test
    fun parseSearchResult_extractsAllFields() {
        // ponytail: 样本对照真机实测 jadeite 返回（code=000000）的 resultList 结构
        val raw = """
            {"code":"000000","songResultData":{"resultList":[[
                {"contentId":"600902000006889366","copyrightId":"60054701923","songName":"晴天",
                 "singerName":"周杰伦","album":"叶惠美",
                 "lyricUrl":"https://tyqk.migu.cn/files/lyric/2023-02-14/e50f2a5e.lrc",
                 "albumImgs":{"P4":"//img.example/cover.jpg"}}
            ]]}}
        """.trimIndent()
        val songs = MiguApi.parseSearchResult(raw)
        assertEquals(1, songs.size)
        val s = songs[0]
        assertEquals("晴天", s.name)
        assertEquals("周杰伦", s.artist)
        assertEquals("叶惠美", s.album)
        assertEquals("600902000006889366", s.id)
        assertEquals("migu", s.source)
        // lrc 存 lyricUrl，供 getLyrics 直连下载
        assertTrue(s.lrc?.startsWith("https://tyqk.migu.cn/") == true)
        // albumImgs.P4 拼 https 封面
        assertEquals("https://img.example/cover.jpg", s.pic)
    }

    @Test
    fun parseSearchResult_noAlbumImgs_fallbacksToImgField() {
        // ponytail: 真机实测大量 jadeite 条目只有 `img` 字段（d.musicapp.migu.cn/...webp），
        // 缺它 → 封面全占位（2026-09-21 咪咕封面加载不出来根因之一）。
        val raw = """{"code":"000000","songResultData":{"resultList":[[
            {"contentId":"9","copyrightId":"c9","songName":"雾里看花","singerName":"那英",
             "img":"https://d.musicapp.migu.cn/data/oss/resource/00/5l/4k/x.webp"}
        ]]}}"""
        val songs = MiguApi.parseSearchResult(raw)
        assertEquals(1, songs.size)
        assertEquals("https://d.musicapp.migu.cn/data/oss/resource/00/5l/4k/x.webp", songs[0].pic)
    }

    @Test
    fun parseSearchResult_wrongCode_returnsEmpty() {
        val raw = """{"code":"411","songResultData":{}}}"""
        assertTrue(MiguApi.parseSearchResult(raw).isEmpty())
    }

    @Test
    fun parseSearchResult_missingCopyrightId_skipped() {
        // 无 copyrightId 的元素被跳过（防止无法播放的匹配项）
        val raw = """{"code":"000000","songResultData":{"resultList":[
            {"contentId":"1","songName":"无版权"},
            {"contentId":"2","copyrightId":"c2","songName":"有效","singerName":"s"}
        ]}}"""
        val songs = MiguApi.parseSearchResult(raw)
        assertEquals(1, songs.size)
        assertEquals("2", songs[0].id)
    }

    @Test
    fun parseSearchResult_singerNameFallbackToSingerList() {
        val raw = """{"code":"000000","songResultData":{"resultList":[[
            {"contentId":"3","copyrightId":"c3","songName":"晴","singerList":[{"name":"周杰伦"}]}
        ]]}}"""
        val songs = MiguApi.parseSearchResult(raw)
        assertEquals("周杰伦", songs[0].artist)
    }

    @Test
    fun parseSearchResult_emptyJson_returnsEmpty() {
        assertTrue(MiguApi.parseSearchResult("{}").isEmpty())
        assertTrue(MiguApi.parseSearchResult("not json").isEmpty())
    }
}