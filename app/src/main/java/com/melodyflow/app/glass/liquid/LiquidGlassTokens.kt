package com.melodyflow.app.glass.liquid

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.melodyflow.app.glass.GlassTokens

/**
 * 液态玻璃设计令牌。
 *
 * ## 两个变体
 * - [Regular]:默认。用于工具条、标签栏、悬浮按钮、模态这类**浮动层**。
 * - [Clear]  :高透明。仅用于压在媒体/封面之上的播放控件 —— 需要看清背后的画面。
 *
 * ## 纪律
 * 玻璃是调料不是主菜:[Regular]/[Clear] **只**给浮动层用。
 * 列表项、卡片、表格单元格一律不套玻璃(沿用既有 SilkSurface/白底实现)。
 *
 * ## 半径上限
 * 模糊半径默认不超过 20dp;中低端由 [LiquidGlassSpec.resolve] 收到 8dp;
 * 平面档直接不施加模糊。原因: 半径每翻一倍,RenderEffect 的采样成本同量级上升。
 */
data class LiquidGlassSpec internal constructor(
    /** 背景模糊半径 */
    val blurRadius: Dp,
    /** 背景饱和度提升 1.0 = 原色 */
    val saturation: Float,
    /** 叠在模糊之上的白色体色 alpha(保证玻璃上文字达 WCAG AA) */
    val tintAlpha: Float,
    /** 边缘高光强度 */
    val highlightAlpha: Float,
    /** 投影高度 */
    val elevation: Dp,
    /** 边缘描边宽度 */
    val borderWidth: Dp,
    /** 噪点因子:磨砂质感的来源,0 = 完全干净 */
    val noiseFactor: Float
) {
    /**
     * 按档位裁剪:把「设计师给的值」收敛进「这台机器能扛的预算」。
     * 这里是唯一的降级收敛点 —— 业务侧只认 [Regular]/[Clear],不写 if (Build.VERSION...)。
     */
    fun resolve(tier: GlassTier): LiquidGlassSpec {
        val capDp = when (tier) {
            GlassTier.FULL -> DeviceCapability.MAX_BLUR_DP
            GlassTier.FROSTED -> DeviceCapability.FROSTED_MAX_BLUR_DP
            // 平面档不模糊:这里的 0 不是"看不见",而是"根本不创建 RenderEffect"
            GlassTier.FLAT -> 0f
        }
        val cap = capDp.dp
        val applied = if (cap == 0.dp) 0.dp else blurRadius.coerceAtMost(cap)
        return copy(
            blurRadius = applied,
            // 平面上用不透明度换取可读性:没有模糊兜底,必须靠体色把背后的内容压住
            tintAlpha = if (tier == GlassTier.FLAT) (tintAlpha + FLAT_TINT_BOOST).coerceAtMost(0.92f) else tintAlpha,
            noiseFactor = if (tier == GlassTier.FLAT) 0f else noiseFactor
        )
    }

    private companion object {
        /** 平面档额外补足的体色 alpha */
        const val FLAT_TINT_BOOST = 0.24f
    }
}

/**
 * 旧 liquid 栈（kt 玻璃）的**材质规格**：模糊半径 / 饱和 / 体色 / 高光 / 投影 / 描边宽度。
 *
 * ⚠️ 2026-09-24 审计收口：本对象的"形状"与"色"两节曾经是**第三套独立令牌**
 * （28.dp / 999.dp / 0xFFF7FAFF / 0xFFCFE0F5 …），与 [GlassTokens] 各写一遍。
 * 审计比对后发现它们全是主令牌的重复取值，故已全部改为**别名**——
 * 这里只保留"材质规格"这一件主令牌没有表达的东西（玻璃档位参数），
 * 形状与颜色一律回 [GlassTokens] 取。**禁止在本文件再写新的 dp / Color 字面量。**
 */
object LiquidGlassTokens {

    // ================= 形状:同心 =================

    /**
     * 嵌套圆角工具:外层 → 内层递减,保证视觉上共享圆心。
     * 例:外 26dp 的容器里放 20dp 的按钮 → [nested] 得到 22dp,而不是随手写一个数。
     */
    fun nested(outer: Dp, step: Dp = 4.dp): Dp = (outer - step).coerceAtLeast(0.dp)

    /** 浮动层标准圆角（= [GlassTokens.Radius.Float]） */
    val FloatRadius: Dp = GlassTokens.Radius.Float
    /** 顶栏圆角（= [GlassTokens.Radius.TopBar]，比浮动层略收） */
    val TopBarRadius: Dp = GlassTokens.Radius.TopBar
    /** 胶囊控件（= [GlassTokens.Radius.Capsule]） */
    val CapsuleRadius: Dp = GlassTokens.Radius.Capsule

    // ================= GPU 预算 =================

    /** 同屏玻璃元素上限。超过即降级为平面 —— 此处限制玻璃数量,避免 GPU 过载。 */
    const val MAX_CONCURRENT_GLASS = 5

    // ================= 变体 =================

    /** 默认变体:工具条 / 标签栏 / FAB / 模态 */
    val Regular = LiquidGlassSpec(
        blurRadius = 20.dp,
        saturation = 1.18f,
        // 2026-09-23：0.42 → 0.26。0.42 的体色把玻璃压成了"白色塑料板"，
        // 对齐 Operit 的浅色玻璃体色（0.16），在保留可读性的前提下露出磨砂质感。
        tintAlpha = 0.26f,
        highlightAlpha = 0.70f,
        elevation = 12.dp,
        borderWidth = 1.2.dp,
        noiseFactor = 0.12f
    )

    /** 高透明变体:压在媒体/封面之上的播放控件 */
    val Clear = LiquidGlassSpec(
        blurRadius = 24.dp,
        saturation = 1.30f,
        // 2026-09-23：0.26 → 0.16，对齐 Operit 浅色玻璃体色
        tintAlpha = 0.16f,
        highlightAlpha = 0.85f,
        elevation = 10.dp,
        borderWidth = 1.0.dp,
        noiseFactor = 0.08f
    )

    // ================= 色（全部为 GlassTokens 别名，勿写新值） =================

    /** 玻璃体色（= [GlassTokens.TintColor1]，冷白略偏青，不用纯白免得发灰） */
    val TintColor: Color = GlassTokens.TintColor1
    /** 边缘高光（= [GlassTokens.Rim.Highlight]） */
    val HighlightColor: Color = GlassTokens.Rim.Highlight
    /** 冷色描边:玻璃断面那一圈冷光（= [GlassTokens.Rim.Dispersion1]） */
    val BorderColor: Color = GlassTokens.Rim.Dispersion1
    /** 背景主色（= [GlassTokens.TintColor2]） */
    val BackdropColor: Color = GlassTokens.TintColor2

    /** 文字对比度保险:深底上再压一层暗化层,保证 WCAG AA */
    const val SCRIM_ON_DARK = 0.35f
}

/**
 * 把 [LiquidGlassSpec] 的投影落在品牌紫上,与既有 v19 玻璃同色 ——
 * 中性灰阴影会把玻璃压脏,这是既有早就验证过的结论,这里沿用。
 */
internal val LiquidGlassSpecShadowColor: Color get() = GlassTokens.Brand
