package com.melodyflow.app.glass

import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.BackdropEffectScope
import com.kyant.backdrop.effects.lens

/**
 * 几何自适应的透镜折射。
 *
 * ## 为什么不能写死 12dp
 * `lens(refractionHeight)` 描述的是**上下两侧同时向内折射**的高度带。一旦
 * `refractionHeight ≥ size.minDimension / 2`，上下两条折射带就会在中轴相遇、互相削掉，
 * 表现为控件正中一条贯穿的暗缝（小圆点、小胶囊上最明显）。
 *
 * 另外 kyant 的 `lens` 只对 `padding` 做收敛（`Lens.kt:25-27`），**不会**对
 * `refractionHeight` 做任何 clamp —— 越界是我们自己的责任。
 *
 * 12dp 只在最小边 ≥ 24dp 的控件上安全。项目里 38dp 汉堡键（`GlassPageScaffold.kt`）、
 * 26dp 圆钮（`GlassHomeScreen.kt`）已经逼近临界，再小一点就会踩线。这里按最小边收敛：
 *
 * `refractionHeight = min(preferred, minDimension × 0.42)`
 *
 * `refractionAmount` 等比缩放，保证折射"坡度"观感不变；大件（数万 dp 的巨型卡）
 * 永远取 `preferred`，行为与改造前完全一致。
 *
 * 调用点：`GlassSurface.kt`（FrostedGlass）、`KTGlassSurface.kt`、`LiquidGlass.kt`。
 */
internal fun BackdropEffectScope.lensSafe(
    preferredHeight: Dp = 12.dp,
    amountRatio: Float = 1.5f,
    chromaticAberration: Boolean = true
) {
    // 首次 draw 前 size 可能尚未写入（Size.Unspecified 是 NaN），
    // NaN 会让 coerceAtMost 直接返回自身而失去保护作用 → 先挡掉。
    if (!size.isSpecified) return
    val maxSafe = size.minDimension * 0.42f
    if (maxSafe <= 0f) return
    val height = preferredHeight.toPx().coerceAtMost(maxSafe)
    lens(
        refractionHeight = height,
        refractionAmount = height * amountRatio,
        chromaticAberration = chromaticAberration
    )
}
