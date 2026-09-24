package com.melodyflow.app.ui.soundtrail

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import androidx.core.content.ContextCompat
import com.melodyflow.app.R
import java.util.Locale
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

// ===== 1. GlowView — 卡片顶部 accent 光晕 =====

class GlowView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    var accentColor: Int = ContextCompat.getColor(context, R.color.mf_st_cyan)
        set(value) { field = value; invalidate() }

    private var animProgress = 0f

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val radius = (w * 0.6f).coerceAtLeast(h)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                w / 2f, 0f, radius,
                intArrayOf(
                    (accentColor and 0x00FFFFFF) or 0x4D000000, // 30% accent at center
                    (accentColor and 0x00FFFFFF) or 0x14000000, // 8% accent mid
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
            alpha = (100 * animProgress).toInt()
        }
        canvas.drawRect(0f, 0f, w, h, paint)
    }

    fun startAnim() {
        val anim = ValueAnimator.ofFloat(0f, 1f)
        anim.duration = 600
        anim.interpolator = AccelerateDecelerateInterpolator()
        anim.addUpdateListener { a -> animProgress = a.animatedValue as Float; invalidate() }
        anim.start()
    }
}

// ===== 2. SparklineView — 时间趋势折线 =====

class SparklineView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    var data: List<Float> = emptyList()
        set(value) { field = value; invalidate() }
    var lineColor: Int = ContextCompat.getColor(context, R.color.mf_st_champagne)
    private var animProgress = 0f

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (data.size < 2) return
        val w = width.toFloat()
        val h = height.toFloat()
        val max = data.maxOrNull() ?: 1f
        val min = data.minOrNull() ?: 0f
        val range = (max - min).coerceAtLeast(1f)
        val stepX = w / (data.size - 1)

        val path = Path()
        data.forEachIndexed { i, v ->
            val x = i * stepX
            val y = h - ((v - min) / range) * (h * 0.7f) - h * 0.15f
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }

        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = lineColor
            style = Paint.Style.STROKE
            strokeWidth = 3f
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
            alpha = (255 * animProgress).toInt()
        }
        canvas.drawPath(path, paint)

        // fill
        path.lineTo(w, h)
        path.lineTo(0f, h)
        path.close()
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = lineColor
            alpha = (30 * animProgress).toInt()
        }
        canvas.drawPath(path, fillPaint)
    }

    fun startAnim() {
        val anim = ValueAnimator.ofFloat(0f, 1f)
        anim.duration = 800
        anim.startDelay = 300
        anim.interpolator = AccelerateDecelerateInterpolator()
        anim.addUpdateListener { a -> animProgress = a.animatedValue as Float; invalidate() }
        anim.start()
    }
}

// ===== 3. HeatmapView — 7×24 听歌热力图 =====

class HeatmapView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    var hourlyData: List<Int> = List(168) { 0 }
        set(value) { field = value; invalidate() }
    var accentColor: Int = ContextCompat.getColor(context, R.color.mf_st_cyan)
    private var animProgress = 0f

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val cols = 24
        val rows = 7
        val gap = 1.5f
        val cellW = (w - gap * (cols - 1)) / cols
        val cellH = (h - gap * (rows - 1)) / rows

        val maxVal = (hourlyData.maxOrNull() ?: 1).coerceAtLeast(1)

        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        for (day in 0 until rows) {
            for (hour in 0 until cols) {
                val idx = day * cols + hour
                val value = hourlyData.getOrElse(idx) { 0 }
                val ratio = value.toFloat() / maxVal
                val cellProgress = (animProgress * cols * rows - idx).coerceIn(0f, 1f)
                val alpha = (255 * ratio * cellProgress).toInt()
                paint.color = accentColor
                paint.alpha = alpha.coerceAtLeast(8)

                val x = hour * (cellW + gap)
                val y = day * (cellH + gap)
                val rect = RectF(x, y, x + cellW, y + cellH)
                canvas.drawRoundRect(rect, 2f, 2f, paint)
            }
        }
    }

    fun startAnim() {
        animProgress = 0f
        val anim = ValueAnimator.ofFloat(0f, 1.5f)
        anim.duration = 1000
        anim.startDelay = 200
        anim.interpolator = AccelerateDecelerateInterpolator()
        anim.addUpdateListener { a -> animProgress = a.animatedValue as Float; invalidate() }
        anim.start()
    }
}

// ===== 4. DonutView — 曲风分布甜甜圈 =====

class DonutView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    data class Segment(val name: String, val value: Int, val color: Int)

    var segments: List<Segment> = emptyList()
        set(value) { field = value; invalidate() }
    private var animProgress = 0f

    private val colors = intArrayOf(
        ContextCompat.getColor(context, R.color.mf_st_cyan),
        ContextCompat.getColor(context, R.color.mf_st_champagne),
        ContextCompat.getColor(context, R.color.mf_st_purple),
        ContextCompat.getColor(context, R.color.mf_st_blue),
        ContextCompat.getColor(context, R.color.overlay_text_dim)
    )

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (segments.isEmpty()) return
        val cx = width / 2f
        val cy = height / 2f
        val outerR = min(cx, cy) * 0.85f
        val innerR = outerR * 0.6f
        val total = segments.sumOf { it.value }.coerceAtLeast(1)

        var startAngle = -90f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

        segments.forEachIndexed { i, seg ->
            val sweep = (seg.value.toFloat() / total) * 360f * animProgress
            val color = colors.getOrElse(i) { colors.last() }
            paint.color = color
            val rect = RectF(cx - outerR, cy - outerR, cx + outerR, cy + outerR)
            val innerRect = RectF(cx - innerR, cy - innerR, cx + innerR, cy + innerR)

            val path = Path()
            path.arcTo(rect, startAngle, sweep)
            path.arcTo(innerRect, startAngle + sweep, -sweep)
            path.close()
            canvas.drawPath(path, paint)
            startAngle += (seg.value.toFloat() / total) * 360f
        }

        // center text — top genre
        if (animProgress > 0.8f && segments.isNotEmpty()) {
            val topPct = (segments[0].value.toFloat() / total * 100).toInt()
            val textAlpha = ((animProgress - 0.8f) / 0.2f * 255).toInt().coerceIn(0, 255)
            paint.color = ContextCompat.getColor(context, R.color.mf_st_champagne)
            paint.alpha = textAlpha
            paint.textSize = 14f
            paint.textAlign = Paint.Align.CENTER
            canvas.drawText(segments[0].name, cx, cy - 6f, paint)
            paint.color = Color.WHITE
            paint.alpha = textAlpha
            paint.textSize = 22f
            canvas.drawText("${topPct}%", cx, cy + 18f, paint)
        }
    }

    fun startAnim() {
        animProgress = 0f
        val anim = ValueAnimator.ofFloat(0f, 1f)
        anim.duration = 900
        anim.startDelay = 300
        anim.interpolator = AccelerateDecelerateInterpolator()
        anim.addUpdateListener { a -> animProgress = a.animatedValue as Float; invalidate() }
        anim.start()
    }
}

// ===== 5. HourCircleView — 24h 时钟 =====

class HourCircleView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    var peakHour: Int = 1
        set(value) { field = value; invalidate() }
    var peakMinute: Int = 24
        set(value) { field = value; invalidate() }
    var accentColor: Int = ContextCompat.getColor(context, R.color.mf_st_purple)
    private var animProgress = 0f

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val r = min(cx, cy) * 0.85f

        val peakDeg = ((peakHour + peakMinute / 60f) / 24f) * 360f
        val arcStart = (peakDeg - 15f).coerceAtLeast(0f)
        val arcEnd = (peakDeg + 15f).coerceAtMost(360f)

        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

        // background ring
        paint.color = Color.argb(13, 255, 255, 255)
        val rect = RectF(cx - r, cy - r, cx + r, cy + r)
        canvas.drawArc(rect, 0f, 360f * animProgress, true, paint)

        // peak arc
        paint.color = accentColor
        paint.alpha = (255 * animProgress).toInt()
        canvas.drawArc(rect, arcStart * animProgress, (arcEnd - arcStart) * animProgress, true, paint)

        // inner circle (cutout)
        paint.color = ContextCompat.getColor(context, R.color.mf_surface_dark)
        paint.alpha = 255
        val innerR = r * 0.75f
        canvas.drawCircle(cx, cy, innerR, paint)

        // markers
        paint.textSize = 10f
        paint.color = ContextCompat.getColor(context, R.color.overlay_text_dim)
        paint.textAlign = Paint.Align.CENTER
        val markers = arrayOf("0", "6", "12", "18")
        val markerAngles = floatArrayOf(0f, 90f, 180f, 270f)
        for (i in markers.indices) {
            val angle = Math.toRadians(markerAngles[i].toDouble() - 90)
            val mx = cx + cos(angle).toFloat() * (r + 14f)
            val my = cy + sin(angle).toFloat() * (r + 14f)
            canvas.drawText(markers[i], mx, my + 4f, paint)
        }

        // center time
        if (animProgress > 0.6f) {
            val textAlpha = ((animProgress - 0.6f) / 0.4f * 255).toInt().coerceIn(0, 255)
            paint.color = accentColor
            paint.alpha = textAlpha
            paint.textSize = 26f
            val timeStr = String.format(Locale.getDefault(), "%02d:%02d", peakHour, peakMinute)
            canvas.drawText(timeStr, cx, cy + 8f, paint)
        }
    }

    fun startAnim() {
        animProgress = 0f
        val anim = ValueAnimator.ofFloat(0f, 1f)
        anim.duration = 800
        anim.startDelay = 200
        anim.interpolator = AccelerateDecelerateInterpolator()
        anim.addUpdateListener { a -> animProgress = a.animatedValue as Float; invalidate() }
        anim.start()
    }
}

// ===== 6. RadarView — 性格雷达图 =====

class RadarView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    var values: List<Float> = List(6) { 0.5f }
        set(value) { field = value; invalidate() }
    var labels: List<String> = listOf("沉稳", "活力", "治愈", "激昂", "浪漫", "忧伤")
    private var animProgress = 0f

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val maxR = min(cx, cy) * 0.72f
        val n = 6
        val angles = FloatArray(n) { i -> -90f + i * 360f / n }

        val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        // grid hexagons
        paint.style = Paint.Style.STROKE
        paint.color = Color.argb(20, 255, 255, 255)
        paint.strokeWidth = 1f
        for (layer in 1..3) {
            val r = maxR * layer / 3f
            val path = Path()
            for (i in 0 until n) {
                val angle = Math.toRadians(angles[i].toDouble())
                val x = cx + cos(angle).toFloat() * r
                val y = cy + sin(angle).toFloat() * r
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
            canvas.drawPath(path, paint)
        }

        // axis lines
        paint.color = Color.argb(15, 255, 255, 255)
        for (i in 0 until n) {
            val angle = Math.toRadians(angles[i].toDouble())
            canvas.drawLine(cx, cy,
                cx + cos(angle).toFloat() * maxR,
                cy + sin(angle).toFloat() * maxR, paint)
        }

        // labels
        paint.textSize = 11f
        paint.color = ContextCompat.getColor(context, R.color.overlay_text_dim)
        paint.textAlign = Paint.Align.CENTER
        for (i in 0 until n) {
            val angle = Math.toRadians(angles[i].toDouble())
            val lx = cx + cos(angle).toFloat() * (maxR + 18f)
            val ly = cy + sin(angle).toFloat() * (maxR + 18f)
            canvas.drawText(labels[i], lx, ly + 4f, paint)
        }

        // data polygon
        if (animProgress > 0) {
            val pts = FloatArray(n * 2)
            for (i in 0 until n) {
                val angle = Math.toRadians(angles[i].toDouble())
                val r = maxR * values.getOrElse(i) { 0.5f } * animProgress
                pts[i * 2] = cx + cos(angle).toFloat() * r
                pts[i * 2 + 1] = cy + sin(angle).toFloat() * r
            }

            // fill
            val fillPath = Path()
            for (i in 0 until n) {
                if (i == 0) fillPath.moveTo(pts[i * 2], pts[i * 2 + 1])
                else fillPath.lineTo(pts[i * 2], pts[i * 2 + 1])
            }
            fillPath.close()
            paint.style = Paint.Style.FILL
            paint.color = Color.argb(70, 0, 245, 212)
            canvas.drawPath(fillPath, paint)

            // stroke
            paint.style = Paint.Style.STROKE
            paint.color = ContextCompat.getColor(context, R.color.mf_st_cyan)
            paint.strokeWidth = 2f
            canvas.drawPath(fillPath, paint)

            // dots
            paint.style = Paint.Style.FILL
            paint.color = Color.WHITE
            for (i in 0 until n) {
                canvas.drawCircle(pts[i * 2], pts[i * 2 + 1], 3f, paint)
            }
        }
    }

    fun startAnim() {
        animProgress = 0f
        val anim = ValueAnimator.ofFloat(0f, 1f)
        anim.duration = 800
        anim.startDelay = 300
        anim.interpolator = AccelerateDecelerateInterpolator()
        anim.addUpdateListener { a -> animProgress = a.animatedValue as Float; invalidate() }
        anim.start()
    }
}

// ===== 7. DailyChartView — 每日/每月听歌柱状图 (NEW) =====

class DailyChartView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    var values: List<Float> = emptyList()
        set(value) { field = value; invalidate() }
    var labels: List<String>? = null
        set(value) { field = value; invalidate() }
    var peakIdx: Int = 0
        set(value) { field = value; invalidate() }
    var accentColor: Int = ContextCompat.getColor(context, R.color.mf_st_cyan)
        set(value) { field = value; invalidate() }
    private var animProgress = 0f

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (values.isEmpty()) return
        val w = width.toFloat()
        val h = height.toFloat()
        val n = values.size
        val max = values.maxOrNull() ?: 1f
        val gap = if (n > 15) 2f else if (n > 7) 4f else 8f
        val barW = (w - gap * (n - 1)) / n
        val chartH = h * 0.65f
        val baseY = h * 0.78f

        val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        // baseline
        paint.color = Color.argb(15, 255, 255, 255)
        paint.strokeWidth = 1f
        canvas.drawLine(0f, baseY, w, baseY, paint)

        values.forEachIndexed { i, v ->
            val delay = i * 0.03f
            val barProgress = ((animProgress - delay) / 0.4f).coerceIn(0f, 1f)
            val eased = 1f - (1f - barProgress).let { it * it * it }
            val barH = (v / max) * chartH * eased
            val x = i * (barW + gap)
            val y = baseY - barH
            val isPeak = i == peakIdx

            // bar gradient
            val grad = LinearGradient(x, y, x, baseY,
                if (isPeak) Color.WHITE else accentColor,
                Color.argb(40, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor)),
                Shader.TileMode.CLAMP)
            paint.shader = grad
            paint.alpha = if (isPeak) 255 else 180

            // rounded top bar
            val r = min(barW / 3f, 4f)
            if (barH > r) {
                val rect = RectF(x, y, x + barW, baseY)
                canvas.drawRoundRect(rect, r, r, paint)
            } else if (barH > 0) {
                canvas.drawRect(x, baseY - barH, x + barW, baseY, paint)
            }
            paint.shader = null

            // peak dot
            if (isPeak && barProgress > 0.5f) {
                val dotAlpha = ((barProgress - 0.5f) / 0.5f * 230).toInt().coerceIn(0, 230)
                paint.color = Color.WHITE
                paint.alpha = dotAlpha
                canvas.drawCircle(x + barW / 2f, y - 8f, 2.5f, paint)
            }

            // labels
            val lbls = labels
            if (lbls != null && i < lbls.size) {
                paint.color = if (isPeak) Color.WHITE else ContextCompat.getColor(context, R.color.overlay_text_dim)
                paint.textSize = 9f
                paint.textAlign = Paint.Align.CENTER
                paint.alpha = if (isPeak) 255 else 140
                canvas.drawText(lbls[i], x + barW / 2f, h - 4f, paint)
            } else if (n <= 31 && (i % 5 == 0 || i == n - 1)) {
                paint.color = ContextCompat.getColor(context, R.color.overlay_text_dim)
                paint.textSize = 8f
                paint.textAlign = Paint.Align.CENTER
                canvas.drawText("${i + 1}", x + barW / 2f, h - 4f, paint)
            }
        }
    }

    fun startAnim() {
        animProgress = 0f
        val anim = ValueAnimator.ofFloat(0f, 1f)
        anim.duration = 1200
        anim.startDelay = 200
        anim.interpolator = AccelerateDecelerateInterpolator()
        anim.addUpdateListener { a -> animProgress = a.animatedValue as Float; invalidate() }
        anim.start()
    }
}

// ===== 8. AmbientParticleView — 环境粒子背景 (NEW) =====

class AmbientParticleView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    data class Particle(
        var x: Float, var y: Float,
        var vx: Float, var vy: Float,
        var size: Float, var alpha: Float,
        var twinkle: Float, var twinkleSpeed: Float,
        var color: Int
    )

    private val particles = mutableListOf<Particle>()
    private var lastTime = 0L
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    private val particleColors = intArrayOf(
        ContextCompat.getColor(context, R.color.mf_st_cyan),
        ContextCompat.getColor(context, R.color.mf_st_purple),
        ContextCompat.getColor(context, R.color.mf_st_champagne)
    )

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && h > 0 && particles.isEmpty()) {
            repeat(50) { i ->
                particles.add(Particle(
                    x = (i * 37 % w).toFloat(),
                    y = (i * 53 % h).toFloat(),
                    vx = ((i % 5) - 2) * 0.15f,
                    vy = ((i % 3) - 1) * 0.1f,
                    size = 0.5f + (i % 3) * 0.5f,
                    alpha = 0.1f + (i % 4) * 0.08f,
                    twinkle = (i * 0.7f).toFloat(),
                    twinkleSpeed = 0.0005f + (i % 5) * 0.0003f,
                    color = particleColors[i % 3]
                ))
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val now = System.currentTimeMillis()
        if (lastTime == 0L) lastTime = now
        val dt = (now - lastTime).coerceAtMost(50)
        lastTime = now

        val w = width.toFloat()
        val h = height.toFloat()

        for (p in particles) {
            p.x += p.vx * dt * 0.06f
            p.y += p.vy * dt * 0.06f
            if (p.x < 0) p.x = w
            if (p.x > w) p.x = 0f
            if (p.y < 0) p.y = h
            if (p.y > h) p.y = 0f

            val tw = 0.5f + 0.5f * sin(now * p.twinkleSpeed + p.twinkle)
            paint.color = p.color
            paint.alpha = (p.alpha * tw * 255).toInt()
            canvas.drawCircle(p.x, p.y, p.size, paint)
        }

        invalidate()
    }
}
