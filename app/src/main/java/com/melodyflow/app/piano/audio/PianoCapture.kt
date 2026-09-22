package com.melodyflow.app.piano.audio

import com.melodyflow.app.piano.core.TranscriptionConfig

/**
 * 应用级 AI 转录 PCM 采集总线：承载环形缓冲，供 ExoPlayerEngine 注入处理器、前台转录引擎读取。
 *
 * 设计为非单例持有者，而是允许注入到 [ExoPlayerEngine] 的构建处；
 * 但组件间需要共享同一实例，故这里提供一个轻量单例工厂，供各处按需取用。
 * 不直接持有 Activity/Context（纯数据容器），无泄漏风险。
 */
object PianoCapture {

    @Volatile
    private var ring: PianoRingBuffer? = null

    val DEFAULT_CAPACITY_MS = TranscriptionConfig.DEFAULT.audioWindowMs * 2  // 留余量覆盖步长

    /** 取得（或惰性创建）共享环形缓冲。 */
    fun get(): PianoRingBuffer {
        var r = ring
        if (r == null) {
            r = PianoRingBuffer(DEFAULT_CAPACITY_MS)
            ring = r
        }
        return r
    }

    /** 切换/重置缓冲（切歌或一次会话结束时调用）。 */
    fun reset() {
        ring = PianoRingBuffer(DEFAULT_CAPACITY_MS)
    }
}