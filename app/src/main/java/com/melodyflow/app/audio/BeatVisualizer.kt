package com.melodyflow.app.audio

import android.media.audiofx.Visualizer
import com.melodyflow.app.util.Logger
import kotlin.math.sqrt

/**
 * ponytail: Visualizer 包装类，把音频波形转成 0..1 节拍电平回调。
 *
 * 设计：
 * - 接 [audioSessionId]（来自 MusicService.getAudioSessionId()）
 * - 取波形数据 → 算 RMS → 归一化到 0..1 → [onLevel] 回调
 * - captureSize 取设备支持的最大值（精度最高）
 *
 * 故意省略的复杂度（YAGNI）：
 * - 不做 onset 检测/tempo 估计/beat grid：那是 Mineradio dj-analyzer.js 的离线预分析，
 *   需 MP3 解码 + biquad 滤波 + 自适应阈值，工作量 3-5 天。实时 RMS 够驱动粒子脉动。
 * - 不做频段分离（low/body/snap）：单 RMS 已能让粒子动起来。
 * - 不缓存 beat map：每帧实时计算。
 *
 * 天花板：
 * - RMS 是全频段能量，低音鼓和高音镲都触发脉动，不区分。
 * - 部分 OEM Visualizer 回调返零（华为/小米部分机型），try/catch 静默降级为无脉动。
 * - MediaPlayer 切歌时 sessionId 变化，必须 release 后重建。
 *
 * 升级路径：接入 dj-analyzer.js 风格的离线 beat map 预计算，产出 cameraBeats/pulseBeats。
 */
class BeatVisualizer(
    audioSessionId: Int,
    private val onLevel: (Float) -> Unit,
    private val onFft: ((ByteArray) -> Unit)? = null
) {
    private val visualizer: Visualizer? = try {
        Visualizer(audioSessionId).apply {
            captureSize = Visualizer.getCaptureSizeRange()[1]
            setDataCaptureListener(
                object : Visualizer.OnDataCaptureListener {
                    override fun onWaveFormDataCapture(v: Visualizer?, waveform: ByteArray?, samplingRate: Int) {
                        waveform ?: return
                        val rms = computeRms(waveform)
                        onLevel(rms)
                    }

                    override fun onFftDataCapture(v: Visualizer?, fft: ByteArray?, samplingRate: Int) {
                        fft ?: return
                        onFft?.invoke(fft)
                    }
                },
                Visualizer.getMaxCaptureRate() / 2,
                true,  // waveform
                true   // fft — V14 频谱可视化
            )
            enabled = true
        }
    } catch (e: Exception) {
        Logger.w(TAG, "Visualizer init failed (OEM restriction?): ${e.message}")
        null
    }

    private fun computeRms(waveform: ByteArray): Float {
        if (waveform.isEmpty()) return 0f
        var sumSq = 0.0
        for (b in waveform) {
            // byte 是 -128..127，中心点是 0（Visualizer 波形数据中心化）
            val v = b.toDouble()
            sumSq += v * v
        }
        val rms = sqrt(sumSq / waveform.size)
        // 归一化：8-bit 波形最大幅度 ~128，RMS 0..128 → 0..1
        return (rms / 64.0).toFloat().coerceIn(0f, 1f)
    }

    fun release() {
        try {
            visualizer?.enabled = false
            visualizer?.release()
        } catch (e: Exception) {
            Logger.w(TAG, "Visualizer release failed: ${e.message}")
        }
    }

    companion object {
        private const val TAG = "BeatVisualizer"
    }
}
