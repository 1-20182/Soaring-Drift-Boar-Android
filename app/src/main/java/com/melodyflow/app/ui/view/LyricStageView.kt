package com.melodyflow.app.ui.view

import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Shader
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import com.melodyflow.app.model.LyricLine
import kotlin.math.max
import kotlin.math.sin

/**
 * ponytail: Mineradio 桌面歌词舞台的 Android Canvas 移植。
 *
 * 核心：当前行随播放进度左→右逐字填充 + 溢光(glow) + 镜头聚焦(breath)。
 *
 * V20 增强：
 * - 溢光：已唱文字向外扩散的柔和光晕，用封面主色的低 alpha 多层 ShadowLayer
 * - 镜头聚焦：当前行 scale 1.05 + 呼吸微晃（sin 慢速偏移）
 * - beat 脉冲：beatLevel 驱动溢光强度脉冲
 *
 * 天花板：
 * - 单行绘制，不处理多行布局。升级路径：扩展为多行 LinearLayout 容器。
 * - 逐字进度按 word.time 离散点线性插值，不做贝塞尔平滑。
 * - 溢光用 ShadowLayer 模拟而非高斯模糊（RenderEffect API31+），低版本兼容。
 */
class LyricStageView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyle: Int = 0
) : View(context, attrs, defStyle) {

    private var currentLine: LyricLine? = null
    private var progressMs: Long = 0L
    private var beatLevel: Float = 0f
    private var tintColor: Int = DEFAULT_TINT
    private var baseColor: Int = Color.WHITE
    // V13: 已唱部分渐变色（根据专辑封面自主变色）
    private var gradPrimary: Int = DEFAULT_TINT
    private var gradSecondary: Int = DEFAULT_TINT

    // V3.9: 歌词样式（字号倍率 + 字体族）由 LyricStyleManager 驱动
    private var lyricTypeface: android.graphics.Typeface? = null
    private var lyricScale: Float = 1f

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 64f
        typeface = android.graphics.Typeface.DEFAULT_BOLD
    }
    // V20: 溢光专用 paint — 多层 ShadowLayer 实现柔和光晕
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 64f
        typeface = android.graphics.Typeface.DEFAULT_BOLD
    }
    private val textBounds = Rect()

    // V20: 呼吸微晃参数
    private var breathOffsetX: Float = 0f
    private var breathOffsetY: Float = 0f
    // V20: 镜头聚焦 scale
    private var focusScale: Float = 1.05f

    // ponytail: Mineradio stage-lyrics 用 clamp(34px,5.6vw,76px) 大字。这里按宽 6% 自适应。
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0) {
            textPaint.textSize = (w * 0.06f).coerceIn(56f, 130f) * lyricScale
            glowPaint.textSize = textPaint.textSize
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        textPaint.typeface = lyricTypeface ?: android.graphics.Typeface.DEFAULT_BOLD
        glowPaint.typeface = textPaint.typeface
        val line = currentLine ?: return
        if (line.text.isEmpty()) return

        // 测量文本宽度
        textPaint.getTextBounds(line.text, 0, line.text.length, textBounds)
        val textWidth = textBounds.width().toFloat()
        val textHeight = textBounds.height().toFloat()
        val baseline = (height + textHeight) / 2f
        val startX = (width - textWidth) / 2f

        // ponytail: 长行等比缩放防溢出（围绕中心），短行不放大
        val maxW = width * 0.92f
        val overflowScale = if (textWidth > maxW && textWidth > 0f) maxW / textWidth else 1f

        // 计算填充进度 0..1
        val fillRatio = computeFillRatio(line, progressMs)
        val fillWidth = textWidth * fillRatio

        // V20: 呼吸微晃 — 使用预设参数
        val now = SystemClock.elapsedRealtimeNanos() / 1e9
        breathOffsetX = (sin(now * 0.27) * _lyricBreathAmp + sin(now * 0.41) * _lyricBreathAmp * 0.6).toFloat()
        breathOffsetY = (sin(now * 0.33) * _lyricBreathAmp * 0.8 + sin(now * 0.49) * _lyricBreathAmp * 0.5).toFloat()

        canvas.save()
        canvas.translate(breathOffsetX, breathOffsetY)
        // V20: 镜头聚焦 — 当前行微放大
        canvas.scale(focusScale * overflowScale, focusScale * overflowScale, width / 2f, height / 2f)

        // 未唱部分（暗色，先画整行）
        textPaint.color = (baseColor and 0x00FFFFFF) or 0x55FFFFFF.toInt()
        canvas.drawText(line.text, startX, baseline, textPaint)

        // V20: 溢光层 — 已唱文字的多层柔和光晕（预设可关闭）
        if (fillRatio > 0.01f && _lyricGlowEnabled) {
            val glowAlpha = (0.15f + beatLevel * 0.25f).coerceIn(0.05f, 0.4f)
            val glowRadius = (_lyricGlowRadius + beatLevel * 16f).coerceIn(4f, 24f)
            // 用 gradPrimary 色的低 alpha 作为光晕色
            val glowColor = (gradPrimary and 0x00FFFFFF) or ((glowAlpha * 255).toInt().coerceIn(0, 255) shl 24)
            glowPaint.setShadowLayer(glowRadius, 0f, 0f, glowColor)
            glowPaint.color = Color.TRANSPARENT

            val glowSaved = canvas.save()
            canvas.clipRect(startX, 0f, startX + fillWidth, height.toFloat())
            if (textWidth > 0f) {
                glowPaint.shader = LinearGradient(
                    startX, 0f, startX + textWidth, 0f,
                    gradPrimary, gradSecondary, Shader.TileMode.CLAMP
                )
            }
            // 溢光用透明文字 + ShadowLayer — shadow 向外扩散形成光晕
            canvas.drawText(line.text, startX, baseline, glowPaint)
            glowPaint.shader = null
            glowPaint.setShadowLayer(0f, 0f, 0f, 0)
            canvas.restoreToCount(glowSaved)
        }

        // 已唱部分（渐变色 + clipRect 裁剪，覆盖未唱）
        val saved = canvas.save()
        canvas.clipRect(startX, 0f, startX + fillWidth, height.toFloat())
        if (textWidth > 0f) {
            textPaint.shader = LinearGradient(
                startX, 0f, startX + textWidth, 0f,
                gradPrimary, gradSecondary, Shader.TileMode.CLAMP
            )
        }
        canvas.drawText(line.text, startX, baseline, textPaint)
        textPaint.shader = null
        canvas.restoreToCount(saved)

        canvas.restore()
    }

    /**
     * ponytail: 计算当前行填充进度 0..1。
     * - words != null：按 word.time 离散点，找到当前位置对应的 word 索引，线性插值。
     * - words == null：按行 time → 下一行 time 线性填充（行级兜底）。
     */
    private fun computeFillRatio(line: LyricLine, currentMs: Long): Float {
        val words = line.words
        if (words != null && words.isNotEmpty()) {
            if (currentMs <= words.first().time) return 0f
            if (currentMs >= words.last().time) return 1f
            for (i in 0 until words.size - 1) {
                if (currentMs >= words[i].time && currentMs < words[i + 1].time) {
                    val wordProgress = (currentMs - words[i].time).toFloat() /
                        max(1L, (words[i + 1].time - words[i].time))
                    val wordCharStart = words.subList(0, i).sumOf { it.text.length }
                    val wordCharLen = words[i].text.length
                    val totalLen = line.text.length
                    return (wordCharStart + wordProgress * wordCharLen) / totalLen
                }
            }
            return 1f
        } else {
            val startTime = line.time
            val endTime = nextLineTimeMs
            if (currentMs <= startTime) return 0f
            if (currentMs >= endTime || endTime <= startTime) return 1f
            return ((currentMs - startTime).toFloat() / (endTime - startTime)).coerceIn(0f, 1f)
        }
    }

    private var nextLineTimeMs: Long = 0L

    fun setNextLineTime(timeMs: Long) {
        nextLineTimeMs = timeMs
    }

    fun setLyricLine(line: LyricLine?) {
        val prevTime = currentLine?.time ?: -1L
        currentLine = line
        if (line != null && line.time != prevTime && visibility == VISIBLE) {
            animate3DEntrance()
        } else {
            invalidate()
        }
    }

    private fun animate3DEntrance() {
        rotationX = 28f
        rotationY = -22f
        scaleX = 0.7f
        scaleY = 0.7f
        alpha = 0f
        val currentLineTime = currentLine?.time ?: 0L
        val availableMs = max(0L, nextLineTimeMs - currentLineTime)
        val durationMs = if (availableMs > 0) {
            (availableMs * 0.5).toLong().coerceIn(200L, 900L)
        } else {
            900L
        }
        AnimatorSet().apply {
            playTogether(
                ObjectAnimator.ofFloat(this@LyricStageView, "rotationX", 28f, 0f),
                ObjectAnimator.ofFloat(this@LyricStageView, "rotationY", -22f, 0f),
                ObjectAnimator.ofFloat(this@LyricStageView, "scaleX", 0.7f, focusScale),
                ObjectAnimator.ofFloat(this@LyricStageView, "scaleY", 0.7f, focusScale),
                ObjectAnimator.ofFloat(this@LyricStageView, "alpha", 0f, 1f)
            )
            duration = durationMs
            interpolator = AccelerateDecelerateInterpolator()
            start()
        }
    }

    fun setProgress(progressMs: Long) {
        this.progressMs = progressMs
        invalidate()
    }

    fun setBeatLevel(level: Float) {
        val prev = beatLevel
        beatLevel = level.coerceIn(0f, 1f)
        // V20: beat 变化时需要重绘以更新溢光强度
        if (kotlin.math.abs(beatLevel - prev) > 0.05f) invalidate()
    }

    fun setTint(argb: Int) {
        tintColor = argb
        invalidate()
    }

    fun setGradient(primary: Int, secondary: Int) {
        gradPrimary = primary
        gradSecondary = secondary
        invalidate()
    }

    // V20: 应用视觉预设 — 聚焦 + 溢光 + 呼吸参数
    fun applyPreset(preset: com.melodyflow.app.ui.view.VisualPreset) {
        focusScale = preset.lyricFocusScale
        _lyricBreathAmp = preset.lyricBreathAmplitude
        _lyricGlowEnabled = preset.lyricGlowEnabled
        _lyricGlowRadius = preset.lyricGlowRadius
        invalidate()
    }

    // V3.9: 应用歌词自定义字体与字号倍率
    fun setLyricTypeface(tf: android.graphics.Typeface?) {
        lyricTypeface = tf
        invalidate()
    }

    fun setLyricScale(scale: Float) {
        lyricScale = scale
        if (width > 0) {
            textPaint.textSize = (width * 0.06f).coerceIn(56f, 130f) * lyricScale
            glowPaint.textSize = textPaint.textSize
        }
        invalidate()
    }

    // V20: 预设驱动的歌词参数
    private var _lyricBreathAmp: Float = 1.2f
    private var _lyricGlowEnabled: Boolean = true
    private var _lyricGlowRadius: Float = 8f

    companion object {
        private const val DEFAULT_TINT = 0xFFD0BCFF.toInt()
    }
}
