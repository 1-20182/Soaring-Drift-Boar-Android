package com.melodyflow.app.ui.view

import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sin

/**
 * [PcmWaveEngine] 纯逻辑单测（引擎不依赖 Android，可直接在 JVM 跑）。
 *
 * 本次重构把「6 段正弦相位旋转求和的扭动虫」改为**频谱包络**：
 * 横轴 = 频率、纵轴 = 该频段实时能量（0..1 非负，表示频段幅度）。
 * 测试覆盖：
 * - 输出是「频谱包络」：各列有空间起伏（非平线），低频偏重信号左高右低；
 * - 真实落频：低频信号左高、高频信号右高（wave 落进音频分区）；
 * - 实时：停喂按帧衰减归零、极端/空/全零输入不崩、恒在 0..1、单帧变化不闪。
 */
class PcmWaveEngineTest {

    /** 合成一段"像音乐"的多频正弦信号（默认低频偏重） */
    private fun musicBlock(
        n: Int,
        bass: Double = 0.30,
        mid: Double = 0.26,
        high: Double = 0.10,
        treble: Double = 0.05,
        phase0: Int = 0
    ): ShortArray {
        val out = ShortArray(n)
        for (i in 0 until n) {
            val t = (i + phase0) / 44100.0
            val v = bass * sin(2 * Math.PI * 110 * t) +
                mid * sin(2 * Math.PI * 440 * t) +
                high * sin(2 * Math.PI * 2000 * t) +
                treble * sin(2 * Math.PI * 6000 * t)
            out[i] = (v * 32767.0).toInt().coerceIn(-32768, 32767).toShort()
        }
        return out
    }

    /** 喂到引擎收敛：每 1024 样本触发一次 FFT，并模拟每帧 advance 让显示数组跟上目标 */
    private fun converge(e: PcmWaveEngine, rounds: Int = 60) {
        var phase = 0
        repeat(rounds) {
            e.feed(musicBlock(1024, phase0 = phase))
            e.advance(1f / 60f) // 真机 onDraw 每帧都会 advance，这里同步模拟
            phase += 1024
        }
    }

    private fun render(e: PcmWaveEngine, cols: Int = 128): FloatArray {
        val out = FloatArray(cols)
        e.render(out, cols)
        return out
    }

    @Test
    fun `wave is a frequency envelope with spatial variation`() {
        val e = PcmWaveEngine()
        converge(e)
        val y = render(e)

        val max = y.max()
        val min = y.min()
        assertTrue("应有明显起伏（max=$max）", max > 0.15f)
        assertTrue("各列应有空间起伏（频谱包络，非平线），max-min=${max - min}", (max - min) > 0.10f)
        assertTrue("默认低频偏重信号：左段应≥右段", leftThird(y) >= rightThird(y) - 1e-3f)
        y.forEach { assertTrue("位移须钳在 0..1，got $it", it in 0f..1f) }
    }

    @Test
    fun `wave lands in frequency bands bass vs treble`() {
        val bass = PcmWaveEngine()
        converge(bass)
        val yBass = render(bass)
        assertTrue("低频信号：左段应明显高于右段", leftThird(yBass) > rightThird(yBass) + 0.05f)

        val treble = PcmWaveEngine()
        // 只给高频能量（2000 / 6000 Hz）
        repeat(60) {
            treble.feed(musicBlock(1024, bass = 0.0, mid = 0.0, high = 0.05, treble = 0.35))
            treble.advance(1f / 60f)
        }
        val yTreble = render(treble)
        assertTrue("高频信号：右段应明显高于左段", rightThird(yTreble) > leftThird(yTreble) + 0.05f)
    }

    @Test
    fun `no input decays wave flat to zero`() {
        val e = PcmWaveEngine()
        converge(e)
        assertTrue("收敛后应有波形", render(e).max() > 0.15f)

        // 停喂数据，按 60fps 推进 2 秒
        repeat(120) { e.advance(1f / 60f) }

        val y = render(e)
        y.forEach { assertTrue("停喂后应平缓归零，got $it", abs(it) < 0.005f) }
        assertTrue("静默后应判定为空闲", e.isIdle())
    }

    @Test
    fun `output stays clamped for extreme input`() {
        val e = PcmWaveEngine()
        // 满幅方波（最恶劣的输入），远超 FFT 动态范围也不许越界
        repeat(20) {
            e.feed(ShortArray(1024) { if (it % 2 == 0) Short.MAX_VALUE else Short.MIN_VALUE })
        }
        val y = render(e, 256)
        y.forEach { assertTrue("极端输入下仍须钳在 0..1，got $it", it in 0f..1f) }
    }

    @Test
    fun `empty and silent input are fault tolerant`() {
        val e = PcmWaveEngine()
        e.feed(ShortArray(0)) // 空数组不崩
        e.feed(ShortArray(2048)) // 全零不崩也不脏
        val y = render(e)
        y.forEach { assertTrue("静音应恒为 0，got $it", it == 0f) }
    }

    @Test
    fun `frame to frame change is small enough to avoid flicker`() {
        val e = PcmWaveEngine()
        converge(e)

        var prev = render(e)
        var worst = 0f
        repeat(60) {
            e.advance(1f / 60f)
            e.feed(musicBlock(512, phase0 = it * 512)) // 边播边推进，模拟真实帧节奏
            val cur = render(e)
            for (i in cur.indices) {
                worst = maxOf(worst, abs(cur[i] - prev[i]))
            }
            prev = cur
        }
        assertTrue("单帧最大位移变化应远小于半高（否则肉眼会闪），worst=$worst", worst < 0.12f)
    }

    @Test
    fun `render is safe for degenerate column counts`() {
        val e = PcmWaveEngine()
        converge(e)
        // 视图还没量测出来 / 极窄时的边界
        render(e, 0)
        render(e, 1)
        FloatArray(4).also { e.render(it, 99) } // n 超出数组长度也不越界
    }

    @Test
    fun `sample rate change keeps output finite`() {
        val e = PcmWaveEngine()
        e.setSampleRate(48000f)
        converge(e)
        assertTrue(render(e).all { !it.isNaN() && !it.isInfinite() })
        e.setSampleRate(0f) // 非法值应回落到默认，不崩
        converge(e)
        assertTrue(render(e).all { !it.isNaN() && !it.isInfinite() })
    }

    private fun leftThird(a: FloatArray): Float {
        val n = (a.size / 3).coerceAtLeast(1)
        var s = 0f
        for (i in 0 until n) s += a[i]
        return s / n
    }

    private fun rightThird(a: FloatArray): Float {
        val n = (a.size / 3).coerceAtLeast(1)
        var s = 0f
        for (i in a.size - n until a.size) s += a[i]
        return s / n
    }
}
