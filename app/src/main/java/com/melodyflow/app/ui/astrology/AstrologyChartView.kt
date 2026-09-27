package com.melodyflow.app.ui.astrology

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import androidx.core.content.ContextCompat
import com.melodyflow.app.R
import kotlin.math.cos
import kotlin.math.sin

/**
 * 占星盘自定义 View — Canvas 绘制 12 宫圆形星盘。
 *
 * ponytail: 单 View 完成全部绘制，不引入 SVG 库。
 * 12 宫位按 30° 等分，星座符号标在外环，行星按宫位百分比分布，
 * 相位线连接高数值宫位，中心显示上升星座代号。
 */
class AstrologyChartView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var data: MusicAstrologyData? = null

    private val goldColor = ContextCompat.getColor(context, R.color.champagne)
    private val goldBright = ContextCompat.getColor(context, R.color.astro_gold_bright)
    private val goldSoft = ContextCompat.getColor(context, R.color.astro_gold_soft)
    private val purpleColor = ContextCompat.getColor(context, R.color.astro_purple)
    private val purpleSoft = ContextCompat.getColor(context, R.color.astro_purple_soft)
    private val cyanColor = ContextCompat.getColor(context, R.color.astro_cyan)
    private val pinkColor = ContextCompat.getColor(context, R.color.astro_pink)
    private val bgColor = ContextCompat.getColor(context, R.color.astro_bg_deep)
    private val textPrimary = ContextCompat.getColor(context, R.color.astro_text_primary)
    private val textSecondary = ContextCompat.getColor(context, R.color.astro_text_body)
    private val textTertiary = ContextCompat.getColor(context, R.color.astro_text_dim)

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val path = Path()

    fun setData(data: MusicAstrologyData) {
        this.data = data
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val data = this.data ?: return
        val w = width.toFloat()
        val h = height.toFloat()
        val cx = w / 2
        val cy = h / 2
        val rOuter = minOf(w, h) / 2 - 8
        val rMid = rOuter * 0.92f
        val rInner = rOuter * 0.72f
        val rCore = rOuter * 0.28f

        // 背景
        paint.color = bgColor
        paint.alpha = 180
        canvas.drawCircle(cx, cy, rOuter, paint)
        paint.alpha = 255

        // 三层环
        paint.style = Paint.Style.STROKE
        paint.color = goldSoft
        paint.strokeWidth = 1.5f
        canvas.drawCircle(cx, cy, rOuter, paint)
        paint.color = purpleSoft
        paint.strokeWidth = 1f
        canvas.drawCircle(cx, cy, rMid, paint)
        paint.color = goldSoft
        paint.strokeWidth = 1.2f
        canvas.drawCircle(cx, cy, rInner, paint)

        // 12 宫位分隔线（每 30°）
        paint.color = Color.argb(30, 212, 168, 83)
        paint.strokeWidth = 0.8f
        for (i in 0 until 12) {
            val angle = Math.toRadians((i * 30 - 90).toDouble())
            val x1 = (cx + rInner * cos(angle)).toFloat()
            val y1 = (cy + rInner * sin(angle)).toFloat()
            val x2 = (cx + rMid * cos(angle)).toFloat()
            val y2 = (cy + rMid * sin(angle)).toFloat()
            canvas.drawLine(x1, y1, x2, y2, paint)
        }

        // 星座符号 + 宫位名（外环 rMid~rOuter 之间）
        for (house in data.houses) {
            // 宫位中心角度（第1宫在顶部，顺时针）
            val angle = Math.toRadians((house.index * 30 - 75).toDouble())
            val labelR = (rMid + rOuter) / 2
            val lx = cx + labelR * cos(angle).toFloat()
            val ly = cy + labelR * sin(angle).toFloat()

            // 星座符号
            paint.textSize = rOuter * 0.06f
            paint.color = goldBright
            paint.typeface = Typeface.DEFAULT_BOLD
            canvas.drawText(house.symbol, lx, ly, paint)

            // 宫位名（下方）
            paint.textSize = rOuter * 0.035f
            paint.color = textSecondary
            paint.typeface = Typeface.DEFAULT
            canvas.drawText(house.houseName, lx, ly + rOuter * 0.05f, paint)
        }

        // 相位线（连接百分比 > 60 的宫位）
        paint.color = Color.argb(80, 245, 215, 122)
        paint.strokeWidth = 0.6f
        paint.style = Paint.Style.STROKE
        val highHouses = data.houses.filter { it.percentage >= 60 }
        path.reset()
        if (highHouses.isNotEmpty()) {
            val first = housePosition(highHouses.first(), cx, cy, rInner * 0.78f)
            path.moveTo(first.first, first.second)
            for (i in 1 until highHouses.size) {
                val pos = housePosition(highHouses[i], cx, cy, rInner * 0.78f)
                path.lineTo(pos.first, pos.second)
            }
            path.close()
            canvas.drawPath(path, paint)
        }

        // 行星（每宫一个数据点，按百分比大小）
        for (house in data.houses) {
            val pos = housePosition(house, cx, cy, rInner * 0.78f)
            val radius = (2f + house.percentage / 25f).coerceIn(2f, 6f)
            val color = when {
                house.percentage >= 80 -> goldBright
                house.percentage >= 60 -> cyanColor
                house.percentage >= 40 -> purpleColor
                else -> pinkColor
            }
            // 光环
            paint.style = Paint.Style.STROKE
            paint.color = Color.argb(100, Color.red(color), Color.green(color), Color.blue(color))
            paint.strokeWidth = 1f
            canvas.drawCircle(pos.first, pos.second, radius + 2, paint)
            // 行星本体
            paint.style = Paint.Style.FILL
            paint.color = color
            canvas.drawCircle(pos.first, pos.second, radius, paint)
        }

        // 中心圆
        paint.style = Paint.Style.FILL
        paint.color = Color.argb(200, 10, 6, 18)
        canvas.drawCircle(cx, cy, rCore, paint)
        paint.style = Paint.Style.STROKE
        paint.color = goldSoft
        paint.strokeWidth = 1f
        canvas.drawCircle(cx, cy, rCore, paint)

        // 中心文字：上升星座符号 + 名称
        val asc = data.ascendantZodiac
        paint.textAlign = Paint.Align.CENTER
        paint.color = goldBright
        paint.textSize = rCore * 0.5f
        paint.typeface = Typeface.DEFAULT_BOLD
        canvas.drawText(asc.symbol, cx, cy + rCore * 0.15f, paint)

        paint.textSize = rCore * 0.22f
        paint.color = textTertiary
        paint.typeface = Typeface.DEFAULT
        canvas.drawText(asc.displayName, cx, cy + rCore * 0.5f, paint)

        paint.textAlign = Paint.Align.LEFT
    }

    private fun housePosition(house: MusicAstrologyData.HouseData, cx: Float, cy: Float, r: Float): Pair<Float, Float> {
        val angle = Math.toRadians((house.index * 30 - 75).toDouble())
        return Pair(cx + r * cos(angle).toFloat(), cy + r * sin(angle).toFloat())
    }
}
