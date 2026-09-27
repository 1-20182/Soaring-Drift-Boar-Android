package com.melodyflow.app.recognizer

import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 麦克风录音，16kHz / 16-bit PCM / 单声道，10 秒。
 * 用完后必须调用 release() 释放 native 资源。
 */
class AudioCapture(
    private val sampleRate: Int = SAMPLE_RATE,
    private val durationMs: Long = RECORD_DURATION_MS
) {
    companion object {
        const val TAG = "AudioCapture"
        const val SAMPLE_RATE = 16000
        const val RECORD_DURATION_MS = 10_000L
        private const val CHANNEL_CONFIG = AudioFormat.CHANNEL_IN_MONO
        private const val AUDIO_FORMAT = AudioFormat.ENCODING_PCM_16BIT
    }

    private var audioRecord: AudioRecord? = null
    private val isCancelled = AtomicBoolean(false)

    /**
     * 开始录音，返回完整 PCM 数据。
     * 内部自动 stop + release，调用后无需再调 release()。
     */
    fun record(): ShortArray {
        release()
        isCancelled.set(false)

        val bufferSize = maxOf(
            AudioRecord.getMinBufferSize(sampleRate, CHANNEL_CONFIG, AUDIO_FORMAT),
            sampleRate / 2 // 至少 0.5 秒缓冲
        )

        val record = AudioRecord(
            MediaRecorder.AudioSource.MIC,
            sampleRate,
            CHANNEL_CONFIG,
            AUDIO_FORMAT,
            bufferSize
        )

        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            throw IllegalStateException("AudioRecord 初始化失败，可能是麦克风权限被拒绝")
        }

        audioRecord = record
        val totalSamples = (sampleRate * durationMs / 1000L).toInt()
        val audioData = ShortArray(totalSamples)
        var samplesRead = 0

        record.startRecording()
        Log.d(TAG, "start — sampleRate=$sampleRate durationMs=$durationMs")

        while (samplesRead < totalSamples && !isCancelled.get()) {
            val remaining = totalSamples - samplesRead
            // 每次最多读 0.1 秒数据，保证取消响应低于 100ms
            val batchSize = minOf(remaining, sampleRate / 10)
            val read = record.read(audioData, samplesRead, batchSize)
            if (read > 0) {
                samplesRead += read
            } else if (read == AudioRecord.ERROR_INVALID_OPERATION || read == AudioRecord.ERROR_BAD_VALUE) {
                break
            }
        }

        try { record.stop() } catch (_: IllegalStateException) { }
        try { record.release() } catch (_: IllegalStateException) { }
        audioRecord = null
        val durationMs = (samplesRead * 1000L) / sampleRate
        if (isCancelled.get()) {
            Log.d(TAG, "stop — cancelled samplesRead=$samplesRead/${totalSamples} durationMs=$durationMs")
        } else {
            Log.d(TAG, "stop — samplesRead=$samplesRead/${totalSamples} durationMs=$durationMs")
        }

        // 如果实际读到的少于预期，截断返回
        return if (samplesRead < totalSamples) audioData.copyOf(samplesRead) else audioData
    }

    /** 强制释放（如果 record() 中途需要中断时调用） */
    fun release() {
        isCancelled.set(true)
        audioRecord?.apply {
            if (state == AudioRecord.STATE_INITIALIZED) {
                try { stop() } catch (_: IllegalStateException) { }
                Log.d(TAG, "release — forced stop")
            }
            try { release() } catch (_: IllegalStateException) { }
        }
        audioRecord = null
        Log.d(TAG, "release — done")
    }
}