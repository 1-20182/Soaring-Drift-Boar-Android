package com.melodyflow.app.ui.view

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import kotlin.math.abs
import kotlin.math.sin

/**
 * ponytail: V19 粒子进度条 — 替代 V14 的环形进度（环形不显眼）。
 *
 * 设计：
 * - 底部独立线性进度条，渐变填充（青→紫，封面双色）
 * - 末端发光圆点脉冲动画（isPlaying 时呼吸）
 * - ponytail: 光晕用多层 drawCircle（不同 alpha/半径）替代 setShadowLayer，避免 GPU 离屏渲染
 *
 * 天花板：
 * - ponytail: display-only 无 tap-to-seek — 升级路径：onTouchEvent 命中 → seekTo
 * - ponytail: 脉冲动画 30fps 节流（避免 60fps 持续重绘拖累主线程）
 */
class ParticleProgressView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyle: Int = 0
) : View(context, attrs, defStyle) {

    @Volatile private var progressRatio: Float = 0f
    @Volatile private var isPlaying: Boolean = false
    @Volatile private var primaryColor: Int = DEFAULT_PRIMARY
    @Volatile private var secondaryColor: Int = DEFAULT_SECONDARY
    @Volatile private var beatLevel: Float = 0f
    // ponytail: 杜比/空间音频可视化联动——开启时末端光晕变为4层扩散环，体现"声波空间环绕"感
    @Volatile private var spatialMode: Boolean = false

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private var fillGradient: LinearGradient? = null
    private var viewWidth: Int = 0
    // ponytail: 脉冲动画 30fps 节流——避免 60fps 持续 invalidate 拖累主线程
    private var lastPulseDrawNanos: Long = 0L

    fun setProgress(ratio: Float) {
        progressRatio = ratio.coerceIn(0f, 1f)
        invalidate()
    }

    fun setPlaying(playing: Boolean) {
        isPlaying = playing
        invalidate()
    }

    /** 杜比/空间音频联动——开启后末端光晕扩散为多层声波环 */
    fun setSpatialMode(enabled: Boolean) {
        if (spatialMode != enabled) {
            spatialMode = enabled
            invalidate()
        }
    }

    fun setGradient(primary: Int, secondary: Int) {
        primaryColor = primary
        secondaryColor = secondary
        fillGradient = null
        invalidate()
    }

    fun setBeatLevel(level: Float) {
        val prev = beatLevel
        beatLevel = level.coerceIn(0f, 1f)
        if (abs(beatLevel - prev) > 0.05f) invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        viewWidth = w
        fillGradient = null
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return

        val w = width.toFloat()
        val h = height.toFloat()
        val dp = resources.displayMetrics.density
        val barH = 4f * dp  // 4dp 进度条厚度
        val barTop = (h - barH) * 0.5f
        val barBottom = barTop + barH
        val radius = barH * 0.5f

        // 1. 轨道（半透明白）
        trackPaint.color = 0x1AFFFFFF
        trackPaint.shader = null
        drawRoundRect(canvas, 0f, barTop, w, barBottom, radius, trackPaint)

        // 2. 填充（渐变青→紫）— ponytail: 移除 setShadowLayer，避免大 roundRect 离屏渲染
        val fillW = w * progressRatio
        if (fillW > 1f) {
            if (fillGradient == null) {
                fillGradient = LinearGradient(
                    0f, 0f, w, 0f,
                    primaryColor, secondaryColor,
                    Shader.TileMode.CLAMP
                )
            }
            fillPaint.shader = fillGradient
            drawRoundRect(canvas, 0f, barTop, fillW, barBottom, radius, fillPaint)
            fillPaint.shader = null
        }

        // 3. 末端发光圆点 — 脉冲呼吸（isPlaying 时缩放 1.0↔1.3）
        // ponytail: 光晕用多层 drawCircle（不同 alpha/半径）替代 setShadowLayer，无离屏渲染
        if (progressRatio > 0.001f && fillW > 1f) {
            val now = SystemClock.elapsedRealtimeNanos() / 1e9
            val pulse = if (isPlaying) {
                1f + 0.3f * abs(sin(now * 4.5)).toFloat()
            } else {
                1f
            }
            val dotRadius = (6f * dp) * pulse
            val dotX = fillW
            val dotY = barTop + barH * 0.5f

            if (spatialMode) {
                // ponytail: 空间音频联动——4层扩散声波环（无 shadow，纯 stroke + alpha 渐变）
                for (i in 0..3) {
                    val phase = (now * 2.0 + i * 0.5) % 1.0
                    val ringR = dotRadius * (1.5f + i * 0.8f + phase.toFloat() * 0.5f)
                    val alpha = ((1.0 - phase) * (0.4 - i * 0.08)).coerceIn(0.0, 0.4).toFloat()
                    ringPaint.color = ((alpha * 255).toInt() shl 24) or (primaryColor and 0x00FFFFFF)
                    ringPaint.strokeWidth = 2f * dp
                    canvas.drawCircle(dotX, dotY, ringR, ringPaint)
                }
            }

            // 外层光晕（主色，大半径低 alpha）— 替代 setShadowLayer 的弥散光
            dotPaint.color = ((0x33) shl 24) or (primaryColor and 0x00FFFFFF)
            canvas.drawCircle(dotX, dotY, dotRadius * 1.8f, dotPaint)
            // 中层光晕（主色，中半径中 alpha）
            dotPaint.color = ((0x55) shl 24) or (primaryColor and 0x00FFFFFF)
            canvas.drawCircle(dotX, dotY, dotRadius * 1.2f, dotPaint)
            // 内层白心（高 alpha）
            dotPaint.color = ((0xFF) shl 24) or 0x00FFFFFF
            canvas.drawCircle(dotX, dotY, dotRadius * 0.6f, dotPaint)
        }

        // isPlaying 时持续重绘以驱动脉冲动画——30fps 节流
        if (isPlaying && progressRatio > 0.001f) {
            val nowNanos = SystemClock.elapsedRealtimeNanos()
            if (nowNanos - lastPulseDrawNanos >= 33_000_000L) {
                lastPulseDrawNanos = nowNanos
                invalidate()
            } else {
                postInvalidateDelayed(33L)
            }
        }
    }

    private fun drawRoundRect(
        canvas: Canvas, left: Float, top: Float, right: Float, bottom: Float,
        radius: Float, paint: Paint
    ) {
        val r = radius.coerceAtMost((bottom - top) * 0.5f).coerceAtLeast(0f)
        canvas.drawRoundRect(left, top, right, bottom, r, r, paint)
    }

    companion object {
        private const val DEFAULT_PRIMARY = 0xFF00F5D4.toInt()
        private const val DEFAULT_SECONDARY = 0xFFA78BFA.toInt()
    }
}
