package com.melodyflow.app.ui.view

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import kotlin.math.abs
import kotlin.math.min

/**
 * 流星式播放进度条（2026-09-26 新增）。
 *
 * 背景：播放页原来的可见进度条是 `ParticleProgressView`，在 2026-09-22 的性能大改里被整体删除，
 * 只留下一个 `progressDrawable=@null` + `thumb=@null` 的**隐形 SeekBar 拖拽热区**——
 * 也就是用户看到的"根本没有进度条"。本 View 把视觉补回来，并做成流星/彗星观感：
 *
 *  - 底轨：一条低对比度的圆角半透明白轨；
 *  - 已播段：品牌紫 → 亮紫的渐变实心圆角条；
 *  - 流星：头部一颗高亮核心 + 径向辉光，身后拖着一条由亮到透明的彗尾；
 *  - 火花：尾部几粒沿轨迹分布的小光点（位置由索引确定性推导，不用 Random，onDraw 零分配）；
 *  - 播放中：辉光做缓慢呼吸脉冲；暂停时静止（不重绘，省电）。
 *
 * 交互：本 View **只负责显示**。拖动仍由叠在上层的透明 SeekBar 承担（既有 seek 逻辑一行未动），
 * 拖动时通过 [setProgress] 让流星头跟着手指走。
 *
 * ⚠️ onDraw 严格零分配：所有 Paint / Shader / RectF 均预建，尺寸变化时才重建 Shader
 * （Shader 坐标受 canvas 变换影响，故彗尾用"建一次 + translate"而非每帧 new）。
 */
class MeteorProgressBar @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    companion object {
        /** 品牌紫（与全站品牌色一致） */
        private const val C_BRAND = 0xFF7A63C4.toInt()
        private const val C_BRAND_BRIGHT = 0xFFB9A9FF.toInt()
        private const val C_HEAD_CORE = 0xFFFFFFFF.toInt()

        private const val TRACK_H_DP = 5f
        /** 彗尾长度占整条宽度的比例 */
        private const val TAIL_RATIO = 0.30f
        private const val HEAD_R_DP = 4.5f
        private const val HEAD_GLOW_R_DP = 15f
        private const val SPARK_COUNT = 7

        /** 播放中辉光脉冲的角速度（弧度/秒），刻意缓慢 */
        private const val PULSE_SPEED = 2.4f
        /** 内部重绘节流：~30fps，够顺滑又不浪费帧预算 */
        private const val FRAME_MS = 33L
    }

    // 2026-09-29：播放页底色改纯白后，未播轨道由「半透明白」(0x33FFFFFF) 翻转为
    // 「半透明深灰」，否则白底上整条轨道隐形。彗尾/头部仍是品牌紫系，白底上对比充足。
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x33201C2E }
    private val playedPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tailPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = C_HEAD_CORE }
    private val sparkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = C_BRAND_BRIGHT }

    private val trackRect = RectF()
    private val playedRect = RectF()
    private val tailRect = RectF()

    private var progress = 0f          // 0..1
    private var playing = false

    private var playedShader: LinearGradient? = null
    private var tailShader: LinearGradient? = null
    private var glowShader: RadialGradient? = null

    private var trackCY = 0f
    private var trackH = 0f
    private var tailLen = 0f
    private var glowR = 0f

    private var phase = 0f
    private var lastFrameAt = 0L

    init {
        // 内容由 draw 承担，避免 setBackground 触发多余的背景绘制通道
        setWillNotDraw(false)
    }

    /** 设置进度（0..1）。相同值不触发重绘。 */
    fun setProgress(ratio: Float) {
        val v = ratio.coerceIn(0f, 1f)
        if (abs(v - progress) < 0.0005f) return
        progress = v
        invalidate()
    }

    /** 播放中 → 辉光呼吸；暂停 → 静止不重绘。 */
    fun setPlaying(isPlaying: Boolean) {
        if (playing == isPlaying) return
        playing = isPlaying
        lastFrameAt = 0L
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val d = resources.displayMetrics.density
        trackH = TRACK_H_DP * d
        glowR = HEAD_GLOW_R_DP * d
        // 彗尾长度上限；过短看不出流星感，过长会糊住整个轨道
        tailLen = min(w * TAIL_RATIO, 140f * d).coerceAtLeast(48f * d)
        trackCY = h / 2f

        // ---- 全宽已播渐变：紫 → 亮紫（建一次，尺寸变化才重建）----
        playedShader = LinearGradient(
            0f, 0f, w.toFloat().coerceAtLeast(1f), 0f,
            intArrayOf(C_BRAND, C_BRAND_BRIGHT), null, Shader.TileMode.CLAMP
        )
        playedPaint.shader = playedShader

        // ---- 彗尾渐变：尾部全透明 → 近头部最亮 ----
        tailShader = LinearGradient(
            0f, 0f, tailLen, 0f,
            intArrayOf(Color.TRANSPARENT, 0x887A63C4.toInt(), C_BRAND_BRIGHT),
            floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP
        )
        tailPaint.shader = tailShader

        // ---- 头部辉光：亮紫向外衰减到全透明 ----
        glowShader = RadialGradient(
            0f, 0f, glowR,
            intArrayOf(0x99B9A9FF.toInt(), 0x447A63C4.toInt(), Color.TRANSPARENT),
            floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP
        )
        glowPaint.shader = glowShader
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        if (w <= 0f || trackH <= 0f) return

        // 播放中推进脉冲相位（节流 ~30fps）；暂停时不进这个分支，天然静止
        if (playing && isAttachedToWindow) {
            val now = android.os.SystemClock.uptimeMillis()
            if (lastFrameAt == 0L) lastFrameAt = now
            val dt = (now - lastFrameAt).coerceAtLeast(0L)
            if (dt >= FRAME_MS) {
                phase += PULSE_SPEED * (dt / 1000f)
                if (phase > (Math.PI * 2).toFloat()) phase -= (Math.PI * 2).toFloat()
                lastFrameAt = now
            }
            postInvalidateOnAnimation()
        }

        val half = trackH / 2f
        val r = half

        // 1) 底轨
        trackRect.set(0f, trackCY - half, w, trackCY + half)
        canvas.drawRoundRect(trackRect, r, r, trackPaint)

        val headX = (progress * w).coerceIn(0f, w)

        // 2) 已播段
        if (headX > 0.5f) {
            playedRect.set(0f, trackCY - half, headX, trackCY + half)
            canvas.drawRoundRect(playedRect, r, r, playedPaint)
        }

        // 3) 彗尾（建一次 + translate，避免每帧 new Shader）
        if (headX > 1f) {
            val effTail = min(tailLen, headX)
            val left = headX - effTail
            canvas.save()
            canvas.translate(left, 0f)
            tailRect.set(0f, trackCY - half, effTail, trackCY + half)
            // 尾巴用同一份渐变 shader，宽度不足时裁掉左侧透明段，观感自然
            canvas.drawRoundRect(tailRect, r, r, tailPaint)
            canvas.restore()
        }

        // 4) 尾部火花：位置由索引 + 进度确定性推导（零分配，不用 Random）
        val sparkBaseY = trackCY
        for (i in 0 until SPARK_COUNT) {
            // 伪随机偏移：用 i 做确定性散列（黄金比 0x9E3779B1），同一帧稳定、跨帧平滑，零分配
            val seed = i * 0x9E3779B1.toInt()
            val off = ((seed ushr 8 and 0xFF) / 255f - 0.5f)
            val dist = (0.12f + 0.86f * (i + 1) / SPARK_COUNT.toFloat())
            val x = headX - tailLen * dist
            if (x < 0f || x > w) continue
            val y = sparkBaseY + off * (half * 1.6f)
            val alpha = ((1f - dist) * 210f).toInt().coerceIn(0, 255)
            // 呼吸脉冲让火花忽明忽暗
            val pulse = if (playing) (0.72f + 0.28f * kotlin.math.sin(phase + i)) else 1f
            sparkPaint.alpha = (alpha * pulse).toInt().coerceIn(0, 255)
            val rad = half * (0.32f + 0.24f * (1f - dist))
            canvas.drawCircle(x, y, rad, sparkPaint)
        }

        // 5) 头部辉光 + 高亮核心（辉光随播放做缓慢呼吸）
        val glowScale = if (playing) 1f + 0.16f * kotlin.math.sin(phase) else 1f
        canvas.save()
        canvas.translate(headX, trackCY)
        // 用固定半径 shader + 缩放画布表现呼吸，避免每帧重建 RadialGradient
        canvas.save()
        canvas.scale(glowScale, glowScale)
        canvas.drawCircle(0f, 0f, glowR, glowPaint)
        canvas.restore()
        canvas.restore()

        canvas.drawCircle(headX, trackCY, HEAD_R_DP * resources.displayMetrics.density * glowScale, corePaint)
    }
}
