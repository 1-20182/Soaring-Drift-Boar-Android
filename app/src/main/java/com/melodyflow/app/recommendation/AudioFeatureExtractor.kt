package com.melodyflow.app.recommendation

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import com.google.gson.Gson
import com.melodyflow.app.db.AudioFeatureEntity
import com.melodyflow.app.util.Logger
import java.nio.ByteOrder

/**
 * 音频声学特征提取器（端侧，无外部 DSP 依赖）。
 *
 * 使用 Android 原生 [MediaExtractor] + [MediaCodec] 解码本地音频文件为 PCM，
 * 截取前 30 秒计算 RMS 能量作为听感特征。
 *
 * **降级说明**：当前实现不依赖 TarsosDSP，因此不提取 MFCC/BPM/调性
 * （mfccJson="[]"，bpm=0，musicalKey=0）。仅提取 energy（RMS，归一化到 0~1）。
 * [SimilarityEngine] 在缺 MFCC 时降级为元数据匹配 + energy 相似度。
 * 后续可引入 TarsosDSP 补全 MFCC，无需改 schema（mfccJson 字段已预留）。
 */
class AudioFeatureExtractor {

    data class Features(
        val mfcc: FloatArray,   // 当前为空数组（无 TarsosDSP）
        val bpm: Float,         // 当前为 0（未实现节拍检测）
        val energy: Float,      // RMS 能量，0~1
        val musicalKey: Int     // 当前为 0（未实现调性估计）
    )

    private val gson = Gson()

    /**
     * 从本地音频文件提取特征。失败返回 null。
     *
     * @param path 本地文件绝对路径（必须是已缓存到本地的歌曲）
     */
    fun extractFromFile(path: String): Features? {
        var extractor: MediaExtractor? = null
        var codec: MediaCodec? = null
        return try {
            extractor = MediaExtractor().apply { setDataSource(path) }

            val audioTrackIndex = (0 until extractor.trackCount).firstOrNull { idx ->
                extractor.getTrackFormat(idx).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return null
            extractor.selectTrack(audioTrackIndex)

            val format = extractor.getTrackFormat(audioTrackIndex)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return null
            val sampleRate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE))
                format.getInteger(MediaFormat.KEY_SAMPLE_RATE) else 44100

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            val info = MediaCodec.BufferInfo()
            val maxSamples = sampleRate * 30 // 前 30 秒
            var sumSq = 0.0
            var sampleCount = 0
            var sawInputEOS = false
            var sawOutputEOS = false

            while (!sawOutputEOS && sampleCount < maxSamples) {
                if (!sawInputEOS) {
                    val inIdx = codec.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)!!
                        val sampleSize = extractor.readSampleData(inBuf, 0)
                        if (sampleSize < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            sawInputEOS = true
                        } else {
                            codec.queueInputBuffer(inIdx, 0, sampleSize, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val outIdx = codec.dequeueOutputBuffer(info, 10_000)
                if (outIdx >= 0) {
                    val outBuf = codec.getOutputBuffer(outIdx)
                    if (outBuf != null) {
                        val shortBuf = outBuf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                        while (shortBuf.hasRemaining() && sampleCount < maxSamples) {
                            val v = shortBuf.get().toFloat() / Short.MAX_VALUE
                            sumSq += (v * v).toDouble()
                            sampleCount++
                        }
                    }
                    codec.releaseOutputBuffer(outIdx, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) sawOutputEOS = true
                }
            }

            if (sampleCount == 0) return null
            val energy = Math.sqrt(sumSq / sampleCount).toFloat()
            Features(mfcc = FloatArray(0), bpm = 0f, energy = energy, musicalKey = 0)
        } catch (e: Exception) {
            Logger.w("AudioFeatureExtractor", "extract failed for $path: ${e.message}")
            null
        } finally {
            runCatching { codec?.stop(); codec?.release() }
            runCatching { extractor?.release() }
        }
    }

    /** 将特征转为 DB 实体。mfccJson 序列化为 JSON 数组字符串。 */
    fun toEntity(songId: String, f: Features): AudioFeatureEntity {
        return AudioFeatureEntity(
            songId = songId,
            mfccJson = gson.toJson(f.mfcc),   // 当前为 "[]"
            bpm = f.bpm,
            energy = f.energy,
            musicalKey = f.musicalKey
        )
    }
}
