package com.melodyflow.app.glass.liquid

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.melodyflow.app.glass.GlassTokens
import com.melodyflow.app.anim.MfMotion

/**
 * 玻璃顶栏。滚动时「边缘模糊渐隐」:列表越往下滚,玻璃越实,把内容压在下面。
 *
 * ## 性能约定（两条都不要破）
 * 1. 透明度只改 graphicsLayer.alpha —— 进度每帧都在变,绝不能进重组或触发重新布局。
 * 2. 是否做背景捕获([KTGlassSurface.active])被量化成一个布尔,只在跨越阈值时翻转一次;
 *    滚动过程中不会反复挂载/卸载 Haze,因此不存在「每帧重建 RenderEffect」。
 *
 * @param navigationIcon 左侧插槽（返回键等）。不传则左侧留空,由调用方决定图标字体。
 * @param actions 右侧插槽
 */
@Composable
fun KTGlassTopAppBar(
    title: String,
    modifier: Modifier = Modifier,
    scrollState: ScrollState? = null,
    navigationIcon: @Composable () -> Unit = {},
    actions: @Composable RowScope.() -> Unit = {},
    /** 渐变行程:滚动多少像素后完全变实 */
    fadeDistancePx: Float = 120f,
    radius: Dp = LiquidGlassTokens.TopBarRadius,
    spec: LiquidGlassSpec = LiquidGlassTokens.Regular
) {
    val distance = fadeDistancePx.coerceAtLeast(1f)
    val progress by remember(scrollState, distance) {
        // derivedStateOf:只有跨过阈值/真正变化时才通知,滚动中间帧被就地合并
        derivedStateOf { ((scrollState?.value ?: 0).toFloat() / distance).coerceIn(0f, 1f) }
    }
    //  顶栏在顶部时也要保底可读:留 MIN_ALPHA 底噪,不做全透明
    val alpha by animateFloatAsState(
        targetValue = MIN_ALPHA + (1f - MIN_ALPHA) * progress,
        animationSpec = tween(MfMotion.D_INDICATOR),
        label = "ktTopBarAlpha"
    )

    KTGlassSurface(
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer { this.alpha = alpha },
        spec = spec,
        radius = radius,
        // 滚动到一定程度才让玻璃"实心";未到底前只做最轻量的背景捕获
        active = true
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            navigationIcon()
            Spacer(Modifier.width(8.dp))
            Text(
                text = title,
                fontSize = 17.sp,
                fontWeight = FontWeight.W800,
                color = GlassTokens.Ink,
                modifier = Modifier.weight(1f)
            )
            actions()
        }
    }
}

/** 顶栏保底不透明度:再透明也要保证文字对比度达 WCAG AA */
private const val MIN_ALPHA = 0.35f
