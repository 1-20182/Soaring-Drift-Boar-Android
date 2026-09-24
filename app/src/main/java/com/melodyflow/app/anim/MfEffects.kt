package com.melodyflow.app.anim

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import com.melodyflow.app.audio.MusicVisualizerEngine

/**
 * 按压弹性反馈（Compose 侧统一入口）：
 * 按下 → 弹簧缩到 [scale]，松开 → 弹簧回弹到 1。
 * 全部参数出自 [MfMotion]，禁止调用方传魔法数字。
 *
 * 弹道 = [MfSprings.Press]（全 App 唯一按压弹道）；
 * View 侧对应 [com.melodyflow.app.ui.view.lga.LgaMotion.attachPress]。
 * Compose 玻璃 UI 一律用本 Modifier。
 */
fun Modifier.mfPressable(
    scale: Float = MfMotion.SCALE_PRESS,
    pressedAlpha: Float = MfMotion.ALPHA_PRESS,
    interactionSource: MutableInteractionSource? = null
): Modifier = composed {
    val source = interactionSource ?: remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val press by animateFloatAsState(
        targetValue = if (pressed) scale else 1f,
        animationSpec = MfSprings.Press,
        label = "mfPress"
    )
    graphicsLayer {
        scaleX = press
        scaleY = press
        if (press < 1f) alpha = MfMotion.ALPHA_PRESS.coerceAtMost(pressedAlpha + (1f - pressedAlpha) * press)
    }
}

/**
 * 音乐呼吸（封面/卡片随音乐能量轻微缩放）。
 *
 * 关键性能设计：能量 State 在 graphicsLayer 的 lambda 内读取——
 * 该块只在绘制阶段求值，能量每帧变化**不会触发重组**，只重建绘制层，
 * 60fps 下零重组开销（这是 Compose 官方推荐的"动画值进 graphicsLayer"模式）。
 *
 * 能量数据来自 [MusicVisualizerEngine]（真实 PCM FFT + 一阶低通），平滑不抖动。
 * enabled=false 或无播放数据时静止在 1.0。
 */
fun Modifier.mfBreath(
    enabled: Boolean = true,
    maxScale: Float = MfMotion.BREATH_MAX_SCALE
): Modifier = composed {
    val energy: State<Float> = if (enabled) {
        MusicVisualizerEngine.energy.collectAsState()
    } else {
        remember { mutableStateOf(0f) }
    }
    graphicsLayer {
        val e = energy.value
        val boost = if (e > MfMotion.ENERGY_GATE) e * maxScale else 0f
        val s = 1f + boost
        scaleX = s
        scaleY = s
    }
}
