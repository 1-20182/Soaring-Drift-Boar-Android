package com.melodyflow.app.ui.view

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat
import com.melodyflow.app.R
import kotlin.math.PI
import kotlin.math.cos

/**
 * ponytail: 渐弱曲线自定义 View — 可拖动渐弱起点虚线调整渐弱时长。
 * 余弦 S 曲线 vol=100*(0.5-0.5*cos(π*t))，t=剩余比例(r/fadeSeconds)。
 * 拖动: 触摸渐弱起点虚线附近可左右拖动，调整 fadeSeconds（5~120s）。
 * 回调: onFadeDurationChanged 通知 Activity 持久化。
 */
class FadeCurveView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyle: Int = 0
) : View(context, attrs, defStyle) {

    companion object {
        private const val MIN_FADE_SECONDS = 5
        private const val MAX_FADE_SECONDS = 120
        private const val STEP_R = 6
        private const val TOUCH_SLOP_DP = 24f
    }

    var fadeSeconds: Int = 30
        private set

    private var totalSeconds = 30 * 60
    private var remainingSeconds = 30 * 60

    var onFadeDurationChanged: ((seconds: Int) -> Unit)? = null

    private val dens by lazy { resources.displayMetrics.density }
    private val accentColor by lazy { ContextCompat.getColor(context, R.color.mf_accent) }
    private val primaryColor by lazy { ContextCompat.getColor(context, R.color.mf_primary) }
    private val champagneColor by lazy { ContextCompat.getColor(context, R.color.mf_champagne) }
    private val champagneDeep by lazy { ContextCompat.getColor(context, R.color.mf_champagne_deep) }
    private val textSecondary by lazy { ContextCompat.getColor(context, R.color.mf_text_secondary) }

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f
        color = (primaryColor and 0x00FFFFFF) or 0x146750A4
    }
    private val axisLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 10f * dens
        color = (textSecondary and 0x00FFFFFF) or 0xF249454F.toInt()
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val curvePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.5f * dens
        strokeJoin = Paint.Join.ROUND
        color = accentColor
    }
    private val dashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * dens
        color = (champagneColor and 0x00FFFFFF) or 0xBFD4A853.toInt()
        pathEffect = DashPathEffect(floatArrayOf(3f * dens, 4f * dens), 0f)
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accentColor }
    private val dotWhitePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
    private val dotPrimaryPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = primaryColor }
    private val progressLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = 1f
        color = (primaryColor and 0x00FFFFFF) or 0x596750A4
    }
    private val regionLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 9f * dens
        color = (champagneDeep and 0x00FFFFFF) or 0xF29A6F2C.toInt()
    }
    // ponytail: 拖动手柄放大圆的画笔（白色描边 + accent 填充），比静态端点更大更醒目
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accentColor }
    private val handleStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * dens
        color = 0xFFFFFFFF.toInt()
    }

    private var isDragging = false

    // 缓存布局参数，onDraw 和 onTouchEvent 共用
    private var padL = 0f; private var padR = 0f; private var padT = 0f; private var padB = 0f
    private var cw = 0f; private var ch = 0f
    private var layoutReady = false

    fun setFadeSeconds(sec: Int) {
        fadeSeconds = sec.coerceIn(MIN_FADE_SECONDS, MAX_FADE_SECONDS)
        invalidate()
    }

    fun setTotalSeconds(sec: Int) {
        totalSeconds = sec.coerceAtLeast(MIN_FADE_SECONDS)
        invalidate()
    }

    fun setRemainingSeconds(sec: Int) {
        remainingSeconds = sec.coerceIn(0, totalSeconds)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        padL = 36f * dens
        padR = 14f * dens
        padT = 22f * dens  // ponytail: 增大顶部留白，避免"渐弱区"标签与手柄重叠
        padB = 28f * dens
        cw = (w - padL - padR).coerceAtLeast(1f)
        ch = (h - padT - padB).coerceAtLeast(1f)
        layoutReady = true

        val fadeStartX = fadeStartX()

        val yFor = { p: Float -> padT + ch * (1 - p / 100f) }
        val xFor = { r: Int ->
            if (r >= fadeSeconds) {
                val t = (totalSeconds - r).toFloat() / (totalSeconds - fadeSeconds).coerceAtLeast(1)
                padL + (fadeStartX - padL) * t
            } else {
                val t2 = (fadeSeconds - r).toFloat() / fadeSeconds.coerceAtLeast(1)
                fadeStartX + (padL + cw - fadeStartX) * t2
            }
        }

        // 网格线
        listOf(0f, 25f, 50f, 75f, 100f).forEach { p ->
            val y = yFor(p)
            canvas.drawLine(padL, y, padL + cw, y, gridPaint)
        }

        // Y 轴 % 标签
        axisLabelPaint.textAlign = Paint.Align.RIGHT
        val labelFm = axisLabelPaint.fontMetrics
        listOf(100f, 50f, 0f).forEach { p ->
            val centerY = yFor(p) - (labelFm.ascent + labelFm.descent) / 2f
            canvas.drawText("${p.toInt()}%", padL - 7f * dens, centerY, axisLabelPaint)
        }

        // 渐变填充区域
        val grad = LinearGradient(
            0f, padT, 0f, padT + ch,
            (accentColor and 0x00FFFFFF) or 0x6600B89A,
            (accentColor and 0x00FFFFFF) or 0x0A00B89A,
            Shader.TileMode.CLAMP
        )
        fillPaint.shader = grad
        val fillPath = Path().apply {
            moveTo(padL, yFor(100f))
            var r = totalSeconds
            while (r >= 0) {
                lineTo(xFor(r), yFor(volFor(r)))
                r -= STEP_R
            }
            lineTo(padL + cw, yFor(0f))
            lineTo(padL, yFor(0f))
            close()
        }
        canvas.drawPath(fillPath, fillPaint)
        fillPaint.shader = null

        // 曲线描边
        val curvePath = Path().apply {
            moveTo(padL, yFor(100f))
            var r = totalSeconds
            while (r >= 0) {
                lineTo(xFor(r), yFor(volFor(r)))
                r -= STEP_R
            }
        }
        canvas.drawPath(curvePath, curvePaint)

        // 渐弱起点虚线
        canvas.drawLine(fadeStartX, padT, fadeStartX, padT + ch, dashPaint)

        // 端点：渐弱起点（可拖动手柄）+ 终点
        val handleRadius = if (isDragging) 7f * dens else 5f * dens
        canvas.drawCircle(fadeStartX, yFor(100f), handleRadius, handlePaint)
        canvas.drawCircle(fadeStartX, yFor(100f), handleRadius, handleStrokePaint)
        canvas.drawCircle(padL + cw, yFor(0f), 3.5f * dens, dotPaint)

        // 当前进度点
        val px = xFor(remainingSeconds)
        val py = yFor(volFor(remainingSeconds))
        canvas.drawLine(px, padT, px, padT + ch, progressLinePaint)
        canvas.drawCircle(px, py, 5f * dens, dotWhitePaint)
        canvas.drawCircle(px, py, 3f * dens, dotPrimaryPaint)

        // X 轴时间标签 — 避免重叠：仅在有足够间距时显示中间标签
        val xLabelY = padT + ch + 8f * dens - labelFm.ascent
        val minLabelGap = 40f * dens  // ponytail: 两个标签间最小间距
        axisLabelPaint.textAlign = Paint.Align.LEFT
        canvas.drawText(fmtTime(totalSeconds), padL, xLabelY, axisLabelPaint)
        // ponytail: 中间标签（渐弱起点时间）仅在距左右标签足够远时显示
        val fadeXLabel = fadeStartX
        if (fadeXLabel - padL > minLabelGap && padL + cw - fadeXLabel > minLabelGap) {
            axisLabelPaint.textAlign = Paint.Align.CENTER
            canvas.drawText(fmtTime(fadeSeconds), fadeXLabel, xLabelY, axisLabelPaint)
        }
        axisLabelPaint.textAlign = Paint.Align.RIGHT
        canvas.drawText("0:00", padL + cw, xLabelY, axisLabelPaint)

        // 渐弱区标签 — 放在渐弱区域中下方而非顶部，避免与手柄重叠
        regionLabelPaint.textAlign = Paint.Align.CENTER
        val regionCenterX = (fadeStartX + padL + cw) / 2f
        // ponytail: 标签放在渐弱区中间高度（Y=30%），而非顶部
        val regionY = yFor(30f)
        // 仅当渐弱区域宽度足够时显示标签
        val fadeRegionWidth = padL + cw - fadeStartX
        if (fadeRegionWidth > 50f * dens) {
            val regionFm = regionLabelPaint.fontMetrics
            canvas.drawText("渐弱区", regionCenterX, regionY - (regionFm.ascent + regionFm.descent) / 2f, regionLabelPaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!layoutReady) return false
        val fsx = fadeStartX()
        val slop = TOUCH_SLOP_DP * dens

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // ponytail: 触摸渐弱起点虚线附近（±slop 像素）或渐弱区域内任意位置开始拖动
                val inChart = event.y >= padT && event.y <= padT + ch
                val nearLine = kotlin.math.abs(event.x - fsx) <= slop
                val inFadeRegion = event.x >= fsx - slop && event.x <= padL + cw
                if (inChart && (nearLine || inFadeRegion)) {
                    isDragging = true
                    parent.requestDisallowInterceptTouchEvent(true)
                    // ponytail: 立即将触摸位置映射为渐弱时长，实现「点到哪拖到哪」
                    updateFadeFromX(event.x)
                    invalidate()
                    return true
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (isDragging) {
                    updateFadeFromX(event.x)
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (isDragging) {
                    isDragging = false
                    invalidate()
                    return true
                }
            }
        }
        return super.onTouchEvent(event)
    }

    /** 将 X 坐标映射为 fadeSeconds 并更新 */
    private fun updateFadeFromX(touchX: Float) {
        val ratio = ((touchX - padL) / cw).coerceIn(0.05f, 0.95f)
        val newFade = ((1f - ratio) * totalSeconds).toInt()
            .coerceIn(MIN_FADE_SECONDS, minOf(MAX_FADE_SECONDS, totalSeconds / 2))
        if (newFade != fadeSeconds) {
            fadeSeconds = newFade
            onFadeDurationChanged?.invoke(fadeSeconds)
            invalidate()
        }
    }

    /** 渐弱起点虚线的 X 坐标，基于 fadeSeconds 占 totalSeconds 的比例 */
    private fun fadeStartX(): Float {
        val ratio = 1f - fadeSeconds.toFloat() / totalSeconds.coerceAtLeast(1)
        return padL + cw * ratio.coerceIn(0.05f, 0.95f)
    }

    private fun volFor(r: Int): Float {
        if (r >= fadeSeconds) return 100f
        if (r <= 0) return 0f
        val t = r.toFloat() / fadeSeconds
        return 100f * (0.5 - 0.5 * cos(PI * t)).toFloat()
    }

    private fun fmtTime(sec: Int): String {
        val m = sec / 60
        val s = sec % 60
        return "%d:%02d".format(m, s)
    }
}
