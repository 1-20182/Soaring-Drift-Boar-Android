package com.melodyflow.app.glass.liquid

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.highlight.HighlightStyle
import com.kyant.backdrop.shadow.Shadow
import com.melodyflow.app.glass.GlassTokens
import com.melodyflow.app.anim.MfSprings
import com.melodyflow.app.glass.LocalGlassShimmerFrozen
import com.melodyflow.app.glass.LocalLiquidGlassBackdrop
import com.melodyflow.app.glass.lensSafe
import com.melodyflow.app.glass.liquid.gs.GlassLevel
import java.util.concurrent.atomic.AtomicInteger

/**
 * GPU 预算闸门:限制「同时活着的玻璃」数量。
 *
 * 同屏每有一个真背景模糊 hint,就意味着一次离屏合成 + 一次 RenderEffect 采样。
 * 5 个是中低端 GPU 的安全线;第 6 个起自动转平面,宁可少一分质感,不能掉帧。
 * ——此处限制玻璃数量,避免 GPU 过载。
 */
internal class GlassBudget(private val max: Int) {
    private val live = AtomicInteger(0)
    val active: Int get() = live.get()

    fun tryAcquire(): Boolean {
        val n = live.incrementAndGet()
        return if (n <= max) true else {
            live.decrementAndGet()
            false
        }
    }

    fun release() {
        if (live.get() > 0) live.decrementAndGet()
    }
}

/**
 * 玻璃上下文:一个屏幕一把(或按分页各一把),内含本域的设备分级与预算。
 *
 * 2026-09-23 重构:Haze 已移除,真背景模糊改走 kyant/backdrop 的 drawBackdrop(根层 layerBackdrop
 * 捕获整屏背景,卡片直接采样)。故本环境不再持有 HazeState,只保留设备分级与预算闸门。
 */
class KTGlassEnvironment internal constructor(
    val tier: GlassTier,
    internal val budget: GlassBudget,
) {
    val supportsBlur: Boolean get() = tier.supportsBlur
}

internal val LocalKTGlass = staticCompositionLocalOf<KTGlassEnvironment?> { null }

/**
 * 建立一块玻璃域。挂在屏幕根节点(一般是背景容器的外层)。
 *
 * 用法骨架:
 * ```
 * val env = rememberKTGlassEnvironment()
 * CompositionLocalProvider(LocalKTGlass provides env) {
 *     Image(backdrop, modifier = Modifier.fillMaxSize().ktGlassSource(env))  // ① 背景源(kyant 自动捕获,此处为兼容保留 no-op)
 *     ...内容...
 *     KTGlassSurface { /* ② 浮动层 */ }
 * }
 * ```
 */
@Composable
fun rememberKTGlassEnvironment(context: android.content.Context): KTGlassEnvironment {
    val tier = remember(context) { DeviceCapability.current(context) }
    return remember(tier) {
        KTGlassEnvironment(
            tier = tier,
            budget = GlassBudget(LiquidGlassTokens.MAX_CONCURRENT_GLASS),
        )
    }
}

/**
 * 标记**背景源**。kyant/backdrop 在根层通过 layerBackdrop 自动捕获整屏背景,
 * 卡片直接 drawBackdrop 采样即可,无需逐屏标记源。此函数保留签名仅为兼容既有调用点,现为 no-op。
 */
fun Modifier.ktGlassSource(env: KTGlassEnvironment): Modifier = this

/**
 * 对外唯一玻璃组件:统一入口 [KTGlassSurface]。
 *
 * 内部按设备等级三分支:
 * - FULL / FROSTED → kyant:drawBackdrop 真背景采样 + 模糊 + (FULL 且非滚动时)lens 折射色散
 * - FLAT / 超预算 / 非 active → 不透明度 + 描边 + 投影,零离屏、零捕获
 * - 滚动期(LocalGlassShimmerFrozen=true)→ **仍保持 blur 磨砂**，仅关掉 lens 折射以省 GPU
 *
 * @param spec  令牌档位,默认 [LiquidGlassTokens.Regular];播放控件请传 [LiquidGlassTokens.Clear]
 * @param active false 表示该浮层当前不可见(如轮播非激活页),届时彻底停止背景捕获
 * @param level GlassSystem 液态玻璃档位 —— 控制折射/边缘聚光/高光/辉光的强度阶级（默认 LEVEL_2）
 */
@Composable
fun KTGlassSurface(
    modifier: Modifier = Modifier,
    spec: LiquidGlassSpec = LiquidGlassTokens.Regular,
    radius: Dp = LiquidGlassTokens.FloatRadius,
    active: Boolean = true,
    level: GlassLevel = GlassLevel.LEVEL_2,
    onClick: (() -> Unit)? = null,
    /**
     * 高光样式。默认 45° 定向高光（适合矩形/胶囊直边）。
     * **正圆或大圆角控件须传 `GlassHighlightRound`**：定向高光在圆周上会退化出
     * 两个亮斑 + 两个零点，边光断成两截。详见 `GlassHighlight.kt`。
     */
    highlightStyle: HighlightStyle = HighlightStyle.Default,
    content: @Composable BoxScope.() -> Unit
) {
    val env = LocalKTGlass.current
    // 没有提供环境时不猜 dissolved 不崩:退化成平面,与「尚未接入」的页面行为一致。
    val tier = env?.tier ?: GlassTier.FLAT

    // 预算闸门:每份实例只申请一次,DisposableEffect 里归还。
    val granted = remember(env) { env?.budget?.tryAcquire() ?: false }
    DisposableEffect(env, granted) {
        onDispose { if (granted) env?.budget?.release() }
    }

    // 令牌先按档位裁剪,再 remember —— 此后任何重组都复用同一个实例,不会重建模糊参数。
    val resolved = remember(spec, tier) { spec.resolve(tier) }
    val shape = remember(radius) { RoundedCornerShape(radius) }
    // 此处缓存模糊参数,避免每帧重建 RenderEffect
    val isLightGlass = LiquidGlassTokens.TintColor.luminance() >= 0.5f

    // kyant 根层 Backdrop(由应用根 rememberLayerBackdrop + layerBackdrop 注入)
    val backdrop: Backdrop? = LocalLiquidGlassBackdrop.current
    // 滚动冻结:冻结期跳过昂贵的 drawBackdrop 采样,改静态 tint,守住 90Hz 帧预算
    val frozen = LocalGlassShimmerFrozen.current

    val visible = active && granted
    // 2026-09-23 对齐 Operit：磨砂**常驻**。
    // 原「滚动期冻结 → useBlur=false → 退化成静态白片」已移除：滚动时玻璃突然从磨砂变白片，
    // 正是用户说的"一滑动就不是玻璃了"。改为滚动期照常 blur 采样，只关掉最贵的 lens 折射。
    val useBlur = visible && env?.supportsBlur == true && backdrop != null
            && resolved.blurRadius > 0.dp

    Box(
        modifier = modifier
            .glassPressable(onClick)
            .then(
                when {
                    // ① 高端/中端:kyant 真背景采样 + 模糊(+FULL 折射色散)
                    useBlur -> Modifier.drawBackdrop(
                        backdrop = backdrop!!,
                        shape = { shape },
                        effects = {
                            vibrancy()
                            // 磨砂 blur：常驻，滚动期也不关（玻璃的身份）
                            blur(resolved.blurRadius.toPx())
                            // 折射/色散：仅静止期（滚动时观感无差，GPU 差别显著）
                            // 带几何自适应：38dp 汉堡键这类小控件上收窄折射高度，避免中轴暗缝。
                            if (tier == GlassTier.FULL && !frozen) {
                                lensSafe()
                            }
                        },
                        highlight = {
                            Highlight(
                                width = resolved.borderWidth,
                                blurRadius = resolved.borderWidth * 2.4f,
                                alpha = if (isLightGlass) 0.62f else 0.50f,
                                style = highlightStyle,
                            )
                        },
                        shadow = {
                            Shadow(
                                radius = resolved.elevation,
                                color = LiquidGlassSpecShadowColor.copy(alpha = GlassTokens.ContentShadow),
                            )
                        },
                        onDrawSurface = {
                            drawRect(LiquidGlassTokens.TintColor.copy(alpha = resolved.tintAlpha))
                        }
                    )
                    // ② 低端 / 冻结 / 无 backdrop Fallback:纯色底 + 边缘高光,零离屏分配
                    visible -> Modifier
                        .background(
                            color = LiquidGlassTokens.TintColor.copy(alpha = resolved.tintAlpha),
                            shape = shape
                        )
                        .shadow(
                            elevation = resolved.elevation,
                            shape = shape,
                            clip = false,
                            ambientColor = LiquidGlassSpecShadowColor.copy(alpha = GlassTokens.ContentShadow),
                            spotColor = LiquidGlassSpecShadowColor.copy(alpha = GlassTokens.ContentShadow)
                        )
                    // ③ 不可见/超预算:完全不画背景相关层,只留内容
                    else -> Modifier
                }
            )
            .then(
                if (visible && !useBlur) Modifier.border(
                    width = resolved.borderWidth,
                    color = LiquidGlassTokens.BorderColor.copy(alpha = resolved.highlightAlpha),
                    shape = shape
                ) else Modifier
            )
            .clip(shape)
            // 2026-09-23：对齐 Operit——玻璃面只用 kyant drawBackdrop 一套引擎。
            // 自研 gsLiquid(第二套 AGSL 玻璃)已摘除，避免两套引擎在同一节点叠加(冗余离屏 + 潜在渲染树问题)。
    ) {
        content()
    }
}

/**
 * 按压 + 点击:动画只改 graphicsLayer 的 scale/alpha,不触发任何重组或重新布局。
 * (项目红线:动效靠 Choreographer / graphicsLayer,不要靠重建树。)
 */
@Composable
private fun Modifier.glassPressable(onClick: (() -> Unit)?): Modifier {
    if (onClick == null) return this
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) GlassTokens.PressScale else 1f,
        animationSpec = MfSprings.Press,
        label = "ktGlassPress"
    )
    return this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .clickable(
            interactionSource = interaction,
            indication = null
        ) { onClick() }
}

/**
 * 便捷函数:给任意已有子结构套玻璃(不切默认 parametrics)。
 */
@Composable
fun KTGlassCapsule(
    modifier: Modifier = Modifier,
    spec: LiquidGlassSpec = LiquidGlassTokens.Regular,
    active: Boolean = true,
    onClick: (() -> Unit)? = null,
    /** 短胶囊（两端半圆占主导）传 `GlassHighlightRound`；长胶囊保持默认定向高光。 */
    highlightStyle: HighlightStyle = HighlightStyle.Default,
    content: @Composable BoxScope.() -> Unit
) = KTGlassSurface(
    modifier = modifier,
    spec = spec,
    radius = LiquidGlassTokens.CapsuleRadius,
    active = active,
    onClick = onClick,
    highlightStyle = highlightStyle,
    content = content
)

/** 供既有页面一次性注入环境 */
@Composable
fun ProvideKTGlass(
    context: android.content.Context,
    content: @Composable () -> Unit
) {
    val env = rememberKTGlassEnvironment(context)
    CompositionLocalProvider(LocalKTGlass provides env) { content() }
}
