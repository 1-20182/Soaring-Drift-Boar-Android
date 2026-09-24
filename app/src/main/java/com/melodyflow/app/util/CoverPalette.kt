package com.melodyflow.app.util

import android.graphics.Bitmap
import android.graphics.Color
import androidx.palette.graphics.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// token-audit-exempt-begin 内容数据：封面取色兜底色（vibrant/muted 缺失时的青色回退），非设计令牌

/**
 * ponytail: 封面取色，提取 vibrant/muted/dominant 多档兜底。
 * 返回 (primaryColor, secondaryColor) 两个独立色，用于歌词/标题渐变。
 * 失败回退 Mineradio 青 #00F5D4 + hue-shift 副色。
 * V14: ensureReadable 确保暗色背景上可读（最低亮度 0.45）。
 */
object CoverPalette {
    private const val MIN_VALUE = 0.45f

    suspend fun extract(bitmap: Bitmap): Pair<Int, Int> = withContext(Dispatchers.Default) {
        val palette = Palette.from(bitmap).generate()
        val rawPrimary = (palette.vibrantSwatch ?: palette.dominantSwatch)?.rgb
            ?: 0xFF00F5D4.toInt()
        val rawSecondary = (palette.mutedSwatch
            ?: palette.darkVibrantSwatch
            ?: palette.lightVibrantSwatch)?.rgb
            ?: hueShift(rawPrimary, 0.08f)
        ensureReadable(rawPrimary) to ensureReadable(rawSecondary)
    }

    /** ponytail: 暗色背景上最低亮度保障。天花板：极暗封面可能过亮，但可读性优先。 */
    fun ensureReadable(argb: Int): Int {
        val hsv = FloatArray(3)
        Color.colorToHSV(argb, hsv)
        if (hsv[2] < MIN_VALUE) hsv[2] = MIN_VALUE
        return Color.HSVToColor(argb ushr 24, hsv)
    }

    /** ponytail: hue-shift 生成对比副色。天花板：单色封面退化为准单色渐变。 */
    private fun hueShift(argb: Int, shift: Float): Int {
        val hsv = FloatArray(3)
        Color.colorToHSV(argb, hsv)
        hsv[0] = (hsv[0] + shift * 360f) % 360f
        return Color.HSVToColor(argb ushr 24, hsv)
    }

    // ============ V3.6: 封面色彩渗透 — 完整色板 ============

    data class CoverColorScheme(
        val primary: Int,       // 主色（vibrant/dominant）
        val secondary: Int,     // 副色（muted/darkVibrant）
        val background: Int,    // 背景遮罩色（darkMuted，深色基调）
        val accent: Int,        // 强调色（lightVibrant，按钮）
        val textPrimary: Int,   // 主文字色（ensureReadable 后的 primary）
        val textSecondary: Int  // 副文字色（ensureReadable 后的 secondary）
    )

    suspend fun extractScheme(bitmap: Bitmap): CoverColorScheme = withContext(Dispatchers.Default) {
        val palette = Palette.from(bitmap).generate()
        val rawPrimary = (palette.vibrantSwatch ?: palette.dominantSwatch)?.rgb
            ?: 0xFF00F5D4.toInt()
        val rawSecondary = (palette.mutedSwatch
            ?: palette.darkVibrantSwatch
            ?: palette.lightVibrantSwatch)?.rgb
            ?: hueShift(rawPrimary, 0.08f)
        val rawBackground = (palette.darkMutedSwatch ?: palette.mutedSwatch)?.rgb
            ?: 0xFF1A1A2E.toInt()
        val rawAccent = (palette.lightVibrantSwatch ?: palette.lightMutedSwatch)?.rgb
            ?: hueShift(rawPrimary, -0.12f)

        CoverColorScheme(
            primary = ensureReadable(rawPrimary),
            secondary = ensureReadable(rawSecondary),
            background = rawBackground,
            accent = ensureReadable(rawAccent),
            textPrimary = ensureReadable(rawPrimary),
            textSecondary = ensureReadable(rawSecondary)
        )
    }
}
// token-audit-exempt-end
