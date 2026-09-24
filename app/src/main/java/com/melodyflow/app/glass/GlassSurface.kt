package com.melodyflow.app.glass

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.Shadow

/**
 * v19 透明玻璃组件本体。
 *
 * ## 实现方式（与 CSS `backdrop-filter` 等价）
 * Compose 没有原生 backdrop-filter。这里用**预生成模糊位图 + 按位置取样**：
 * 背景在生成阶段就做好 6px / 40px 两份模糊图，每张玻璃卡只需按自己在屏幕上的坐标
 * 从对应模糊图里"裁一块"画出来。
 *
 * 相比"每张卡各自对背景做一次实时模糊"：
 *  - 快：一屏 10+ 张卡只模糊 2 次（内容卡 6px、浮层 40px 各一次）
 *  - 稳：不依赖 API 31 的 RenderEffect，minSdk 21 全可用（模糊在 CPU 侧完成）
 */

/**
 * 内容卡 = **真透明玻璃**：能看穿（模糊 6px），边缘有折射感。
 * 用于首页的信息卡片、顶栏 Hero、大分区卡片等视觉焦点。
 */
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    radius: Dp = GlassTokens.RadiusCard,
    tintAlpha: Float = GlassTokens.ContentTint,
    saturation: Float = GlassTokens.ContentSaturation,
    inset: Float = GlassTokens.ContentInset,
    gloss: Float = GlassTokens.ContentGloss,
    elevation: Dp = 12.dp,
    /** 流光溢彩：**默认关闭**。
     *  它是一条永不停歇的环境动画（80ms 一跳），会让整屏持续重绘 + 图层持续重新合成，
     *  实测静止态 janky 57%、空闲 47fps 空转。视觉收益（0.3 alpha 细描边慢扫）远不抵代价。
     *  需要时传 true 即可恢复；静态边缘高光/描边不受影响。 */
    shimmer: Boolean = false,
    onClick: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit
) {
    FrostedGlass(
        modifier = modifier,
        radius = radius,
        tintAlpha = tintAlpha,
        refractPx = GlassTokens.ContentRefract,
        inset = inset,
        gloss = gloss,
        elevation = elevation,
        borderAlpha = GlassTokens.ContentBorderAlpha,
        shimmer = shimmer,
        enableLens = true,
        frostBlur = GlassTokens.ContentFrostBlur,
        onClick = onClick,
        content = content
    )
}

/**
 * 列表行轻量玻璃卡：**关闭折射环带（最贵）和完整边缘高光**，仅保留 base 取样 + tint + 圆角。
 *
 *  ponytail: 列表滚动时每一行都完整液态玻璃会让 GPU 过载，导致 janky 帧过半。
 *  仅保留最必要的"看穿"感，砍掉所有非必须的 GPU 重载，滚动帧率可提升 2~3 倍。
 *  顶栏 Hero/大分区仍用 [GlassCard] 保留完整视觉。
 */
@Composable
fun GlassCardLight(
    modifier: Modifier = Modifier,
    radius: Dp = GlassTokens.RadiusCard,
    tintAlpha: Float = GlassTokens.ContentTint,
    saturation: Float = GlassTokens.ContentSaturation,
    elevation: Dp = 8.dp,
    onClick: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit
) {
    FrostedGlass(
        modifier = modifier,
        radius = radius,
        tintAlpha = tintAlpha,
        refractPx = 0f,
        inset = 0.72f,
        gloss = 0.55f,
        elevation = elevation,
        borderAlpha = 0.45f,
        shimmer = false,
        enableLens = false,
        frostBlur = GlassTokens.ContentFrostBlurLight,
        onClick = onClick,
        content = content
    )
}

/**
 * 浮层 = **磨砂玻璃**：模糊 40px，明显更重。
 * 仅用于底部 MiniPlayer 与底部 Tab —— 这是用户明确要求"不必透明、保持磨砂"的两处。
 */
@Composable
fun GlassFloat(
    modifier: Modifier = Modifier,
    radius: Dp = GlassTokens.RadiusFloat,
    tintAlpha: Float = GlassTokens.FloatTint,
    saturation: Float = GlassTokens.FloatSaturation,
    elevation: Dp = 14.dp,
    /** 流光溢彩：浮层（MiniPlayer / 底部 Tab）同内容卡——默认关闭，理由见 [GlassCard] */
    shimmer: Boolean = false,
    onClick: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit
) {
    FrostedGlass(
        modifier = modifier,
        radius = radius,
        tintAlpha = tintAlpha,
        refractPx = GlassTokens.FloatRefract,
        inset = 0.72f,
        gloss = 0.60f,
        elevation = elevation,
        borderAlpha = 0.90f,
        shimmer = shimmer,
        enableLens = true,
        frostBlur = GlassTokens.FloatFrostBlur,
        onClick = onClick,
        content = content
    )
}

/**
 * 抽屉 / 大面板 = **磨砂玻璃**：取 40px 模糊背景（blurLarge）。
 *
 * 与内容卡（[GlassCard] 取清晰 base 锐利看穿）刻意不同：
 * 抽屉打开时会盖住整个主页，若同样"锐利看穿"，主页文字会与抽屉文字叠在一起，
 * 直接破坏可读性。因此这里改取模糊底 + 较高不透明度的白体色，
 * 在保留玻璃质感的同时把主页内容**压成柔和背景**。
 */
@Composable
fun GlassPanel(
    modifier: Modifier = Modifier,
    radius: Dp = 24.dp,
    tintAlpha: Float = GlassTokens.PanelTint,
    saturation: Float = 1.12f,
    elevation: Dp = 18.dp,
    content: @Composable BoxScope.() -> Unit
) {
    FrostedGlass(
        modifier = modifier,
        radius = radius,
        tintAlpha = tintAlpha,
        refractPx = 0f,
        inset = 0.58f,
        gloss = 0.42f,
        elevation = elevation,
        borderAlpha = 0.85f,
        shimmer = false,
        enableLens = false,
        frostBlur = GlassTokens.PanelFrostBlur,
        onClick = null,
        content = content
    )
}

/**
 * 玻璃面渲染核心（2026-09-23 重构）：**真·磨砂玻璃**，对齐参考项目 Operit 的 kyant `drawBackdrop`。
 *
 * ## 为什么换掉旧的「预生成模糊位图 + 按屏幕坐标裁一块」
 * 旧实现为了保帧，滚动时必须冻结取样（origin 不更新、drawImage 被跳过），
 * 于是**一滑动玻璃就退化成半透明白片**，只有松手静止后才恢复 —— 用户观感即"玻璃是假的、
 * 只有静止时才是那个画面"。
 *
 * kyant `drawBackdrop` 由 GPU 每帧从根层 `layerBackdrop` 直接采样：卡片平移时采样位置随之
 * 平移，**不产生任何 Compose 重组**，滚动期与静止期观感完全一致 —— 与 Operit 完全一致。
 *
 * ## 降载策略（仍守住 90Hz 帧预算）
 * 滚动期只关掉最贵的 `lens` 折射/色散（磨砂 blur 照旧），松手即恢复折射。
 * **磨砂（blur）是玻璃的身份，任何情况都不关。**
 */
@Composable
private fun FrostedGlass(
    modifier: Modifier,
    radius: Dp,
    tintAlpha: Float,
    refractPx: Float,
    inset: Float,
    gloss: Float,
    elevation: Dp,
    borderAlpha: Float,
    shimmer: Boolean,
    enableLens: Boolean,
    frostBlur: Dp,
    onClick: (() -> Unit)?,
    content: @Composable BoxScope.() -> Unit
) {
    // 流光溢彩相位由 GlassEdge 内部管理（且只在绘制期读取，避免整卡重组）。
    val frozen = LocalGlassShimmerFrozen.current
    val backdrop = LocalLiquidGlassBackdrop.current
    val shape = remember(radius) { RoundedCornerShape(radius) }
    // 玻璃体色：磨砂必须有一层真实的乳白体色，否则只是"高清模糊"而不是玻璃。
    val veil = remember(tintAlpha) {
        GlassTokens.TintColor1.copy(alpha = tintAlpha.coerceIn(0f, 0.92f))
    }

    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val pressAlpha by animateFloatAsState(
        targetValue = if (pressed) GlassTokens.PressAlpha else 1f,
        animationSpec = tween(GlassTokens.PressMs),
        label = "frostedGlassPress"
    )

    Box(
        modifier = modifier
            .then(
                if (onClick != null) Modifier.clickable(
                    interactionSource = interaction,
                    indication = null
                ) { onClick.invoke() } else Modifier
            )
            // 阴影画在形状外侧，必须在 clip 之前；滚动期**完全跳过**（0.dp 仍会建离屏层）
            .then(if (frozen) Modifier else Modifier.glassShadow(elevation, shape))
            .then(
                if (backdrop != null) Modifier.drawBackdrop(
                    backdrop = backdrop,
                    shape = { shape },
                    effects = {
                        vibrancy()
                        // 磨砂 blur：**不再逐卡执行**。
                        // 根层 layerBackdrop 里放的已经是预模糊磨砂源（GlassBackdrop.blurSmall），
                        // 卡片只需采样它即可得到磨砂观感。之前每卡一次 blur RenderEffect，
                        // 同屏 10+ 张实时模糊把 90Hz 帧预算压垮（实测 janky 30%+）。
                        // 一次 CPU 模糊换全卡零成本磨砂 —— 观感一致，成本差一个数量级。
                        // 折射/色散：只保留最贵的透镜层，且仅静止期（滚动时观感无差）
                        if (enableLens && refractPx > 0f && !frozen) {
                            lens(
                                refractionHeight = 12.dp.toPx(),
                                refractionAmount = 18.dp.toPx(),
                                chromaticAberration = true
                            )
                        }
                    },
                    highlight = {
                        Highlight(
                            width = 1.dp,
                            blurRadius = 2.4.dp,
                            alpha = if (tintAlpha >= 0.5f) 0.62f else 0.50f
                        )
                    },
                    onDrawSurface = {
                        drawRect(veil)
                    }
                )
                else Modifier.background(veil, shape)
            )
            .clip(shape)
            .then(if (!frozen) Modifier.graphicsLayer { alpha = pressAlpha } else Modifier)
    ) {
        // 内高光 + 描边 + 流光溢彩（低成本叠加层；滚动期由 GlassEdge 自行降级）
        GlassEdge(radius, inset, gloss, borderAlpha, shimmer, frozen)
        content()
    }
}

@Composable
private fun GlassSurface(
    modifier: Modifier,
    blurred: @Composable () -> ImageBitmap?,
    radius: Dp,
    tintAlpha: Float,
    saturation: Float,
    brightness: Float,
    refractPx: Float,
    inset: Float,
    gloss: Float,
    elevation: Dp,
    borderAlpha: Float,
    /** 流光溢彩：默认关闭，仅聚焦卡/浮层开启，避免列表滚动 GPU 过载 */
    shimmer: Boolean = false,
    onClick: (() -> Unit)?,
    content: @Composable BoxScope.() -> Unit
) {
    // 流光溢彩相位：0→1 循环，驱动边缘虹彩旋转 + 镜面扫光。
    // V27 性能优化：①由每帧无限动画（60fps 全量重绘扫光层）改为 80ms 手动步进
    // （5.2s 周期内 65 步，慢速扫光视觉无差，重绘频率降 ~4.7 倍）；
    // ②滚动进行中冻结（LocalGlassShimmerFrozen，由页面滚动容器供给）——
    // 滚动期间省掉全部 shimmer 卡的重绘，主页滚动 Janky 显著下降。
    // 列表行（GlassCardLight）永不进入此路径。
    val shimmerPhase = if (shimmer) {
        var phase by remember { mutableStateOf(0f) }
        val frozen = LocalGlassShimmerFrozen.current
        LaunchedEffect(frozen) {
            if (frozen) return@LaunchedEffect
            while (true) {
                delay(80)
                phase = (phase + 80f / GlassTokens.ShimmerPeriodMs) % 1f
            }
        }
        phase
    } else 0f

    val bmp = blurred()
    var origin by remember { mutableStateOf(IntOffset.Zero) }
    // 滚动中（LocalGlassShimmerFrozen=true）只跳过最贵的折射环带与流光溢彩等修饰层，
    // 保留「看穿 + 顶高光 + 描边 + 圆角」这套玻璃骨架——滚动时整屏不再退化成白板。
    val isScrolling by rememberUpdatedState(LocalGlassShimmerFrozen.current)
    val simplified by rememberUpdatedState(LocalGlassShimmerFrozen.current)
    // V30 性能：滚动期冻结"看穿"取样。lastPos 始终廉价记录真实坐标（不触发重组），
    // origin 仅在静止期更新；滚动期 origin 不写 → 不触发整卡重组，配合下方
    // BackdropSample(simplified) 跳过 drawImage，把滚动期"重组 + 裁剪取样"双开销砍掉。
    // 非 State 容器：始终记录真实坐标，但写入不触发重组（普通数组元素不可被快照观察）。
    val lastPos = remember { arrayOf(IntOffset.Zero) }
    LaunchedEffect(simplified) {
        // 滚动停止(simplified=false)时，用最后记录的坐标一次性恢复看穿，避免停止后背景错位。
        if (!simplified) origin = lastPos[0]
    }
    val shape = remember(radius) { RoundedCornerShape(radius) }
    // 饱和 + 提亮合成一个矩阵（原型：saturate(--g-sat) brightness(--g-bright)）
    val satFilter = remember(saturation, brightness) {
        ColorFilter.colorMatrix(glassColorMatrix(saturation, brightness))
    }
    val density = LocalDensity.current
    val radiusPx = remember(radius, density) { with(density) { radius.toPx() } }

    // 按压过渡动画（统一入口：所有 GlassCard / GlassFloat 的可点击反馈都走这里）。
    // V28 性能优化：滚动掉帧实测由 cards 的 graphicsLayer 缩放叠加导致；
    // 去掉缩放（保留透明度变化），可显著减少同屏 10+ 张卡的独立合成层开销。
    // 按压手感仍由 alpha 变化提供"按下去变透"的反馈，视觉上几乎无差。
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val pressAlpha by animateFloatAsState(
        targetValue = if (pressed) GlassTokens.PressAlpha else 1f,
        animationSpec = tween(GlassTokens.PressMs),
        label = "glassPressAlpha"
    )

    Box(
        modifier = modifier
            // 取本卡在窗口中的坐标：用于从预生成的模糊位图里"裁一块"，
            // 等价于 CSS backdrop-filter 的视口对齐取样。
            // V28 性能优化：滚动期间按 6px 阈值节流，避免每帧重组+重绘。
            .onGloballyPositioned { c ->
                // V30：lastPos 始终记录真实坐标（廉价、不触发重组）。
                // origin 仅在静止期更新：滚动期跳过 → 不触发整卡重组，配合
                // BackdropSample(simplified) 跳过 drawImage，消除滚动期每帧重组+取样双开销。
                val p = c.localToWindow(Offset.Zero)
                val new = IntOffset(p.x.roundToInt(), p.y.roundToInt())
                lastPos[0] = new
                if (!simplified) origin = new
            }
            .then(
                if (onClick != null) Modifier.clickable(
                    interactionSource = interaction,
                    indication = null,
                ) { onClick.invoke() }
                else Modifier
            )
            // 阴影必须在 clip 之前：阴影画在形状外侧，clip 会把它切掉
            // V28c 性能：滚动期间去掉软阴影——阴影模糊随卡片每帧位移重栅格化，是滚动 GPU 主负载之一；
            // 滚动时卡片在动，阴影本就不可辨，去掉无观感损失却能显著降 janky。
            .glassShadow(if (isScrolling) 0.dp else elevation, shape)
            // V28c 性能：滚动期把 clip 折进 graphicsLayer（矩形 clip 的硬件层），整卡作为硬件层平移
            // 而非每帧重录 Canvas/封面；卡面圆角由 Canvas 圆角白片呈现，内容(封面已自圆角)方角裁切不可辨。
            // 静止期仍用圆角 clip(shape) 保证圆角观感。
            // V28e 性能：滚动简化模式下去掉圆角裁切（改矩形），去除 Skia 圆角 stencil 开销——
            // 15 卡+12 封面每帧的圆角 clip 是内容渲染 GPU 主负载之一；快速滚动时矩形不可辨，停下恢复圆角。
            // V28f 性能：滚动期（simplified）去掉 per-card graphicsLayer 离屏层 + 改矩形 clip——
            // 圆角 clip 在 Compose 必建硬件层、15 卡叠加是 GPU 合成主负载；矩形 clip 走 clipRect 内联、
            // 无额外 alpha 离屏层。静止期恢复圆角 + 按压透明度层（pressAlpha 反馈）。
            // V29 修复：滚动期恢复真实圆角。原 V28e 在滚动时改 `RectangleShape`，
            // 于是"一滑动所有卡片圆角消失、全变直角方块"，与封面变色的叠加正是用户说的"整屏糊成色块"。
            // 滚动期只保留 clip 这一层；静止期再叠 graphicsLayer{alpha} 做按压反馈。
            .then(
                if (simplified) Modifier.clip(shape)
                else Modifier.clip(shape).graphicsLayer { alpha = pressAlpha }
            )
    ) {
        // ① 模糊后的背景（玻璃的"看穿"来源）+ 边缘折射
        BackdropSample(bmp, origin, satFilter, tintAlpha, refractPx, radiusPx, simplified)
        // ② 内高光 + 色散描边（玻璃厚度感）+ 流光溢彩（相位由 GlassEdge 内部驱动）
        GlassEdge(radius, inset, gloss, borderAlpha, shimmer, simplified)
        // ③ 内容
        content()
    }
}

/**
 * 轻量表汇编（供 [GlassCardLight]）：仅 base 取样 + tint + 圆角 + 按压反馈。
 * 与完整 [GlassSurface] 的差异：**无折射环带、无 GlassEdge 四层描边**——这两者是
 * 列表滚动 GPU 卡顿的主因。轻量版视觉仍是"看穿玻璃"，只是少了一层透镜高潮感。
 */
@Composable
private fun GlassSurfaceLight(
    modifier: Modifier,
    blurred: @Composable () -> ImageBitmap?,
    radius: Dp,
    tintAlpha: Float,
    saturation: Float,
    brightness: Float,
    elevation: Dp,
    onClick: (() -> Unit)?,
    content: @Composable BoxScope.() -> Unit
) {
    val bmp = blurred()
    var origin by remember { mutableStateOf(IntOffset.Zero) }
    // 同完整卡：滚动中只降载修饰层，不牺牲玻璃骨架与圆角。
    val isScrolling by rememberUpdatedState(LocalGlassShimmerFrozen.current)
    val simplified by rememberUpdatedState(LocalGlassShimmerFrozen.current)
    // V30 性能：滚动期冻结"看穿"取样。lastPos 始终廉价记录真实坐标（不触发重组），
    // origin 仅在静止期更新；滚动期 origin 不写 → 不触发整卡重组，配合下方
    // BackdropSample(simplified) 跳过 drawImage，把滚动期"重组 + 裁剪取样"双开销砍掉。
    // 非 State 容器：始终记录真实坐标，但写入不触发重组（普通数组元素不可被快照观察）。
    val lastPos = remember { arrayOf(IntOffset.Zero) }
    LaunchedEffect(simplified) {
        // 滚动停止(simplified=false)时，用最后记录的坐标一次性恢复看穿，避免停止后背景错位。
        if (!simplified) origin = lastPos[0]
    }
    val shape = remember(radius) { RoundedCornerShape(radius) }
    val satFilter = remember(saturation, brightness) {
        ColorFilter.colorMatrix(glassColorMatrix(saturation, brightness))
    }
    val density = LocalDensity.current
    val radiusPx = remember(radius, density) { with(density) { radius.toPx() } }

    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val pressAlpha by animateFloatAsState(
        targetValue = if (pressed) GlassTokens.PressAlpha else 1f,
        animationSpec = tween(GlassTokens.PressMs),
        label = "glassPressLightAlpha"
    )

    Box(
        modifier = modifier
            .onGloballyPositioned { c ->
                // V30：lastPos 始终记录真实坐标（廉价、不触发重组）。
                // origin 仅在静止期更新：滚动期跳过 → 不触发整卡重组，配合
                // BackdropSample(simplified) 跳过 drawImage，消除滚动期每帧重组+取样双开销。
                val p = c.localToWindow(Offset.Zero)
                val new = IntOffset(p.x.roundToInt(), p.y.roundToInt())
                lastPos[0] = new
                if (!simplified) origin = new
            }
            .then(
                if (onClick != null) Modifier.clickable(
                    interactionSource = interaction,
                    indication = null,
                ) { onClick.invoke() }
                else Modifier
            )
            // V28c 性能：滚动期间去掉软阴影（同完整卡，避免每帧重栅格化模糊）。
            .glassShadow(if (isScrolling) 0.dp else elevation, shape)
            // V28e 性能：滚动简化模式下去掉圆角裁切（改矩形），去除 Skia 圆角 stencil 开销——
            // 15 卡+12 封面每帧的圆角 clip 是内容渲染 GPU 主负载之一；快速滚动时矩形不可辨，停下恢复圆角。
            // V28f 性能：滚动期（simplified）去掉 per-card graphicsLayer 离屏层 + 改矩形 clip——
            // 圆角 clip 在 Compose 必建硬件层、15 卡叠加是 GPU 合成主负载；矩形 clip 走 clipRect 内联、
            // 无额外 alpha 离屏层。静止期恢复圆角 + 按压透明度层（pressAlpha 反馈）。
            // V29 修复：滚动期恢复真实圆角。原 V28e 在滚动时改 `RectangleShape`，
            // 于是"一滑动所有卡片圆角消失、全变直角方块"，与封面变色的叠加正是用户说的"整屏糊成色块"。
            // 滚动期只保留 clip 这一层；静止期再叠 graphicsLayer{alpha} 做按压反馈。
            .then(
                if (simplified) Modifier.clip(shape)
                else Modifier.clip(shape).graphicsLayer { alpha = pressAlpha }
            )
    ) {
        // 仅中心看穿 + tint，无折射环带 / 无 GlassEdge
        BackdropSampleLite(bmp, origin, satFilter, tintAlpha, radiusPx, simplified)
        content()
    }
}

/** 轻量版：整卡 base 取样 + tint，去掉折射 clipPath 与重描边 */
@Composable
private fun BoxScope.BackdropSampleLite(
    bmp: ImageBitmap?,
    origin: IntOffset,
    satFilter: ColorFilter,
    tintAlpha: Float,
    radiusPx: Float,
    /** V28：滚动简化模式——跳过 drawImage，只保留半透明白片 + tint */
    simplified: Boolean = false
) {
    Canvas(modifier = Modifier.matchParentSize()) {
        if (bmp == null) {
            drawRoundRect(
                color = Color.White.copy(alpha = 0.55f),
                cornerRadius = CornerRadius(radiusPx, radiusPx)
            )
            return@Canvas
        }
        // V29 修复：滚动期**不再**用"半透明白片"顶替背景取样。
        // 原 V28 简化路径会把每张玻璃卡变成一块纯白色色块（看穿/描边/圆角同时丢失），
        // 用户观感 = "一滑动整个界面糊成色块，松手才恢复"。背景取样本身不贵——
        // 真正贵的是折射环带与流光溢彩，二者已各自按 simplified 在下方跳过，故此处恢复取样。
        val w = size.width
        val h = size.height
        val dw = w.toInt().coerceAtLeast(1)
        val dh = h.toInt().coerceAtLeast(1)
        // V30 性能：滚动简化模式跳过看穿取样（同 BackdropSample），仅留 tint，停滚后还原。
        if (!simplified) {
            val sx = origin.x.coerceIn(0, (bmp.width - dw).coerceAtLeast(0))
            val sy = origin.y.coerceIn(0, (bmp.height - dh).coerceAtLeast(0))
            drawImage(
                image = bmp,
                srcOffset = IntOffset(sx, sy),
                srcSize = IntSize(dw, dh),
                dstSize = IntSize(dw, dh),
                colorFilter = satFilter
            )
        }
        // tint：保证文字可读，给出玻璃体色
        drawRoundRect(
            brush = Brush.linearGradient(
                colorStops = arrayOf(
                    0.00f to GlassTokens.TintColor1.copy(alpha = tintAlpha * GlassTokens.TintStop1 * GlassTokens.TintScale),
                    0.46f to GlassTokens.TintColor2.copy(alpha = tintAlpha * GlassTokens.TintStop2 * GlassTokens.TintScale),
                    1.00f to GlassTokens.TintColor3.copy(alpha = tintAlpha * GlassTokens.TintStop3 * GlassTokens.TintScale)
                ),
                start = gradientStart(size, GlassTokens.TintAngleDeg),
                end = gradientEnd(size, GlassTokens.TintAngleDeg)
            ),
            cornerRadius = CornerRadius(radiusPx, radiusPx)
        )
    }
}

/** 从预生成的模糊位图中，按本卡在屏幕上的位置裁一块画出来 */
@Composable
private fun BoxScope.BackdropSample(
    bmp: ImageBitmap?,
    origin: IntOffset,
    satFilter: ColorFilter,
    tintAlpha: Float,
    refractPx: Float,
    radiusPx: Float,
    /** V28：滚动简化模式——去掉最重的折射环带（clipPath + 放大采样），只保留中心锐利看穿 + tint */
    simplified: Boolean = false
) {
    Canvas(modifier = Modifier.matchParentSize()) {
        // 背景尚未就绪（首帧）或生成失败：退化成半透明白片，保证内容始终可读
        if (bmp == null) {
            drawRoundRect(
                color = Color.White.copy(alpha = 0.55f),
                cornerRadius = CornerRadius(radiusPx, radiusPx)
            )
            return@Canvas
        }
        // V29 修复：滚动期**不再**用"半透明白片"顶替整张背景采样（同 BackdropSampleLite）。
        // 恢复中心的锐利看穿 + tint——这是液态玻璃的身份，丢了就只剩一张白卡。
        // 折射环带（V28e 认为最贵）仍在下方按 simplified 跳过，滚动期的降载由它承担。
        val w = size.width
        val h = size.height
        val dw = w.toInt().coerceAtLeast(1)
        val dh = h.toInt().coerceAtLeast(1)
        val sx = origin.x.coerceIn(0, (bmp.width - dw).coerceAtLeast(0))
        val sy = origin.y.coerceIn(0, (bmp.height - dh).coerceAtLeast(0))
        val srcW = dw.coerceAtMost((bmp.width - sx).coerceAtLeast(1))
        val srcH = dh.coerceAtMost((bmp.height - sy).coerceAtLeast(1))

        // V30 性能：滚动简化模式下跳过整张"看穿"取样（裁剪 + 色彩矩阵滤镜的逐帧 blit），
        // 仅保留 tint 渐变，卡片仍是玻璃质感；静止后 origin 恢复，看穿随之还原。
        if (!simplified) {
            // ① 中心区域：锐利看穿 —— 液态玻璃"透"的本质，不是毛玻璃
            drawImage(
                image = bmp,
                srcOffset = IntOffset(sx, sy),
                srcSize = IntSize(srcW, srcH),
                dstSize = IntSize(dw, dh),
                colorFilter = satFilter
            )
        }

        // ② 边缘折射环带：把边缘一圈的背景"放大采样"，模拟厚玻璃边缘的透镜位移。
        // 真实液态玻璃的招牌，就是这条"边缘把背景往外推、放大"的折射线。
        // V28 性能优化：滚动简化模式跳过折射环带，显著降低 clipPath + 放大采样的 GPU 负载。
        val band = refractPx.coerceAtMost(minOf(w, h) * 0.25f).coerceAtLeast(2f)
        if (!simplified && band >= 2f && w > band * 3 && h > band * 3) {
            val zoom = (1f + (refractPx * 2.4f) / dw).coerceAtMost(1.4f)
            val zw = (dw * zoom).roundToInt().coerceAtMost(bmp.width)
            val zh = (dh * zoom).roundToInt().coerceAtMost(bmp.height)
            val zx = (sx + (dw - zw) / 2f).roundToInt().coerceIn(0, (bmp.width - zw).coerceAtLeast(0))
            val zy = (sy + (dh - zh) / 2f).roundToInt().coerceIn(0, (bmp.height - zh).coerceAtLeast(0))
            clipPath(ringPath(size, radiusPx, band)) {
                drawImage(
                    image = bmp,
                    srcOffset = IntOffset(zx, zy),
                    srcSize = IntSize(zw.coerceAtLeast(1), zh.coerceAtLeast(1)),
                    dstSize = IntSize(dw, dh),
                    colorFilter = satFilter
                )
                // 折射边缘的极淡亮线，让透镜边界更"湿"、更像液体
                drawRoundRect(
                    color = Color.White.copy(alpha = 0.18f),
                    cornerRadius = CornerRadius(radiusPx, radiusPx)
                )
            }
            // 内壁折射分界线：强调玻璃"有厚度"的错觉（白色压到极淡，仅作若隐若现的折射暗示）
            val ir = (radiusPx - band).coerceAtLeast(0f)
            drawRoundRect(
                brush = Brush.linearGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.30f),
                        Color.White.copy(alpha = 0.06f)
                    ),
                    start = Offset(0f, 0f),
                    end = Offset(w * 0.32f, h)
                ),
                topLeft = Offset(band, band),
                size = Size(w - band * 2, h - band * 2),
                cornerRadius = CornerRadius(ir, ir),
                style = Stroke(width = 0.8f.dp.toPx())
            )
        }

        // ③ 极淡冷青蓝 tint（仅保证文字可读 + 给玻璃一缕体色，中心近乎全透）
        drawRoundRect(
            brush = Brush.linearGradient(
                colorStops = arrayOf(
                    0.00f to GlassTokens.TintColor1.copy(alpha = tintAlpha * GlassTokens.TintStop1 * GlassTokens.TintScale),
                    0.46f to GlassTokens.TintColor2.copy(alpha = tintAlpha * GlassTokens.TintStop2 * GlassTokens.TintScale),
                    1.00f to GlassTokens.TintColor3.copy(alpha = tintAlpha * GlassTokens.TintStop3 * GlassTokens.TintScale)
                ),
                start = gradientStart(size, GlassTokens.TintAngleDeg),
                end = gradientEnd(size, GlassTokens.TintAngleDeg)
            ),
            cornerRadius = CornerRadius(radiusPx, radiusPx)
        )
    }
}

/**
 * 沿 [radiusPx] 圆角矩形外沿，取宽度为 [band] 的环带路径（外圆角矩形 减去 内圆角矩形）。
 * 用于只在卡片边缘做折射采样。
 */
private fun ringPath(size: Size, radiusPx: Float, band: Float): Path {
    val w = size.width
    val h = size.height
    val r = radiusPx.coerceAtMost(minOf(w, h) / 2f)
    val outer = Path().apply {
        addRoundRect(RoundRect(0f, 0f, w, h, CornerRadius(r, r)))
    }
    val ir = (r - band).coerceAtLeast(0f)
    val inner = Path().apply {
        addRoundRect(RoundRect(band, band, (w - band).coerceAtLeast(band), (h - band).coerceAtLeast(band), CornerRadius(ir, ir)))
    }
    return Path.combine(PathOperation.Difference, outer, inner)
}

/**
 * CSS `linear-gradient(<deg> ...)` 的起止点换算（0deg 朝上、顺时针为正）。
 * 渐变线过中心，长度 = |w·sin| + |h·cos|，保证首尾色标正好落在形状两端。
 */
private fun gradientStart(size: Size, angleDeg: Float): Offset {
    val rad = Math.toRadians(angleDeg.toDouble())
    val dx = kotlin.math.sin(rad).toFloat()
    val dy = -kotlin.math.cos(rad).toFloat()
    val len = kotlin.math.abs(size.width * dx) + kotlin.math.abs(size.height * dy)
    return Offset(size.width / 2f - dx * len / 2f, size.height / 2f - dy * len / 2f)
}

private fun gradientEnd(size: Size, angleDeg: Float): Offset {
    val rad = Math.toRadians(angleDeg.toDouble())
    val dx = kotlin.math.sin(rad).toFloat()
    val dy = -kotlin.math.cos(rad).toFloat()
    val len = kotlin.math.abs(size.width * dx) + kotlin.math.abs(size.height * dy)
    return Offset(size.width / 2f + dx * len / 2f, size.height / 2f + dy * len / 2f)
}

/**
 * 玻璃边沿：内高光 + 外描边 + 顶部斜向光泽。
 * 内高光是"物理玻璃"感的主要来源——没有它，玻璃就退化成一张半透明卡片。
 *
 * [shimmer] / [shimmerPhase]（0→1 无限循环）：
 *  - 外缘色散描边的渐变角度随相位旋转 360°，让蓝/青/teal 色标沿边框循环流转 = "流光"；
 *  - 一道斜向镜面高光带沿玻璃表面缓缓掠过 = "溢彩"。两者合成苹果 Liquid Glass 的流光溢彩观感。
 */
@Composable
private fun BoxScope.GlassEdge(
    radius: Dp,
    inset: Float,
    gloss: Float,
    borderAlpha: Float,
    shimmer: Boolean = false,
    /** V28：滚动简化模式——裁掉柔光晕、内壁阴影、多层 rim、流光溢彩，只留顶部高光 + 单层 rim */
    simplified: Boolean = false
) {
    // 流光溢彩相位（80ms 步进慢扫光）。
    // ⚠️ 关键性能约束：相位状态**只在下面的 Canvas 绘制 lambda 内读取**。
    // 旧写法把相位值作为参数传进本组件 → 相位每跳一次就整卡重组 → 重建 kyant drawBackdrop
    // 节点（离屏 + 采样），空闲时也永不停歇地重绘，实测静止态 janky 30%。
    // 改为绘制期读取后，每次相位跳动只失效本层绘制，零重组。
    val phaseState = remember { mutableStateOf(0f) }
    LaunchedEffect(shimmer, simplified) {
        if (!shimmer || simplified) return@LaunchedEffect
        while (true) {
            delay(80)
            phaseState.value = (phaseState.value + 80f / GlassTokens.ShimmerPeriodMs) % 1f
        }
    }
    // graphicsLayer() 仅在本层会自行失效（shimmer 开）时才需要图层边界；
    // shimmer 关时它只是白白多出一个离屏图层，故按需添加。
    Canvas(modifier = Modifier.matchParentSize().then(if (shimmer) Modifier.graphicsLayer() else Modifier)) {
        // 相位在此读取（绘制期）：只失效本图层，不触发重组、不重录卡片本体。
        val shimmerPhase = if (shimmer) phaseState.value else 0f
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas
        // V29 修复：滚动期不再整段跳过边缘绘制。
        // 原 V28c 直接 return，导致卡片连"顶部高光 + 外描边"都没有，彻底退化成白板；
        // 而这里真正贵的 ②柔光晕 / ③内壁阴影 / ⑤镜面扫光在下面本就各自带 !simplified 闸门，
        // 故放开后滚动期只多画「① 顶部曲面高光 + ④ 单层 rim」——正是玻璃感的低成本骨架。
        val r = radius.toPx().coerceAtMost(minOf(w, h) / 2f)
        val bevel = 2.2f.dp.toPx()

        // 内部路径（内缩 bevel）：高光与阴影都沿它走，正好贴着玻璃内壁
        val innerPath = Path().apply {
            addRoundRect(
                RoundRect(
                    bevel, bevel, w - bevel, h - bevel,
                    CornerRadius((r - bevel).coerceAtLeast(0f))
                )
            )
        }

        // ① 顶部曲面高光（specular）——「水灵」湿边：高光像光打在玻璃上、顺着圆角滑落的柔光，
        // 而不是一道描上去的硬白线。峰值白略提，给边缘一抹"高光"。
        drawPath(
            path = innerPath,
            brush = Brush.verticalGradient(
                colors = listOf(
                    Color.White.copy(alpha = inset * 0.62f),
                    Color.White.copy(alpha = inset * 0.2f),
                    Color.Transparent
                ),
                startY = 0f,
                endY = h * 0.5f
            ),
            style = Stroke(width = 1.6f.dp.toPx())
        )

        // ② 顶部柔光晕：盖一层很轻的白雾，给玻璃体一点体积（绝不整片铺白）
        if (!simplified) {
            drawRoundRect(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        Color.White.copy(alpha = gloss * 0.35f),
                        Color.Transparent
                    ),
                    startY = 0f,
                    endY = h * 0.18f
                ),
                topLeft = Offset.Zero,
                size = size,
                cornerRadius = CornerRadius(r, r)
            )
        }

        // ③ 底部内壁阴影：玻璃底沿压一道弱暗边，制造"有厚度的实体"重量感
        if (!simplified) {
            drawPath(
                path = innerPath,
                brush = Brush.verticalGradient(
                    colors = listOf(
                        Color.Transparent,
                        Color.Black.copy(alpha = 0.15f)
                    ),
                    startY = h * 0.55f,
                    endY = h
                ),
                style = Stroke(width = 2.4f.dp.toPx())
            )
        }

        // ④ 外缘"水灵"湿边：把白边从「硬描线」改成「由内向外逐渐晕染」的柔光。
        // V28 性能优化：由 6 层同心描边降为 3 层，减少约 50% rim draw call；
        // 视觉仍保持渐变晕染过渡（alpha 0.06 → 0.28 → 0.55），近距离几乎无差。
        // V28 简化模式：滚动期间只画 1 层 rim，进一步降低描边开销。
        val rimBand = 5f.dp.toPx()
        val rimSteps = if (simplified) 1 else 3
        val rimAlphas = if (simplified) listOf(0.55f) else listOf(0.06f, 0.28f, 0.55f)
        val rimWidths = if (simplified) listOf(3.0f) else listOf(1.8f, 2.4f, 3.0f)
        val rimColor = GlassTokens.Rim.Highlight
        for (i in 0 until rimSteps) {
            // V28c 修复：simplified 模式 rimSteps=1 时 (rimSteps-1)=0 → 0/0=NaN → inset=NaN
            // → Offset(NaN,NaN)=Offset.Unspecified → drawRoundRect 抛 "Offset is unspecified" 崩溃
            // （仅在滚动简化绘制路径触发，正好卡住帧率测量）。分母至少为 1。
            val denom = (rimSteps - 1).coerceAtLeast(1)
            val t = i.toFloat() / denom
            val inset = rimBand * (1f - t) + 0.2f.dp.toPx()
            val ir = (r - inset).coerceAtLeast(0f)
            drawRoundRect(
                color = rimColor.copy(alpha = rimAlphas[i] * borderAlpha),
                topLeft = Offset(inset, inset),
                size = Size((w - inset * 2).coerceAtLeast(0f), (h - inset * 2).coerceAtLeast(0f)),
                cornerRadius = CornerRadius(ir, ir),
                style = Stroke(width = rimWidths[i].dp.toPx())
            )
        }
        // 流光态叠加：极淡冷色渐变描边（蓝→青流转），只做"色彩流动"，不再是一道硬白线
        if (!simplified && shimmer) {
            val rimAngle = 145f + shimmerPhase * GlassTokens.ShimmerHueSweepDeg
            drawRoundRect(
                brush = Brush.linearGradient(
                    colorStops = arrayOf(
                        // 色散描边四段：冷蓝 → 亮蓝 → 青 → 浅蓝（玻璃断面的折射冷光）
                        0.00f to GlassTokens.Rim.Dispersion1.copy(alpha = 0.42f * borderAlpha),
                        0.30f to GlassTokens.Rim.Dispersion2.copy(alpha = 0.48f * borderAlpha),
                        0.62f to GlassTokens.Rim.Dispersion3.copy(alpha = 0.42f * borderAlpha),
                        1.00f to GlassTokens.Rim.Dispersion4.copy(alpha = 0.42f * borderAlpha)
                    ),
                    start = gradientStart(size, rimAngle),
                    end = gradientEnd(size, rimAngle)
                ),
                topLeft = Offset.Zero,
                size = size,
                cornerRadius = CornerRadius(r, r),
                style = Stroke(width = 1.2f.dp.toPx())
            )
        }

        // ⑤ 镜面扫光（溢彩）：一道斜向高光带沿表面缓缓掠过，是"流光溢彩"的动感来源。
        // 仅 shimmer 开启时绘制；斜带中心沿对角线从 (-0.4→1.4) 移动，循环往复。
        if (!simplified && shimmer) {
            val t = -0.4f + shimmerPhase * 1.8f
            val sx = t * w
            val sy = t * h
            clipPath(innerPath) {
                drawRoundRect(
                    brush = Brush.linearGradient(
                        colorStops = arrayOf(
                            0.00f to Color.White.copy(alpha = 0f),
                            0.50f to Color.White.copy(alpha = GlassTokens.ShimmerSweepAlpha * gloss),
                            1.00f to Color.White.copy(alpha = 0f)
                        ),
                        start = Offset(sx, sy),
                        end = Offset(sx + w * 0.55f, sy + h * 0.55f)
                    ),
                    topLeft = Offset(bevel, bevel),
                    size = Size(w - bevel * 2, h - bevel * 2),
                    cornerRadius = CornerRadius((r - bevel).coerceAtLeast(0f)),
                    style = Fill
                )
            }
        }
    }
}

/** 阴影：品牌紫调，避免中性灰阴影把玻璃"压脏" */
private fun Modifier.glassShadow(elevation: Dp, shape: RoundedCornerShape): Modifier =
    this.shadow(
        elevation = elevation,
        shape = shape,
        clip = false,
        ambientColor = GlassTokens.Brand.copy(alpha = GlassTokens.ContentShadow),
        spotColor = GlassTokens.Brand.copy(alpha = GlassTokens.ContentShadow)
    )

/**
 * 饱和 + 亮度合成矩阵（原型：backdrop-filter: saturate(--g-sat) brightness(--g-bright)）。
 * 两个矩阵都无平移项，故可直接在饱和度系数上乘亮度系数，一次 filter 完成。
 */
private fun glassColorMatrix(s: Float, bright: Float): ColorMatrix {
    val inv = 1f - s
    val r = 0.213f * inv * bright
    val g = 0.715f * inv * bright
    val b = 0.072f * inv * bright
    val sat = s * bright
    return ColorMatrix(
        floatArrayOf(
            r + sat, g, b, 0f, 0f,
            r, g + sat, b, 0f, 0f,
            r, g, b + sat, 0f, 0f,
            0f, 0f, 0f, 1f, 0f
        )
    )
}

/**
 * 非玻璃的可点击元素统一按压过渡：列表行、返回按钮、行项图标、更多等。
 * 与 [GlassSurface] 内部按压动画同一套系数（缩小 + 回弹），保证全站手感一致。
 *
 * 用法：把裸 `clickable {}` 换成 `.pressClick {}` 即可获得按压反馈。
 */
internal fun Modifier.pressClick(onClick: () -> Unit): Modifier = composed {
    val interaction = remember { MutableInteractionSource() }
    val currentOnClick by rememberUpdatedState(onClick)
    val pressed by interaction.collectIsPressedAsState()
    val pressScale by animateFloatAsState(
        targetValue = if (pressed) GlassTokens.PressScale else 1f,
        animationSpec = tween(GlassTokens.PressMs),
        label = "pressClick"
    )
    val pressAlpha by animateFloatAsState(
        targetValue = if (pressed) GlassTokens.PressAlpha else 1f,
        animationSpec = tween(GlassTokens.PressMs),
        label = "pressClickAlpha"
    )
    Modifier
        .graphicsLayer {
            scaleX = pressScale
            scaleY = pressScale
            alpha = pressAlpha
        }
        .clickable(
            interactionSource = interaction,
            indication = null
        ) { currentOnClick() }
}
