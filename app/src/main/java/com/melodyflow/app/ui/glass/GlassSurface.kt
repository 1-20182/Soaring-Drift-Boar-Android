package com.melodyflow.app.ui.glass

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.melodyflow.app.ui.designsystem.GmColors
import com.melodyflow.app.ui.designsystem.GmElevation
import com.melodyflow.app.ui.designsystem.GmRadius

/**
 * Glass Music 2.0 Glass 组件统一入口（规范 §五/§六/§八）。
 *
 * 用法按规格分档：
 *  - Layer 1（内容层：推荐/电台/榜/搜索/歌单/歌曲列表）→ blurDp = 0（无 Blur）；
 *  - Layer 2（搜索栏/MiniPlayer/Dialog）→ 允许 blurDp ∈ {12/16/20}，且**全页 ≤2 个**。
 * 底层未渲染 RenderEffect（API<31）时 blur 自动退化为纯半透明 scrim，符合既有设备策略。
 */
enum class GlassLevel(val blur: Dp, val bg: Color, val border: Color, val radius: Dp) {
    Search(GmRadius.Medium, GmColors.GlassBackground, GmColors.GlassBorder, GmRadius.Medium),
    MiniPlayer(GmRadius.Large, GmColors.GlassBackground, GmColors.GlassBorder, GmRadius.XLarge),
    Dialog(GmRadius.Large, GmColors.GlassBackground, GmColors.GlassBorder, GmRadius.Large),
    Surface(GmRadius.Small, GmColors.GlassBackground, GmColors.GlassBorder, GmRadius.Small)
}

@Composable
fun GlassSurface(
    modifier: Modifier = Modifier,
    level: GlassLevel = GlassLevel.Surface,
    blurDp: Dp = level.blur,
    shape: RoundedCornerShape = RoundedCornerShape(level.radius),
    border: Color = level.border,
    contentDescription: String? = null,
    content: @Composable BoxScope.() -> Unit
) {
    val canBlur = android.os.Build.VERSION.SDK_INT >= 31
    val appliedBlur = if (canBlur) blurDp else Dp.Unspecified
    val composedBg = if (appliedBlur != Dp.Unspecified && appliedBlur != 0.dp) {
        level.bg.copy(alpha = 0.32f) // 有 blur 时提高底透度增强模糊观感
    } else level.bg

    val base = Modifier
        .shadow(elevation = GmElevation.Flat, shape = shape, ambientColor = GmColors.GlassShadow)
        .clip(shape)
        .background(composedBg)
        .then(if (appliedBlur != Dp.Unspecified && appliedBlur != 0.dp) Modifier.blur(appliedBlur) else Modifier)
        .border(BorderStroke(1.dp, border), shape)

    Box(
        modifier = base.then(modifier).then(
            if (contentDescription != null) Modifier.semantics { this.contentDescription = contentDescription } else Modifier
        )
    ) {
        content()
    }
}