package com.melodyflow.app.musicintelligence

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ponytail: SongDNA 纯算法自检——不依赖网络/mock/Android。
 * 校验增量跟踪的归一化边界：数据不足返回 null、恒定能量动态范围≈0、
 * 高低对比大动态范围≈1、高频占比决定光谱平衡。
 */
class SongDnaTest {

    private fun feed(
        frames: Int,
        energy: Float,
        bass: Float,
        treble: Float,
        beat: Float = 0f,
    ): SongDNA? {
        val t = SongDnaMath.Tracker()
        var out: SongDNA? = null
        repeat(frames) {
            out = SongDnaMath.update(t, energy, bass, treble, beat, tempo = null)
        }
        return out
    }

    @Test
    fun `insufficient samples returns null`() {
        var t = SongDnaMath.Tracker()
        // 少于 MIN_SAMPLE(28) 帧，即便能量充足也不产出图谱
        val out = SongDnaMath.update(t, 0.5f, 0.3f, 0.6f, 0f, tempo = null)
        assertNull(out)
    }

    @Test
    fun `low energy stays null regardless of sample count`() {
        val out = feed(frames = 80, energy = 0.01f, bass = 0.2f, treble = 0.2f)
        assertNull(out)
    }

    @Test
    fun `constant loudness yields near-zero dynamic range`() {
        val dna = feed(frames = 120, energy = 0.5f, bass = 0.3f, treble = 0.6f)
        assertTrue(dna != null)
        // 恒等响度：峰值=谷值，动态范围应趋近 0
        assertTrue("dynamicRange=${dna!!.dynamicRange}", dna.dynamicRange < 0.15f)
    }

    @Test
    fun `contrasting loudness yields high dynamic range`() {
        val t = SongDnaMath.Tracker()
        var out: SongDNA? = null
        repeat(120) { i ->
            val e = if (i % 4 < 2) 0.9f else 0.05f
            out = SongDnaMath.update(t, e, 0.3f, 0.6f, 0f, tempo = null)
        }
        val dna = out ?: error("dna should be ready")
        // 大起大落：动态范围应趋近 1
        assertTrue("dynamicRange=${dna.dynamicRange}", dna.dynamicRange > 0.6f)
    }

    @Test
    fun `bright sound yields high spectral balance`() {
        // 高频占比高 -> treble/(bass+treble) 趋近 1
        val dna = feed(frames = 120, energy = 0.5f, bass = 0.1f, treble = 0.9f)
        assertTrue("spectralBalance=${dna!!.spectralBalance}", dna.spectralBalance > 0.7f)
    }

    @Test
    fun `bass-heavy sound yields low spectral balance`() {
        val dna = feed(frames = 120, energy = 0.5f, bass = 0.9f, treble = 0.1f)
        assertTrue("spectralBalance=${dna!!.spectralBalance}", dna.spectralBalance < 0.3f)
    }

    @Test
    fun `tempo is captured and normalized range is valid`() {
        val t = SongDnaMath.Tracker()
        repeat(120) {
            SongDnaMath.update(t, 0.5f, 0.3f, 0.6f, 0f, tempo = 128f)
        }
        val dna = SongDnaMath.update(t, 0.5f, 0.3f, 0.6f, 0f, tempo = 128f) ?: error("dna should be ready")
        assertEquals(128f, dna.tempo ?: -1f, 0.001f)
        assertTrue(dna.energy in 0f..1f)
        assertTrue(dna.rhythm in 0f..1f)
    }
}
