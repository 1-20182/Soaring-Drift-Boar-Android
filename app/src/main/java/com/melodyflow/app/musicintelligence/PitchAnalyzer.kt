package com.melodyflow.app.musicintelligence

/**
 * 音符/音高识别预留层 —— 暂不实现复杂算法，仅约定接入形态。
 *
 * 未来三个主流实现的落地位：
 *  - CREPE / Basic Pitch：PyTorch 模型 → ONNX → ONNX Runtime Android（本项目既定转换路线）；
 *  - Onsets & Frames：输出 onset 概率 + pitch，自然对接到 [MusicFeature.notes]。
 *
 * 统一契约为「喂入解码后的 float PCM，产出音符事件」。分析仍走本包单一路径，
 * UI 侧（瀑布流/MIDI 导出/陪练）只读 [MusicFeature.notes]，不感知底层用了哪个模型。
 */
interface PitchAnalyzer {
    /** 喂入一段单声道归一化 PCM（-1f..1f），结果经 [onResult] 异步返回。阻塞实现须自行保证在后台线程调用。 */
    fun process(pcm: FloatArray)

    /** 结果回调（主线程安全由调用方约定） */
    var onResult: (List<NoteEvent>) -> Unit

    fun reset()

    companion object {
        /** 未启用时的空实现（恒产出空音符，UI 无感知降级）。 */
        val NOOP: PitchAnalyzer = object : PitchAnalyzer {
            override var onResult: (List<NoteEvent>) -> Unit = {}
            override fun process(pcm: FloatArray) {}
            override fun reset() {}
        }
    }
}