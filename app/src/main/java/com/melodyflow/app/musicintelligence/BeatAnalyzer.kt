package com.melodyflow.app.musicintelligence

import kotlin.math.max

/**
 * 节拍检测器 —— 能量包络的半波整流差分 + 自适应门限 + 不应期，输出防抖 [strength] 与一次性 [BeatEvent]。
 *
 * 原理：鼓点/重拍落在能量的**陡升沿**。对连续能量 `e(t)` 求差分并只保留正半周，
 * 再用 EMA 平滑差分得到 `diff`；当前 diff 超过"近期峰值包络×门限"且大于底噪、且距上次命中超过
 * 不应期（对应 240 BPM 的最短拍间隔）才判为命中 → 避免把乐器持续高能量误判成连续鼓点。
 *
 * 输出：
 *  - [strength] 0..1，命中帧拉满后按 [RELEASE] 指数回落（间奏自然归零，UI 直接可做呼吸弹）；
 *  - 命中瞬间回调 [onBeat]（UI 拿去做一次性回弹/连击）。
 *
 * 只消费能量时间序列，不碰 FFT；纯 Kotlin 可单测。
 */
class BeatAnalyzer(
    private val onBeat: (BeatEvent) -> Unit = {},
) {
    companion object {
        private const val MIN_INTERVAL_MS = 250L      // 240 BPM 上限的最短拍间隔
        private const val DIFF_ALPHA = 0.30f        // 差分平滑（抗单帧毛刺）
        private const val ENV_ALPHA = 0.12f         // 峰值包络跟随
        private const val GATE = 0.55f              // 命中门限 = 峰值包络×GATE
        private const val FLOOR_DIFF = 0.02f        // 绝对底噪（能量差太小不算拍）
        private const val RELEASE = 0.72f           // 命中后强度每帧回落系数
    }

    private var prevEnergy = 0f
    private var diffSmooth = 0f
    private var envelope = 1e-3f
    private var lastHitMs = -1L
    private var strength = 0f

    /** 喂一帧归一能量（0..1），返回平滑后的节拍强度（0..1）。命中瞬间经 [onBeat] 回调。 */
    fun feed(timeMs: Long, energy: Float): Float {
        val e = energy.coerceIn(0f, 1f)
        if (lastHitMs < 0L) { lastHitMs = timeMs; strength *= RELEASE; return strength } // 首帧无历史能量，跳过
        val rawDiff = (e - prevEnergy).coerceAtLeast(0f)      // 半波整流
        diffSmooth += (rawDiff - diffSmooth) * DIFF_ALPHA
        envelope = max(diffSmooth, envelope * (1f - ENV_ALPHA))
        prevEnergy = e

        val since = timeMs - lastHitMs
        val threshold = max(envelope * GATE, FLOOR_DIFF).coerceAtLeast(FLOOR_DIFF)
        if (diffSmooth > threshold && diffSmooth > FLOOR_DIFF && since >= MIN_INTERVAL_MS) {
            lastHitMs = timeMs
            strength = 1f
            onBeat(BeatEvent(strength = 1f, timeMs = timeMs))
        } else {
            strength *= RELEASE
        }
        return strength
    }

    /** 取得当前平滑强度（不推进状态） */
    val currentStrength: Float get() = strength

    fun reset() {
        prevEnergy = 0f; diffSmooth = 0f; envelope = 1e-3f
        lastHitMs = -1L; strength = 0f
    }
}