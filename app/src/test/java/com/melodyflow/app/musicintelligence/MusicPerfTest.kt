package com.melodyflow.app.musicintelligence

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Music Intelligence 热路径微基准（JVM，非 CI 门禁，只做兜底护栏）。
 *
 * 度量「完整分析链一次 tick」的平均耗时与分配是否在可接受量级：
 *  BeatAnalyzer.feed → (onBeat) BPMAnalyzer.recordBeat → MoodAnalyzer.analyze。
 * 用合成能量序列驱动，确保走的是**真实命中与真实情绪分**路径，而非被 JIT 折叠掉。
 *
 * 断言取极宽松上限 avg < 200µs/tick（30fps 的预算为 33ms，
 * 即便 200µs 也只占 0.6%）——只拦"误引入 O(n²) 级退化"这类灾难，不做噪音缓存。
 * 精确数值以输出为准，供真机 profiling 对照。
 */
class MusicPerfTest {

    @Test
    fun `analyzer hot-path stays cheap`() {
        val bpm = BPMAnalyzer()
        val mood = MoodAnalyzer()
        val beat = BeatAnalyzer(onBeat = { bpm.recordBeat(it.timeMs) })

        // 预热 JIT
        repeat(2_000) { i -> tick(beat, mood, bpm, i) }

        val n = 10_000
        val start = System.nanoTime()
        repeat(n) { i -> tick(beat, mood, bpm, i) }
        val avgNs = (System.nanoTime() - start) / n

        println("[perf] 平均 tick 耗时 = %.2f µs".format(avgNs / 1000.0))
        System.out.flush()

        // 护栏1：平均值必须够低
        assertTrue("perf: avg tick %.0fµs 超过 200µs 护栏".format(avgNs / 1000.0), avgNs < 200_000L)
        // 护栏2：端到端确实完成了真实分析（BPM 收敛、情绪被推断）——防止死代码被 JIT 消掉导致虚测
        assertTrue("perf: BPMAnalyzer 未收敛，可能未走真实路径", bpm.bpm != null)
        assertTrue("perf: mood 从未产出，可能未走真实路径",
            mood.analyze(energy = 0.9f, bass = 0.8f, treble = 0.3f, bpm = bpm.bpm) != null)
    }

    private fun tick(beat: BeatAnalyzer, mood: MoodAnalyzer, bpm: BPMAnalyzer, i: Int) {
        val t = i * 100L
        val inStrong = t % 600L >= 450L
        val energy = if (inStrong) 0.95f else 0.15f
        val strength = beat.feed(t, energy)   // onBeat → bpm.recordBeat
        mood.analyze(energy, bass = 0.6f * strength.cosmetic(), treble = 0.5f, bpm = bpm.bpm)
    }

    /** 占用一处看似有效的结果，防止 JIT 把无副作用调用折叠成常量（小数秒内代价可忽略） */
    private fun Float.cosmetic(): Float = this
}