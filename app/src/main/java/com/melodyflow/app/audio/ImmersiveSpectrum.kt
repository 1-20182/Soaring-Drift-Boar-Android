package com.melodyflow.app.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 沉浸式播放器的轻量真实频谱（2026-11-24 · 2.5.12）。
 *
 * 数据来源：应用级 PCM 总线 [PcmSource] —— ExoPlayer 解码后的真实 16-bit PCM
 * （[PcmAudioProcessor] 已注入 DefaultAudioSink），**不是随机动画**，也不申请录音权限。
 *
 * 与 2.4.0 删除的 MusicVisualizerEngine 同源算法（汉宁窗 + 1024 点 FFT + 分频 AGC），
 * 但刻意只保留「沉浸层 WebView 要的 24 条对数分频能量」这一件事：
 *  - 无 StateFlow / 无 Compose 依赖；
 *  - `acquire()` / `release()` 引用计数，只有沉浸层打开时才订阅 PCM（后台零开销）；
 *  - `bandsJson()` 由 JS 每 100ms 轮询一次（JS 侧只写 transform: scaleY，60fps 合成器动画）。
 *
 * 频谱条数 = 24，输出 0..1 的 Float 数组；无音频（暂停/静音/未订阅）时自然衰减到 0。
 */
object ImmersiveSpectrum {

    const val BAND_COUNT = 24
    private const val FFT_SIZE = 1024

    @Volatile
    private var running = false
    private var refCount = 0

    private val re = FloatArray(FFT_SIZE)
    private val im = FloatArray(FFT_SIZE)
    private val window = FloatArray(FFT_SIZE)
    private val acc = ShortArray(FFT_SIZE)
    private var accIdx = 0

    /** 24 条频带的平滑能量（0..1），读取时不需要锁（Float 数组原子读足够）。 */
    private val bands = FloatArray(BAND_COUNT)

    /** 每条频带的 AGC 峰值（缓慢回落，避免长期贴顶） */
    private val peaks = FloatArray(BAND_COUNT) { 1e-5f }

    private const val ATTACK = 0.38f
    private const val RELEASE = 0.12f
    private const val PK_DECAY = 0.998f
    private const val DB_FLOOR = -62f
    private const val DB_CEIL = 4f

    init {
        for (i in 0 until FFT_SIZE) {
            window[i] = (0.5f - 0.5f * cos(2f * PI.toFloat() * i / (FFT_SIZE - 1))).toFloat()
        }
    }

    @Synchronized
    fun acquire() {
        refCount++
        if (refCount == 1 && !running) {
            running = true
            PcmSource.addListener(pcmSink)
        }
    }

    @Synchronized
    fun release() {
        if (refCount <= 0) return
        refCount--
        if (refCount == 0 && running) {
            running = false
            PcmSource.removeListener(pcmSink)
            accIdx = 0
            for (i in bands.indices) { bands[i] = 0f; peaks[i] = 1e-5f }
        }
    }

    /** 是否有真实音频订阅在进行（JS 据此决定显示/隐藏频谱）。 */
    fun isActive(): Boolean = running

    /** 返回 24 个 0..1 数值的紧凑 JSON 数组，供 JS `JSON.parse` 一次解析。 */
    fun bandsJson(): String {
        val sb = StringBuilder(24 * 6 + 2)
        sb.append('[')
        for (i in bands.indices) {
            if (i > 0) sb.append(',')
            sb.append(String.format(java.util.Locale.US, "%.3f", bands[i]))
        }
        sb.append(']')
        return sb.toString()
    }

    private val pcmSink: (ShortArray) -> Unit = { pcm ->
        // 用局部函数包装，正常 return 即可（lambda 内无可用标签）
        fun consume() {
        if (!running) return
        var i = accIdx
        for (s in pcm) {
            acc[i] = s
            i++
            if (i >= FFT_SIZE) {
                i = 0
                processFrame()
            }
        }
        accIdx = i
        }
        consume()
    }

    private fun processFrame() {
        val sr = if (PcmSource.sampleRate > 1000) PcmSource.sampleRate else 44100
        for (n in 0 until FFT_SIZE) {
            re[n] = (acc[n].toFloat() / 32768f) * window[n]
            im[n] = 0f
        }
        fft(re, im)

        val bins = FFT_SIZE / 2
        val binHz = (sr / 2f) / bins
        // 对数分频：40Hz ~ 12kHz 映射到 24 条；低频密、高频疏，听感上更均匀。
        val fMin = 40f
        val fMax = 12000f
        val logMin = log10(fMin)
        val logSpan = log10(fMax) - logMin

        var sumAll = 0f
        for (k in 1 until bins) sumAll += sqrt(re[k] * re[k] + im[k] * im[k])
        val eAll = sumAll / (bins - 1)
        val audible = ((20f * log10(max(eAll, 1e-7f)) - DB_FLOOR) / (DB_CEIL - DB_FLOOR))
            .coerceIn(0f, 1f)

        for (b in 0 until BAND_COUNT) {
            val f0 = pow10(logMin + logSpan * b / BAND_COUNT)
            val f1 = pow10(logMin + logSpan * (b + 1) / BAND_COUNT)
            val k0 = max(1, (f0 / binHz).toInt())
            val k1 = minOf(bins - 1, max(k0 + 1, (f1 / binHz).toInt()))
            var sum = 0f
            for (k in k0 until k1) sum += sqrt(re[k] * re[k] + im[k] * im[k])
            peaks[b] = max(sum, peaks[b] * PK_DECAY)
            val norm = (sum / peaks[b].coerceAtLeast(1e-9f)).coerceIn(0f, 1f)
            val target = norm * audible
            bands[b] += (target - bands[b]) * if (target > bands[b]) ATTACK else RELEASE
        }
    }

    private fun pow10(x: Float): Float = Math.pow(10.0, x.toDouble()).toFloat()

    /** 原地迭代基-2 FFT（Cooley-Tukey），与旧引擎同一实现。 */
    private fun fft(re: FloatArray, im: FloatArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
        }
        var len = 2
        while (len <= n) {
            val ang = (-2f * PI.toFloat()) / len
            val wr = cos(ang); val wi = sin(ang)
            var i = 0
            while (i < n) {
                var cwr = 1f; var cwi = 0f
                val half = len / 2
                for (k in 0 until half) {
                    val a = i + k
                    val b = i + k + half
                    val tr = re[b] * cwr - im[b] * cwi
                    val ti = re[b] * cwi + im[b] * cwr
                    re[b] = re[a] - tr; im[b] = im[a] - ti
                    re[a] += tr; im[a] += ti
                    val ncwr = cwr * wr - cwi * wi
                    cwi = cwr * wi + cwi * wr
                    cwr = ncwr
                }
                i += len
            }
            len = len shl 1
        }
    }
}
