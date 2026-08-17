package com.melodyflow.app.util

import com.melodyflow.app.model.LyricLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * G1: 网易云 yrc 词级歌词挂载单测。
 * 使用 2026-08-10 实测的真实网易云 yrc 格式：
 *   [行开始毫秒,行时长毫秒](词开始毫秒,词时长毫秒,序号)词(词开始毫秒,...)词…
 */
class LyricParserYrcTest {

    // 实测真实 yrc（id=33894312），行开始毫秒与 LRC [mm:ss.xx] 精确对应
    private val realYrc = """
        [0,1000](0,1000,0) 作词 : 张国祥
        [1000,1000](1000,1000,0) 作曲 : 汤小康
        [12580,3470](12580,250,0)难(12830,300,0)以(13130,370,0)忘(13500,430,0)记(13930,570,0)初(14500,280,0)次(14780,300,0)见(15080,970,0)你
        [16960,3560](16960,240,0)一(17200,350,0)双(17550,470,0)迷(18020,490,0)人(18510,790,0)的(19300,270,0)眼(19570,950,0)睛
    """.trimIndent()

    /** 模拟 LyricParser 的 LRC 解析：行时间戳 [mm:ss.xx] 归一化到毫秒（xx 是百分位）。 */
    private fun lrcLine(timeTag: String, text: String): LyricLine {
        // [mm:ss.xx]
        val mm = timeTag.substring(1, 3).toLong()
        val ss = timeTag.substring(4, 6).toLong()
        val xx = timeTag.substring(7, 9).padEnd(3, '0').toLong()
        return LyricLine(mm * 60000 + ss * 1000 + xx, text)
    }

    @Test
    fun `attachWords 对真实 yrc 格式挂载逐字时间戳`() {
        val lyrics = listOf(
            lrcLine("[00:12.58]", "难以忘记初次见你"),
            lrcLine("[00:16.96]", "一双迷人的眼睛")
        )
        val result = LyricParser.attachWords(lyrics, realYrc)

        // 第一行：8 个词，词时间戳递增且与行时间精确对齐
        val line0 = result[0]
        val words0 = line0.words
        assertTrue("应有词级时间戳", words0 != null && words0.size >= 8)
        assertEquals(12580L, words0!![0].time)
        assertEquals("难", words0[0].text)
        assertEquals("以", words0[1].text)
        assertEquals(12830L, words0[1].time)
        assertEquals("你", words0[7].text)

        // 第二行：7 个词
        val words1 = result[1].words
        assertTrue(words1 != null && words1.size >= 7)
        assertEquals(16960L, words1!![0].time)
        assertEquals("一", words1[0].text)

        // 原文本与时间戳不被修改
        assertEquals("难以忘记初次见你", line0.text)
        assertEquals(12580L, line0.time)
    }

    @Test
    fun `无 yrc 或空 yrc 时原样返回`() {
        val lyrics = listOf(lrcLine("[00:12.58]", "难以忘记初次见你"))
        assertTrue(LyricParser.attachWords(lyrics, null) === lyrics)
        assertTrue(LyricParser.attachWords(lyrics, "   ") === lyrics)
    }

    @Test
    fun `单词行不挂载 words`() {
        // 仅 1 个词标签 → 无逐字价值，保持 words=null
        val singleWordYrc = "[12580,3470](12580,250,0)难"
        val lyrics = listOf(lrcLine("[00:12.58]", "难"))
        val result = LyricParser.attachWords(lyrics, singleWordYrc)
        assertNull(result[0].words)
    }

    @Test
    fun `时间戳不匹配的行原样保留`() {
        // yrc 只覆盖 12580 行，16960 行无对应 → 保持 words=null
        val partialYrc = "[12580,3470](12580,250,0)难(12830,300,0)以"
        val lyrics = listOf(
            lrcLine("[00:12.58]", "难以忘记"),
            lrcLine("[00:16.96]", "一双迷人的眼睛")
        )
        val result = LyricParser.attachWords(lyrics, partialYrc)
        assertTrue(result[0].words != null)
        assertNull(result[1].words)
    }

    @Test
    fun `非 yrc 格式文本不崩溃且原样返回`() {
        val lyrics = listOf(lrcLine("[00:12.58]", "难以忘记"))
        // 旧假设格式（[mm:ss.xx]词）或垃圾文本都不应崩溃
        val wrongFormat = "[00:00.00]这[00:00.50]是[00:01.00]歌"
        val result = LyricParser.attachWords(lyrics, wrongFormat)
        assertEquals(lyrics, result)
    }
}
