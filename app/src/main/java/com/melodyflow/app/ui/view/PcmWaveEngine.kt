package com.melodyflow.app.ui.view

import be.tarsos.dsp.util.fft.FFT
import be.tarsos.dsp.util.fft.HannWindow
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * 频谱包络波形引擎（纯 Kotlin + TarsosDSP，不依赖 Android，可 JVM 单测）。
 *
 * ## 设计定位（与「扭动的蛆」彻底划清）
 * 旧版把 6 段固定频率正弦按相位旋转后**求和**，横轴与频率无关，整条曲线只会左右平移，
 * 看起来就是一条蠕动的虫。本版改为**横轴 = 频率、纵轴 = 该频段实时能量**的频谱包络：
 *   - 屏幕左 → 低频（鼓 / 贝斯），右 → 高频（人声齿音 / 镲）；
 *   - 每一列的高度直接来自对应 FFT 频段的真实能量，音乐一响低频隆起、镲声处高频跳动，
 *     曲线天然「落」在音频的各个分区里，随声音实时刷新；
 *   - 频段做对数分组 + 邻域平滑，曲线连续顺滑、像起伏的山脊（对标 Wallpaper Engine 的发光频谱）。
 *
 * ## 数据链
 * 外部（ExoPlayer 解码链路）把真实 16-bit PCM 经 [feed] 喂入 → 累积满一窗后用 TarsosDSP 的
 * [FFT]（Hann 窗）做频谱分析 → 得到「频段能量分布」→ 合成连续可导的波浪曲线。
 * 全程不涉及 Android Visualizer、不申请录音权限、不读麦克风。
 *
 * ## 实时性
 * - 每段频段走「快攻慢放」EMA（attack 快、release 慢），鼓点一来立刻竖起、落下平缓；
 * - 自动增益（refSlow）让不同响度的歌都保持饱满，不会安静时塌成一条线；
 * - 无输入超过 [IDLE_SEC] 秒按帧衰减到 0，波形平缓归零；
 * - 所有来自 FFT 的数值都做有限性校验，异常一律退回安全值（0），绝不崩溃。
 */
class PcmWaveEngine(
    fftSize: Int = FFT_SIZE,
    sampleRate: Float = DEFAULT_SAMPLE_RATE
) {

    /** FFT 长度，强制取 2 的幂且不小于 64 */
    private val size: Int =
        if (fftSize >= 64 && (fftSize and (fftSize - 1)) == 0) fftSize else FFT_SIZE

    /** TarsosDSP 变换器：构造即绑定 Hann 窗，forwardTransform 内部自动加窗 */
    private val fft: FFT = FFT(size, HannWindow())
    private val bins: Int = size / 2

    /** 累积窗（滑动写入，写满即变换一次） */
    private val acc = FloatArray(size)
    private var accWrite = 0
    /** 变换工作区（forwardTransform 原地加窗+变换，不能直接作用于 acc） */
    private val work = FloatArray(size)
    /** 幅度谱，长度 bins */
    private val modulus = FloatArray(bins)

    /** 频段数（对数分频，屏幕横轴即频率轴） */
    private val nbands: Int = SPEC_BANDS
    /** 各频段平滑后的显示幅度 0..1（实际用于绘制） */
    private val spec = FloatArray(nbands)
    /** 各频段目标幅度（analyse 计算，advance 向它做 EMA） */
    private val target = FloatArray(nbands)
    /** 各频段 FFT bin 边界，长度 nbands+1 */
    private val bandBins = IntArray(nbands + 1)

    /** 采样率，用于按 Hz 划分频段 */
    private var sr: Float = DEFAULT_SAMPLE_RATE

    /** 自动增益参考（慢随的总能量峰值），让不同响度的歌都饱满 */
    private var refSlow = 1e-3f
    /** 平滑后的整体响度 0..1（决定波形总高度，带下限避免安静时塌陷） */
    var level: Float = 0f
        private set

    /** 距上次喂入数据的秒数，用于空闲衰减 */
    private var sinceFeed = IDLE_SEC * 2f

    /** 两端是否做淡出（避免硬切边） */
    var edgeFade: Boolean = true

    init {
        setSampleRate(sampleRate)
    }

    fun setSampleRate(hz: Float) {
        sr = if (hz.isSane() && hz >= 8000f) hz else DEFAULT_SAMPLE_RATE
        recalcBandBins()
    }

    /** 按对数刻度把 0..Nyquist 切成 [nbands] 段，返回各段 bin 下标 */
    private fun recalcBandBins() {
        val nyquist = sr / 2f
        for (k in 0..nbands) {
            val hz = FREQ_MIN * (FREQ_MAX / FREQ_MIN).pow(k.toFloat() / nbands)
            val clamped = min(max(hz, 20f), nyquist * 0.98f)
            bandBins[k] = (clamped / nyquist * bins).toInt().coerceIn(0, bins)
        }
        // 保证严格单调且末段贴到 Nyquist
        for (k in 1..nbands) {
            if (bandBins[k] <= bandBins[k - 1]) {
                bandBins[k] = min(bins, bandBins[k - 1] + 1)
            }
        }
        bandBins[nbands] = bins
    }

    /**
     * 喂入一块 16-bit PCM（单声道；立体声请在上游降混）。
     * 线程不安全：调用方需保证与 [advance]/[render] 同线程（见 PcmSource 的主线程投递）。
     */
    fun feed(pcm: ShortArray) {
        if (pcm.isEmpty()) return
        for (i in pcm.indices) {
            acc[accWrite] = pcm[i] / 32768f
            accWrite++
            if (accWrite == size) {
                accWrite = 0
                analyse()
            }
        }
        sinceFeed = 0f
    }

    /** 一窗数据到齐：FFT → 频段能量 → 归一化成频谱包络目标 */
    private fun analyse() {
        System.arraycopy(acc, 0, work, 0, size)
        runCatching {
            fft.forwardTransform(work)
            fft.modulus(work, modulus)
        }.onFailure {
            reset()
            return
        }

        // 每频段能量（modulus 求和），并求总能量用于自动增益
        var total = 0.0
        var bad = false
        for (k in 0 until nbands) {
            val from = bandBins[k]
            val to = bandBins[k + 1]
            var sum = 0.0
            if (to > from) {
                for (b in from until to) {
                    val m = modulus[b]
                    if (m.isSane()) sum += m else bad = true
                }
            }
            val e = if (sum.isFinite()) sum.toFloat() else 0f
            target[k] = e
            total += e
        }
        val totalSafe = if (total > 1e-6) total else 0.0

        // 自动增益：refSlow 慢随总能量峰值，安静歌曲也不会塌成直线
        val tInst = if (totalSafe > 0.0) totalSafe.toFloat() else 0f
        refSlow += (tInst - refSlow) * REF_ATTACK
        if (refSlow < 1e-4f) refSlow = 1e-4f

        // 整体响度取时域 RMS：更贴近听感响度（带下限，安静时仍保留一定高度）
        var sumSq = 0.0
        for (i in 0 until size) {
            val v = acc[i]
            if (v.isSane()) sumSq += (v * v).toDouble()
        }
        val rms = sqrt(sumSq / size).toFloat()
        val loud = if (rms.isSane()) (rms * LEVEL_GAIN).coerceIn(0f, 1.2f).pow(LEVEL_CURVE) else 0f
        val nextLevel = level + (loud - level) * LEVEL_SMOOTH
        level = if (nextLevel.isSane()) nextLevel.coerceIn(0f, 1.2f) else 0f
        val master = (LOUD_FLOOR + (1f - LOUD_FLOOR) * level).coerceIn(0f, 1.2f)

        // 归一化为「相对该帧总能量」的形状 → 对数压缩 → 求峰值归一到 1 → 轻微高频提亮 → 乘总响度
        var peak = 0f
        for (k in 0 until nbands) {
            val rel = if (totalSafe > 0.0) target[k] / totalSafe.toFloat() else 0f
            val comp = if (rel.isSane()) rel.pow(SHAPE_COMPRESS) else 0f
            if (comp > peak) peak = comp
            target[k] = comp
        }
        val peakSafe = if (peak > 1e-4f) peak else 1e-4f
        for (k in 0 until nbands) {
            val norm = (target[k] / peakSafe).coerceIn(0f, 1f) // 主导频段归一到 1
            val tilt = 1f + TILT * (k.toFloat() / (nbands - 1)) // 高频稍提亮，避免右端死平
            val v = (norm * tilt * master).coerceIn(0f, 1.15f)
            target[k] = if (v.isSane()) v else 0f
        }

        if (bad || !loud.isSane()) reset()
    }

    /**
     * 每帧推进：频段向目标做「快攻慢放」EMA + 空闲衰减。
     * @param dtSec 距上一帧的秒数（内部钳到 0..0.1s，防止卡顿后大跳变）
     */
    fun advance(dtSec: Float) {
        val dt = if (dtSec.isSane()) dtSec.coerceIn(0f, MAX_DT) else 0f
        for (k in 0 until nbands) {
            val cur = spec[k]
            val t = target[k]
            val a = if (t > cur) ATTACK else RELEASE
            var nv = cur + (t - cur) * a
            if (!nv.isSane()) nv = 0f
            spec[k] = nv.coerceIn(0f, 1.15f)
        }
        sinceFeed += dt
        if (sinceFeed > IDLE_SEC) {
            // 停止喂数据 → 按帧指数衰减到 0（波形平缓归零，不卡住最后一帧）
            val f = IDLE_DECAY.pow(dt * 60f)
            for (k in 0 until nbands) spec[k] *= f
            level *= f
            if (level < IDLE_EPS) {
                level = 0f
                spec.fill(0f)
            }
        }
    }

    /**
     * 计算当前波形：把归一化位移（0..1，已含总响度）写入 [out] 的前 [n] 个位置。
     * 屏幕列 → 频段线性插值，再邻域平滑；数值已钳位，调用方可直接用「中线 ± 位移 × 半高」映射像素。
     * 数值恒在 0..1（非负，因为表示的是「频段能量」），由 View 负责镜像 / 填充成形。
     */
    fun render(out: FloatArray, n: Int) {
        val count = min(n, out.size)
        for (i in 0 until count) out[i] = 0f
        if (count < 2) return

        // 屏幕列 → 频段 线性插值（列数通常 ≥ 频段数）
        val denom = (count - 1).toFloat()
        val col = FloatArray(count)
        for (i in 0 until count) {
            val x = i / denom
            val bf = x * (nbands - 1)
            val k0 = bf.toInt().coerceIn(0, nbands - 1)
            val k1 = min(nbands - 1, k0 + 1)
            val frac = (bf - k0).coerceIn(0f, 1f)
            col[i] = spec[k0] + (spec[k1] - spec[k0]) * frac
        }

        // 邻域平滑（一次轻模糊 [0.25,0.5,0.25]），让曲线连续顺滑、不刺毛
        smooth(col, count)

        for (i in 0 until count) {
            var v = col[i]
            if (!v.isSane()) v = 0f
            if (v < 0f) v = 0f
            if (v > 1f) v = 1f
            out[i] = v
        }

        if (edgeFade) applyEdgeFade(out, count)
    }

    /** 一次轻高斯式模糊，消除相邻频段的毛刺、保留山脊感 */
    private fun smooth(a: FloatArray, n: Int) {
        var prev = a[0]
        for (i in 1 until n - 1) {
            val cur = a[i]
            val next = a[i + 1]
            a[i] = prev * 0.25f + cur * 0.5f + next * 0.25f
            prev = cur
        }
    }

    /** 两端余弦淡出，避免波形在视图边界被硬切 */
    private fun applyEdgeFade(out: FloatArray, count: Int) {
        val fadeN = max(1, (count * EDGE_FADE).toInt())
        for (i in 0 until count) {
            val dl = i.toFloat() / fadeN
            val dr = (count - 1 - i).toFloat() / fadeN
            val m = min(dl, dr)
            if (m < 1f) {
                out[i] *= (0.5f - 0.5f * cos(PI_F * m))
            }
        }
    }

    /** 完全静默且相位已归零时为 true，供 View 决定是否停掉重绘循环省电 */
    fun isIdle(): Boolean = level <= IDLE_EPS && sinceFeed > IDLE_SEC

    fun reset() {
        acc.fill(0f)
        work.fill(0f)
        modulus.fill(0f)
        spec.fill(0f)
        target.fill(0f)
        accWrite = 0
        level = 0f
        sinceFeed = IDLE_SEC * 2f
        refSlow = 1e-3f
    }

    /** 有限性校验：NaN / Infinity 一律视为异常 */
    private fun Float.isSane(): Boolean = !isNaN() && !isInfinite()

    companion object {
        const val FFT_SIZE = 1024
        const val DEFAULT_SAMPLE_RATE = 44100f

        /** 频段数（对数分频，屏幕横轴即频率轴） */
        const val SPEC_BANDS = 40
        private const val FREQ_MIN = 30f
        private const val FREQ_MAX = 16000f

        /** 自动增益：refSlow 慢随总能量峰值（attack 小 → 慢） */
        private const val REF_ATTACK = 0.05f
        /** 整体响度映射：RMS × 增益 → 感知曲线 */
        private const val LEVEL_GAIN = 2.4f
        private const val LEVEL_CURVE = 0.78f
        private const val LEVEL_SMOOTH = 0.18f
        /** 总响度下限：安静歌曲也保留一定高度，不会塌成直线 */
        private const val LOUD_FLOOR = 0.45f

        /** 频段形状对数压缩（<1 提亮弱频段，避免只有一两根竖起） */
        private const val SHAPE_COMPRESS = 0.65f
        /** 高频提亮系数 0..1（右端整体抬高，抵消音乐高频能量偏少的观感） */
        private const val TILT = 0.35f

        /** 频段 EMA：快攻慢放，鼓点立刻竖起、落下平缓 */
        private const val ATTACK = 0.55f
        private const val RELEASE = 0.20f

        private const val EDGE_FADE = 0.12f
        private const val IDLE_SEC = 0.35f
        private const val IDLE_DECAY = 0.90f
        private const val IDLE_EPS = 0.003f
        private const val MAX_DT = 0.1f

        private const val PI_F = 3.14159265f
    }
}
