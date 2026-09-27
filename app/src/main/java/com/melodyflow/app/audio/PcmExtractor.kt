package com.melodyflow.app.audio

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.nio.ByteOrder

/**
 * FEAT-B 音频解码抽帧：媒体文件（含 content:// URI）→ 单声道 PCM FloatArray。
 *
 * ponytail(2026-08-29)：供 [BpmAnalyzer] 离线分析用（也可复用给后续 KeyDetector）。
 * 用 MediaExtractor+MediaCodec 同步模式解码前 [maxSeconds] 秒，多声道混为单声道，
 * 不重采样（BpmAnalyzer 按传入 sampleRate 自适应分帧）。解码失败抛异常由调用方兜底跳过。
 *
 * 天花板：同步解码阻塞 IO 线程（调用方需在 Dispatchers.IO）；不做 seek 精修、不处理
 * 编码器初始化失败的逐 codec 回退（MediaCodecList 按序取第一个解码器已覆盖常见格式）。
 */
object PcmExtractor {

    data class Pcm(val samples: FloatArray, val sampleRate: Int)

    /**
     * 解码 [src]（文件路径或 content:// URI）前 [maxSeconds] 秒为单声道 PCM。
     * @throws Exception 无音轨/解码器创建失败/解码错误
     */
    fun extract(context: Context, src: String, maxSeconds: Float = 60f): Pcm {
        val extractor = MediaExtractor()
        try {
            if (src.startsWith("content:", true)) {
                val fd = context.contentResolver.openFileDescriptor(Uri.parse(src), "r") ?: throw Exception("打开失败")
                extractor.setDataSource(fd.fileDescriptor)
                fd.close()
            } else {
                extractor.setDataSource(src)
            }
            var trackIndex = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                if (f.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) {
                    trackIndex = i; format = f; break
                }
            }
            if (trackIndex < 0 || format == null) throw Exception("无音频轨道")
            extractor.selectTrack(trackIndex)
            val mime = format.getString(MediaFormat.KEY_MIME)!!
            val sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            val maxSamples = (sampleRate * maxSeconds).toInt()

            val codec = MediaCodec.createDecoderByType(mime)
            try {
                codec.configure(format, null, null, 0)
                codec.start()
                val out = ArrayList<Float>(maxSamples.coerceAtMost(1 shl 22))
                val info = MediaCodec.BufferInfo()
                var sawInputEos = false
                var decodedFrames = 0L
                while (out.size < maxSamples) {
                    if (!sawInputEos) {
                        val inIdx = codec.dequeueInputBuffer(10_000)
                        if (inIdx >= 0) {
                            val buf = codec.getInputBuffer(inIdx)!!
                            val size = extractor.readSampleData(buf, 0)
                            if (size < 0) {
                                codec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                sawInputEos = true
                            } else {
                                codec.queueInputBuffer(inIdx, 0, size, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }
                    val outIdx = codec.dequeueOutputBuffer(info, 10_000)
                    if (outIdx >= 0) {
                        val buf = codec.getOutputBuffer(outIdx)!!
                        val shortBuf = buf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                        val frames = info.size / (2 * channels)
                        for (f in 0 until frames) {
                            var acc = 0f
                            for (ch in 0 until channels) {
                                acc += shortBuf.get(f * channels + ch) / 32768f
                            }
                            out.add(acc / channels)
                        }
                        decodedFrames += frames
                        codec.releaseOutputBuffer(outIdx, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                    } else if (outIdx == MediaCodec.INFO_TRY_AGAIN_LATER && sawInputEos) {
                        break
                    }
                }
                if (decodedFrames == 0L) throw Exception("解码 0 帧")
                val arr = out.toFloatArray()
                return Pcm(arr, sampleRate)
            } finally {
                try { codec.stop() } catch (_: Exception) {}
                try { codec.release() } catch (_: Exception) {}
            }
        } finally {
            try { extractor.release() } catch (_: Exception) {}
        }
    }
}
