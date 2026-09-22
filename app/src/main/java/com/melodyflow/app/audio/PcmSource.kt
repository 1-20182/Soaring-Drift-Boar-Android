package com.melodyflow.app.audio

import android.os.Handler
import android.os.Looper
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 应用级实时 PCM 总线：
 * - [ExoPlayerEngine] 侧（音频线程）通过 [post] 投递解码后的 PCM 16-bit 块；
 * - 前台可视化 (PcmWaveformView) 通过 [listener] 订阅，接收后喂给波形引擎。
 *
 * 一律投递到主线程，保证波形引擎/绘制只在主线程被访问，避免解码线程与 onDraw 竞态。
 * 无订阅者时静默丢弃（后台时零分配开销）。
 *
 * MfMotion 升级（2026-09-20）：单订阅者 → **多订阅注册表**。
 * - 旧 API [listener] / [clear] 完全保留、语义不变（listener 视为"特权订阅者"最先收到）；
 * - 新增 [addListener] / [removeListener]：MusicVisualizerEngine 等新消费者走注册表，
 *   不再与波形视图抢唯一插槽。
 */
object PcmSource {

    /** 前台可视化订阅者（通常为当前 PcmWaveformView 的 feedPcmData）——特权插槽，最先回调 */
    @Volatile
    var listener: ((ShortArray) -> Unit)? = null

    /** 附加订阅者（MusicVisualizerEngine 等分析型消费者）。CopyOnWrite：投递路径零锁 */
    private val extraListeners = CopyOnWriteArrayList<(ShortArray) -> Unit>()

    /**
     * 解码链路的实际采样率（Hz），由 PcmAudioProcessor.onConfigure 写入。
     * 波浪引擎需要它把 FFT bin 映射成真实频率（对数分频）；未就绪时为 0，引擎回落 44.1kHz。
     */
    @Volatile
    var sampleRate: Int = 0

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    /** 注册附加订阅者（主线程回调，与 [listener] 同一投递管线） */
    fun addListener(l: (ShortArray) -> Unit) {
        extraListeners.add(l)
    }

    fun removeListener(l: (ShortArray) -> Unit) {
        extraListeners.remove(l)
    }

    /** 音频线程安全调用：复制一份后投递到主线程（若所有者在主线程则同步直接投递） */
    fun post(pcm: ShortArray) {
        val l = listener
        val hasExtra = extraListeners.isNotEmpty()
        if (l == null && !hasExtra) return
        if (Looper.myLooper() == Looper.getMainLooper()) {
            dispatch(pcm)
        } else {
            mainHandler.post { dispatch(pcm) }
        }
    }

    private fun dispatch(pcm: ShortArray) {
        listener?.invoke(pcm)
        for (extra in extraListeners) extra(pcm)
    }

    /** 清除订阅（View 销毁/退到后台时调用，避免持 Activity 泄漏） */
    fun clear() {
        listener = null
    }

    /** 清除全部附加订阅者（引擎生命周期收口用，一般不与 [clear] 混用） */
    fun clearExtra() {
        extraListeners.clear()
    }
}