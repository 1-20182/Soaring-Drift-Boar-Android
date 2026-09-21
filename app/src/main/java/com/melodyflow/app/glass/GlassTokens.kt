package com.melodyflow.app.glass

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * v19 透明玻璃体系 · 设计令牌
 *
 * ⚠️ 视觉真源：用户参考图（清透冷蓝玻璃，背景极淡青蓝晕染）。
 * 本文件数值按参考图与 v19 玻璃架构对齐；改设计请以参考图为准。
 *
 * 体系要点（用户定稿）：
 *  - 背景 = **近白底 + 极淡冷色光斑 + 锐利细节层**：参考图为几乎纯白、带青蓝晕染的底子。
 *  - 内容卡 = **液态玻璃**：中心锐利看穿（~98.5% 透明），边缘有透镜折射 + 顶部高光 + 底部阴影。
 *  - 浮层（MiniPlayer / 底部 Tab）= 同样走液态玻璃，仅比内容卡多一点点体色保证可读。
 */
object GlassTokens {

    // ---------------- 内容卡（液态玻璃） ----------------
    /** --g-blur —— 内容卡背景模糊。刻意保留很小数值：要"看穿"，不是磨砂。 */
    const val ContentBlurPx = 2.5f
    /** --g-tint:.22 —— 白色填充不透明度基准值 */
    const val ContentTint = 0.22f

    /**
     * ⚠️ 关键：原型里 --g-tint 从不是"整块平铺"，而是**渐变的三段系数**。
     * 实际不透明度均值约 0.10；若整块平铺会退化成白瓷。
     */
    const val TintStop1 = 0.55f
    const val TintStop2 = 0.35f
    const val TintStop3 = 0.45f
    /** 渐变三段色：参考图为清透玻璃，用极淡冷白 */
    val TintColor1 = Color(0xFFF4FAFF)
    val TintColor2 = Color(0xFFF5F8FF)
    val TintColor3 = Color(0xFFF4FFFA)
    /** 渐变角度 158deg（CSS 约定：0deg 朝上、顺时针） */
    const val TintAngleDeg = 158f

    /**
     * 玻璃透度倍率：1.0 = v19 定稿原值；>1 更实，<1 更透。
     * 演进：0.5 → 0.2 → 0.30 → 0.10（液态玻璃：中心几乎只剩 1.2% 不透明度，
     * 即 98.8% 透明，完全靠边缘高光 + 折射线 + 底部阴影"撑"出玻璃实体）。
     */
    const val TintScale = 0.06f
    /**
     * --g-sat：内容卡取**清晰背景**，仅轻提色 20%，避免整体过蓝。
     */
    const val ContentSaturation = 1.20f
    /** --g-bright:1.0 —— 锐利看穿下不额外提亮 */
    const val ContentBrightness = 1.0f
    /**
     * --g-inset：顶部曲面高光（specular）强度。液态玻璃靠这道"湿边"显形。
     */
    const val ContentInset = 0.80f
    /**
     * --g-gloss：顶部高光带强度。仅在顶部 ~18% 区域亮起，给玻璃体一点体积感。
     */
    const val ContentGloss = 0.90f
    /** --g-shadow:.18 —— 投影强度 */
    const val ContentShadow = 0.18f
    /** --g-border:1.0 —— 描边强度（白边 = 玻璃断面的高光） */
    const val ContentBorderAlpha = 0.5f
    /** --g-refract:34 —— 边缘折射：透镜位移带，液态感来源 */
    const val ContentRefract = 34f

    // ---------------- 浮层（液态玻璃，仅多一丝体色） ----------------
    /** --f-tint:.10 —— 浮层同样液态透明，极淡体色 */
    const val FloatTint = 0.10f
    /** --f-blur:40px —— 保留，但浮层也允许背景锐利看穿 */
    const val FloatBlurPx = 40f
    /** --f-sat:120% —— 浮层锐利看穿，几乎不额外提色 */
    const val FloatSaturation = 1.20f
    /** --f-refract:28 */
    const val FloatRefract = 28f

    // ---------------- 抽屉 / 大面板（磨砂玻璃） ----------------
    /**
     * 抽屉面板**必须**挡住后面的主页内容，否则两边文字叠在一起不可读。
     * 因此取 40px 模糊背景（blurLarge）而非清晰 base，并叠加较高不透明度的白底。
     * 0.72 = 磨砂玻璃体色：既保留玻璃质感，又保证面板内文字 100% 可读。
     */
    const val PanelTint = 0.72f
    /**
     * 抽屉打开时主页的退让：缩放 + 右移，明确"主页被推到后面"的层次。
     *
     * 【验收口径】面板宽度已收窄到屏幕 1/2，主页仍有半屏可见。
     * 退让只做"层次提示"，不能把主页再推出屏幕——曾经 0.94f / 56px 叠加
     * 82% 宽的面板后主页几乎完全消失，故收敛为 0.965f / 26px。
     */
    const val DrawerPageScale = 0.965f
    const val DrawerPageShiftPx = 26f

    // ---------------- 流光溢彩（Apple Liquid Glass 对标） ----------------
    /**
     * 流光溢彩动画周期（ms）：边缘虹彩流转 + 镜面高光扫光一圈的时长。
     * 取 5.2s 让"流光"缓慢优雅，不喧宾夺主（苹果液态玻璃约为 4~6s 级别的慢周期）。
     */
    const val ShimmerPeriodMs = 5200L
    /** 镜面扫光带峰值不透明度（再乘 gloss 系数）；克制，仅作"掠过"暗示 */
    const val ShimmerSweepAlpha = 0.30f
    /** 边缘虹彩旋转总角度：0→360 让蓝/青/teal 色标沿边框循环流转，即"流光" */
    const val ShimmerHueSweepDeg = 360f

    // ---------------- 按压过渡动画 ----------------
    /** 可点击卡按下时的缩放（轻微缩小，营造"按下去"的物理回馈） */
    const val PressScale = 0.97f
    /** 按下时透出的透明度（配合缩放，让玻璃更多透出背景） */
    const val PressAlpha = 0.88f
    /** 按压 / 回弹动画时长（ms） */
    const val PressMs = 130
    /** 底部 Tab 按压更明显：缩放更小、时程更长，避免"啪嗒一下就切过去" */
    const val TabPressScale = 0.90f
    const val TabPressMs = 170

    // ---------------- 形状与尺寸 ----------------
    /** --g-radius:26px */
    val RadiusCard: Dp = 26.dp
    /** 浮层胶囊圆角 */
    val RadiusFloat: Dp = 28.dp
    /** --pad:16px */
    val Pad: Dp = 16.dp
    /** --mini-w:248px */
    val MiniPlayerWidth: Dp = 248.dp
    val MiniPlayerHeight: Dp = 56.dp
    /** 底部三 Tab 胶囊 */
    val TabWidth: Dp = 232.dp
    val TabHeight: Dp = 56.dp

    // ---------------- 文字与品牌色 ----------------
    val Ink = Color(0xFF2B2740)
    val InkSub = Color(0xFF6B6486)
    val Ink3 = Color(0xFF9A94B2)
    val Brand = Color(0xFF7A63C4)
    val Brand2 = Color(0xFFA98FE0)

    // ---------------- 背景光斑 ----------------
    /** 光斑配色：低饱和晕染，避免整体过蓝 */
    val BlobColors: List<Pair<Color, Color>> = listOf(
        Color(0xFFD6C8FF) to Color(0xFFF0E8FF), // 淡紫 → 近白
        Color(0xFFC8E0FF) to Color(0xFFE8F4FF), // 淡蓝 → 近白
        Color(0xFFC0F0E8) to Color(0xFFE8F8F4), // 淡青 → 近白
        Color(0xFFD0D8FF) to Color(0xFFF0F2FF), // 淡蓝紫 → 近白
        Color(0xFFC8E8FF) to Color(0xFFEAF4FF)  // 淡蓝 → 青白
    )

    /**
     * 光斑布局（相对屏幕宽高的比例坐标 + 直径比例）。
     */
    val BlobLayout: List<BlobSpec> = listOf(
        BlobSpec(0.10f, 0.06f, 0.62f, 0),
        BlobSpec(0.92f, 0.16f, 0.58f, 1),
        BlobSpec(0.18f, 0.40f, 0.50f, 2),
        BlobSpec(0.86f, 0.52f, 0.56f, 3),
        BlobSpec(0.48f, 0.30f, 0.46f, 4)
    )

    data class BlobSpec(
        val cx: Float,
        val cy: Float,
        val sizeRatio: Float,
        val colorIndex: Int
    )

    // ---------------- 锐利细节层（玻璃折射的"证据"） ----------------
    object SharpDetail {
        /** 横向细线（浅蓝紫），穿过卡片区域 */
        val LineColor = Color(0xFFAEBEEA)
        const val LineAlpha = 0.38f
        /** 斜线（浅青），位于屏幕下方 */
        val DiagonalColor = Color(0xFF9BD4EC)
        const val DiagonalAlpha = 0.46f
        /** 圆环（浅紫蓝） */
        val RingColor = Color(0xFFBCC8F0)
        const val RingAlpha = 0.44f
        /** 点阵（浅灰蓝） */
        val DotColor = Color(0xFF9BA6CE)
        const val DotAlpha = 0.34f
    }

    // ---------------- 用户自定义背景的调性管线 ----------------
    object TonePipeline {
        const val BlurPx = 14f
        const val WhiteVeilAlpha = 0.42f
        const val Saturation = 0.62f
        const val Brightness = 1.06f
    }
}
