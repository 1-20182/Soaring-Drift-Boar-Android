package com.melodyflow.app.ui.view.lga

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.TextPaint
import android.util.AttributeSet
import android.view.View
import androidx.core.content.ContextCompat
import com.melodyflow.app.R

/**
 * 原型 #s1 「音迹」.tr-bars + .tr-days 严格复刻：
 *   - 7 根柱，height 44dp，gap 8dp，radius-hair 2dp，极光渐变
 *   - 非当日 opacity .28，当日满不透明 + --glow-wave 外发光
 *   - 柱下 6dp 处一行星期文案，当日为品牌紫
 *
 * 进入时柱体自底部生长（240ms decelerate，逐根错峰 40ms）。
 */
class LgaTrendBarsView @JvmOverloads constructor(
    ctx: Context,
    attrs: AttributeSet? = null,
    defStyle: Int = 0
) : View(ctx, attrs, defStyle) {

    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = v * density
    private fun sp(v: Float) = v * resources.displayMetrics.scaledDensity

    private val barsH = dp(44f)
    private val labelGap = dp(6f)
    private val labelH = dp(14f)
    private val gap = dp(8f)

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.lga_glow_wave)
        maskFilter = android.graphics.BlurMaskFilter(dp(8f), android.graphics.BlurMaskFilter.Blur.NORMAL)
    }
    private val labelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = sp(11f)
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        letterSpacing = 0.04f
    }
    private val rect = RectF()

    private val tertiary = ContextCompat.getColor(context, R.color.lga_text_tertiary)
    private val brand = ContextCompat.getColor(context, R.color.lga_brand_primary)

    private var labels = arrayOf("一", "二", "三", "四", "五", "六", "日")
    private var values = floatArrayOf(0.40f, 0.72f, 0.55f, 0.90f, 0.60f, 0.82f, 0.35f)
    private var nowIndex = 3
    private var growth = 0f

    /**
     * @param v      7 天归一化听歌时长（0..1）
     * @param today  当日索引（0=周一）
     */
    fun setData(v: FloatArray, today: Int, dayLabels: Array<String>? = null) {
        if (v.size == 7) values = v.copyOf()
        nowIndex = today.coerceIn(0, 6)
        dayLabels?.let { if (it.size == 7) labels = it }
        animateIn()
    }

    fun animateIn() {
        growth = 0f
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 240L + 40L * 6   // 单根 240ms + 错峰累计
            interpolator = android.view.animation.AnimationUtils
                .loadInterpolator(context, R.interpolator.lga_ease_decelerate)
            addUpdateListener {
                growth = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val h = (barsH + labelGap + labelH).toInt()
        setMeasuredDimension(
            resolveSize(dp(280f).toInt(), widthMeasureSpec),
            resolveSize(h, heightMeasureSpec)
        )
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        barPaint.shader = LinearGradient(
            0f, barsH, w.toFloat(), 0f,
            intArrayOf(
                ContextCompat.getColor(context, R.color.lga_grad_aurora_start),
                ContextCompat.getColor(context, R.color.lga_grad_aurora_center),
                ContextCompat.getColor(context, R.color.lga_grad_aurora_end)
            ),
            floatArrayOf(0f, 0.46f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val barW = (w - gap * 6) / 7f
        val r = dp(2f)

        for (i in 0 until 7) {
            // 逐根错峰：min(i*40, 320) / 总时长，映射到 0..1 的局部生长进度
            val delay = (i * 40f) / (240f + 240f)
            val local = ((growth - delay) / (1f - delay)).coerceIn(0f, 1f)
            val ratio = values[i].coerceIn(0.06f, 1f) * local
            val left = i * (barW + gap)
            val top = barsH - barsH * ratio
            rect.set(left, top, left + barW, barsH)

            if (i == nowIndex) {
                canvas.drawRoundRect(rect, r, r, glowPaint)   // --glow-wave
                barPaint.alpha = 255
            } else {
                barPaint.alpha = 71   // opacity .28
            }
            canvas.drawRoundRect(rect, r, r, barPaint)

            labelPaint.color = if (i == nowIndex) brand else tertiary
            canvas.drawText(
                labels[i],
                left + barW / 2f,
                barsH + labelGap + labelH * 0.8f,
                labelPaint
            )
        }
        barPaint.alpha = 255
    }
}
