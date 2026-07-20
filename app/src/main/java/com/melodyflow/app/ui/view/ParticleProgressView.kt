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
 * - box-shadow 双层光晕（青色 + 紫色）通过 setShadowLayer 实现
 *
 * 天花板：
 * - ponytail: display-only 无 tap-to-seek — 升级路径：onTouchEvent 命中 → seekTo
 * - ponytail: setShadowLayer 仅 1 次 drawCircle，perf 可接受（无大文本卡顿风险）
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

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private var fillGradient: LinearGradient? = null
    private var viewWidth: Int = 0

    init {
        setLayerType(LAYER_TYPE_HARDWARE, null)
    }

    fun setProgress(ratio: Float) {
        progressRatio = ratio.coerceIn(0f, 1f)
        invalidate()
    }

    fun setPlaying(playing: Boolean) {
        isPlaying = playing
        invalidate()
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
        val barH = 4f * resources.displayMetrics.density  // 4dp 进度条厚度
        val barTop = (h - barH) * 0.5f
        val barBottom = barTop + barH
        val radius = barH * 0.5f

        // 1. 轨道（半透明白）
        trackPaint.color = 0x1AFFFFFF
        trackPaint.shader = null
        trackPaint.setShadowLayer(0f, 0f, 0f, 0)
        drawRoundRect(canvas, 0f, barTop, w, barBottom, radius, trackPaint)

        // 2. 填充（渐变青→紫 + 双层光晕）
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
            fillPaint.setShadowLayer(12f * resources.displayMetrics.density, 0f, 0f, primaryColor)
            drawRoundRect(canvas, 0f, barTop, fillW, barBottom, radius, fillPaint)
            fillPaint.shader = null
            fillPaint.setShadowLayer(0f, 0f, 0f, 0)
        }

        // 3. 末端发光圆点 — 脉冲呼吸（isPlaying 时缩放 1.0↔1.3，光晕随之变化）
        if (progressRatio > 0.001f && fillW > 1f) {
            val now = SystemClock.elapsedRealtimeNanos() / 1e9
            val pulse = if (isPlaying) {
                1f + 0.3f * abs(sin(now * 4.5)).toFloat()
            } else {
                1f
            }
            val dotRadius = (6f * resources.displayMetrics.density) * pulse
            val dotX = fillW
            val dotY = barTop + barH * 0.5f

            // 外层光晕（主色，大半径低 alpha）
            dotPaint.color = ((0x55) shl 24) or (primaryColor and 0x00FFFFFF)
            dotPaint.setShadowLayer(16f * resources.displayMetrics.density, 0f, 0f, primaryColor)
            canvas.drawCircle(dotX, dotY, dotRadius * 1.4f, dotPaint)

            // 内层白心（高 alpha）
            dotPaint.color = ((0xFF) shl 24) or 0x00FFFFFF
            dotPaint.setShadowLayer(8f * resources.displayMetrics.density, 0f, 0f, secondaryColor)
            canvas.drawCircle(dotX, dotY, dotRadius * 0.6f, dotPaint)

            dotPaint.setShadowLayer(0f, 0f, 0f, 0)
        }

        // isPlaying 时持续重绘以驱动脉冲动画
        if (isPlaying && progressRatio > 0.001f) {
            invalidate()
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
