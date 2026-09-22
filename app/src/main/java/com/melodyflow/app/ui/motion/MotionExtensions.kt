package com.melodyflow.app.ui.motion

/**
 * 状态→Spring 弹簧参数收敛帮手（规范 §六：必须 Spring，不得 Tween）。
 * 供编排层使用；页面组件勿直接 new 弹簧。
 */
object PressSpring {
    fun spec() = androidx.compose.animation.core.spring<androidx.compose.ui.unit.Dp>(
        stiffness = MotionTokens.PressSpringStiffness,
        dampingRatio = MotionTokens.PressSpringDampingRatio
    )
    fun alphaSpec() = androidx.compose.animation.core.spring<Float>(
        stiffness = 800f,
        dampingRatio = MotionTokens.PressSpringDampingRatio
    )
}