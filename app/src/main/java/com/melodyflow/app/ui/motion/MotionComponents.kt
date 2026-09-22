package com.melodyflow.app.ui.motion

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.selection.selectable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role

/**
 * Glass Music 2.0 动效组件（规范 §六）：
 *  PressableScale — 统一的按压缩放（Spring）；
 *  CardEnter     — 卡片进入 fade + slide（220ms）。
 * 页面一律走这里的封装，禁止散写 animate*AsState / spring。
 */
object MotionComponents {

    /** 共享 Press 弹簧。 */
    private fun pressSpring() = androidx.compose.animation.core.spring<Float>(
        stiffness = MotionTokens.PressSpringStiffness,
        dampingRatio = MotionTokens.PressSpringDampingRatio
    )

    @Composable
    private fun pressScaleFactor(pressed: Boolean): Float =
        animateFloatAsState(
            targetValue = if (pressed) 0.97f else 1.00f,
            animationSpec = pressSpring(),
            label = "gm-press"
        ).value

    /** 可点击按压缩放容器：clampAspect 省略，默认方形内容由调用方约束。 */
    @Composable
    fun PressableScale(
        modifier: Modifier = Modifier,
        interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
        enabled: Boolean = true,
        onClick: () -> Unit,
        content: @Composable BoxScope.(Modifier) -> Unit
    ) {
        val pressed by interactionSource.collectIsPressedAsState()
        val scale = pressScaleFactor(pressed)
        val inner = Modifier.graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        Box(
            modifier = modifier
                .selectable(
                    selected = false,
                    enabled = enabled,
                    role = Role.Button,
                    interactionSource = interactionSource,
                    indication = null,
                    onClick = onClick
                )
        ) {
            content(inner)
        }
    }

    /** 卡片入场：fade + slide（220ms）。 */
    @Composable
    fun CardEnter(
        visible: Boolean,
        modifier: Modifier = Modifier,
        content: @Composable BoxScope.() -> Unit
    ) {
        AnimatedVisibility(
            visible = visible,
            modifier = modifier,
            enter = fadeIn(MotionTokens.AlphaTween) + slideInVertically(
                animationSpec = androidx.compose.animation.core.tween(durationMillis = MotionTokens.CardEnterMs),
                initialOffsetY = { it / 8 }
            )
        ) {
            Box { content() }
        }
    }
}