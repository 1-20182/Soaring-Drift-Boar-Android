package com.melodyflow.app.piano.transcription

import com.melodyflow.app.piano.core.MidiNote

/**
 * AI 转录后端统一接口。所有后端（TFLite Basic Pitch / ONNX / 占位）产出同一形态：
 * 一段单声道 Float PCM（-1..1，目标采样率）→ 一组相对该片段起点的 MIDI 音符。
 *
 * [MidiTranscriber] 内部应自行完成模型输入预处理（谱图/CQT/frame 展开），并发模型推理。
 * 返回音符的 startTime / endTime 均为**相对 pcmStartMs 起点**的毫秒偏移，由上层
 * 滑动窗口引擎换算成歌曲绝对时间。
 *
 * ponytail(concurrency): 实现类必须是无状态或线程安全的——滑动窗口引擎可能以
 * 串行 / 并行方式调用（内部已保证同一时刻只跑一个窗口）。
 */
interface MidiTranscriber {

    /** 后端标识（用于 UI 展示与缓存命名） */
    val name: String

    /**
     * 转写一段音频。
     * @param pcm 单声道 Float PCM，范围约 -1..1，长度 = window * targetSampleRate
     * @param sampleRate pcm 的实际采样率
     * @param pcmStartMs 该 pcm 片段相对歌曲起点的毫秒偏移（用于换算绝对时间）
     * @return 相对 [pcmStartMs] 起点偏移的音符（start/end 已换算成歌曲绝对时间）
     */
    suspend fun transcribe(
        pcm: FloatArray,
        sampleRate: Int,
        pcmStartMs: Long
    ): List<MidiNote>

    /** 后端是否可用（model 文件在 assets 中且能加载）。
     *  占位实现恒为 true；TFLite 实现在模型缺失时返回 false，引擎据此退回占位。 */
    fun isAvailable(): Boolean
}