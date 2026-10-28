package com.melodyflow.app.anim

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.melodyflow.app.ui.view.lga.LgaMotion

/**
 * 统一弹窗外壳（规范 §4.3「Dialog：从 0.85 缩放至 1.0 + 淡入」）。
 *
 * 为什么包一层：项目原有 13 处 `androidx.compose.ui.window.Dialog` 全是硬切出现，
 * 没有任何进场动效。这里把缩放/淡入收敛到唯一实现，页面只换调用名即可获得一致手感；
 * 参数与 [Dialog] 完全一致，不改变弹窗尺寸/遮罩/返回键行为。
 *
 * Reduce Motion（App 内开关）为真时用 [snap] 直接跳终态——规范 §4.4 硬性要求。
 * 遮罩淡入由系统 Dialog 自己处理，本组件只动内容层。
 */
@Composable
fun MfAnimatedDialog(
    onDismissRequest: () -> Unit,
    properties: DialogProperties = DialogProperties(),
    content: @Composable () -> Unit
) {
    Dialog(onDismissRequest = onDismissRequest, properties = properties) {
        val reduceMotion = LgaMotion.reducedMotion(LocalContext.current)
        var visible by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { visible = true }
        val progress by animateFloatAsState(
            targetValue = if (visible) 1f else MfMotion.SCALE_DIALOG_IN,
            animationSpec = if (reduceMotion) snap() else MfSprings.Dialog,
            label = "mfDialogIn"
        )
        Box(
            Modifier.graphicsLayer {
                scaleX = progress
                scaleY = progress
                // 透明度与缩放同源派生：0.85 → 0、1.0 → 1，保证"放大与浮现"同步
                alpha = ((progress - MfMotion.SCALE_DIALOG_IN) /
                    (1f - MfMotion.SCALE_DIALOG_IN)).coerceIn(0f, 1f)
            }
        ) {
            content()
        }
    }
}
