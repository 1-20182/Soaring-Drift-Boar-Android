package com.melodyflow.app.ui.view

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import java.util.Calendar
import java.util.Locale

/**
 * ponytail: GitHub 风格听歌热力图。53列(周) × 7行(周一到周日)，每格颜色深浅表示当日听歌时长。
 *
 * 数据为过去 365 天的 DailyListenStat(date="yyyy-MM-dd", totalDuration=ms)。
 * 颜色分 5 档（0=无听歌深灰，4=重度紫色），阈值按分钟分桶。
 * 天花板：固定 53 列布局，跨年时显示完整一年；升级路径：可缩放/滚动多年度。
 */
class HeatmapView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    data class DayStat(val date: String, val durationMs: Long, val dayOfWeek: Int, val weekIndex: Int)

    private var stats: List<DayStat> = emptyList()
    private val cellPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val monthPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var cellSize = 0f
    private var cellGap = 4f
    private var maxDuration = 0L

    // ponytail: 紫色 5 档（与项目 mf_primary #6750A4 主题一致）
    private val colors = intArrayOf(
        0xFF1A1A2E.toInt(), // 0 档：无听歌
        0xFF3D2E5C.toInt(), // 1 档：轻度
        0xFF5A3F8F.toInt(), // 2 档：中度
        0xFF7E5CC4.toInt(), // 3 档：较重
        0xFFA888E8.toInt()  // 4 档：重度
    )

    fun setStats(data: List<DayStat>) {
        stats = data
        maxDuration = (data.maxOfOrNull { it.durationMs } ?: 0L).coerceAtLeast(1)
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        // ponytail: 7 行格子 + 顶部月份标签 + 左侧星期标签
        val cellW = (w - paddingLeft - paddingRight - 24f) / 53f - cellGap
        cellSize = cellW.coerceAtMost(28f).coerceAtLeast(8f)
        val h = (cellSize + cellGap) * 7 + 40f + paddingTop + paddingBottom
        setMeasuredDimension(w, h.toInt())
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (stats.isEmpty()) return
        val labelOffset = 24f
        val monthLabelH = 20f
        // 月份标签
        monthPaint.color = 0xFFB8B3C4.toInt()
        monthPaint.textSize = 11f
        monthPaint.textAlign = Paint.Align.LEFT
        var lastMonth = -1
        for (week in 0..52) {
            val firstDayInWeek = stats.firstOrNull { it.weekIndex == week }
            if (firstDayInWeek != null) {
                val month = firstDayInWeek.date.substring(5, 7).toIntOrNull() ?: -1
                if (month != lastMonth && month > 0) {
                    val x = labelOffset + week * (cellSize + cellGap)
                    canvas.drawText("${month}月", x, monthLabelH, monthPaint)
                    lastMonth = month
                }
            }
        }
        // 星期标签（仅显示一三五）
        labelPaint.color = 0xFF9A95A8.toInt()
        labelPaint.textSize = 10f
        labelPaint.textAlign = Paint.Align.RIGHT
        val weekLabels = arrayOf("一", "三", "五")
        val weekLabelRows = intArrayOf(0, 2, 4)
        for (i in weekLabelRows.indices) {
            val row = weekLabelRows[i]
            val y = monthLabelH + 8f + row * (cellSize + cellGap) + cellSize * 0.75f
            canvas.drawText(weekLabels[i], labelOffset - 4f, y, labelPaint)
        }
        // 格子
        for (s in stats) {
            val x = labelOffset + s.weekIndex * (cellSize + cellGap)
            val y = monthLabelH + 8f + s.dayOfWeek * (cellSize + cellGap)
            val level = levelOf(s.durationMs)
            cellPaint.color = colors[level]
            val rect = RectF(x, y, x + cellSize, y + cellSize)
            canvas.drawRoundRect(rect, 3f, 3f, cellPaint)
        }
    }

    /** ponytail: 点击格子弹当日详情，返回提示文本；未命中返回 null */
    fun hitTest(touchX: Float, touchY: Float): String? {
        val labelOffset = 24f
        val monthLabelH = 20f
        for (s in stats) {
            val x = labelOffset + s.weekIndex * (cellSize + cellGap)
            val y = monthLabelH + 8f + s.dayOfWeek * (cellSize + cellGap)
            if (touchX in x..(x + cellSize) && touchY in y..(y + cellSize)) {
                val mins = s.durationMs / 60000
                return if (mins > 0) "${s.date} · 听歌 ${mins} 分钟"
                else "${s.date} · 未听歌"
            }
        }
        return null
    }

    private fun levelOf(durationMs: Long): Int {
        if (durationMs <= 0) return 0
        val mins = durationMs / 60000
        return when {
            mins < 10 -> 1
            mins < 30 -> 2
            mins < 60 -> 3
            else -> 4
        }
    }
}
