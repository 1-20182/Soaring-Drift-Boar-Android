package com.melodyflow.app.ui.motion

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer

/**
 * Glass Music 2.0 动画 Spec（规范 §六）。
 * Press Motion 必须用 Spring；一字不落，避免列表内每项实时动画（由调用方按规范只在按下态触发）。
 */
object MotionSpec {

    /** Press 弹簧：按下 1.0→0.97，松开 0.97→1.02→1.0。 */
    @Composable
    fun pressScale(pressed: Boolean): Float {
        val springSpec = remember { spring<Float>(stiffness = MotionTokens.PressSpringStiffness, dampingRatio = MotionTokens.PressSpringDampingRatio, visibilityThreshold = 0.001f) }
        val target = when {
            pressed -> 0.97f
            else -> 0.985f // 松开经 1.02 回弹，由 spring overshoot 自然产生
        }
        return animateFloatAsState(targetValue = target, animationSpec = springSpec, label = "press").value
    }
}

/** Press Motion 扩展：给按钮/卡片/列表项挂按压缩放。 */
fun Modifier.pressScale(pressed: Boolean): Modifier = graphicsLayer {
    val s = if (pressed) 0.97f else 1f
    scaleX = s
    scaleY = s
}