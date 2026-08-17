package com.melodyflow.app.ui.view

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.text.TextPaint
import android.text.TextUtils
import android.util.AttributeSet
import android.view.View

/**
 * 悬浮歌词视图（桌面歌词增强）：
 * - 当前行卡拉OK式左→右填充（accent 高亮），无词级时间戳时按行级线性进度兜底
 * - 下一行淡显预览
 * - 圆角半透明玻璃底，与播放页歌词舞台观感一致
 */
class OverlayLyricView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val density = resources.displayMetrics.density
    private val maxWidthPx = (320f * density).toInt()

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x99000000.toInt() }
    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 18f * density
        typeface = android.graphics.Typeface.DEFAULT_BOLD
    }
    private val dimPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xAAFFFFFF.toInt()
        textSize = 14f * density
    }
    private val fillPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFD54F.toInt()
        textSize = 18f * density
        typeface = android.graphics.Typeface.DEFAULT_BOLD
    }

    private var currentText = ""
    private var nextText = ""
    private var fillRatio = 0f

    fun setContent(current: String, next: String, ratio: Float) {
        currentText = current
        nextText = next
        fillRatio = ratio.coerceIn(0f, 1f)
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val current = TextUtils.ellipsize(currentText, textPaint, maxWidthPx.toFloat(), TextUtils.TruncateAt.END)
        val next = TextUtils.ellipsize(nextText, dimPaint, maxWidthPx.toFloat(), TextUtils.TruncateAt.END)
        val textWidth = maxOf(textPaint.measureText(current.toString()), dimPaint.measureText(next.toString()))
        val w = (textWidth + 24f * density).toInt().coerceAtMost(maxWidthPx + (24f * density).toInt())
        val h = (textPaint.textSize + dimPaint.textSize + 20f * density).toInt()
        setMeasuredDimension(
            resolveSize(w, widthMeasureSpec),
            resolveSize(h, heightMeasureSpec)
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val radius = 12f * density
        canvas.drawRoundRect(RectF(0f, 0f, width.toFloat(), height.toFloat()), radius, radius, bgPaint)

        val startX = 12f * density
        val baseY = paddingTop + textPaint.textSize + 6f * density
        val nextY = baseY + dimPaint.textSize + 2f * density

        val current = TextUtils.ellipsize(currentText, textPaint, maxWidthPx.toFloat(), TextUtils.TruncateAt.END).toString()
        val next = TextUtils.ellipsize(nextText, dimPaint, maxWidthPx.toFloat(), TextUtils.TruncateAt.END).toString()

        if (next.isNotEmpty()) {
            canvas.drawText(next, startX, nextY, dimPaint)
        }
        canvas.drawText(current, startX, baseY, textPaint)
        if (fillRatio > 0.01f && current.isNotEmpty()) {
            val fillWidth = textPaint.measureText(current) * fillRatio
            canvas.save()
            canvas.clipRect(startX, 0f, startX + fillWidth, height.toFloat())
            canvas.drawText(current, startX, baseY, fillPaint)
            canvas.restore()
        }
    }
}
