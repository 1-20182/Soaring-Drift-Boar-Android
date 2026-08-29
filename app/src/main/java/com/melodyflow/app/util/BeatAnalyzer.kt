package com.melodyflow.app.util

import android.media.audiofx.Visualizer
import android.os.Build
import android.util.Log

/**
 * ponytail: Android Visualizer API 频谱分析器。
 *
 * 从音频输出捕获 FFT 数据，提取低频能量作为 beat level 0..1。
 * 仅绑定当前 MediaPlayer 的音频会话（session-specific），不申请 RECORD_AUDIO 麦克风权限——
 * Android 对「特定会话」的 Visualizer 不要求麦克风权限，且只捕获正在播放歌曲的真实音频，
 * 与需求「播放哪首解析哪首、不申请麦克风」完全一致。
 * （旧实现里的全局混音 Visualizer(0) 回退需要 RECORD_AUDIO，已移除。）
 *
 * 蓝牙耳机兼容：
 * - 优先使用 MediaPlayer 的 audioSessionId
 * - 若初始化失败（蓝牙 A2DP 路由下常见），由调用方在播放会话就绪后重试
 *
 * 算法：
 * 1. FFT 数据取前 8 个 bin（低频段 ~0-880Hz，采样率 22050 下每 bin ~110Hz）
 * 2. 累加低频能量 → 平滑指数移动平均
 * 3. beat = 当前能量 / 移动平均，超过阈值时触发脉冲
 * 4. 脉冲用衰减包络（0.85 衰减因子），自然消退
 *
 * 天花板：单频段能量检测，不做 onset detection / tempo tracking。
 * 升级路径：多频段 + 自适应阈值 + BPM 估计。
 */
class BeatAnalyzer {

    interface BeatListener {
        fun onBeatLevel(level: Float)
        /** ponytail: 每帧 28 个频段的归一化幅度 (0..1)，用于频谱条可视化 */
        fun onFftBands(bands: FloatArray) {}
        /** ponytail: 检测到节拍时触发，timestampNanos=SystemClock.elapsedRealtimeNanos()。用于节奏游戏节拍生成。 */
        fun onBeat(timestampNanos: Long) {}
    }

    private var visualizer: Visualizer? = null
    private var listener: BeatListener? = null

    // 低频能量平滑
    private var smoothEnergy = 0f
    private val alpha = 0.15f  // EMA 平滑系数

    // beat 检测
    private var beatThreshold = 1.4f
    private var currentBeatLevel = 0f
    private val decayFactor = 0.85f  // 脉冲衰减
    // ponytail: beat 事件最小间隔（ms），避免一个 beat 连续触发多次
    private var lastBeatTimeMs = 0L
    private val minBeatIntervalMs = 180L

    // 历史能量（自适应阈值）
    private val energyHistory = FloatArray(ENERGY_HISTORY_SIZE)
    private var historyIndex = 0
    private var historyFilled = false

    // ponytail: 分频段幅度（28 段，对应对 HomeDiscView 的 28 根频谱条）
    private val bandSmooth = FloatArray(FFT_BAND_COUNT)
    private val bandSmoothAlpha = 0.3f  // 每频段 EMA 平滑
    private var bandPeak = 1f  // 自适应归一化峰值（快攻慢衰）

    fun setListener(l: BeatListener) {
        listener = l
    }

    /** ponytail: 返回 true 表示 Visualizer 成功启动，false 表示失败（调用方需重试） */
    fun start(audioSessionId: Int): Boolean {
        stop()
        return tryStartVisualizer(audioSessionId)
    }

    /** ponytail: Visualizer 是否已成功初始化且正在工作 */
    fun isRunning(): Boolean = visualizer != null

    /** ponytail: 跟随播放态——暂停时停止捕获（FFT 数据归零、频谱条自然衰减），播放时由调用方负责 start */
    fun setPlaying(playing: Boolean) {
        if (!playing) {
            stop()
        }
    }

    /**
     * 仅用给定音频会话启动 Visualizer（session-specific）。
     * 不回退到全局混音 Visualizer(0)——那需要 RECORD_AUDIO 麦克风权限，与「不申请麦克风」冲突。
     * 无有效会话（sessionId==0）时返回 false，交由调用方在播放会话就绪后重试。
     */
    private fun tryStartVisualizer(audioSessionId: Int): Boolean {
        if (audioSessionId == 0) {
            // 无有效音频会话（播放器尚未 prepare），不进全局混音（output mix 需 RECORD_AUDIO 权限，
            // 与「不申请麦克风权限」冲突）。等播放会话就绪后由调用方重试即可。
            Log.w(TAG, "tryStartVisualizer: sessionId=0, 等待播放会话就绪后重试")
            return false
        }
        // 仅绑定当前 MediaPlayer 的音频会话——无需 RECORD_AUDIO 权限，且只捕获「正在播放的这首歌」的音频。
        return try {
            val viz = createVisualizer(audioSessionId)
            if (viz != null) {
                visualizer = viz
                Log.i(TAG, "Visualizer started with sessionId=$audioSessionId (session-only, no mic permission)")
                true
            } else {
                Log.w(TAG, "tryStartVisualizer: createVisualizer($audioSessionId) returned null")
                false
            }
        } catch (e: Exception) {
            Log.w(TAG, "tryStartVisualizer: session-specific Visualizer failed: ${e.message}")
            false
        }
    }

    /**
     * Create and configure a Visualizer for the given session.
     * Returns null if creation fails.
     */
    private fun createVisualizer(sessionId: Int): Visualizer? {
        return try {
            Visualizer(sessionId).apply {
                captureSize = Visualizer.getCaptureSizeRange()[1]
                scalingMode = Visualizer.SCALING_MODE_NORMALIZED
                setDataCaptureListener(
                    object : Visualizer.OnDataCaptureListener {
                        override fun onWaveFormDataCapture(visualizer: Visualizer, waveform: ByteArray, samplingRate: Int) {}
                        override fun onFftDataCapture(visualizer: Visualizer, fft: ByteArray, samplingRate: Int) {
                            processFft(fft)
                        }
                    },
                    Visualizer.getMaxCaptureRate(),
                    false,
                    true  // 只要 FFT，不要波形
                )
                enabled = true
            }
        } catch (e: Exception) {
            Log.w(TAG, "createVisualizer($sessionId) error: ${e.message}")
            null
        }
    }

    fun stop() {
        try {
            visualizer?.enabled = false
            visualizer?.release()
        } catch (_: Exception) {}
        visualizer = null
        currentBeatLevel = 0f
        smoothEnergy = 0f
        historyFilled = false
        historyIndex = 0
        bandSmooth.fill(0f)
        bandPeak = 1f
    }

    private fun processFft(fft: ByteArray) {
        // ── 1. Beat 检测（保留原有逻辑） ──
        var energy = 0f
        val bins = minOf(LOW_FREQ_BINS, fft.size / 2)
        for (i in 0 until bins) {
            val real = fft[i * 2].toInt()
            val imag = fft[i * 2 + 1].toInt()
            val magnitude = Math.sqrt((real * real + imag * imag).toDouble()).toFloat()
            energy += magnitude
        }
        energy /= bins  // 归一化

        // EMA 平滑
        smoothEnergy = alpha * energy + (1 - alpha) * smoothEnergy

        // 自适应阈值：用历史均值
        val avgEnergy = if (historyFilled) {
            energyHistory.average().toFloat()
        } else {
            smoothEnergy * 0.7f  // 未填满时用低基线
        }

        // 存入历史
        energyHistory[historyIndex] = smoothEnergy
        historyIndex = (historyIndex + 1) % ENERGY_HISTORY_SIZE
        if (historyIndex == 0) historyFilled = true

        // beat 检测
        val safeAvg = if (avgEnergy > 0.01f) avgEnergy else 0.01f
        val ratio = smoothEnergy / safeAvg
        if (ratio > beatThreshold) {
            currentBeatLevel = (ratio / beatThreshold).coerceIn(0f, 2f) / 2f  // 归一化到 0..1
            // ponytail: 节奏游戏 beat 事件——最小间隔控制避免连续触发
            val nowMs = android.os.SystemClock.elapsedRealtime()
            if (nowMs - lastBeatTimeMs >= minBeatIntervalMs) {
                lastBeatTimeMs = nowMs
                listener?.onBeat(android.os.SystemClock.elapsedRealtimeNanos())
            }
        } else {
            currentBeatLevel *= decayFactor
            if (currentBeatLevel < 0.01f) currentBeatLevel = 0f
        }

        // ── 2. 分频段幅度（真实频谱数据） ──
        computeBands(fft)

        listener?.onBeatLevel(currentBeatLevel)
    }

    /**
     * ponytail: 将 FFT 数据按对数频率映射分为 28 段，每段取平均幅度。
     * 低频段更细（1-2 个 bin），高频段更粗（多个 bin），符合音乐感知。
     * 用 EMA 平滑 + 自适应峰值归一化，输出 0..1 的 FloatArray。
     */
    private fun computeBands(fft: ByteArray) {
        val bandCount = FFT_BAND_COUNT
        val totalComplex = fft.size / 2  // 复数对数量
        val usableBins = totalComplex - 1  // 跳过 DC 分量

        val rawBands = FloatArray(bandCount)
        for (i in 0 until bandCount) {
            // 对数映射：pow(x, 1.6) 让低频段更细、高频段更粗
            val loFrac = Math.pow(i.toDouble() / bandCount, 1.6)
            val hiFrac = Math.pow((i + 1).toDouble() / bandCount, 1.6)
            val loBin = (loFrac * usableBins + 1).toInt().coerceAtLeast(1)
            val hiBin = (hiFrac * usableBins + 1).toInt().coerceAtLeast(loBin + 1).coerceAtMost(totalComplex)

            var mag = 0f
            for (b in loBin until hiBin) {
                val idx = b * 2
                if (idx + 1 < fft.size) {
                    val real = fft[idx].toInt()
                    val imag = fft[idx + 1].toInt()
                    mag += Math.sqrt((real * real + imag * imag).toDouble()).toFloat()
                }
            }
            rawBands[i] = mag / (hiBin - loBin)
        }

        // 每频段 EMA 平滑
        for (i in 0 until bandCount) {
            bandSmooth[i] = bandSmoothAlpha * rawBands[i] + (1 - bandSmoothAlpha) * bandSmooth[i]
        }

        // 自适应峰值归一化：快攻慢衰
        val peak = bandSmooth.maxOrNull() ?: 1f
        if (peak > bandPeak) {
            bandPeak = peak  // 快攻
        } else {
            bandPeak = bandPeak * 0.995f + peak * 0.005f  // 慢衰
        }
        val scale = bandPeak.coerceAtLeast(10f)

        val bands = FloatArray(bandCount)
        for (i in 0 until bandCount) {
            // sqrt 压缩让小幅度更可见
            bands[i] = Math.sqrt((bandSmooth[i] / scale).coerceIn(0f, 1f).toDouble()).toFloat()
        }

        listener?.onFftBands(bands)
    }

    companion object {
        private const val TAG = "BeatAnalyzer"
        private const val LOW_FREQ_BINS = 8
        private const val ENERGY_HISTORY_SIZE = 30
        const val FFT_BAND_COUNT = 28  // 对应 HomeDiscView barCount
    }
}
