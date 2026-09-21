package com.melodyflow.app.ui.view.lga

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.widget.FrameLayout
import androidx.core.content.ContextCompat
import com.melodyflow.app.R

/**
 * LgaGlassContainer — v13 玻璃卡统一容器（liquid glass 简约透明风）。
 *
 * 知识库（2026-09 调研：STRV liquid-glass / kube.io / Android AGSL 官方）：
 *  高级玻璃感的构成 = 统一左上光源的克制 specular + 边缘双描边（外暗内亮，玻璃厚度）+
 *  底/右内阴影 + 薄填充 + 背后颜色透出；强度刻意压低、局部化，反光不抢戏。
 *
 * 本实现：
 *  - 填充：均匀薄白（.10 / 强卡 .18）
 *  - 边缘：外 1px 暗 hairline（品牌紫暗，厚底感）+ 内 1px 亮白 hairline（顶部 .55 向底部衰减到 .22，
 *    模拟左上光源打在玻璃边沿）
 *  - 不做大面积反光/彩边（廉价感的来源）
 */
class LgaGlassContainer @JvmOverloads constructor(
    ctx: Context,
    attrs: AttributeSet? = null,
    defStyle: Int = 0
) : FrameLayout(ctx, attrs, defStyle) {

    /** 强玻璃：白 .18（默认 .10） */
    var strong: Boolean = false
        set(value) { field = value; buildBackground() }

    /** 圆角 dp（默认 28，v13 卡圆角） */
    var radiusDp: Float = 28f
        set(value) { field = value; buildBackground() }

    /** 自定义填充不透明度（0..1 白）；<0 = 按 strong 档。悬浮栏等「镂空」元素用 0.05 级超薄。 */
    var fillAlpha: Float = -1f
        set(value) { field = value; buildBackground() }

    private val outerShadePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f
        color = 0x2E2A1B4D.toInt() // 品牌紫暗 hairline（外，玻璃厚底）
    }
    private val innerLightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f
    }

    init {
        setWillNotDraw(false)
        val ta = context.obtainStyledAttributes(attrs, R.styleable.LgaGlassContainer)
        try {
            val d = resources.displayMetrics.density.coerceAtLeast(0.5f)
            radiusDp = ta.getDimension(R.styleable.LgaGlassContainer_lga_radius, dp(radiusDp)) / d
            strong = ta.getBoolean(R.styleable.LgaGlassContainer_lga_strong, false)
            fillAlpha = ta.getFloat(R.styleable.LgaGlassContainer_lga_fillAlpha, -1f)
        } finally {
            ta.recycle()
        }
        buildBackground()
    }

    private fun dp(v: Float) = v * resources.displayMetrics.density

    private fun buildBackground() {
        val fill = if (fillAlpha >= 0f) {
            val a = (fillAlpha.coerceIn(0f, 1f) * 255).toInt()
            (a shl 24) or 0xFFFFFF
        } else if (strong) 0x2EFFFFFF.toInt() else 0x1AFFFFFF.toInt() // 白 .18 / .10
        val gd = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp)
            setColor(fill)
        }
        background = gd
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val r = dp(radiusDp)
        // 外层暗 hairline（玻璃厚度暗边，.18）
        outerShadePaint.alpha = 46
        canvas.drawRoundRect(0.5f, 0.5f, w - 0.5f, h - 0.5f, r - 0.5f, r - 0.5f, outerShadePaint)
        // 内层亮白 hairline：顶部受光 .55 → 底部 .22（左上光源，方向性、克制）
        val light = android.graphics.LinearGradient(
            0f, 0f, w * 0.35f, h,
            intArrayOf(0x8CFFFFFF.toInt(), 0x38FFFFFF.toInt()),
            null, android.graphics.Shader.TileMode.CLAMP
        )
        innerLightPaint.shader = light
        canvas.drawRoundRect(1.5f, 1.5f, w - 1.5f, h - 1.5f, r - 1.5f, r - 1.5f, innerLightPaint)
        innerLightPaint.shader = null
    }
}
