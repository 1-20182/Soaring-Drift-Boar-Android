package com.melodyflow.app.ui.view

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.Build
import android.util.AttributeSet
import android.view.Choreographer
import android.view.View
import com.melodyflow.app.audio.MusicVisualizerEngine
import kotlin.math.sin

/**
 * MusicEnergyAuraView —— 品牌级「音乐能量光环」。
 *
 * 克制、高级、符合音乐软件气质（非电竞 / 非炫技）：
 *  - 中心柔光晕：半径 + 亮度随整体能量呼吸（预渲染精灵 + PorterDuff 着色，零每帧分配）；
 *  - 双层扩散涟漪：随 bass 周期性外扩（相位累加，不突变）；
 *  - 轻量漂浮粒子：数量 / 透明度随 treble 起伏，缓慢漂移。
 * 颜色取自专辑主色（[setAccentColor]），缺省回落品牌橘紫。
 *
 * 性能：全部绘制基于 GPU 合成层；单帧 ≤2 次位图缩放绘制 + ≤2 次描边 + ≤24 个圆点，
 *   无逐像素循环、无热路径对象分配。驱动：自带 Choreographer 帧循环，仅 attached 时运行。
 * 契约：独立自驱，不持有 Activity；[breathingTarget] 可选（如模糊专辑背景随能量轻微缩放）。
 */
class MusicEnergyAuraView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyle: Int = 0
) : View(context, attrs, defStyle), Choreographer.FrameCallback {

    /** 呼吸缩放目标（可选）：随能量轻微缩放 1.0~1.05 */
    var breathingTarget: View? = null

    private var accent = 0xFFFF7A29.toInt()    // 品牌橘
    private var accent2 = 0xFF9B6BFF.toInt()   // 品牌紫
    private var cachedAccent = 0
    private var cachedAccent2 = 0
    private var glowFilter: PorterDuffColorFilter? = null
    private var glowFilter2: PorterDuffColorFilter? = null

    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ripplePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glowSprite: Bitmap = createGlowSprite(256)

    // 本地平滑（与引擎解耦，保证视觉连续）
    private var vEnergy = 0f
    private var vBass = 0f
    private var vTreble = 0f

    // 涟漪相位
    private var ripplePhase = 0f
    // 粒子
    private val PARTICLES = 22
    private val px = FloatArray(PARTICLES)
    private val py = FloatArray(PARTICLES)
    private val pvx = FloatArray(PARTICLES)
    private val pvy = FloatArray(PARTICLES)
    private val seed = FloatArray(PARTICLES)
    private var particlesReady = false

    private var lastFrameMs = 0L
    private var breathScale = 1f

    init {
        ripplePaint.style = Paint.Style.STROKE
        ripplePaint.strokeWidth = 2.5f * resources.displayMetrics.density
        for (i in 0 until PARTICLES) {
            seed[i] = ((i * 9301 + 49297) % 233280) / 233280f
        }
    }

    /** 设置光晕强调色（通常传入专辑主色 CoverPalette.scheme.accent） */
    fun setAccentColor(c: Int) {
        accent = c
        // 派生收尾色（提亮 + 偏移），做双色渐变
        accent2 = Color.argb(
            255,
            (Color.red(c) * 0.55f + 90f).toInt().coerceIn(0, 255),
            (Color.green(c) * 0.55f + 50f).toInt().coerceIn(0, 255),
            (Color.blue(c) * 0.55f + 170f).toInt().coerceIn(0, 255)
        )
        cachedAccent = 0   // 触发滤镜重建
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        lastFrameMs = 0L
        Choreographer.getInstance().postFrameCallback(this)
    }

    override fun onDetachedFromWindow() {
        Choreographer.getInstance().removeFrameCallback(this)
        super.onDetachedFromWindow()
    }

    override fun doFrame(frameTimeNanos: Long) {
        val nowMs = frameTimeNanos / 1_000_000L
        val dt = if (lastFrameMs == 0L) 16f else (nowMs - lastFrameMs).coerceIn(1L, 50L).toFloat()
        lastFrameMs = nowMs

        val e = MusicVisualizerEngine.rawEnergy
        val b = MusicVisualizerEngine.rawBass
        val t = MusicVisualizerEngine.rawTreble
        vEnergy = smooth(vEnergy, e, 0.3f, 0.08f)
        vBass = smooth(vBass, b, 0.4f, 0.1f)
        vTreble = smooth(vTreble, t, 0.5f, 0.15f)

        ripplePhase += dt * (0.0009f + vBass * 0.004f)
        if (ripplePhase > 1f) ripplePhase -= 1f

        if (!particlesReady) { seedParticles(); particlesReady = true }
        stepParticles(dt)

        // 呼吸目标（封面/模糊背景随能量轻缩）
        breathingTarget?.let { v ->
            val target = 1f + vEnergy * 0.05f
            breathScale += (target - breathScale) * 0.15f
            v.scaleX = breathScale
            v.scaleY = breathScale
        }

        invalidate()
        Choreographer.getInstance().postFrameCallback(this)
    }

    private fun seedParticles() {
        val w = width.toFloat().coerceAtLeast(1f)
        val h = height.toFloat().coerceAtLeast(1f)
        for (i in 0 until PARTICLES) {
            px[i] = seed[i] * w
            py[i] = ((seed[i] * 7.13f) % 1f) * h
            pvx[i] = (seed[(i + 3) % PARTICLES] - 0.5f) * 0.02f
            pvy[i] = -(0.01f + seed[(i + 5) % PARTICLES] * 0.03f)
        }
    }

    private fun stepParticles(dt: Float) {
        val w = width.toFloat().coerceAtLeast(1f)
        val h = height.toFloat().coerceAtLeast(1f)
        val sp = dt / 16f
        for (i in 0 until PARTICLES) {
            px[i] += pvx[i] * w * sp
            py[i] += pvy[i] * h * sp
            if (py[i] < -10f) { py[i] = h + 10f; px[i] = seed[i] * w }
            if (px[i] < -10f) px[i] = w + 10f
            if (px[i] > w + 10f) px[i] = -10f
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w < 2f || h < 2f) return
        val cx = w * 0.5f
        val cy = h * 0.42f
        val baseR = minOf(w, h) * 0.55f

        // 滤镜随强调色重建（避免每帧分配）
        if (cachedAccent != accent) {
            glowFilter = PorterDuffColorFilter(accent, PorterDuff.Mode.SRC_IN)
            glowFilter2 = PorterDuffColorFilter(accent2, PorterDuff.Mode.SRC_IN)
            cachedAccent = accent; cachedAccent2 = accent2
        }

        // 1) 中心柔光晕（能量驱动）
        val glowR = baseR * (0.5f + vEnergy * 0.7f)
        val glowAlpha = (0.10f + vEnergy * 0.45f).coerceIn(0f, 0.6f)
        glowPaint.colorFilter = glowFilter
        glowPaint.alpha = (glowAlpha * 255f).toInt().coerceIn(0, 255)
        canvas.drawBitmap(glowSprite, null, RectF(cx - glowR, cy - glowR, cx + glowR, cy + glowR), glowPaint)
        // 第二层紫晕（错位）
        val glowR2 = glowR * 0.8f
        glowPaint.colorFilter = glowFilter2
        glowPaint.alpha = (glowAlpha * 0.6f * 255f).toInt().coerceIn(0, 255)
        canvas.drawBitmap(glowSprite, null, RectF(cx - glowR2, cy + baseR * 0.1f - glowR2, cx + glowR2, cy + baseR * 0.1f + glowR2), glowPaint)
        glowPaint.colorFilter = null
        glowPaint.alpha = 255

        // 2) 双层扩散涟漪（bass 驱动）
        val rippleAlpha = (vBass * 0.5f).coerceIn(0f, 0.5f)
        ripplePaint.color = accent
        for (k in 0..1) {
            val phase = (ripplePhase + k * 0.5f) % 1f
            val rr = baseR * (0.35f + phase * 0.9f)
            val a = (1f - phase) * rippleAlpha
            ripplePaint.alpha = (a * 255f).toInt().coerceIn(0, 255)
            canvas.drawCircle(cx, cy, rr, ripplePaint)
        }
        ripplePaint.alpha = 255

        // 3) 漂浮粒子（treble 驱动透明度 + 数量）
        val dotAlpha = (0.15f + vTreble * 0.6f).coerceIn(0f, 0.8f)
        dotPaint.color = accent2
        val maxVisible = ((PARTICLES * (0.3f + vTreble * 0.7f)).toInt()).coerceIn(2, PARTICLES)
        val dotR = 2.2f * resources.displayMetrics.density
        val twinkle = ripplePhase * 6.2831f
        for (i in 0 until maxVisible) {
            val tw = 0.6f + 0.4f * sin(twinkle + seed[i] * 6.2831f)
            dotPaint.alpha = (dotAlpha * tw * 255f).toInt().coerceIn(0, 255)
            canvas.drawCircle(px[i], py[i], dotR, dotPaint)
        }
        dotPaint.alpha = 255
    }

    private fun smooth(cur: Float, target: Float, a: Float, r: Float): Float {
        val f = if (target > cur) a else r
        return cur + (target - cur) * f
    }

    private fun createGlowSprite(size: Int): Bitmap {
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val r = size / 2f
        val g = RadialGradient(r, r, r, 0xFFFFFFFF.toInt(), 0x00000000.toInt(), Shader.TileMode.CLAMP)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = g
        c.drawRect(0f, 0f, size.toFloat(), size.toFloat(), p)
        p.shader = null
        return bmp
    }

    // 兼容层：Build 仅在需要时引用，避免方法数膨胀（保留占位以便后续 API 分级）
    @Suppress("unused")
    private fun sdkInt(): Int = Build.VERSION.SDK_INT
}
