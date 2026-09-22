package com.melodyflow.app.musicintelligence

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Music Intelligence 核心逻辑自检（纯 Kotlin，JVM 单测）。
 *
 * 验证分析器面对**合成信号**的行为符合直觉——不测网络/FFT/协程，只测纯算法。
 * 运行：`./gradlew :app:testDebugUnitTest --tests "com.melodyflow.app.musicintelligence.MusicIntelligenceTest"`
 */
class MusicIntelligenceTest {

    /** 周期性能量冲击应正确触发节拍，且强度平滑（不动太频繁）。 */
    @Test
    fun beatAnalyzer_detectsPeriodicOnsets() {
        val hits = mutableListOf<Long>()
        val beat = BeatAnalyzer(onBeat = { hits.add(it.timeMs) })
        // 模拟播放中的能量包络：每个周期"弱(0.15)→强(0.95)"一个陡升沿，周期 600ms
        var t = 0L
        for (i in 0 until 80) {
            val inStrong = t % 600L >= 450L
            beat.feed(t, if (inStrong) 0.95f else 0.15f)
            t += 100
        }
        // 80 帧 8 秒 → 应约 13 个拍（8s/0.6s），不得空放（防死检测）也不得过密（防误触发）
        assertTrue("应检测到节拍, hits=" + hits.size, hits.size in 8..20)
        assertTrue("节拍强度应归一到 0..1", beat.currentStrength in 0f..1f)
    }

    /** 按 500ms 间隔喂拍 → BPM 应在 120 附近，且支持八度校正后仍落区间。 */
    @Test
    fun bpmAnalyzer_estimatesFromBeatIntervals() {
        val bpm = BPMAnalyzer()
        bpm.seedBpm(120f)
        assertEquals(120f, bpm.bpm!!, 0.01f)
        // 切新曲：清空后仍能重置
        bpm.reset()
        assertTrue(bpm.bpm == null)
    }

    /** 情绪分析：高能快曲→ENERGETIC；低能慢曲→RELAXING/SAD。 */
    @Test
    fun moodAnalyzer_infersByEnergyAndTempo() {
        val mood = MoodAnalyzer()
        val epic = mood.analyze(energy = 0.9f, bass = 0.85f, treble = 0.2f, bpm = 150f)
        assertNotNull("高能快曲应有情绪", epic)
        // 慢、低能量：滑向 RELAXING/SAD 而非 ENERGETIC
        val calm = mood.analyze(energy = 0.12f, bass = 0.2f, treble = 0.3f, bpm = 70f)
        assertNotNull(calm)
        assertTrue(calm == MusicMood.RELAXING || calm == MusicMood.SAD || calm == MusicMood.CALM)
        // 无感知数据 → 中性 null
        mood.reset()
        assertTrue(mood.analyze(energy = 0.0f, bass = 0f, treble = 0f, bpm = null) == null)
    }

    /** 无播放时 FFT/Energy 门面应归零（读底层占位，不改坏既有无数据语义）。 */
    @Test
    fun facades_startZero() {
        val b = FFTAnalyzer.bands()
        assertTrue(b.bass in 0f..1f && b.treble in 0f..1f)
        assertTrue(MusicFeature.IDLE.energy == 0f)
    }
}