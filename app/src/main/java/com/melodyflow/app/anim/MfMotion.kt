package com.melodyflow.app.anim

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.SpringSpec

/**
 * MfMotion —— MelodyFlow 统一动画系统（唯一事实来源）。
 *
 * 规范（红线）：
 *  1. 【禁止魔法数字】所有动画时长 / 弹簧参数 / 缓动曲线 / 缩放 / 透明度一律从本对象取；
 *     新增令牌先加这里，再消费。
 *  2. 时长档位语义：INSTANT(80) 触感级 · FAST(160) 按压/指示器 · NORMAL(240) 页面元素 ·
 *     SLOW(400) 大面板/抽屉 · REVEAL(640) 与 LgaTransitionController 圆形扩散签名转场对齐。
 *     数值与 View 侧 LgaMotion（DUR_*）严格对齐，确保跨 View/Compose 视觉一致。
 *  3. 弹簧优先于 tween：凡是"松手回弹 / 状态切换 / 进出场"都用 SPRING_*；
 *     只有时钟类循环动画（流光/呼吸底噪）允许 tween/infiniteRepeatable。
 *  4. 本对象零 Android 依赖，Compose 侧用 [MfSprings]/[MfEase]；
 *     View 侧统一弹簧请用既有 LgaMotion.springBouncy/springSoft/springPhysics（加载 XML 插值器资源，已全局采用）。
 *
 * 命名对齐项目惯例：与 GlassTokens/LgaMotion 平级，不互相引用避免循环依赖
 * （按压缩放值沿用 GlassTokens.PressScale 的语义，此处独立声明为动效层事实源）。
 */
object MfMotion {

    /** 对话框/反馈胶囊入场缩放起点（0.92 → 1） */
    const val SCALE_DIALOG_IN = 0.92f


    // ================= 时长（ms） =================
    /** 触感级：按下/抬起的最短反馈（对齐 LgaMotion.DUR_INSTANT） */
    const val D_INSTANT = 80
    /** 快档：指示器、小控件、Tab 胶囊滑动（对齐 LgaMotion.DUR_FAST） */
    const val D_FAST = 160
    /** 常规：卡片/元素进出、淡入淡出（对齐 LgaMotion.DUR_MEDIUM） */
    const val D_NORMAL = 240
    /** 慢档：抽屉、大面板、遮罩（对齐 LgaMotion.DUR_SLOW） */
    const val D_SLOW = 400
    /** 签名转场 / 共享元素 morph：MD 上限 500ms，取 400ms（全屏转场档上沿） */
    const val D_REVEAL = 400
    /** 歌词行切换（与 Apple Music 手感对齐的档位） */
    const val D_LYRIC = 350

    // ---- 以下为 Phase 2「消灭魔法数字」收敛的原散落时长（来自各 glass 屏）----
    /** 二级页横向推移位移时长（MD 页面转场 220~300ms 上沿） */
    const val D_PAGE = 300
    /** 旧页面淡出（原 `tween(170)`） */
    const val D_PAGE_OUT = 170
    /** 新页面淡入（原 `tween(220)`） */
    const val D_PAGE_IN = 220
    /** 抽屉打开时主页退让（原 GlassHomeActivity `durationMillis = 300`） */
    const val D_DRAWER = D_SLOW - 100
    /** 顶栏/滚动指示器（原 GlassTopAppBar `tween(120)`、GlassHomeScreen `tween(180)`，统一取 FAST 档） */
    const val D_INDICATOR = D_FAST
    /** 图片交叉淡入（原 GlassHomeScreen NetCover `Crossfade tween(180)`） */
    const val D_CROSSFADE = 180
    /** 大图 / 背景交叉淡入（MD 上限 500ms） */
    const val D_CROSSFADE_LARGE = 500
    /** MiniPlayer 频谱条的"无数据"兜底高度（dp）与最大高度（dp） */
    const val EQ_BAR_IDLE_DP = 4f
    const val EQ_BAR_MAX_DP = 12f
    /**
     * 频谱条增益。
     *
     * 演进：1.35（配旧 `1-exp(-6x)` 软膝）→ 1.0（引擎改 dB/AGC 后先取线性）→ **1.8**。
     *
     * 为什么是 1.8：引擎改为「带内总和 + 各自 AGC × 全局可闻度」后，真机实测三根条的原始位置
     * 落在 0.07~0.50（即条高 8~14px / 量程 7~21px）——起伏有了，但只用掉约 1/3 量程，视觉偏"蔫"。
     * 乘 1.8 后映射到约 0.13~0.90（条高 9~20px），**用满量程同时保留起伏**，峰值偶触顶但不再恒定截顶。
     */
    const val EQ_BAR_GAIN = 1.8f

    // ================= 弹簧参数（Compose 侧） =================
    /** 阻尼比：1.0 临界阻尼（不回弹）· <1 有弹性 · 本项目克制取向，全部 ≥0.75 */
    const val SPRING_DAMP_SNAP = 0.85f
    const val SPRING_DAMP_GENTLE = 0.95f
    const val SPRING_DAMP_BOUNCY = 0.85f

    /** 刚度：越高越快收敛。LOW≈慢镜头，HIGH≈瞬间贴合 */
    const val SPRING_STIFF_LOW = Spring.StiffnessLow          // 200
    const val SPRING_STIFF_MED = Spring.StiffnessMediumLow    // 400
    const val SPRING_STIFF_HIGH = Spring.StiffnessMedium      // 1500
    const val SPRING_STIFF_SNAP = 700f

    // ================= 交互弹道（Level 1 / Level 2 专用，全 App 唯一） =================
    /**
     * 按压弹道 —— 卡片 / 列表行 / 可点击面。
     * 700 刚度 · 0.85 阻尼：约 100ms 内贴合、几乎不过冲（"按下去"而非"弹一下"）。
     * 与 [SPRING_STIFF_SNAP]/[SPRING_DAMP_SNAP] 同一条弹道，全 App 只此一份。
     */
    const val SPRING_STIFF_PRESS = 700f
    const val SPRING_DAMP_PRESS = 0.85f
    /**
     * 图标按钮按压弹道 —— 更硬更快 + 0.70 阻尼（明显回弹），
     * 给「按进玻璃」的活物感。用于播放键 / 收藏 / 顶栏图标 / Tab。
     */
    const val SPRING_STIFF_PRESS_ICON = 1050f
    const val SPRING_DAMP_PRESS_ICON = 0.82f

    // ================= 手势收尾（速度交接 / 动量投射） =================
    /**
     * 动量投射系数 —— 把松手速度折算成「还会继续滑多远」（px per (px/s)）。
     *
     * 出自 Apple 的 `project(initialVelocity, decelerationRate)`：
     * `projected = (v / 1000) · d / (1 − d)`，取 `d = 0.998`（UIScrollView 标准减速率）
     * → `0.998 / 0.002 = 499`，即 `projected ≈ v × 0.499`。
     *
     * 为什么需要：只按位移判断「拖过半屏才提交」，会让**快速轻扫**（位移小、速度大）
     * 被判成取消 —— 手感上像"甩不动"。把松手速度先折算成投影落点，再和阈值比较，
     * 轻扫也能提交；同时投影落点只用于判定，实际动画仍走弹簧，不引入新的时长常数。
     */
    const val MOMENTUM_PROJECTION = 0.499f

    // ================= 缩放 / 透明度令牌 =================
    /** 可点击卡按下缩放（MD 触感首选 0.98） */
    const val SCALE_PRESS = 0.98f
    /** 图标按钮按下缩放（克制：保留"按进玻璃"触感但不夸张） */
    const val SCALE_PRESS_ICON = 0.94f
    /** 歌词非当前行收缩态 */
    const val SCALE_LYRIC_IDLE = 0.95f

    /** 底部导航选中态轻微放大（MD §NAVIGATION：subtle scale，克制不跳） */
    const val SCALE_TAB_SELECTED = 1.06f
    /** 底部导航未选中项透明度（让选中项自然成为视觉焦点，无闪烁） */
    const val ALPHA_TAB_IDLE = 0.6f

    /** 按下时透出背景的透明度 */
    const val ALPHA_PRESS = 0.88f
    /**
     * 歌词上一句 / 下一句透明度。
     * Phase 9 对齐需求规范：「下一句 0.6 · 上一句 0.3」——已唱过的一句比未唱的更淡，
     * 形成"视线焦点始终落在当前行、过去比未来更退后"的层次。
     *
     * 2026-09-30（播放页纯白底可读性兜底）：上一句由 0.3 提到 0.45。原因是**浅底上的暗度上限由
     * alpha 决定**——歌词落在近白玻璃面板（最暗 #EEF0F2）上，alpha=0.3 时即使文字取纯黑，
     * 合成后也只有 2.09:1，任何"压暗"都够不到次要行 3:1 的下限（该底上的可达下限约 alpha≥0.43）。
     * 0.45 仍明显淡于下一句 0.6，层级不变。
     */
    const val ALPHA_LYRIC_PAST = 0.45f
    const val ALPHA_LYRIC_FUTURE = 0.6f

    // ================= 圆角令牌（dp） =================
    /** MiniPlayer 封面圆角 = 21dp（42dp 直径正圆，即展开动画的起点半径） */
    const val CORNER_MINI_COVER_DP = 21f
    /** 全屏 / 展开封面圆角 26dp（展开动画的终点半径） */
    const val CORNER_FULL_COVER_DP = 26f

    // ================= 音乐驱动（呼吸/Aura） =================
    /** 封面呼吸最大放大量（克制：≤5%，高级感来源是"几乎看不出来"） */
    const val BREATH_MAX_SCALE = 0.05f
    /** 呼吸低通系数（attack 快、release 慢，防抖动）：一阶 IIR */
    const val BREATH_ATTACK = 0.35f
    const val BREATH_RELEASE = 0.06f
    /** 能量低于该值视为静音（呼吸回到 1.0） */
    const val ENERGY_GATE = 0.04f

    // ================= 动态渐变背景（Phase 8） =================
    /** 渐变流动相位速度（每毫秒推进量）。越小越慢——要的是"缓慢流动"而非"跑马灯" */
    const val BG_FLOW_SPEED = 0.000035f
    /** 光斑半径随能量的扩张上限（克制） */
    const val BG_BREATH = 0.30f
    /** 动态背景层整体不透明度上限：保持原背景（粉金渐变 + 锐利细节）始终可见，玻璃才有折射证据 */
    const val BG_MAX_ALPHA = 0.34f
    /** 单光斑径向渐变的核心不透明度 */
    const val BG_BLOB_ALPHA = 0.75f
    /** 静音时的底色残留系数（energy=0 时整层近乎不可见，避免暂停后仍"发光"） */
    const val BG_IDLE_FLOOR = 0.10f
    /** 展开浮层背景最大模糊（dp）。按量化档位渐进，避免逐帧重建 RenderEffect */
    const val BG_BLUR_MAX_DP = 24f
    /** 模糊量化档数（0/8/16/24dp 四档） */
    const val BG_BLUR_STEPS = 4
}

/**
 * Compose 弹簧/缓动工厂。全部为无状态 val，可安全全局复用。
 */
object MfSprings {
    /** 对话框 / 反馈胶囊入场弹簧（与 SCALE_DIALOG_IN 配对） */
    val Dialog = androidx.compose.animation.core.spring<Float>(dampingRatio = 0.86f, stiffness = 420f)
    /**
     * 按压弹道（卡片 / 列表行 / 可点击面）——**全 App 唯一按压弹道**。
     * 页面禁止再自建 press 弹簧；View 侧对应 [com.melodyflow.app.anim.MfSpring.STIFF_PRESS]。
     */
    val Press: SpringSpec<Float> = springOf(MfMotion.SPRING_DAMP_PRESS, MfMotion.SPRING_STIFF_PRESS)

    /** 图标按钮按压弹道（更硬更快 + 回弹）。View 侧对应 [com.melodyflow.app.anim.MfSpring.STIFF_PRESS_ICON] */
    val PressIcon: SpringSpec<Float> = springOf(MfMotion.SPRING_DAMP_PRESS_ICON, MfMotion.SPRING_STIFF_PRESS_ICON)

    /** 快速贴合：指示器、指示胶囊、轻量位移。与 [Press] 同一条弹道（保留旧名兼容）。 */
    val Snap: SpringSpec<Float> = Press

    /** 通用状态切换：默认首选 */
    val Gentle: SpringSpec<Float> = springOf(MfMotion.SPRING_DAMP_GENTLE, MfMotion.SPRING_STIFF_MED)

    /** 轻弹性：播放键/收藏键/封面点击的"活物感" */
    val Bouncy: SpringSpec<Float> = springOf(MfMotion.SPRING_DAMP_BOUNCY, MfMotion.SPRING_STIFF_HIGH)

    /** 大件慢动作：面板/抽屉进场 */
    val Lumber: SpringSpec<Float> = springOf(MfMotion.SPRING_DAMP_GENTLE, MfMotion.SPRING_STIFF_LOW)

    private fun springOf(damping: Float, stiffness: Float): SpringSpec<Float> =
        SpringSpec(dampingRatio = damping, stiffness = stiffness, visibilityThreshold = null)

    /**
     * 同一条按压弹道的 **Dp 版本**（Tab 指示胶囊 / 分段条 / 滑杆填充等位移）。
     * 位置位移必须同样可中断、物理化，不得退回 tween。
     */
    val PressDp: SpringSpec<androidx.compose.ui.unit.Dp> =
        SpringSpec(
            dampingRatio = MfMotion.SPRING_DAMP_PRESS,
            stiffness = MfMotion.SPRING_STIFF_PRESS,
            visibilityThreshold = null
        )
}

/**
 * 缓动曲线令牌。只收录本项目实际使用的曲线，避免"每个文件自定义一次"。
 */
object MfEase {
    /** 标准进出（Material 标准） */
    val Standard: Easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    /** 强调进场（快出慢收） */
    val EmphasizedIn: Easing = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
    /** 强调退场（慢出快收） */
    val EmphasizedOut: Easing = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)
    /** 标准快出慢收（MD 首选：页面元素 / 位移通用） */
    val FastOutSlowIn: Easing = CubicBezierEasing(0.4f, 0f, 0.2f, 1f)
    /** 线性进、慢收（MD：强调退场 / 淡出收尾） */
    val LinearOutSlowIn: Easing = CubicBezierEasing(0f, 0f, 0f, 1f)
}

/**
 * View 侧弹簧常量已统一并入 [com.melodyflow.app.ui.view.lga.LgaMotion]
 * （springBouncy / springSoft / springPhysics，加载 R.interpolator.lga_ease_spring_* 资源）。
 * 非 Compose 场景禁止再新建弹簧参数，统一从 LgaMotion 取，确保全 App 弹性手感一致。
 */
