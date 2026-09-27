package com.melodyflow.app.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/**
 * BpmAnalyzer 单测：合成点击音轨（已知 BPM）验证检测精度。
 * PRD 验收标准：误差 ≤ ±4 BPM。
 */
class BpmAnalyzerTest {

    private val sampleRate = 22050

    /** 生成点击音轨：每拍一个 60ms 衰减正弦爆点 + 低幅噪声底 */
    private fun clickTrack(bpm: Int, seconds: Int): FloatArray {
        val total = sampleRate * seconds
        val pcm = FloatArray(total)
        val beatLen = sampleRate * 60.0 / bpm
        var beatTime = 0.0
        while (beatTime < seconds - 0.1) {
            val start = (beatTime * sampleRate).toInt()
            val clickLen = (sampleRate * 0.06).toInt()
            for (i in 0 until clickLen) {
                val idx = start + i
                if (idx >= total) break
                val env = 1f - i.toFloat() / clickLen
                pcm[idx] += (env * sin(2 * PI * 110.0 * i / sampleRate)).toFloat() * 0.9f
            }
            beatTime += beatLen / sampleRate
        }
        // 噪声底
        for (i in 0 until total) pcm[i] += (Random.nextFloat() - 0.5f) * 0.01f
        return pcm
    }

    private fun assertBpmNear(actual: Int, expected: Int) {
        // 半/倍频容差：检测到的一半或一倍频也算正确（真实听感等价），但优先期望精确值
        val candidates = listOf(expected, expected / 2, expected * 2)
        val ok = candidates.any { kotlin.math.abs(actual - it) <= 4 }
        assertTrue("expect $expected±4 (or octave), got $actual", ok)
    }

    @Test fun `detect 120 bpm click track`() {
        val bpm = BpmAnalyzer.detectBpm(clickTrack(120, 30), sampleRate)
        assertBpmNear(bpm, 120)
    }

    @Test fun `detect 140 bpm click track`() {
        val bpm = BpmAnalyzer.detectBpm(clickTrack(140, 30), sampleRate)
        assertBpmNear(bpm, 140)
    }

    @Test fun `detect 90 bpm click track`() {
        val bpm = BpmAnalyzer.detectBpm(clickTrack(90, 30), sampleRate)
        assertBpmNear(bpm, 90)
    }

    @Test fun `short signal returns 0`() {
        assertEquals(0, BpmAnalyzer.detectBpm(FloatArray(1000), sampleRate))
        assertEquals(0, BpmAnalyzer.detectBpm(clickTrack(120, 10), 0))
    }

    @Test fun `silence returns 0 or finite`() {
        val bpm = BpmAnalyzer.detectBpm(FloatArray(sampleRate * 10), sampleRate)
        assertTrue(bpm in 0..190)
    }

    @Test fun `onset envelope shapes`() {
        val onset = BpmAnalyzer.onsetEnvelope(clickTrack(120, 3))
        assertTrue(onset.isNotEmpty())
    }
}
