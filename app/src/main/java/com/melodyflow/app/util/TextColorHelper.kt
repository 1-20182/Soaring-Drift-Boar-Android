package com.melodyflow.app.util

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.view.View
import android.widget.TextView
import androidx.annotation.ColorInt
import androidx.core.content.ContextCompat
import com.melodyflow.app.R
import kotlin.math.pow

/**
 * ponytail: 根据背景亮度自动计算对比色，确保深色/浅色主题切换后字体可读。
 * 天花板：只用亮度公式（WCAG 对比度更精确但需要二次计算），90% 场景够用。
 * 升级路径：完整 WCAG 2.1 对比度算法。
 */
object TextColorHelper {

    /** 计算颜色亮度（0~1，>0.5 为浅色） */
    fun luminance(@ColorInt color: Int): Double {
        val r = Color.red(color) / 255.0
        val g = Color.green(color) / 255.0
        val b = Color.blue(color) / 255.0
        // sRGB 相对亮度
        val sr = if (r <= 0.03928) r / 12.92 else ((r + 0.055) / 1.055).pow(2.4)
        val sg = if (g <= 0.03928) g / 12.92 else ((g + 0.055) / 1.055).pow(2.4)
        val sb = if (b <= 0.03928) b / 12.92 else ((b + 0.055) / 1.055).pow(2.4)
        return 0.2126 * sr + 0.7152 * sg + 0.0722 * sb
    }

    /** 背景浅色 → 深色文字；背景深色 → 浅色文字（令牌不随夜间主题翻转） */
    @ColorInt
    fun contrastTextColor(context: Context, @ColorInt bgColor: Int): Int {
        return if (luminance(bgColor) > 0.35) ContextCompat.getColor(context, R.color.contrast_ink)
        else ContextCompat.getColor(context, R.color.overlay_text_bright)
    }

    /** 次要文字色（对比度降低但仍然可读，WCAG AA ≥4.5:1） */
    @ColorInt
    fun contrastSecondaryColor(context: Context, @ColorInt bgColor: Int): Int {
        return if (luminance(bgColor) > 0.35) ContextCompat.getColor(context, R.color.contrast_ink_sub)
        else ContextCompat.getColor(context, R.color.overlay_text_soft)
    }

    /** 从 View 背景提取颜色并设置对比文字色 */
    fun applyContrastText(textView: TextView, @ColorInt bgColor: Int) {
        textView.setTextColor(contrastTextColor(textView.context, bgColor))
    }

    /** 从 View 背景提取颜色并自动设置对比文字色 */
    fun applyContrastText(textView: TextView, view: View) {
        val bgColor = extractBackgroundColor(view) ?: return
        textView.setTextColor(contrastTextColor(textView.context, bgColor))
    }

    /** 从 View 背景提取颜色 */
    @ColorInt
    private fun extractBackgroundColor(view: View): Int? {
        val bg: Drawable? = view.background
        return when (bg) {
            is ColorDrawable -> bg.color
            else -> null
        }
    }

}

