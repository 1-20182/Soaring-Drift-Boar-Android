package com.melodyflow.app.ui.view

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.os.SystemClock
import android.util.AttributeSet
import android.view.Choreographer
import android.view.View
import com.melodyflow.app.R
import com.melodyflow.app.audio.PcmSource
import kotlin.math.abs
import kotlin.math.min

/**
 * 主景音频波浪可视化（播放器页 / 氛围空间页的「主景图」，取代旧 FFT 柱形图）。
 *
 * 数据源：外部（ExoPlayer）解码后的真实 PCM 16-bit 块，经 [feedPcmData] 喂入。
 * 本视图**不自取音频流**：不用 Android Visualizer、不申请 RECORD_AUDIO、不读麦克风；
 * 频谱计算交给 TarsosDSP（纯 Java，无 NDK），见 [PcmWaveEngine]。
 *
 * 视觉：横轴=频率、纵轴=该频段实时能量的「频谱包络」曲线（低频在左、高频在右），
 * 像起伏的山脊随音乐实时跳动；幅度随响度起伏但整体柔和，不抢戏。
 * 曲线用「中点二次贝塞尔」插值，跨帧再做一层轻 EMA 平滑，因此线条始终顺滑、不会剧烈闪烁。
 *
 * 性能：按 ~3dp 一列做降采样（列数钳在 48..256），不逐采样点绘制；
 * 相位用旋转递推而非逐点 sin；完全静默或不可见时自动停掉重绘循环。
 *
 * 裁剪：位移已钳到 ±1，且 onDraw 显式 clipRect，超出视图的部分一律丢弃不绘制。
 *
 * 容错：[feedPcmData] 对 null / 空数组 / 异常数据一律安全返回；
 * 引擎内部所有 FFT 结果都做有限性校验；无输入时波形按帧衰减、平缓归零。
 */
class PcmWaveformView @JvmOverloads constructor(
    ctx: Context,
    attrs: AttributeSet? = null,
    defStyle: Int = 0
) : View(ctx, attrs, defStyle) {

    // ---------- 可配置外观 ----------
    private var lineColor = 0xFF3FD0C0.toInt()
    private var lineAlpha = 0.85f
    private var strokeWidth = 2.5f
    /** 幅度倍率：1.0 表示波浪最高可达视图半高 */
    private var amplitude = 1.0f
    /**
     * 竖向对比拉伸系数（gain）：绘制前对位移做「围绕中点 STRETCH_MID 的对比度扩展」
     * d' = (d - MID) * gain + MID。gain>1 让波峰上抬、波谷下沉 → 竖向拉开波峰与波谷的距离，
     * 波动更明显；等于 1 即不拉伸（原行为）。仅为像素映射，不改变频谱内容。
     * 比纯幂次(pow)更好：真实歌曲电平偏低时幂次会把波峰也压矮、整体更平。
     */
    private var vStretch = 1.5f
    /** 半高上限（px），0 表示不限；用于全屏场景防止波浪高得离谱 */
    private var maxAmpPx = 0f
    private var mirror = false
    private var fillEnabled = false
    private var fillAlpha = 0.16f
    /** 横向渐变副色（主色→副色）；0 表示不启用渐变，退回单色 lineColor（带轻微提亮） */
    private var lineColor2 = 0
    /** 发光：给线条描边加柔和光晕，对标 Wallpaper Engine 的辉光波形 */
    private var glowEnabled = true
    private var glowRadius = 7f
    private var glowAlpha = 0.5f

    private val engine = PcmWaveEngine()

    /** 引擎算出的原始位移（-1..1） */
    private var raw = FloatArray(0)
    /** 跨帧平滑后的位移，实际用于绘制 */
    private var disp = FloatArray(0)

    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val path = Path()
    private val pathMirror = Path()
    private val pathFill = Path()

    private var lastDrawMs = 0L
    private var renderCb: Choreographer.FrameCallback? = null
    private var gradient: LinearGradient? = null
    private var gradientH = -1f
    private var lineGrad: LinearGradient? = null
    private var lineGradW = -1f

    init {
        if (attrs != null) {
            val a = ctx.obtainStyledAttributes(attrs, R.styleable.PcmWaveformView, defStyle, 0)
            try {
                lineColor = a.getColor(R.styleable.PcmWaveformView_waveColor, lineColor)
                lineAlpha = a.getFloat(R.styleable.PcmWaveformView_waveAlpha, lineAlpha)
                    .coerceIn(0f, 1f)
                strokeWidth = a.getDimension(R.styleable.PcmWaveformView_waveStrokeWidth, strokeWidth)
                amplitude = a.getFloat(R.styleable.PcmWaveformView_waveAmplitude, amplitude)
                    .coerceIn(0f, 1.2f)
                vStretch = a.getFloat(R.styleable.PcmWaveformView_waveVerticalStretch, vStretch)
                    .coerceIn(1f, 3f)
                maxAmpPx = a.getDimension(R.styleable.PcmWaveformView_waveMaxAmplitude, maxAmpPx)
                mirror = a.getBoolean(R.styleable.PcmWaveformView_waveMirror, mirror)
                fillEnabled = a.getBoolean(R.styleable.PcmWaveformView_waveFill, fillEnabled)
                fillAlpha = a.getFloat(R.styleable.PcmWaveformView_waveFillAlpha, fillAlpha)
                    .coerceIn(0f, 1f)
                lineColor2 = a.getColor(R.styleable.PcmWaveformView_waveColor2, lineColor2)
                glowEnabled = a.getBoolean(R.styleable.PcmWaveformView_waveGlow, glowEnabled)
                glowRadius = a.getDimension(R.styleable.PcmWaveformView_waveGlowRadius, glowRadius)
                    .coerceAtLeast(0f)
                engine.edgeFade =
                    a.getBoolean(R.styleable.PcmWaveformView_waveEdgeFade, engine.edgeFade)
            } finally {
                a.recycle()
            }
        }
    }

    /**
     * 外部喂入 ExoPlayer 解码后的 PCM 16-bit 数据（单声道或已降混）。
     * 可在解码线程调用：内部只做数组遍历与 FFT，绘制仍在主线程 onDraw 完成。
     * 对 null / 空数组 / 异常数据安全返回，不抛异常。
     */
    fun feedPcmData(pcm: ShortArray?) {
        if (pcm == null || pcm.isEmpty()) return
        runCatching {
            // 采样率由解码链路实时告知（PcmAudioProcessor.onConfigure），缺省回落 44.1kHz
            val sr = PcmSource.sampleRate
            if (sr > 0) engine.setSampleRate(sr.toFloat())
            engine.feed(pcm)
        }.onFailure { engine.reset() }
        // 静默期间重绘循环会自行停下，来数据了要能重新拉起
        if (renderCb == null && isAttachedToWindow && visibility == VISIBLE) startRendering()
    }

    // ---------- 配置（链式） ----------
    fun setLineColor(color: Int): PcmWaveformView {
        lineColor = color; lineGrad = null; return this
    }

    fun setLineColor2(color: Int): PcmWaveformView {
        lineColor2 = color; lineGrad = null; return this
    }

    fun setLineAlpha(alpha: Float): PcmWaveformView {
        lineAlpha = alpha.coerceIn(0f, 1f); lineGrad = null; return this
    }

    /** 是否给线条加发光辉光（默认开） */
    fun setGlow(enabled: Boolean): PcmWaveformView { glowEnabled = enabled; return this }

    /** 辉光半径（px） */
    fun setGlowRadius(px: Float): PcmWaveformView { glowRadius = px.coerceAtLeast(0f); return this }

    /** 辉光强度 0..1 */
    fun setGlowAlpha(a: Float): PcmWaveformView {
        glowAlpha = a.coerceIn(0f, 1f); lineGrad = null; return this
    }

    fun setLineThickness(w: Float): PcmWaveformView {
        strokeWidth = w.coerceAtLeast(0f); return this
    }

    fun setAmplitude(a: Float): PcmWaveformView {
        amplitude = a.coerceIn(0f, 1.2f); return this
    }

    /** 竖向对比拉伸（gain，1..3）：>1 围绕中点 0.5 做对比度扩展，波峰上抬冲顶、波谷下沉归零，竖向拉开峰谷距离 */
    fun setVerticalStretch(gamma: Float): PcmWaveformView {
        vStretch = gamma.coerceIn(1f, 3f); return this
    }

    /** 半高上限（dp）；全屏场景用它把波浪压到得体高度 */
    fun setMaxAmplitudeDp(dp: Float): PcmWaveformView {
        maxAmpPx = if (dp <= 0f) 0f else dp * resources.displayMetrics.density
        return this
    }

    /** 是否在中线下方再画一条镜像淡影（形成对称的叶片感） */
    fun setMirror(enabled: Boolean): PcmWaveformView { mirror = enabled; return this }

    /** 是否在波浪下方填充淡淡渐变，增加层次 */
    fun setFill(enabled: Boolean): PcmWaveformView { fillEnabled = enabled; return this }

    fun setFillAlpha(alpha: Float): PcmWaveformView {
        fillAlpha = alpha.coerceIn(0f, 1f); gradientH = -1f; return this
    }

    fun setEdgeFade(enabled: Boolean): PcmWaveformView { engine.edgeFade = enabled; return this }

    fun setSampleRate(hz: Float): PcmWaveformView { engine.setSampleRate(hz); return this }

    /** 停止播放 / 切歌时调用：立即把波形收平，避免残留上一首的形状 */
    fun resetWave() {
        engine.reset()
        disp.fill(0f)
        raw.fill(0f)
        invalidate()
    }

    // ---------- 尺寸 ----------
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        ensureColumns(w.toFloat())
        gradientH = -1f
        lineGrad = null
    }

    /** 按约 [COLUMN_STEP_DP]dp 一列做降采样，列数钳在 [MIN_COLUMNS]..[MAX_COLUMNS] */
    private fun ensureColumns(w: Float): Int {
        val density = resources.displayMetrics.density
        val cols = (w / (COLUMN_STEP_DP * density)).toInt().coerceIn(MIN_COLUMNS, MAX_COLUMNS)
        if (raw.size != cols) {
            raw = FloatArray(cols)
            disp = FloatArray(cols)
        }
        return cols
    }

    // ---------- 绘制 ----------
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 1f || h <= 1f) return

        val cols = ensureColumns(w)

        val now = SystemClock.elapsedRealtime()
        val dt = if (lastDrawMs == 0L) 0.016f else ((now - lastDrawMs) / 1000f).coerceIn(0f, 0.1f)
        lastDrawMs = now

        engine.advance(dt)
        engine.render(raw, cols)
        // 跨帧 EMA：引擎本身已平滑，这里再加一层保险，杜绝肉眼可见的跳变
        for (i in 0 until cols) {
            disp[i] += (raw[i] - disp[i]) * FRAME_SMOOTH
        }

        val cy = h / 2f
        var amp = (h / 2f) * amplitude
        if (maxAmpPx > 0f) amp = min(amp, maxAmpPx)
        val step = w / (cols - 1)

        canvas.save()
        canvas.clipRect(0f, 0f, w, h)   // 超出视图范围一律裁剪，不做越界绘制

        if (fillEnabled) {
            buildWavePath(pathFill, cols, step, cy, amp, 1f)
            pathFill.lineTo(w, h)
            pathFill.lineTo(0f, h)
            pathFill.close()
            fillPaint.shader = ensureGradient(h)
            canvas.drawPath(pathFill, fillPaint)
        }

        linePaint.strokeWidth = strokeWidth
        linePaint.alpha = (lineAlpha * 255).toInt().coerceIn(0, 255)
        linePaint.shader = ensureLineGradient(w)

        buildWavePath(path, cols, step, cy, amp, 1f)

        // 发光层：先画带 ShadowLayer 的描边形成柔和辉光，再画清晰主线
        if (glowEnabled && glowRadius > 0f) {
            val glowColor = (lineColor and 0x00FFFFFF) or
                ((glowAlpha * 255f).toInt().coerceIn(0, 255) shl 24)
            linePaint.setShadowLayer(glowRadius, 0f, 0f, glowColor)
        }
        canvas.drawPath(path, linePaint)
        linePaint.setShadowLayer(0f, 0f, 0f, 0)

        if (mirror) {
            val pa = linePaint.alpha
            linePaint.alpha = (pa * MIRROR_ALPHA).toInt().coerceIn(0, 255)
            buildWavePath(pathMirror, cols, step, cy, amp, -1f)
            if (glowEnabled && glowRadius > 0f) {
                val glowColor = (lineColor and 0x00FFFFFF) or
                    ((glowAlpha * MIRROR_ALPHA * 255f).toInt().coerceIn(0, 255) shl 24)
                linePaint.setShadowLayer(glowRadius * 0.7f, 0f, 0f, glowColor)
            }
            canvas.drawPath(pathMirror, linePaint)
            linePaint.setShadowLayer(0f, 0f, 0f, 0)
            linePaint.alpha = pa
        }

        linePaint.shader = null
        canvas.restore()
    }

    /**
     * 横向渐变（主色 → 副色），让线条从左到右有色彩流动，对标 Wallpaper Engine 的发光波形。
     * 未设副色时退回主色 + 轻微提亮，避免平涂死板。
     */
    private fun ensureLineGradient(w: Float): Shader {
        var g = lineGrad
        if (g == null || abs(lineGradW - w) > 0.5f) {
            val c1 = lineColor
            val c2 = if (lineColor2 != 0) lineColor2 else lighten(lineColor, 0.35f)
            g = LinearGradient(0f, 0f, w, 0f, c1, c2, Shader.TileMode.CLAMP)
            lineGrad = g
            lineGradW = w
        }
        return g
    }

    private fun lighten(color: Int, f: Float): Int {
        val hsv = FloatArray(3)
        Color.colorToHSV(color, hsv)
        hsv[2] = (hsv[2] + (1f - hsv[2]) * f).coerceIn(0f, 1f)
        return Color.HSVToColor(color ushr 24, hsv)
    }

    /**
     * 用「中点二次贝塞尔」把离散列连成顺滑曲线：
     * 以每一列为控制点、相邻两列的中点为落脚点，得到 C1 连续的曲线，天然无折角。
     */
    /** 竖向对比拉伸映射：围绕中点做对比度扩展（gain>1 → 峰上抬、谷下沉），仅影响像素高度 */
    private fun stretchDisp(v: Float): Float {
        val d = if (v.isNaN()) 0f else v.coerceIn(0f, 1f)
        val s = (d - STRETCH_MID) * vStretch + STRETCH_MID
        return s.coerceIn(0f, 1.2f)
    }

    private fun buildWavePath(out: Path, cols: Int, step: Float, cy: Float, amp: Float, sign: Float) {
        out.reset()
        if (cols < 2) return
        // 竖向对比拉伸：位移经 stretchDisp() 围绕中点做对比度扩展（gain>1 拉高峰谷距离），仅影响像素高度，不改频谱内容
        val y0 = cy - sign * stretchDisp(disp[0]) * amp
        out.moveTo(0f, y0)
        for (i in 1 until cols - 1) {
            val x1 = i * step
            val y1 = cy - sign * stretchDisp(disp[i]) * amp
            val x2 = (i + 1) * step
            val y2 = cy - sign * stretchDisp(disp[i + 1]) * amp
            out.quadTo(x1, y1, (x1 + x2) * 0.5f, (y1 + y2) * 0.5f)
        }
        out.lineTo((cols - 1) * step, cy - sign * stretchDisp(disp[cols - 1]) * amp)
    }

    private fun ensureGradient(h: Float): Shader {
        var g = gradient
        if (g == null || abs(gradientH - h) > 0.5f) {
            val base = lineColor and 0x00FFFFFF
            val top = ((fillAlpha * lineAlpha * 255f).toInt().coerceIn(0, 255) shl 24) or base
            g = LinearGradient(
                0f, 0f, 0f, h,
                intArrayOf(top, top and 0x00FFFFFF),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP
            )
            gradient = g
            gradientH = h
        }
        return g
    }

    // ---------- 重绘驱动 ----------
    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        lastDrawMs = 0L
        startRendering()
    }

    override fun onDetachedFromWindow() {
        stopRendering()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == VISIBLE) startRendering() else stopRendering()
    }

    /** 以屏幕刷新率自驱动重绘（波浪要持续流动，不能只靠 invalidate 单点触发） */
    private fun startRendering() {
        if (renderCb != null) return
        val cb = object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                if (visibility != VISIBLE || !isAttachedToWindow) {
                    stopRendering()
                    return
                }
                invalidate()
                // 完全静默后停循环省电；下次 feedPcmData 会重新拉起
                if (engine.isIdle()) {
                    stopRendering()
                    return
                }
                Choreographer.getInstance().postFrameCallback(this)
            }
        }
        renderCb = cb
        Choreographer.getInstance().postFrameCallback(cb)
    }

    private fun stopRendering() {
        renderCb?.let { Choreographer.getInstance().removeFrameCallback(it) }
        renderCb = null
        lastDrawMs = 0L
    }

        companion object {
            private const val COLUMN_STEP_DP = 3f
            private const val MIN_COLUMNS = 48
            private const val MAX_COLUMNS = 256
            /** 跨帧平滑系数：越大越贴实时数据（引擎本身已做频段 EMA，这里仅作轻保险） */
            private const val FRAME_SMOOTH = 0.50f
            private const val MIRROR_ALPHA = 0.45f
            /** 竖向对比拉伸的中点：围绕它做 (d-MID)*gain+MID 扩展 */
            private const val STRETCH_MID = 0.5f
        }
}
