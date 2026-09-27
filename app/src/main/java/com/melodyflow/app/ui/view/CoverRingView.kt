package com.melodyflow.app.ui.view

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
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
 * 圆形音频可视化器（spec P1 #4「Circular Audio Visualizer V1」）—— **柱形环绕**形态。
 *
 * ## 形态（2026-09-26 定稿：连续波形环 → 柱形环绕）
 * 中心画封面位图（裁圆 + 立体光影），外圈是**一组放射状霓虹细柱**绕成环：
 * 每根柱对应一个频段（镜像后 72 根），柱高随能量起伏，柱色沿环做**蓝→紫→粉**渐变；
 * 柱顶浮点带"峰保下落"（barPeak 平滑衰减 → 顶粒下坠拖尾），并叠加封面环境光晕脉冲与
 * 封面**低频呼吸**。对齐用户参考图的「霓虹多色细柱环绕 + 柱顶亮粒 + 环境光晕」观感。
 *
 * ## 关键手法
 *  - 频段 → **左右镜像**（环形天然对称，观感是"设计出来的"而不是"随机的"）；
 *  - 逐柱**霓虹实色 + 柱顶柔光晕 + 白心亮粒**三层，颜色查表（barAngleColor），无逐柱 shader；
 *  - **封面随低频呼吸**（BREATHE_SCALE）与环境**能量光晕**（loud 驱动 alpha）。
 *
 * ## 性能纪律（spec：Lightweight / Minimal / Avoid GPU-intensive rendering）
 *  - **onDraw 零分配**：Paint / Path / 各 shader 全部预建复用；无逐帧 new 对象。
 *  - **静止不重绘**：帧循环仅在「有音频流动」时持续刷新；
 *    收到 PCM（feedPcmData）即 invalidate，动画器仅保底驱动，规避 MIUI 自绘失活。
 *
 * 纯数学部分（频段 / 镜像 / 平滑 / 重采样）全在 companion，可 JVM 单测（CoverRingBandsTest）。
 */
class CoverRingView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    /** 频谱控制点数（镜像后为 2×BANDS 根柱）。36→48：绕圈根数变密、柱间黑色间隔收小 */
    private val BANDS = 48

    /** 控制点时域平滑用的缓冲 */
    private val displayMag = FloatArray(BANDS)
    private val mirror = FloatArray(BANDS * 2)

    /** 攻/放平滑：起音快（跟随音乐起伏）+ 回落较快（release 不能太慢，否则柱滞留高位像"固化不动"） */
    private val attack = 0.42f
    private val release = 0.20f

    private var coverBmp: Bitmap? = null
    private var accent = 0xFF6C4AB6.toInt()

    /** 最近一次收到 PCM 的时刻（判定"音频是否在流动"） */
    private var lastFeedMs = 0L
    private var lastTickMs = 0L

    /** 永动漂移相位（rad）：每帧推进，驱动整环细柱的轻微错相呼吸。
     *  目的：频段能量平稳时柱子不会"固化成死环"，总有一缕随角度错开的波在环上流动，
     *  让频谱"整圈都活着"（对齐参考图"繁复多色细柱"的蠕动感）。 */
    private var swirlPhase = 0f

    private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 16L
        repeatCount = ValueAnimator.INFINITE
        addUpdateListener {
            val now = SystemClock.uptimeMillis()
            val dt = (now - lastTickMs).coerceIn(0L, 100L) / 1000f
            lastTickMs = now
            // 永动相位：始终缓速前进（animator 存活期间环永不静止，规避 MIUI 自绘失活）
            swirlPhase += SWIRL_SPEED * dt
            if (swirlPhase > TWOPI) swirlPhase -= TWOPI
            invalidate()
        }
    }

    // ---- 绘制件全部预建复用（保证 onDraw 零分配）----
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val hlPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    /** 柱形环绕渲染：单根柱描边。 */
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    /** 柱顶峰值浮点：柔光环（复用 capHaloPaint 的色调） */
    private val capHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    /** 波浪条：贴合柱顶外侧的连续霓虹曲线（Catmull-Rom 重采样），与柱形条同圈叠合 */
    private val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val wavePath = Path()
    /** 每根柱的顶粒半径（波浪的控制点），与 n=BANDS*2 对齐 */
    private val waveCtl = FloatArray(BANDS * 2)
    /** 重采样后的波浪半径（WAVE_SAMPLES 个点），onDraw 零分配复用 */
    private val waveR = FloatArray(WAVE_SAMPLES)

    /** 波浪条采样点的正余弦表（init 预计算，onDraw 零分配） */
    private val waveCos = FloatArray(WAVE_SAMPLES)
    private val waveSin = FloatArray(WAVE_SAMPLES)

    private val coverPath = Path()
    private val coverRect = RectF()

    // ---- 柱形环绕（2026-09-26 由连续波形环改版）----
    private val barCos = FloatArray(BANDS * 2)
    private val barSin = FloatArray(BANDS * 2)

    /** 每根柱当前峰值保持（0..1），用于"峰顶浮点下坠"的经典视觉 */
    private val barPeak = FloatArray(BANDS * 2)

    /** 每根柱的霓虹色（蓝→紫→粉顺圈渐变，仅随 accent 重建）。与封面位图无关，纯查表零分配 */
    private val barAngleColor = IntArray(BANDS * 2)

    /** 人造环向峰谷骨架（0.3..1）：由多波长正弦叠加出的**不规则错落峰谷**，整圈处处有"峰有谷"。
     *  只对音频拿不到能量的频段，这个骨架保证它们**也长出可见的错落峰柱**——
     *  避免"低音区有峰、高音区一片平"的半边观感。真实音频只在它上面做扰动张合。 */
    private val baseShape = FloatArray(BANDS * 2)

    /** 频谱活动度 0..1：播放（feedPcmData 持续喂数）=1；停播后按 [HIDE_RATE] 平滑衰减到 0。
     *  驱动"停播时频谱整圈收起不显示、只有播放时才浮现"。 */
    private var activity = 0f
    private var lastActivityMs = 0L

    private val shadowColors = intArrayOf(0x00000000, 0x00000000, 0x3D000000)
    private val shadowStops = floatArrayOf(0f, 0.55f, 1f)

    /** 封面右下柔影（缓存：仅在 View 尺寸变化时重建） */
    private var shadowShader: RadialGradient? = null
    private var shadowKeyW = -1
    private var shadowKeyH = -1

    /** 封面外"环境能量光晕"渐变（仅随 View 尺寸变化重建，alpha 每帧由 loud 呼吸） */
    private var auraShader: RadialGradient? = null
    private var auraKeyW = -1
    private var auraKeyH = -1

    init {
        val n = BANDS * 2
        for (i in 0 until n) {
            val a = (i.toFloat() / n) * 2f * PI.toFloat()
            barCos[i] = cos(a.toDouble()).toFloat()
            barSin[i] = sin(a.toDouble()).toFloat()
            // 环绕色谱：从电光蓝经紫演进到品红再回到蓝 —— 参考图「蓝→紫→粉」霓虹环绕
            barAngleColor[i] = hueArgb(192f + (i.toFloat() / n) * 360f)
        }
        for (j in 0 until WAVE_SAMPLES) {
            val a = (j.toFloat() / WAVE_SAMPLES) * 2f * PI.toFloat()
            waveCos[j] = cos(a.toDouble()).toFloat()
            waveSin[j] = sin(a.toDouble()).toFloat()
        }
        // 人造峰谷骨架：多波长正弦错落叠加 —— 波长 5/7/11 混出"细碎、非对称、繁复"的峰谷，
        // 而不是规整的 3 峰跑马灯。峰谷稳定落位、不绕圈旋转（旋转才像跑马灯）。
        System.arraycopy(buildBaseShape(n), 0, baseShape, 0, n)
    }

    /** 参考图霓虹色板：HSL→ARGB，蓝色相 192（电光蓝）顺时针走满一圈回到青蓝 */
    private fun hueArgb(h: Float): Int {
        val hue = ((Math.floorMod(h.toLong(), 360L)) % 360).toFloat()
        val s = 0.82f
        val l = 0.56f
        val c = (1f - abs(2f * l - 1f)) * s
        val hp = hue / 60f
        val x = c * (1f - abs(hp % 2f - 1f))
        val (r, g, b) = when {
            hp < 1f -> Triple(c, x, 0f)
            hp < 2f -> Triple(x, c, 0f)
            hp < 3f -> Triple(0f, c, x)
            hp < 4f -> Triple(0f, x, c)
            hp < 5f -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        val m = l - c / 2f
        fun f(v: Float) = ((v + m) * 255f).toInt().coerceIn(0, 255)
        return 0xFF000000.toInt() or (f(r) shl 16) or (f(g) shl 8) or f(b)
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
            rebuildBarColors()
        }
        invalidate()
    }

    fun rebuildBarColors() {
        val n = BANDS * 2
        for (i in 0 until n) {
            barAngleColor[i] = hueArgb(192f + (i.toFloat() / n) * 360f)
        }
    }

    fun feedPcmData(data: ShortArray) {
        val now = SystemClock.uptimeMillis()
        // 双保险推进永动相位：即使 animator 在部分 ROM 被冻结，有音频数据时柱也必然在动
        if (lastFeedMs != 0L) {
            val dt = (now - lastFeedMs).coerceIn(0L, 100L) / 1000f
            swirlPhase += SWIRL_SPEED * dt
            if (swirlPhase > TWOPI) swirlPhase -= TWOPI
        }
        lastFeedMs = now
        // 【关键修复：暂停后频谱不收起的"部分包裹"】
        // 原逻辑无条件 activity=1f：暂停/静音时播放链路往往仍持续喂静音帧（RMS≈0），
        // activity 被永远顶满、永不触发收回 → 柱子赖在 baseLen 短柱环上不缩。
        // 改为按"真实信号能量"判定：仅当归一 RMS 高于静音阈值才顶满 activity，
        // 否则交给 onDraw 按 HIDE_RATE 平滑收回（这是"检测不到就不显示"的硬保证）。
        var sumSq = 0.0
        for (v in data) sumSq += v.toDouble() * v.toDouble()
        val rms = if (data.isNotEmpty()) sqrt(sumSq / data.size) / 32768.0 else 0.0
        if (rms >= SILENCE_RMS) activity = 1f
        val bands = computeBands(data, BANDS)
        for (b in 0 until BANDS) {
            // 用真实频段能量（computeBands 已含 BAND_FLOOR 软底：低音真实高、高频不贴平）。
            // 不白化——白化会把每段都拉向等高点，抹掉频段间对比 = "整圈等高多彩跑马灯"。
            val target = min(1f, bands[b])
            val s = if (target > displayMag[b]) attack else release
            displayMag[b] = displayMag[b] + (target - displayMag[b]) * s
            if (displayMag[b] < 0.003f) displayMag[b] = 0f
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

    /** 低频带能量均值（驱动封面呼吸）。取 Mel 频段最靠前的 LOW_BANDS 段 ≈ 60Hz~数百 Hz 的"重量" */
    private fun lowBandEnergy(): Float {
        var s = 0f
        val n = min(LOW_BANDS, BANDS)
        for (b in 0 until n) s += displayMag[b]
        return (s / n).coerceIn(0f, 1f)
    }

    override fun onDraw(canvas: android.graphics.Canvas) {
        // 停播时衰减频谱活动度（按真实流逝时间，不依赖帧数）
        val now = SystemClock.uptimeMillis()
        val adt = ((now - lastActivityMs).coerceIn(0L, 200L)) / 1000f
        lastActivityMs = now
        if (activity > 0f) activity = (activity - adt * HIDE_RATE).coerceAtLeast(0f)

        val cx = width / 2f
        val cy = height / 2f
        // 多留 10dp 给波形峰值 + 外发光，避免贴边被裁
        val outerR = min(width, height) / 2f - dp(10f)
        if (outerR <= 4f) return
        val coverR0 = outerR * COVER_R_RATIO
        // 低频主导的"呼吸"：封面随音乐重量轻微胀缩（文档：低频 1.00→1.03x，上限 1.05x）
        val breathe = 1f + BREATHE_SCALE * lowBandEnergy()
        val coverR = coverR0 * breathe
        val ringBand = outerR - coverR0   // 环带以基准半径计，避免封面胀大时把环挤瘪
        // 波形内侧贴住"实时封面"外沿（1.02×），全程不与封面重叠，视觉像"环住"而非"压住"；
        // 越贴近封面，峰外扩/谷内收的落差越大 → "回落高度"越看得清
        val innerR = coverR * 1.02f

        // ④ 环境能量光晕（"音乐可见的能量场"）：封面外一圈品牌光晕，随响度呼吸 ——
        // 响时张亮、静默也留一缕微光（"环永远活着"），画面从"放一张封面"升维成"封面悬浮在能量场中"。
        // 沿用顶光/阴影同一光照假设，色系＝品牌紫家族，低 alpha 克制不夺封面。
        var loud = 0f
        for (m in displayMag) loud += m
        loud /= BANDS
        paint.shader = ensureAuraShader(cx, cy, outerR)
        paint.style = Paint.Style.FILL
        // 光晕随响度呼吸，并随活动度淡出：停播时整圈收起、回到"只留封面"（不要有数值）
        paint.alpha = ((AURA_BASE_ALPHA + AURA_GAIN * loud.coerceIn(0f, 1f)) * activity).toInt().coerceIn(0, 255)
        canvas.drawCircle(cx, cy, outerR, paint)
        paint.alpha = 255
        paint.shader = null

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

        // ④ 柱形环绕（对齐参考图「霓虹多色细柱环绕 + 柱顶亮粒」）——
        //    每个频段镜像成一根柱，柱高随能量起伏，柱色沿环做蓝→紫→粉渐变；
        //    柱顶浮点带"峰保下落"（barPeak 平滑衰减），并有环境光晕脉冲与封面低频呼吸。
        mirrorSpectrum(displayMag, mirror)
        // loud 已是 displayMag 的均值（0..1）；loudRing 直接用均值驱动整体张合（曾误除以 BANDS 两次，
        // 导致响度几乎不作用于柱长）。响时整圈张开、安静时收回、但仍有 AMP_MIN 底座可见。
        val loudRing = loud.coerceIn(0f, 1f)
        // 柱长征用整个可用环带（innerR → outerR）。把 0..1 频段能量平铺到整段，
        // 峰顶到环带外缘、低谷缩至封面——柱长对比拉到肉眼可辨，不再被一个整体 avg 收缩。
        val amp = ringBand * AMP_FULL * (AMP_MIN + AMP_GAIN * loudRing) * activity
        val maxLen = (outerR - innerR).coerceAtLeast(0f)
        renderBars(canvas, cx, cy, innerR, amp, maxLen)
    }

    /** 柱形环绕渲染：逐断镜像柱 + 柱身霓虹渐变 + 柱顶柔光 + 顶部亮粒。onDraw 零分配。 */
    private fun renderBars(
        canvas: android.graphics.Canvas, cx: Float, cy: Float,
        innerR: Float, amp: Float, maxLen: Float
    ) {
        val n = BANDS * 2

        // 先推进柱顶峰保下落（峰值快、回落慢，形成"顶粒下坠拖尾"的经典视觉）
        for (i in 0 until n) {
            val target = mirror[i].coerceIn(0f, 1f)
            val p = barPeak[i]
            barPeak[i] = if (target >= p) target
            else p * PEAK_RELEASE
        }

        // 单支 shader 无法表达逐柱变色，故用"柱身实色 + 顶粒"两层：颜色查表、无需逐柱渐变
        barPaint.strokeWidth = dp(BAR_W_DP)
        barPaint.strokeCap = Paint.Cap.ROUND
        // 停播时活动度归零：整圈柱 + 波浪一并收起、不绘制，光晕也随活动度淡出 → 只留封面（不要有数值）
        if (activity < 0.02f) return
        // 基准柱长：即便频段能量为 0 也有可见底座 —— 保证一整圈都长柱，不再"右半边有、左半边缺"；
        // 底座长度也随活动度缩放，停播时随柱子一起缩回
        val baseLen = dp(BASE_LEN_DP) * activity

        for (i in 0 until n) {
            // 相邻频带轻平滑 [1,2,1]/4：抹掉"单柱孤立跳变"（镜像后呈双侧突刺的元凶），
            // 让柱高随邻域连续过渡，贴近真实频谱的自然衰减。
            val e = ((mirror[(i - 1 + n) % n] + 2f * mirror[i] + mirror[(i + 1) % n]) * 0.25f).coerceIn(0f, 1f)
            // 流光基底：整圈叠 SWIRL_CYCLES 个正弦瓣并随时间环绕行进（swirlPhase 流动）。
            // 真实中音能量集中会令某一侧隆起、另一侧死寂 → 观感失衡；流光让**每个角度都在动**，
            // 高/低音弱区也明显起伏（约 55% 流光 + 40% 真实频段，符合 频谱方案.md 的视觉权重）。
            // SWIRL_SHARP>1：把平滑正弦锐化 —— 峰更尖、谷更宽更深，波峰波谷更分明。
            val flow = (0.5f + 0.5f * sin(SWIRL_CYCLES * (i.toFloat() / n) * TWOPI + swirlPhase)).pow(SWIRL_SHARP)
            val base = baseShape[i] * (FLOW_BASE + FLOW_AMP * flow)
            // 柱形归一形状（0..1）：流光基底主导整圈均衡起伏 + 真实音频做差异细节。
            var s = (base + FAKE_AUDIO_WEIGHT * e).coerceIn(0f, 1f)
            // SHAPE_CONTRAST>1：对比强化，把"整圈等高"压成明显的"峰顶/谷底"落差。
            s = s.pow(SHAPE_CONTRAST)
            // 收回等化：停播 activity→0 时所有柱收敛到同一长度（SHAPE_FLAT）→
            // 先收成一条"平环"再整体缩回封面边缘，杜绝"部分柱赖着不缩"的残环。
            s = SHAPE_FLAT + (s - SHAPE_FLAT) * activity
            // 柱长（amp 已含 activity 整体缩放）；不超过环带边界，避免被 View 边缘切平
            var len = (amp * s).coerceAtMost(maxLen)
            if (len < baseLen) len = baseLen
            // 峰保顶起：只在播放时额外顶起，且随 activity 衰减 —— 收回时不残留"部分包裹"
            val peakExtra = (barPeak[i] - s).coerceAtLeast(0f) * activity
            val hp = (len + amp * peakExtra).coerceAtMost(maxLen)
            val x1 = cx + innerR * barCos[i]
            val y1 = cy + innerR * barSin[i]
            val x2 = cx + (innerR + len) * barCos[i]
            val y2 = cy + (innerR + len) * barSin[i]
            val xp = cx + (innerR + hp) * barCos[i]
            val yp = cy + (innerR + hp) * barSin[i]
            val col = barAngleColor[i]

            // ① 柱身（霓虹实色，高度跟随能量 → 波峰波谷可见）
            barPaint.color = col
            canvas.drawLine(x1, y1, x2, y2, barPaint)

            // ② 柱顶柔光晕（在慢坠的峰顶位置，形成下坠拖尾）
            capHaloPaint.color = (col and 0x00FFFFFF) or (0x3C shl 24)
            canvas.drawCircle(xp, yp, dp(4.6f), capHaloPaint)

            // ③ 柱顶亮粒（白心霓虹核）
            capHaloPaint.color = (mixWhite(col, 0.92f) and 0x00FFFFFF) or (0xF0 shl 24)
            canvas.drawCircle(xp, yp, dp(1.5f), capHaloPaint)

            // 纪录波浪控制点（顶粒半径，供下一条曲线重采样贴合）
            waveCtl[i] = innerR + hp
        }

        // ④ 波浪条：贴合柱顶的连续霓虹曲线（Catmull-Rom 重采样），与柱形同圈叠合——
        //    柱形管"频段高度"，这条曲线把它们串成连绵流动的"缎带波形"，视觉更繁复
        buildWave(canvas, cx, cy)
    }

    /** 波浪条绘制：双层描边（外层柔光 + 内层亮线），贴合 [waveCtl] 的 Catmull-Rom 闭合曲线。onDraw 零分配。 */
    private fun buildWave(canvas: android.graphics.Canvas, cx: Float, cy: Float) {
        val off = dp(WAVE_OFFSET)
        val waveColor = mixWhite(accent, 0.82f)
        // 波浪透明度随活动度：停播时随柱一起淡出
        val glowAlpha = (WAVE_GLOW_ALPHA * activity).toInt()
        val coreAlpha = (WAVE_ALPHA * activity).toInt()
        resampleClosedCatmullRom(waveCtl, waveR)
        wavePath.rewind()
        val m = waveR.size
        for (j in 0 until m) {
            val r = waveR[j] + off
            val x = cx + r * waveCos[j]
            val y = cy + r * waveSin[j]
            if (j == 0) wavePath.moveTo(x, y) else wavePath.lineTo(x, y)
        }
        wavePath.close()

        // 外层柔光：宽描边低透明，叠在柱顶形成"霓虹光带"
        wavePaint.strokeWidth = dp(WAVE_GLOW_WIDTH_DP)
        wavePaint.color = (waveColor and 0x00FFFFFF) or (glowAlpha shl 24)
        canvas.drawPath(wavePath, wavePaint)
        // 内层亮线：细描边高亮，构成波条的"芯"
        wavePaint.color = (waveColor and 0x00FFFFFF) or (coreAlpha shl 24)
        wavePaint.strokeWidth = dp(WAVE_WIDTH_DP)
        canvas.drawPath(wavePath, wavePaint)
    }

    /**
     * 封面柔影：几何只随 View 尺寸变化，故按 (width,height) 缓存，避免每帧重建 shader
     */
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

    /**
     * 封面外"环境能量光晕"：径向渐变，峰值贴着封面外沿（0.62–0.82 × radius），
     * 中心透出封面、最外缘落 0 —— 形成一圈"rim light 光环"而非整片色块。
     * 仅随 View 尺寸重建，每帧只改 paint.alpha，onDraw 零分配。
     */
    private fun ensureAuraShader(cx: Float, cy: Float, radius: Float): RadialGradient {
        val s = auraShader
        if (s != null && auraKeyW == width && auraKeyH == height) return s
        val rim = mixWhite(accent, 0.70f)
        val base = mixWhite(accent, 0.25f)
        val g = RadialGradient(
            cx, cy, max(1f, radius),
            intArrayOf(
                withAlpha(accent, 0x00),          // 封面中心：透出封面本体
                withAlpha(rim, 0xFF),              // 封面外沿：冷白 rim light
                withAlpha(base, 0xB0),            // 光环主体：品牌紫
                withAlpha(accent, 0x00)           // 外缘淡出
            ),
            floatArrayOf(0.50f, 0.62f, 0.82f, 1f),
            Shader.TileMode.CLAMP
        )
        auraShader = g
        auraKeyW = width
        auraKeyH = height
        return g
    }

    private fun dp(v: Float): Float = v * resources.displayMetrics.density

    companion object {
        private const val SR = 44100f
        private const val WIN = 2048

        /** 振幅占环带的比例：安静 → 响。
         *  AMP_MIN 抬到 0.32：保证**任何时刻**每根柱都有明显的"基础伸出"（≈0.4×满环带），
         *  让律动柱常态就有 ~1cm 的可见长度，而不是安静时缩成紧贴封面的一圈；
         *  AMP_GAIN 仍主导"按响度整体张开"—响时柱更长、安静时收回但仍可见。
         *  峰值柱受 AMP_FULL（满负载 ~0.76 环带宽）约束，留出柱顶柔光余量避免被 View 边界切平。 */
        private const val AMP_MIN = 0.32f
        private const val AMP_GAIN = 0.30f

        /** 柱长满幅系数：让响时的峰值柱接近环带全宽（innerR→outerR），
         *  决不把整圈高度压缩在一个固定的窄带里（那是"静态多彩细环"的观感）。
         *  0.40(满负载系数) × 1.9 ≈ 0.76 环带宽 = 峰顶触近外缘；AMP_MIN 提供基础伸出
         *  （≈0.4 环带宽，即使安静也明显可见，达到"至少 ~1cm 律动柱"的观感）。 */
        private const val AMP_FULL = 1.9f

        /** 单根柱的描边宽度（dp）。BANDS=48 镜像后 96 根绕一圈，加粗到 3.0 让柱子更醒目、
         *  柱间黑色间隔收得更小（太密会糊成实环，48 档仍有余裕）；横屏 308dp 下比例协调。 */
        private const val BAR_W_DP = 3.0f

        /** 柱峰保下落系数：能量回落时顶粒每次 ×0.94，形成"峰顶慢坠拖尾"；峰值上升直接跟随 */
        private const val PEAK_RELEASE = 0.94f

        /** 停播后频谱收起的速率（活动度每秒衰减量）：~1.3/s ⇒ 停播后约 0.8s 缓慢收回到封面边缘 */
        private const val HIDE_RATE = 1.3f

        /** 基准柱长（dp）：能量为 0 的频段也伸到这个底座，保证整圈都长柱、处处可见。
         *  底座之上的峰柱再按能量/峰保拉高 → 波峰波谷距离被这个底座+峰顶一起拉开。 */
        private const val BASE_LEN_DP = 7f

        /** 真实音频能量叠加到流光基底上的权重：**真实占一部分（0.40）**，流光基底主导整圈均衡起伏；
         *  真实只做差异细节，不再"中音区那一侧独舞"。曾用 0.85 让真实频段独占峰谷，弱区仍显死寂。 */
        private const val FAKE_AUDIO_WEIGHT = 0.40f

        /** 流光基底的"静止占比"与"流动幅度"：基底 = baseShape × (FLOW_BASE + FLOW_AMP·flow)。
         *  flow 是绕环行进的 S 瓣正弦（SWIRL_CYCLES 瓣 × swirlPhase 流动）——让**每个角度**都明显起伏，
         *  高/低音等弱频段也不再死寂，整圈均衡呼吸（解决"一侧隆起、另一侧平"的失衡）。 */
        private const val FLOW_BASE = 0.30f
        private const val FLOW_AMP = 0.55f

        /** 波浪条采样点数：Catmull-Rom 把 [BANDS*2] 个控制点细分成的连续曲线点数 */
        private const val WAVE_SAMPLES = 160

        /** 波浪条外层柔光描边宽（dp），描在柱顶形成"霓虹光带" */
        private const val WAVE_GLOW_WIDTH_DP = 5.0f

        /** 波浪条内层亮线描边宽（dp），波条的"芯" */
        private const val WAVE_WIDTH_DP = 1.6f

        /** 波浪条相对柱顶的外扩偏移（dp）：让曲线浮在柱顶之上、与柱形错开一档，更易感知到"第二条带" */
        private const val WAVE_OFFSET = 2.2f

        /** 波浪条外层柔光的 alpha */
        private const val WAVE_GLOW_ALPHA = 0x40

        /** 波浪条内层亮线的 alpha */
        private const val WAVE_ALPHA = 0xE0

        /** 永动漂移的正弦幅度（相对柱能量项）。0.55 时漂移像素 = 0.55·amp·ringBand ≈ 10~30px，
         *  让能量平稳的柱子也产生肉眼可感知的"波浪掠过整圈"的繁复动态；幅度再高会盖过真实音频峰。 */
        private const val SWIRL_AMP = 0.55f

        /** 永动漂移的前进速度（rad/s。约 4.5s 走完一轮错相，缓而连绵、不抢戏） */
        private const val SWIRL_SPEED = 1.4f

        /** 流光绕环的波瓣数（5 瓣绕环行进：繁复、不似锯齿、整圈处处有峰谷） */
        private const val SWIRL_CYCLES = 5f

        /** 流光正弦锐化指数：>1 把平滑正弦压成"窄峰宽谷"——波峰更尖、波谷更深，峰谷更分明。 */
        private const val SWIRL_SHARP = 1.4f

        /** 柱形归一形状的对比指数：>1 拉开"峰顶/谷底"差距，把"整圈等高"压成肉眼可辨的尖峰深谷。 */
        private const val SHAPE_CONTRAST = 1.5f

        /** 停播收回时的"等化目标"形状值：activity→0 时所有柱收敛到此值 → 先收成一条平环再缩回封面。 */
        private const val SHAPE_FLAT = 0.5f

        /** 判定"仍在播放"的 PCM 归一 RMS 阈值：低于此值视为静音/暂停，不再顶满 activity，
         *  交给 onDraw 按 HIDE_RATE 平滑收回（修复暂停后频谱赖在短柱环不收起的"部分包裹"）。 */
        private const val SILENCE_RMS = 0.003f

        private const val TWOPI = 2.0f * PI.toFloat()

        /** 封面随低频呼吸的幅度系数（1.00→1+BREATHE_SCALE，文档上限 1.05x） */
        private const val BREATHE_SCALE = 0.03f

        /** 低频带数（Mel 频段最靠前 ≈ 60Hz~数百 Hz，驱动封面呼吸的"重量"） */
        private const val LOW_BANDS = 6

        /** 封面圆半径 / 外圈半径。共享元素补间用它换算出「封面圆」的精确矩形（见 [coverCircleBounds]）。 */
        private const val COVER_R_RATIO = 0.50f

        /** 环境光晕基础 alpha（静默也保留的一缕微光，"环永远活着"；响度在此基础上追加） */
        private const val AURA_BASE_ALPHA = 26

        /** 环境光晕随响度追加的 alpha（0..1 loud 映射到 0..AURA_GAIN） */
        private const val AURA_GAIN = 50

        /** 对比强化指数：对归一后的频段能量做 pow 压缩。>1 拉开强/弱差距；但过大（曾用 1.8）会把
         *  强频段孤立放大 + 峰保顶满幅，抖出"派大星"式孤立尖刺——既不真也不好看。
         *  1.25 保留可见峰谷、又让频谱平滑流动，贴近真实频谱形态。 */
        private const val CONTRAST_POW = 1.25f

        private fun withAlpha(color: Int, alpha: Int): Int =
            (color and 0x00FFFFFF) or ((alpha and 0xFF) shl 24)

        /**
         * 生成人造基底（长度 [bands]）：**极平滑、低幅**的底噪垫底。
         * 用低频波长（2/3/5）叠加 + 幅度压到 [0.30, 0.55] —— 只负责"弱频段不塌平、有可见柱"，
         * 峰谷主形完全交给真实音频（[FAKE_AUDIO_WEIGHT] 高占比），绝不抖出规整尖刺（派大星观感）。
         *
         * 纯数学、不触 Android 类，可 JVM 单测：断言值域收窄 + 多处低洼但不夸张。
         */
        fun buildBaseShape(bands: Int): FloatArray {
            val out = FloatArray(bands)
            for (i in 0 until bands) {
                val a = (i.toFloat() / bands) * TWOPI
                val s = 0.45f * sin(2f * a + 0.4f) +
                    0.35f * sin(3f * a + 1.3f) +
                    0.20f * sin(5f * a + 2.1f)
                out[i] = 0.30f + 0.25f * (s + 1f) * 0.5f
            }
            return out
        }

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
                // v ∈ [0,1] 已含一次 sqrt 压缩。再做对比强化（pow>1）：
                //  弱频段进一步压成明显低谷、强段保持高耸 → 环上才看得到"峰顶/谷底"。
                // 刻意**不加软底**——BAND_FLOOR 会把所有柱拉向同一水平、抹掉波峰波谷，
                // 正是"等高多彩跑马灯"的病根。静音段真实归零 = 柱缩回封面、环有真实张合。
                out[b] = v.pow(CONTRAST_POW).coerceIn(0f, 1f)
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
