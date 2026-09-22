package com.melodyflow.app.ui.designsystem

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween

/**
 * Glass Music 2.0 动效令牌（规范 §六）。实际 Spec 封装在 ui/motion/MotionSpec，
 * 这里只放数值单源，避免散写。
 */
object GmMotion {
    const val CardEnterMs = 220
    const val PageEnterMs = 300
    const val PressSpringStiffness = 900f
    const val PressSpringDamping = 0.8f

    val PageEnter = tween<Float>(durationMillis = PageEnterMs, easing = FastOutSlowInEasing)
    val CardEnter = tween<Float>(durationMillis = CardEnterMs, easing = FastOutSlowInEasing)
}