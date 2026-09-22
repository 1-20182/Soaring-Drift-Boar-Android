package com.melodyflow.app.audio

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * MusicVisualizerEngine —— 音乐驱动动画的统一数据心脏。
 *
 * 数据来源：应用级 PCM 总线 [PcmSource]（由 ExoPlayer PcmAudioProcessor 投递解码后的真实音频，
 * 不经系统 Visualizer，无需 RECORD_AUDIO 权限，不受 MIUI offload 旁路影响）。
 *
 * 处理链：PCM(16-bit) → 单声道下混 → 汉宁窗 → 1024 点原地 FFT → 幅度谱 →
 *   分频带能量(bass 20–250Hz / mid 250–4kHz / treble 4k–16kHz) + 整体 RMS(energy) →
 *   一阶低通(attack 快 release 慢) → 软膝压缩归一到 0..1。
 *
 * 双通道输出：
 *  - [energy]/[bass]/[mid]/[treble]：Compose 侧 `collectAsState()` 订阅（StateFlow）；
 *  - [rawEnergy] 等 @Volatile 字段：View 侧 Choreographer 帧循环直接读，零协程开销。
 *
 * 性能红线：FFT 仅在凑满一帧(1024)时跑，主线程耗时 <1ms；无播放时 PCM 停发，数值自然衰减到 0；
 *   与 [PcmSource] 多订阅总线共存，绝不抢占波形视图的 listener 插槽。
 * 契约：只分析、绝不改写播放链路；对外零业务依赖。
 */
object MusicVisualizerEngine {

    private const val FFT_SIZE = 1024

    // ---- Compose 订阅通道 ----
    private val _energy = MutableStateFlow(0f)
    private val _bass = MutableStateFlow(0f)
    private val _mid = MutableStateFlow(0f)
    private val _treble = MutableStateFlow(0f)
    val energy: StateFlow<Float> get() = _energy
    val bass: StateFlow<Float> get() = _bass
    val mid: StateFlow<Float> get() = _mid
    val treble: StateFlow<Float> get() = _treble

    // ---- View 侧直接读取通道（与 StateFlow 同步更新）----
    @Volatile var rawEnergy = 0f
        private set
    @Volatile var rawBass = 0f
        private set
    @Volatile var rawMid = 0f
        private set
    @Volatile var rawTreble = 0f
        private set

    @Volatile private var running = false

    /**
     * 前台持有者计数。
     *
     * 为什么需要：引擎有**两个**前台消费者——`PlayerActivity`（全屏波形/光环）与
     * `GlassHomeActivity`（迷你播放器真实频谱 + 动态渐变背景）。若各自直接调 [ensureRunning]/[stop]，
     * 二者会互相踩：从玻璃壳进播放页时 `PlayerActivity.onResume` 先起引擎、随后
     * `GlassHomeActivity.onStop` 再把它关掉，玻璃壳的视觉当场失效。
     *
     * 因此对外提供 [acquire]/[release] 引用计数：只要还有一个前台页面持有，引擎就活着；
     * 最后一个持有者离开时自动 [stop]（守住"后台不空转"的功耗红线）。
     */
    private var refCount = 0

    // FFT 工作区（复用，零每帧分配）
    private val re = FloatArray(FFT_SIZE)
    private val im = FloatArray(FFT_SIZE)
    private val window = FloatArray(FFT_SIZE)
    private val acc = ShortArray(FFT_SIZE)
    private var accIdx = 0

    // 平滑态
    private var sEnergy = 0f
    private var sBass = 0f
    private var sMid = 0f
    private var sTreble = 0f

    // 一阶 IIR 系数（按 ~60fps 设计：攻击快、释放慢 → 防抖动、有"重量感"）
    private const val ATTACK = 0.35f
    private const val RELEASE = 0.08f

    // ---- 频带 AGC 峰值追踪状态（见 agc()）----
    private var pkBass = 1e-5f
    private var pkMid = 1e-5f
    private var pkTreble = 1e-5f
    /** 峰值回落速率（每分析帧）。0.999 ≈ 数秒半衰：够慢以保住动态形状，够快以适配音量突变。 */
    private const val PK_DECAY = 0.999f

    // dB 可闻度窗口（见 audible()）
    private const val DB_FLOOR = -60f
    private const val DB_CEIL = 6f

    init {
        // 预生成汉宁窗
        for (i in 0 until FFT_SIZE) {
            window[i] = (0.5f - 0.5f * cos(2f * PI.toFloat() * i / (FFT_SIZE - 1))).toFloat()
        }
    }

    /** 订阅 PCM 总线并开始分析（幂等，重复调用安全） */
    fun ensureRunning() {
        if (running) return
        running = true
        PcmSource.addListener(pcmSink)
    }

    /** 取消订阅并清零（前台退到后台/销毁时调用，避免空转与泄漏） */
    @Synchronized
    fun stop() {
        refCount = 0
        if (!running) return
        running = false
        PcmSource.removeListener(pcmSink)
        sEnergy = 0f; sBass = 0f; sMid = 0f; sTreble = 0f
        // AGC 峰值一并复位：否则下次起播会拿上一轮的旧峰值做归一，开头几秒条高失真
        pkBass = 1e-5f; pkMid = 1e-5f; pkTreble = 1e-5f
        publish(0f, 0f, 0f, 0f)
    }

    /**
     * 前台页面"取用"引擎（生命周期 ON_RESUME 调用）。第一个持有者才真正启动订阅。
     * 与 [release] 成对使用；**不要**与 [ensureRunning] 混用（两者会互相覆盖 running 状态）。
     */
    @Synchronized
    fun acquire() {
        refCount++
        if (refCount == 1) ensureRunning()
    }

    /**
     * 前台页面"归还"引擎（生命周期 ON_STOP 调用）。最后一个持有者归还时停机，
     * 保证后台零 FFT、零 StateFlow 写入（守住功耗红线）。
     */
    @Synchronized
    fun release() {
        // 防御：无持有者时调用是 no-op。历史上的错配（onPause+onDestroy 各 release 一次）
        // 会在 glass 仍 resumed 时把计数打到 0 并 stop()，令音乐驱动视觉静默失效（BUG-VIZ-01）。
        // 调用方务必用 onStart/onStop 成对调用；此处只兜底，不代替正确配对。
        if (refCount <= 0) return
        refCount--
        if (refCount == 0) stop()
    }

    private val pcmSink: (ShortArray) -> Unit = { handlePcm(it) }

    private fun handlePcm(pcm: ShortArray) {
        if (!running || pcm.isEmpty()) return
        // 下混写入滑动缓冲，凑满一帧即处理一次（步长 = FFT_SIZE 的滑窗）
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

    private fun processFrame() {
        val sr = if (PcmSource.sampleRate > 1000) PcmSource.sampleRate else 44100
        // 加窗并转 float（幅度归一化到 -1..1）
        for (n in 0 until FFT_SIZE) {
            re[n] = (acc[n].toFloat() / 32768f) * window[n]
            im[n] = 0f
        }
        fft(re, im)
        // 幅度谱 + 分频带累加
        val bins = FFT_SIZE / 2
        var sumAll = 0f
        var sumBass = 0f
        var sumMid = 0f
        var sumTreble = 0f
        val nyquist = sr / 2f
        val binHz = nyquist / bins
        for (k in 1 until bins) {
            val mag = sqrt(re[k] * re[k] + im[k] * im[k])
            val freq = k * binHz
            sumAll += mag
            when {
                freq < 250f -> sumBass += mag
                freq < 4000f -> sumMid += mag
                else -> sumTreble += mag
            }
        }
        // 全带平均幅度（按 bin 数归一）—— 只用于全局响度，不用于分频带（见下）
        val nBins = bins - 1
        val eAll = sumAll / nBins

        // 频带用**带内总和**而非均值：三者跨越的 bin 数差异极大（bass≈5 / treble≈419，随采样率而变），
        // 取均值会把高频稀释到不可见（真机实测 treble 条常年贴底）。总和 + 各自 AGC 归一，
        // 让每条频带都能用满自己的动态范围，同时保住"低强高弱"的真实倾斜。
        pkBass = max(sumBass, pkBass * PK_DECAY)
        pkMid = max(sumMid, pkMid * PK_DECAY)
        pkTreble = max(sumTreble, pkTreble * PK_DECAY)

        // 全局可闻度：既是"确实有声音"的闸门（暂停/静音 → 0，三条一律归零），
        // 又是 energy 的输出本体（绝对响度，驱动背景呼吸 / 光环 / 呼吸封面）。
        // energy **刻意不做 AGC** —— 否则又会退化成"恒定最大"，背景就不呼吸了。
        val gAudible = audible(eAll)

        val tEnergy = gAudible
        val tBass = agc(sumBass, pkBass) * gAudible
        val tMid = agc(sumMid, pkMid) * gAudible
        val tTreble = agc(sumTreble, pkTreble) * gAudible
        // 一阶低通（attack / release 分向）
        sEnergy = lerp(sEnergy, tEnergy, if (tEnergy > sEnergy) ATTACK else RELEASE)
        sBass = lerp(sBass, tBass, if (tBass > sBass) ATTACK else RELEASE)
        sMid = lerp(sMid, tMid, if (tMid > sMid) ATTACK else RELEASE)
        sTreble = lerp(sTreble, tTreble, if (tTreble > sTreble) ATTACK else RELEASE)
        publish(sEnergy, sBass, sMid, sTreble)
    }

    private fun publish(e: Float, b: Float, m: Float, t: Float) {
        rawEnergy = e; rawBass = b; rawMid = m; rawTreble = t
        _energy.value = e; _bass.value = b; _mid.value = m; _treble.value = t
    }

    private fun lerp(a: Float, b: Float, f: Float) = a + (b - a) * f

    /**
     * 绝对可闻度：把线性幅度按 [DB_FLOOR]~[DB_CEIL] 的 dB 窗口映射到 0..1。
     *
     * 为什么用 dB：人耳对响度的感知本就是对数关系；线性映射会让弱奏段几乎不动、强奏段瞬间顶格。
     * 窗口取 -60dB（弱奏可辨下限）~ +6dB（留头，防满刻度削顶），既保证强乐段能到 1.0，
     * 又让弱奏/间奏明显回落 —— 这是背景呼吸与光环能"起伏"的前提。
     */
    private fun audible(x: Float): Float =
        ((20f * log10(max(x, 1e-7f)) - DB_FLOOR) / (DB_CEIL - DB_FLOOR)).coerceIn(0f, 1f)

    /**
     * 频带 AGC 归一：返回"当前值相对近期峰值的位置"（0..1）。
     *
     * 每条频带各自跟踪峰值，故**无需为不同设备/不同歌曲手工标定阈值**，也天然不会长期饱和
     * （峰值按 [PK_DECAY] 缓慢回落）。调用方再乘上全局可闻度构成闸门，避免把底噪放大成满格。
     */
    private fun agc(x: Float, pk: Float): Float = (x / pk.coerceAtLeast(1e-9f)).coerceIn(0f, 1f)

    // ---- 原地迭代基-2 FFT（Cooley-Tukey）----
    private fun fft(re: FloatArray, im: FloatArray) {
        val n = re.size
        // 位反转置换
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
        }
        var len = 2
        while (len <= n) {
            val ang = (-2f * PI.toFloat()) / len
            val wr = cos(ang)
            val wi = sin(ang)
            var i = 0
            while (i < n) {
                var cwr = 1f
                var cwi = 0f
                val half = len / 2
                for (k in 0 until half) {
                    val a = i + k
                    val b = i + k + half
                    val tr = re[b] * cwr - im[b] * cwi
                    val ti = re[b] * cwi + im[b] * cwr
                    re[b] = re[a] - tr
                    im[b] = im[a] - ti
                    re[a] += tr
                    im[a] += ti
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
