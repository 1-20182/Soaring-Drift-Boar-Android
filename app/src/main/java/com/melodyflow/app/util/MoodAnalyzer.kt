package com.melodyflow.app.util

import kotlin.math.sqrt

/**
 * ponytail: FFT 能量代理情绪分析。不做 BPM，用 28 段 FFT 的频谱重心 + RMS 能量。
 * 天花板：粗粒度情绪量化，无法区分"悲伤"和"平静"（两者都是低能量低高频）。
 * 升级路径：加入和声特征 + 动态范围分析。
 */
object MoodAnalyzer {

    /**
     * 从 28 段 FFT 计算情绪值。
     * @return Pair(energy, excitement) — 均为 0..1
     *   energy = 全频段 RMS 平均（整体响度）
     *   excitement = 频谱重心归一化（高频占比，越高越兴奋）
     */
    fun analyze(bands: FloatArray): Pair<Float, Float> {
        if (bands.isEmpty()) return 0f to 0f

        // energy: RMS of all bands
        val sumSquares = bands.sumOf { (it * it).toDouble() }
        val energy = sqrt(sumSquares / bands.size).toFloat().coerceIn(0f, 1f)

        // excitement: spectral centroid normalized to 0..1
        // ponytail: 加权平均频率位置，高频段权重更大
        var weightedSum = 0.0
        var totalWeight = 0.0
        for (i in bands.indices) {
            val weight = (i + 1).toDouble() // 线性权重，高频段(i大)权重大
            weightedSum += i * weight * bands[i]
            totalWeight += weight * bands[i]
        }
        val centroid = if (totalWeight > 0) (weightedSum / totalWeight / bands.size) else 0.0
        val excitement = centroid.toFloat().coerceIn(0f, 1f)

        return energy to excitement
    }

    /**
     * 将 mood 值映射到 0..1 的热力图色阶值。
     * 0 = 沉稳（冷色），1 = 兴奋（暖色）
     */
    fun moodToHeatLevel(energy: Float, excitement: Float): Float {
        // ponytail: 简单加权 — excitement 主导，energy 做修正
        return (excitement * 0.7f + energy * 0.3f).coerceIn(0f, 1f)
    }
}
