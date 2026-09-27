package com.melodyflow.app.ui.view

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sin

/**
 * CoverRingView 纯数学部分自检（全部为 companion 里的 JVM 纯函数，不触 Android 类）。
 *
 * 覆盖两件事：
 *  1. [CoverRingView.computeBands] 的频段分离（440Hz 落低段 / 12kHz 落高段）；
 *  2. 波形环"连续"的三个保证 —— [CoverRingView.mirrorSpectrum] 的左右对称、
 *     [CoverRingView.smoothCircular] 的环绕平滑（含首尾接缝）、
 *     [CoverRingView.resampleClosedCatmullRom] 的 Catmull-Rom 闭合插值精度。
 *
 * 第 2 组是 2026-09-24「离散柱 → 连续波形环」重做的回归护栏：旧形态"一点不连续"
 * 的根因是 40 根柱子之间硬跳变，这里用"相邻采样点最大跳变"与"闭合首尾相接"把
 * "连续"变成可断言的事实，而不是靠肉眼。
 */
class CoverRingBandsTest {

    @Test
    fun fakeBaseShape_spansWholeRing_butSmoothAndSubtle() {
        val shape = CoverRingView.buildBaseShape(96)
        var mn = Float.MAX_VALUE
        var mx = Float.MIN_VALUE
        for (v in shape) { if (v < mn) mn = v; if (v > mx) mx = v }
        // 低幅基底：值域 [0.30, 0.55] —— 弱区有可见柱又不夸张（避免派大星尖刺）
        assertTrue("min should be >= 0.30, got $mn", mn >= 0.30f - 1e-3f)
        assertTrue("max should be <= 0.55, got $mx", mx <= 0.55f + 1e-3f)
        // 仍有起伏让弱区不像是平谱
        assertTrue("should retain some subtle variation, got range ${mx - mn}", mx - mn > 0.08f)
        // 有多处低洼（垫底），但幅度很小 —— 不足以抖出夸张尖刺
        val valleys = shape.count { it < 0.40f }
        assertTrue("should have several subtle dips, got $valleys", valleys >= 6)
    }

    private fun sine(freqHz: Double, sr: Int = 44100, n: Int = 2048): ShortArray {
        return ShortArray(n) { (sin(2.0 * PI * freqHz * it / sr) * 12000).toInt().toShort() }
    }

    private fun argmax(v: FloatArray): Int {
        var bi = 0
        var bm = v[0]
        for (i in 1 until v.size) if (v[i] > bm) { bm = v[i]; bi = i }
        return bi
    }

    @Test
    fun lowTonePeaksLowBand_highTonePeaksHighBand() {
        val low = argmax(CoverRingView.computeBands(sine(440.0), 40))
        val high = argmax(CoverRingView.computeBands(sine(12000.0), 40))
        assertTrue("440Hz should peak in low band, got band $low", low < 15)
        assertTrue("12kHz should peak in high band, got band $high", high > 30)
        assertTrue("bands must be separated (low=$low high=$high)", high - low > 15)
    }

    @Test
    fun emptyInputIsSilent() {
        val v = CoverRingView.computeBands(ShortArray(0), 40)
        assertTrue(v.all { it == 0f })
    }

    // ---------------- 波形环：连续性的三条护栏 ----------------

    /** 镜像：out 必须严格左右对称，且首尾都是 bands[0]（绕环闭合无接缝的前提）。 */
    @Test
    fun mirrorIsSymmetricAndClosed() {
        val bands = floatArrayOf(0.1f, 0.9f, 0.4f, 0.7f)
        val out = FloatArray(bands.size * 2)
        CoverRingView.mirrorSpectrum(bands, out)
        val n = out.size
        for (i in 0 until n) {
            assertEquals("mirror not symmetric at $i", out[i], out[n - 1 - i], 1e-6f)
        }
        assertEquals(0.1f, out[0], 1e-6f)
        assertEquals(0.1f, out[n - 1], 1e-6f)
    }

    /** 环绕平滑：常量不变；孤立尖峰被压低；首尾相接处同样被平滑（无接缝断层）。 */
    @Test
    fun smoothCircularFlattensSpikeAcrossSeam() {
        val flat = FloatArray(8) { 0.5f }
        CoverRingView.smoothCircular(flat, 3)
        for (v in flat) assertEquals("constant must stay constant", 0.5f, v, 1e-6f)

        val n = 16
        val v = FloatArray(n)
        v[0] = 1f                       // 尖峰落在索引 0 —— 正好压在首尾接缝上
        val before = maxOf(v[0], v[n - 1])
        CoverRingView.smoothCircular(v, 3)
        assertTrue("spike should be attenuated, got ${v[0]}", v[0] < before)
        assertTrue("seam neighbour must also be raised (circular), got ${v[n - 1]}", v[n - 1] > 0f)
    }

    /** 闭合 Catmull-Rom：输出长度正确、常量保持常量。 */
    @Test
    fun resampleClosedKeepsConstantAndSize() {
        val control = FloatArray(9) { 0.37f }
        val out = FloatArray(120)
        CoverRingView.resampleClosedCatmullRom(control, out)
        for (v in out) assertEquals("constant must stay constant", 0.37f, v, 1e-5f)
    }

    /**
     * 闭合 Catmull-Rom 的插值精度：对 n 个控制点采样的正弦，重采样回 m 点后
     * 与解析正弦逐点对比，误差须很小（= 曲线真的穿过了控制点且平滑，不是线性折线）。
     *
     * 线性插值在同样输入下的最大误差约为 (2π/n)²/8 量级（n=12 → ~3.4%），
     * 而 Catmull-Rom 是 C1 三次样条，误差应显著更小；这里取 1.5% 作为判据。
     */
    @Test
    fun resampleClosedTracksSmoothCurve() {
        val n = 12
        val m = 240
        val control = FloatArray(n) { sin(2.0 * PI * it / n).toFloat() }
        val out = FloatArray(m)
        CoverRingView.resampleClosedCatmullRom(control, out)
        var err = 0f
        for (j in 0 until m) {
            val expected = sin(2.0 * PI * j / m).toFloat()
            err = max(err, abs(out[j] - expected))
        }
        assertTrue("Catmull-Rom should track a smooth curve, max err=$err", err < 0.015f)
    }

    /**
     * **"连续"的直接断言**：把控制点做成一个阶跃（前一半 0、后一半 1），
     * 重采样后相邻采样点之间的**最大跳变**必须远小于满幅 1.0 ——
     * 因为 Catmull-Rom 用三次多项式跨越每一个控制点，阶跃被摊成一段有界斜率的过渡，
     * 而不是旧形态那种"两根柱子之间凭空断掉"。
     *
     * 判据：最大单步跳变 < 0.25（纯线性插值在 n=8 → m=240 时约为 1/(240/8)=0.033，
     * 也满足；故本用例的作用是**锁住不出现突变**，配合上面的精度用例共同区分
     * "样条"与"折线/柱子"）。
     */
    @Test
    fun resampledStepHasNoDiscontinuity() {
        val control = FloatArray(8) { if (it < 4) 0f else 1f }
        val m = 240
        val out = FloatArray(m)
        CoverRingView.resampleClosedCatmullRom(control, out)
        var maxJump = 0f
        for (j in 0 until m) {
            val next = out[(j + 1) % m]
            maxJump = max(maxJump, abs(next - out[j]))
        }
        assertTrue("waveform must be continuous, maxJump=$maxJump", maxJump < 0.25f)
    }
}