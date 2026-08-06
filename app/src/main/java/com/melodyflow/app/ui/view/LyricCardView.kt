package com.melodyflow.app.ui.view

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import kotlin.math.abs
import kotlin.random.Random

/**
 * ponytail: 歌词卡片渲染 View。同一套绘制逻辑用于屏幕预览与导出 Bitmap，
 * view.draw(canvas) 直接产出可分享图片，无二次维护成本。
 *
 * 视觉：对角渐变(主色→深色) + 噪点星点 + 玻璃感遮罩 + 居中歌词 + 底部歌曲信息。
 * 天花板：星点用固定 seed 伪随机，每次重绘位置一致（避免动画感）；升级路径：GL 粒子。
 */
class LyricCardView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var lyricText: String = ""
    private var songName: String = ""
    private var songArtist: String = ""
    private var primaryColor: Int = 0xFF6750A4.toInt()
    private var secondaryColor: Int = 0xFF00B89A.toInt()
    private var coverBitmap: Bitmap? = null

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val starPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glassPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val lyricPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val songPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val artistPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val coverPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val coverBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    // ponytail: 固定 seed 星点——重绘位置稳定，避免闪烁
    private val stars = mutableListOf<Star>()
    private var starsInited = false

    private data class Star(val x: Float, val y: Float, val r: Float, val alpha: Int)

    fun setData(lyric: String, name: String, artist: String, primary: Int, secondary: Int, cover: Bitmap?) {
        lyricText = lyric
        songName = name
        songArtist = artist
        primaryColor = primary
        secondaryColor = secondary
        coverBitmap = cover
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0 || h <= 0) return

        // 1. 对角渐变背景
        bgPaint.shader = LinearGradient(0f, 0f, w, h, primaryColor, darken(primaryColor, 0.6f), Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w, h, bgPaint)

        // 2. 噪点星点（固定 seed，仅初始化一次；view 尺寸变化时重新生成）
        if (!starsInited || stars.isEmpty()) {
            stars.clear()
            val rng = Random(42)
            val count = 80
            repeat(count) {
                stars.add(Star(rng.nextFloat() * w, rng.nextFloat() * h, rng.nextFloat() * 1.8f + 0.4f, rng.nextInt(80, 200)))
            }
            starsInited = true
        }
        stars.forEach { s ->
            starPaint.color = Color.argb(s.alpha, 255, 255, 255)
            canvas.drawCircle(s.x, s.y, s.r, starPaint)
        }

        // 3. 玻璃感遮罩（中间区域半透明白色）
        val glassTop = h * 0.18f
        val glassBottom = h * 0.82f
        glassPaint.color = Color.argb(38, 255, 255, 255)
        val glassRect = RectF(w * 0.06f, glassTop, w * 0.94f, glassBottom)
        canvas.drawRoundRect(glassRect, 24f, 24f, glassPaint)

        // 4. 居中歌词（多行自适应）
        lyricPaint.color = Color.WHITE
        lyricPaint.textSize = w * 0.072f
        lyricPaint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        lyricPaint.textAlign = Paint.Align.CENTER
        val maxWidth = w * 0.78f
        val lines = wrapText(lyricText, lyricPaint, maxWidth)
        val lineSpacing = lyricPaint.textSize * 1.35f
        val totalH = (lines.size - 1) * lineSpacing
        var startY = h * 0.5f - totalH / 2
        lines.forEach { line ->
            canvas.drawText(line, w / 2, startY, lyricPaint)
            startY += lineSpacing
        }

        // 5. 底部歌曲信息（歌曲名 + 歌手 + 封面缩略图）
        val infoY = h * 0.72f
        val coverSize = w * 0.09f
        val coverCx = w * 0.12f
        // 封面（圆形裁剪）
        coverBitmap?.let { bmp ->
            val dst = RectF(coverCx - coverSize / 2, infoY - coverSize / 2, coverCx + coverSize / 2, infoY + coverSize / 2)
            canvas.saveLayer(dst, null)
            canvas.drawCircle(coverCx, infoY, coverSize / 2, coverPaint.apply { color = Color.WHITE })
            coverPaint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
            val src = Rect(0, 0, bmp.width, bmp.height)
            canvas.drawBitmap(bmp, src, dst, coverPaint)
            coverPaint.xfermode = null
            canvas.restore()
            // 封面描边
            coverBorderPaint.color = Color.argb(120, 255, 255, 255)
            coverBorderPaint.style = Paint.Style.STROKE
            coverBorderPaint.strokeWidth = 2f
            canvas.drawCircle(coverCx, infoY, coverSize / 2, coverBorderPaint)
        }

        // 歌曲名
        songPaint.color = Color.WHITE
        songPaint.textSize = w * 0.038f
        songPaint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        songPaint.textAlign = Paint.Align.LEFT
        val nameX = coverCx + coverSize / 2 + w * 0.04f
        val ellipsizedName = ellipsize(songName, songPaint, w * 0.7f)
        canvas.drawText(ellipsizedName, nameX, infoY - w * 0.008f, songPaint)
        // 歌手
        artistPaint.color = Color.argb(180, 255, 255, 255)
        artistPaint.textSize = w * 0.03f
        artistPaint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        artistPaint.textAlign = Paint.Align.LEFT
        val ellipsizedArtist = ellipsize(songArtist, artistPaint, w * 0.7f)
        canvas.drawText(ellipsizedArtist, nameX, infoY + w * 0.035f, artistPaint)
    }

    /** 导出为 Bitmap，供 MediaStore 保存与 Intent 分享用 */
    fun exportBitmap(size: Int): Bitmap {
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        layout(0, 0, size, size)
        draw(canvas)
        return bmp
    }

    private fun wrapText(text: String, paint: Paint, maxWidth: Float): List<String> {
        if (text.isBlank()) return listOf("")
        val result = mutableListOf<String>()
        for (rawLine in text.split("\n")) {
            if (rawLine.isBlank()) {
                result.add("")
                continue
            }
            var current = ""
            for (ch in rawLine) {
                val test = current + ch
                if (paint.measureText(test) > maxWidth && current.isNotEmpty()) {
                    result.add(current)
                    current = ch.toString()
                } else {
                    current = test
                }
            }
            if (current.isNotEmpty()) result.add(current)
        }
        return if (result.isEmpty()) listOf("") else result
    }

    private fun ellipsize(text: String, paint: Paint, maxWidth: Float): String {
        if (paint.measureText(text) <= maxWidth) return text
        var end = text.length
        while (end > 0 && paint.measureText(text.substring(0, end) + "…") > maxWidth) {
            end--
        }
        return text.substring(0, end) + "…"
    }

    private fun darken(color: Int, factor: Float): Int {
        val r = (Color.red(color) * factor).toInt().coerceIn(0, 255)
        val g = (Color.green(color) * factor).toInt().coerceIn(0, 255)
        val b = (Color.blue(color) * factor).toInt().coerceIn(0, 255)
        return Color.rgb(r, g, b)
    }
}
