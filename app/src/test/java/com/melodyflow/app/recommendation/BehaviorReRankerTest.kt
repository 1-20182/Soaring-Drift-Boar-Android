package com.melodyflow.app.recommendation

import com.melodyflow.app.db.AIRecommendationDao
import com.melodyflow.app.db.AIRecommendationEntity
import com.melodyflow.app.db.FeedbackDao
import com.melodyflow.app.db.FavoriteDao
import com.melodyflow.app.db.FavoriteEntity
import com.melodyflow.app.db.HistoryDao
import com.melodyflow.app.db.ListeningLogDao
import com.melodyflow.app.model.AIRecommendedSong
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

/**
 * BehaviorReRanker 单测：验证收藏歌手加分排序 + dislike 过滤 + 近30天推荐去重。
 *
 * 5 DAO 均为接口，用普通 mockito + whenever（runTest suspend 上下文）stub suspend。
 * listeningLogDao 是 dead param（构造收但未用），传 mock 即可。
 */
class BehaviorReRankerTest {

    private val favDao = mock<FavoriteDao>()
    private val histDao = mock<HistoryDao>()
    private val listeningLogDao = mock<ListeningLogDao>()
    private val feedbackDao = mock<FeedbackDao>()
    private val aiRecDao = mock<AIRecommendationDao>()
    private val ranker = BehaviorReRanker(favDao, histDao, listeningLogDao, feedbackDao, aiRecDao)

    private fun candidate(songId: String, artist: String, genre: String? = null) =
        AIRecommendedSong(songName = "歌$songId", artist = artist, songId = songId, genre = genre, playable = true)

    /** 统一 stub 空行为数据（各用例再覆盖特定 stub）。suspend 以便在 runTest 内调用。 */
    private suspend fun stubEmpty() {
        whenever(favDao.getAllOnce()).thenReturn(emptyList())
        whenever(histDao.getAllOnce()).thenReturn(emptyList())
        whenever(feedbackDao.getAllDislikedSongIds()).thenReturn(emptyList())
        whenever(feedbackDao.getAllDislikedArtists()).thenReturn(emptyList())
        whenever(feedbackDao.getAllDislikedGenres()).thenReturn(emptyList())
        whenever(aiRecDao.getRecentRecommendations(any())).thenReturn(emptyList())
    }

    @Test
    fun reRank_emptyCandidates_returnsEmpty() = runTest {
        stubEmpty()
        val result = ranker.reRank(emptyList())
        assertTrue(result.ranked.isEmpty())
        assertEquals(0, result.filteredOutCount)
    }

    @Test
    fun reRank_favoriteArtistRankedFirst() = runTest {
        stubEmpty()
        whenever(favDao.getAllOnce()).thenReturn(
            listOf(FavoriteEntity(id = "f1", name = "晴天", artist = "周杰伦", album = "叶惠美", pic = "p"))
        )
        val c1 = candidate("s1", artist = "林俊杰")
        val c2 = candidate("s2", artist = "周杰伦")  // 收藏歌手 +40%
        val c3 = candidate("s3", artist = "陈奕迅")

        val result = ranker.reRank(listOf(c1, c2, c3))

        assertEquals(3, result.ranked.size)
        assertEquals("s2", result.ranked.first().songId)
    }

    @Test
    fun reRank_dislikedSongFiltered() = runTest {
        stubEmpty()
        whenever(feedbackDao.getAllDislikedSongIds()).thenReturn(listOf("s1"))
        val c1 = candidate("s1", artist = "周杰伦")  // dislike
        val c2 = candidate("s2", artist = "林俊杰")

        val result = ranker.reRank(listOf(c1, c2))

        assertEquals(1, result.ranked.size)
        assertEquals("s2", result.ranked.first().songId)
        assertEquals(1, result.filteredOutCount)
    }

    @Test
    fun reRank_recentRecommendationFiltered() = runTest {
        stubEmpty()
        val recentEntity = AIRecommendationEntity(
            id = 1,
            timestamp = System.currentTimeMillis(),
            userPrompt = "x",
            playlistName = "p",
            explanation = "e",
            songsJson = """[{"songName":"歌","artist":"a","songId":"s1","playable":true}]""",
            isPlayed = false
        )
        whenever(aiRecDao.getRecentRecommendations(any())).thenReturn(listOf(recentEntity))
        val c1 = candidate("s1", artist = "周杰伦")  // 近30天推过
        val c2 = candidate("s2", artist = "林俊杰")

        val result = ranker.reRank(listOf(c1, c2))

        assertEquals(1, result.ranked.size)
        assertEquals("s2", result.ranked.first().songId)
    }
}
