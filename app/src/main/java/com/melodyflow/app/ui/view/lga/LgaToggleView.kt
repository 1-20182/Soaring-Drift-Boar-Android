package com.melodyflow.app.ui.view.lga

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat
import com.melodyflow.app.R

/**
 * iOS 风自定义 Toggle（N6 / 6.5 / 6.6，P0-22）：旋钮 spring-bouncy 滑动 + 轨道变色 +
 * 开启发光 + **按压 scaleX 1.18 挤压形变**（拟物手感）。
 *
 * API 与原生 Switch 对齐（isChecked / setOnCheckedChangeListener），SettingsActivity 业务逻辑零改。
 * 零新依赖：旋钮弹簧用 lga_ease_spring_bouncy cubic-bezier 近似 Compose spring()。
 */
class LgaToggleView @JvmOverloads constructor(
    ctx: Context,
    attrs: AttributeSet? = null,
    defStyle: Int = 0
) : View(ctx, attrs, defStyle) {

    /** 真实勾选态后备字段（属性 setter 需要在赋值前后做动画/通知，故显式后备） */
    private var checkedState: Boolean = false

    /**
     * 与原生 Switch 对齐的可写属性。
     *
     * 语义差异（有意为之）：**程序化赋值不回调监听器**。
     * SettingsActivity 里存在 `sw.isChecked = false`（悬浮窗权限被拒时回滚）这类
     * 在监听器内部反写自身的用法，静默赋值可彻底避免递归与重复落盘；
     * 需要「变更并通知」时用 [setChecked] 或用户点击。
     */
    var isChecked: Boolean
        get() = checkedState
        set(value) = applyChecked(value, animate = true, notify = false)

    private var listener: ((Boolean) -> Unit)? = null
    private var listener2: ((LgaToggleView, Boolean) -> Unit)? = null

    // 0=off, 1=on（旋钮位置插值）
    var progress: Float = 0f
        private set
    // 按压挤压形变 scaleX
    var squeeze: Float = 1f
        private set

    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = v * density

    private val trackW = dp(52f)
    private val trackH = dp(32f)
    private val knobR = dp(12f)
    private val pad = dp(4f)

    private val success = ContextCompat.getColor(context, R.color.lga_success)
    private val off = ContextCompat.getColor(context, R.color.lga_surface_3)
    private val white = Color.WHITE

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val knobPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        maskFilter = BlurMaskFilter(dp(6f), BlurMaskFilter.Blur.NORMAL)
    }

    private var downX = 0f
    private var downY = 0f

    init {
        val ta = context.obtainStyledAttributes(attrs, R.styleable.LgaToggleView)
        try {
            // 初始化阶段直写后备字段：跳过动画与通知
            checkedState = ta.getBoolean(R.styleable.LgaToggleView_lga_checked, false)
            progress = if (checkedState) 1f else 0f
        } finally {
            ta.recycle() // ponytail: 不用 .use{}（TypedArray 的 AutoCloseable 是 API31+），手动 recycle 兼容所有版本
        }
        isClickable = true
        isFocusable = true
    }

    /** 单参监听器：`setOnCheckedChangeListener { checked -> }` */
    fun setOnCheckedChangeListener(l: (Boolean) -> Unit) {
        listener = l
    }

    /**
     * 双参监听器：`setOnCheckedChangeListener { _, checked -> }`。
     * 与 SwitchMaterial 写法逐字一致，故 SettingsActivity 十处开关的 lambda 无需改动。
     * 与单参版按 lambda 元数重载解析，JVM 签名分别为 Function1/Function2，无平台声明冲突。
     */
    fun setOnCheckedChangeListener(l: (LgaToggleView, Boolean) -> Unit) {
        listener2 = l
    }

    /**
     * 变更选中态并通知监听器。
     * 注意：**不加 @JvmOverloads** —— 否则会额外生成 `setChecked(boolean)`，
     * 与 [isChecked] 属性 setter 的 JVM 签名 `setChecked(Z)V` 冲突（平台声明冲突编译错误）。
     */
    fun setChecked(checked: Boolean, animate: Boolean = true) =
        applyChecked(checked, animate, notify = true)

    /** 静默同步状态（不回调监听器），用于从数据源回填 UI 而不触发落盘副作用 */
    fun setCheckedSilently(checked: Boolean, animate: Boolean = false) =
        applyChecked(checked, animate, notify = false)

    fun toggle(animate: Boolean = true) = applyChecked(!checkedState, animate, notify = true)

    private fun applyChecked(checked: Boolean, animate: Boolean, notify: Boolean) {
        if (checkedState == checked) return
        checkedState = checked
        animateProgress(if (checked) 1f else 0f, animate)
        if (notify) {
            listener?.invoke(checked)
            listener2?.invoke(this, checked)
        }
    }

    private fun animateProgress(target: Float, animate: Boolean) {
        if (!animate || LgaMotion.reducedMotion(context)) {
            progress = target
            invalidate()
            return
        }
        ValueAnimator.ofFloat(progress, target).apply {
            duration = LgaMotion.DUR_MEDIUM
            interpolator = LgaMotion.springBouncy(context)
            addUpdateListener {
                progress = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun animateSqueeze(target: Float) {
        if (LgaMotion.reducedMotion(context)) { squeeze = 1f; invalidate(); return }
        ValueAnimator.ofFloat(squeeze, target).apply {
            duration = LgaMotion.DUR_FAST
            interpolator = LgaMotion.springBouncy(context)
            addUpdateListener {
                squeeze = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(
            resolveSize(trackW.toInt(), widthMeasureSpec),
            resolveSize(trackH.toInt(), heightMeasureSpec)
        )
    }

    override fun onDraw(canvas: Canvas) {
        val cy = trackH / 2f
        val left = pad
        val right = trackW - pad
        val travel = right - left - 2 * knobR
        val knobX = left + knobR + travel * progress

        // 轨道
        trackPaint.color = if (isChecked) success else off
        canvas.save()
        canvas.scale(squeeze, 1f, trackW / 2f, cy)
        canvas.drawRoundRect(0f, 0f, trackW, trackH, trackH / 2f, trackH / 2f, trackPaint)
        canvas.restore()

        // 开启发光（--glow-primary 近似，用 success 调）
        if (isChecked && progress > 0.01f) {
            glowPaint.color = success
            glowPaint.alpha = (64 * progress).toInt()
            canvas.drawCircle(knobX, cy, knobR + dp(4f), glowPaint)
            glowPaint.alpha = 255
        }

        // 旋钮
        knobPaint.color = white
        canvas.drawCircle(knobX, cy, knobR, knobPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                animateSqueeze(1.18f)
            }
            MotionEvent.ACTION_UP -> {
                animateSqueeze(1f)
                val moved = kotlin.math.hypot((event.x - downX).toDouble(), (event.y - downY).toDouble())
                if (moved < dp(12f)) {
                    toggle(true)
                    performClick()
                }
            }
            MotionEvent.ACTION_CANCEL -> animateSqueeze(1f)
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}
