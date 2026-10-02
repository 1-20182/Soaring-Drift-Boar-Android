package com.melodyflow.app.glass

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Shader
import kotlin.math.max

/**
 * v19 背景渲染 + 模糊算法（纯 Kotlin，零第三方依赖，兼容 minSdk 21）。
 *
 * 设计要点：
 * 1. **白底 + 彩色光斑**：v19 定稿的白底体系，光斑提供色彩层次。
 * 2. **锐利细节层**（横线/斜线/圆环/点阵）刻意保持清晰——这是玻璃能"看见"的命门：
 *    没有锐利细节，玻璃卡模糊前后一样，视觉上等于不存在。
 * 3. 生成 2 份位图：清晰原图（铺底）+ 预模糊（玻璃卡与浮层共用的采样源）。
 *    一次生成多处复用，避免每张卡各自模糊导致的卡顿。
 */
object GlassBackdrop {

    /**
     * 背景两件套（2026-09-28 精简）。
     *
     * ⚠️ 原为**三件套**，第三件 `blurLarge`（40px 模糊）已删除：全项目搜索确认它
     * **只有定义与赋值、零消费点** —— 每次 [build] 都白算一张全屏模糊（≈10MB 内存 +
     * 一次完整 boxBlur）。磨砂浮层（MiniPlayer / 底部 Tab / 抽屉）实际走的是
     * `GlassSurface` 的 `frostBlur` GPU 侧模糊与**同一张 blurSmall**，从不读 blurLarge。
     * 删掉它是纯粹的净收益，无任何观感变化。
     */
    data class Bitmaps(
        /** 清晰原图，铺在整个屏幕最底层（也是自适应字色的采样源，见 AdaptiveInk） */
        val base: Bitmap,
        /**
         * 预模糊版本：既是 kyant 捕获层（玻璃卡 drawBackdrop 采样），
         * 也是廉价路径（cheap）直接 blit 的源。
         * ⚠️ 尺寸必须**等于屏幕像素尺寸**：cheap 路径按窗口坐标 1:1 平移取样，
         * 一旦降采样就会整片错位（见 GlassSurface 的 drawImage 注释），故不可压缩存放。
         */
        val blurSmall: Bitmap
    )

    /**
     * 生成完整背景三件套。
     * @param width 屏幕像素宽
     * @param height 屏幕像素高
     * @param source 自定义图片背景（null = 用官方光斑渐变）
     */
    fun build(width: Int, height: Int, source: Bitmap? = null, vibrant: Boolean = false, blurPx: Float = GlassTokens.TonePipeline.BlurPx): Bitmaps {
        val w = width.coerceAtLeast(1)
        val h = height.coerceAtLeast(1)
        val base = if (source != null) {
            // 鲜艳图源（官方图片预设）：保留饱和度，不走冲淡管线，让玻璃有彩色内容可折射
            if (vibrant) renderVibrantImageBackdrop(source, w, h)
            else renderImageBackdrop(source, w, h, blurPx)
        } else {
            renderGradientBackdrop(w, h)
        }
        return Bitmaps(
            base = base,
            blurSmall = blur(base, GlassTokens.ContentBlurPx)
        )
    }

    // ------------------------------------------------------------------
    // 官方背景：白底 + 光斑 + 锐利细节
    // ------------------------------------------------------------------

    /**
     * 默认背景：**极浅冷白渐变** + 极淡光斑 + 极淡锐利细节（2026-09-28 用户口径）。
     *
     * 背景：此前默认壁纸是一张 jpg（`bg_default_night` 蓝夜钢琴照），用户反馈
     * 「花里胡哨」且带来一笔开机即付的固定成本 —— 解码 940×1672 位图 ≈6MB 常驻 +
     * 首帧同步解码耗时。现改为**纯代码绘制**：零资源解码、零 IO、首帧即得。
     *
     * 配色口径「极浅冷白」：底色只在纯白到极淡冷蓝之间走一个很窄的跨度，
     * 光斑与细节层的透明度压到原来的约 1/3 —— 保留的这一点点明暗层次是**玻璃的命门**
     * （没有可折射的内容，玻璃卡就退化成塑料白片），但整体观感是干净的白。
     */
    private fun renderGradientBackdrop(w: Int, h: Int): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)

        // 1) 极浅冷白底：纯白 → 极淡冷蓝（跨度刻意收窄，避免出现明显的"蓝底"）
        val basePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, w.toFloat(), h.toFloat(),
                android.graphics.Color.argb(255, 255, 255, 255),
                android.graphics.Color.argb(255, 238, 244, 251),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), basePaint)

        // 2) 彩色光斑（低饱和晕染，彼此重叠溢出边缘）
        val blobPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        for (spec in GlassTokens.BlobLayout) {
            val (from, to) = GlassTokens.BlobColors[spec.colorIndex % GlassTokens.BlobColors.size]
            val cx = spec.cx * w
            val cy = spec.cy * h
            val radius = spec.sizeRatio * max(w, h) * 0.5f
            blobPaint.shader = RadialGradient(
                cx, cy, radius,
                android.graphics.Color.argb(
                    GlassTokens.GradientBlobAlpha,
                    (from.red * 255).toInt(), (from.green * 255).toInt(), (from.blue * 255).toInt()
                ),
                android.graphics.Color.argb(
                    0,
                    (to.red * 255).toInt(), (to.green * 255).toInt(), (to.blue * 255).toInt()
                ),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, radius, blobPaint)
        }
        blobPaint.shader = null

        // 3) 锐利细节层——**不模糊**，玻璃折射的视觉证据
        drawSharpDetails(canvas, w, h)

        return bmp
    }

    /**
     * 锐利细节：细横线、斜线、圆环、点阵。
     * 刻意分布在整个屏幕（含卡片背后），保证每张玻璃卡下面都有东西"可折射"。
     */
    private fun drawSharpDetails(canvas: Canvas, w: Int, h: Int) {
        val sd = GlassTokens.SharpDetail
        val unit = h / 844f // 原型设计高度 844，按比例缩放

        // 细横线（贯穿卡片区）
        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = max(1f, unit)
            color = android.graphics.Color.argb(
                (sd.LineAlpha * 255).toInt(),
                (sd.LineColor.red * 255).toInt(),
                (sd.LineColor.green * 255).toInt(),
                (sd.LineColor.blue * 255).toInt()
            )
        }
        val lineYs = floatArrayOf(155f, 185f, 335f, 365f, 430f, 555f, 570f)
        for (y in lineYs) {
            canvas.drawLine(0f, y * unit, w.toFloat(), y * unit, linePaint)
        }

        // 斜线（屏幕下方）
        val diagPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = max(1.2f, unit * 1.2f)
            color = android.graphics.Color.argb(
                (sd.DiagonalAlpha * 255).toInt(),
                (sd.DiagonalColor.red * 255).toInt(),
                (sd.DiagonalColor.green * 255).toInt(),
                (sd.DiagonalColor.blue * 255).toInt()
            )
        }
        canvas.drawLine(20 * unit, 700 * unit, 120 * unit, 790 * unit, diagPaint)
        canvas.drawLine(60 * unit, 700 * unit, 160 * unit, 790 * unit, diagPaint)
        canvas.drawLine(250 * unit, 700 * unit, 350 * unit, 790 * unit, diagPaint)
        canvas.drawLine(290 * unit, 700 * unit, 370 * unit, 760 * unit, diagPaint)

        // 圆环
        val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = max(2.4f, unit * 2.4f)
            color = android.graphics.Color.argb(
                (sd.RingAlpha * 255).toInt(),
                (sd.RingColor.red * 255).toInt(),
                (sd.RingColor.green * 255).toInt(),
                (sd.RingColor.blue * 255).toInt()
            )
        }
        val rings = arrayOf(
            floatArrayOf(70f, 200f, 34f),
            floatArrayOf(320f, 360f, 40f),
            floatArrayOf(120f, 500f, 28f),
            floatArrayOf(300f, 600f, 36f),
            floatArrayOf(60f, 640f, 30f),
            floatArrayOf(200f, 150f, 24f),
            floatArrayOf(340f, 520f, 30f)
        )
        val scaleX = w / 390f // 原型设计宽度 390
        for (r in rings) {
            canvas.drawCircle(r[0] * scaleX, r[1] * unit, r[2] * unit, ringPaint)
        }

        // 点阵
        val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.argb(
                (sd.DotAlpha * 255).toInt(), 120, 110, 170
            )
        }
        for (i in 0 until 6) {
            canvas.drawCircle((30 + i * 60) * scaleX, 120 * unit, max(1f, unit * 1.4f), dotPaint)
        }
        for (i in 0 until 6) {
            canvas.drawCircle((60 + i * 58) * scaleX, 620 * unit, max(1f, unit * 1.4f), dotPaint)
        }
    }

    // ------------------------------------------------------------------
    // 用户自定义背景：调性管线
    // ------------------------------------------------------------------

    /**
     * 用户自定义背景（多为人物照等高对比图）统一压成"适合承载玻璃"的底子：
     * ① centerCrop 铺满 → ② 轻模糊抹平高频噪点 → ③ 降饱和+提亮 → ④ 白蒙层压向白底
     * → ⑤ 叠锐利细节（保证任意图片下玻璃都有折射证据）
     *
     * 用户无感，但能同时解决"玻璃看不出"和"文字不可读"两个问题。
     */
    fun renderImageBackdrop(source: Bitmap, w: Int, h: Int, blurPx: Float = GlassTokens.TonePipeline.BlurPx): Bitmap {
        val tone = GlassTokens.TonePipeline

        // ① centerCrop
        val cropped = centerCrop(source, w, h)

        // ② 轻模糊（blurPx 由「外观→背景模糊强度」设置驱动，默认 TonePipeline.BlurPx）
        val blurred = blur(cropped, blurPx)

        // ③ 降饱和 + 提亮
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val cm = ColorMatrix().apply { setSaturation(tone.Saturation) }
        val brightMatrix = ColorMatrix(
            floatArrayOf(
                tone.Brightness, 0f, 0f, 0f, 0f,
                0f, tone.Brightness, 0f, 0f, 0f,
                0f, 0f, tone.Brightness, 0f, 0f,
                0f, 0f, 0f, 1f, 0f
            )
        )
        cm.postConcat(brightMatrix)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(cm)
        }
        canvas.drawBitmap(blurred, 0f, 0f, paint)

        // ④ 白蒙层：压向白底，呼应 v19 白底体系并保证文字对比度
        paint.colorFilter = null
        paint.xfermode = null
        canvas.drawARGB(
            (tone.WhiteVeilAlpha * 255).toInt(), 255, 255, 255
        )

        // ⑤ 锐利细节（自定义图同样需要折射证据）
        drawSharpDetails(canvas, w, h)

        if (cropped !== source && cropped !== blurred) cropped.recycle()
        return out
    }

    // ------------------------------------------------------------------
    // 官方图片预设：鲜艳图源（绕过冲淡管线）
    // ------------------------------------------------------------------

    /**
     * 鲜艳图源背景（官方图片预设专用）：保留原始饱和度与主体，只做轻微模糊抹平高频噪点，
     * **不再**走 [renderImageBackdrop] 的「降饱和(0.62) + 提亮 + 42% 白蒙层」冲淡管线——
     * 否则彩色背景会被洗成过素的浅色调，玻璃无鲜艳内容可折射（用户反馈玻璃感不突出）。
     *
     * 图片自身携带丰富的色彩与明暗变化，天然就是玻璃折射的「证据」，因此**不叠加合成锐利细节层**
     * （那套横线/圆环是为纯白官方渐变补的细节，落在照片上反而违和）。
     */
    fun renderVibrantImageBackdrop(source: Bitmap, w: Int, h: Int): Bitmap {
        // ① centerCrop 铺满屏幕
        val cropped = centerCrop(source, w, h)
        // ② 极轻模糊，仅让背景采样更顺滑，几乎不损细节与色彩
        val blurred = blur(cropped, VIBRANT_BLUR_PX)
        // ③ 极轻中性压暗（≈6% 黑），为可能直接落在背景上的文字兜底可读性，几乎不伤鲜艳度
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        canvas.drawBitmap(blurred, 0f, 0f, paint)
        paint.colorFilter = null
        paint.xfermode = null
        canvas.drawARGB((VIBRANT_SCRIM_ALPHA * 255).toInt(), 0, 0, 0)
        if (cropped !== source && cropped !== blurred) cropped.recycle()
        if (blurred !== cropped) blurred.recycle()
        return out
    }

    /**
     * 鲜艳图源背景的轻模糊半径（2026-09-28 修正）。
     *
     * ⚠️ 此前这里是 `0f` —— **注释写着"② 极轻模糊"、代码却完全不模糊**，属于文档与实现自相矛盾。
     * 后果有两处，都是用户能直接看到的：
     *  ① 文字直接压在照片上（非玻璃卡内的文字，如顶栏返回键 / 裸 Box 标题）对比度完全靠运气；
     *  ② `rememberBackdropInk`（自适应字色）的采样源就是这里的 base 位图 —— 一张**全锐利**的
     *     高对比照片会让"亮底配深字 / 暗底配浅字"的判定在相邻元素间来回翻转，观感就是字色抖。
     * 取 12f 而非其它值，是**刻意的性能选择**：见 [blur] 的降采样分档 ——
     * `r >= 12f` 走 0.35 倍降采样（像素量约为 10f 档 0.60 倍降采样的 1/3），
     * 所以 12px 模糊反而比 10px 更快，同时比默认冲淡管线的 14f 更轻、更不伤鲜艳度。
     */
    private const val VIBRANT_BLUR_PX = 12f
    private const val VIBRANT_SCRIM_ALPHA = 0.06f

    private fun centerCrop(src: Bitmap, targetW: Int, targetH: Int): Bitmap {
        val scale = maxOf(
            targetW.toFloat() / src.width,
            targetH.toFloat() / src.height
        )
        val scaled = Bitmap.createScaledBitmap(
            src,
            (src.width * scale).toInt().coerceAtLeast(1),
            (src.height * scale).toInt().coerceAtLeast(1),
            true
        )
        val x = ((scaled.width - targetW) / 2).coerceAtLeast(0)
        val y = ((scaled.height - targetH) / 2).coerceAtLeast(0)
        val cw = targetW.coerceAtMost(scaled.width - x)
        val ch = targetH.coerceAtMost(scaled.height - y)
        return Bitmap.createBitmap(scaled, x, y, cw, ch)
    }

    // ------------------------------------------------------------------
    // 模糊算法：Box Blur ×3 ≈ 高斯，纯 Kotlin，全 API 可用
    // ------------------------------------------------------------------

    /**
     * 快速模糊。大半径先降采样再模糊再放大——40px 模糊在 1080p 上也能几十毫秒完成，
     * 且视觉上与全尺寸模糊几乎无差（模糊本来就抹掉了高频）。
     */
    fun blur(src: Bitmap, radiusPx: Float): Bitmap {
        // 0px 表示"不要模糊"，直接返回原图；避免用户把强度滑到最低时仍有 1px 强制模糊。
        if (radiusPx <= 0f) return src
        val r = radiusPx.coerceAtLeast(1f)
        val downscale = when {
            r >= 24f -> 0.20f
            r >= 12f -> 0.35f
            else -> 0.60f
        }
        val sw = (src.width * downscale).toInt().coerceAtLeast(2)
        val sh = (src.height * downscale).toInt().coerceAtLeast(2)
        val small = Bitmap.createScaledBitmap(src, sw, sh, true)
        val rSmall = (r * downscale).roundToIntCoerceAtLeastOne()
        val blurredSmall = boxBlur(small, rSmall)
        val out = Bitmap.createScaledBitmap(blurredSmall, src.width, src.height, true)
        if (small !== src) small.recycle()
        if (blurredSmall !== small) blurredSmall.recycle()
        return out
    }

    private fun Float.roundToIntCoerceAtLeastOne(): Int =
        kotlin.math.round(this).toInt().coerceAtLeast(1)

    /**
     * Box Blur（水平 + 垂直各一遍 ≈ 高斯一遍），重复 3 次逼近高斯分布。
     * 纯整数运算 + 滑动窗口，无浮点、无 JNI、无 RenderScript 依赖。
     */
    private fun boxBlur(src: Bitmap, radius: Int): Bitmap {
        val w = src.width
        val h = src.height
        if (w < 1 || h < 1) return src
        val r = radius.coerceAtLeast(1).coerceAtMost(minOf(w, h) / 2 - 1).coerceAtLeast(1)
        val pix = IntArray(w * h)
        src.getPixels(pix, 0, w, 0, 0, w, h)

        val div = r + r + 1
        val a = IntArray(w * h)
        val rr = IntArray(w * h)
        val gg = IntArray(w * h)
        val bb = IntArray(w * h)

        for (i in pix.indices) {
            val c = pix[i]
            a[i] = (c ushr 24) and 0xFF
            rr[i] = (c ushr 16) and 0xFF
            gg[i] = (c ushr 8) and 0xFF
            bb[i] = c and 0xFF
        }

        repeat(3) {
            blurAxis(rr, w, h, r, div)
            blurAxis(gg, w, h, r, div)
            blurAxis(bb, w, h, r, div)
            blurAxis(a, w, h, r, div)
        }

        for (i in pix.indices) {
            pix[i] = (a[i] shl 24) or (rr[i] shl 16) or (gg[i] shl 8) or bb[i]
        }
        val out = Bitmap.createBitmap(w, h, src.config ?: Bitmap.Config.ARGB_8888)
        out.setPixels(pix, 0, w, 0, 0, w, h)
        return out
    }

    /** 先横向再做转置纵向（用同一段逻辑，靠 transpose 标志切换） */
    private fun blurAxis(buf: IntArray, w: Int, h: Int, r: Int, div: Int) {
        // 横向
        val tmp = IntArray(w * h)
        for (y in 0 until h) {
            var sum = 0
            val row = y * w
            for (i in -r..r) {
                val xx = (i).coerceIn(0, w - 1)
                sum += buf[row + xx]
            }
            for (x in 0 until w) {
                tmp[row + x] = sum / div
                val addX = (x + r + 1).coerceAtMost(w - 1)
                val subX = (x - r).coerceAtLeast(0)
                sum += buf[row + addX] - buf[row + subX]
            }
        }
        // 纵向
        for (x in 0 until w) {
            var sum = 0
            for (i in -r..r) {
                val yy = (i).coerceIn(0, h - 1)
                sum += tmp[yy * w + x]
            }
            for (y in 0 until h) {
                buf[y * w + x] = sum / div
                val addY = (y + r + 1).coerceAtMost(h - 1)
                val subY = (y - r).coerceAtLeast(0)
                sum += tmp[addY * w + x] - tmp[subY * w + x]
            }
        }
    }
}
