package com.melodyflow.app.ui.view.lga

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.Choreographer
import android.view.View
import kotlin.math.sqrt

/**
 * FEAT-C 氛围空间 · 频谱条视图（设计：ui-design/prototype-v18.html「氛围空间」屏）。
 *
 * 28 段极光青频谱条随播放律动（复用 [com.melodyflow.app.util.BeatAnalyzer] FFT，
 * Visualizer 绑定当前播放会话，无 RECORD_AUDIO 权限）。极光底由
 * [LgaAuroraBackgroundView] 承担（真机验证过稳定上屏），本视图只负责频谱层。
 *
 * ponytail: 首版把光球+频谱合在一个 View 里，MIUI 上自绘内容不上屏（onDraw 执行但
 * 不合成，原因未明）；拆成「已验证的极光底 + 轻量频谱层」后绕开。
 * Choreographer 墙钟驱动红线不变。
 */
class AuraBarsView @JvmOverloads constructor(
    ctx: Context,
    attrs: AttributeSet? = null,
    defStyle: Int = 0
) : View(ctx, attrs, defStyle) {

    private val bands = FloatArray(28)
    private val bandPeak = FloatArray(28) { 1f }
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private var cb: Choreographer.FrameCallback? = null
    private val analyzer = com.melodyflow.app.util.BeatAnalyzer().apply {
        setListener(object : com.melodyflow.app.util.BeatAnalyzer.BeatListener {
            override fun onBeatLevel(level: Float) {}
            override fun onFftBands(b: FloatArray) {
                for (i in 0 until minOf(bands.size, b.size)) {
                    val v = b[i]
                    bandPeak[i] = if (v > bandPeak[i]) v else bandPeak[i] * 0.995f + v * 0.005f
                    bands[i] = sqrt((v / bandPeak[i].coerceAtLeast(0.02f)).coerceIn(0f, 1f))
                }
            }
        })
    }

    /** 绑定当前播放会话开始取频谱；sessionId=0 时静默（由调用方轮询重试） */
    fun attachSession(sessionId: Int): Boolean {
        detachSession()
        if (sessionId == 0) return false
        return analyzer.start(sessionId)
    }

    fun detachSession() = analyzer.stop()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        barPaint.color = 0xFF3FD0C0.toInt()
        val n = bands.size
        val gap = w / n
        val barW = gap * 0.55f
        val baseY = h - 8f
        for (i in 0 until n) {
            val bh = (bands[i] * h * 0.28f).coerceAtLeast(3f)
            val x = i * gap + (gap - barW) / 2
            barPaint.alpha = (60 + 180 * bands[i]).toInt().coerceAtMost(255)
            canvas.drawRoundRect(x, baseY - bh, x + barW, baseY, barW / 2, barW / 2, barPaint)
        }
    }

    fun startRendering() {
        if (cb != null) return
        val callback = object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                postInvalidateOnAnimation()
                Choreographer.getInstance().postFrameCallback(this)
            }
        }
        cb = callback
        Choreographer.getInstance().postFrameCallback(callback)
    }

    fun stopRendering() {
        cb?.let { Choreographer.getInstance().removeFrameCallback(it) }
        cb = null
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
