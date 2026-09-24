package com.melodyflow.app.glass.operit

import androidx.compose.ui.graphics.Color

// 逐字移植自 Operit ui/theme/ThemeUtils.kt + Color.kt。

/**
 * Determines the appropriate text color (black or white) based on background color
 */
fun getTextColorForBackground(backgroundColor: Color): Color {
    val luminance =
        0.299 * backgroundColor.red +
            0.587 * backgroundColor.green +
            0.114 * backgroundColor.blue
    return if (luminance > 0.5) Color.Black else Color.White
}

/**
 * Determines if a color has high contrast with both black and white
 * Colors in the middle range (not too light or too dark) tend to have low contrast with both
 */
fun isHighContrast(backgroundColor: Color): Boolean {
    val luminance =
        0.299 * backgroundColor.red +
            0.587 * backgroundColor.green +
            0.114 * backgroundColor.blue
    return luminance < 0.3 || luminance > 0.7
}

val Purple80 = Color(0xFFD0BCFF)
val PurpleGrey80 = Color(0xFFCCC2DC)
val Pink80 = Color(0xFFEFB8C8)

val Purple40 = Color(0xFF6650a4)
val PurpleGrey40 = Color(0xFF625b71)
val Pink40 = Color(0xFF7D5260)
