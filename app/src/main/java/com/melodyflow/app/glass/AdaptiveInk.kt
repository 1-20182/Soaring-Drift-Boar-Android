package com.melodyflow.app.glass

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onGloballyPositioned
// Compose 1.7+ 起 positionInRoot 由 LayoutCoordinates 接口成员改为本包内的扩展函数
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.melodyflow.app.BuildConfig
import com.melodyflow.app.util.BackdropLuma
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 「直接落在壁纸上的文字」的字色档位。决定自适应时对比色的深浅两端。
 */
enum class InkRole {
    Primary, Secondary, Tertiary,

    /**
     * 品牌强调色：区块右侧「更多 / 全部 / 换一批」这类次要操作。
     *
     * 它原本写死 `GlassTokens.Brand`（品牌紫 #7A63C4）—— 这在**紫底背景上比黑字更糟**
     * （紫字压紫底几乎不可读），所以同样要走自适应。
     * 暗底退成与 Primary 同级的白：品牌紫的浅色变体（Brand2 #A98FE0，luma≈0.61）
     * 压在暗底上对比度只有 ≈1.9，不如白字，既然用户要的是"对比色"就以对比度为先。
     */
    Brand;

    /** 背景偏亮时用的深色（沿用设计体系里的墨色）。 */
    internal fun darkColor(): Color = when (this) {
        Primary -> GlassTokens.Ink
        Secondary -> GlassTokens.InkSub
        Tertiary -> GlassTokens.Ink3
        Brand -> GlassTokens.Brand
    }

    /** 背景偏暗时用的浅色（白系，按层级递减不透明度）。 */
    internal fun lightColor(): Color = when (this) {
        Primary -> Color.White
        Secondary -> Color(0xE8FFFFFF)
        Tertiary -> Color(0xB8FFFFFF)
        Brand -> Color(0xE8FFFFFF)
    }
}

/** 自适应字色句柄：把 [color] 与 [modifier] 用在**同一个**文字组件上。 */
class BackdropInk internal constructor(
    private val state: MutableState<Color>,
    /** 必须施加到该文字上——用于上报它自己的屏幕位置，供像素级采样。 */
    val modifier: Modifier
) {
    val color: Color get() = state.value
}

/**
 * 直接落在壁纸/背景上的文字：按**该文字自身所在位置**的背景，自动选一个对比色。
 *
 * 背景是又花又紫的图时，写死的深色字对比度不足（黑字压紫底尤其糊）。这里把文字中心点
 * 映射到背景栅格 [BackdropLuma] 上取出**亮度 + 饱和度**两个值，再在「深墨色 / 白系」
 * 两端里挑更合适的一侧。
 *
 * 为什么要饱和度：紫底（品牌紫 #7A63C4，luma≈0.435）与偏亮的灰蓝天（≈0.475）亮度几乎相同，
 * 只看亮度无法区分，而 WCAG 公式会认为紫底该配深字 —— 正是用户报的"黑字压紫底对比感不强"。
 * 饱和度把两者分开（紫底 S≈0.50 / 灰蓝天 S≈0.16），使彩色底走白字、中性底走 WCAG 择优。
 *
 * ## 用法
 * ```
 * val ink = rememberBackdropInk(InkRole.Primary)
 * Text("继续播放", color = ink.color, modifier = ink.modifier)
 * ```
 *
 * ## 约束
 * - **必须把 [BackdropInk.modifier] 交给同一个文字组件**，否则拿不到位置、只能停在兜底色。
 * - 仅用于**直接压在背景上**的文字。落在 `GlassCard` / `GlassPanel` 里的文字有自己的白底，
 *   继续用设计墨色即可，不要套本函数（否则深色玻璃卡里会出现白字）。
 * - 颜色变化不改变字号/行高，因此不会引发 measure 循环；栅格每个背景只算一次（后台线程）。
 */
@Composable
fun rememberBackdropInk(role: InkRole = InkRole.Primary): BackdropInk {
    val backdrop = LocalGlassBackdrop.current
    // ⚠️ 采样源必须是**用户眼睛实际看到的那一层**：`base` = 按屏幕宽高生成的清晰原图，
    //    由 GlassHomeActivity 铺在内容层最底（见该文件 backdrop?.base 那一段）。
    //    而 blurSmall 只是"捕获层"（供玻璃卡 drawBackdrop 采样），它本身被锐利壁纸盖住、并不直接可见。
    //    早先误取 blurSmall 会让 6px 模糊把邻近亮区平均进来，临界位置直接判反 ——
    //    实测"快速入口"处 blurSmall=0.430(→深色)，而屏上真实背景仅 0.345(→该出白色)。
    //    另外 base 是按**屏幕宽高**生成的（GlassBackdrop.build(width,height,...)），
    //    与 positionInRoot 的屏幕归一化坐标天然对齐，不存在 ContentScale.Crop 的裁切偏移。
    val source = backdrop?.base ?: backdrop?.blurSmall

    val gridState = remember(source) { mutableStateOf<BackdropLuma.Grid?>(null) }
    LaunchedEffect(source) {
        if (source != null) {
            // 降采样放到后台：栅格每个背景只算一次，但绝不能占主线程帧预算
            val g = withContext(Dispatchers.Default) { BackdropLuma.gridOf(source) }
            if (g != gridState.value) gridState.value = g
        }
    }
    val grid = gridState.value

    val dark = remember(role) { role.darkColor() }
    val light = remember(role) { role.lightColor() }
    val darkArgb = remember(dark) { dark.toArgb() }
    val lightArgb = remember(light) { light.toArgb() }

    // 兜底色 = 设计墨色：栅格未就绪时与改动前完全一致，不会出现闪烁或观感回退
    val colorState = remember(role, dark) { mutableStateOf(dark) }

    val config = LocalConfiguration.current
    val density = LocalDensity.current
    val screenW = remember(config, density) { with(density) { config.screenWidthDp.dp.toPx() } }
    val screenH = remember(config, density) { with(density) { config.screenHeightDp.dp.toPx() } }

    var center by remember { mutableStateOf(Offset.Unspecified) }
    val modifier = remember {
        Modifier.onGloballyPositioned { coords ->
            val pos = coords.positionInRoot()
            val cx = pos.x + coords.size.width / 2f
            val cy = pos.y + coords.size.height / 2f
            // 量化到 8px 网格再比较：文字一旦横滑/滚动，位置每帧都在变，不量化会让下方
            // LaunchedEffect 每帧重启 —— 而仅主页就有 10+ 个这样的小文字面（磁贴标题+副标题）。
            // 背景栅格单元本身约 60–75px 宽，「8px 以内位移不可能跨格」，
            // 所以量化不损判定精度，只把无意义的抖动挡在门外。
            val q = 8f
            val snapped = Offset((cx / q).toInt() * q, (cy / q).toInt() * q)
            if (center != snapped) center = snapped
        }
    }

    // 位置或栅格任一变化都可能改变结论；O(1) 计算，不构成帧预算压力
    LaunchedEffect(grid, center, darkArgb, lightArgb, screenW, screenH) {
        val g = grid
        if (g == null) {
            // 诊断：采样源缺失（LocalGlassBackdrop 为空或位图未就绪）→ 永远停在兜底色
            if (BuildConfig.DEBUG) android.util.Log.d("MFInk", "grid=null → 停留兜底色（采样源不可用）")
            return@LaunchedEffect
        }
        if (!center.isSpecified || screenW <= 0f || screenH <= 0f) {
            if (BuildConfig.DEBUG) android.util.Log.d("MFInk", "布局未就绪 center=$center")
            return@LaunchedEffect
        }
        val fx = center.x / screenW
        val fy = center.y / screenH
        val luma = g.at(fx, fy)
        val sat = g.satAt(fx, fy)
        val next = Color(BackdropLuma.contrastColor(luma, sat, darkArgb, lightArgb))
        // 仅 debug 构建输出：这条路径在滚动时会被高频触发，release 绝不刷 logcat
        if (BuildConfig.DEBUG) {
            android.util.Log.d(
                "MFInk",
                "center=(${center.x.toInt()},${center.y.toInt()}) norm=(${fmt(fx)},${fmt(fy)}) " +
                    "luma=${fmt(luma)} sat=${fmt(sat)} avg=${fmt(g.average)} -> " +
                    (if (next == Color(darkArgb)) "DARK" else "LIGHT")
            )
        }
        if (colorState.value != next) colorState.value = next
    }

    return remember(colorState, modifier) { BackdropInk(colorState, modifier) }
}

private fun fmt(v: Float): String = String.format(java.util.Locale.US, "%.3f", v)
