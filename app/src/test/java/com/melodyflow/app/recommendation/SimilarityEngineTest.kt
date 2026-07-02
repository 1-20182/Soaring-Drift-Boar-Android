package com.melodyflow.app.recommendation

import com.google.gson.Gson
import com.melodyflow.app.db.AudioFeatureDao
import com.melodyflow.app.db.AudioFeatureEntity
import com.melodyflow.app.model.AIRecommendedSong
import com.melodyflow.app.model.Song
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

/**
 * SimilarityEngine 单测：验证三分支打分策略。
 * - 有 MFCC：余弦 60% + 元数据 40%
 * - 无 MFCC（native 降级）：能量 30% + 元数据 70%
 * - 无特征：纯元数据
 */
class SimilarityEngineTest {

    private val dao = mock<AudioFeatureDao>()
    private val engine = SimilarityEngine(dao)

    private fun feature(songId: String, mfcc: FloatArray?, energy: Float = 0.5f): AudioFeatureEntity {
        val mfccJson = if (mfcc != null && mfcc.isNotEmpty()) Gson().toJson(mfcc) else "[]"
        return AudioFeatureEntity(songId = songId, mfccJson = mfccJson, bpm = 120f, energy = energy, musicalKey = 0)
    }

    @Test
    fun rank_emptyCandidates_returnsEmpty() = runTest {
        val seed = Song(id = "seed", name = "种子", artist = "周杰伦", album = "a", pic = "p")
        val result = engine.rankBySimilarity(seed, emptyList())
        assertTrue(result.isEmpty())
    }

    @Test
    fun rank_bothHaveMfcc_usesCosineAndMetadata() = runTest {
        val seed = Song(id = "seed", name = "种子", artist = "周杰伦", album = "叶惠美", pic = "p")
        val mfcc = FloatArray(13) { it.toFloat() }
        whenever(dao.getBySongId("seed")).thenReturn(feature("seed", mfcc, energy = 0.5f))
        val sameArtist = AIRecommendedSong(songName = "同歌手", artist = "周杰伦", album = "叶惠美", songId = "c1", playable = true)
        val diffArtist = AIRecommendedSong(songName = "异歌手", artist = "林俊杰", album = "x", songId = "c2", playable = true)
        whenever(dao.getBySongId("c1")).thenReturn(feature("c1", mfcc, energy = 0.5f))
        whenever(dao.getBySongId("c2")).thenReturn(feature("c2", mfcc, energy = 0.5f))

        val result = engine.rankBySimilarity(seed, listOf(diffArtist, sameArtist))

        assertEquals(2, result.size)
        assertEquals("c1", result.first().candidate.songId)  // 同歌手+同专辑元数据分更高
        assertTrue(result.first().byAudio)
    }

    @Test
    fun rank_noMfcc_usesEnergyAndMetadata() = runTest {
        val seed = Song(id = "seed", name = "种子", artist = "周杰伦", album = "叶惠美", pic = "p")
        whenever(dao.getBySongId("seed")).thenReturn(feature("seed", null, energy = 0.5f))
        val cand = AIRecommendedSong(songName = "候选", artist = "周杰伦", album = "叶惠美", songId = "c1", playable = true)
        whenever(dao.getBySongId("c1")).thenReturn(feature("c1", null, energy = 0.4f))

        val result = engine.rankBySimilarity(seed, listOf(cand))

        assertEquals(1, result.size)
        assertTrue(result.first().byAudio)
        // 能量相似度=1-|0.5-0.4|=0.9；元数据=同歌手0.5+同专辑0.3+同流派0.2=1.0
        // score = 0.9*0.3 + 1.0*0.7 = 0.27 + 0.70 = 0.97
        assertEquals(0.97f, result.first().score, 0.01f)
    }

    @Test
    fun rank_noFeature_usesPureMetadata() = runTest {
        val seed = Song(id = "seed", name = "种子", artist = "周杰伦", album = "叶惠美", pic = "p")
        whenever(dao.getBySongId(any())).thenReturn(null)
        val cand = AIRecommendedSong(songName = "候选", artist = "周杰伦", album = "叶惠美", songId = "c1", playable = true)

        val result = engine.rankBySimilarity(seed, listOf(cand))

        assertEquals(1, result.size)
        assertFalse(result.first().byAudio)
        // 纯元数据：同歌手0.5+同专辑0.3+同流派0.2=1.0
        assertEquals(1.0f, result.first().score, 0.01f)
    }
}
