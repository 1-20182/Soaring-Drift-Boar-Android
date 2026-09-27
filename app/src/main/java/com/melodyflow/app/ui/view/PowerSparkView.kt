package com.melodyflow.app.ui.view

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import androidx.core.content.ContextCompat
import com.melodyflow.app.R

/**
 * 轻量功耗/电流走势折线图：维护一个定长环形样本缓冲，按 1 秒采样绘制。
 * 无第三方依赖，零分配绘制（Paint 复用）。
 */
class PowerSparkView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyle: Int = 0
) : View(context, attrs, defStyle) {

    private val maxPoints = 60
    private val samples = ArrayDeque<Float>()
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f * resources.displayMetrics.density
        strokeCap = Paint.Cap.ROUND
        color = ContextCompat.getColor(context, R.color.player_accent)
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = ContextCompat.getColor(context, R.color.player_accent)
        alpha = 28
    }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f
        color = ContextCompat.getColor(context, R.color.lga_divider)
    }

    fun push(value: Float) {
        samples.addLast(value)
        while (samples.size > maxPoints) samples.removeFirst()
        invalidate()
    }

    fun clear() {
        samples.clear()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        // 基线网格
        canvas.drawLine(0f, h - 1f, w, h - 1f, gridPaint)

        if (samples.size < 2) return
        val max = (samples.maxOrNull() ?: 1f).coerceAtLeast(1f)
        val min = (samples.minOrNull() ?: 0f).coerceAtMost(0f)
        val range = (max - min).coerceAtLeast(1f)
        val stepX = w / (maxPoints - 1)
        val pad = 6f * resources.displayMetrics.density
        val usableH = h - pad * 2

        val pts = samples.mapIndexed { i, v ->
            val x = i * stepX
            val y = (h - pad) - ((v - min) / range) * usableH
            x to y
        }

        // 填充区域
        val path = android.graphics.Path()
        path.moveTo(pts.first().first, h)
        pts.forEach { path.lineTo(it.first, it.second) }
        path.lineTo(pts.last().first, h)
        path.close()
        canvas.drawPath(path, fillPaint)

        // 折线
        for (i in 1 until pts.size) {
            canvas.drawLine(pts[i - 1].first, pts[i - 1].second, pts[i].first, pts[i].second, linePaint)
        }
        // 末端高亮点
        val last = pts.last()
        canvas.drawCircle(last.first, last.second, 3.5f * resources.displayMetrics.density, linePaint)
    }
}
