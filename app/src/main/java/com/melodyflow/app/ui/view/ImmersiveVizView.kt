package com.melodyflow.app.ui.view

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.util.AttributeSet
import android.view.Choreographer
import android.view.View
import com.melodyflow.app.ui.view.PcmWaveEngine
import kotlin.math.max
import kotlin.math.sin

/**
 * V28 横屏沉浸式 · 贴底实时频谱（定稿原型 prototype-landscape-ui.html v5 右下仪表）。
 *
 * 数据链：ExoPlayer 解码 PCM → PcmSource 总线 → [feedPcmData] → [PcmWaveEngine]
 * （TarsosDSP FFT，40 频段对数分频，快攻慢放 + 自动增益）→ Choreographer 实时绘制。
 * 与 PcmWaveformView 同一条真实 PCM 管线，不申请录音权限、不读麦克风。
 *
 * 绘制（对标原型）：
 *  - 频谱柱**锚定屏幕底缘**：轴线压底、时间刻度排最底行，柱子从底部长出来；
 *  - 柱体白→粉渐变 + 底部渐隐倒影 + 白色峰值帽（慢落）；
 *  - 顶部条带：频率折线 + 数据点 + 心跳波形（暂停时收平）；
 *  - 空闲自动停帧省电，下次喂 PCM 自动重启。
 *
 * 注意：刻意不用 setShadowLayer / BlurMaskFilter 辉光（硬件加速下不生效且部分
 * ROM 有自绘上屏问题），辉光用「半透明加宽底柱」模拟，成本为零。
 */
class ImmersiveVizView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    companion object {
        private const val BARS = 56
        private const val PEAK_FALL = 0.30f      // 峰值帽每秒下落比例
        private const val TIMELINE_DP = 34f      // 底部时间刻度带高
        private const val MARGIN_L_DP = 30f
        private const val MARGIN_R_DP = 14f
        private const val TOP_STRIP_DP = 30f     // 顶部折线/心跳条带高
        private const val MAX_BAR_RATIO = 0.50f  // V28.1 频谱柱最大高度占比（喧宾夺主 → 缩小一半）
        private const val DP = 1f
    }

    private val engine = PcmWaveEngine()
    private val bands = FloatArray(BARS)
    private val peaks = FloatArray(BARS)
    private val choreo = Choreographer.getInstance()
    private var lastFrameNanos = 0L
    private var running = false

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)   // 辉光底柱（半透明加宽）
    private val reflectPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val capPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dotRingPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val axisPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var barShader: LinearGradient? = null
    private var reflectShader: LinearGradient? = null

    /** 命名内部类：doFrame 内用 `this` 续帧，规避匿名对象自引用初始化限制 */
    private inner class FrameLoop : Choreographer.FrameCallback {
        override fun doFrame(now: Long) {
            if (!running) return
            val dt = if (lastFrameNanos == 0L) 0.016f
            else ((now - lastFrameNanos) / 1_000_000_000f).coerceIn(0.001f, 0.1f)
            lastFrameNanos = now
            engine.advance(dt)
            engine.render(bands, bands.size)
            var anyEnergy = false
            for (i in bands.indices) {
                peaks[i] = max(peaks[i] - PEAK_FALL * dt, bands[i])
                if (bands[i] > 0.012f) anyEnergy = true
            }
            invalidate()
            if (!anyEnergy && engine.isIdle()) {
                // 完全静默：停帧省电，下一次 feedPcmData 会重新拉起
                running = false
                return
            }
            choreo.postFrameCallback(this)
        }
    }
    private val frameCallback = FrameLoop()

    /** 由 PlayerActivity 的 PCM 汇点喂入（16-bit 单声道块） */
    fun feedPcmData(pcm: ShortArray?) {
        if (pcm == null || pcm.isEmpty()) return
        runCatching {
            engine.setSampleRate(com.melodyflow.app.audio.PcmSource.sampleRate.takeIf { it > 0 }?.toFloat() ?: PcmWaveEngine.DEFAULT_SAMPLE_RATE)
            engine.feed(pcm)
            startLoop()
        }
    }

    /** 退出沉浸/切歌时清零 */
    fun resetViz() {
        engine.reset()
        peaks.fill(0f)
        bands.fill(0f)
        invalidate()
    }

    private fun startLoop() {
        if (running) return
        running = true
        lastFrameNanos = 0L
        choreo.postFrameCallback(frameCallback)
    }

    private fun stopLoop() {
        running = false
        choreo.removeFrameCallback(frameCallback)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val dm = resources.displayMetrics.density
        val axisY = h - TIMELINE_DP * dm
        val barMaxFull = axisY - TOP_STRIP_DP * dm
        barShader = LinearGradient(
            0f, axisY - barMaxFull * MAX_BAR_RATIO, 0f, axisY,
            Color.argb(246, 255, 240, 244),
            Color.argb(120, 210, 92, 140), Shader.TileMode.CLAMP
        )
        reflectShader = LinearGradient(
            0f, axisY, 0f, axisY + 46 * dm,
            Color.argb(66, 255, 170, 195), Color.argb(0, 255, 170, 195), Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w < 10f || h < 10f) return
        val dm = resources.displayMetrics.density
        val mL = MARGIN_L_DP * dm
        val mR = MARGIN_R_DP * dm
        val axisY = h - TIMELINE_DP * dm
        val plotW = w - mL - mR
        val barMax = (axisY - TOP_STRIP_DP * dm) * MAX_BAR_RATIO
        val slot = plotW / BARS
        val barW = slot * 0.58f

        // ---- 时间刻度带（轴线压底 + 8 段刻度）----
        axisPaint.strokeWidth = dm
        axisPaint.color = Color.argb(62, 255, 255, 255)
        canvas.drawLine(mL, axisY, mL + plotW, axisY, axisPaint)
        axisPaint.strokeWidth = dm * 1.4f
        for (m in 0..8) {
            val x = mL + plotW * m / 8f
            canvas.drawLine(x, axisY + 4 * dm, x, axisY + 9 * dm, axisPaint)
        }

        // ---- 频谱柱（贴底长出）----
        for (i in 0 until BARS) {
            val v = bands[i].coerceIn(0f, 1f)
            val barH = v * barMax
            val x = mL + i * slot + (slot - barW) / 2f
            // 辉光底柱（模拟发光，无 filter）
            glowPaint.color = Color.argb(52, 255, 140, 170)
            canvas.drawRoundRect(x - barW * 0.35f, axisY - barH, x + barW * 1.35f, axisY, barW, barW, glowPaint)
            // 主体
            barPaint.shader = barShader
            canvas.drawRoundRect(x, axisY - barH, x + barW, axisY, barW * 0.5f, barW * 0.5f, barPaint)
            barPaint.shader = null
            // 倒影（渐隐）
            val refH = (barH * 0.30f).coerceAtMost(34 * dm)
            reflectPaint.shader = reflectShader
            canvas.drawRoundRect(x, axisY + 3 * dm, x + barW, axisY + 3 * dm + refH, barW * 0.5f, barW * 0.5f, reflectPaint)
            reflectPaint.shader = null
            // 峰值帽
            val capY = axisY - peaks[i].coerceIn(0f, 1f) * barMax - 3 * dm
            capPaint.color = Color.argb(235, 255, 255, 255)
            canvas.drawRoundRect(x, capY, x + barW, capY + 2.4f * dm, 1.2f * dm, 1.2f * dm, capPaint)
        }

        // ---- 顶部条带：频率折线 + 数据点 ----
        val polyY = { i: Int ->
            axisY - (bands[i].coerceIn(0f, 1f) * 0.9f + 0.08f) * barMax - 26 * dm
        }
        linePaint.style = Paint.Style.STROKE
        linePaint.strokeWidth = 2.4f * dm
        linePaint.color = Color.argb(225, 255, 255, 255)
        val path = android.graphics.Path()
        for (i in 0 until BARS) {
            val px = mL + i * slot + slot / 2f
            val py = polyY(i)
            if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
        }
        canvas.drawPath(path, linePaint)
        dotPaint.color = Color.WHITE
        dotRingPaint.style = Paint.Style.STROKE
        dotRingPaint.strokeWidth = 1.6f * dm
        dotRingPaint.color = Color.argb(100, 255, 255, 255)
        var i = 0
        while (i < BARS) {
            val qx = mL + i * slot + slot / 2f
            val qy = polyY(i)
            canvas.drawCircle(qx, qy, 2.4f * dm, dotPaint)
            canvas.drawCircle(qx, qy, 4.4f * dm, dotRingPaint)
            i += 6
        }

        // ---- 心跳波形（顶部条带；暂停时近乎平线） ----
        val tt = System.nanoTime() / 1_000_000_000f
        val baseY = TOP_STRIP_DP * dm * 0.55f
        wavePaint.style = Paint.Style.STROKE
        wavePaint.strokeWidth = 1.8f * dm
        wavePaint.color = Color.argb(150, 255, 255, 255)
        val wPath = android.graphics.Path()
        var any = false
        var x2 = 0f
        while (x2 <= plotW) {
            val ph = x2 / plotW * (Math.PI * 6).toFloat()
            var amp = (sin((ph * 1.3f).toDouble()) * 0.5 +
                sin((ph * 2.7 + 1).toDouble()) * 0.3 +
                sin((ph * 5.1).toDouble()) * 0.2).toFloat()
            amp *= (sin((x2 / plotW * Math.PI)).toFloat() * 0.9f + 0.1f)
            amp *= (0.25f + level() * 0.75f)   // 随响度呼吸
            val y = baseY + amp * 9 * dm + sin((tt * 2 + x2 * 0.02f).toDouble()).toFloat() * 1.5f * dm
            if (!any) {
                wPath.moveTo(mL + x2, y); any = true
            } else {
                wPath.lineTo(mL + x2, y)
            }
            x2 += 8 * dm
        }
        canvas.drawPath(wPath, wavePaint)
    }

    private fun level(): Float = engine.level

    override fun onDetachedFromWindow() {
        stopLoop()
        super.onDetachedFromWindow()
    }
}
