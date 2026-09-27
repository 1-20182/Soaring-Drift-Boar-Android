package com.melodyflow.app.glass

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import com.melodyflow.app.anim.MfMotion
import com.melodyflow.app.model.Song

/**
 * PlayerExpandOverlay —— MiniPlayer→FullPlayer 连续手势的"跟手预览层"（Phase 4）。
 *
 * 纯 Compose 浮层，覆盖在 GlassHome 之上；[progress]（0~1）**实时**驱动五个维度，
 * 全部绑定在同一根手指的位移上（禁止"松手后才开始动画"）：
 *
 * | 维度 | 起点（p=0） | 终点（p=1） |
 * |---|---|---|
 * | 封面 scale | miniRect 尺寸 / 300dp | 1.0 |
 * | 封面位移 | MiniPlayer 圆心 → 全屏封面中心 | 0 |
 * | **封面圆角** | **miniRect 半宽（正圆）** | **[MfMotion.CORNER_FULL_COVER_DP]** |
 * | **背景** | 清晰、不可见 | 放大 1.25×、**[MfMotion.BG_BLUR_MAX_DP] 模糊**、50% 暗化 |
 * | **顶栏 / 控制栏** | 淡出 + **下沉 / 上浮** | 完全显形、归位 |
 *
 * 手势与"跳真实播放器"的决策由调用方（GlassHomeActivity）负责：
 *   · progress≥0.5 松手 → 调用方 startActivity 真实 PlayerActivity（全屏态无缝）
 *   · progress<0.5 松手 → 调用方弹簧回弹到 MiniPlayer
 * 本层只负责"看起来在展开"，不跨 Activity、零播放链路改动。
 *
 * ## 性能（Phase 11 约定，勿回退）
 * [progress] 是 `() -> Float` **lambda 而非普通参数**——所有依赖 progress 的插值一律写在
 * `graphicsLayer { }` 内（绘制相位求值）。因此拖拽期间每帧只**重建绘制层**，
 * **不触发任何重组**；宿主只在拖拽开始/结束各重组一次。
 *
 * 圆角也走绘制相位：[MfRadiusShape] 带**值相等语义**，Compose 得以正确识别半径变化并重建
 * 裁剪外框（若用同一可变实例，`equals` 恒真 → 外框永不更新，这是本方案唯一的坑）。
 */
@Composable
internal fun PlayerExpandOverlay(
    visible: Boolean,
    progress: () -> Float,
    song: Song?,
    isPlaying: Boolean,
    miniRect: Rect?,
    onTogglePlay: () -> Unit
) {
    if (!visible) return
    val density = LocalDensity.current
    val screenW = LocalConfiguration.current.screenWidthDp
    val coverDp = 300
    val coverTopDp = 110
    val coverPx = with(density) { coverDp.dp.toPx() }
    val coverTopPx = with(density) { coverTopDp.dp.toPx() }
    val screenCenterX = with(density) { screenW.dp.toPx() / 2f }
    val targetCenterY = coverTopPx + coverPx / 2f

    // 控制栏 / 顶栏的跟手位移量（绘制相位用 px 常量）
    val ctrlRisePx = with(density) { 56.dp.toPx() }
    val topDropPx = with(density) { 22.dp.toPx() }
    // 背景模糊半径：量化成 MfMotion.BG_BLUR_STEPS 档。
    // rememberUpdatedState 保证即使宿主重建 lambda，读取的仍是当前 progress。
    val progressState = rememberUpdatedState(progress)
    val blurRadiusDp by remember {
        derivedStateOf {
            val steps = MfMotion.BG_BLUR_STEPS
            val q = (progressState.value().coerceIn(0f, 1f) * steps).toInt().coerceIn(0, steps)
            (MfMotion.BG_BLUR_MAX_DP * q / steps).dp
        }
    }

    Box(Modifier.fillMaxSize()) {
        // 背景：封面放大 + 模糊 + 暗化遮罩（随 progress 渐显）
        if (song != null) {
            NetCover(
                url = song.getCoverUrl(),
                colors = GlassTokens.BrandGradient,
                modifier = Modifier
                    .fillMaxSize()
                    // 背景模糊：Compose 1.6 的 GraphicsLayerScope **没有** blurRadius，
                    // 只能用 Modifier.blur(Dp)（组合相位参数）。为守住"拖拽期不逐帧重组"，
                    // 用 derivedStateOf 把半径量化成 4 档——值不变就不通知读取者，
                    // 于是整个手势期间本层最多重组 4 次（而非 60 次），RenderEffect 也只重建 4 次。
                    // API < 31 时 Modifier.blur 自动无效（等价于不模糊），其余维度不受影响。
                    .blur(blurRadiusDp)
                    .graphicsLayer {
                        val p = progress()
                        alpha = p
                        scaleX = 1.25f
                        scaleY = 1.25f
                    },
                cornerShape = RectangleShape
            )
            Box(
                Modifier
                    .fillMaxSize()
                    .background(GlassTokens.Scrim)
                    .graphicsLayer { alpha = 0.5f * progress() }
            )
        }

        // 封面：从 MiniPlayer 原位飞到全屏目标（scale/translate/圆角连续补间）
        miniRect?.let { r ->
            // 仅依赖布局的常量在 composition 计算一次；所有 progress 依赖的插值放进
            // graphicsLayer（draw 相位）→ 拖拽期逐帧只重绘图层，不触发重组。
            val scale0 = r.width / coverPx
            val startCx = r.left + r.width / 2f
            val startCy = r.top + r.height / 2f
            val tx0 = startCx - screenCenterX
            val ty0 = startCy - targetCenterY
            // 圆角：miniRect 半宽（正圆）→ 全屏 26dp。Phase 4 要求圆角也跟手，
            // 原先写死 26dp 会在拖拽前段出现"小圆突然变方角"的跳变。
            val radius0 = r.width / 2f
            val radius1 = with(density) { MfMotion.CORNER_FULL_COVER_DP.dp.toPx() }
            NetCover(
                url = song?.getCoverUrl(),
                colors = GlassTokens.BrandGradient,
                modifier = Modifier
                    .size(coverDp.dp)
                    .align(Alignment.TopCenter)
                    .offset(y = coverTopDp.dp)
                    .graphicsLayer {
                        val p = progress()
                        val scale = lerp(scale0, 1f, p)
                        scaleX = scale
                        scaleY = scale
                        translationX = lerp(tx0, 0f, p)
                        translationY = lerp(ty0, 0f, p)
                        shape = MfRadiusShape(lerp(radius0, radius1, p))
                        clip = true
                    },
                // 圆角交给上面的 graphicsLayer 裁剪（可随 progress 变化）；
                // NetCover 自身的 clip 固定为直角，避免两处裁剪打架。
                cornerShape = RectangleShape
            )
        }

        // 顶栏：歌名 / 歌手（随 progress 淡入 + 自上方落位）
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 18.dp, start = 20.dp, end = 20.dp)
                .graphicsLayer {
                    val p = progress()
                    alpha = p
                    translationY = lerp(-topDropPx, 0f, p)
                },
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                song?.name ?: "",
                fontSize = GlassTokens.Type.Title2.fontSize,
                fontWeight = FontWeight.W800,
                color = GlassTokens.OnBrand,
                maxLines = 1
            )
            Spacer(Modifier.height(3.dp))
            Text(
                song?.artist ?: "",
                fontSize = GlassTokens.Type.Body.fontSize,
                color = GlassTokens.OnBrand.copy(alpha = 0.72f),
                maxLines = 1
            )
        }

        // 控制栏：play/pause 主按钮 + 进度占位条（随 progress 淡入 + 自下方升起）
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 56.dp)
                .graphicsLayer {
                    val p = progress()
                    alpha = p
                    translationY = lerp(ctrlRisePx, 0f, p)
                },
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                Modifier
                    .width(coverDp.dp)
                    .height(3.dp)
                    .background(GlassTokens.OnBrandVeil, RoundedCornerShape(percent = 50))
            )
            Spacer(Modifier.height(18.dp))
            GradientCircleButton(
                size = 64.dp,
                glyph = if (isPlaying) Glyph.PAUSE else Glyph.PLAY,
                iconSize = 26.dp,
                onClick = onTogglePlay
            )
        }
    }
}

/**
 * 可随绘制相位变化的圆角矩形。
 *
 * **必须带值相等语义**：Compose 判断 `graphicsLayer.shape` 是否变化用的是 `equals`。
 * 若复用同一个可变实例（哪怕半径已经改了），`equals` 恒为 true，裁剪外框永不更新；
 * 每帧新建一个则分配 1 个小对象（60fps 下约 60 obj/s，远低于 Compose 自身分配量），
 * 换来正确且无重组的行为。
 */
private class MfRadiusShape(private val radiusPx: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline =
        Outline.Rounded(
            RoundRect(
                rect = Rect(Offset.Zero, size),
                radiusX = radiusPx,
                radiusY = radiusPx
            )
        )

    override fun equals(other: Any?): Boolean =
        other is MfRadiusShape && other.radiusPx == radiusPx

    override fun hashCode(): Int = radiusPx.hashCode()
}
