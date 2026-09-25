package com.melodyflow.app.ui.view

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 圆形音频可视化器（spec P1 #4「Circular Audio Visualizer V1」）—— **连续波形环**形态。
 *
 * ## 形态（2026-09-24 重做，替换原「40 根离散径向柱」）
 * 中心画封面位图（裁圆 + 立体光影），外圈是一条**闭合的连续波形**：半径随音频频段能量起伏，
 * 并**缓慢环向行进**（一道波绕着封面转）。
 *
 * 参考开源实现的做法，三者一致：**先取频段 → 再插值成连续曲线 → 最后描线**，
 * 而不是"每个频段画一根柱子"：
 *  - `miller198/ComposeCircleAudioVisualizer`：`SoundEffect.WaveStroke`
 *    —— "Smooth waveform outline using **Catmull-Rom splines**"；
 *  - `jeffshee/NextGenVisualizer`：`FftCircleWave` + `interpolator="sp"`（样条）
 *    —— 其文档明写 "In case of 'Wave', number of slices. The more slices, the better quality of the curves"；
 *  - `felixpalmer/android-visualizer`：`CircleVisualizer` —— "使用极坐标计算绘制 360 度环绕的音频波形"。
 *
 * 旧形态"一点不连续"的根因是**形态选错了**，不是参数没调好：40 根固定角度的柱子，
 * 相邻频段幅值差异大 → 每一对相邻柱之间都是硬跳变，视觉上必然是一颗"尖刺星"。
 * 现在改成：频段 → **左右镜像**（环形天然对称，观感是"设计出来的"而不是"随机的"）
 * → **环绕平滑**（消掉孤立尖峰）→ **Catmull-Rom 闭合重采样**到 [POINTS] 个点（C1 连续）。
 *
 * ## 波形为何"绕着封面转"
 * 每帧把采样索引整体推进一个 [phase]（约 10s 转一圈）→ 波形沿环向行进。
 * 用**索引偏移**而不是 `canvas.rotate`，好处是描边渐变钉在屏幕坐标上不动、只有波形在流动，
 * 读起来像"一道波穿过静止的光泽"（比整体旋转更像液态）。
 *
 * ## 性能纪律（spec：Lightweight / Minimal / Avoid GPU-intensive rendering）
 *  - **onDraw 零分配**：Paint / Path / Matrix / 两个 shader 全部预建复用；[Path.rewind] 复用路径。
 *    旧实现最多 41 个渐变 + 1 Path + 1 Paint / 帧，60fps 下 ≈2580 对象/秒，纯 GC 压力。
 *  - **静止不重绘**：帧循环仅在「有音频流动」或「还有能量」时 `invalidate()`；
 *    由动转静的那一帧补画一次定稿画面，此后循环空转、零绘制。
 *    循环本身保留（不 pause/cancel）是为规避 MIUI 自绘失活，与 PcmWaveformView 同款手法。
 *
 * 纯数学部分（频段 / 镜像 / 平滑 / 重采样）全在 companion，可 JVM 单测（CoverRingBandsTest）。
 */
class CoverRingView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    /** 频谱控制点数（镜像后为 2×，再重采样到 [POINTS]） */
    private val BANDS = 36

    /** 闭合波形采样点数。越大越圆滑，代价线性（240 点仅 240 次 lineTo，可忽略） */
    private val POINTS = 240

    /** 控制点时域平滑用的缓冲 */
    private val displayMag = FloatArray(BANDS)
    private val mirror = FloatArray(BANDS * 2)

    /** 每帧重采样出的「相对基准半径的偏移量（-1..1）」 */
    private val deviation = FloatArray(POINTS)

    /** 单位圆上的 cos/sin 查找表（避免每帧 240 次三角函数） */
    private val cosTab = FloatArray(POINTS)
    private val sinTab = FloatArray(POINTS)

    /** 攻/放平滑：起音快（跟随音乐起伏）衰减慢（余韵），避免跳动 */
    private val attack = 0.42f
    private val release = 0.055f

    private var coverBmp: Bitmap? = null
    private var accent = 0xFF6C4AB6.toInt()

    /** 波形行进相位（单位＝采样点；整圈 = [POINTS]） */
    private var phase = 0f

    /** 上一帧是否"活着"：用于由动转静时补画一帧定稿画面，之后停止重绘 */
    private var wasActive = false

    /** 最近一次收到 PCM 的时刻（判定"音频是否在流动"） */
    private var lastFeedMs = 0L
    private var lastTickMs = 0L

    private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 16L
        repeatCount = ValueAnimator.INFINITE
        addUpdateListener {
            val now = SystemClock.uptimeMillis()
            val playing = now - lastFeedMs < FEED_TIMEOUT_MS
            if (playing) {
                // 按真实经过时间推进相位（不假设固定 16ms），到整圈回绕
                val dt = (now - lastTickMs).coerceIn(0L, 100L) / 1000f
                phase += PHASE_PER_SEC * dt
                if (phase >= POINTS) phase -= POINTS
            }
            lastTickMs = now
            // 全静止时不再 invalidate：屏幕保留上一帧内容，省下一次全量重绘（含封面位图 + clipPath）
            val active = playing || hasLiveBars()
            if (active || wasActive) invalidate()
            wasActive = active
        }
    }

    // ---- 绘制件全部预建复用（保证 onDraw 零分配）----
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val guidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f
    }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val tracePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val hlPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    /** 播放态增强①：棱镜色散描边（波形外侧一圈冷光，制造"玻璃断面"的色散感） */
    private val dispersionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    /** 播放态增强②：峰值高光点（波形最突出的几处点亮，让"有音乐"在环上被看见） */
    private val peakPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    /** 峰值索引缓存（预建复用，onDraw 零分配） */
    private val peakIdx = IntArray(PEAK_COUNT)
    private val coverPath = Path()
    private val wavePath = Path()
    private val coverRect = RectF()

    private val shadowColors = intArrayOf(0x00000000, 0x00000000, 0x3D000000)
    private val shadowStops = floatArrayOf(0f, 0.55f, 1f)

    /** 封面右下柔影（缓存：仅在 View 尺寸变化时重建） */
    private var shadowShader: RadialGradient? = null
    private var shadowKeyW = -1
    private var shadowKeyH = -1

    /** 波形描边渐变（缓存：仅在 View 尺寸 / 强调色变化时重建） */
    private var traceShader: Shader? = null
    private var traceKeyW = -1
    private var traceKeyH = -1
    private var traceAccent = 0

    init {
        for (j in 0 until POINTS) {
            val a = (j.toFloat() / POINTS) * 2f * PI.toFloat()
            cosTab[j] = cos(a.toDouble()).toFloat()
            sinTab[j] = sin(a.toDouble()).toFloat()
        }
    }

    fun setCoverBitmap(bmp: Bitmap?) {
        coverBmp = bmp
        invalidate()
    }

    /** 当前封面位图。退出回程补间直接复用它，避免重新联网 / URL 过期导致回程封面不符。 */
    fun coverBitmap(): Bitmap? = coverBmp

    /**
     * 把「封面圆」在屏幕上的精确矩形写入 [out]，返回是否有效。
     *
     * 为什么需要它：本 View 里封面只占中心的 [COVER_R_RATIO]（外圈留给波形环），
     * 因此**不能**拿整个 View 的矩形当共享元素补间的终点/起点 —— 那样"飞入的封面"会比真实封面
     * 大一圈，落位瞬间"啪"地缩小（用户所说"进播放器那下不平滑"的来源）。
     */
    fun coverCircleBounds(out: android.graphics.Rect): Boolean {
        if (width == 0 || height == 0) return false
        val outerR = min(width, height) / 2f - dp(10f)
        if (outerR <= 4f) return false
        val coverR = outerR * COVER_R_RATIO
        val loc = IntArray(2)
        getLocationOnScreen(loc)
        val cx = loc[0] + width / 2f
        val cy = loc[1] + height / 2f
        out.set(
            (cx - coverR).toInt(), (cy - coverR).toInt(),
            (cx + coverR).toInt(), (cy + coverR).toInt()
        )
        return true
    }

    fun setAccent(color: Int) {
        if (color != Color.TRANSPARENT) {
            accent = color
            traceShader = null          // 描边色随 accent 变，作废缓存
        }
        invalidate()
    }

    fun feedPcmData(data: ShortArray) {
        val now = SystemClock.uptimeMillis()
        // 相位按真实到达间隔推进——不依赖动画器存活（动画器失效也要能转）。
        if (lastFeedMs != 0L) {
            val dt = (now - lastFeedMs).coerceIn(0L, 100L) / 1000f
            phase += PHASE_PER_SEC * dt
            if (phase >= POINTS) phase -= POINTS
        }
        lastFeedMs = now
        val bands = computeBands(data, BANDS)
        for (b in 0 until BANDS) {
            val target = min(1f, bands[b])
            val s = if (target > displayMag[b]) attack else release
            displayMag[b] = displayMag[b] + (target - displayMag[b]) * s
            if (displayMag[b] < 0.002f) displayMag[b] = 0f
        }
        // 数据到达即重绘：保证"采样实时刷新"，不再依赖 16ms 动画器 tick。
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        lastTickMs = SystemClock.uptimeMillis()
        animator.start()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        animator.cancel()
    }

    private fun hasLiveBars(): Boolean {
        for (m in displayMag) if (m != 0f) return true
        return false
    }

    override fun onDraw(canvas: android.graphics.Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        // 多留 10dp 给波形峰值 + 外发光，避免贴边被裁
        val outerR = min(width, height) / 2f - dp(10f)
        if (outerR <= 4f) return
        val coverR = outerR * COVER_R_RATIO
        val ringBand = outerR - coverR
        // 波形内侧贴住封面外沿（1.04×），全程不与封面重叠，视觉上像"环住"而非"压住"
        val innerR = coverR * 1.04f

        // ① 立体感：封面右下柔影（模拟顶光源下的隆起盘面）
        paint.shader = ensureShadowShader(cx, cy, coverR)
        paint.alpha = 255
        paint.style = Paint.Style.FILL
        canvas.drawCircle(cx + dp(4f), cy + dp(7f), coverR + dp(8f), paint)
        paint.shader = null

        // ② 封面位图（裁圆）
        val bmp = coverBmp
        if (bmp != null) {
            coverRect.set(cx - coverR, cy - coverR, cx + coverR, cy + coverR)
            coverPath.rewind()
            coverPath.addCircle(cx, cy, coverR, Path.Direction.CW)
            canvas.save()
            canvas.clipPath(coverPath)
            canvas.drawBitmap(bmp, null, coverRect, paint)
            canvas.restore()
        } else {
            paint.color = 0xFFE9E6F4.toInt()
            canvas.drawCircle(cx, cy, coverR, paint)
        }

        // ③ 顶光（签名）：左上角一道柔和高光月牙，右下轻暗，塑造球面隆起
        hlPaint.strokeWidth = dp(4f)
        hlPaint.color = 0x59FFFFFF
        canvas.drawArc(
            cx - coverR * 0.94f, cy - coverR * 0.94f, cx + coverR * 0.94f, cy + coverR * 0.94f,
            -38f, 96f, false, hlPaint
        )

        // ④ 波形环：控制点 → 镜像平滑 → 闭环重采样 → 建路径
        mirrorSpectrum(displayMag, mirror)
        smoothCircular(mirror, SMOOTH_PASSES)
        resampleClosedCatmullRom(mirror, deviation)

        // 能量均值决定振幅与基准半径：安静时收缩成贴近封面的一圈细环，响时向外张开
        var sum = 0f
        for (v in deviation) sum += v
        val loud = (sum / POINTS).coerceIn(0f, 1f)
        val amp = ringBand * (AMP_MIN + AMP_GAIN * loud)
        val baseR = innerR + amp

        normalizeDeviation(deviation)

        // 基准细环：静音/无数据时也保留一圈清晰品牌紫，"环"的形态恒在
        guidePaint.strokeWidth = dp(1f)
        guidePaint.color = (accent and 0x00FFFFFF) or (0x2E shl 24)
        canvas.drawCircle(cx, cy, baseR, guidePaint)

        buildWavePath(cx, cy, baseR, amp)

        // ⑤ 外发光 → 实体带 → 高光描线（三层同一路径，由宽到窄叠出"液态玻璃"厚度）
        glowPaint.strokeWidth = dp(13f)
        glowPaint.color = (accent and 0x00FFFFFF) or (0x1C shl 24)
        canvas.drawPath(wavePath, glowPaint)

        bodyPaint.strokeWidth = dp(4.5f)
        bodyPaint.color = (accent and 0x00FFFFFF) or (0x73 shl 24)
        canvas.drawPath(wavePath, bodyPaint)

        tracePaint.strokeWidth = dp(1.5f)
        tracePaint.shader = ensureTraceShader()
        canvas.drawPath(wavePath, tracePaint)
        tracePaint.shader = null

        // ⑥ 播放态增强（2026-09-25 用户要求"更酷炫"，且约定"静止不变、只增强播放态"）：
        //    静止时 loud==0 / deviation 全 0 → 整段自然不进入，保持"静止不重绘"的省电纪律；
        //    有音乐时才浮出「棱镜色散描边 + 峰值高光点」这两层表现。
        if (loud > ENERGY_GATE) {
            // 棱镜色散：波形外侧一圈更亮更冷的描边，叠在实体带外沿，形成"玻璃断面"的色散边缘
            dispersionPaint.strokeWidth = dp(3.4f)
            dispersionPaint.color = withAlpha(mixWhite(accent, 0.88f), 0x46)
            canvas.drawPath(wavePath, dispersionPaint)

            // 峰值高光：取 deviation 中最突出的 PEAK_COUNT 个正峰，在其半径处点亮（外圈柔光 + 内核亮点）
            val found = findPeaks(deviation, peakIdx)
            for (k in 0 until found) {
                val j = peakIdx[k]
                val dev = deviation[j]
                if (dev <= PEAK_MIN_DEV) continue
                val r = baseR + amp * dev
                val x = cx + r * cosTab[j]
                val y = cy + r * sinTab[j]
                peakPaint.color = withAlpha(mixWhite(accent, 0.90f), 0x34)
                canvas.drawCircle(x, y, dp(5.5f), peakPaint)
                peakPaint.color = withAlpha(mixWhite(accent, 0.96f), 0xE6)
                canvas.drawCircle(x, y, dp(1.7f), peakPaint)
            }
        }
    }

    /**
     * 找出 [dev] 中最突出的若干正峰索引写入 [out]，返回实际写入数量。
     * 单趟扫描 + 定长 top-K（K = out.size）—— O(POINTS·K)、零分配，可在 onDraw 内安全调用。
     */
    private fun findPeaks(dev: FloatArray, out: IntArray): Int {
        var filled = 0
        var worst = 0f
        var worstSlot = 0
        for (i in dev.indices) {
            val v = dev[i]
            if (v <= 0f) continue
            if (filled < out.size) {
                out[filled] = i
                filled++
                if (filled == out.size) {
                    worst = Float.MAX_VALUE
                    for (k in out.indices) if (dev[out[k]] < worst) { worst = dev[out[k]]; worstSlot = k }
                }
            } else if (v > worst) {
                out[worstSlot] = i
                worst = Float.MAX_VALUE
                for (k in out.indices) if (dev[out[k]] < worst) { worst = dev[out[k]]; worstSlot = k }
            }
        }
        return filled
    }

    /**
     * 把 [deviation]（重采样后的 0..1 能量）转成 **-1..1 的半径偏移**：
     *  - 先减去均值并把峰值归一 → 波形相对基准半径**同时向内、向外**起伏（"橡皮筋"感），
     *    而不是只往外鼓（只往外鼓是"刺"的观感来源）；
     *  - 幅度过小（安静）时全部归零 → 退化成一条规整的圆环，不放大底噪。
     */
    private fun normalizeDeviation(dev: FloatArray) {
        var mean = 0f
        for (v in dev) mean += v
        mean /= dev.size
        var peak = 0f
        for (i in dev.indices) {
            val d = dev[i] - mean
            dev[i] = d
            val a = abs(d)
            if (a > peak) peak = a
        }
        if (peak < SILENT_EPS) {
            java.util.Arrays.fill(dev, 0f)
            return
        }
        val inv = 1f / peak
        for (i in dev.indices) dev[i] *= inv
    }

    /** 按当前相位把偏移量织成闭合路径（逐点线性插值相位，行进无台阶）。 */
    private fun buildWavePath(cx: Float, cy: Float, baseR: Float, amp: Float) {
        val i0 = floor(phase).toInt()
        val t = phase - i0
        wavePath.rewind()
        for (j in 0 until POINTS) {
            val a0 = (j + i0) % POINTS
            var a1 = a0 + 1
            if (a1 >= POINTS) a1 -= POINTS
            val dev = deviation[a0] * (1f - t) + deviation[a1] * t
            val r = baseR + amp * dev
            val x = cx + r * cosTab[j]
            val y = cy + r * sinTab[j]
            if (j == 0) wavePath.moveTo(x, y) else wavePath.lineTo(x, y)
        }
        wavePath.close()
    }

    /** 描边渐变：上亮下暗的纵向渐变，与封面的"左上顶光"同一套光照假设 */
    private fun ensureTraceShader(): Shader {
        val s = traceShader
        if (s != null && traceKeyW == width && traceKeyH == height && traceAccent == accent) return s
        val light = mixWhite(accent, 0.55f)
        val g = android.graphics.LinearGradient(
            0f, 0f, 0f, max(1f, height.toFloat()),
            intArrayOf(withAlpha(light, 0xF0), withAlpha(accent, 0x8C)),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP
        )
        traceShader = g
        traceKeyW = width
        traceKeyH = height
        traceAccent = accent
        return g
    }

    /** 封面柔影：几何只随 View 尺寸变化，故按 (width,height) 缓存，避免每帧重建 shader */
    private fun ensureShadowShader(cx: Float, cy: Float, coverR: Float): RadialGradient {
        val s = shadowShader
        if (s != null && shadowKeyW == width && shadowKeyH == height) return s
        val g = RadialGradient(
            cx + dp(3f), cy + dp(5f),   // 光源偏左上 → 影偏右下
            coverR * 1.5f,
            shadowColors, shadowStops,
            Shader.TileMode.CLAMP
        )
        shadowShader = g
        shadowKeyW = width
        shadowKeyH = height
        return g
    }

    private fun dp(v: Float): Float = v * resources.displayMetrics.density

    companion object {
        private const val SR = 44100f
        private const val WIN = 2048

        /** 收到 PCM 后多久算"音频停了"（其后停止行进与重绘） */
        private const val FEED_TIMEOUT_MS = 600L

        /** 波形行进速度：一圈约 10 秒 */
        private const val PHASE_PER_SEC = 24f

        /** 环绕平滑迭代次数（消孤立尖峰，越多越"液体"） */
        private const val SMOOTH_PASSES = 3

        /** 振幅占环带的比例：安静 → 响。
         *  上限 0.32 是**几何约束**而非手感偏好：波形半径 = innerR + amp·(1 ± 1)，
         *  必须留出「描边半宽 + 外发光半宽」的余量，否则峰值与发光会被 View 边界切平。 */
        private const val AMP_MIN = 0.18f
        private const val AMP_GAIN = 0.14f

        /** 低于此峰值视为静音 → 波形归零成规整圆环（不放大底噪） */
        private const val SILENT_EPS = 0.06f

        /** 播放态增强门槛：平均能量低于此值不画峰值高光/色散。
         *  静止时 deviation 恒为 0、loud 恒为 0，因此这一段天然不进入，不影响"静止不重绘"。 */
        private const val ENERGY_GATE = 0.045f

        /** 峰值高光点个数（环上"点睛"数量，多了反而糊成一圈） */
        private const val PEAK_COUNT = 4

        /** 峰值高光的最小偏移量：低于此值的"峰"其实是平坦段，不点亮 */
        private const val PEAK_MIN_DEV = 0.42f

        /** 封面圆半径 / 外圈半径。共享元素补间用它换算出「封面圆」的精确矩形（见 [coverCircleBounds]）。 */
        private const val COVER_R_RATIO = 0.60f

        private fun withAlpha(color: Int, alpha: Int): Int =
            (color and 0x00FFFFFF) or ((alpha and 0xFF) shl 24)

        /** 朝白色混合 [f]（0..1），用于高光描线 */
        private fun mixWhite(color: Int, f: Float): Int {
            val k = f.coerceIn(0f, 1f)
            fun ch(shift: Int): Int {
                val c = (color shr shift) and 0xFF
                return (c + (255 - c) * k).toInt().coerceIn(0, 255)
            }
            return withAlpha((ch(16) shl 16) or (ch(8) shl 8) or ch(0), (color ushr 24) and 0xFF)
        }

        /**
         * 把 PCM(short, 44.1k) 按对数(Mel 近似)频段归并为 bands 个能量。
         * 每段用单频 Goertzel 得幅度，纯数学、不触 Android 类，可 JVM 单测（CoverRingBandsTest）。
         * 返回 0..1 归一能量（max 归一 + ln 压缩细节）。空输入返回全 0。
         */
        fun computeBands(pcm: ShortArray, bands: Int): FloatArray {
            val out = FloatArray(bands)
            if (pcm.isEmpty()) return out
            val start = max(0, pcm.size - WIN)
            val fMin = 60.0
            val fMax = 16000.0
            val melMin = 2595.0 * ln(1.0 + fMin / 700.0) / ln(10.0)
            val melMax = 2595.0 * ln(1.0 + fMax / 700.0) / ln(10.0)
            val inv = 1.0 / 32768.0
            var peak = 0.0
            for (b in 0 until bands) {
                val mel = melMin + (melMax - melMin) * (b.toDouble() + 0.5) / bands
                val f = 700.0 * (10.0.pow(mel / 2595.0) - 1.0)
                val k = WIN * f / SR
                val coeff = 2.0 * cos(2.0 * PI * k / WIN)
                var s0 = 0.0
                var s1 = 0.0
                for (i in start until pcm.size) {
                    val x = pcm[i] * inv
                    val s2 = s1
                    s1 = s0
                    s0 = coeff * s1 - s2 + x
                }
                val power = max(0.0, s0 * s0 + s1 * s1 - coeff * s1 * s0)
                out[b] = sqrt(power.toFloat())
                peak = max(peak, s0 * s0 + s1 * s1 - coeff * s1 * s0)
            }
            if (peak <= 0.0) return out
            val norm = sqrt(peak.toFloat())
            for (b in out.indices) {
                val v = (out[b] / norm).coerceIn(0f, 1f)
                // sqrt 压缩：弱段可见但克制、强段饱满，反应随音乐起伏（无 +floor，静音时环退至封面边缘）
                out[b] = min(1f, sqrt(v))
            }
            return out
        }

        /**
         * 左右镜像：`out = [bands, reverse(bands)]`（长度须为 `2 * bands.size`）。
         *
         * 环形只有一个"视觉轴"，把频谱镜像过去即得到左右对称的环 —— 观感从"随机锯齿"变成
         * "刻意设计的图形"。镜像后总长翻倍，且首尾天然连续（绕环闭合时无接缝）。
         */
        fun mirrorSpectrum(bands: FloatArray, out: FloatArray) {
            val n = bands.size
            for (i in 0 until n) {
                out[i] = bands[i]
                out[2 * n - 1 - i] = bands[i]
            }
        }

        /**
         * 环绕 3 点加权平滑（原地，`[1,2,1]/4`），迭代 [passes] 次。
         * 目的是抹掉单个频段的孤立尖峰 —— 尖峰在环上就是"长毛刺"，是"不好看"的主要来源。
         * 环绕处理保证首尾相接处不会出现平滑断层。
         */
        fun smoothCircular(values: FloatArray, passes: Int) {
            val n = values.size
            if (n < 3) return
            val tmp = FloatArray(n)
            repeat(passes) {
                for (i in 0 until n) {
                    val prev = values[if (i == 0) n - 1 else i - 1]
                    val next = values[if (i == n - 1) 0 else i + 1]
                    tmp[i] = (prev + 2f * values[i] + next) * 0.25f
                }
                System.arraycopy(tmp, 0, values, 0, n)
            }
        }

        /**
         * Catmull-Rom **闭合**重采样：把 [control]（任意长度）均匀采样为 `out.size` 个点，
         * 端点环绕（`-1 → n-1`、`n → 0`），得到 C1 连续的闭合曲线 —— 这就是"连续"的来源。
         *
         * 参考实现（ComposeCircleAudioVisualizer 的 `WaveStroke`）用的也是 Catmull-Rom；
         * 相比线性插值，它在控制点处不会出现折角。
         */
        fun resampleClosedCatmullRom(control: FloatArray, out: FloatArray) {
            val n = control.size
            if (n == 0) return
            if (n < 3) {
                for (j in out.indices) out[j] = control[j % n]
                return
            }
            val m = out.size
            for (j in 0 until m) {
                val pos = j.toFloat() * n / m
                val i1 = floor(pos).toInt() % n
                val t = pos - floor(pos)
                val i0 = if (i1 == 0) n - 1 else i1 - 1
                val i2 = (i1 + 1) % n
                val i3 = (i2 + 1) % n
                val p0 = control[i0]
                val p1 = control[i1]
                val p2 = control[i2]
                val p3 = control[i3]
                val t2 = t * t
                val t3 = t2 * t
                out[j] = 0.5f * (
                    2f * p1 +
                        (-p0 + p2) * t +
                        (2f * p0 - 5f * p1 + 4f * p2 - p3) * t2 +
                        (-p0 + 3f * p1 - 3f * p2 + p3) * t3
                    )
            }
        }
    }
}
