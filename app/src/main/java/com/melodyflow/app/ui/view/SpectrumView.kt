package com.melodyflow.app.ui.view

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * ponytail: V14 音频频谱自定义 View — 消费 BeatVisualizer FFT 字节画 32 条柱状图。
 *
 * 数据流：Visualizer.onFftDataCapture → setFft(byteArray) → invalidate → onDraw
 *
 * FFT 字节布局（Android Visualizer）：实部/虚部交错，n = captureSize，
 * 共 n/2 个频率 bin。bin k 实部 fft[2k]，虚部 fft[2k+1]（byte -128..127）。
 * bin 0 = DC（跳过），bin (n/2-1) = Nyquist。
 *
 * 故意省略（YAGNI）：
 * - 无指数平滑（ceiling：柱跳变稍硬；upgrade：next = prev*0.7 + target*0.3）
 * - 无感知加权 bark scale（ceiling：低频仍偏密；upgrade：bark/mel 映射）
 * - 无 glow shadowLayer（ceiling：无发光；upgrade：offscreen bitmap + ADD blur，
 *   避免大字 setShadowLayer 卡顿根因）
 *
 * 接口：
 * - [setFft] 存最新 FFT 字节（copy 防御 Visualizer 复用数组）
 * - [setGradient] 设底→顶渐变色（封面双色）
 */
class SpectrumView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyle: Int = 0
) : View(context, attrs, defStyle) {

    private val barCount = 32
    @Volatile private var fft: ByteArray? = null
    private var primaryColor: Int = DEFAULT_PRIMARY
    private var secondaryColor: Int = DEFAULT_SECONDARY

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private var barShader: LinearGradient? = null

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        barShader = null
    }

    fun setFft(data: ByteArray) {
        fft = data.copyOf()
        invalidate()
    }

    fun setGradient(primary: Int, secondary: Int) {
        primaryColor = primary
        secondaryColor = secondary
        barShader = null
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val data = fft ?: return
        val binCount = data.size / 2
        if (binCount <= 2) return
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        if (barShader == null) {
            barShader = LinearGradient(0f, h, 0f, 0f, primaryColor, secondaryColor, Shader.TileMode.CLAMP)
        }
        barPaint.shader = barShader

        val gapRatio = 0.3f
        val unit = w / (barCount + (barCount - 1) * gapRatio)
        val barW = unit
        val gap = unit * gapRatio

        // 对数频率映射：bar i 覆盖 bins [sBin .. eBin)
        val minBin = 1  // 跳过 DC
        val maxBin = binCount - 1  // 含 Nyquist
        val logMin = log2(minBin.toFloat())  // log2(1) = 0
        val logMax = log2(maxBin.toFloat())
        val logRange = logMax - logMin

        for (i in 0 until barCount) {
            val t0 = i.toFloat() / barCount
            val t1 = (i + 1).toFloat() / barCount
            val sBin = (2.0.pow((logMin + t0 * logRange).toDouble())).toInt().coerceIn(minBin, maxBin)
            val eBin = (2.0.pow((logMin + t1 * logRange).toDouble())).toInt().coerceIn(minBin, maxBin)
            val endBin = if (eBin <= sBin) sBin + 1 else eBin

            var sum = 0.0
            var cnt = 0
            val upper = endBin.coerceAtMost(maxBin + 1)
            var k = sBin
            while (k < upper) {
                val re = data[2 * k].toDouble()
                val im = data[2 * k + 1].toDouble()
                sum += sqrt(re * re + im * im)
                cnt++
                k++
            }
            val avg = if (cnt > 0) sum / cnt else 0.0
            // 归一化：8-bit FFT magnitude max ≈ sqrt(127² + 127²) ≈ 180
            val norm = (avg / 180.0).toFloat().coerceIn(0f, 1f)
            val barH = norm * h
            val left = i * (barW + gap)
            canvas.drawRect(left, h - barH, left + barW, h, barPaint)
        }
    }

    companion object {
        private const val DEFAULT_PRIMARY = 0xFFD6F8FF.toInt()
        private const val DEFAULT_SECONDARY = 0xFF9CFFDF.toInt()
    }
}
