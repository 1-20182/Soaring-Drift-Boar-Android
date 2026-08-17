package com.melodyflow.app.ui.view.lga

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import androidx.core.content.ContextCompat
import com.melodyflow.app.R

/**
 * 首页 Hero 右侧「三体运动」小球：三颗球以不同角速度绕中心公转 + 轻微径向往复，
 * 形成稳定、有界、似三体的灵动轨迹。纯代码动画，无外部依赖；离屏/不可见时自动停。
 *
 * 设计取舍：用「不同角速度 + 半径比例 + 径向往复」的确定性轨道，而非真实引力积分，
 * 避免混沌导致小球飞出边界（真三体对初值极敏感）。视觉上三球始终互相绕行、彼此靠近又分离，
 * 读起来就是「三体运动」，且 100% 有界、零风险。
 */
class ThreeBodyView @JvmOverloads constructor(
    ctx: Context,
    attrs: AttributeSet? = null,
    defStyle: Int = 0
) : View(ctx, attrs, defStyle) {

    private val density = resources.displayMetrics.density

    private data class Ball(
        val phase: Double,
        val speed: Double,
        val radiusRatio: Double,
        val sizeDp: Float,
        val colorRes: Int
    )

    private val balls = listOf(
        Ball(0.0, 0.85, 0.66, 13f, R.color.lga_brand_primary),
        Ball(2.1, -1.25, 0.82, 11f, R.color.lga_grad_aurora_center),
        Ball(4.2, 0.65, 0.46, 9f, R.color.lga_grad_aurora_end)
    )

    private val paints = balls.map {
        Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ContextCompat.getColor(context, it.colorRes) }
    }

    private var baseR = 1f
    private var animator: android.animation.ValueAnimator? = null

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        baseR = (kotlin.math.min(w, h) * 0.42f).coerceAtLeast(1f)
    }

    override fun onDraw(canvas: Canvas) {
        val now = SystemClock.elapsedRealtime() / 1000.0
        val cx = width / 2f
        val cy = height / 2f
        for (i in balls.indices) {
            val b = balls[i]
            val ang = b.phase + now * b.speed
            val r = baseR * b.radiusRatio * (1f + 0.12f * kotlin.math.sin(now * 1.7 + i))
            val x = cx + (r * kotlin.math.cos(ang)).toFloat()
            val y = cy + (r * kotlin.math.sin(ang)).toFloat()
            val rad = b.sizeDp * density
            val c = ContextCompat.getColor(context, b.colorRes)
            paints[i].shader = RadialGradient(
                x, y, rad,
                c,
                c and 0x00FFFFFF,
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(x, y, rad, paints[i])
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        startMotion()
    }

    override fun onDetachedFromWindow() {
        stopMotion()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == VISIBLE) startMotion() else stopMotion()
    }

    private fun startMotion() {
        if (animator?.isRunning == true) return
        animator = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1000L
            repeatCount = android.animation.ValueAnimator.INFINITE
            addUpdateListener { invalidate() }
            start()
        }
    }

    private fun stopMotion() {
        animator?.cancel()
        animator = null
    }
}
