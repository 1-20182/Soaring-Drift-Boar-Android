package com.melodyflow.app.piano.audio

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer

/**
 * AI 转录专用的**连续透传** AudioProcessor，插入 ExoPlayer 解码链路，
 * 与波形用的 [PcmAudioProcessor] 并存（后者只降采样给波形，会丢样本；本处理器
 * 对每块做声道降混成单声道 Float 后**完整**写入 [PianoRingBuffer]，供转录推理）。
 *
 * 与波形处理器关键差异：
 * - 波形处理器每块最多采 1024 帧（降采样，丢样本）；本处理器每帧都保留，
 *   只做「立体声→单声道平均」和「PCM16→Float」，不丢任何时间信息。
 * - 音频本身原样透传，不做任何改变（透明插入，绝不破坏播放链路）。
 *
 * 安全（复用现有坑）：跑在 ExoPlayer 音频线程，任何异常都会打断播放，故 [capture]
 * 整体 runCatching。透传必须经独立 ByteArray 中转——media3 会把本处理器回收的
 * 输出缓冲再作为下一段输入喂回 queueInput，此时 out===inputBuffer，put 自引用直接炸
 * 音频线程。此坑已在波形处理器踩过，这里同样规避。
 */
class PianoCaptureProcessor(
    private val ring: PianoRingBuffer
) : BaseAudioProcessor() {

    override fun onConfigure(inputFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        runCatching {
            if (inputFormat.sampleRate > 0) ring.sampleRate = inputFormat.sampleRate
            android.util.Log.i("PianoDbg", "capture onConfigure sr=${inputFormat.sampleRate} ch=${inputFormat.channelCount} enc=${inputFormat.encoding}")
        }
        return inputFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        runCatching { capture(inputBuffer) }
        // ---- 透传（与波形处理器同款安全模式）----
        val n = inputBuffer.remaining()
        if (n <= 0) {
            val out = replaceOutputBuffer(0)
            out.flip()
            return
        }
        val tmp = ByteArray(n)
        inputBuffer.get(tmp)
        val out = replaceOutputBuffer(n)
        out.put(tmp)
        out.flip()
    }

    override fun onReset() {
        runCatching { ring.clear() }
    }

    private fun capture(input: ByteBuffer) {
        val fmt = inputAudioFormat ?: return
        val remaining = input.remaining()
        if (remaining <= 0) return
        val ch = fmt.channelCount
        if (ch <= 0) return
        val base = input.position()
        val end = input.limit()
        when (fmt.encoding) {
            C.ENCODING_PCM_16BIT -> capture16(input, base, end, remaining / 2, ch)
            C.ENCODING_PCM_FLOAT -> captureFloat(input, base, end, remaining / 4, ch)
            else -> Unit
        }
    }

    private var framesSinceLog = 0
    private fun capture16(input: ByteBuffer, base: Int, end: Int, totalShorts: Int, ch: Int) {
        val frames = totalShorts / ch
        if (frames <= 0) return
        val mono = FloatArray(frames)
        var f = 0
        while (f < frames) {
            var sum = 0
            var read = 0
            for (c in 0 until ch) {
                val idx = base + f * ch * 2 + c * 2
                if (idx + 1 >= end) break
                sum += input.getShort(idx).toInt()
                read++
            }
            mono[f] = if (read > 0) (sum / read) / 32768f else 0f
            f++
        }
        ring.append(mono)
        framesSinceLog += frames
        if (framesSinceLog >= 240_000) { // ~5s
            framesSinceLog = 0
            android.util.Log.i("PianoDbg", "capture wrote frames +$frames")
        }
    }

    private fun captureFloat(input: ByteBuffer, base: Int, end: Int, totalFloats: Int, ch: Int) {
        val frames = totalFloats / ch
        if (frames <= 0) return
        val mono = FloatArray(frames)
        var f = 0
        while (f < frames) {
            var sum = 0f
            var read = 0
            for (c in 0 until ch) {
                val idx = base + f * ch * 4 + c * 4
                if (idx + 3 >= end) break
                sum += input.getFloat(idx)
                read++
            }
            mono[f] = if (read > 0) sum / read else 0f
            f++
        }
        ring.append(mono)
    }
}