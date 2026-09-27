package com.melodyflow.app.glass.operit

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.melodyflow.app.glass.GlassGlobalFont
import com.melodyflow.app.glass.LocalLiquidGlassBackdrop
import io.github.fletchmckee.liquid.rememberLiquidState

// ═══════════════════════════════════════════════════════════════════════════
// 照搬自 Operit ui/theme/Theme.kt 的**根接线结构**（裁剪为视觉子集）：
//   BoxWithConstraints {
//     rememberLayerBackdrop()
//     CompositionLocalProvider(LocalThemePreferenceSnapshot, LocalLiquidGlassBackdrop, LocalWaterGlassState) {
//       Box(layerBackdrop) { 背景层(仅背景，绝不含内容) }
//       MaterialTheme { content }     ← 内容层，与背景层【并列兄弟】
//     }
//   }
// 红线（Operit 同款）：layerBackdrop 只包背景；内容必须是兄弟，否则玻璃卡采样含自身图层 → 渲染树递归爆栈。
// MelodyFlow 扩展：backgroundContent 槽——未选用户背景时渲染默认蓝夜壁纸，保留既有观感。
// ═══════════════════════════════════════════════════════════════════════════

@Composable
fun OperitTheme(
    snapshot: ThemePreferenceSnapshot = rememberActiveThemePreferenceSnapshot(),
    backgroundContent: (@Composable () -> Unit)? = null,
    // MelodyFlow 扩展：背景层兜底色。Operit 原生是"未选背景图时黑/白纯色"，
    // 但本项目背景位图是**异步**就绪的（GlassBackdropCache），首帧必有一段"只有兜底色"的时间。
    // 原生 `Color.White` 在这段时间就是肉眼可见的开屏白闪 → 由调用方传入蓝夜暗部色。
    // 传 null 时保持 Operit 原生行为（照搬层的其他调用方不受影响）。
    fallbackBaseColor: Color? = null,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val systemDarkTheme = isSystemInDarkTheme()
    val darkTheme =
        if (snapshot.useSystemTheme) {
            systemDarkTheme
        } else {
            snapshot.themeMode == OperitThemeConstants.THEME_MODE_DARK
        }
    val colorScheme = remember(context, snapshot) { resolveOperitColorScheme(context, snapshot) }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as Activity).window
            val insetsController = WindowCompat.getInsetsController(window, view)

            // 始终保持沉浸式，让 Compose 处理状态栏背景（与 Operit 一致）
            WindowCompat.setDecorFitsSystemWindows(window, false)

            if (snapshot.statusBarHidden) {
                insetsController.hide(WindowInsetsCompat.Type.statusBars())
                insetsController.systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            } else {
                insetsController.show(WindowInsetsCompat.Type.statusBars())
                val statusBarColor = when {
                    snapshot.statusBarTransparent -> Color.Transparent.toArgb()
                    snapshot.useBackgroundImage && snapshot.backgroundImageUri != null -> Color.Transparent.toArgb()
                    snapshot.useCustomStatusBarColor && snapshot.customStatusBarColor != null -> snapshot.customStatusBarColor!!
                    else -> colorScheme.primary.toArgb()
                }
                @Suppress("DEPRECATION")
                window.statusBarColor = statusBarColor
                insetsController.isAppearanceLightStatusBars = !isOperitColorLight(Color(statusBarColor))
            }
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val liquidGlassBackdrop = rememberLayerBackdrop()
        val waterGlassState = if (isWaterGlassSupported()) rememberLiquidState() else null

        CompositionLocalProvider(
            LocalThemePreferenceSnapshot provides snapshot,
            LocalLiquidGlassBackdrop provides liquidGlassBackdrop,
            LocalWaterGlassState provides waterGlassState,
        ) {
            // ① 背景层：layerBackdrop 捕获，仅含背景
            Box(
                modifier = Modifier.fillMaxSize().layerBackdrop(liquidGlassBackdrop)
            ) {
                Box(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .background(
                                fallbackBaseColor
                                    ?: if (darkTheme) Color.Black else Color.White
                            )
                )
                if (snapshot.useBackgroundImage) {
                    // Operit 原生背景层（图片 / 视频 + 模糊 + 透明度）
                    AppBackgroundLayer(
                        darkTheme = darkTheme,
                        useBackgroundImage = true,
                        backgroundImageUri = snapshot.backgroundImageUri,
                        backgroundImageOpacity = snapshot.backgroundImageOpacity,
                        backgroundMediaType = snapshot.backgroundMediaType,
                        videoBackgroundMuted = snapshot.videoBackgroundMuted,
                        videoBackgroundLoop = snapshot.videoBackgroundLoop,
                        useBackgroundBlur = snapshot.useBackgroundBlur,
                        backgroundBlurRadius = snapshot.backgroundBlurRadius,
                    )
                } else {
                    // MelodyFlow 默认壁纸（Operit 无此概念，作为扩展槽）
                    backgroundContent?.invoke()
                }
            }

            // ② 内容层：与背景层并列的兄弟（玻璃卡在此采样背景层）
            //
            // ⚠️ 全局字体有**两个**都必须满足的条件（缺一个用户就看到"改了不生效"）：
            //   ① 层级：必须注入在 MaterialTheme **内侧**。Material3 的 MaterialTheme 内部会调
            //      ProvideTextStyle(typography.bodyLarge)，把外层 ProvideGlobalFont 设的
            //      LocalTextStyle **整个覆盖掉**——此前 ProvideGlobalFont 挂在 MaterialTheme 外面，
            //      等于全部白设。
            //   ② 响应：必须读 `GlassGlobalFont.familyKey` 这个 state。`currentFamily()` 只是普通
            //      函数（直接读 LyricStyleManager），**不订阅任何 Compose 状态**；若直接把它塞进
            //      ProvideTextStyle，切换字体时本作用域不会重组，字体仍然不动。
            //      故这里用 remember(familyKey) 读取，让"设置→全局字体"的 refresh() 能驱动重组。
            // ProvideTextStyle 是 merge 语义：只覆盖 fontFamily，保留 bodyLarge 的字号/行高。
            val globalFamily = remember(GlassGlobalFont.familyKey) { GlassGlobalFont.currentFamily() }
            MaterialTheme(
                colorScheme = colorScheme,
            ) {
                ProvideTextStyle(TextStyle(fontFamily = globalFamily)) {
                    content()
                }
            }
        }
    }
}

// ── 配色解析：移植自 Operit ui/theme/ThemeColorSchemeResolver.kt（私有实现改名避免冲突）──

private val OperitResolvedDarkColorScheme =
    darkColorScheme(primary = Purple80, secondary = PurpleGrey80, tertiary = Pink80)

private val OperitResolvedLightColorScheme =
    lightColorScheme(
        primary = Purple40,
        secondary = PurpleGrey40,
        tertiary = Pink40
    )

fun resolveOperitColorScheme(context: Context, snapshot: ThemePreferenceSnapshot): ColorScheme {
    val systemDarkTheme =
        (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
    val darkTheme =
        if (snapshot.useSystemTheme) {
            systemDarkTheme
        } else {
            snapshot.themeMode == OperitThemeConstants.THEME_MODE_DARK
        }

    var colorScheme =
        when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
                if (darkTheme) {
                    dynamicDarkColorScheme(context)
                } else {
                    dynamicLightColorScheme(context)
                }

            darkTheme -> OperitResolvedDarkColorScheme
            else -> OperitResolvedLightColorScheme
        }

    if (snapshot.useCustomColors) {
        snapshot.customPrimaryColor?.let { primaryArgb ->
            val primary = Color(primaryArgb)
            val secondary = snapshot.customSecondaryColor?.let(::Color) ?: colorScheme.secondary
            colorScheme =
                if (darkTheme) {
                    generateOperitDarkColorScheme(primary, secondary, snapshot.onColorMode)
                } else {
                    generateOperitLightColorScheme(primary, secondary, snapshot.onColorMode)
                }
        }
    }

    return colorScheme
}

private fun generateOperitLightColorScheme(
    primaryColor: Color,
    secondaryColor: Color,
    onColorMode: String
): ColorScheme {
    val onPrimary =
        when (onColorMode) {
            OperitThemeConstants.ON_COLOR_MODE_LIGHT -> Color.White
            OperitThemeConstants.ON_COLOR_MODE_DARK -> Color.Black
            else -> operitContrastingTextColor(primaryColor)
        }
    val onSecondary =
        when (onColorMode) {
            OperitThemeConstants.ON_COLOR_MODE_LIGHT -> Color.White
            OperitThemeConstants.ON_COLOR_MODE_DARK -> Color.Black
            else -> operitContrastingTextColor(secondaryColor)
        }

    val primaryContainer = operitLighten(primaryColor, 0.7f)
    val onPrimaryContainer = operitContrastingTextColor(primaryContainer)
    val secondaryContainer = operitLighten(secondaryColor, 0.7f)
    val onSecondaryContainer = operitContrastingTextColor(secondaryContainer)

    return OperitResolvedLightColorScheme.copy(
        primary = primaryColor,
        onPrimary = onPrimary,
        primaryContainer = primaryContainer,
        onPrimaryContainer = onPrimaryContainer,
        secondary = secondaryColor,
        onSecondary = onSecondary,
        secondaryContainer = secondaryContainer,
        onSecondaryContainer = onSecondaryContainer,
        onSurface = Color.Black,
        onSurfaceVariant = Color.Black.copy(alpha = 0.7f),
        onBackground = Color.Black
    )
}

private fun generateOperitDarkColorScheme(
    primaryColor: Color,
    secondaryColor: Color,
    onColorMode: String
): ColorScheme {
    val adjustedPrimaryColor = operitLighten(primaryColor, 0.2f)
    val adjustedSecondaryColor = operitLighten(secondaryColor, 0.2f)

    val onPrimary =
        when (onColorMode) {
            OperitThemeConstants.ON_COLOR_MODE_LIGHT -> Color.White
            OperitThemeConstants.ON_COLOR_MODE_DARK -> Color.Black
            else -> operitContrastingTextColor(adjustedPrimaryColor)
        }
    val onSecondary =
        when (onColorMode) {
            OperitThemeConstants.ON_COLOR_MODE_LIGHT -> Color.White
            OperitThemeConstants.ON_COLOR_MODE_DARK -> Color.Black
            else -> operitContrastingTextColor(adjustedSecondaryColor)
        }

    val primaryContainer = operitDarken(primaryColor, 0.3f)
    val onPrimaryContainer = operitContrastingTextColor(primaryContainer, forceLight = true)
    val secondaryContainer = operitDarken(secondaryColor, 0.3f)
    val onSecondaryContainer = operitContrastingTextColor(secondaryContainer, forceLight = true)

    return OperitResolvedDarkColorScheme.copy(
        primary = adjustedPrimaryColor,
        onPrimary = onPrimary,
        primaryContainer = primaryContainer,
        onPrimaryContainer = onPrimaryContainer,
        secondary = adjustedSecondaryColor,
        onSecondary = onSecondary,
        secondaryContainer = secondaryContainer,
        onSecondaryContainer = onSecondaryContainer,
        onSurface = Color.White,
        onSurfaceVariant = Color.White.copy(alpha = 0.7f),
        onBackground = Color.White
    )
}

private fun operitContrastingTextColor(
    backgroundColor: Color,
    forceDark: Boolean = false,
    forceLight: Boolean = false
): Color {
    if (forceDark) return Color.Black
    if (forceLight) return Color.White
    val luminance =
        0.299 * backgroundColor.red +
            0.587 * backgroundColor.green +
            0.114 * backgroundColor.blue
    return if (luminance > 0.5) Color.Black else Color.White
}

private fun operitLighten(color: Color, factor: Float): Color {
    val r = color.red + (1f - color.red) * factor
    val g = color.green + (1f - color.green) * factor
    val b = color.blue + (1f - color.blue) * factor
    return Color(r, g, b, color.alpha)
}

private fun operitDarken(color: Color, factor: Float): Color {
    val r = color.red * (1f - factor)
    val g = color.green * (1f - factor)
    val b = color.blue * (1f - factor)
    return Color(r, g, b, color.alpha)
}

private fun isOperitColorLight(color: Color): Boolean {
    val luminance = 0.299 * color.red + 0.587 * color.green + 0.114 * color.blue
    return luminance > 0.5
}
