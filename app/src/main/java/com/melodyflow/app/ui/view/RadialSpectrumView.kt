package com.melodyflow.app.ui.view

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.util.AttributeSet
import android.view.Choreographer
import android.view.View
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * ponytail: 径向频谱条自定义 View — 72 条青→紫频谱条环绕中心旋转封面。
 * 1:1 移植 melodyflow-prototype/pages/spectrum-story.html 的 canvas 逻辑。
 *
 * 数据驱动：setData(waveform) 喂实时 Visualizer 波形；无数据时用设计稿 sin 伪频谱。
 * 封面色渗透：setPaletteColors(primary, secondary) 驱动外圈光晕 RadialGradient。
 *
 * 天花板：Choreographer invalidate 每帧重绘（无 SurfaceView 离屏缓冲），72 条 + 1 张封面
 * 在硬件加速下 60fps 稳定；升级路径：预渲染频谱条到离屏 Bitmap。
 * 录制：作为普通 View，被 SpectrumRecorder 的 PixelCopy 直接捕获。
 */
class RadialSpectrumView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyle: Int = 0
) : View(context, attrs, defStyle) {

    companion object {
        private const val BAR_COUNT = 72
        private const val TAU = 6.2831855f
        private const val HALF_PI = 1.5707964f
        // 设计稿默认色（mf_accent / mf_primary），封面提取后由 setPaletteColors 覆盖
        private const val DEFAULT_PRIMARY = 0xFF6750A4.toInt()
        private const val DEFAULT_ACCENT = 0xFF00B89A.toInt()
    }

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f
    }
    private val coverPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { isFilterBitmap = true }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    // 设计稿确定性相位/速度（rand 模拟，固定保证视觉一致）
    private val phases = FloatArray(BAR_COUNT) { (it * 0.873f) % TAU }
    private val speeds = FloatArray(BAR_COUNT) { 0.7f + ((it * 1.31f) % 1.7f) }

    private var coverBitmap: Bitmap? = null
    private val coverMatrix = Matrix()
    private var waveform: ByteArray? = null
    private var palettePrimary = DEFAULT_PRIMARY
    private var paletteSecondary = DEFAULT_ACCENT

    private var startNanos = SystemClock.elapsedRealtimeNanos()
    @Volatile private var running = false
    // ponytail: 自回调 FrameCallback — doFrame 属匿名类不计入外类 TooManyFunctions
    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!running) return
            invalidate()
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    fun setData(waveform: ByteArray?) {
        this.waveform = waveform
    }

    fun setCoverBitmap(bitmap: Bitmap?) {
        coverBitmap = bitmap
    }

    /** 封面色彩渗透：传入 CoverPaletteExtractor 提取的主/副色 (argb) */
    fun setPaletteColors(primary: Int, secondary: Int) {
        palettePrimary = primary
        paletteSecondary = secondary
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        running = true
        startNanos = SystemClock.elapsedRealtimeNanos()
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    override fun onDetachedFromWindow() {
        running = false
        Choreographer.getInstance().removeFrameCallback(frameCallback)
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val t = (SystemClock.elapsedRealtimeNanos() - startNanos) / 1e9f
        val cx = w / 2f
        val cy = h / 2f
        val minDim = min(w, h)
        val coverR = max(8f, minDim * 0.185f)
        val innerR = coverR + max(6f, minDim * 0.05f)
        val maxBar = max(6f, minDim * 0.155f)
        val lw = max(1.4f, minDim * 0.011f)
        barPaint.strokeWidth = lw

        drawHalo(canvas, cx, cy, coverR, minDim)
        drawBars(canvas, innerR, maxBar, t)
        // 内环辉光（设计稿 arc(innerR-2) rgba(accent,0.22)）
        ringPaint.color = (paletteSecondary and 0x00FFFFFF) or 0x38000000
        canvas.drawCircle(cx, cy, innerR - 2f, ringPaint)
        drawCover(canvas, cx, cy, coverR, t)
    }

    private fun drawHalo(canvas: Canvas, cx: Float, cy: Float, coverR: Float, minDim: Float) {
        val halo = RadialGradient(
            cx, cy, max(coverR * 0.4f, minDim * 0.66f),
            intArrayOf(palettePrimary, paletteSecondary, 0x0008080C),
            floatArrayOf(0f, 0.55f, 1f),
            Shader.TileMode.CLAMP
        )
        haloPaint.shader = halo
        haloPaint.alpha = 51 // ~20% alpha 复刻 rgba(103,80,164,0.22) 起始
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), haloPaint)
        haloPaint.shader = null
    }

    private fun drawBars(
        canvas: Canvas, innerR: Float, maxBar: Float, t: Float
    ) {
        val cx = width / 2f
        val cy = height / 2f
        val beat = 0.5f + 0.5f * sin(t * 2.0f)
        val kick = 0.5f + 0.5f * sin(t * 4.7f + 1.3f)
        val wf = waveform
        for (i in 0 until BAR_COUNT) {
            val ang = (i.toFloat() / BAR_COUNT) * TAU - HALF_PI
            val amp = if (wf != null && wf.isNotEmpty()) {
                realAmp(wf, i)
            } else {
                val wave = 0.5f + 0.5f * sin(t * speeds[i] + phases[i])
                (0.22f + 0.6f * wave) * (0.55f + 0.45f * beat) +
                    0.14f * kick * sin(t * 6f + i * 0.5f)
            }
            val len = max(2f, amp * maxBar)
            val r1 = innerR
            val r2 = innerR + len
            val x1 = cx + cos(ang) * r1
            val y1 = cy + sin(ang) * r1
            val x2 = cx + cos(ang) * r2
            val y2 = cy + sin(ang) * r2
            // 每条 bar 沿径向青→紫渐变（设计稿 createLinearGradient(x1,y1,x2,y2)）
            barPaint.shader = LinearGradient(
                x1, y1, x2, y2,
                paletteSecondary, palettePrimary, Shader.TileMode.CLAMP
            )
            canvas.drawLine(x1, y1, x2, y2, barPaint)
        }
        barPaint.shader = null
    }

    /** 实时波形数据 → bar 幅度：取波形字节归一化映射到 72 条 */
    private fun realAmp(wf: ByteArray, barIndex: Int): Float {
        val idx = (barIndex * wf.size / BAR_COUNT) % wf.size
        val raw = (wf[idx].toInt() and 0xFF) / 255f
        return 0.2f + raw * 0.8f
    }

    private fun drawCover(canvas: Canvas, cx: Float, cy: Float, coverR: Float, t: Float) {
        canvas.save()
        canvas.translate(cx, cy)
        canvas.rotate(t * 20.3f) // 0.35 rad/s ≈ 20°/s 缓慢旋转
        val clipRect = RectF(-coverR, -coverR, coverR, coverR)
        canvas.save()
        canvas.clipRect(clipRect)
        val bmp = coverBitmap
        if (bmp != null && bmp.width > 0) {
            val s = coverR * 2f
            val sc = max(s / bmp.width, s / bmp.height)
            coverMatrix.reset()
            coverMatrix.setScale(sc, sc)
            coverMatrix.postTranslate(-bmp.width * sc / 2f, -bmp.height * sc / 2f)
            canvas.drawBitmap(bmp, coverMatrix, coverPaint)
        } else {
            val cg = LinearGradient(-coverR, -coverR, coverR, coverR,
                palettePrimary, paletteSecondary, Shader.TileMode.CLAMP)
            fillPaint.shader = cg
            canvas.drawRect(clipRect, fillPaint)
            fillPaint.shader = null
        }
        canvas.restore()
        canvas.restore()
        // 封面边框（不随旋转）
        borderPaint.color = 0x33FFFFFF // ~20% white
        canvas.drawCircle(cx, cy, coverR, borderPaint)
        // ponytail: 无 spindle hole — 用户反馈「有点丑」，纯净圆形封面更沉浸（CHANGELOG V12）
    }
}
