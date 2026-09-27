package com.melodyflow.app.glass

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.material3.LocalTextStyle
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Density
import com.melodyflow.app.util.LyricStyleManager

/**
 * 全局字体：设置 →「全局字体」切换后全 App 生效。
 *
 * - Compose（玻璃 UI）：[ProvideGlobalFont] 在根部注入 LocalTextStyle（字体族）+
 *   按用户全局字号缩放 LocalDensity.fontScale，一处生效全树；
 * - View（播放页 / 关于等 View 页）：[com.melodyflow.app.util.FontManager] 读同一真源，
 *   套 Typeface 并按全局字号缩放 textSize，两套 UI 共用同一份设置。
 *
 * 2026-09-26 拆分：字体配置分成「全局字体」与「歌词字体」两套独立键，本对象只认**全局**那套
 * （歌词走 [LyricStyleManager.getLyricFamily] 等，由 LyricAdapter 消费），互不串味。
 */
object GlassGlobalFont {

    /** 当前全局字体键（LyricStyleManager 的 global family key），可变状态驱动 Compose 重组 */
    var familyKey by mutableStateOf(LyricStyleManager.getGlobalFamily())
        private set

    /** 当前全局字号倍率，同理由状态驱动，改动即时全树重组 */
    var globalScale by mutableStateOf(LyricStyleManager.getGlobalScale())
        private set

    /** 字体对话框 onStyleChanged 回调里调用：让 Compose 全局字体/字号立即刷新 */
    fun refresh() {
        familyKey = LyricStyleManager.getGlobalFamily()
        globalScale = LyricStyleManager.getGlobalScale()
    }

    /** 非组合位置（如 BasicTextField 显式样式）直接取当前全局字体族 */
    fun currentFamily(): FontFamily = FontFamily(LyricStyleManager.getGlobalTypeface())
}

/**
 * 玻璃 UI 根部包一层：
 *  - 所有未显式指定 fontFamily 的文本走全局字体；
 *  - 把用户「全局字号」乘进 LocalDensity.fontScale，使所有 sp 文本统一缩放
 *    （这就是用户要的「全局字体显示大小 / 最小的字显示有多大」）。
 */
@Composable
fun ProvideGlobalFont(content: @Composable () -> Unit) {
    val family = remember(GlassGlobalFont.familyKey) { GlassGlobalFont.currentFamily() }
    val baseDensity = LocalDensity.current
    val scale = GlassGlobalFont.globalScale
    val scaledDensity = remember(baseDensity, scale) {
        if (scale == 1f) baseDensity
        else Density(baseDensity.density, baseDensity.fontScale * scale)
    }
    CompositionLocalProvider(
        LocalTextStyle provides TextStyle(fontFamily = family),
        LocalDensity provides scaledDensity,
        content = content
    )
}
