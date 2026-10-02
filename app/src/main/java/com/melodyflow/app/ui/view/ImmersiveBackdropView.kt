package com.melodyflow.app.ui.view

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import kotlin.math.sin

/**
 * V28 横屏沉浸式 · 背景层（定稿原型 prototype-landscape-ui.html v5）。
 *
 * 职责（叠在标准 View 渐变底 [R.drawable.bg_immersive_right] 之上，仅画封面切片与分割装饰）：
 *  1. **左侧专辑封面切片**：斜线裁切区（顶 68% → 底 44.7% 宽）内放大 1.75x 裁切显示
 *     专辑封面，带 Ken Burns 缓慢推拉（26s 周期）；
 *  2. **左缘可读性暗纱**：斜向渐变，保证左下歌名文字可读；
 *  3. **斜线分割**：与切片边缘同角度的白色主线 + 红/青色散平行缘线，主线呼吸辉光（4.5s）；
 *  4. **两颗漂浮光斑**：柔光圆缓慢游移（18s 周期）。
 *
 * 刻意不整屏自绘：右侧深酒红渐变用标准 View 背景（自绘上屏兼容性最稳），
 * 本 View 只叠加切片与装饰；封面未就绪时切片区画深紫兜底色。
 */
class ImmersiveBackdropView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    companion object {
        private const val SPLIT_TOP = 0.58f    // 分割线顶点（屏宽比例）——V28.2 封面区放宽（原 0.50，用户反馈封面显小）
        private const val SPLIT_BOT = 0.42f    // 分割线底点（原 0.32）
        private const val KB_PERIOD_S = 26f    // Ken Burns 周期
        private const val ORB_PERIOD_S = 18f
        private const val BREATH_PERIOD_S = 4.5f
    }

    private var cover: Bitmap? = null
    private val matrix = Matrix()
    private val clipPath = Path()
    private val edgePath = Path()
    private val coverPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val scrimPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fallbackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.BUTT
    }
    private val orbPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private var scrimShader: LinearGradient? = null
    private var orb1: RadialGradient? = null
    private var orb2: RadialGradient? = null
    private var animating = false

    /** 由 PlayerActivity 在封面加载回调里注入（专辑原图降采样后） */
    fun setCoverBitmap(bmp: Bitmap?) {
        cover = bmp
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        scrimShader = LinearGradient(
            0f, 0f, w * 0.62f, h.toFloat(),
            Color.argb(118, 14, 8, 16), Color.argb(0, 14, 8, 16), Shader.TileMode.CLAMP
        )
        orb1 = RadialGradient(0f, 0f, 150f, Color.argb(46, 255, 170, 200), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        orb2 = RadialGradient(0f, 0f, 190f, Color.argb(38, 150, 200, 255), Color.TRANSPARENT, Shader.TileMode.CLAMP)
        startAnim()
    }

    /** 轻量动画循环：33fps 足够（Ken Burns / 光斑 / 呼吸都是慢动效） */
    private fun startAnim() {
        if (animating) return
        animating = true
        postInvalidateDelayed(33)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w < 10f || h < 10f) return
        val t = System.nanoTime() / 1_000_000_000f

        // ---- ① 左侧封面切片（斜线裁切 + Ken Burns）----
        clipPath.reset()
        clipPath.moveTo(0f, 0f)
        clipPath.lineTo(w * SPLIT_TOP, 0f)
        clipPath.lineTo(w * SPLIT_BOT, h)
        clipPath.lineTo(0f, h)
        clipPath.close()
        canvas.save()
        canvas.clipPath(clipPath)
        val bmp = cover
        if (bmp != null && !bmp.isRecycled) {
            val bw = bmp.width.toFloat()
            val bh = bmp.height.toFloat()
            // Ken Burns：1.03x~1.13x 极轻微推拉（2026-09-29：原 1.36x~1.54x 放大倍率过高，
            // 封面被严重上采样→模糊感强；压到接近 1x，靠 baseScale 填充即可，清晰度显著提升）
            val phase = (t % KB_PERIOD_S) / KB_PERIOD_S * (Math.PI * 2).toFloat()
            val scale = 1.08f + 0.05f * sin(phase)
            val dx = 0.02f * w * sin(phase * 0.7f)
            val dy = 0.02f * h * sin(phase * 0.9f + 1.3f)
            matrix.reset()
            val baseScale = maxOf(w / bw, h / bh) * scale
            matrix.setScale(baseScale, baseScale)
            // 锚点 34%/38%（原型 transform-origin）
            val tx = w * 0.34f - bw * baseScale * 0.5f + dx
            val ty = h * 0.38f - bh * baseScale * 0.5f + dy
            matrix.postTranslate(tx, ty)
            coverPaint.setShader(null)
            canvas.drawBitmap(bmp, matrix, coverPaint)
        } else {
            // 封面未就绪：深紫兜底切片
            fallbackPaint.shader = LinearGradient(
                0f, 0f, w * SPLIT_TOP, h,
                Color.rgb(58, 14, 40), Color.rgb(28, 12, 34), Shader.TileMode.CLAMP
            )
            canvas.drawPaint(fallbackPaint)
        }
        // 左缘暗纱（可读性）
        scrimPaint.shader = scrimShader
        canvas.drawRect(0f, 0f, w, h, scrimPaint)
        canvas.restore()

        // ---- ② 斜线分割（白主线呼吸辉光 + 红/青色散平行缘）----
        val breathe = 0.5f + 0.5f * sin(t / BREATH_PERIOD_S * (Math.PI * 2).toFloat())
        val offDp = resources.displayMetrics.density
        fun edgePathBy(xTopOffset: Float): Path {
            edgePath.reset()
            edgePath.moveTo(w * SPLIT_TOP + xTopOffset * offDp, 0f)
            edgePath.lineTo(w * SPLIT_BOT + xTopOffset * offDp, h)
            return edgePath
        }
        // 柔光宽带（辉光模拟）
        linePaint.color = Color.argb((26 + 22 * breathe).toInt(), 255, 255, 255)
        linePaint.strokeWidth = 9f * offDp
        canvas.drawPath(edgePathBy(0f), linePaint)
        // 主线
        linePaint.color = Color.argb((150 + 70 * breathe).toInt(), 255, 255, 255)
        linePaint.strokeWidth = 2.6f * offDp
        canvas.drawPath(edgePathBy(0f), linePaint)
        // 红青色散平行缘
        linePaint.strokeWidth = 2f * offDp
        linePaint.color = Color.argb(92, 255, 60, 110)
        canvas.drawPath(edgePathBy(-6.5f), linePaint)
        linePaint.color = Color.argb(82, 80, 220, 255)
        canvas.drawPath(edgePathBy(5.5f), linePaint)

        // ---- ③ 漂浮光斑（右侧区域，缓慢游移）----
        val oPhase = (t % ORB_PERIOD_S) / ORB_PERIOD_S * (Math.PI * 2).toFloat()
        val r1 = 150f * offDp
        val o1x = w * 0.74f + w * 0.06f * sin(oPhase)
        val o1y = h * 0.30f + h * 0.08f * sin(oPhase * 1.4f + 1f)
        orbPaint.shader = orb1
        canvas.drawCircle(o1x, o1y, r1, orbPaint)
        val r2 = 190f * offDp
        val o2x = w * 0.86f + w * 0.05f * sin(oPhase * 0.8f + 2f)
        val o2y = h * 0.68f + h * 0.10f * sin(oPhase * 1.1f + 0.5f)
        orbPaint.shader = orb2
        canvas.drawCircle(o2x, o2y, r2, orbPaint)

        if (animating && isAttachedToWindow && visibility == VISIBLE) {
            postInvalidateDelayed(33)
        }
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible) startAnim()
    }

    override fun onDetachedFromWindow() {
        animating = false
        super.onDetachedFromWindow()
    }
}
