package com.melodyflow.app.ui.motion

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween

/** Motion 数值令牌单源。页面禁止直接写 tween/spring/snap。 */
object MotionTokens {
    const val PageEnterMs = 300
    const val CardEnterMs = 220
    const val PressSpringStiffness = 900f
    const val PressSpringDampingRatio = 0.8f

    val FastOutSlowIn = FastOutSlowInEasing

    val PageEnterTween = tween<Float>(PageEnterMs, easing = FastOutSlowInEasing)
    val CardEnterTween = tween<Float>(CardEnterMs, easing = FastOutSlowInEasing)
    val AlphaTween = tween<Float>(CardEnterMs, easing = FastOutSlowInEasing)
}