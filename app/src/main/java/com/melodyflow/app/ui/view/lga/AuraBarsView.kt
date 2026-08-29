package com.melodyflow.app.ui.view.lga

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.Choreographer
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.sqrt

/**
 * 频谱条视图（氛围空间底部 + 播放器进度条上方复用，观感由 [configure] 配置）。
 * 28 段条随播放 FFT 律动（[com.melodyflow.app.util.BeatAnalyzer]，Visualizer 绑定
 * 播放会话，无录音权限）。
 *
 * ponytail(2026-08-29 重绘驱动自适应)：120332d0 实测该设备上本视图的连续重绘极不稳——
 * Choreographer 自驱 + postInvalidateOnAnimation：首帧合成后不再更新；
 * ValueAnimator + postInvalidateOnAnimation：同上；纯 invalidate()：部分场景连首帧都不触发。
 * 故用「ValueAnimator + invalidate() 为主、600ms 自检失败自动切 Choreographer 实时墙钟
 * 直驱 invalidate()」的双机制（墙钟直驱符合项目动画红线），并保留 onDraw 探针日志便于诊断。
 */
class AuraBarsView @JvmOverloads constructor(
    ctx: Context,
    attrs: AttributeSet? = null,
    defStyle: Int = 0
) : View(ctx, attrs, defStyle) {

    // 观感参数：频谱区收敛为低调元素，不抢画面（v2 设计：ui-design/prototype-v18.html）
    private var barColor = 0xFF3FD0C0.toInt()
    private var areaHeightFraction = 0.08f
    private var insetFraction = 0.15f
    private var minAlpha = 40
    private var maxAlpha = 150

    /** 配置观感：播放器内用品牌紫、更矮更淡；氛围空间用极光青。须在 attachSession 前调用。 */
    fun configure(color: Int, areaHeightFrac: Float, insetFrac: Float, alphaMin: Int, alphaMax: Int) {
        barColor = color
        areaHeightFraction = areaHeightFrac
        insetFraction = insetFrac
        minAlpha = alphaMin
        maxAlpha = alphaMax
    }

    private val bands = FloatArray(28)
    private val bandPeak = FloatArray(28) { 1f }
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private val attached = java.util.concurrent.atomic.AtomicBoolean(false)
    private var drawCount = 0L
    private var lastLogMs = 0L
    private var lastNonZeroMs = 0L

    private val analyzer = com.melodyflow.app.util.BeatAnalyzer().apply {
        setListener(object : com.melodyflow.app.util.BeatAnalyzer.BeatListener {
            override fun onBeatLevel(level: Float) {}
            override fun onFftBands(b: FloatArray) {
                for (i in 0 until minOf(bands.size, b.size)) {
                    val v = b[i]
                    bandPeak[i] = if (v > bandPeak[i]) v else bandPeak[i] * 0.995f + v * 0.005f
                    bands[i] = sqrt((v / bandPeak[i].coerceAtLeast(0.02f)).coerceIn(0f, 1f))
                }
                // ponytail: MIUI 部分 ROM 音频 offload 会旁路 session Visualizer（FFT 恒零）。
                // 无有效数据 3s 后整体隐藏条带（平线残留在画面上像 bug），数据恢复自动重现。
                if (bands.any { it > 0.05f }) lastNonZeroMs = android.os.SystemClock.elapsedRealtime()
            }
        })
    }

    /** 绑定当前播放会话开始取频谱；sessionId=0 时静默（由调用方轮询重试） */
    fun attachSession(sessionId: Int): Boolean {
        detachSession()
        if (sessionId == 0) return false
        return analyzer.start(sessionId).also { attached.set(it) }
    }

    fun detachSession() = analyzer.stop()

    private var ticker: ValueAnimator? = null
    private var choreoCb: Choreographer.FrameCallback? = null

    fun startRendering() {
        if (ticker != null || choreoCb != null) return
        ticker = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 33L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener { invalidate() }
            start()
        }
        // 自检：600ms 内 onDraw 一帧没跑 → 切 Choreographer 墙钟直驱
        postDelayed({
            if (drawCount == 0L) startChoreographerLoop()
        }, 600)
    }

    private fun startChoreographerLoop() {
        if (choreoCb != null) return
        ticker?.cancel(); ticker = null
        android.util.Log.w("AuraBars", "ValueAnimator 未驱动绘制，切换 Choreographer 直驱")
        val cb = object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                invalidate()
                Choreographer.getInstance().postFrameCallback(this)
            }
        }
        choreoCb = cb
        Choreographer.getInstance().postFrameCallback(cb)
    }

    fun stopRendering() {
        ticker?.cancel(); ticker = null
        choreoCb?.let { Choreographer.getInstance().removeFrameCallback(it) }
        choreoCb = null
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        drawCount++
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastLogMs > 5000) {
            lastLogMs = now
            android.util.Log.w("AuraBars", "onDraw #$drawCount driver=${if (ticker != null) "anim" else "choreo"} bandsMax=${(bands.maxOrNull() ?: 0f)} attached=${attached.get()}")
        }
        val w = width.toFloat()
        val h = height.toFloat()
        // 无有效频谱数据（offload 旁路/暂停）→ 不画，画面保持干净
        if (android.os.SystemClock.elapsedRealtime() - lastNonZeroMs > 3000) return
        barPaint.color = barColor
        val n = bands.size
        val innerW = w * (1f - insetFraction * 2)
        val gap = innerW / n
        val barW = gap * 0.55f
        val baseY = h - 8f
        val maxH = h * areaHeightFraction
        for (i in 0 until n) {
            val bh = (bands[i] * maxH).coerceAtLeast(3f)
            val x = w * insetFraction + i * gap + (gap - barW) / 2
            barPaint.alpha = (minAlpha + (maxAlpha - minAlpha) * bands[i]).toInt()
            canvas.drawRoundRect(x, baseY - bh, x + barW, baseY, barW / 2, barW / 2, barPaint)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        startRendering()
    }

    override fun onDetachedFromWindow() {
        stopRendering()
        detachSession()
        super.onDetachedFromWindow()
    }
}
