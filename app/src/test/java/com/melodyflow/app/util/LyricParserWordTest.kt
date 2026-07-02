package com.melodyflow.app.util

import com.melodyflow.app.model.LyricLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ponytail: V3 词级 LRC 解析契约不变量最小自检。
 * 覆盖：纯行级（向后兼容）/ 纯词级 / 混合 / 词级文本拼接。
 */
class LyricParserWordTest {

    @Test
    fun `pure line-level LRC keeps words null`() {
        val lrc = "[00:01.00]hello world\n[00:03.50]second line"
        val lines = LyricParser.parse(lrc)
        assertEquals(2, lines.size)
        assertNull(lines[0].words)
        assertEquals("hello world", lines[0].text)
        assertEquals(1000L, lines[0].time)
    }

    @Test
    fun `word-level LRC parses words with timestamps`() {
        val lrc = "[00:01.00]<00:01.00>hello <00:01.50>world"
        val lines = LyricParser.parse(lrc)
        assertEquals(1, lines.size)
        val words = lines[0].words
        assertNotNull(words)
        assertEquals(2, words!!.size)
        assertEquals("hello", words[0].text)
        assertEquals(1000L, words[0].time)
        assertEquals("world", words[1].text)
        assertEquals(1500L, words[1].time)
    }

    @Test
    fun `word-level display text concatenates word texts`() {
        val lrc = "[00:00.50]<00:00.50>foo <00:01.00>bar <00:01.50>baz"
        val lines = LyricParser.parse(lrc)
        assertEquals("foobarbaz", lines[0].text)
    }

    @Test
    fun `mixed line and word level across lines`() {
        val lrc = "[00:01.00]line only\n[00:02.00]<00:02.00>word1 <00:02.50>word2"
        val lines = LyricParser.parse(lrc)
        assertEquals(2, lines.size)
        assertNull(lines[0].words)
        assertNotNull(lines[1].words)
        assertTrue(lines[1].words!!.size == 2)
    }
}
