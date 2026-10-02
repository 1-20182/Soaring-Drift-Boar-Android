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

    // ===== 2026-09-26 紫色规避（用户指令）=====
    // 播放页底图原为蓝紫玻璃图；即使 2026-09-29 底色改纯白，本规避仍保留——封面取色
    // 若落到紫色系，叠在品牌紫 accent / 暖色控件上仍然发闷、可读性差 → 命中紫色色相带即换暖金。
    private const val PURPLE_HUE_MIN = 250f   // 蓝紫
    private const val PURPLE_HUE_MAX = 320f   // 紫红
    private const val SAFE_HUE = 45f          // 替换目标：琥珀暖金（对蓝紫底对比最强）
    private const val SAFE_SAT_MAX = 0.75f    // 防荧光感

    /**
     * 紫色系→暖金替换。非紫色原样返回；替换保留原 V（ensureReadable 的亮度下限仍成立），
     * 仅改 hue、并收敛 S。公开供 CoverPaletteExtractor 兜底色复用。
     */
    fun avoidPurple(argb: Int): Int {
        val hsv = FloatArray(3)
        Color.colorToHSV(argb, hsv)
        if (hsv[0] in PURPLE_HUE_MIN..PURPLE_HUE_MAX) {
            hsv[0] = SAFE_HUE
            if (hsv[1] > SAFE_SAT_MAX) hsv[1] = SAFE_SAT_MAX
            return Color.HSVToColor(argb ushr 24, hsv)
        }
        return argb
    }

    suspend fun extract(bitmap: Bitmap): Pair<Int, Int> = withContext(Dispatchers.Default) {
        val palette = Palette.from(bitmap).generate()
        val rawPrimary = (palette.vibrantSwatch ?: palette.dominantSwatch)?.rgb
            ?: 0xFF00F5D4.toInt()
        val rawSecondary = (palette.mutedSwatch
            ?: palette.darkVibrantSwatch
            ?: palette.lightVibrantSwatch)?.rgb
            ?: hueShift(rawPrimary, 0.08f)
        avoidPurple(ensureReadable(rawPrimary)) to avoidPurple(ensureReadable(rawSecondary))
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

    // ============ 2026-09-30: 浅底（纯白播放页）可读性兜底 ============
    // 用户诉求：「保留封面取色，只加可读性兜底」。播放页 2026-09-29 起底图改纯白
    // (player_bg_white)，而本类原有的 ensureReadable() 是给**深色底**做的（只保证最低亮度
    // 0.45），于是封面亮色系（蓝封面 → #5B76CE 一类）落到近白玻璃面板上对比度实测只剩
    // ~2.2:1（淡行）/ 4.09:1（当前行）→ 歌词「很淡看不清」。

    /** WCAG 相对亮度（0~1）。 */
    private fun relLum(argb: Int): Double {
        fun ch(v: Int): Double {
            val s = v / 255.0
            return if (s <= 0.03928) s / 12.92 else Math.pow((s + 0.055) / 1.055, 2.4)
        }
        return 0.2126 * ch(Color.red(argb)) + 0.7152 * ch(Color.green(argb)) + 0.0722 * ch(Color.blue(argb))
    }

    /** WCAG 对比度（1~21）。 */
    private fun contrastRatio(a: Int, b: Int): Double {
        val la = relLum(a); val lb = relLum(b)
        val hi = if (la > lb) la else lb
        val lo = if (la > lb) lb else la
        return (hi + 0.05) / (lo + 0.05)
    }

    /** 把 [argb] 以 [alpha] 合成到 [surface] 上（= 用户眼睛真正看到的颜色）。 */
    private fun compositeOver(argb: Int, surface: Int, alpha: Float): Int {
        val a = alpha.coerceIn(0f, 1f)
        fun mix(c: Int, s: Int) = (c * a + s * (1f - a)).toInt().coerceIn(0, 255)
        return Color.rgb(
            mix(Color.red(argb), Color.red(surface)),
            mix(Color.green(argb), Color.green(surface)),
            mix(Color.blue(argb), Color.blue(surface))
        )
    }

    /**
     * 播放页歌词面的**真实**底色：纯白页 + 近白玻璃面板，实测最暗处 ≈ (238,240,242) = #EEF0F2
     * （面板是半透明玻璃，会随背景渐变在 #EEF0F2 ~ #FFFFFF 之间浮动）。
     *
     * 必须拿它、而不是纯白做判据：同一颜色在白底上是 4.57:1，落到面板最暗处只剩 3.98:1，
     * 用纯白算会**系统性高估**对比度。
     */
    const val SURFACE_PLAYER_PANEL = 0xFFEEF0F2.toInt()

    /**
     * 浅底可读性钳制：**保留色相与饱和度，只压低亮度**，返回一个**不透明**基色 C，使得
     * 「C 以 [alpha] 合成到 [surface] 上之后的观感」与 [surface] 的 WCAG 对比度 ≥ [minRatio]。
     *
     * 判据必须是**最终观感**（= 合成后的颜色），不是基色本身：早前版本拿「已按 alpha 合成过的
     * 颜色」当不透明色去比对比度，返回后调用方又叠一次 view alpha → 兜底被冲淡两次，
     * 实测淡行只剩 2.62:1（目标 3.0）。调用方**仍需**以同一个 [alpha] 叠加到 [surface] 上。
     *
     * @param surface 文字实际落上去的底；播放页歌词面用 [SURFACE_PLAYER_PANEL]，不要用纯白。
     * @param alpha 该文字实际使用的透明度（0.3 这类淡行必须计入）。注意：alpha 过低时
     *              「叠在浅底上的暗度上限」本身就够不到 [minRatio]（如 #EEF0F2 底 alpha≤0.46 时
     *              3:1 不可达），此时返回纯黑（已是最暗），调用方需自行把 alpha 提到可达区间。
     * @param minRatio 目标对比度：正文 4.5、次要行 3.0。
     */
    fun ensureReadableOnLight(
        argb: Int,
        surface: Int = SURFACE_PLAYER_PANEL,
        alpha: Float = 1f,
        minRatio: Double = 4.5
    ): Int {
        val a = alpha.coerceIn(0f, 1f)
        val hsv = FloatArray(3)
        Color.colorToHSV(argb, hsv)
        val h = hsv[0]; val s = hsv[1]

        // 探针 = 调用方最终眼睛看到的颜色：不透明基色 HSV(h,s,v) 以 a 合成到 surface 上。
        fun perceived(v: Float): Int =
            compositeOver(Color.HSVToColor(floatArrayOf(h, s, v)), surface, a)

        // 对比度对 V 单调递减 → 二分找「刚好达标的最亮 V」（尽量少改观感，尽量保住封面色调）。
        if (contrastRatio(perceived(0f), surface) < minRatio) {
            return Color.HSVToColor(floatArrayOf(h, s, 0f))
        }
        var lo = 0f
        var hi = 1f
        var best = Color.HSVToColor(floatArrayOf(h, s, 0f))
        repeat(20) {
            val mid = (lo + hi) * 0.5f
            if (contrastRatio(perceived(mid), surface) >= minRatio) {
                best = Color.HSVToColor(floatArrayOf(h, s, mid))
                lo = mid
            } else {
                hi = mid
            }
        }
        return best
    }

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
            primary = avoidPurple(ensureReadable(rawPrimary)),
            secondary = avoidPurple(ensureReadable(rawSecondary)),
            background = rawBackground,
            accent = avoidPurple(ensureReadable(rawAccent)),
            // 2026-09-30：textPrimary/textSecondary 的消费者是**播放页歌词面**，而播放页自
            // 2026-09-29 起是纯白底 → 改用浅底钳制（不是旧的「深底最低亮度」口径）。
            // 默认按不透明计算；各歌词 adapter 会再按自己那行的实际 alpha 复核一次。
            textPrimary = avoidPurple(ensureReadableOnLight(rawPrimary, alpha = 1f, minRatio = 4.5)),
            textSecondary = avoidPurple(ensureReadableOnLight(rawSecondary, alpha = 1f, minRatio = 4.5))
        )
    }
}
// token-audit-exempt-end
