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
import android.util.AttributeSet
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import com.melodyflow.app.model.LyricLine
import kotlin.math.max

/**
 * ponytail: Mineradio 桌面歌词舞台的 Android Canvas 移植。
 *
 * 核心：当前行随播放进度左→右逐字填充 + 鼓点 ShadowLayer 发光。
 *
 * 故意省略的复杂度（YAGNI）：
 * - 不做整页滚动歌词（PlayerActivity 已有 RecyclerView 处理整页）：
 *   本 View 只画当前聚焦行，简化绘制逻辑。
 * - 不做边缘羽化（Mineradio --lyric-feather）：clipRect 硬边缘够用。
 *
 * V13: 当前行切换时 rotationX/Y + scale + alpha 真 3D 入场（API12+ 硬件加速，仿 Mineradio lyr-in 900ms）。
 *
 * 天花板：
 * - 单行绘制，不处理多行布局。升级路径：扩展为多行 LinearLayout 容器。
 * - 逐字进度按 word.time 离散点线性插值，不做贝塞尔平滑。
 *
 * 接口：
 * - [setLyricLine] 设当前行（含可选 words）
 * - [setProgress] 设当前播放位置 ms
 * - [setBeatLevel] 0..1 鼓点强度（V2 接入）
 * - [setTint] 高亮色 ARGB（V4 动态取色接入）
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

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 64f
        typeface = android.graphics.Typeface.DEFAULT_BOLD
    }
    private val textBounds = Rect()

    // ponytail: Mineradio stage-lyrics 用 clamp(34px,5.6vw,76px) 大字。这里按宽 6% 自适应。
    // 天花板：硬 clamp，不随歌词长度缩字。升级路径：动态按 textWidth/width 缩放防超宽。
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0) textPaint.textSize = (w * 0.06f).coerceIn(56f, 130f)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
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
        val scale = if (textWidth > maxW && textWidth > 0f) maxW / textWidth else 1f

        // 计算填充进度 0..1
        val fillRatio = computeFillRatio(line, progressMs)
        val fillWidth = textWidth * fillRatio

        canvas.save()
        canvas.scale(scale, scale, width / 2f, height / 2f)

        // 未唱部分（暗色，先画整行）— ponytail: 顺序修正，原 sung-first 被 unsung 全行 overdraw 遮蔽，靠 setShadowLayer glow 兜底；
        // V13 移除 glow 后必须 unsung-first，sung clipped 覆盖，否则已唱高亮丢失。
        textPaint.color = (baseColor and 0x00FFFFFF) or 0x55FFFFFF.toInt()
        canvas.drawText(line.text, startX, baseline, textPaint)

        // 已唱部分（渐变色 + clipRect 裁剪，覆盖未唱）
        val saved = canvas.save()
        canvas.clipRect(startX, 0f, startX + fillWidth, height.toFloat())
        // V13: 已唱用 LinearGradient（primary→secondary，根据专辑封面自主变色），仿 Mineradio stage-lyrics 渐变文字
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
            // 词级：找到当前时间对应的 word 索引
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
            // 行级：用 nextLineTime 线性填充（需要外部 setNextLineTime）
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
        // ponytail: Mineradio lyr-in 3D 入场。省略 blur（RenderEffect API31+ 昂贵）—视觉天花板：无模糊光晕。
        // 升级路径：RenderEffect.createBlurEffect（API31+）。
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
        // ponytail: 动态时长——取当前行可用时间（nextLineTime - 当前行 time）的 50%，上限 900ms，下限 200ms
        val currentLineTime = currentLine?.time ?: 0L
        val availableMs = max(0L, nextLineTimeMs - currentLineTime)
        val durationMs = if (availableMs > 0) {
            (availableMs * 0.5).toLong().coerceIn(200L, 900L)
        } else {
            900L // ponytail: 无下一行信息时退回固定值
        }
        AnimatorSet().apply {
            playTogether(
                ObjectAnimator.ofFloat(this@LyricStageView, "rotationX", 28f, 0f),
                ObjectAnimator.ofFloat(this@LyricStageView, "rotationY", -22f, 0f),
                ObjectAnimator.ofFloat(this@LyricStageView, "scaleX", 0.7f, 1f),
                ObjectAnimator.ofFloat(this@LyricStageView, "scaleY", 0.7f, 1f),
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
        beatLevel = level.coerceIn(0f, 1f)
        // ponytail: 不 invalidate — V13 大字 setShadowLayer 每 beat 重绘是卡顿根因；glow 已移除，beat 仅存储不触发重绘
    }

    fun setTint(argb: Int) {
        tintColor = argb
        invalidate()
    }

    // V13: 设已唱部分渐变色（primary→secondary），根据专辑封面自主变色
    fun setGradient(primary: Int, secondary: Int) {
        gradPrimary = primary
        gradSecondary = secondary
        invalidate()
    }

    companion object {
        private const val DEFAULT_TINT = 0xFFD0BCFF.toInt() // MD3 深色主题 primary
    }
}
