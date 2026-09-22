package com.melodyflow.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * WebDavClient 纯 Kotlin 函数单测（惯例：只测纯函数；XML 解析依赖 android XmlPullParser stub，
 * Basic 鉴权依赖 android.util.Base64 —— 两者都只能在真机/仪器测试覆盖，此处不测）。
 * 回归锚点：resolveHref 对「绝对路径 href（/dav/sub/）」必须保留 scheme://host（曾丢域名致 404）。
 */
class WebDavParseTest {

    @Test
    fun resolveHref_absolutePassthrough() {
        assertEquals(
            "https://a.com/dav/x.mp3",
            WebDavClient.resolveHref("https://a.com/dav/", "https://a.com/dav/x.mp3")
        )
    }

    @Test
    fun resolveHref_absolutePathKeepsHost() {
        assertEquals(
            "https://a.com/dav/sub/",
            WebDavClient.resolveHref("https://a.com/dav/music/", "/dav/sub/")
        )
        assertEquals(
            "http://a.com:5244/dav/f/%E6%99%B4%E5%A4%A9.mp3",
            WebDavClient.resolveHref("http://a.com:5244/dav/", "/dav/f/%E6%99%B4%E5%A4%A9.mp3")
        )
    }

    @Test
    fun resolveHref_relativePathJoinsAfterHost() {
        assertEquals(
            "https://a.com/sub/x.mp3",
            WebDavClient.resolveHref("https://a.com/dav/", "sub/x.mp3")
        )
    }

    @Test
    fun isAudio_coversCommonAudioExts_andRejectsOthers() {
        assertTrue(WebDavClient.isAudio("a.MP3"))
        assertTrue(WebDavClient.isAudio("b.flac"))
        assertTrue(WebDavClient.isAudio("c.m4a"))
        assertTrue(WebDavClient.isAudio("d.opus"))
        assertFalse(WebDavClient.isAudio("e.jpg"))
        assertFalse(WebDavClient.isAudio("nostream"))
    }
}
