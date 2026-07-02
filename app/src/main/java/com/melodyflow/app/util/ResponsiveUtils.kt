package com.melodyflow.app.util

import android.content.Context
import android.content.res.Configuration

/**
 * 响应式布局工具（v3.0）。
 *
 * 基于 WindowManager + DisplayMetrics 提供统一的尺寸分级，
 * 替代旧 layout-land 双布局方案，让单套 ConstraintLayout + Flow 自适应。
 *
 * 分级标准（短边 dp）：
 * - compact: < 600dp（手机竖屏）
 * - medium: 600-840dp（手机横屏 / 7-9 寸平板竖屏）
 * - expanded: > 840dp（平板横屏 / 折叠屏展开）
 *
 * 这与 Material 3 WindowSizeClass 对齐。
 *
 * 实现说明：未引入 androidx.window 库（避免新增依赖），
 * 改用 resources.displayMetrics，在 API 21+ 上稳定可用。
 */
object ResponsiveUtils {

    enum class WindowSizeClass { COMPACT, MEDIUM, EXPANDED }

    /** 当前窗口的 WindowSizeClass。 */
    fun getWindowSizeClass(context: Context): WindowSizeClass {
        val metrics = context.resources.displayMetrics
        val widthDp = metrics.widthPixels / metrics.density
        val heightDp = metrics.heightPixels / metrics.density
        val smallestWidth = minOf(widthDp, heightDp)
        return when {
            smallestWidth < 600 -> WindowSizeClass.COMPACT
            smallestWidth < 840 -> WindowSizeClass.MEDIUM
            else -> WindowSizeClass.EXPANDED
        }
    }

    /** 当前是否横屏（orientation == LANDSCAPE）。 */
    fun isLandscape(context: Context): Boolean =
        context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    /** 当前是否平板（smallest width >= 600dp）。 */
    fun isTablet(context: Context): Boolean =
        getWindowSizeClass(context) != WindowSizeClass.COMPACT

    /**
     * 根据 WindowSizeClass 推荐列数（用于 Grid / Flow）。
     * - COMPACT: 1 列（竖屏列表）
     * - MEDIUM: 2 列（横屏双栏）
     * - EXPANDED: 3 列（平板三栏）
     */
    fun recommendedColumns(context: Context): Int = when (getWindowSizeClass(context)) {
        WindowSizeClass.COMPACT -> 1
        WindowSizeClass.MEDIUM -> 2
        WindowSizeClass.EXPANDED -> 3
    }

    /**
     * 根据窗口宽度推荐项目最大宽度（dp）。
     * 用于限制 COMPACT 下内容拉伸过宽（如登录页），EXPANDED 下留出两侧留白。
     */
    fun maxContentWidthDp(context: Context): Int = when (getWindowSizeClass(context)) {
        WindowSizeClass.COMPACT -> Int.MAX_VALUE  // 不限制
        WindowSizeClass.MEDIUM -> 600
        WindowSizeClass.EXPANDED -> 840
    }
}
