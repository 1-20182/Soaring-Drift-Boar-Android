package com.melodyflow.app.glass

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.material3.LocalTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import com.melodyflow.app.util.LyricStyleManager

/**
 * V26 全局字体：设置 → 字体 切换后全 App 生效（此前只作用于歌词）。
 *
 * - Compose（玻璃 UI）：GlassHomeActivity 根部用 [ProvideGlobalFont] 注入 LocalTextStyle，
 *   对话框 onStyleChanged → [refresh] 即时全树重组，无需重启；
 * - View（旧播放器/关于等 View 页）：FontManager.applyFont 改为读 LyricStyleManager
 *   的同一选择，两套 UI 共用同一真源。
 */
object GlassGlobalFont {

    /** 当前全局字体键（LyricStyleManager 的 family key），可变状态驱动 Compose 重组 */
    var familyKey by mutableStateOf(LyricStyleManager.getFamily())
        private set

    /** 字体对话框 onStyleChanged 回调里调用：让 Compose 全局字体立即刷新 */
    fun refresh() {
        familyKey = LyricStyleManager.getFamily()
    }

    /** 非组合位置（如 BasicTextField 显式样式）直接取当前字体族 */
    fun currentFamily(): FontFamily = FontFamily(LyricStyleManager.getActiveTypeface())
}

/** 玻璃 UI 根部包一层：所有未显式指定 fontFamily 的文本走全局字体 */
@Composable
fun ProvideGlobalFont(content: @Composable () -> Unit) {
    val family = remember(GlassGlobalFont.familyKey) { GlassGlobalFont.currentFamily() }
    CompositionLocalProvider(
        LocalTextStyle provides TextStyle(fontFamily = family),
        content = content
    )
}
