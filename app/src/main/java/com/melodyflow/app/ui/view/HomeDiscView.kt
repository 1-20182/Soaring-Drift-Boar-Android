package com.melodyflow.app.ui.view

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.text.TextPaint
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import com.melodyflow.app.R
import com.melodyflow.app.ui.view.lga.LgaMotion

/**
 * Mineradio Home Hero rotating disc view.
 * Draws: sleeve, disc (conic gradient + grooves), wave track bars.
 * XML attrs: discSize (dimension), barCount (integer)
 *
 * 2026-08-17 接入 TurntableMotion 状态机（移植自 Codex 版）：
 *  - setPlaying()：播放旋转 / 暂停减速停止（不再硬停）
 *  - setCoverBitmap()：切歌封面滑入 + 交叉渐变
 *  - 节拍脉动：黑胶半径随 beatLevel 轻微放大（vinylPulseScale）
 *  - 尊重 App「减弱动效」设置（LgaMotion.reducedMotion）
 */
class HomeDiscView @JvmOverloads constructor(
    ctx: Context,
    attrs: AttributeSet? = null,
    defStyle: Int = 0
) : View(ctx, attrs, defStyle) {

    private val discSizePx: Float
    private val barCount: Int
    private val barGap: Float
    private val barMinH: Float
    private val barMaxH: Float

    private var discRotation = 0f
    private var beatLevel = 0f
    private var fftBands: FloatArray? = null  // ponytail: 真实 FFT 分频段数据 (28 段)
    private var coverBitmap: Bitmap? = null
    private var coverShader: BitmapShader? = null
    private var songTitle: String? = null     // ponytail: sleeve 歌曲标题
    private var songArtist: String? = null    // ponytail: sleeve 歌手

    // --- 2026-08-17: TurntableMotion 状态机接入 ---
    private var playing = false
    private var reduceMotion = false
    private var prevCoverBitmap: Bitmap? = null
    private var prevCoverShader: BitmapShader? = null
    private var coverMix = 1f          // 0..1，切歌交叉渐变进度
    private var trackSlide = 0f        // 切歌滑入位移（px）
    private var decelerationAnimator: ValueAnimator? = null
    private var trackAnimator: ValueAnimator? = null

    private val sleevePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sleeveShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val centerHolePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val discBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val barGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG)  // ponytail: 频谱条发光
    private val coverPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val groovePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sleeveTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)  // ponytail: sleeve 歌曲标题
    private val sleeveSubTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)  // ponytail: sleeve 歌手

    private val coverMatrix = Matrix()
    private var discCx = 0f
    private var discCy = 0f
    private var discR = 0f
    private var coverR = 0f

    private var rotationAnimator: ValueAnimator? = null
    private var beatAnimator: ValueAnimator? = null

    private val sleeveRect = RectF()
    private val sleevePath = Path()
    private val barPhases = FloatArray(64) { (it * 2.39996f) % 1f }

    init {
        val dp = resources.displayMetrics.density
        var dSize = 210f * dp
        var bCount = 28

        attrs?.let {
            val a = ctx.obtainStyledAttributes(it, R.styleable.HomeDiscView, defStyle, 0)
            dSize = a.getDimension(R.styleable.HomeDiscView_discSize, dSize)
            bCount = a.getInt(R.styleable.HomeDiscView_barCount, bCount)
            a.recycle()
        }

        discSizePx = dSize
        barCount = bCount.coerceIn(8, 64)
        barGap = 3 * dp        // ponytail: 缩小间距让条更密集
        barMinH = 3 * dp       // ponytail: 降低最小高度，动态范围更大
        barMaxH = 52 * dp      // ponytail: 增大最大高度，频谱更明显

        // 2026-08-17: 尊重 App「减弱动效」设置（动画缩放为 0 或用户开关时静态）
        reduceMotion = LgaMotion.reducedMotion(ctx)

        sleevePaint.shader = LinearGradient(
            0f, 0f, 1f, 1f,
            intArrayOf(0xB300F5D4.toInt(), 0x702442FF.toInt(), 0x4DF8F4EE.toInt()),
            floatArrayOf(0f, 0.48f, 1f),
            Shader.TileMode.CLAMP
        )
        sleeveShadowPaint.color = 0x57000000
        centerHolePaint.color = 0x8F08080C.toInt()
        centerHolePaint.style = Paint.Style.FILL
        discBorderPaint.color = 0x2EFFFFFF.toInt()
        discBorderPaint.style = Paint.Style.STROKE
        discBorderPaint.strokeWidth = dp
        // ponytail: 频谱条渐变——亮白顶 + 矿石青底，视觉更跳
        barPaint.shader = LinearGradient(0f, 0f, 0f, 1f,
            intArrayOf(0xFFFFFFFF.toInt(), 0xFF00F5D4.toInt()),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP
        )
        // ponytail: 发光层——宽、半透明、矿石青
        barGlowPaint.color = 0x5500F5D4.toInt()
        barGlowPaint.style = Paint.Style.FILL
        // ponytail: sleeve 文字——标题
        sleeveTextPaint.color = Color.WHITE
        sleeveTextPaint.textSize = 10f * dp
        sleeveTextPaint.isFakeBoldText = true
        // ponytail: sleeve 文字——歌手
        sleeveSubTextPaint.color = 0xCCFFFFFF.toInt()
        sleeveSubTextPaint.textSize = 8.5f * dp
    }

    /**
     * 2026-08-17: 播放/暂停切换，走 TurntableMotion 状态机。
     * 播放 → 匀速旋转；暂停 → 减速 280ms 停止（不再硬停）。
     */
    fun setPlaying(isPlaying: Boolean) {
        if (!isPlaying) beatLevel = 0f
        if (playing == isPlaying) return
        val motion = TurntableMotion.next(
            wasPlaying = playing,
            isPlaying = isPlaying,
            trackChanged = false,
            reduceMotion = reduceMotion,
        )
        playing = isPlaying
        when (motion.phase) {
            TurntablePhase.SPINNING -> startDiscAnimation()
            TurntablePhase.DECELERATING -> decelerateToStop()
            TurntablePhase.IDLE -> stopDiscAnimation()
            TurntablePhase.CHANGING_TRACK -> Unit
        }
    }

    /** 2026-08-17: 外部可显式覆盖「减弱动效」；未调用时默认读 App 设置。 */
    fun setReduceMotion(reduce: Boolean) {
        if (reduceMotion == reduce) return
        reduceMotion = reduce
        if (reduce) {
            stopDiscAnimation()
            trackAnimator?.cancel()
            finishTrackChange()
        } else if (playing && isShown) {
            startDiscAnimation()
        }
    }

    fun setCoverBitmap(bm: Bitmap?) {
        // 2026-08-17: 切歌时封面滑入 + 交叉渐变（旧封面淡出、新封面淡入）
        val newShader = bm?.let { BitmapShader(it, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) }
        val changed = coverBitmap != null && bm != null && coverBitmap !== bm
        if (!changed || reduceMotion || !isShown) {
            trackAnimator?.cancel()
            prevCoverBitmap = null
            prevCoverShader = null
            coverBitmap = bm
            coverShader = newShader
            coverMix = 1f
            trackSlide = 0f
            invalidate()
            return
        }
        trackAnimator?.cancel()
        prevCoverBitmap = coverBitmap
        prevCoverShader = coverShader
        coverBitmap = bm
        coverShader = newShader
        coverMix = 0f
        trackSlide = 8 * resources.displayMetrics.density
        val motion = TurntableMotion.next(
            wasPlaying = playing,
            isPlaying = playing,
            trackChanged = true,
            reduceMotion = reduceMotion,
        )
        if (motion.phase != TurntablePhase.CHANGING_TRACK || !motion.animateTrackTransition) {
            finishTrackChange()
            return
        }
        trackAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 220L
            interpolator = DecelerateInterpolator(1.4f)
            addUpdateListener { animator ->
                val progress = animator.animatedValue as Float
                coverMix = progress
                trackSlide = (1f - progress) * 8 * resources.displayMetrics.density
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) = finishTrackChange()
            })
            start()
        }
    }

    fun setBeatLevel(level: Float) {
        // ponytail: 外部真实音频驱动时，自动停止假 beatPulse 动画
        if (beatAnimator?.isRunning == true) stopBeatPulse()
        beatLevel = level.coerceIn(0f, 1f)
        invalidate()
    }

    /** ponytail: 接收真实 FFT 分频段数据，驱动每根频谱条的独立高度 */
    fun setFftBands(bands: FloatArray) {
        if (beatAnimator?.isRunning == true) stopBeatPulse()
        fftBands = bands
        invalidate()
    }

    /** ponytail: 设置 sleeve 区域的歌曲信息 */
    fun setSongInfo(title: String?, artist: String?) {
        songTitle = title
        songArtist = artist
        invalidate()
    }

    fun startDiscAnimation() {
        if (reduceMotion) return
        if (rotationAnimator?.isRunning == true) return
        val anim = ValueAnimator.ofFloat(discRotation, discRotation + 360f)
        anim.duration = 18_000L
        anim.interpolator = LinearInterpolator()
        anim.repeatCount = ValueAnimator.INFINITE
        anim.addUpdateListener {
            discRotation = it.animatedValue as Float
            invalidate()
        }
        rotationAnimator = anim
        anim.start()
    }

    fun stopDiscAnimation() {
        rotationAnimator?.cancel()
        rotationAnimator = null
        decelerationAnimator?.cancel()
        decelerationAnimator = null
    }

    /** 2026-08-17: 暂停时 280ms 减速停止，而不是瞬间硬停。 */
    private fun decelerateToStop() {
        rotationAnimator?.cancel()
        rotationAnimator = null
        if (reduceMotion || !isShown) return
        decelerationAnimator?.cancel()
        decelerationAnimator = ValueAnimator.ofFloat(discRotation, discRotation + 16f).apply {
            duration = 280L
            interpolator = DecelerateInterpolator(2f)
            addUpdateListener { animator ->
                discRotation = (animator.animatedValue as Float) % 360f
                invalidate()
            }
            start()
        }
    }

    private fun finishTrackChange() {
        prevCoverBitmap = null
        prevCoverShader = null
        coverMix = 1f
        trackSlide = 0f
        trackAnimator = null
        invalidate()
    }

    fun startBeatPulse() {
        if (beatAnimator?.isRunning == true) return
        val anim = ValueAnimator.ofFloat(0f, 1f, 0f)
        anim.duration = 1200L
        anim.interpolator = LinearInterpolator()
        anim.repeatCount = ValueAnimator.INFINITE
        anim.addUpdateListener {
            beatLevel = it.animatedValue as Float
            invalidate()
        }
        beatAnimator = anim
        anim.start()
    }

    fun stopBeatPulse() {
        beatAnimator?.cancel()
        beatAnimator = null
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val dp = resources.displayMetrics.density
        val desiredW = (discSizePx + 24 * dp).toInt()
        val bottomZone = 52 * dp + 4 * dp
        val desiredH = (discSizePx + bottomZone).toInt()
        setMeasuredDimension(
            resolveSize(desiredW, widthMeasureSpec),
            resolveSize(desiredH, heightMeasureSpec)
        )
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val dp = resources.displayMetrics.density
        val bottomZone = 52 * dp + 4 * dp
        val maxDiscSize = minOf(w.toFloat() - 8 * dp, h.toFloat() - bottomZone)
        discR = (maxDiscSize / 2f).coerceAtMost(discSizePx / 2f)
        discCx = w / 2f
        discCy = (h - bottomZone) / 2f
        coverR = discR - 16 * dp
        val sleeveW = discR * 2 * 0.67f
        val sleeveH = discR * 2 * 0.56f
        val sleeveLeft = discCx - discR
        val sleeveTop = discCy + discR * 0.3f
        sleeveRect.set(sleeveLeft, sleeveTop, sleeveLeft + sleeveW, sleeveTop + sleeveH)
        sleevePath.reset()
        val r = 22 * dp
        sleevePath.addRoundRect(sleeveRect, r, r, Path.Direction.CW)
        val barMatrix = Matrix()
        barMatrix.setScale(1f, barMaxH)
        barPaint.shader?.setLocalMatrix(barMatrix)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        drawSleeve(canvas)
        drawDisc(canvas)
        drawWaveTrack(canvas)
    }

    private fun drawSleeve(canvas: Canvas) {
        canvas.save()
        val cx = sleeveRect.centerX()
        val cy = sleeveRect.centerY()
        canvas.rotate(-8f, cx, cy)
        val dp = resources.displayMetrics.density
        canvas.drawRoundRect(
            sleeveRect.left + 2, sleeveRect.top + 8,
            sleeveRect.right + 2, sleeveRect.bottom + 8,
            22 * dp, 22 * dp, sleeveShadowPaint
        )
        val shaderMatrix = Matrix()
        shaderMatrix.setScale(sleeveRect.width(), sleeveRect.height())
        sleevePaint.shader?.setLocalMatrix(shaderMatrix)
        canvas.drawPath(sleevePath, sleevePaint)
        highlightPaint.color = 0x33FFFFFF.toInt()
        highlightPaint.style = Paint.Style.STROKE
        highlightPaint.strokeWidth = dp * 0.8f
        canvas.drawPath(sleevePath, highlightPaint)

        // ponytail: sleeve 上绘制歌曲标题和歌手
        val title = songTitle
        val artist = songArtist
        if (!title.isNullOrBlank() || !artist.isNullOrBlank()) {
            val padX = 10 * dp
            val maxTextW = sleeveRect.width() - padX * 2
            if (!title.isNullOrBlank()) {
                sleeveTextPaint.textSize = 10f * dp
                val titleText = android.text.TextUtils.ellipsize(title, sleeveTextPaint, maxTextW, android.text.TextUtils.TruncateAt.END)?.toString() ?: title
                val titleY = sleeveRect.top + 16 * dp
                canvas.drawText(titleText, sleeveRect.left + padX, titleY, sleeveTextPaint)
            }
            if (!artist.isNullOrBlank()) {
                sleeveSubTextPaint.textSize = 8.5f * dp
                val artistText = android.text.TextUtils.ellipsize(artist, sleeveSubTextPaint, maxTextW, android.text.TextUtils.TruncateAt.END)?.toString() ?: artist
                val artistY = sleeveRect.top + 28 * dp
                canvas.drawText(artistText, sleeveRect.left + padX, artistY, sleeveSubTextPaint)
            }
        }
        canvas.restore()
    }

    private fun drawDisc(canvas: Canvas) {
        // 2026-08-17: 节拍脉动（半径微放大）+ 切歌滑入位移
        val pulse = TurntableMotion.vinylPulseScale(beatLevel, reduceMotion)
        val drawnR = discR * pulse
        val cx = discCx + trackSlide
        canvas.save()
        canvas.rotate(discRotation, cx, discCy)
        drawDiscConicGradient(canvas, cx, discCy, drawnR)
        drawDiscGrooves(canvas, cx, discCy, drawnR)
        // 切歌交叉渐变：旧封面淡出 → 新封面淡入
        if (prevCoverBitmap != null && prevCoverShader != null && coverMix < 1f) {
            drawCircularCover(canvas, prevCoverBitmap!!, prevCoverShader!!, 1f - coverMix, cx, discCy, coverR)
        }
        drawCircularCover(canvas, coverBitmap, coverShader, coverMix, cx, discCy, coverR)
        if (coverBitmap == null && prevCoverBitmap == null) {
            val placeholderPaint = Paint(Paint.ANTI_ALIAS_FLAG)
            placeholderPaint.color = 0x1A00F5D4.toInt()
            canvas.drawCircle(cx, discCy, coverR, placeholderPaint)
        }
        val dp = resources.displayMetrics.density
        canvas.drawCircle(cx, discCy, 16 * dp, centerHolePaint)
        canvas.drawCircle(cx, discCy, drawnR, discBorderPaint)
        canvas.restore()
    }

    /** 2026-08-17: 以中心/半径绘制一张圆形封面（支持 alpha 交叉渐变）。 */
    private fun drawCircularCover(
        canvas: Canvas,
        bm: Bitmap?,
        shader: BitmapShader?,
        alpha: Float,
        cx: Float,
        cy: Float,
        radius: Float,
    ) {
        if (bm == null || shader == null || alpha <= 0f) return
        val size = radius * 2f
        coverMatrix.reset()
        val scale = size / bm.width.coerceAtLeast(1)
        coverMatrix.setScale(scale, scale)
        coverMatrix.postTranslate(cx - radius, cy - radius)
        shader.setLocalMatrix(coverMatrix)
        coverPaint.shader = shader
        coverPaint.alpha = (alpha * 255).toInt().coerceIn(0, 255)
        canvas.drawCircle(cx, cy, radius, coverPaint)
        coverPaint.shader = null
        coverPaint.alpha = 255
    }

    private fun drawDiscConicGradient(canvas: Canvas, cx: Float, cy: Float, radius: Float) {
        val colors = intArrayOf(
            0xFF00F5D4.toInt(), 0xFF2442FF.toInt(),
            0xFFF8F4EE.toInt(), 0xFF7AD7C2.toInt(),
            0xFF00F5D4.toInt()
        )
        val sweep = 360f / (colors.size - 1)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.style = Paint.Style.FILL
        val oval = RectF(cx - radius, cy - radius, cx + radius, cy + radius)
        for (i in 0 until colors.size - 1) {
            val startAngle = 210f + i * sweep
            paint.color = colors[i]
            canvas.drawArc(oval, startAngle, sweep + 0.5f, true, paint)
        }
    }

    private fun drawDiscGrooves(canvas: Canvas, cx: Float, cy: Float, radius: Float) {
        val dp = resources.displayMetrics.density
        val step = 10 * dp
        groovePaint.color = 0x1AFFFFFF.toInt()
        groovePaint.style = Paint.Style.STROKE
        groovePaint.strokeWidth = 1 * dp
        var r = 20 * dp
        val maxR = radius - 1
        while (r < maxR) {
            if (r > coverR + 8 * dp || r < coverR - 2 * dp) {
                canvas.drawCircle(cx, cy, r, groovePaint)
            }
            r += step
        }
    }

    private fun drawWaveTrack(canvas: Canvas) {
        val dp = resources.displayMetrics.density
        val trackH = 52 * dp   // ponytail: 增大轨道高度匹配 barMaxH
        // ponytail: 频谱条在 bottomZone(56dp) 的顶部
        val trackTop = height - 52 * dp - 4 * dp
        val totalBarW = width - 8 * dp
        val barW = (totalBarW - (barCount - 1) * barGap) / barCount
        val bands = fftBands

        for (i in 0 until barCount) {
            val level = if (bands != null && i < bands.size) {
                // ponytail: 真实 FFT 分频数据驱动——每根条独立反映对应频段的能量
                val bandLevel = bands[i]
                val beatBoost = 1f + beatLevel * 0.4f  // beat 脉冲叠加 40% 增幅
                bandLevel * beatBoost
            } else {
                // ponytail: 无真实数据时用假动画 fallback
                val phase = barPhases[i % barPhases.size]
                beatLevel * 0.7f + 0.3f * ((Math.sin(System.currentTimeMillis() / 180.0 + phase * 6.28) + 1) / 2.0).toFloat()
            }
            val clampedLevel = level.coerceIn(0f, 1f)
            val h = barMinH + (barMaxH - barMinH) * clampedLevel
            val x = 4 * dp + i * (barW + barGap)
            val y = trackTop + (trackH - h) / 2f

            // ponytail: 发光层——宽 3dp、高同条，半透明矿石青
            if (clampedLevel > 0.15f) {
                val glowPad = 3 * dp
                barGlowPaint.alpha = (clampedLevel * 90).toInt().coerceIn(30, 90)
                canvas.drawRoundRect(
                    x - glowPad, y - glowPad,
                    x + barW + glowPad, y + h + glowPad,
                    (barW + glowPad * 2) / 2f, (barW + glowPad * 2) / 2f,
                    barGlowPaint
                )
            }

            // 主条
            barPaint.alpha = (180 + clampedLevel * 75).toInt().coerceIn(180, 255)
            canvas.drawRoundRect(x, y, x + barW, y + h, barW / 2f, barW / 2f, barPaint)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        // 2026-08-17: 状态机接入——仅在播放且未降级时旋转；暂停时由 setPlaying(false) 触发减速停止
        if (playing && !reduceMotion) startDiscAnimation()
        // ponytail: 不在 attach 时自动启动 beatPulse——新用户无歌曲时假频谱脉冲持续闪烁有光敏风险。
        // beatPulse 改由 setBeatLevel 首次收到真实 FFT 数据时按需启动。
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        stopDiscAnimation()
        stopBeatPulse()
        trackAnimator?.cancel()
        trackAnimator = null
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == VISIBLE) {
            if (playing && !reduceMotion) startDiscAnimation()
            startBeatPulse()
        } else {
            stopDiscAnimation()
            stopBeatPulse()
        }
    }

    companion object {
        // ponytail: F7 — Widget 已删除，drawSpectrumToBitmap 僵尸代码已清理
    }
}
