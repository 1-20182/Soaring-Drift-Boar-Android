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

    /**
     * 2026-09-29 新增：纯白底专用的"极淡封面气息"。
     *
     * 与 [blurCover] 的根本区别：`blurCover` 是**乘性压暗**（RGB×brightness），
     * 为深色玻璃底设计；底图改纯白后，压暗的模糊图叠上去 = 一层灰脏水，
     * 整页从 #FFFFFF 掉到 #E1E1E1。
     *
     * 本方法改为**向白提亮**（`src*(1-tint) + 255*tint`）——保留封面配色倾向，
     * 但把亮度拉到接近白，再配合较低 alpha 得到克制的氛围色，而不是灰。
     *
     * @param tint 向白混合比例 0~1（越大越接近纯白）。0.86 ≈ 只留 14% 封面色。
     * @param saturation 提饱和，抵消向白混合导致的褪色，让残留的一丝色彩更"干净"。
     */
    fun blurCoverToWhite(src: Bitmap, sampleSize: Int = 8, tint: Float = 0.86f, saturation: Float = 1.35f): Bitmap {
        val smallW = (src.width / sampleSize).coerceAtLeast(1)
        val smallH = (src.height / sampleSize).coerceAtLeast(1)

        val small = Bitmap.createScaledBitmap(src, smallW, smallH, true)

        val colorMatrix = ColorMatrix()
        colorMatrix.setSaturation(saturation)

        // 向白混合：out = src*(1-tint) + 255*tint
        val k = 1f - tint
        val offset = 255f * tint
        val scale = FloatArray(20) { 0f }
        scale[0] = k; scale[6] = k; scale[12] = k
        scale[4] = offset; scale[9] = offset; scale[14] = offset; scale[18] = 1f
        val blendMatrix = ColorMatrix(scale)
        colorMatrix.preConcat(blendMatrix)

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
