package com.melodyflow.app.ui.view

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 圆形音频可视化器（spec P1 #4「Circular Audio Visualizer V1」）。
 *
 * 中心画封面位图（裁圆 + 立体光影：左上亮 / 右下柔影），外圈 [BARS] 根径向扩散条
 * 随 PCM 频段能量伸缩外扩（根→尾品牌紫渐变，尾端透明裁出"扩散消散"感）。
 * 数据经 `PlayerActivity.bindAudioFeeds()` 从 [com.melodyflow.app.audio.PcmSource]
 * 单订阅者总线（已节流 33ms ≈30fps）调 [feedPcmData] 喂入。
 *
 * 性能纪律（spec：Lightweight / Minimal / Avoid GPU-intensive rendering）：
 *  - **onDraw 零分配**：Paint / Path / Matrix / 封面影 shader 全部预建复用；
 *    谱条渐变用「单位模板 shader + `setLocalMatrix`」做径向映射，不再每根条 `new LinearGradient`
 *    —— 旧实现最多 41 个渐变 + 1 Path + 1 Paint / 帧，60fps 下 ≈2580 对象/秒，纯 GC 压力。
 *  - **静止不重绘**：16ms 自驱帧循环仅在「尚有能量条」时 `invalidate()`；由动转静的那一帧
 *    补画一次定稿画面，此后循环空转、零绘制。循环本身保留（不 pause/cancel）是为规避
 *    MIUI 自绘失活，与 PcmWaveformView 同款手法。
 *
 * 频段计算抽为纯函数 [computeBands]，JVM 单测覆盖见 CoverRingBandsTest。
 */
class CoverRingView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val BARS = 40
    private val displayMag = FloatArray(BARS)

    // 攻/放平滑：起音快（跟随音乐起伏）衰减慢（余韵），避免跳动。
    private val attack = 0.42f
    private val release = 0.055f

    private var coverBmp: Bitmap? = null
    private var accent = 0xFF6C4AB6.toInt()

    /** 上一帧是否还有可见能量条：用于「由动转静」时补画一帧定稿画面，之后停止重绘 */
    private var barsWereLive = false

    private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 16L
        repeatCount = ValueAnimator.INFINITE
        addUpdateListener {
            // 全静止时不再 invalidate：屏幕保留上一帧内容，省下一次全量重绘（含封面位图 + clipPath）。
            val live = hasLiveBars()
            if (live || barsWereLive) invalidate()
            barsWereLive = live
        }
    }

    // ---- 绘制件全部预建复用（保证 onDraw 零分配）----
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val hlPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = 0x59FFFFFF
    }
    private val coverPath = Path()
    private val coverRect = RectF()
    private val barMatrix = Matrix()

    private val shadowColors = intArrayOf(0x00000000, 0x00000000, 0x3D000000)
    private val shadowStops = floatArrayOf(0f, 0.55f, 1f)

    /** 封面右下柔影（缓存：仅在 View 尺寸变化时重建） */
    private var shadowShader: RadialGradient? = null
    private var shadowKeyW = -1
    private var shadowKeyH = -1

    /** 谱条渐变模板（单位坐标 0→1；缓存：仅在 [accent] 变化时作废重建） */
    private var barShader: LinearGradient? = null

    fun setCoverBitmap(bmp: Bitmap?) {
        coverBmp = bmp
        invalidate()
    }

    fun setAccent(color: Int) {
        if (color != Color.TRANSPARENT) {
            accent = color
            barShader = null   // 模板色随 accent 变，作废缓存
        }
        invalidate()
    }

    fun feedPcmData(data: ShortArray) {
        val bands = computeBands(data, BARS)
        for (b in 0 until BARS) {
            val target = min(1f, bands[b])
            val s = if (target > displayMag[b]) attack else release
            displayMag[b] = displayMag[b] + (target - displayMag[b]) * s
            if (displayMag[b] < 0.002f) displayMag[b] = 0f
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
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
        val outerR = min(width, height) / 2f - dp(6f)
        val coverR = outerR * 0.60f
        val ringR = outerR - coverR

        // 立体感：封面底部(右下)柔影 + 顶部(左上)高光，模拟顶光源下的隆起盘面。
        paint.shader = ensureShadowShader(cx, cy, coverR)
        paint.alpha = 255
        paint.style = Paint.Style.FILL
        canvas.drawCircle(cx + dp(4f), cy + dp(7f), coverR + dp(8f), paint)
        paint.shader = null

        // 封面位图（裁圆）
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

        // 顶光（签名）：左上角一道柔和高光月牙，右下轻暗，塑造球面隆起。
        hlPaint.strokeWidth = dp(4f)
        canvas.drawArc(
            cx - coverR * 0.94f, cy - coverR * 0.94f, cx + coverR * 0.94f, cy + coverR * 0.94f,
            -38f, 96f, false, hlPaint
        )

        // 外圈扩散环：根向量从封面边缘向外辐射，随频段能量伸缩。
        val baseIn = coverR * 1.05f
        // 基准细环：静音/低振幅时也保留一圈清晰品牌紫，让"外圈扩散环"形态恒在（音乐时由条带叠加外扩）
        paint.shader = null
        paint.alpha = 255
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp(2.0f)
        paint.strokeCap = Paint.Cap.ROUND
        paint.color = accent and 0x00FFFFFF or 0x59000000
        canvas.drawCircle(cx, cy, baseIn, paint)
        for (b in 0 until BARS) {
            val mag = displayMag[b]
            if (mag <= 0.003f) continue
            val ang = (-PI / 2 + b * 2 * PI / BARS).toFloat()
            val outer = baseIn + ringR * mag
            drawRingBar(canvas, cx, cy, ang, baseIn, outer, mag)
        }
        // 复位：避免污染下一帧的柔影/位图绘制
        paint.shader = null
        paint.alpha = 255
    }

    private fun drawRingBar(
        canvas: android.graphics.Canvas, cx: Float, cy: Float,
        ang: Float, inner: Float, outer: Float, mag: Float
    ) {
        val dx = cos(ang.toDouble()).toFloat()
        val dy = sin(ang.toDouble()).toFloat()
        val w = dp(2.6f) + mag * dp(2.4f)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = w
        paint.strokeCap = Paint.Cap.ROUND
        val fade = mag.coerceIn(0.15f, 1f)
        // 根→尾品牌紫渐变，尾端透明裁出"扩散消散"感。
        // 用「单位模板 shader（0→1）+ localMatrix」把渐变映射到 根→尾 的径向线段：
        //   世界点 = T(cx,cy) · R(ang) · T(inner,0) · S(len,1) · 单位点 → 每帧零分配。
        val shader = ensureBarShader()
        barMatrix.setTranslate(cx, cy)
        barMatrix.preRotate(ang * 180f / PI.toFloat())
        barMatrix.preTranslate(inner, 0f)
        barMatrix.preScale(outer - inner, 1f)
        shader.setLocalMatrix(barMatrix)
        paint.shader = shader
        // 起点不透明度 = 0xB0 * fade：模板本身"不透明→透明"，整体由 paint.alpha 统一缩放。
        paint.alpha = (0xB0 * fade).toInt().coerceIn(0, 255)
        canvas.drawLine(inner * dx + cx, inner * dy + cy, outer * dx + cx, outer * dy + cy, paint)
    }

    /** 单位坐标 0→1 的谱条渐变模板：不透明品牌紫 → 全透明（方向与长度由 localMatrix 施加） */
    private fun ensureBarShader(): LinearGradient {
        barShader?.let { return it }
        val g = LinearGradient(
            0f, 0f, 1f, 0f,
            (accent and 0x00FFFFFF) or (0xFF shl 24),
            accent and 0x00FFFFFF,
            Shader.TileMode.CLAMP
        )
        barShader = g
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

        /**
         * 将 PCM(short, 44.1k) 按对数(Mel 近似)频段归并为 bands 个能量。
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
    }
}
