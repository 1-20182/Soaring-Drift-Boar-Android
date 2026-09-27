package com.melodyflow.app.util

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.max
import kotlin.math.min

/**
 * 背景亮度栅格（2026-09-27「字体像素级采样自动对比色」的底座）。
 *
 * ## 要解决的问题
 * 背景又花又偏紫（默认蓝夜壁纸 / 用户自定义图）时，写死的深色字会糊进背景里——
 * 黑字压紫底对比度不足，可读性差。用户要求：**无论什么背景下，文字都以对比色出现**。
 *
 * ## 做法
 * 把当前背景位图降采样成 [COLS]×[ROWS] 的低分辨率**亮度栅格**（一次性、按位图**实例**缓存），
 * 之后任何文字只需报出自己的归一化坐标 `(fx, fy)`，即可 O(1) 取到"该位置背景有多亮"，
 * 进而选出一个视觉对比更强的字色。
 *
 * ## 为什么是低分辨率栅格而非逐像素
 * 文字是成片落的，字形内部的像素差异对观感没有意义；栅格把成本压到
 * 「每个背景只算一次 512 个采样点」，满足帧预算红线（不做逐帧全图扫描）。
 *
 * ## 线程约定
 * [gridOf] 会做一次降采样，**调用方必须放到后台线程**（见 `glass/AdaptiveInk.kt` 的 LaunchedEffect）。
 */
object BackdropLuma {

    const val COLS = 16
    const val ROWS = 32

    /** 亮度栅格。`luma` 为 0(黑)~1(白) 的感知亮度。 */
    class Grid internal constructor(
        internal val identity: Int,
        val cols: Int,
        val rows: Int,
        private val luma: FloatArray,
        private val sat: FloatArray,
        /** 全图平均亮度，用于"全局兜底"档。 */
        val average: Float
    ) {
        /** 按归一化坐标取该位置的背景亮度；越界自动钳制。 */
        fun at(fx: Float, fy: Float): Float = luma[indexOf(fx, fy)]

        /**
         * 按归一化坐标取该位置的背景**饱和度**（HSV 的 S，0..1）。
         *
         * 2026-09-27 新增：用于把"彩色底"与"中性灰底"分开。
         * 用户口径是"背景最多的是紫色，黑字压紫底对比感不强" —— 而紫底（如品牌紫
         * #7A63C4）的 WCAG 相对亮度约 0.435，与"偏亮的灰蓝天"（约 0.475）几乎相同，
         * **单靠亮度根本分不开**：公式认为紫底该配深字，人眼却觉得白字更清楚。
         * 饱和度正是两者的判别维度（紫底 S≈0.50，灰蓝天 S≈0.16）。
         */
        fun satAt(fx: Float, fy: Float): Float = sat[indexOf(fx, fy)]

        private fun indexOf(fx: Float, fy: Float): Int {
            val x = (fx.coerceIn(0f, 0.9999f) * cols).toInt()
            val y = (fy.coerceIn(0f, 0.9999f) * rows).toInt()
            return y * cols + x
        }
    }

    @Volatile
    private var cached: Grid? = null
    private val lock = Any()

    /** 生成/命中栅格（按位图实例 identity 缓存，与 `GlassBackdropCache` 同一套口径）。 */
    fun gridOf(source: Bitmap?): Grid? {
        if (source == null) return null
        val id = System.identityHashCode(source)
        cached?.takeIf { it.identity == id }?.let { return it }
        return synchronized(lock) {
            cached?.takeIf { it.identity == id } ?: build(source, id)?.also { cached = it }
        }
    }

    private fun build(source: Bitmap, id: Int): Grid? = runCatching {
        // 降采样到栅格尺寸：带过滤的 createScaledBitmap 一次线性插值 ≈ 每格平均亮度
        val small = Bitmap.createScaledBitmap(source, COLS, ROWS, true)
        val pixels = IntArray(COLS * ROWS)
        small.getPixels(pixels, 0, COLS, 0, 0, COLS, ROWS)
        if (small !== source) small.recycle()

        val out = FloatArray(COLS * ROWS)
        val outSat = FloatArray(COLS * ROWS)
        var sum = 0f
        for (i in pixels.indices) {
            val c = pixels[i]
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            // Rec.709 亮度权重
            val l = (0.2126f * r + 0.7152f * g + 0.0722f * b) / 255f
            out[i] = l
            // HSV 的 S：区分"紫/蓝等彩色底"与"中性灰底"（见 Grid.satAt 的说明）
            val mx = max(r, max(g, b))
            val mn = min(r, min(g, b))
            outSat[i] = if (mx == 0) 0f else (mx - mn).toFloat() / mx
            sum += l
        }
        Grid(id, COLS, ROWS, out, outSat, sum / out.size)
    }.getOrNull()

    /** 判定为「彩色底」的饱和度门槛（紫/蓝/红这类有色背景，白字的实际可读性优于 WCAG 预测）。 */
    private const val COLORED_SAT = 0.28f

    /**
     * 彩色底上的「明显偏暗」门槛。
     *
     * 为什么比中性底（0.42）高：紫色背景（品牌紫 #7A63C4，luma≈0.435）在 WCAG 公式里
     * 被判为"该配深字"（深字 2.28 vs 白字 2.16），但人眼读紫底黑字明显更糊 ——
     * 这正是用户报的"黑字压紫底对比感不强"。上移门槛让紫底走白字。
     *
     * 为什么是 0.47 而不是更高：白字对比度 = 1.05/(luma+0.05)，要保证 ≥2.0（不至于发虚）
     * 就得 luma ≤ 0.47。门槛再往上抬（如 0.52），中亮彩色底（实测有一处 luma=0.513）
     * 也会被判给白字，实际对比度只有 1.87 —— 可读性问题只是换了个方向。
     */
    private const val COLORED_LIGHT_MAX = 0.47f

    /** 中性（灰阶/白灰）底上的门槛：以实际墨色的 WCAG 等对比点为准（Ink #2B2740 下约 0.42）。 */
    private const val NEUTRAL_LIGHT_MAX = 0.42f

    /**
     * 依据"该位置的背景亮度 + 饱和度"在 [dark] / [light] 之间选对比更合适的一侧。
     *
     *  - **彩色底**（饱和度高）：偏暗门槛上移到 [COLORED_LIGHT_MAX]，让紫/蓝这类底色走白字；
     *  - **中性底**：按 [NEUTRAL_LIGHT_MAX] 分档，中间灰带再用 WCAG 相对亮度比择优；
     *  - 无论哪种底，明显偏亮（≥0.62）都直接给深字。
     */
    fun contrastColor(luma: Float, sat: Float, dark: Int, light: Int): Int {
        if (luma >= 0.62f) return dark
        val lightMax = if (sat >= COLORED_SAT) COLORED_LIGHT_MAX else NEUTRAL_LIGHT_MAX
        if (luma <= lightMax) return light
        return if (contrastRatio(luma, dark) >= contrastRatio(luma, light)) dark else light
    }

    /** 近似 WCAG 对比度（相对亮度比），单调且足以在两位候选之间择优。 */
    private fun contrastRatio(bgLuma: Float, argb: Int): Float {
        val fg = luminanceOf(argb)
        val hi = max(fg, bgLuma)
        val lo = min(fg, bgLuma)
        return (hi + 0.05f) / (lo + 0.05f)
    }

    private fun luminanceOf(argb: Int): Float =
        (0.2126f * Color.red(argb) + 0.7152f * Color.green(argb) + 0.0722f * Color.blue(argb)) / 255f
}
