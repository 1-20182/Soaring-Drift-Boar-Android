package com.melodyflow.app.util

import android.graphics.drawable.GradientDrawable
import androidx.core.content.ContextCompat
import com.melodyflow.app.R
import kotlin.math.abs

/**
 * 封面占位渐变生成器（CoverPalette 的占位回退）。
 *
 * 真实封面经 Glide 加载；当 pic 为空或加载失败时，用本工具按 id 哈希生成
 * 确定性的低饱和粉紫/青绿渐变占位，保证列表视觉与原型一致，且绝不纯白/纯黑。
 * 色相取自 design-glass 艺术渐变（art-1..art-6）的同系色，避免刺眼。
 */
object CoverGradients {

    // token-audit-exempt-begin 内容数据：封面占位粉紫/青绿渐变（同 design-glass art-1..6 色相）
    private val palettes = listOf(
        intArrayOf(0xFFA78BFA.toInt(), 0xFFF0A6C0.toInt(), 0xFFFFD9A0.toInt()),
        intArrayOf(0xFF6EC6E8.toInt(), 0xFF9D8DF1.toInt(), 0xFFC9B8F0.toInt()),
        intArrayOf(0xFF7CE0B0.toInt(), 0xFF39A0ED.toInt(), 0xFF9FE8E0.toInt()),
        intArrayOf(0xFFFFB199.toInt(), 0xFFFF6F91.toInt(), 0xFFF7C8D8.toInt()),
        intArrayOf(0xFFC9A7EB.toInt(), 0xFF7EE8FA.toInt(), 0xFFBFD4F0.toInt()),
        intArrayOf(0xFFFBC2EB.toInt(), 0xFFA6C1EE.toInt(), 0xFFD8C2F0.toInt())
    )
    // token-audit-exempt-end

    /** 依据 seed 生成稳定的三色竖向渐变 drawable（用于封面/头像占位）。 */
    fun gradientFor(seed: String): GradientDrawable {
        val h = abs(seed.hashCode())
        val pal = palettes[h % palettes.size]
        return GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(pal[0], pal[1], pal[2])
        ).apply { cornerRadius = 0f }
    }

    /** 首字母彩块底色（音源行首字母方块用），返回 solid 色。 */
    fun tintFor(seed: String): Int {
        val h = abs(seed.hashCode())
        val pal = palettes[h % palettes.size]
        return pal[h % 3]
    }
}
