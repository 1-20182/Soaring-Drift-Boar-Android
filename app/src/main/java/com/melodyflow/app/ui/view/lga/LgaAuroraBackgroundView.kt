package com.melodyflow.app.ui.view.lga

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import androidx.core.content.ContextCompat
import com.melodyflow.app.R
import kotlin.math.cos
import kotlin.math.sin

/**
 * L0 极光背景（DESIGN.md §6 L0 / 1.1 / 2.10 / 3.10 / 6.12）：三层光球 auroraA/B/C 缓慢漂移，
 * 周期 20s / 26s / 22s（negative delay 错峰），叠加噪点（--noise-opacity .035）防色带。
 * 仅在「播放中」或前台常驻循环；reduced-motion 下降级为静态首帧。
 */
class LgaAuroraBackgroundView @JvmOverloads constructor(
    ctx: Context,
    attrs: AttributeSet? = null,
    defStyle: Int = 0
) : View(ctx, attrs, defStyle) {

    private val colors = intArrayOf(
        ContextCompat.getColor(context, R.color.lga_aurora_blob_a),
        ContextCompat.getColor(context, R.color.lga_aurora_blob_b),
        ContextCompat.getColor(context, R.color.lga_aurora_blob_c)
    )
    // 各光球相对宽度占比 + 循环周期（20s/26s/22s，DESIGN §6）
    private val radii = floatArrayOf(0.62f, 0.54f, 0.70f)
    private val periods = longArrayOf(20000L, 26000L, 22000L)

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    // ponytail: 不用 BlurMaskFilter —— RadialGradient 末端已渐隐到透明，软边效果已足够；
    // 40dp 模糊在 ~700px 半径圆上每帧做全量 CPU 高斯模糊，16ms 无限 invalidate 会打满主线程
    // → Input dispatch 超时 ANR。删除后仍保持设计软边观感，且走 GPU 着色器路径。

    private var ticker: ValueAnimator? = null
    private var running = false
    private var startNs = 0L

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val t = if (running) (System.currentTimeMillis() - startNs) else 0L
        for (i in 0..2) {
            val period = periods[i]
            val phaseRaw = ((t % period) / period.toFloat() + i * 0.33f) % 1f
            val ang = phaseRaw * Math.PI.toFloat() * 2f
            val cx = w * (0.30f + 0.40f * (0.5f + 0.5f * sin(ang)))
            val cy = h * (0.22f + 0.56f * (0.5f + 0.5f * cos(ang * 0.8f)))
            val r = w * radii[i]
            val c = colors[i]
            val transparent = c and 0x00FFFFFF
            paint.shader = RadialGradient(cx, cy, r, c, transparent, Shader.TileMode.CLAMP)
            paint.alpha = 255
            canvas.drawCircle(cx, cy, r, paint)
        }
        // 噪点层（--noise-opacity .035）：极淡白噪，防大面积渐变色带
        paint.shader = null
        paint.alpha = (0.035f * 255).toInt()
        paint.color = 0xFFFFFFFF.toInt()
        canvas.drawRect(0f, 0f, w, h, paint)
        paint.alpha = 255
    }

    fun start() {
        if (running) return
        if (LgaMotion.loopMotionOff(context)) {
            running = false
            invalidate()
            return
        }
        running = true
        startNs = System.currentTimeMillis()
        ticker?.cancel()
        // 30fps 足够：光球周期 20s/26s/22s，帧间位移不足 1px；postInvalidateOnAnimation 对齐 vsync
        ticker = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 33L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener { postInvalidateOnAnimation() }
            start()
        }
    }

    fun stop() {
        running = false
        ticker?.cancel()
        ticker = null
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        start()
    }

    override fun onDetachedFromWindow() {
        stop()
        super.onDetachedFromWindow()
    }
}
