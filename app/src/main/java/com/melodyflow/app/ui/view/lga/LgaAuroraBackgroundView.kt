package com.melodyflow.app.ui.view.lga

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import androidx.core.content.ContextCompat
import com.melodyflow.app.R
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * L0 极光背景（DESIGN.md §6 L0 / 1.1 / 2.10 / 3.10 / 6.12）：三层光球 auroraA/B/C 缓慢漂移，
 * 周期 20s / 26s / 22s（negative delay 错峰），叠加噪点（--noise-opacity .035）防色带。
 * 仅在「播放中」或前台常驻循环；reduced-motion 下降级为静态首帧。
 *
 * ponytail(2026-08-29 掉帧修复)：旧 onDraw 每帧 new 三个 RadialGradient + 全屏噪点矩形
 * （shader 对象分配 + GPU 上传 ×30fps，全屏 overdraw），资料库页滚动时与列表渲染抢主线程/GPU，
 * 是「动画不流畅」的贡献项之一。改为：三种颜色的光球各预渲染成一张 512×512 径向渐变位图，
 * 噪点预渲染成 96×96 平铺位图——onDraw 只做 4 次 drawBitmap 纹理搬运，零分配零 shader 上传。
 * 视觉不变（光球周期 20s+，帧间位移不足 1px）。
 */
class LgaAuroraBackgroundView @JvmOverloads constructor(
    ctx: Context,
    attrs: AttributeSet? = null,
    defStyle: Int = 0
) : View(ctx, attrs, defStyle) {

    private val colors = intArrayOf(
        ContextCompat.getColor(context, R.color.lga_aurora_blob_a),
        ContextCompat.getColor(context, R.color.lga_aurora_blob_b),
        ContextCompat.getColor(context, R.color.lga_aurora_blob_c)
    )
    // 各光球相对宽度占比 + 循环周期（20s/26s/22s，DESIGN §6）
    private val radii = floatArrayOf(0.62f, 0.54f, 0.70f)
    private val periods = longArrayOf(20000L, 26000L, 22000L)

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    // 预渲染资产：3 张光球渐变位图 + 1 张噪点平铺位图（懒建，View 生命周期内复用）
    private val blobBitmaps = arrayOfNulls<Bitmap>(3)
    private var noiseBitmap: Bitmap? = null

    private var ticker: ValueAnimator? = null
    private var running = false
    private var startNs = 0L

    private fun ensureBitmaps() {
        if (blobBitmaps[0] != null) return
        val size = 512
        for (i in 0..2) {
            val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            val r = size / 2f
            p.shader = RadialGradient(r, r, r, colors[i], colors[i] and 0x00FFFFFF, Shader.TileMode.CLAMP)
            c.drawCircle(r, r, r, p)
            blobBitmaps[i] = bmp
        }
        // 噪点（--noise-opacity .035）：96×96 随机白点，平铺拉伸后同样防色带，且每帧只是一次 blit
        val n = 96
        val noise = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
        val pixels = IntArray(n * n)
        for (j in pixels.indices) {
            // 稀疏白噪：约 1/16 像素带随机 alpha（上限 0.035*255≈9）
            if (Random.nextInt(16) == 0) {
                pixels[j] = (Random.nextInt(9) shl 24) or 0x00FFFFFF
            }
        }
        noise.setPixels(pixels, 0, n, 0, 0, n, n)
        noiseBitmap = noise
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        ensureBitmaps()
        val w = width.toFloat()
        val h = height.toFloat()
        val t = if (running) (System.currentTimeMillis() - startNs) else 0L
        for (i in 0..2) {
            val period = periods[i]
            val phaseRaw = ((t % period) / period.toFloat() + i * 0.33f) % 1f
            val ang = phaseRaw * Math.PI.toFloat() * 2f
            val cx = w * (0.30f + 0.40f * (0.5f + 0.5f * sin(ang)))
            val cy = h * (0.22f + 0.56f * (0.5f + 0.5f * cos(ang * 0.8f)))
            val r = w * radii[i]
            val bmp = blobBitmaps[i] ?: continue
            canvas.drawBitmap(bmp, null,
                android.graphics.RectF(cx - r, cy - r, cx + r, cy + r), paint)
        }
        // 噪点层（--noise-opacity .035）：极淡白噪，防大面积渐变色带
        noiseBitmap?.let { canvas.drawBitmap(it, null, android.graphics.RectF(0f, 0f, w, h), paint) }
    }

    fun start() {
        if (running) return
        if (LgaMotion.loopMotionOff(context)) {
            running = false
            invalidate()
            return
        }
        running = true
        startNs = System.currentTimeMillis()
        ticker?.cancel()
        // 30fps 足够：光球周期 20s/26s/22s，帧间位移不足 1px；postInvalidateOnAnimation 对齐 vsync
        ticker = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 33L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener { postInvalidateOnAnimation() }
            start()
        }
    }

    fun stop() {
        running = false
        ticker?.cancel()
        ticker = null
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        start()
    }

    override fun onDetachedFromWindow() {
        stop()
        super.onDetachedFromWindow()
    }
}
