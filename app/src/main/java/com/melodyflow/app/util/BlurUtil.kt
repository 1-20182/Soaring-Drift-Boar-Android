package com.melodyflow.app.util

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint

/**
 * ponytail: Downscale blur - shrink then enlarge, bilinear filtering creates natural blur.
 * Aligns with Mineradio blur(120px) brightness(0.18) saturate(1.5) scale(1.4).
 * Ceiling: not gaussian, but visually equivalent with zero perf cost.
 * Upgrade path: RenderScript StackBlur.
 */
object BlurUtil {

    /**
     * Generate blurred + brightness + saturation processed cover background bitmap.
     * @param sampleSize downscale factor (8=1/8 size, larger = more blur)
     * @param brightness 0~1, Mineradio corresponds to 0.18
     * @param saturation saturation multiplier, Mineradio corresponds to 1.5
     */
    fun blurCover(src: Bitmap, sampleSize: Int = 8, brightness: Float = 0.18f, saturation: Float = 1.5f): Bitmap {
        val smallW = (src.width / sampleSize).coerceAtLeast(1)
        val smallH = (src.height / sampleSize).coerceAtLeast(1)

        val small = Bitmap.createScaledBitmap(src, smallW, smallH, true)

        val colorMatrix = ColorMatrix()
        colorMatrix.setSaturation(saturation)
        val scale = FloatArray(20) { 0f }
        scale[0] = brightness; scale[6] = brightness; scale[12] = brightness; scale[18] = 1f
        val brightnessMatrix = ColorMatrix(scale)
        colorMatrix.preConcat(brightnessMatrix)

        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(colorMatrix)
        }

        val result = Bitmap.createBitmap(smallW, smallH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(result)
        canvas.drawBitmap(small, 0f, 0f, paint)

        if (small !== result && small !== src) small.recycle()

        return result
    }
}
