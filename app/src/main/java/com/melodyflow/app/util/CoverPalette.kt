package com.melodyflow.app.util

import android.graphics.Bitmap
import android.graphics.Color
import androidx.palette.graphics.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * ponytail: 封面取色，提取 vibrant/muted/dominant 多档兜底。
 * 返回 (primaryColor, secondaryColor) 两个独立色，用于歌词/标题渐变。
 * 失败回退 MD3 紫 #6750A4 + hue-shift 副色。
 *
 * V13: secondary 从「primary 20% alpha」改为独立 muted/darkVibrant swatch，
 * 无第二 swatch 时对 primary 做 hue-shift 生成对比副色（渐变可视）。
 */
object CoverPalette {
    suspend fun extract(bitmap: Bitmap): Pair<Int, Int> = withContext(Dispatchers.Default) {
        val palette = Palette.from(bitmap).generate()
        val primary = (palette.vibrantSwatch ?: palette.dominantSwatch)?.rgb
            ?: 0xFF6750A4.toInt()
        val secondary = (palette.mutedSwatch
            ?: palette.darkVibrantSwatch
            ?: palette.lightVibrantSwatch)?.rgb
            ?: hueShift(primary, 0.08f)
        primary to secondary
    }

    /** ponytail: 无第二 swatch 时对 primary 做 hue-shift 生成对比副色。天花板：单色封面退化为准单色渐变。 */
    private fun hueShift(argb: Int, shift: Float): Int {
        val hsv = FloatArray(3)
        Color.colorToHSV(argb, hsv)
        hsv[0] = (hsv[0] + shift * 360f) % 360f
        return Color.HSVToColor(argb ushr 24, hsv)
    }
}
