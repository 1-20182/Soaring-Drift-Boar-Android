package com.melodyflow.app.util

import android.graphics.Bitmap
import android.graphics.Color
import androidx.palette.graphics.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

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
}
