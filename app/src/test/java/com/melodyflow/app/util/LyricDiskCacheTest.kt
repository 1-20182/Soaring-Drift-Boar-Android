package com.melodyflow.app.util

import com.google.gson.Gson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * ponytail: 歌词磁盘缓存自检——LyricBundle 的 Gson 往返（PlayerActivity 落盘/读盘用的同一模式）
 * 与 songId 净化（防目录穿越）。文件 I/O 本身是 readText/writeText 直读直写，靠设备实测。
 */
class LyricDiskCacheTest {

    private val gson = Gson()

    @Test
    fun lyricBundle_roundTrip_preservesAllFields() {
        val bundle = LyricDiskCache.LyricBundle(
            lrc = "[00:00.00]晴天\n[00:10.00]故事的小黄花",
            translation = "[00:00.00]Sunny day",
            romaji = null,
            yrc = "[0,1000,500]晴|天"
        )
        val json = gson.toJson(bundle)
        val restored = gson.fromJson(json, LyricDiskCache.LyricBundle::class.java)
        assertEquals(bundle.lrc, restored.lrc)
        assertEquals(bundle.translation, restored.translation)
        assertNull(restored.romaji)
        assertEquals(bundle.yrc, restored.yrc)
    }

    @Test
    fun sanitize_stripsPathSeparators() {
        assertEquals("a_b_c", LyricDiskCache.sanitize("a/b\\c"))
        assertEquals("1969519579", LyricDiskCache.sanitize("1969519579"))
        assertEquals("__", LyricDiskCache.sanitize(".."))
        assertEquals("a_b", LyricDiskCache.sanitize("a b"))
    }
}
