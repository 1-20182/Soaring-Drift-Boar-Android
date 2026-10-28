package com.melodyflow.app.glass

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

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

    /** 实心墨（反馈胶囊底） */
    val Solid = Color(0xFF14130F)

    /** 实心墨之上的反白字 */
    val SolidInk = Color(0xFFFBFAF7)


    // ---------------- 内容卡（液态玻璃） ----------------
    /**
     * --g-blur —— 磨砂源模糊半径。
     *
     * 2026-09-23 重构：由 2.5f（近乎不模糊的"锐利看穿"）改为 20f。
     * 现在整屏只做**一次** CPU 模糊生成 [GlassBackdrop.blurSmall]，所有玻璃卡采样它，
     * GPU 侧零逐卡 blur —— 同屏 10+ 张卡也能保持磨砂观感且不掉帧。
     */
    const val ContentBlurPx = 20f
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
    /** --f-tint —— 浮层体色。磨砂化后 blur 变强、体色需略提，保证浮层文字可读 */
    const val FloatTint = 0.18f
    // ⚠️ 2026-09-28：原 `FloatBlurPx = 40f` 已删除。它唯一的下游是
    // `GlassBackdrop.build()` 里生成 `blurLarge`（第三张全屏位图），而 blurLarge
    // 全项目零消费点（浮层实走 `FloatFrostBlur` 的 GPU 侧模糊）。令牌与它的消费者
    // 一起退场，避免留下"看着像在用、其实没人读"的悬空常量。
    /** --f-sat:120% —— 浮层锐利看穿，几乎不额外提色 */
    const val FloatSaturation = 1.20f
    /** --f-refract:28 */
    const val FloatRefract = 28f

    // ---------------- 磨砂模糊半径（2026-09-23：全部改走 kyant drawBackdrop 真·磨砂） ----------------
    /**
     * 内容卡磨砂半径。对齐参考项目 Operit 的 `liquidGlass(blurRadius = 10.dp)`；
     * 平板视距更远，取 14dp 让磨砂感更明确。
     */
    val ContentFrostBlur: Dp = 14.dp
    /** 轻量列表行磨砂半径（略收——列表同屏卡片多，兼顾滚动帧预算） */
    val ContentFrostBlurLight: Dp = 12.dp
    /** 浮层（MiniPlayer / 底部 Tab）磨砂半径 */
    val FloatFrostBlur: Dp = 24.dp
    /** 抽屉 / 大面板磨砂半径（更重，把背后主页内容压成柔和背景） */
    val PanelFrostBlur: Dp = 32.dp

    // ---------------- 抽屉 / 大面板（磨砂玻璃） ----------------
    /**
     * 抽屉面板**必须**挡住后面的主页内容，否则两边文字叠在一起不可读。
     * 因此叠加较高不透明度的白底（0.72 = 磨砂玻璃体色），既保留玻璃质感，
     * 又保证面板内文字 100% 可读；面板自身的磨砂由 `PanelFrostBlur` 的 GPU 侧模糊提供。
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
    /**
     * 光斑整体不透明度（0-255）。2026-09-28 用户口径「换成极浅冷白渐变、别花里胡哨」：
     * 由 172 压到 60（约 1/3）。保留这么一点点是为了**给玻璃留可折射的内容**——
     * 全白背景下玻璃卡会退化成塑料白片，观感反而更差；但整体观感必须是"干净的白"。
     */
    const val GradientBlobAlpha = 60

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
    /**
     * 2026-09-28 用户口径「不花里胡哨」：本组透明度整体压到原来的约 40%。
     *
     * 它们的存在意义是**给玻璃提供可折射的高频内容**（纯色背景上玻璃会看不见），
     * 但此前 0.34–0.46 的透明度足以让它们在白底上显形为肉眼可见的线条与圆环 ——
     * 这正是"花里胡哨"的一半来源。压淡后：静止细看仍有极淡纹理，整体则是干净的白。
     */
    object SharpDetail {
        /** 横向细线（浅蓝紫），穿过卡片区域 */
        val LineColor = Color(0xFFAEBEEA)
        const val LineAlpha = 0.15f
        /** 斜线（浅青），位于屏幕下方 */
        val DiagonalColor = Color(0xFF9BD4EC)
        const val DiagonalAlpha = 0.18f
        /** 圆环（浅紫蓝） */
        val RingColor = Color(0xFFBCC8F0)
        const val RingAlpha = 0.17f
        /** 点阵（浅灰蓝） */
        val DotColor = Color(0xFF9BA6CE)
        const val DotAlpha = 0.13f
    }

    // ---------------- 用户自定义背景的调性管线 ----------------
    object TonePipeline {
        const val BlurPx = 14f
        const val WhiteVeilAlpha = 0.42f
        const val Saturation = 0.62f
        const val Brightness = 1.06f
    }

    // ================================================================
    // 统一设计语言（Glass Music 2.0 / P0 · Unified Design Language）
    //
    // 背景：审计发现 26 个二级/三级页各自写值——字号散成 19 种、圆角散成 15 种、
    // 硬编码色值 60+ 处（同一品牌紫被手抄 5 次），导致「不同页面像不同 App」。
    // 以下三组令牌是**唯一真源**，所有页面只允许消费令牌，不得再写字面量。
    // ================================================================

    /**
     * 排版阶梯（Typography）。
     *
     * 8 级，覆盖从大标题到最小注释的全部层级。用法：`Text("…", style = GlassTokens.Type.Title2, color = …)`
     * —— 只给字号/字重/行高，**颜色留给调用方**（同一字级在不同底色上需要不同墨色）。
     *
     * 收敛对照（旧 → 新）：
     *  - 17.sp W800            → [Title1]（二级页顶栏标题）
     *  - 15.sp W800 / 16.sp    → [Title2]（卡内主标题）
     *  - 13.5.sp W700 / 14.sp  → [Title3]（列表行标题）
     *  - 13.sp / 12.5.sp       → [Body]
     *  - 11.5.sp W700/800      → [Label]（按钮、数值强调）
     *  - 11.sp / 10.sp         → [Caption]
     *  - 10.5.sp / 9.5.sp      → [Micro]
     */
    object Type {
        /** 超大数字（性能页 FPS 这类"一屏一个"的指标） */
        val Hero = TextStyle(fontSize = 34.sp, fontWeight = FontWeight.W800, lineHeight = 40.sp)
        /** 统计数字（卡片内的"共 N 首 / N 次"等计数锚点） */
        val Stat = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.W800, lineHeight = 28.sp)
        /** 页面级大数字/大标题（如"共 128 首"） */
        val Display = TextStyle(fontSize = 26.sp, fontWeight = FontWeight.W800, lineHeight = 32.sp)
        /** 二级页顶栏标题 */
        val Title1 = TextStyle(fontSize = 17.sp, fontWeight = FontWeight.W800, lineHeight = 22.sp)
        /** 卡内主标题 */
        val Title2 = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.W800, lineHeight = 20.sp)
        /** 列表行标题 / 小卡标题 */
        val Title3 = TextStyle(fontSize = 13.5.sp, fontWeight = FontWeight.W700, lineHeight = 18.sp)
        /** 正文 */
        val Body = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.W500, lineHeight = 18.sp)
        /** 按钮 / 标签 / 数值强调 */
        val Label = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.W700, lineHeight = 15.sp)
        /** 次要说明文字 */
        val Caption = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.W500, lineHeight = 15.sp)
        /** 最小注释（页脚版本号、单位等） */
        val Micro = TextStyle(fontSize = 10.5.sp, fontWeight = FontWeight.W500, lineHeight = 14.sp)

        /** 语义别名：顶栏标题 */
        val TopBarTitle = Title1
        /** 语义别名：卡片主标题 */
        val CardTitle = Title2
        /** 语义别名：列表行标题 */
        val RowTitle = Title3
    }

    /**
     * 行高阶梯（Leading）——2026-09-24 审计补。
     *
     * 为什么必须单独成组：[Type] 自带的 lineHeight 是**单行控件**用的紧凑行距（≈1.3×字号），
     * 而中文多行段落要 ≈1.45~1.6× 才不挤。审计发现 26 个页面各自写 15/16/17/18/19/21.sp
     * —— 这是继字号之后的**第二套隐形体系**（同一字级被写了 3 个不同行高）。
     * 现收敛为固定 4 档，页面只能从这里取，不得再写 `.sp` 字面量。
     *
     * 用法：`Text(…, fontSize = GlassTokens.Type.Body.fontSize, lineHeight = GlassTokens.Leading.Body, …)`
     */
    object Leading {
        /** 截断标题：`maxLines ≤ 2` 且在固定高度卡片内，紧凑到 1.23× 以免撑破卡高 */
        val Tight: TextUnit = 16.sp
        /** 正文单行 / 短行（13sp ≈1.45×） */
        val Body: TextUnit = 19.sp
        /** 正文多行段落（13sp ≈1.6×，中文段落推荐档） */
        val BodyLoose: TextUnit = 21.sp
        /** 说明 / 标签多行（11~11.5sp ≈1.5×） */
        val Desc: TextUnit = 17.sp
    }

    /**
     * 字距阶梯（Tracking）。仅两档，覆盖"小字在浅底上加宽补偿"与"大数字展示加宽"两种诉求。
     */
    object Tracking {
        /** 常规加宽（小字级可读性补偿） */
        val Wide: TextUnit = 0.3.sp
        /** 数字 / 展示级标题加宽 */
        val Display: TextUnit = 0.5.sp
    }

    /**
     * 圆角阶梯（Corner Radius）。
     *
     * 6 级，收敛原本散落的 15 种取值。**同心原则**：嵌套容器用
     * `LiquidGlassTokens.nested(outer)` 递减，而不是随手写一个新数。
     */
    object Radius {
        /** 大面板 / 抽屉（与 RadiusFloat 同级，用于非浮层的整块面板） */
        val Panel: Dp = 24.dp
        /** 内容卡（= 既有 RadiusCard，保持玻璃观感不变） */
        val Card: Dp = GlassTokens.RadiusCard
        /** 浮层胶囊 / 顶栏之外的大圆角 */
        val Float: Dp = GlassTokens.RadiusFloat
        /**
         * 顶栏玻璃条（比 [Float] 略收，18dp）。
         * 从 `LiquidGlassTokens.TopBarRadius` 收编而来——原先是第三套令牌里的独立数值，
         * 收编后只此一处定义。
         */
        val TopBar: Dp = 18.dp
        /** 中卡 / 内嵌卡片 / 图表块 */
        val Block: Dp = 20.dp
        /** 标签 / 分段控件 / 缩略图 */
        val Chip: Dp = 16.dp
        /** 输入框 / 按钮 */
        val Field: Dp = 14.dp
        /** 小控件（图标底座、开关轨道） */
        val Small: Dp = 12.dp
        /** 图标方底座 */
        val Icon: Dp = 10.dp
        /** 角标 / 色块 / 极小的标签底色（比 [Icon] 更小的一档，原散落 2/5/6/8.dp） */
        val Tag: Dp = 6.dp
        /** 胶囊（自动取一半高度） */
        val Capsule: Dp = 999.dp
    }

    /**
     * 骨架尺寸（Page Layout）。
     *
     * 二级/三级页共用的固定尺寸。**顶栏高 + 状态栏 = [PageTop]**，
     * 内容区一律 `padding(top = Layout.PageTop, bottom = Layout.PageBottom)`，
     * 顶栏层一律 `statusBarsPadding().padding(top = Layout.TopBarInset)`。
     *
     * ⚠️ 曾经 GlassPlaylistsScreen 单独写了 148.dp（比其他页多 44dp），
     * 是「不同页面像不同 App」最直接的一条罪证——现已统一到本令牌。
     */
    object Layout {
        /** 二级页内容起始（状态栏 + 顶栏 + 呼吸间距） */
        val PageTop: Dp = 104.dp
        /**
         * Tab 根页（主页 / 搜索 / 资料库）内容起始。
         * 它们的顶栏不是浮动层（首块内容本身就是头部：问候语 / 搜索框 / 登录卡），
         * 因此不按 [PageTop] 让位，只需让开系统状态栏。
         */
        val PageTopTab: Dp = 60.dp
        /**
         * Tab 根页在**汉堡键可见**时的额外让位（60 + 28 = 88）。
         * 横屏下抽屉改由右缘把手唤出、汉堡键隐藏（见 `if (!isLandscape())`），故横屏不加此项，
         * 否则会给一个不存在的按钮留出 28dp 空隙（三个 Tab 根页起始位置随之分裂）。
         */
        val HamburgerClearance: Dp = 28.dp
        /** 左上角悬浮汉堡键距状态栏的内缩（主页 / 资料库共用，勿各写一份） */
        val HamburgerStart: Dp = 14.dp
        val HamburgerTop: Dp = 10.dp
        /** 底部留白：给全局 MiniPlayer + 三 Tab 浮层让位 */
        val PageBottom: Dp = 120.dp
        /** 顶栏层距状态栏的内缩 */
        val TopBarInset: Dp = 8.dp
        /** 页面左右统一内边距 */
        val PageHPad: Dp = 16.dp
        /**
         * 横屏二级页内容最大宽度（超出则居中排布，两侧留背景）。
         *
         * 为什么需要：大屏（平板 / 展开态折叠屏）横屏时若让内容铺满，一行内
         * "封面在最左、主操作按钮在最右"会相距上千 px —— 实测 1920px 屏上内容宽 1335px，
         * 歌名与按钮隔着一整个屏幕，行被彻底拉散。限宽居中是 Spotify 平板版式的同思路做法。
         *
         * 只作用于**二级页**（[com.melodyflow.app.glass.PageScaffold] 内容与顶栏）：
         * 主页 / 资料库横屏走 [com.melodyflow.app.glass.LandscapeTwoPane] 双栏，本就不需要限宽。
         */
        val LandscapeContentMaxW: Dp = 720.dp
        /** 列表行内边距 */
        val RowHPad: Dp = 14.dp
        val RowVPad: Dp = 12.dp
        /** 列表内行间距 */
        val RowGap: Dp = 4.dp
        /**
         * 方块网格 / 横滑方块行的块间距（快捷入口 3×2 与「为你推荐」横滑行共用）。
         * 收口原因：两处若各写一个 11dp，改版时必然只改一处 → 两行方块左右不齐。
         */
        val BlockGap: Dp = 11.dp
        /**
         * 横滑方块行的单块宽度。
         * 取 108dp 的依据：一屏（360dp 逻辑宽 - 两侧 16dp 页边）露出约 3 块，
         * 与 Spotify 竖屏主页"一排露出 2.5~3 张"的密度一致。
         */
        val BlockWidth: Dp = 108.dp
    }

    // ---------------- 统一语义色（消除重复手抄的品牌紫/分隔线/轨道） ----------------

    /**
     * 冷启动背景兜底色（= `res/values/colors.xml` 的 `mf_window_bg`，值 #EEF4FB）。
     *
     * 用途：背景位图（[GlassBackdropCache] 的磨砂源 / 锐利壁纸）在**冷启动首帧尚未就绪**时，
     * 留在屏幕上的底色。2026-09-28：默认背景改为极浅冷白渐变后，本兜底色同步由深蓝 #0B1430
     * 改浅（红线3 松绑，详见 colors.xml）——原「白闪」风险随背景变浅而消失，新的风险是
     * 「深色闪」，故 **禁改深色**。
     */
    val BackdropFallback: Color = Color(0xFFEEF4FB)

    /**
     * 分隔线。原本各页手写 `Color(0xFF7A63C4).copy(alpha = 0.09f)`，
     * 品牌紫被抄了 5 次——此处收敛为唯一真源。
     */
    val Divider: Color = Color(0xFF7A63C4).copy(alpha = 0.09f)
    /** 开关/进度条的未激活轨道 */
    val TrackIdle: Color = Color(0xFF7A63C4).copy(alpha = 0.18f)
    /** 进度条底色 */
    val TrackSubtle: Color = Color(0xFF7A63C4).copy(alpha = 0.14f)
    /** 幽灵按钮（次级动作）底色 */
    val GhostSurface: Color = Color.White.copy(alpha = 0.32f)
    /** 表单输入框底色（比幽灵按钮更实，保证文字可读） */
    val FieldSurface: Color = Color.White.copy(alpha = 0.55f)
    /** 封面上的极淡细白边（让封面在玻璃上读起来像独立实体） */
    val CoverHairline: Color = Color.White.copy(alpha = 0.06f)
    /**
     * 圆形封面**外侧**的实白环（180dp 大圆盘封面用）。
     * 与 [CoverHairline] 区分：Hairline 是压在图上的一层极淡内边，Ring 是图外一圈实环，
     * 用于让大圆盘从背景里"抠"出来。两者不可互相替代。
     */
    val CoverRing: Color = Color.White.copy(alpha = 0.55f)
    /** 品牌实底上的内容色（文字 / 图标 / 描边）——点击态、CTA 按钮文字的统一来源 */
    val OnBrand: Color = Color.White
    /**
     * 品牌实底上的半透明载面（次级药丸按钮 / 标签底）。
     * 与 [GhostSurface] 取值相同但**语义不同**：Ghost 用在浅色玻璃上，本令牌用在品牌实色上，
     * 分开命名是为了让"在什么底上"这件事在代码里可读。
     */
    val OnBrandVeil: Color = Color.White.copy(alpha = 0.32f)
    /** 全屏压暗遮罩（展开播放器底、拖动预览底）。需要透出下层时自行 `.copy(alpha = …)` */
    val Scrim: Color = Color.Black
    /** 不透明实心面（二维码卡等必须完全遮住玻璃的浮层） */
    val SurfaceSolid: Color = Color.White
    /** 品牌色的浅色承载面（chip / 选中态底） */
    val BrandSurface: Color = Color(0xFF7A63C4).copy(alpha = 0.12f)
    /** 状态色：成功 */
    val Success: Color = Color(0xFF3CA45C)
    /** 状态色：成功（青绿变体，用于缓存命中等轻量正反馈） */
    val SuccessSoft: Color = Color(0xFF4CAF88)
    /** 状态色：警示 */
    val Warning: Color = Color(0xFFE0678E)
    /** 状态色：危险 / 删除 */
    val Danger: Color = Color(0xFFE05050)
    /** 状态色：表单错误提示（偏玫红，比 Danger 柔和） */
    val DangerSoft: Color = Color(0xFFD34F6E)

    // ---------------- 头像渐变（抽屉用户卡 / 设置页登录卡共用） ----------------
    /** 已登录头像渐变起 */
    val AvatarFrom: Color = Color(0xFFB9A3FF)
    /** 已登录头像渐变止 */
    val AvatarTo: Color = Color(0xFFFFC2DC)
    /** 未登录头像渐变起（去饱和） */
    val AvatarIdleFrom: Color = Color(0xFFD8D2E8)
    /** 未登录头像渐变止 */
    val AvatarIdleTo: Color = Color(0xFFE8D8E0)

    /**
     * 数据可视化调色板。
     * 用于存储占用构成、分类占比等图表——**同一语义永远用同一序位**，
     * 避免同类图表在不同页用不同颜色。
     */
    object Chart {
        /** 序位 1：主项（音频）——= 品牌紫 */
        val Series1: Color = Brand
        /** 序位 2：图片 */
        val Series2: Color = Color(0xFF8FD9E8)
        /** 序位 3：歌词 */
        val Series3: Color = Color(0xFFFFC79E)
        /** 序位 4 */
        val Series4: Color = Color(0xFFFF9F5A)
        /** 序位 5 */
        val Series5: Color = Color(0xFFE0709A)
    }

    // ---------------- 渐变调色板 ----------------
    /**
     * 封面占位渐变（无封面图时的暖色三色）。
     * 歌曲列表头图、电台头图、歌单缩略图共用——保证"缺封面"时的观感一致。
     */
    val CoverGradient: List<Color> = listOf(
        Color(0xFFFFB27A), Color(0xFFFF8FB1), Color(0xFF9B8CFF)
    )

    /** 品牌渐变（深品牌紫 → 淡紫），用于播放页封面底、品牌强调块 */
    val BrandGradient: List<Color> = listOf(Brand, Color(0xFF9B8CFF))

    /**
     * 功能标识色（首页快捷入口 / 各功能页主题色）。
     *
     * 每个功能固定一色，保证「听歌识曲永远是同一个紫」——
     * 原本这 6 个色值直接散落在首页 `QuickItemSpec(...)` 里。
     */
    object Accent {
        /** 听歌识曲 */
        val Recognize: Color = Brand
        /** 情绪电台 */
        val Mood: Color = Color(0xFFE0709A)
        /** 音乐星座 */
        val Astrology: Color = Color(0xFF5B9BD5)
        /** 音迹报告 */
        val SoundTrail: Color = Color(0xFF3FA9A0)
        /** 时光机 */
        val TimeMachine: Color = Color(0xFF9B8CFF)
        /** 听歌统计 */
        val Stats: Color = Color(0xFFFF9F5A)

        // ↓ 2026-09-25「我的音乐」入口行专用（与上面六个快捷入口刻意取不同色相，避免两行撞色）
        /** 我喜欢 */
        val Favorite: Color = Color(0xFFE8577D)
        /** 我的歌单 */
        val Playlist: Color = Color(0xFF5B9BD5)
        /** 导入歌单 */
        val Import: Color = Color(0xFF3FA9A0)
        /** 播放历史 */
        val History: Color = Color(0xFF7B93E8)
        /** 本地音乐 */
        val Local: Color = Color(0xFF4FB86A)
    }

    /**
     * 玻璃边缘冷光（色散描边）。
     * 玻璃断面那一圈冷色高光——玻璃"厚度感"的来源，由 `GlassSurface.GlassEdge` 消费。
     */
    object Rim {
        /** 顶部镜面高光（最强的那道边） */
        val Highlight: Color = Color(0xFFEAF2FF)
        /** 色散渐变 0%：冷蓝 */
        val Dispersion1: Color = Color(0xFFCFE0F5)
        /** 色散渐变 30%：亮蓝 */
        val Dispersion2: Color = Color(0xFFBEE8FF)
        /** 色散渐变 62%：青 */
        val Dispersion3: Color = Color(0xFFB8F0E8)
        /** 色散渐变 100%：浅蓝 */
        val Dispersion4: Color = Color(0xFFC8E8F8)
    }
}
