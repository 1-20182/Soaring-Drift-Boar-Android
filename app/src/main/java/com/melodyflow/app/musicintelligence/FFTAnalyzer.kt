package com.melodyflow.app.musicintelligence

import com.melodyflow.app.audio.MusicVisualizerEngine

/**
 * FFT 分频带分析器 —— 只读门面，**不重复 FFT**。
 *
 * 底层 [MusicVisualizerEngine] 已是唯一 FFT 运算点（1024 点，分 bass 20–250Hz /
 * mid 250–4000Hz / treble 4000Hz+，做了一阶低通 + 软膝压缩归一，全部收敛无用）。
 * 本类把它的 @Volatile 内积字段按"频带切片"装配好对外交付，保证：
 *  - UI 侧永远不碰原始 FFT（本类是唯一频带入口）；
 *  - 未来把引擎内 FFT 换成 AI 特征提取时，本类签名不变，UI 零改动。
 */
object FFTAnalyzer {

    /** 采集当前归一化频带三元组（0..1）。读 @Volatile，导航线程零锁零分配 */
    fun bands(): Bands = Bands(
        bass = MusicVisualizerEngine.rawBass.coerceIn(0f, 1f),
        mid = MusicVisualizerEngine.rawMid.coerceIn(0f, 1f),
        treble = MusicVisualizerEngine.rawTreble.coerceIn(0f, 1f),
    )

    data class Bands(val bass: Float, val mid: Float, val treble: Float) {
        companion object { val ZERO = Bands(0f, 0f, 0f) }
    }
}