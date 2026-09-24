package com.melodyflow.app.util

import android.content.Context
import android.graphics.drawable.GradientDrawable
import androidx.core.content.ContextCompat
import com.melodyflow.app.R

// token-audit-exempt-begin 内容/身份数据：封面占位粉彩渐变 + 音源品牌色（第三方身份标识），非设计令牌

/**
 * Phase 2 玻璃 UI 通用绘制助手。
 *
 * - [coverGradient] / [avatarGradient]：按 seed 哈希从 6 组粉彩渐变中取一，作为
 *   封面/头像占位（song.pic 留空时离线可用，杜绝白块）。
 * - [brandColorForSource]：音源品牌色（用于首字母色块 / 标签）。
 */
object GlassUi {

    // 6 组粉彩渐变（与 BackgroundManager 官方预设同色系）
    private val GRADIENTS = listOf(
        intArrayOf(0xFFF6E0B4.toInt(), 0xFFF0C2D0.toInt()),
        intArrayOf(0xFFD6E4F0.toInt(), 0xFFE8DDF0.toInt()),
        intArrayOf(0xFFD5F0E0.toInt(), 0xFFCDEAF0.toInt()),
        intArrayOf(0xFFF0D8DE.toInt(), 0xFFE4DCEE.toInt()),
        intArrayOf(0xFFF5E0A8.toInt(), 0xFFF0D2B0.toInt()),
        intArrayOf(0xFFE0D8F0.toInt(), 0xFFD8E0F0.toInt())
    )

    private fun hash(seed: String): Int {
        var h = 0
        for (c in seed) h = (h * 31 + c.code).let { if (it > 0) it else -it }
        return h
    }

    fun gradientDrawable(context: Context, seed: String, orientation: GradientDrawable.Orientation = GradientDrawable.Orientation.TL_BR): GradientDrawable {
        val pair = GRADIENTS[hash(seed) % GRADIENTS.size]
        return GradientDrawable(orientation, pair).apply {
            cornerRadius = 18f * context.resources.displayMetrics.density
        }
    }

    fun avatarGradientDrawable(context: Context, seed: String): GradientDrawable {
        val pair = GRADIENTS[hash(seed) % GRADIENTS.size]
        return GradientDrawable(GradientDrawable.Orientation.BL_TR, pair).apply {
            shape = GradientDrawable.OVAL
        }
    }

    /** 音源品牌色（首字母色块 / 标签背景） */
    fun brandColorForSource(server: String): Int = when (server) {
        "netease" -> 0xFFE60026.toInt()
        "tencent" -> 0xFF31C27C.toInt()
        "kugou" -> 0xFF2CA2F9.toInt()
        "qishui" -> 0xFFC2410C.toInt()
        "migu" -> 0xFFFF8A00.toInt()
        "bilibili" -> 0xFFFB7299.toInt()
        "audius" -> 0xFF00C2FF.toInt()
        "radio" -> 0xFF7A63C4.toInt()
        else -> 0xFF7A63C4.toInt()
    }

    fun sourceInitial(server: String): String = when (server) {
        "netease" -> "网"
        "tencent" -> "Q"
        "kugou" -> "酷"
        "qishui" -> "汽"
        "migu" -> "咪"
        "bilibili" -> "B"
        "audius" -> "A"
        "radio" -> "台"
        else -> "音"
    }
}
// token-audit-exempt-end
