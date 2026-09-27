package com.melodyflow.app.anim

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.melodyflow.app.glass.GlassTokens
import com.melodyflow.app.ui.view.lga.LgaMotion

/**
 * MfLoading —— 音乐主题加载动画（统一替换普通 CircularProgressIndicator）。
 *
 * 三种变体（[MfLoadingVariant]），按需求优先级落地：
 *  1. [VINYL]  黑胶旋转（默认）：旋转唱片 + 高光弧 + 中心孔，最克制最音乐。
 *  2. [WAVE]   音频波形：几根竖条错峰起伏，复用 EqualizerBars 的"随相位呼吸"范式。
 *  3. [NOTES]  音符漂浮：几个 ♪ 上飘淡出，轻巧灵动。
 *
 * 设计红线：
 *  - 轻量 / GPU 友好：纯 Canvas 自绘 + 基础 Composable，无位图、无每帧对象分配。
 *  - 只在 [visible]=true 时创建 InfiniteTransition，[visible]=false 时彻底停驱动
 *    （避免窗口永不 idle，与 EqualizerBars 同款规避 uiautomator 卡 idle 的坑）。
 *  - 尊重「减弱动效」：[LgaMotion.loopMotionOff] 为 true 时不动（静止底盘仍显示）。
 *  - 所有时长/曲线令牌走 [MfMotion]，禁止魔法数字。
 *
 * 消费方：GlassSongListScreen（歌单加载）等 Compose 场景。
 */
enum class MfLoadingVariant { VINYL, WAVE, NOTES }

@Composable
fun MfLoading(
    modifier: Modifier = Modifier,
    variant: MfLoadingVariant = MfLoadingVariant.VINYL,
    size: androidx.compose.ui.unit.Dp = 44.dp,
    color: Color = Color.Unspecified,
    secondary: Color = Color.Unspecified,
    visible: Boolean = true
) {
    if (!visible) return
    val c = if (color == Color.Unspecified) GlassTokens.Brand else color
    val s = if (secondary == Color.Unspecified) GlassTokens.Brand2 else secondary
    when (variant) {
        MfLoadingVariant.VINYL -> VinylSpinner(modifier, size, c, s)
        MfLoadingVariant.WAVE -> WaveformLoader(modifier, size, c)
        MfLoadingVariant.NOTES -> FloatingNotes(modifier, size, c)
    }
}

/** 黑胶旋转：旋转唱片底盘 + 高光弧（指示旋转）+ 中心标签/中心孔。 */
@Composable
private fun VinylSpinner(
    modifier: Modifier,
    size: androidx.compose.ui.unit.Dp,
    color: Color,
    secondary: Color
) {
    val ctx = LocalContext.current
    val loop = !LgaMotion.loopMotionOff(ctx)
    val transition = if (loop) rememberInfiniteTransition(label = "vinylSpin") else null
    val rot = transition?.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(MfMotion.D_REVEAL * 2, easing = androidx.compose.animation.core.LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "vinylRot"
    )?.value ?: 0f

    Canvas(modifier = modifier.size(size)) {
        val r = size.toPx() / 2f
        val cx = center.x
        val valCy = center.y
        val stroke = r * 0.12f
        // 唱片底盘（半透明）
        drawCircle(color = color.copy(alpha = 0.18f), radius = r, center = Offset(cx, valCy))
        rotate(rot, Offset(cx, valCy)) {
            // 同心纹路（细密黑胶圈）
            for (i in 1..5) {
                drawCircle(
                    color = color.copy(alpha = 0.14f),
                    radius = r * (i / 6.5f),
                    center = Offset(cx, valCy),
                    style = Stroke(width = stroke * 0.5f)
                )
            }
            // 高光弧：指示旋转方向，比整圈更克制
            drawArc(
                color = color,
                startAngle = -25f,
                sweepAngle = 130f,
                useCenter = false,
                topLeft = Offset(cx - r, valCy - r),
                size = androidx.compose.ui.geometry.Size(r * 2f, r * 2f),
                style = Stroke(width = stroke, cap = androidx.compose.ui.graphics.StrokeCap.Round)
            )
        }
        // 中心标签（不随旋转）
        drawCircle(color = secondary, radius = r * 0.30f, center = Offset(cx, valCy))
        drawCircle(color = Color.White.copy(alpha = 0.92f), radius = r * 0.09f, center = Offset(cx, valCy))
    }
}

/** 音频波形：n 根竖条错峰起伏，整体随相位"呼吸"。 */
@Composable
private fun WaveformLoader(
    modifier: Modifier,
    size: androidx.compose.ui.unit.Dp,
    color: Color
) {
    val ctx = LocalContext.current
    val loop = !LgaMotion.loopMotionOff(ctx)
    val transition = if (loop) rememberInfiniteTransition(label = "waveLoad") else null
    val bars = 5
    val barW = (size.value / (bars * 2.4f)).dp
    Row(
        modifier = modifier.size(size),
        horizontalArrangement = Arrangement.spacedBy(barW * 0.8f),
        verticalAlignment = Alignment.CenterVertically
    ) {
        repeat(bars) { i ->
            val h = if (transition != null) {
                transition.animateFloat(
                    initialValue = size.value * 0.22f,
                    targetValue = size.value * 0.92f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(
                            durationMillis = MfMotion.D_REVEAL + i * 90,
                            easing = androidx.compose.animation.core.FastOutSlowInEasing
                        ),
                        repeatMode = RepeatMode.Reverse
                    ),
                    label = "wave$i"
                ).value.dp
            } else {
                (size.value * 0.5f).dp
            }
            Box(
                Modifier
                    .size(width = barW, height = h)
                    .clip(RoundedCornerShape(barW / 2f))
                    .background(color)
            )
        }
    }
}

/** 音符漂浮：几个 ♪ 上飘 + 淡出，轻巧灵动。 */
@Composable
private fun FloatingNotes(
    modifier: Modifier,
    size: androidx.compose.ui.unit.Dp,
    color: Color
) {
    val ctx = LocalContext.current
    val loop = !LgaMotion.loopMotionOff(ctx)
    val transition = if (loop) rememberInfiniteTransition(label = "notesLoad") else null
    val notes = listOf(-0.32f, 0.0f, 0.32f)
    Box(modifier = modifier.size(size), contentAlignment = Alignment.Center) {
        notes.forEachIndexed { i, dx ->
            val prog = transition?.animateFloat(
                initialValue = 0f, targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(
                        MfMotion.D_REVEAL * 2 + i * 160,
                        easing = androidx.compose.animation.core.LinearEasing
                    ),
                    repeatMode = RepeatMode.Restart
                ), label = "note$i"
            )?.value ?: 0f
            val yOff = if (transition != null) -size.value * 0.4f * prog else 0f
            val alpha = if (transition != null) (1f - prog) * 0.9f else 0.6f
            Text(
                text = "♪",
                color = color.copy(alpha = alpha.coerceIn(0f, 1f)),
                fontSize = (size.value * 0.42f).sp,
                modifier = Modifier
                    .align(Alignment.Center)
                    .offset(x = (dx * size.value).dp, y = yOff.dp)
            )
        }
    }
}
