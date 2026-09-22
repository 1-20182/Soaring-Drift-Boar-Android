package com.melodyflow.app.ui.designsystem

import androidx.compose.ui.graphics.Color

/**
 * Glass Music 2.0 ColorDesignSystem — 唯一真源。
 * 主色默认静态族（规范 §四）；运行时由封面 Palette 动态覆盖 primary。
 */
object GmColors {
    // —— 默认主题色 ——
    val Primary = Color(0xFF8B5CF6)
    val Secondary = Color(0xFFA78BFA)
    val Accent = Color(0xFFC4B5FD)

    // —— 背景 ——
    val BackgroundLight = Color(0xFFF8F9FF)
    val BackgroundDark = Color(0xFF0F1117)

    // —— 文本（内容层，保证在玻璃/半透明层上可读）——
    val TextPrimary = Color(0xFF211C2E)
    val TextSecondary = Color(0xFF5F5874)
    val OnGlassTextPrimary = Color(0xFFFFFFFF)
    val OnGlassTextSecondary = Color(0xB3FFFFFF)

    // —— Glass 面方案（规范 §五）——
    val GlassBackground = Color.White.copy(alpha = 0.08f)
    val GlassBorder = Color.White.copy(alpha = 0.20f)
    val GlassShadow = Color.Black.copy(alpha = 0.15f)
}