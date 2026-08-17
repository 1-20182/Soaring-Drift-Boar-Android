package com.melodyflow.app.db

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.melodyflow.app.model.Song
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * ponytail: 播放队列持久化自检——MusicService.persistQueue/restoreQueue 用的正是
 * Gson + TypeToken<List<Song>> 序列化模式，验证 List<Song> 往返不丢字段（含可空字段）。
 * Room 落库/迁移靠设备实测，不在单测范围。
 */
class QueuePersistenceTest {

    private val gson = Gson()

    @Test
    fun songList_roundTrip_preservesAllFields() {
        val songs = listOf(
            Song(
                id = "1969519579", name = "晴天", artist = "周杰伦", album = "叶惠美",
                pic = "https://p1.music.126.net/cover.jpg", url = "https://example.com/a.mp3",
                lrc = "[00:00.00]晴天", duration = 269000L, isCached = false,
                source = "netease", vid = null, mid = null
            ),
            Song(
                id = "002Zkt5S2mABwj", name = "七里香", artist = "周杰伦", album = "七里香",
                pic = "https://p1.music.126.net/cover2.jpg", url = null, lrc = null,
                duration = 269000L, isCached = true,
                source = "tencent", vid = "v123", mid = "002Zkt5S2mABwj"
            )
        )

        val json = gson.toJson(songs)
        val restored: List<Song> = gson.fromJson(json, object : TypeToken<List<Song>>() {}.type)

        assertEquals(songs.size, restored.size)
        val first = restored[0]
        assertEquals("1969519579", first.id)
        assertEquals("晴天", first.name)
        assertEquals("周杰伦", first.artist)
        assertEquals("叶惠美", first.album)
        assertEquals("https://p1.music.126.net/cover.jpg", first.pic)
        assertEquals("https://example.com/a.mp3", first.url)
        assertEquals("[00:00.00]晴天", first.lrc)
        assertEquals(269000L, first.duration)
        assertEquals("netease", first.source)
        assertNull(first.vid)
        assertNull(first.mid)

        val second = restored[1]
        assertEquals("002Zkt5S2mABwj", second.id)
        assertNull(second.url)
        assertNull(second.lrc)
        assertEquals("tencent", second.source)
        assertEquals("v123", second.vid)
        assertEquals("002Zkt5S2mABwj", second.mid)
    }
}
