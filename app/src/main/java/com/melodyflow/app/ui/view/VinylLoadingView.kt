package com.melodyflow.app.ui.view

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import androidx.core.content.withStyledAttributes
import com.melodyflow.app.R
import com.melodyflow.app.ui.view.lga.LgaMotion
import kotlin.math.min

/**
 * VinylLoadingView —— XML 侧音乐主题加载动画（统一替换 Material CircularProgressIndicator）。
 *
 * 双模式：
 *  - 不确定进度（默认，indeterminate=true）：黑胶唱片持续旋转 + 高光弧指示方向。
 *  - 确定进度（determinate，indeterminate=false）：静止唱片 + 进度弧（[setProgress] 0..100）。
 *
 * 设计红线：
 *  - 轻量 / GPU 友好：纯 Canvas 绘制，无 Bitmap、无每帧对象分配（Paint 复用）。
 *  - 自驱 [ValueAnimator] 仅在 indeterminate + 可见 + 未开启「减弱动效」时运行；
 *    onDetachedFromWindow / GONE 立即停驱动，零后台空转。
 *  - 颜色：[vlv_color]（默认品牌紫），进度弧/高光均取自该色。
 *  - 尊重 [LgaMotion.loopMotionOff]：减弱动效时静止显示底盘，不旋转。
 *
 * 消费方：RecognizerFragment（录音/识别加载）、DownloadManagerActivity（下载进度环）。
 */
class VinylLoadingView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var indeterminate = true
    private var accent = DEFAULT_ACCENT
    private var rotation = 0f
    private var progress = 0 // 0..100（determinate）

    private val paintFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val paintStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val bounds = RectF()

    private var animator: ValueAnimator? = null

    init {
        context.withStyledAttributes(attrs, R.styleable.VinylLoadingView) {
            indeterminate = getBoolean(R.styleable.VinylLoadingView_vlv_indeterminate, true)
            accent = getColor(R.styleable.VinylLoadingView_vlv_color, DEFAULT_ACCENT)
        }
    }

    fun setIndeterminate(v: Boolean) {
        if (indeterminate == v) return
        indeterminate = v
        updateRunning()
        invalidate()
    }

    fun isIndeterminate() = indeterminate

    fun setAccentColor(color: Int) {
        accent = color
        invalidate()
    }

    fun setProgress(p: Int) {
        progress = p.coerceIn(0, 100)
        invalidate()
    }

    fun getProgress() = progress

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        updateRunning()
    }

    override fun onDetachedFromWindow() {
        stopAnim()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changed: View, visibility: Int) {
        super.onVisibilityChanged(changed, visibility)
        if (changed === this) updateRunning()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val r = min(w, h) / 2f * 0.92f
        bounds.set(w / 2f - r, h / 2f - r, w / 2f + r, h / 2f + r)
    }

    private fun shouldSpin() =
        indeterminate && visibility == VISIBLE && !LgaMotion.loopMotionOff(context)

    private fun updateRunning() {
        if (shouldSpin()) startAnim() else stopAnim()
    }

    private fun startAnim() {
        if (animator != null) return
        animator = ValueAnimator.ofFloat(0f, 360f).apply {
            duration = SPIN_DURATION
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                rotation = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun stopAnim() {
        animator?.cancel()
        animator = null
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val cx = bounds.centerX()
        val cy = bounds.centerY()
        val r = bounds.width() / 2f
        val sw = maxOf(2f, r * 0.13f)

        // 底盘（半透明）
        paintFill.color = accent
        paintFill.alpha = 0x30
        canvas.drawCircle(cx, cy, r, paintFill)

        if (indeterminate) {
            canvas.save()
            canvas.rotate(rotation, cx, cy)
            // 同心纹路
            paintStroke.color = accent
            paintStroke.alpha = 0x38
            paintStroke.strokeWidth = sw * 0.45f
            for (i in 1..5) {
                canvas.drawCircle(cx, cy, r * (i / 6.5f), paintStroke)
            }
            // 高光弧（指示旋转）
            paintStroke.color = accent
            paintStroke.alpha = 0xFF
            paintStroke.strokeWidth = sw
            canvas.drawArc(bounds, -25f, 130f, false, paintStroke)
            canvas.restore()
        } else {
            // 确定进度弧
            paintStroke.color = accent
            paintStroke.alpha = 0xFF
            paintStroke.strokeWidth = sw
            canvas.drawArc(bounds, -90f, 360f * progress / 100f, false, paintStroke)
        }

        // 中心标签（不旋转）
        paintFill.color = accent
        paintFill.alpha = 0xDD
        canvas.drawCircle(cx, cy, r * 0.30f, paintFill)
        // 中心孔（浅色）
        paintFill.color = 0xFFFFFFFF.toInt()
        paintFill.alpha = 0xEE
        canvas.drawCircle(cx, cy, r * 0.09f, paintFill)
    }

    private companion object {
        const val DEFAULT_ACCENT = 0xFF7A63C4.toInt()
        const val SPIN_DURATION = 1100L
    }
}
