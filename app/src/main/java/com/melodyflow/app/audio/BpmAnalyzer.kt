package com.melodyflow.app.audio

import kotlin.math.ln

/**
 * FEAT-B 端侧 BPM 节奏引擎 · 离线节奏检测（纯 Kotlin，零依赖可单测）。
 *
 * ponytail(2026-08-29 提前部署)：PRD 见 deliverables/prd/FEAT-B-BPM-Engine.md。
 * 与播放中的实时可视化（[com.melodyflow.app.ui.view.PcmWaveEngine]，走解码 PCM + TarsosDSP）分工：
 * 本类做**整曲离线分析**（MediaExtractor 抽 PCM 后调用），结果落 local_songs.bpm。
 * （原 com.melodyflow.app.util.BeatAnalyzer 基于 Android Visualizer，已随柱形图一并删除。）
 *
 * 算法（经典能量包络 + 自相关，无 ML 依赖）：
 * 1. 分帧 RMS 能量（帧长 32ms / 步长 8ms）；
 * 2. 谱通量近似：能量对数差分的半波整流 → onset 强度包络；
 * 3. 对 onset 包络做自相关，在 60–190 BPM 对应滞后窗口内找峰；
 * 4. 半/倍频校正：候选 <90 试 ×2、>170 试 ÷2，取 ACF 更强者——避免把快歌听成一半、
 *    把慢歌听成一倍频（经典 tempo octave error）。
 *
 * 天花板：纯人声/弱鼓点曲目误差大（PRD 提供「手动校正」入口兜底）；
 * 升级路径：多频段 onset + 概率图模型；Key 检测复用本类分帧管线（FEAT-E 预留 musicKey 列）。
 */
object BpmAnalyzer {

    /** 帧长（采样数）：44100Hz 下 32ms */
    private const val FRAME_SIZE = 1024
    /** 帧步长：75% 重叠 */
    private const val HOP_SIZE = 256
    /** 检测区间（BPM） */
    private const val MIN_BPM = 60
    private const val MAX_BPM = 190

    /**
     * 检测 BPM。输入单声道 PCM（-1f..1f）。
     * @return 估算 BPM（四舍五入整数）；信号过短/无效返回 0。
     */
    fun detectBpm(pcm: FloatArray, sampleRate: Int): Int {
        if (sampleRate <= 0 || pcm.size < sampleRate) return 0 // 至少 1 秒音频
        val onset = onsetEnvelope(pcm)
        if (onset.size < 32) return 0
        val fps = sampleRate.toFloat() / HOP_SIZE // 每秒帧数
        val minLag = (fps * 60f / MAX_BPM).toInt().coerceAtLeast(2)
        val maxLag = (fps * 60f / MIN_BPM).toInt().coerceAtMost(onset.size / 2)
        if (maxLag <= minLag) return 0

        // 自相关（去均值）
        var mean = 0f
        for (v in onset) mean += v
        mean /= onset.size
        val x = FloatArray(onset.size) { onset[it] - mean }

        var bestLag = -1
        var bestVal = -1f
        for (lag in minLag..maxLag) {
            var acc = 0f
            for (i in 0 until x.size - lag) acc += x[i] * x[i + lag]
            acc /= (x.size - lag)
            if (acc > bestVal) { bestVal = acc; bestLag = lag }
        }
        if (bestLag <= 0 || bestVal <= 0f) return 0

        fun lagToBpm(lag: Int) = (fps * 60f / lag)
        var bpm = lagToBpm(bestLag)
        var bestScore = bestVal

        // 半/倍频校正：ACF 在 lag 与 2×lag 处通常都起峰，取「折叠到 70–180 区间后」更可信者
        val candidates = mutableListOf(bpm)
        if (bpm < 90f) candidates.add(bpm * 2f)
        if (bpm > 170f) candidates.add(bpm / 2f)
        for (c in candidates) {
            if (c < MIN_BPM || c > MAX_BPM + 10) continue
            val lag = (fps * 60f / c).toInt().coerceIn(minLag, maxLag)
            var acc = 0f
            for (i in 0 until x.size - lag) acc += x[i] * x[i + lag]
            acc /= (x.size - lag)
            // 折叠候选给 5% 加权，偏向乐感中速区间
            val score = acc * (if (c != lagToBpm(bestLag)) 1.05f else 1f)
            if (score > bestScore) { bestScore = score; bpm = c }
        }
        return bpm.toInt().coerceIn(MIN_BPM, MAX_BPM)
    }

    /**
     * onset 强度包络：分帧 RMS → 对数差分半波整流。
     * 公开供 KeyDetector（FEAT-E）复用分帧管线。
     */
    fun onsetEnvelope(pcm: FloatArray): FloatArray {
        val frames = (pcm.size - FRAME_SIZE) / HOP_SIZE
        if (frames <= 1) return FloatArray(0)
        val energy = FloatArray(frames)
        for (f in 0 until frames) {
            var acc = 0f
            val base = f * HOP_SIZE
            for (i in 0 until FRAME_SIZE) {
                val s = pcm[base + i]
                acc += s * s
            }
            energy[f] = acc / FRAME_SIZE
        }
        val onset = FloatArray(frames)
        for (f in 1 until frames) {
            val le0 = ln(energy[f].toDouble() + 1e-10)
            val le1 = ln(energy[f - 1].toDouble() + 1e-10)
            val d = le0 - le1
            if (d > 0) onset[f] = d.toFloat()
        }
        return onset
    }
}
