package com.melodyflow.app.recommendation

import com.melodyflow.app.data.ApiResult
import com.melodyflow.app.model.AIRecommendedSong
import com.melodyflow.app.model.Song
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

/**
 * CandidateAligner 单测：验证候选集对齐曲库 + 三级降级 + 缺位补全。
 *
 * 用 fake lambda 替代 mock MusicRepository——MusicRepository 是 final 类，
 * mockito 对 final 类的 suspend 方法 stub 不生效（4.x / 5.x 均如此）。
 * 把依赖降为两个 suspend 函数类型参数后，测试用 [FakeRepo] 配置命中表，行为确定、零外部依赖。
 */
class CandidateAlignerTest {

    private fun song(id: String, name: String, artist: String = "周杰伦") =
        Song(id = id, name = name, artist = artist, album = "专辑", pic = "http://pic/$id", url = "http://url/$id")

    /** 可配置的 fake：按 query 精确命中，未配置的 query 走 default */
    private class FakeRepo(
        val searchResults: MutableMap<String, List<Song>> = mutableMapOf(),
        val searchArtistResults: MutableMap<String, List<Song>> = mutableMapOf(),
        val defaultSearch: List<Song> = emptyList(),
        val defaultSearchArtist: List<Song> = emptyList()
    ) {
        suspend fun search(q: String): ApiResult<List<Song>> =
            ApiResult.Success(searchResults[q] ?: defaultSearch)

        suspend fun searchArtist(q: String): ApiResult<List<Song>> =
            ApiResult.Success(searchArtistResults[q] ?: defaultSearchArtist)
    }

    @Test
    fun align_emptyCandidates_returnsEmptyWithFullMissing() = runTest {
        val fake = FakeRepo()
        val aligner = CandidateAligner(fake::search, fake::searchArtist)

        val result = aligner.align(candidates = emptyList(), limit = 5)

        assertTrue(result.aligned.isEmpty())
        assertEquals(5, result.missingCount)
        assertEquals(0, result.totalCount)
    }

    @Test
    fun align_allVerified_returnsAlignedPlayable() = runTest {
        val fake = FakeRepo(
            searchResults = mutableMapOf("晴天 周杰伦" to listOf(song("s1", "晴天")))
        )
        val aligner = CandidateAligner(fake::search, fake::searchArtist)

        val result = aligner.align(
            candidates = listOf(AIRecommendedSong(songName = "晴天", artist = "周杰伦")),
            limit = 1
        )

        assertEquals(1, result.aligned.size)
        val aligned = result.aligned.first()
        assertEquals("s1", aligned.songId)
        assertEquals("http://url/s1", aligned.url)
        assertEquals("http://pic/s1", aligned.pic)
        assertTrue(aligned.playable)
        assertEquals(0, result.missingCount)
    }

    @Test
    fun align_partialMissing_fillsByArtist() = runTest {
        val fake = FakeRepo(
            searchResults = mutableMapOf(
                "七里香 周杰伦" to listOf(song("s1", "七里香"))
            ),
            searchArtistResults = mutableMapOf(
                "周杰伦" to listOf(song("s2", "稻香"))
            )
        )
        val aligner = CandidateAligner(fake::search, fake::searchArtist)

        val result = aligner.align(
            candidates = listOf(
                AIRecommendedSong(songName = "七里香", artist = "周杰伦"),
                AIRecommendedSong(songName = "不存在XYZ", artist = "")
            ),
            limit = 2
        )

        assertEquals(2, result.aligned.size)
        val filled = result.aligned.firstOrNull { it.reason == "同歌手补全" }
        assertNotNull(filled)
        assertEquals("s2", filled!!.songId)
        assertTrue(filled.playable)
    }

    @Test
    fun align_threeLevelFallback() = runTest {
        val fake = FakeRepo(
            searchResults = mutableMapOf(
                "夜曲 周杰伦" to emptyList(),
                "夜曲" to listOf(song("s9", "夜曲"))
            )
        )
        val aligner = CandidateAligner(fake::search, fake::searchArtist)

        val result = aligner.align(
            candidates = listOf(AIRecommendedSong(songName = "夜曲", artist = "周杰伦")),
            limit = 1
        )

        assertEquals(1, result.aligned.size)
        assertEquals("s9", result.aligned.first().songId)
        assertTrue(result.aligned.first().playable)
    }
}
