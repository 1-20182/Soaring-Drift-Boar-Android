package com.melodyflow.app.ui.view.lga

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.view.View
import androidx.core.content.ContextCompat
import com.melodyflow.app.R

/**
 * 原型 #s1 .disc-eq 严格复刻：4 根 3dp 频谱条（首页黑胶旁），极光渐变填充，transform-origin bottom。
 * 每根独立周期 + 负 delay 错相（760/1040/620/900ms，初值 .35/.80/.50/.95），alternate 往返。
 *
 * 扩展（P0-13 / N4 / 5.19）：[setBarCount] 支持任意条数——播放页频谱传 40，条数越多单条越细，
 * 每根仍保持独立周期 + 错相，是「扩展而非新建类」原则的落地。仅在「播放中」运行，暂停时 400ms 衰减。
 */
class LgaEqBarsView @JvmOverloads constructor(
    ctx: Context,
    attrs: AttributeSet? = null,
    defStyle: Int = 0
) : View(ctx, attrs, defStyle) {

    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = v * density

    private val barW = dp(3f)
    private val gap = dp(3f)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()

    /** 频谱条数（首页 4 / 播放页 40），赋值即重建并自适应 */
    var barCount = 4
        set(value) {
            val next = value.coerceAtLeast(1)
            if (field == next) return
            field = next
            rebuild()
            requestLayout()
            if (isPlaying) start() else invalidate()
        }

    // 每根的周期 / 相位起点 / 基准高度（前 4 沿用原型 nth-child 规则）
    private var periods = longArrayOf(760L, 1040L, 620L, 900L)
    private var phase = floatArrayOf(0f, 0.2f, 0.4f, 0.1f)
    private var baseScale = floatArrayOf(0.35f, 0.80f, 0.50f, 0.95f)
    private var scales = floatArrayOf(0.35f, 0.80f, 0.50f, 0.95f)

    private var ticker: ValueAnimator? = null
    private var idleScale = 0.30f

    // ponytail: FFT 断流看门狗——播放中超过 FFT_TIMEOUT_MS 未收到 FFT 数据（切歌瞬间/分析器未就绪），
    // 自动回落时间模拟 ticker，避免 useFft 卡在 true 导致频谱条冻结在旧数据上。
    private val watchdog = Handler(Looper.getMainLooper())
    private val watchdogRunnable = Runnable {
        if (useFft && isPlaying) {
            useFft = false
            start()
        }
    }

    /**
     * ⑦ FFT 数据驱动标志：true = 由 [setFftBands] 真实数据驱动（不起时间模拟 ticker）；
     * false = Visualizer 不可用时的回落（时间模拟正弦，保证不白屏）。
     * 暂停衰减结束后复位为 false，下次播放按 Visualizer 可用性重新选择模式。
     */
    private var useFft = false

    var isPlaying: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            if (value) {
                // 播放时武装看门狗：FFT 数据断流则回落时间模拟
                watchdog.removeCallbacks(watchdogRunnable)
                watchdog.postDelayed(watchdogRunnable, FFT_TIMEOUT_MS)
                start()
            } else {
                decay()
            }
        }

    private fun rebuild() {
        periods = LongArray(barCount) { i ->
            if (i < 4) longArrayOf(760L, 1040L, 620L, 900L)[i] else (700L + (i * 137L) % 700L)
        }
        phase = FloatArray(barCount) { i ->
            if (i < 4) floatArrayOf(0f, 0.2f, 0.4f, 0.1f)[i] else ((i * 0.137f) % 1f)
        }
        baseScale = FloatArray(barCount) { i ->
            if (i < 4) floatArrayOf(0.35f, 0.80f, 0.50f, 0.95f)[i] else (0.30f + (i * 0.21f) % 0.6f)
        }
        scales = baseScale.copyOf()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val h = if (barCount > 4) dp(28f) else dp(14f)
        val w = (barW * barCount + gap * (barCount - 1)).toInt()
        setMeasuredDimension(resolveSize(w, widthMeasureSpec), resolveSize(h.toInt(), heightMeasureSpec))
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        paint.shader = LinearGradient(
            0f, h.toFloat(), w.toFloat(), 0f,
            intArrayOf(
                ContextCompat.getColor(context, R.color.lga_grad_aurora_start),
                ContextCompat.getColor(context, R.color.lga_grad_aurora_center),
                ContextCompat.getColor(context, R.color.lga_grad_aurora_end)
            ),
            floatArrayOf(0f, 0.46f, 1f),
            Shader.TileMode.CLAMP
        )
        // T6：叠加柔和辉光，让频谱在任意背景下更醒目
        paint.setShadowLayer(dp(3f), 0f, 0f, 0x55FFFFFF)
    }

    override fun onDraw(canvas: Canvas) {
        val h = height.toFloat()
        val r = dp(2f)
        for (i in 0 until barCount) {
            val left = i * (barW + gap)
            val barH = h * scales[i].coerceIn(0.18f, 1f)
            rect.set(left, h - barH, left + barW, h)
            canvas.drawRoundRect(rect, r, r, paint)
        }
    }

    private fun start() {
        // ⑦ FFT 驱动模式：等 setFftBands 数据到达，不起时间模拟 ticker
        if (useFft) return
        if (ticker?.isRunning == true) return
        ticker = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1000L
            repeatCount = ValueAnimator.INFINITE
            addUpdateListener {
                val now = System.currentTimeMillis()
                for (i in 0 until barCount) {
                    val p = ((now / periods[i].toFloat()) + phase[i]) % 2f
                    val t = if (p <= 1f) p else 2f - p
                    val lo = baseScale[i] * 0.42f
                    scales[i] = lo + (1f - lo) * t
                }
                invalidate()
            }
            start()
        }
    }

    /** 暂停：400ms 内衰减停止，不硬切；结束后复位 useFft（下次播放重新按 Visualizer 可用性选模式） */
    private fun decay() {
        ticker?.cancel()
        ticker = null
        val from = scales.copyOf()
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = LgaMotion.DUR_SLOW
            // 衰减 = 退场语义 → 加速曲线（原为 ValueAnimator 默认的 AccelerateDecelerate，属未收口曲线）
            interpolator = LgaMotion.accelerate(context)
            addUpdateListener {
                val f = it.animatedValue as Float
                for (i in 0 until barCount) scales[i] = from[i] + (idleScale - from[i]) * f
                invalidate()
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    useFft = false
                }
            })
            start()
        }
    }

    /**
     * ⑦ FFT 实时频谱数据通道（PlayerActivity.onFftBands 喂入）。
     *
     * - 入口守卫：非播放态直接丢弃（暂停后残留回调不得覆盖衰减结果）。
     * - 长度自适应：BeatAnalyzer 输出 28 段，barCount 为 40 时 View 内线性插值到 40；
     *   长度已匹配则直接使用 —— BeatAnalyzer 本身零改动（歌词高潮检测零回归）。
     * - 归一化：computeBands 已输出 0..1，这里再做防御性 clamp。
     * - 驱动方式：FFT 回调自身即帧驱动（≈20fps ≥ 15fps 验收），无需 ValueAnimator ticker。
     */
    fun setFftBands(levels: FloatArray) {
        if (!isPlaying) return
        if (levels.isEmpty()) return
        useFft = true
        ticker?.cancel()
        ticker = null
        // FFT 数据到达即重置看门狗
        watchdog.removeCallbacks(watchdogRunnable)
        watchdog.postDelayed(watchdogRunnable, FFT_TIMEOUT_MS)
        val target = if (levels.size == barCount) levels else resample(levels, barCount)
        for (i in 0 until barCount) {
            // T6：感知增益——放大中低幅值，避免安静段落频谱近乎不可见
            scales[i] = (target[i] * 1.6f).coerceIn(0.18f, 1f)
        }
        invalidate()
    }

    /** 线性插值：把 [levels] 重采样到 [n] 段（28→40），端点保留，中间按位置取线性混合 */
    private fun resample(levels: FloatArray, n: Int): FloatArray {
        if (levels.isEmpty()) return FloatArray(n) { idleScale }
        if (levels.size == 1) return FloatArray(n) { levels[0] }
        if (n <= 1) return floatArrayOf(levels[0])
        val out = FloatArray(n)
        val last = levels.size - 1
        for (i in 0 until n) {
            val pos = i * last.toFloat() / (n - 1).toFloat()
            val lo = pos.toInt().coerceIn(0, last)
            val hi = (lo + 1).coerceAtMost(last)
            val frac = pos - lo
            out[i] = levels[lo] * (1f - frac) + levels[hi] * frac
        }
        return out
    }

    override fun onDetachedFromWindow() {
        ticker?.cancel()
        ticker = null
        watchdog.removeCallbacks(watchdogRunnable)
        super.onDetachedFromWindow()
    }

    companion object {
        private const val FFT_TIMEOUT_MS = 800L
    }
}
