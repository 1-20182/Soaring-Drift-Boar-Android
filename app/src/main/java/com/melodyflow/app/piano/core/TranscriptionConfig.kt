package com.melodyflow.app.piano.core

/**
 * AI 转录与音符后处理的全局可调参数。
 *
 * augments: 连续项可调；audioWindowMs/audioStepMs 越大越稳但延迟越高。
 * 默认对齐用户需求：窗口 6s / 步长 1s（骁龙 680 上 10s 窗推理约 3s 致感知延迟高且费电，缩短窗口提速）。
 */
data class TranscriptionConfig(
    /** 单个推理窗口的音频长度（毫秒） */
    val audioWindowMs: Long = 6_000L,
    /** 滑动步长（毫秒）——控制推理频率与延迟（感知延迟 ≈ stepMs + 推理耗时） */
    val audioStepMs: Long = 1_000L,
    /** 模型期望的采样率（Hz）。Basic Pitch 用 22.05kHz；onnx 路径同样按此重采样。 */
    val targetSampleRate: Int = 22050,
    /** 期望的最小音符时长（ms），短于此的碎片音符被丢弃 */
    val minNoteDurationMs: Long = 30L,
    /** 两根同音高音符合并的时间阈值（ms）——音符合并 */
    val mergeGapMs: Long = 40L,
    /** 重叠音处理：同音高音符若与前面距离小于此值则融合 */
    val overlapWindowMs: Long = 60L,
    /** 时间量化分辨率网格（ms）。基于一个拍对应的毫秒。 */
    val quantizationGridMs: Long = 250L,
){
    companion object {
        val DEFAULT = TranscriptionConfig()
    }
}

/** 量化粒度：四分音符 / 八分音符 / 十六分音符 */
enum class Quantization {
    QUARTER, EIGHTH, SIXTEENTH;

    /** 相对四分音符的分数值 */
    fun divisor(): Int = when (this) {
        QUARTER -> 1
        EIGHTH -> 2
        SIXTEENTH -> 4
    }
}