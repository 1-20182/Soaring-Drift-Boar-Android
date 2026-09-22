package com.melodyflow.app.audio

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer

/**
 * 透传式 [BaseAudioProcessor]，插入 ExoPlayer 解码链路，把解码后的 PCM
 * 拦截一份转发给 [PcmSource]（供波浪可视化）。音频本身原样透传，不做任何改变。
 *
 * 三件事：
 * 1. **声道降混**：立体声 L/R 逐帧取平均成单声道。可视化只需要一条波形，
 *    若交错只取左声道，波形会随声像偏移忽大忽小，必须降混。
 * 2. **降采样**：每块按帧步进取样到 ≤ [MAX_CAPTURE_FRAMES]，覆盖整块分布，
 *    避免高频整块拷贝冲垮主线程；引擎侧是逐样本累积满窗再做 FFT，抽样不影响频谱形状。
 * 3. **采样率上报**：[onConfigure] 把实际采样率写给 [PcmSource.sampleRate]，
 *    供引擎按 Hz 做对数分频。
 *
 * 安全：本类跑在 ExoPlayer 音频线程上，任何异常都会打断播放，
 * 故 [capture] 整体 try/catch——可视化出问题最多没波形，绝不能拖垮音频。
 *
 * ponytail(ceiling): media3 解码默认非 float 输出（DefaultAudioSink 未开 enableFloatOutput），
 * 主路径走 ENCODING_PCM_16BIT；同时保留 FLOAT 分支，开启 float 输出时可视化不退化。
 */
class PcmAudioProcessor : BaseAudioProcessor() {

    override fun onConfigure(inputFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        PcmSource.sampleRate = inputFormat.sampleRate
        return inputFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        // 1) 采集 PCM 供可视化（绝对下标读取，不改变 position，音频线程安全）
        capture(inputBuffer)
        // 2) 透传：把输入原样搬到输出。必须经由独立 ByteArray 中转，
        //    绝不能 `output.put(inputBuffer)`——media3 的 AudioProcessingPipeline 会把本处理器
        //    自己的回收输出缓冲再次作为下一段输入喂回 queueInput，此时 out===inputBuffer，
        //    ByteBuffer.put(ByteBuffer) 会抛 "The source buffer is this buffer"，直接炸掉
        //    ExoPlayer 音频线程导致整首歌播不了。ByteArray 中转彻底规避自引用。
        val n = inputBuffer.remaining()
        if (n <= 0) {
            val out = replaceOutputBuffer(0)
            out.flip()
            return
        }
        val tmp = ByteArray(n)
        inputBuffer.get(tmp) // 相对读取，消费输入
        val out = replaceOutputBuffer(n)
        out.put(tmp) // 写入独立字节数组，绝不自引用
        out.flip()
    }

    override fun onReset() {
        PcmSource.sampleRate = 0
    }

    private fun capture(input: ByteBuffer) {
        // 音频线程上的兜底：可视化失败不得影响播放
        runCatching {
            val fmt = inputAudioFormat ?: return
            val remaining = input.remaining()
            if (remaining <= 0) return
            val ch = fmt.channelCount
            if (ch <= 0) return
            // 以 position 为基准做绝对读取，不假设 position 恰好为 0
            val base = input.position()
            val end = input.limit()
            when (fmt.encoding) {
                C.ENCODING_PCM_16BIT -> capture16(input, base, end, remaining / 2, ch)
                C.ENCODING_PCM_FLOAT -> captureFloat(input, base, end, remaining / 4, ch)
                else -> Unit // 其它编码（8bit / 24bit）不采集，音频仍正常透传
            }
        }
    }

    private fun capture16(input: ByteBuffer, base: Int, end: Int, totalShorts: Int, ch: Int) {
        if (totalShorts <= 0) return
        val frames = totalShorts / ch
        if (frames <= 0) return
        val step = if (frames > MAX_CAPTURE_FRAMES) frames / MAX_CAPTURE_FRAMES else 1

        val out = ShortArray(frameCount(frames, step))
        var w = 0
        var f = 0
        while (f < frames) {
            val off = base + f * ch * 2
            var sum = 0
            var read = 0
            for (c in 0 until ch) {
                val idx = off + c * 2
                if (idx + 1 >= end) break
                sum += input.getShort(idx).toInt()
                read++
            }
            if (read > 0) {
                out[w] = (sum / read).coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                    .toShort()
            }
            w++
            f += step
        }
        PcmSource.post(out)
    }

    private fun captureFloat(input: ByteBuffer, base: Int, end: Int, totalFloats: Int, ch: Int) {
        if (totalFloats <= 0) return
        val frames = totalFloats / ch
        if (frames <= 0) return
        val step = if (frames > MAX_CAPTURE_FRAMES) frames / MAX_CAPTURE_FRAMES else 1

        val out = ShortArray(frameCount(frames, step))
        var w = 0
        var f = 0
        while (f < frames) {
            val off = base + f * ch * 4
            var sum = 0f
            var read = 0
            for (c in 0 until ch) {
                val idx = off + c * 4
                if (idx + 3 >= end) break
                sum += input.getFloat(idx)
                read++
            }
            if (read > 0) {
                val v = (sum / read * 32767f).toInt()
                out[w] = v.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            }
            w++
            f += step
        }
        PcmSource.post(out)
    }

    private fun frameCount(frames: Int, step: Int): Int {
        var count = 0
        var f = 0
        while (f < frames) { count++; f += step }
        return count
    }

    companion object {
        /** 每块最多采集的帧数（降采样上限） */
        private const val MAX_CAPTURE_FRAMES = 1024
    }
}
