package com.melodyflow.app.musicintelligence

import com.melodyflow.app.audio.MusicVisualizerEngine

/**
 * 能量分析器 —— RMS / Peak / Average 三要素归一（0..1）。
 *
 * RMS 直接复用 [MusicVisualizerEngine.energy]（其本身就是 dB 窗 + 一阶低通的绝对可闻度，
 * 已归一）；本类在其之上维护两个**派生**统计：
 *  - [peak]：近期峰值的指数衰减捕获（峰值按 [PEAK_DECAY] 缓慢回落，运动场景不僵硬顶格）；
 *  - [average]：慢 EMA 平均响度（平滑起伏，供"液态玻璃呼吸基准"这类需要稳值的场景）。
 *
 * 只读 @Volatile，导航线程零锁零分配；无新 FFT、无新 PCM 订阅。
 */
object EnergyAnalyzer {

    private const val PEAK_DECAY = 0.985f     // 峰值半衰数百 ms 级
    private const val AVG_ALPHA = 0.02f       // 平均＝很慢的一阶低通（~每 33ms 步进 2%）

    private var peak = 0f
    private var avg = 0f

    /** 喂一帧能量，返回当前 (rms, peak, avg) 三者，全部 0..1 */
    fun analyze(energy: Float): Triple<Float, Float, Float> {
        val e = energy.coerceIn(0f, 1f)
        peak = maxOf(e, peak * PEAK_DECAY)
        avg += (e - avg) * AVG_ALPHA
        return Triple(e, peak, avg.coerceIn(0f, 1f))
    }

    fun reset() { peak = 0f; avg = 0f }

    /** 直接读当前峰值（主线程 // 引擎 tick 顺序正确的前提下） */
    val currentRms: Float get() = MusicVisualizerEngine.rawEnergy.coerceIn(0f, 1f)
    val currentPeak: Float get() = peak
    val currentAverage: Float get() = avg
}