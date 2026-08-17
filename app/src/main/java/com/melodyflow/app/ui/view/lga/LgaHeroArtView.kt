package com.melodyflow.app.ui.view.lga

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import androidx.core.content.ContextCompat
import com.melodyflow.app.R

/**
 * 原型 #s1 .hero-art（124 x 88dp）严格复刻：
 *   - 右侧 80dp 黑胶自转（--dur-loop-vinyl 12000ms，linear infinite；暂停保留角度）
 *   - 左侧 88dp 方形封面（radius-lg 16dp）盖在黑胶之上
 *   - 黑胶：同心纹路 + 左上高光 + 中心极光标签
 *
 * 无封面时用极光渐变占位（对应原型 .cv1 --cvg）。
 */
class LgaHeroArtView @JvmOverloads constructor(
    ctx: Context,
    attrs: AttributeSet? = null,
    defStyle: Int = 0
) : View(ctx, attrs, defStyle) {

    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = v * density

    private val discPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val groovePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1f)
        color = 0x0EFFFFFF
    }
    private val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val labelRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(2f)
        color = 0x47FFFFFF
    }
    private val coverPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val coverRect = RectF()

    private var rotation1 = 0f
    private var coverBitmap: Bitmap? = null
    private var spinner: ValueAnimator? = null

    private val brandDeep = ContextCompat.getColor(context, R.color.lga_brand_primary_deep)
    private val textPrimary = ContextCompat.getColor(context, R.color.lga_text_primary)
    private val auroraStart = ContextCompat.getColor(context, R.color.lga_grad_aurora_start)
    private val auroraCenter = ContextCompat.getColor(context, R.color.lga_grad_aurora_center)
    private val auroraEnd = ContextCompat.getColor(context, R.color.lga_grad_aurora_end)

    /** 播放中才转（DESIGN.md §6 L4：循环层仅在「播放中」启用） */
    var isPlaying: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            if (value) startSpin() else stopSpin()
        }

    fun setCover(bmp: Bitmap?) {
        coverBitmap = bmp
        coverPaint.shader = null
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = resolveSize(dp(124f).toInt(), widthMeasureSpec)
        val h = resolveSize(dp(88f).toInt(), heightMeasureSpec)
        setMeasuredDimension(w, h)
    }

    override fun onDraw(canvas: Canvas) {
        val h = height.toFloat()
        val w = width.toFloat()
        val discSize = dp(80f)
        val discCx = w - discSize / 2f
        val discCy = h / 2f
        val discR = discSize / 2f

        // ---- 黑胶盘体：中心 brand-primary-deep → 边缘 text-primary ----
        if (discPaint.shader == null) {
            discPaint.shader = RadialGradient(
                discCx, discCy, discR,
                intArrayOf(brandDeep, textPrimary),
                floatArrayOf(0f, 0.6f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.save()
        canvas.rotate(rotation1, discCx, discCy)
        canvas.drawCircle(discCx, discCy, discR, discPaint)

        // 同心纹路（repeating-radial-gradient 近似：每 4dp 一圈）
        var r = discR - dp(3f)
        while (r > discR * 0.28f) {
            canvas.drawCircle(discCx, discCy, r, groovePaint)
            r -= dp(4f)
        }

        // 左上 34%/26% 位置高光
        if (highlightPaint.shader == null) {
            highlightPaint.shader = RadialGradient(
                discCx - discR * 0.32f, discCy - discR * 0.48f, discR * 0.9f,
                intArrayOf(0x2EFFFFFF, 0x00FFFFFF),
                floatArrayOf(0f, 0.44f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(discCx, discCy, discR, highlightPaint)

        // 中心标签：极光渐变 + 内高光环
        val labelR = discR * 0.26f
        if (labelPaint.shader == null) {
            labelPaint.shader = LinearGradient(
                discCx - labelR, discCy - labelR, discCx + labelR, discCy + labelR,
                intArrayOf(auroraStart, auroraCenter, auroraEnd),
                floatArrayOf(0f, 0.46f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(discCx, discCy, labelR, labelPaint)
        canvas.drawCircle(discCx, discCy, labelR - dp(1f), labelRingPaint)
        canvas.restore()

        // ---- 方形封面（88dp，左对齐，圆角 16dp）----
        val coverSize = dp(88f)
        coverRect.set(0f, (h - coverSize) / 2f, coverSize, (h + coverSize) / 2f)
        val bmp = coverBitmap
        if (bmp != null && !bmp.isRecycled) {
            if (coverPaint.shader == null) {
                val shader = BitmapShader(bmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
                val scale = maxOf(coverSize / bmp.width, coverSize / bmp.height)
                shader.setLocalMatrix(Matrix().apply {
                    setScale(scale, scale)
                    postTranslate(
                        coverRect.left - (bmp.width * scale - coverSize) / 2f,
                        coverRect.top - (bmp.height * scale - coverSize) / 2f
                    )
                })
                coverPaint.shader = shader
            }
        } else if (coverPaint.shader == null) {
            coverPaint.shader = LinearGradient(
                coverRect.left, coverRect.top, coverRect.right, coverRect.bottom,
                intArrayOf(auroraStart, auroraCenter, auroraEnd),
                floatArrayOf(0f, 0.48f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        val radius = dp(16f)
        canvas.drawRoundRect(coverRect, radius, radius, coverPaint)
    }

    private fun startSpin() {
        if (spinner?.isRunning == true) return
        // --dur-loop-vinyl 12000ms 转一圈；从当前角度续转，不跳变
        spinner = ValueAnimator.ofFloat(0f, 360f).apply {
            duration = 12_000L
            interpolator = LinearInterpolator()
            repeatCount = ValueAnimator.INFINITE
            val base = rotation1
            addUpdateListener {
                rotation1 = (base + it.animatedValue as Float) % 360f
                invalidate()
            }
            start()
        }
    }

    private fun stopSpin() {
        spinner?.cancel()
        spinner = null
    }

    override fun onDetachedFromWindow() {
        stopSpin()
        super.onDetachedFromWindow()
    }
}
