package com.melodyflow.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 歌单搜索（`type=1000`）响应解析单测。
 *
 * 推荐里的「曲风召回」改成走歌单（歌单名就是曲风标签）后，这条解析链是召回的地基：
 * 解析路径写错的表现是「永远 0 个歌单」，真机排查成本很高（还会被上游 405 限流干扰）。
 */
class PlaylistSearchParseTest {

    private val okBody = """
        {"result":{"playlists":[
          {"id":6725424330,"name":"电子合成器浪潮（迷幻电子）","coverImgUrl":"http://p1.music.126.net/a.jpg","trackCount":50},
          {"id":123,"name":"影视金曲精选","coverImgUrl":"https://p2.music.126.net/b.jpg"},
          {"name":"没有 id 的记录"}
        ]},"code":200}
    """.trimIndent()

    @Test
    fun `parses_playlists_and_upgrades_cover`() {
        val list = PlaylistSearchParser.parse(okBody)
        assertEquals(2, list.size)                        // 缺 id 的那条被丢掉
        assertEquals("电子合成器浪潮（迷幻电子）", list[0].name)
        assertEquals("6725424330", list[0].id)
        assertTrue(list[0].picUrl.orEmpty().startsWith("https://")) // http 封面必须升级（Android 9+ 禁明文）
        assertTrue(list[0].isPlaylist)
    }

    @Test
    fun `rate_limited_or_error_body_returns_empty`() {
        assertEquals(0, PlaylistSearchParser.parse("""{"msg":"操作频繁，请稍候再试","code":405}""").size)
        assertEquals(0, PlaylistSearchParser.parse("").size)
        assertEquals(0, PlaylistSearchParser.parse("not json").size)
        assertEquals(0, PlaylistSearchParser.parse("""{"result":{}}""").size)
    }
}
