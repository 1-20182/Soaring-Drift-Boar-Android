package com.melodyflow.app.ui.onboarding

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ObjectAnimator
import android.content.Context
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.view.Gravity
import android.view.ViewGroup
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.FrameLayout
import android.widget.TextView
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Onboarding overlay that attaches directly to the host Activity's DecorView.
 * Shows a semi-transparent scrim with cutout holes revealing the real UI beneath.
 *
 * Usage: OnboardingOverlay.show(activity) / dismiss()
 */
class OnboardingOverlay @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyle: Int = 0
) : FrameLayout(context, attrs, defStyle) {

    private val overlayView = OverlayDrawView(context)
    private val density = resources.displayMetrics.density

    private lateinit var btnSkip: TextView
    private lateinit var btnNext: TextView
    private lateinit var stepIndicator: TextView

    private var currentStep = 0
    private var onFinished: (() -> Unit)? = null
    var onPageChange: ((Int) -> Unit)? = null

    // ponytail: fractional coords for highlights — good enough for tutorial;
    // ceiling: won't perfectly match every screen/layout variation; upgrade path: resolve actual view rects at runtime
    private val steps = listOf(
        // Step 1: Welcome — no highlight, full scrim
        OnboardingStep(
            title = "欢迎来到 MelodyFlow",
            description = "你的个人音乐助手，聚合网易云和QQ音乐双平台资源。\n接下来带你快速了解核心功能。"
        ),
        // Step 2: Home — personal radio area
        OnboardingStep(
            title = "私人电台",
            description = "登录后解锁网易云和QQ音乐电台，自动推荐你喜欢的歌",
            highlight = RectF(0.06f, 0.12f, 0.94f, 0.32f),
            arrowFrom = floatArrayOf(0.5f, 0.37f),
            arrowTo = floatArrayOf(0.3f, 0.52f),
            targetPage = 0
        ),
        // Step 3: Search — search bar at top
        OnboardingStep(
            title = "全网搜索",
            description = "搜索页支持网易云和QQ音乐同步搜索，双平台结果一网打尽",
            highlight = RectF(0.06f, 0.06f, 0.94f, 0.14f),
            arrowFrom = floatArrayOf(0.5f, 0.19f),
            arrowTo = floatArrayOf(0.3f, 0.34f),
            targetPage = 1
        ),
        // Step 4: My page — login entry
        OnboardingStep(
            title = "登录账号",
            description = "登录网易云或QQ音乐，解锁收藏和电台",
            highlight = RectF(0.06f, 0.06f, 0.94f, 0.22f),
            arrowFrom = floatArrayOf(0.5f, 0.27f),
            arrowTo = floatArrayOf(0.3f, 0.42f),
            targetPage = 2
        ),
        // Step 5: Player tip — back to home
        OnboardingStep(
            title = "播放小贴士",
            description = "播放时左右滑动切换封面和歌词页\n点击右上角更多按钮可设置定时关闭\n祝你在 MelodyFlow 享受音乐！",
            targetPage = 0
        )
    )

    init {
        layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)

        // Draw view (scrim + arrow + text)
        addView(overlayView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        // Skip button — top right
        btnSkip = TextView(context).apply {
            text = "跳过"
            setTextColor(0xB0FFFFFF.toInt())
            textSize = 15f
            setPadding(32, 24, 32, 24)
            setOnClickListener { dismiss() }
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.END or Gravity.TOP
                topMargin = 48
                marginEnd = 24
            }
        }
        addView(btnSkip)

        // Step indicator — top center
        stepIndicator = TextView(context).apply {
            setTextColor(0x80FFFFFF.toInt())
            textSize = 13f
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.CENTER_HORIZONTAL or Gravity.TOP
                topMargin = 56
            }
        }
        addView(stepIndicator)

        // Next button — bottom center
        btnNext = TextView(context).apply {
            text = "下一步"
            textSize = 17f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setPadding((28 * density).toInt(), (14 * density).toInt(), (28 * density).toInt(), (14 * density).toInt())
            background = GradientDrawable().apply {
                setColor(0xCCFFFFFF.toInt())
                cornerRadius = 24f * density
            }
            setTextColor(0xFF111111.toInt())
            setOnClickListener { advanceStep() }
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM
                bottomMargin = (72 * density).toInt()
            }
        }
        addView(btnNext)

        // Start with first step
        showStep(0, animate = false)
    }

    private fun showStep(index: Int, animate: Boolean) {
        val step = steps[index]
        step.targetPage?.let { onPageChange?.invoke(it) }
        val isLast = index == steps.lastIndex

        btnNext.text = if (isLast) "开始使用" else "下一步"
        stepIndicator.text = "${index + 1} / ${steps.size}"

        if (animate) {
            val fadeOut = ObjectAnimator.ofFloat(overlayView, View.ALPHA, 1f, 0f).apply {
                duration = FADE_DURATION
                interpolator = AccelerateDecelerateInterpolator()
            }
            val fadeIn = ObjectAnimator.ofFloat(overlayView, View.ALPHA, 0f, 1f).apply {
                duration = FADE_DURATION
                interpolator = AccelerateDecelerateInterpolator()
            }
            fadeOut.addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    overlayView.setStep(step)
                    fadeIn.start()
                }
            })
            fadeOut.start()
        } else {
            overlayView.setStep(step)
        }
    }

    private fun advanceStep() {
        if (currentStep < steps.lastIndex) {
            currentStep++
            showStep(currentStep, animate = true)
        } else {
            dismiss()
        }
    }

    fun dismiss() {
        OnboardingManager.markCompleted(context)
        animate().alpha(0f).setDuration(200).withEndAction {
            (parent as? ViewGroup)?.removeView(this)
            onFinished?.invoke()
        }
    }

    fun setOnFinishedListener(listener: () -> Unit) {
        onFinished = listener
    }

    // Handle back press from host
    fun handleBack(): Boolean {
        if (currentStep > 0) {
            currentStep--
            showStep(currentStep, animate = true)
            return true
        }
        return false
    }

    companion object {
        private const val FADE_DURATION = 250L

        fun show(activity: androidx.appcompat.app.AppCompatActivity): OnboardingOverlay {
            val overlay = OnboardingOverlay(activity)
            val decorView = activity.window.decorView as ViewGroup
            decorView.addView(overlay)
            overlay.alpha = 0f
            overlay.animate().alpha(1f).setDuration(200).start()
            return overlay
        }
    }

    /**
     * Inner View that draws scrim, cutout, arrow, and text.
     * Separated from the container so we can animate it independently.
     */
    private class OverlayDrawView(context: Context) : View(context) {

        private val density = resources.displayMetrics.density

        private val scrimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xCC000000.toInt()
            style = Paint.Style.FILL
        }
        private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = 0x30FFFFFF.toInt()
        }
        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.5f * density
            color = 0xCCFFFFFF.toInt()
            pathEffect = DashPathEffect(floatArrayOf(10f * density, 5f * density), 0f)
        }
        private val arrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.5f * density
            color = Color.WHITE
            strokeCap = Paint.Cap.ROUND
            pathEffect = DashPathEffect(floatArrayOf(7f * density, 4f * density), 0f)
        }
        private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 22f * density
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        private val descPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xE0FFFFFF.toInt()
            textSize = 15f * density
        }

        private var step: OnboardingStep? = null
        private var wobbleSeed = 0L

        fun setStep(step: OnboardingStep) {
            this.step = step
            this.wobbleSeed = Random.nextLong()
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val s = step ?: return
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            val highlight = s.highlight

            if (highlight != null) {
                val rect = scaleRect(highlight, w, h)
                val rx = CORNER_RADIUS * density
                val ry = CORNER_RADIUS * density

                // Glow layers behind the hole
                val glowLayers = 3
                val glowStep = 6f * density
                for (i in glowLayers downTo 1) {
                    val inflate = glowStep * i
                    val glowRect = RectF(rect.left - inflate, rect.top - inflate, rect.right + inflate, rect.bottom + inflate)
                    glowPaint.alpha = (0x18 / i).coerceAtLeast(4)
                    canvas.drawRoundRect(glowRect, rx + inflate, ry + inflate, glowPaint)
                }

                // Scrim with hole (EVEN_ODD — transparent cutout shows real UI beneath)
                val holePath = Path().apply {
                    fillType = Path.FillType.EVEN_ODD
                    addRect(0f, 0f, w, h, Path.Direction.CW)
                    addRoundRect(rect, rx, ry, Path.Direction.CCW)
                }
                canvas.drawPath(holePath, scrimPaint)

                // Dashed border around hole
                canvas.drawRoundRect(rect, rx, ry, borderPaint)
            } else {
                // No highlight — full scrim
                canvas.drawRect(0f, 0f, w, h, scrimPaint)
            }

            // Arrow
            if (s.arrowFrom != null && s.arrowTo != null) {
                drawHandDrawnArrow(canvas, s.arrowFrom, s.arrowTo, w, h)
            }

            // Text
            drawTexts(canvas, s, w, h, highlight)
        }

        private fun scaleRect(frac: RectF, w: Float, h: Float): RectF {
            val pad = 8f * density
            return RectF(
                frac.left * w - pad, frac.top * h - pad,
                frac.right * w + pad, frac.bottom * h + pad
            )
        }

        private fun drawHandDrawnArrow(canvas: Canvas, fromFrac: FloatArray, toFrac: FloatArray, w: Float, h: Float) {
            val tipX = fromFrac[0] * w
            val tipY = fromFrac[1] * h
            val tailX = toFrac[0] * w
            val tailY = toFrac[1] * h
            val dx = tailX - tipX
            val dy = tailY - tipY
            val len = sqrt(dx * dx + dy * dy)
            if (len < 1f) return

            val midX = (tipX + tailX) / 2f
            val midY = (tipY + tailY) / 2f
            val rng = Random(wobbleSeed)
            val perpSign = if (rng.nextBoolean()) 1f else -1f
            val wobble = perpSign * len * 0.15f * (0.8f + rng.nextFloat() * 0.4f)
            val ctrlX = midX + (-dy / len) * wobble
            val ctrlY = midY + (dx / len) * wobble

            val path = Path()
            path.moveTo(tailX, tailY)
            path.quadTo(ctrlX, ctrlY, tipX, tipY)
            canvas.drawPath(path, arrowPaint)

            // Arrowhead
            val headLen = 14f * density
            val angle = Math.atan2((tipY - ctrlY).toDouble(), (tipX - ctrlX).toDouble())
            val spread = Math.toRadians(25.0)
            for (sign in floatArrayOf(-1f, 1f)) {
                val a = angle + sign * spread
                canvas.drawLine(tipX, tipY,
                    (tipX - headLen * Math.cos(a)).toFloat(),
                    (tipY - headLen * Math.sin(a)).toFloat(), arrowPaint)
            }
        }

        private fun drawTexts(canvas: Canvas, s: OnboardingStep, w: Float, h: Float, highlight: RectF?) {
            val marginX = 32f * density
            val maxWidth = w - marginX * 2
            val textTop: Float

            if (highlight != null) {
                val holeBottom = highlight.bottom * h + 8f * density + CORNER_RADIUS * density
                textTop = (holeBottom + 28f * density).coerceAtMost(h * 0.65f)
            } else {
                val totalTextHeight = estimateTextHeight(s, maxWidth)
                textTop = (h - totalTextHeight) / 2f
            }

            var curY = textTop + titlePaint.textSize
            for (line in breakText(s.title, titlePaint, maxWidth)) {
                canvas.drawText(line, marginX, curY, titlePaint)
                curY += titlePaint.textSize * 1.3f
            }

            curY += 6f * density
            for (line in breakText(s.description, descPaint, maxWidth)) {
                canvas.drawText(line, marginX, curY, descPaint)
                curY += descPaint.textSize * 1.4f
            }
        }

        private fun breakText(text: String, paint: Paint, maxWidth: Float): List<String> {
            val lines = mutableListOf<String>()
            var remaining = text
            while (remaining.isNotEmpty()) {
                val count = paint.breakText(remaining, true, maxWidth, null)
                if (count <= 0) break
                lines.add(remaining.substring(0, count))
                remaining = remaining.substring(count)
            }
            return lines
        }

        private fun estimateTextHeight(s: OnboardingStep, maxWidth: Float): Float {
            val titleLines = breakText(s.title, titlePaint, maxWidth)
            val descLines = breakText(s.description, descPaint, maxWidth)
            return titleLines.size * titlePaint.textSize * 1.3f +
                    6f * density +
                    descLines.size * descPaint.textSize * 1.4f
        }

        companion object {
            private const val CORNER_RADIUS = 16f
        }
    }
}
