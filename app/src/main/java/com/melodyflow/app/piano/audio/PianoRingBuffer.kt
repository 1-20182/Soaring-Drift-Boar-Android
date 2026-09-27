package com.melodyflow.app.piano.audio

/**
 * 线程安全的 PCM 环形缓冲，供 [PianoCaptureProcessor] 写入、转录引擎按「最近 N 毫秒」读取。
 *
 * 存储的是**单声道 Float PCM**（-1f..1f），是 Basic Pitch 系列模型的标准输入形式。
 * 引擎在 ExoPlayer 音频线程写，转录线程读——两线程必须无锁竞态，故 [lock] 保护全文。
 *
 * ponytail(ceiling): 不做时间↔样本映射。实时跟随路径直接用「当前播放位置」当窗口末尾、
 * 本缓冲当窗口内容；seek 后由外部调用 [clear] 丢弃陈旧音频。全量离线路径不走本缓冲
 * （改用 PcmExtractor 整曲重采样），因此这里不需要复杂对齐逻辑——改动最小、够用。
 */
class PianoRingBuffer(
    private val capacityMs: Long,
    @Volatile var sampleRate: Int = 0
) {
    private val lock = Any()
    private var buffer = FloatArray(0)
    private var writePos = 0      // 下一个写入下标
    private var filled = 0        // 环形内有效样本数

    private fun ensureCapacity(samples: Int) {
        if (buffer.size >= samples) return
        val n = ((samples * 3) / 2 + 1).coerceAtLeast(1 shl 16)
        buffer = FloatArray(n)
    }

    /** 连续写入一块单声道 PCM。ExoPlayer 音频线程调用。 */
    fun append(mono: FloatArray) {
        if (mono.isEmpty()) return
        synchronized(lock) {
            val capacity = (capacityMs * sampleRate / 1000).toInt().coerceAtLeast(1)
            ensureCapacity(capacity)
            for (v in mono) {
                buffer[writePos] = v
                writePos = (writePos + 1) % buffer.size
                if (filled < buffer.size) filled++   // 满则保持不变，环形覆盖即丢弃最旧
            }
        }
    }

    /** 读取最近 [readSamples] 个样本（不足时返回实际可用）。返回从头到尾的时间顺序。 */
    fun readLast(readSamples: Int): FloatArray {
        synchronized(lock) {
            if (filled <= 0) return FloatArray(0)
            val n = readSamples.coerceAtMost(filled).coerceAtLeast(0)
            val out = FloatArray(n)
            // 从「writePos 前第 n 个」开始顺序读 n 个
            var idx = (writePos - n + buffer.size) % buffer.size
            for (i in 0 until n) {
                out[i] = buffer[idx]
                idx = (idx + 1) % buffer.size
            }
            return out
        }
    }

    /** 读取最近 [ms] 毫秒的音频（换算成该区间起点的窗口）。 */
    fun readLastMs(ms: Long): FloatArray {
        val sr = sampleRate
        if (sr <= 0 || ms <= 0) return FloatArray(0)
        return readLast(((ms * sr) / 1000).toInt())
    }

    /** 清空缓冲（seek / 切歌 / 停止转录时调用）。 */
    fun clear(explicitSampleRate: Int = 0) {
        synchronized(lock) {
            filled = 0
            writePos = 0
            if (explicitSampleRate > 0) sampleRate = explicitSampleRate
        }
    }
}