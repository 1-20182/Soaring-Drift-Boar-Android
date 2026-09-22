package com.melodyflow.app.piano.transcription

import android.content.Context

/**
 * 后端选择工厂：优先 TFLite Basic Pitch（模型在位时），否则退回占位转写器。
 * 应用只依赖 [MidiTranscriber] 接口，后端切换对上层完全透明。
 */
object MidiTranscriberFactory {

    @Volatile
    private var cached: MidiTranscriber? = null

    /**
     * 获取首选后端。结果按 [TfliteBasicPitchTranscriber.isAvailable] 动态决定，
     * 即 app 资产里有 basic_pitch.tflite 就上真模型，否则占位。
     * @param forceRecreate 模型文件变化（如新包）后强制重建。
     */
    fun get(context: Context, forceRecreate: Boolean = false): MidiTranscriber {
        val existing = cached
        if (existing != null && !forceRecreate) return existing
        val tflite = TfliteBasicPitchTranscriber(context.applicationContext)
        val chosen: MidiTranscriber =
            if (tflite.isAvailable()) tflite else PlaceholderTranscriber()
        cached = chosen
        android.util.Log.i("PianoTranscribe", "transcriber active: ${chosen.name}")
        return chosen
    }

    fun reset() {
        cached = null
    }
}