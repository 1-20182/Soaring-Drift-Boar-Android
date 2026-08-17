package com.melodyflow.app.ui.view.lga

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.text.TextPaint
import android.util.AttributeSet
import android.view.View
import androidx.core.content.ContextCompat
import com.melodyflow.app.R

/**
 * 原型 #s1 .tg-av 严格复刻：32dp 圆形头像堆叠，重叠 -10dp，
 * 每个带 2dp surface-1 描边环；首个极光渐变、次个暖橙、第三个青蓝，
 * 溢出用 surface-3 底 + tertiary 文字显示「+N」。
 */
class LgaAvatarStackView @JvmOverloads constructor(
    ctx: Context,
    attrs: AttributeSet? = null,
    defStyle: Int = 0
) : View(ctx, attrs, defStyle) {

    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = v * density
    private fun sp(v: Float) = v * resources.displayMetrics.scaledDensity

    private val size = dp(32f)
    private val overlap = dp(10f)
    private val ringW = dp(2f)

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = ringW
        color = ContextCompat.getColor(context, R.color.lga_surface_1)
    }
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = sp(12f)
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    private val surface3 = ContextCompat.getColor(context, R.color.lga_surface_3)
    private val tertiary = ContextCompat.getColor(context, R.color.lga_text_tertiary)
    private val onBrand = ContextCompat.getColor(context, R.color.lga_text_on_brand)

    /** 三组渐变对应原型 .tg-av i / i.b / i.c */
    private val palettes: List<Pair<Int, Int>> by lazy {
        listOf(
            ContextCompat.getColor(context, R.color.lga_grad_aurora_start) to
                ContextCompat.getColor(context, R.color.lga_grad_aurora_end),
            ContextCompat.getColor(context, R.color.lga_cover_2) to
                ContextCompat.getColor(context, R.color.lga_cover_2b),
            ContextCompat.getColor(context, R.color.lga_cover_3) to
                ContextCompat.getColor(context, R.color.lga_cover_3b)
        )
    }

    private var names: List<String> = emptyList()
    private var overflow: Int = 0

    fun setMembers(initials: List<String>, more: Int) {
        names = initials.take(3)
        overflow = more.coerceAtLeast(0)
        requestLayout()
        invalidate()
    }

    private fun slotCount() = names.size + if (overflow > 0) 1 else 0

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val n = slotCount()
        val w = if (n == 0) 0f else size * n - overlap * (n - 1)
        setMeasuredDimension(
            resolveSize(w.toInt(), widthMeasureSpec),
            resolveSize(size.toInt(), heightMeasureSpec)
        )
    }

    override fun onDraw(canvas: Canvas) {
        val r = size / 2f
        val cy = height / 2f
        var x = 0f

        names.forEachIndexed { i, n ->
            val (c0, c1) = palettes[i % palettes.size]
            fill.shader = LinearGradient(
                x, cy - r, x + size, cy + r,
                c0, c1, Shader.TileMode.CLAMP
            )
            canvas.drawCircle(x + r, cy, r - ringW / 2f, fill)
            canvas.drawCircle(x + r, cy, r - ringW / 2f, ring)
            text.color = onBrand
            text.shader = null
            canvas.drawText(n, x + r, cy - (text.descent() + text.ascent()) / 2f, text)
            x += size - overlap
        }

        if (overflow > 0) {
            fill.shader = null
            fill.color = surface3
            canvas.drawCircle(x + r, cy, r - ringW / 2f, fill)
            canvas.drawCircle(x + r, cy, r - ringW / 2f, ring)
            text.color = tertiary
            canvas.drawText("+$overflow", x + r, cy - (text.descent() + text.ascent()) / 2f, text)
        }
    }
}
