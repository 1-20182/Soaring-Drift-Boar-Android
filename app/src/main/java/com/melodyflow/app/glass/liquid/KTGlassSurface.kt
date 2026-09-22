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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.melodyflow.app.glass.GlassTokens
import com.melodyflow.app.glass.liquid.gs.GlassLevel
import com.melodyflow.app.glass.liquid.gs.GlassSystem
import com.melodyflow.app.glass.liquid.gs.gsLiquid
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.haze
import dev.chrisbanes.haze.hazeChild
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
 * 玻璃上下文:一个屏幕一把(或按分页各一把),内含本域的 Haze 状态与预算。
 */
class KTGlassEnvironment internal constructor(
    val tier: GlassTier,
    internal val budget: GlassBudget,
    /** 平面档为 null —— 不持有任何 Haze 句柄,连离屏图层都不会被创建。 */
    internal val hazeState: HazeState?
) {
    val supportsBlur: Boolean get() = tier.supportsBlur && hazeState != null
}

internal val LocalKTGlass = staticCompositionLocalOf<KTGlassEnvironment?> { null }

/**
 * 建立一块玻璃域。挂在屏幕根节点(一般是背景容器的外层)。
 *
 * 用法骨架:
 * ```
 * val env = rememberKTGlassEnvironment()
 * CompositionLocalProvider(LocalKTGlass provides env) {
 *     Image(backdrop, modifier = Modifier.fillMaxSize().ktGlassSource(env))  // ① 标记背景源
 *     ...内容...
 *     KTGlassSurface { /* ② 浮动层 */ }
 * }
 * ```
 */
@Composable
fun rememberKTGlassEnvironment(context: android.content.Context): KTGlassEnvironment {
    val tier = remember(context) { DeviceCapability.current(context) }
    // 只有支持模糊时才创建 HazeState:平面档连这个对象都不必存在。
    val hazeState = remember(tier) { if (tier.supportsBlur) HazeState() else null }
    return remember(tier, hazeState) {
        KTGlassEnvironment(
            tier = tier,
            budget = GlassBudget(LiquidGlassTokens.MAX_CONCURRENT_GLASS),
            hazeState = hazeState
        )
    }
}

/**
 * 标记**背景源**。必须在背景内容上执行一次,玻璃层才知道去哪里取样。
 * 平面档直接返回原 Modifier —— 此处为性能降级分支,原因:低端机不承担任何背景捕获。
 */
fun Modifier.ktGlassSource(env: KTGlassEnvironment): Modifier {
    val state = env.hazeState ?: return this
    return this.haze(
        state = state,
        // 缓存样式对象:滚动过程中不要每帧重建 RenderEffect 参数
        style = HazeStyle(
            tint = LiquidGlassTokens.TintColor.copy(alpha = 0.0f),
            blurRadius = DeviceCapability.MAX_BLUR_DP.dp,
            noiseFactor = 0f
        )
    )
}

/**
 * 对外唯一玻璃组件:统一入口 [KTGlassSurface]。
 *
 * 内部按设备等级三分支:
 * - FULL / FROSTED → Haze:hazeChild 真背景模糊(这两个档只在模糊半径上差一档)
 * - FLAT / 超预算 / 非 active → 不透明度 + 描边 + 投影,零离屏、零捕获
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
    val hazeStyle = remember(resolved) {
        HazeStyle(
            tint = LiquidGlassTokens.TintColor.copy(alpha = resolved.tintAlpha),
            blurRadius = resolved.blurRadius,
            noiseFactor = resolved.noiseFactor
        )
    }

    val visible = active && granted
    val useBlur = visible && env?.supportsBlur == true && resolved.blurRadius > 0.dp

    Box(
        modifier = modifier
            .glassPressable(onClick)
            .shadow(
                elevation = if (useBlur || !visible) resolved.elevation else 0.dp,
                shape = shape,
                clip = false,
                ambientColor = LiquidGlassSpecShadowColor.copy(alpha = GlassTokens.ContentShadow),
                spotColor = LiquidGlassSpecShadowColor.copy(alpha = GlassTokens.ContentShadow)
            )
            .then(
                when {
                    // ① 高端/中端:Haze 真背景模糊
                    useBlur -> Modifier.hazeChild(
                        state = env!!.hazeState!!,
                        shape = shape,
                        style = hazeStyle
                    )
                    // ② 低端 Fallback:此处为低端机 Fallback 分支,零离屏分配,仅纯色底 + 边缘高光
                    visible -> Modifier.background(
                        color = LiquidGlassTokens.TintColor.copy(alpha = resolved.tintAlpha),
                        shape = shape
                    )
                    // ③ 不可见/超预算:完全不画背景相关层,只留内容
                    else -> Modifier
                }
            )
            .then(
                if (useBlur || visible) Modifier.border(
                    width = resolved.borderWidth,
                    color = LiquidGlassTokens.BorderColor.copy(alpha = resolved.highlightAlpha),
                    shape = shape
                ) else Modifier
            )
            .clip(shape)
            .gsLiquid(
                style = GlassSystem.of(level),
                radius = radius,
                breathing = useBlur // 仅有真模糊的环境才保持逐帧呼吸；纯平面档静止，省电省 GPU
            )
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
        animationSpec = tween(GlassTokens.PressMs),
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
        ) { android.util.Log.d("KGSDBG", "KTGlassSurface clickable onClick FIRED"); onClick() }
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
    content: @Composable BoxScope.() -> Unit
) = KTGlassSurface(
    modifier = modifier,
    spec = spec,
    radius = LiquidGlassTokens.CapsuleRadius,
    active = active,
    onClick = onClick,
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
