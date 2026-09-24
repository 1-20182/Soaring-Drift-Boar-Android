package com.melodyflow.app.glass.liquid.gs

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.melodyflow.app.glass.GlassTokens
import com.melodyflow.app.glass.liquid.GlassTier

/**
 * 统一 Glass Design System —— 三级玻璃阶梯 + 七层渲染规格。
 *
 * ## 为什么是三级
 * 每级对应一个明确的**载体与可读性需求**（GlassSystem 纪律：玻璃是调料不是主菜）：
 * - [LEVEL_1] 浮层装饰态：顶栏 / Tab 栏 / 悬浮键 —— 背后是被看穿的背景，可读性主要靠文字色 + 极淡 tint。
 * - [LEVEL_2] 承载内容：迷你播放器 / 底部 Bar / 弹出面板 —— 玻璃要同时承载文字与控件，tint 略实。
 * - [LEVEL_3] 模态/对话框 / 抽屉 —— 背后内容必须被压到不干扰，靠实 tint + 更大模糊补足对比度。
 *
 * ## 七层渲染管线（[GlassStyle]，视觉真源 apple Liquid Glass）
 * 1. Blur 层        —— 背景真实模糊（Haze / RenderEffect）
 * 2. Tint 层        —— 冷白 / 封面融合色相层（渐变体色）
 * 3. Refraction 层  —— 边缘透镜位移（水滴 / 玻璃球 / 液态胶体的"证据"，克制）
 * 4. Specular 层    —— 跟手 + 呼吸驱动的动态高光
 * 5. Inner Glow 层  —— 中央柔和辉光（取背景 / 封面主色）
 * 6. Edge Light 层  —— 边缘聚光（比中心亮），左上光源渐落，非纯白描边
 * 7. Noise 层       —— 极轻微屏幕上材质噪点（visionOS），去塑料感
 */
enum class GlassLevel {
    /** 装饰态：顶栏 / 标签栏 / 悬浮键 */
    LEVEL_1,
    /** 内容态：迷你播放器 / 底部控制台 / 浮层面板 */
    LEVEL_2,
    /** 模态态：对话框 / 抽屉 / 大面板 */
    LEVEL_3;

    companion object {
        fun fromTier(tier: GlassTier): GlassLevel = LEVEL_2
    }
}

/**
 * 单个玻璃档位的**完整七层参数**。设计师在此定义观感，渲染器按 [tier] 再做预算裁剪。
 *
 * @param blurRadius       层1 背景模糊半径
 * @param saturation       模糊之上饱和度（Refraction 之前）
 * @param tintColor        层2 玻璃体色（未融合时会叠半透明，保留可读性）
 * @param tintAlpha        层2 tint 基准不透明度；随 LEVEL 上调（3>2>1）
 * @param tintAngleDeg     层2 体色渐变角度（0 朝上，顺时针）
 * @param refraction      层3 边缘折射幅度 0..1（像素位移强度，越靠近边缘越强；Apple 风格很克制）
 * @param refractionBand   层3 折射环带宽度（px 归一），越窄透镜感越强
 * @param specularStrength 层4 动态高光强度
 * @param specularSize     层4 高光点半径（px 归一）
 * @param glowColor        层5 内辉光颜色（默认冷白，可传封面主色做融合）
 * @param glowStrength     层5 辉光强度
 * @param edgeLight        层6 边缘聚光强度（0 = 无，1 = 最大）
 * @param edgeFeather      层6 聚光从边界向内衰减宽度（px 归一）
 * @param noiseFactor      层7 噪点强度（0 = 无）
 * @param highlightColor   边缘/高光颜色（默认白）
 * @param borderWidth      兼容旧 border 的细冷色描边（用于 FLAT 平面档兜底边缘）
 */
data class GlassStyle(
    val blurRadius: Dp,
    val saturation: Float,
    val tintColor: Color,
    val tintAlpha: Float,
    val tintAngleDeg: Float,
    val refraction: Float,
    val refractionBand: Float,
    val specularStrength: Float,
    val specularSize: Float,
    val glowColor: Color,
    val glowStrength: Float,
    val edgeLight: Float,
    val edgeFeather: Float,
    val noiseFactor: Float,
    val highlightColor: Color,
    val borderWidth: Dp
) {
    /** 投射到 [GlassLevel]，供不 care 档位细节的调用方使用 */
    fun leveled(level: GlassLevel): GlassStyle = when (level) {
        GlassLevel.LEVEL_1, GlassLevel.LEVEL_2, GlassLevel.LEVEL_3 -> this
    }
}

/**
 * GlassSystem 统一注册表 —— 全项目唯一玻璃令牌来源。
 *
 * 纪律：任何页面不允许单独定义玻璃参数；一律从这里按 [GlassLevel] 取档。
 */
object GlassSystem {

    // -------------------- 色（必须声明在 Level 预设之前：Level 的初始化器会在对象初始化期调用 style()） --------------------

    /** 玻璃体色基（v19 冷白体系：略偏青，不发灰）——= 主令牌 [GlassTokens.TintColor1]，勿另立数值 */
    val TintColorBase: Color = GlassTokens.TintColor1
    /** 中央辉光基色（可被封面融合替换） */
    // token-audit-exempt-begin 光学常量：辉光叠加色，纯白是"不加色偏"的物理默认值，
    // 进色板反而会被误当成品牌色使用。
    val glowColorBase: Color = Color(0xFFFFFFFF)
    // token-audit-exempt-end

    private fun style(
        blur: Dp,
        sat: Float,
        tint: Color,
        a: Float,
        refr: Float,
        band: Float,
        spec: Float,
        specSize: Float,
        glow: Float,
        edge: Float,
        feather: Float,
        noise: Float
    ) = GlassStyle(
        blurRadius = blur,
        saturation = sat,
        tintColor = TintColorBase,
        tintAlpha = a,
        tintAngleDeg = 158f,
        refraction = refr,
        refractionBand = band,
        specularStrength = spec,
        specularSize = specSize,
        glowColor = glowColorBase,
        glowStrength = glow,
        edgeLight = edge,
        edgeFeather = feather,
        noiseFactor = noise,
        highlightColor = Color.White,
        borderWidth = 1.0.dp
    )

    // -------------------- 三级预设（Apple Liquid Glass 级参数） --------------------

    /** LEVEL_1 装饰态：最透，看穿背景，只靠边缘聚光 + 动态高光"显形" */
    val Level1: GlassStyle = style(
        blur = 18.dp, sat = 1.16f, tint = TintColorBase, a = 0.16f,
        refr = 0.45f, band = 0.14f, spec = 0.55f, specSize = 0.16f,
        glow = 0.20f, edge = 0.60f, feather = 0.22f, noise = 0.20f
    )

    /** LEVEL_2 内容态：迷你播放器 / 底栏 —— 边缘折射与内辉光最强，塑造"液态胶体" */
    val Level2: GlassStyle = style(
        blur = 22.dp, sat = 1.22f, tint = TintColorBase, a = 0.34f,
        refr = 0.55f, band = 0.16f, spec = 0.70f, specSize = 0.13f,
        glow = 0.30f, edge = 0.75f, feather = 0.24f, noise = 0.28f
    )

    /** LEVEL_3 模态态：最实，压住背后内容，模糊最大 */
    val Level3: GlassStyle = style(
        blur = 30.dp, sat = 1.20f, tint = TintColorBase, a = 0.62f,
        refr = 0.35f, band = 0.12f, spec = 0.40f, specSize = 0.18f,
        glow = 0.18f, edge = 0.55f, feather = 0.20f, noise = 0.20f
    )

    /** 读取某级样式；[tier] 用于未来按设备收紧（当前 GlassStyle 已含强度克制，配合 budget 交付给渲染层） */
    fun of(level: GlassLevel): GlassStyle = when (level) {
        GlassLevel.LEVEL_1 -> Level1
        GlassLevel.LEVEL_2 -> Level2
        GlassLevel.LEVEL_3 -> Level3
    }

    // -------------------- 预算（统一在此收紧，业务不写 if） --------------------

    /** 同屏**真模糊玻璃**上限（沿用 Haze 预算概念，转入本系统统一管理） */
    const val MAX_CONCURRENT_GLASS = 6
    /** 同屏 **AGSL 像素着色器**上限（独立于 Haze 预算：着色器叠加是另一类 GPU 负载） */
    const val MAX_CONCURRENT_SHADERS = 3

    /** 呼吸调制幅度：音乐/呼吸带给玻璃的 scale 幅度（±0.6%，用户可感知、不干扰） */
    const val PulseScaleAmplitude = 0.006f
    /** 呼吸调制幅度：边缘聚光 / 辉光的增量幅度 */
    const val PulseGlowAmplitude = 0.03f
    /** 无播放时的慢呼吸周期（ms），让静止玻璃也有"活着"的生命感 */
    const val IdleBreathMs = 5200L

    // -------------------- 形状 --------------------

    // 档位圆角一律回主令牌取（原先是本文件独立写的一档，属第三套令牌，已收编）。
    val RadiusLevel1 = GlassTokens.Radius.TopBar
    val RadiusLevel2 = GlassTokens.Radius.Float
    val RadiusLevel3 = RadiusLevel2
    val CapsuleRadius = GlassTokens.Radius.Capsule

    fun radius(level: GlassLevel): Dp = when (level) {
        GlassLevel.LEVEL_1 -> RadiusLevel1
        GlassLevel.LEVEL_2 -> RadiusLevel2
        GlassLevel.LEVEL_3 -> RadiusLevel3
    }
}