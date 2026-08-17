package com.melodyflow.app.ui.view.lga

import android.content.Context
import android.graphics.Canvas
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.util.AttributeSet
import android.view.View
import android.widget.FrameLayout
import androidx.core.content.ContextCompat
import com.melodyflow.app.R
import com.melodyflow.app.ui.view.gl.BackgroundQualityManager
import com.melodyflow.app.ui.view.gl.QualityTier

/**
 * 玻璃层统一容器（DESIGN.md §4/§7：玻璃层背后必须有可见内容；全部玻璃层用本类，
 * 由 BackgroundQualityManager 自动选档，业务代码不手判机型）。
 *
 * 三档模糊策略（复用 BackgroundQualityManager 决策）：
 *   - HIGH（API≥31 高配）：setRenderEffect 真实 frosted 自身内容 + 内高光边 + 投影
 *   - HALF_RES（中配）：faux-glass 白透层（背景为极光时视觉接近），保留内高光 + 较低投影
 *   - FALLBACK_CANVAS（低配）：退化实色 surface-1 + 内高光边（DESIGN §7「玻璃层背后无内容则退化实色」）
 *
 * 顶部内高光边（--elev-glass-inset）全档位生效 —— 玻璃透光质感的关键。
 */
class LgaGlassContainer @JvmOverloads constructor(
    ctx: Context,
    attrs: AttributeSet? = null,
    defStyle: Int = 0
) : FrameLayout(ctx, attrs, defStyle) {

    private var blurRadiusDp = 32f
    private var radiusDp = 24f
    private var highlightEnabled = true
    private var tier = QualityTier.HIGH

    /**
     * 被虚化的「背后内容」。
     *
     * 关键语义修正：RenderEffect 作用在 View 上会虚化**该 View 自身及其子节点**。
     * 早期实现对 `this` 调 setRenderEffect，结果把卡片自己的标题/正文一起糊掉了
     * （DESIGN.md §4 要求的是「透过玻璃看到背后内容被虚化」，不是内容本身模糊）。
     *
     * 因此：只有显式 [setBlurTarget] 指定了背景视图时才施加真实模糊，
     * 且模糊施加在那个背景视图上；未指定时走 faux-glass（半透明白 + 内高光），
     * 在极光背景上视觉差异极小，而文字始终清晰锐利。
     */
    private var blurTarget: View? = null

    private val highlightPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.STROKE
        strokeWidth = 1f
        color = ContextCompat.getColor(context, R.color.lga_border_glass)
    }

    init {
        setWillNotDraw(false)
        context.obtainStyledAttributes(attrs, R.styleable.LgaGlassContainer).use { a ->
            // getDimension 返回**像素**，而本类字段统一以 dp 存储（名字即单位），
            // 故读出后除以 density 归一化；否则 dp(radiusDp) 会二次换算导致圆角暴涨。
            val d = resources.displayMetrics.density.coerceAtLeast(0.5f)
            blurRadiusDp =
                a.getDimension(R.styleable.LgaGlassContainer_lga_blurRadius, dp(blurRadiusDp)) / d
            radiusDp =
                a.getDimension(R.styleable.LgaGlassContainer_lga_radius, dp(radiusDp)) / d
            highlightEnabled = a.getBoolean(R.styleable.LgaGlassContainer_lga_highlight, true)
        }
        buildBackground()
        applyQualityTier(BackgroundQualityManager.resolveInitialTier(context))
    }

    private fun dp(v: Float) = v * resources.displayMetrics.density

    private fun buildBackground() {
        val gd = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp)
            setColor(ContextCompat.getColor(context, R.color.lga_surface_glass))
            setStroke(1, ContextCompat.getColor(context, R.color.lga_border_glass))
        }
        background = gd
    }

    /** 设模糊半径（dp），对应 --blur-*（xs8/sm12/md24/lg40/xl64/strong48） */
    fun setBlurRadiusDp(dp: Float) {
        blurRadiusDp = dp
        applyRenderEffect()
    }

    /**
     * 指定玻璃层「背后」要被虚化的视图（如极光背景、播放页视频层）。
     *
     * 传 null 可解除并清掉其模糊。仅 HIGH 档 + API≥31 真实生效；
     * 其余档位保持 faux-glass，不做任何 RenderEffect（省 GPU）。
     */
    fun setBlurTarget(target: View?) {
        if (blurTarget === target) return
        clearTargetEffect()
        blurTarget = target
        applyRenderEffect()
    }

    fun setRadiusDp(dp: Float) {
        radiusDp = dp
        buildBackground()
    }

    fun setHighlightEnabled(on: Boolean) {
        highlightEnabled = on
        invalidate()
    }

    /**
     * T17：根据背后背景亮度自适应玻璃观感——背景越亮，玻璃越偏暗、描边越深，避免「看不见玻璃」；
     * 背景越暗，玻璃越亮、描边越浅。始终保证玻璃在任意背景上可辨。
     * @param luminance 0=纯黑 1=纯白（由 PlayerActivity 按当前背景预设估算）
     */
    fun adaptToBackground(luminance: Float) {
        val lum = luminance.coerceIn(0f, 1f)
        val gd = (background as? GradientDrawable) ?: GradientDrawable()
        val surface = ContextCompat.getColor(context, R.color.lga_surface_glass)
        // 背景亮 → 玻璃更不透明；背景暗 → 玻璃更透
        val alpha = when {
            lum > 0.62f -> 0.66f
            lum < 0.34f -> 0.40f
            else -> 0.52f
        }
        gd.shape = GradientDrawable.RECTANGLE
        gd.cornerRadius = dp(radiusDp)
        gd.setColor(adjustAlpha(surface, alpha))
        // 描边：亮背景用深色描边，暗背景用浅色描边（对比度优先）
        val stroke = if (lum > 0.62f) 0x4D000000.toInt() else 0xCCFFFFFF.toInt()
        gd.setStroke(1, stroke)
        background = gd
        highlightPaint.color = if (lum > 0.62f) 0x40000000.toInt()
        else ContextCompat.getColor(context, R.color.lga_border_glass)
        highlightPaint.alpha = 200
        invalidate()
    }

    private fun adjustAlpha(color: Int, alpha: Float): Int {
        val a = (alpha.coerceIn(0f, 1f) * 255).toInt()
        return (a shl 24) or (color and 0x00FFFFFF)
    }

    /** 应用画质档位（HIGH→REAL / HALF_RES→FROST / FALLBACK→FLAT） */
    fun applyQualityTier(tier: QualityTier) {
        this.tier = tier
        when (tier) {
            QualityTier.HIGH -> {
                elevation = dp(12f)
                buildBackground()
                applyRenderEffect()
            }
            QualityTier.HALF_RES -> {
                elevation = dp(8f)
                buildBackground()
                clearRenderEffect()
            }
            QualityTier.FALLBACK_CANVAS -> {
                elevation = 0f
                clearRenderEffect()
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(radiusDp)
                    setColor(ContextCompat.getColor(context, R.color.lga_surface_1))
                    setStroke(1, ContextCompat.getColor(context, R.color.lga_border_glass))
                }
            }
        }
        invalidate()
    }

    /**
     * 只对 [blurTarget]（背后内容）施加模糊，**绝不对 this 施加** ——
     * 否则玻璃卡片自己的文字会被一起糊掉。未指定 target 时退化为 faux-glass。
     */
    private fun applyRenderEffect() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        if (tier != QualityTier.HIGH) {
            clearTargetEffect()
            return
        }
        val target = blurTarget ?: return
        // 字段是 dp，RenderEffect 需要像素半径
        val r = dp(blurRadiusDp).coerceAtLeast(1f)
        target.setRenderEffect(RenderEffect.createBlurEffect(r, r, Shader.TileMode.CLAMP))
    }

    private fun clearTargetEffect() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) blurTarget?.setRenderEffect(null)
    }

    private fun clearRenderEffect() {
        clearTargetEffect()
        // 兼容早期实现可能残留在自身上的 RenderEffect
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setRenderEffect(null)
    }

    /** 玻璃层被回收时必须解除背后内容的模糊，否则背景会一直糊着（跨页面复用背景时尤为明显） */
    override fun onDetachedFromWindow() {
        clearTargetEffect()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (highlightEnabled) drawInsetHighlight(canvas)
    }

    /** 顶部内高光边（inset 0 1px 0 rgba(255,255,255,.70)），全档位生效 */
    private fun drawInsetHighlight(canvas: Canvas) {
        val y = 1f
        val left = dp(radiusDp) * 0.55f
        val right = width - dp(radiusDp) * 0.55f
        highlightPaint.alpha = 178 // .70
        canvas.drawLine(left, y, right, y, highlightPaint)
        highlightPaint.alpha = 255
    }
}
