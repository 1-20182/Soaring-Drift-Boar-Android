package com.melodyflow.app.anim

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.melodyflow.app.glass.GlassTokens
import com.melodyflow.app.glass.Glyph
import com.melodyflow.app.glass.GlyphCanvas
import kotlinx.coroutines.delay

/**
 * 全局轻量反馈（成功 / 失败气泡）。
 *
 * 为什么要有它：各页此前各自弹 `Toast`，位置在系统底部、样式与玻璃体系无关，
 * 且一次操作可能连弹两条。这里把「一句话反馈」收敛到一个 CompositionLocal：
 * 页面里 `LocalMfFeedback.current.success("已加入 3 首")`，由宿主
 * [MfFeedbackHost] 在固定位置统一绘制一枚墨色胶囊，2.4s 自动收起。
 *
 * 双色铁律：成功与失败**不引入色相**，靠前导图标（勾 / 叉）与文案区分，
 * 两者都是实心墨底 + 反白字 —— 与主按钮同一视觉档位。
 */
enum class MfFeedbackKind { SUCCESS, FAILURE }

data class MfFeedback(
    val id: Long,
    val kind: MfFeedbackKind,
    val text: String
)

/**
 * 反馈控制器：宿主 `remember { MfFeedbackController() }` 一份，通过
 * [LocalMfFeedback] 下发。状态用 Compose `mutableStateOf`，跨协程写也安全
 * （只在主线程被调用）。
 */
class MfFeedbackController {
    private var seq = 0L

    var current by mutableStateOf<MfFeedback?>(null)
        private set
    var last by mutableStateOf<MfFeedback?>(null)
        private set

    fun success(text: String) = show(MfFeedbackKind.SUCCESS, text)

    fun failure(text: String) = show(MfFeedbackKind.FAILURE, text)

    private fun show(kind: MfFeedbackKind, text: String) {
        val f = MfFeedback(++seq, kind, text)
        last = f
        current = f
    }

    /** 只关掉自己那条：避免自动收起把用户刚触发的新一条顺手关掉。 */
    fun dismiss(f: MfFeedback) {
        if (current?.id == f.id) current = null
    }
}

/** 默认值给一份空控制器：未接宿主的页面调用不会崩，只是不显示。 */
val LocalMfFeedback = compositionLocalOf { MfFeedbackController() }

/** 反馈停留时长：够读完一句「已加入 12 首（3 首重复已跳过）」。 */
private const val FEEDBACK_STAY_MS = 2400L

/**
 * 反馈宿主：只负责把 [MfFeedbackController.current] 画出来，不包裹内容。
 * 调用方自己决定放哪（GlassHomeActivity 放在底部浮层之前、页面内容之上）。
 */
@Composable
fun MfFeedbackHost(
    controller: MfFeedbackController,
    modifier: Modifier = Modifier
) {
    val reduceMotion = rememberReduceMotion()
    // 收起动画期间 current 已为 null，靠 shown 保住最后一帧文案，否则会先变空白再淡出。
    // ⚠️ 不在组合期写状态（会触发额外重组）：改用 LaunchedEffect 同步。
    var shown by remember { mutableStateOf<MfFeedback?>(null) }
    val current = controller.current
    LaunchedEffect(current?.id) {
        if (current != null) shown = current
    }
    val visible = current != null

    LaunchedEffect(current?.id) {
        val f = current ?: return@LaunchedEffect
        delay(FEEDBACK_STAY_MS)
        controller.dismiss(f)
    }

    Box(modifier, contentAlignment = Alignment.Center) {
        AnimatedVisibility(
            visible = visible,
            enter = if (reduceMotion) fadeIn(animationSpec = tween(0)) else
                fadeIn(animationSpec = tween(MfMotion.D_FAST)) + scaleIn(
                    initialScale = MfMotion.SCALE_DIALOG_IN,
                    animationSpec = MfSprings.Dialog
                ),
            exit = if (reduceMotion) fadeOut(animationSpec = tween(0)) else
                fadeOut(animationSpec = tween(MfMotion.D_FAST)) + scaleOut(
                    targetScale = MfMotion.SCALE_DIALOG_IN,
                    animationSpec = tween(MfMotion.D_FAST)
                )
        ) {
            shown?.let { FeedbackPill(it) }
        }
    }
}

@Composable
private fun rememberReduceMotion(): Boolean =
    com.melodyflow.app.ui.view.lga.LgaMotion.reducedMotion(androidx.compose.ui.platform.LocalContext.current)

/** 反馈胶囊：实心墨底 + 反白字，前导勾/叉。宽度上限 320dp，长文案两行内折。 */
@Composable
private fun FeedbackPill(feedback: MfFeedback) {
    Row(
        modifier = Modifier
            .widthIn(max = 320.dp)
            .padding(horizontal = 16.dp)
            .background(GlassTokens.Solid, RoundedCornerShape(percent = 50))
            .padding(horizontal = 16.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        GlyphCanvas(
            glyph = if (feedback.kind == MfFeedbackKind.SUCCESS) Glyph.CHECK else Glyph.CLOSE,
            tint = GlassTokens.SolidInk,
            modifier = Modifier.size(13.dp),
            strokeWidth = 2.2f
        )
        Text(
            text = feedback.text,
            fontSize = 13.sp,
            lineHeight = 18.sp,
            color = Color.White,
            modifier = Modifier.weight(1f, fill = false)
        )
    }
}
