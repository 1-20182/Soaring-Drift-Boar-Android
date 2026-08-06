package com.melodyflow.app.util

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.bumptech.glide.Glide
import java.io.File

/**
 * ponytail: 自定义背景管理 — 支持渐变预设 + 自定义图片。
 * PlayerActivity 排除（有自己的 GalaxySurfaceView 背景系统）。
 * 文字对比色：基于每个卡片/容器的实际背景色自动调整，确保 WCAG AA 可读。
 */
object BackgroundManager {

    private const val PREFS_NAME = "MelodyFlow"

    /** ponytail: 热更换标记——设为 true 后，所有 Activity 在 onResume 时检测到并刷新背景 */
    @Volatile
    var pendingUpdate = false
    private const val KEY_GRADIENT_START = "gradient_start"
    private const val KEY_GRADIENT_END = "gradient_end"
    private const val BG_FILENAME = "custom_background.jpg"

    fun applyToActivity(activity: Activity) {
        // PlayerActivity 排除 — 它有自己的 GalaxySurfaceView 背景系统
        if (activity is com.melodyflow.app.ui.PlayerActivity) return

        val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
        val prefs = activity.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val gradientStart = prefs.getInt(KEY_GRADIENT_START, 0)
        val gradientEnd = prefs.getInt(KEY_GRADIENT_END, 0)
        val bgFile = File(activity.filesDir, BG_FILENAME)

        val hasCustomBg = bgFile.exists() || (gradientStart != 0 && gradientEnd != 0)
        val isDark = isNightMode(activity)

        if (hasCustomBg) {
            // ponytail: 清除 Window 背景（theme 的 windowBackground 通常是白色/浅色不透明）
            activity.window.setBackgroundDrawable(null)
            // 系统导航栏变透明——沉浸式体验
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.LOLLIPOP) {
                activity.window.navigationBarColor = android.graphics.Color.TRANSPARENT
            }
            // 清除 content 第一层子 View（inflate 出的根布局）的背景
            if (content.childCount > 0) {
                val rootChild = content.getChildAt(0)
                rootChild.background = null
                clearIntermediateBackgrounds(rootChild, isDark)
            }
        }

        if (bgFile.exists()) {
            applyImageBackground(activity, content, bgFile)
        } else if (gradientStart != 0 && gradientEnd != 0) {
            applyGradientBackground(activity, content, gradientStart, gradientEnd)
        }

        // ponytail: 延迟执行——onCreate 时 Fragment/ViewPager 子 View 尚未创建，
        // 必须等 post 回调里再跑一次清除 + 文字对比度
        // 只在 post 中执行一次，避免同步+异步双重调用导致文字闪烁
        content.post {
            if (hasCustomBg && content.childCount > 0) {
                clearIntermediateBackgrounds(content.getChildAt(0), isDark)
            }
            applyContrastToAllTexts(content)
        }
    }

    /**
     * ponytail: 递归处理 View 树——中间容器清背景，视觉组件改半透明毛玻璃。
     * 自定义背景开启时：
     * - 中间容器（Fragment 根 View、ScrollView、LinearLayout 等）→ background = null
     * - 卡片 → 半透明毛玻璃色（保留圆角描边，80% surface + 20% 透出背景）
     * - Toolbar → 半透明毛玻璃
     * - BottomNav → 半透明毛玻璃
     * - 按钮/输入框/Chip/Switch/TabLayout → 保留原背景不动
     *
     * 毛玻璃双层功效：(1) 视觉层次——卡片浮在背景上而非消失 (2) 文字可读——
     * 半透明色底比直接在花哨背景上写文字对比度高得多。
     */
    private fun clearIntermediateBackgrounds(view: View, isDark: Boolean) {
        // 非容器直接跳过（TextView、ImageView 等叶子节点）
        if (view !is ViewGroup) return

        // ---- 特殊处理的视觉组件 ----

        // MaterialCardView → 半透明毛玻璃（保留圆角和描边）
        if (view is com.google.android.material.card.MaterialCardView) {
            val glassColor = if (isDark) 0xCC0E0E18.toInt() else 0xCCF3EDF7.toInt()
            view.setCardBackgroundColor(glassColor)
            for (i in 0 until view.childCount) {
                clearIntermediateBackgrounds(view.getChildAt(i), isDark)
            }
            return
        }

        // Toolbar → 半透明毛玻璃
        if (view is com.google.android.material.appbar.MaterialToolbar) {
            val glassColor = if (isDark) 0xCC0E0E18.toInt() else 0xCCF3EDF7.toInt()
            view.setBackgroundColor(glassColor)
            for (i in 0 until view.childCount) {
                clearIntermediateBackgrounds(view.getChildAt(i), isDark)
            }
            return
        }

        // BottomNavigationView → 半透明毛玻璃
        if (view is com.google.android.material.bottomnavigation.BottomNavigationView) {
            val glassColor = if (isDark) 0xCC0E0E18.toInt() else 0xCCF3EDF7.toInt()
            view.setBackgroundColor(glassColor)
            for (i in 0 until view.childCount) {
                clearIntermediateBackgrounds(view.getChildAt(i), isDark)
            }
            return
        }

        // ---- 保留原背景不动的小组件 ----
        val keepOriginal = view is com.google.android.material.chip.Chip ||
                view is com.google.android.material.button.MaterialButton ||
                view is com.google.android.material.textfield.TextInputLayout ||
                view is com.google.android.material.switchmaterial.SwitchMaterial ||
                view is com.google.android.material.tabs.TabLayout ||
                view is com.google.android.material.imageview.ShapeableImageView

        if (!keepOriginal) {
            // 所有非视觉组件的 ViewGroup 都清除背景——包括 Fragment 根 View
            view.background = null
        }

        // 递归子 View
        for (i in 0 until view.childCount) {
            clearIntermediateBackgrounds(view.getChildAt(i), isDark)
        }
    }

    private fun applyImageBackground(activity: Activity, content: ViewGroup, bgFile: File) {
        val isDark = isNightMode(activity)
        val screenW = activity.resources.displayMetrics.widthPixels
        val screenH = activity.resources.displayMetrics.heightPixels

        // ponytail: 用 IO 线程手动解码 + centerCrop，避免 Glide CustomTarget
        // 不支持 centerCrop 的问题（CustomTarget 无 View 尺寸，centerCrop 实际无效）
        Thread {
            try {
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(bgFile.absolutePath, opts)
                val imgW = opts.outWidth
                val imgH = opts.outHeight

                // 计算 inSampleSize（降采样，减少内存）
                val maxDim = maxOf(screenW, screenH)
                var sampleSize = 1
                while (imgW / (sampleSize * 2) >= maxDim && imgH / (sampleSize * 2) >= maxDim) {
                    sampleSize *= 2
                }
                val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
                val bmp = BitmapFactory.decodeFile(bgFile.absolutePath, decodeOpts) ?: return@Thread

                // centerCrop：缩放 + 居中裁剪到屏幕尺寸
                val scaled = centerCropBitmap(bmp, screenW, screenH)

                activity.runOnUiThread {
                    try {
                        val drawable = BitmapDrawable(activity.resources, scaled)
                        if (isDark) {
                            // 暗色模式：图片 + 60% 黑色叠加，确保文字可读
                            val overlay = GradientDrawable(
                                GradientDrawable.Orientation.TOP_BOTTOM,
                                intArrayOf(0x99000000.toInt(), 0x99000000.toInt())
                            )
                            content.background = android.graphics.drawable.LayerDrawable(
                                arrayOf(drawable, overlay)
                            )
                        } else {
                            content.background = drawable
                        }
                        applyContrastToAllTexts(content)
                    } catch (_: Exception) { }
                }
            } catch (_: Exception) {
                // 回退：Glide 方式（可能不 centerCrop，但至少有图）
                try {
                    Glide.with(activity.applicationContext)
                        .load(bgFile)
                        .override(screenW, screenH)
                        .centerCrop()
                        .into(object : com.bumptech.glide.request.target.CustomTarget<android.graphics.drawable.Drawable>() {
                            override fun onResourceReady(
                                resource: android.graphics.drawable.Drawable,
                                transition: com.bumptech.glide.request.transition.Transition<in android.graphics.drawable.Drawable>?
                            ) {
                                if (isDark) {
                                    val overlay = GradientDrawable(
                                        GradientDrawable.Orientation.TOP_BOTTOM,
                                        intArrayOf(0x99000000.toInt(), 0x99000000.toInt())
                                    )
                                    content.background = android.graphics.drawable.LayerDrawable(
                                        arrayOf(resource, overlay)
                                    )
                                } else {
                                    content.background = resource
                                }
                                applyContrastToAllTexts(content)
                            }
                            override fun onLoadCleared(placeholder: android.graphics.drawable.Drawable?) {
                                content.background = null
                            }
                        })
                } catch (_: Exception) { }
            }
        }.start()
    }

    private fun applyGradientBackground(activity: Activity, content: ViewGroup, start: Int, end: Int) {
        val isDark = isNightMode(activity)
        val gradient = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(start, end)
        )
        if (isDark) {
            val overlay = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0x66000000.toInt(), 0x66000000.toInt())
            )
            content.background = android.graphics.drawable.LayerDrawable(
                arrayOf(gradient, overlay)
            )
        } else {
            content.background = gradient
        }
        applyContrastToAllTexts(content)
    }

    /**
     * ponytail: 手动实现 centerCrop——将 Bitmap 等比缩放到覆盖 target 尺寸，然后居中裁剪。
     * 比 Glide CustomTarget+centerCrop 可靠（后者无 View 尺寸信息时裁剪失效）。
     */
    private fun centerCropBitmap(src: Bitmap, targetW: Int, targetH: Int): Bitmap {
        val scale = maxOf(
            targetW.toFloat() / src.width,
            targetH.toFloat() / src.height
        )

        val matrix = Matrix().apply { setScale(scale, scale) }
        val cropped = Bitmap.createBitmap(
            src, 
            (src.width - targetW / scale).toInt() / 2,
            (src.height - targetH / scale).toInt() / 2,
            (targetW / scale).toInt().coerceAtMost(src.width),
            (targetH / scale).toInt().coerceAtMost(src.height),
            matrix, true
        )
        return cropped
    }

    fun updateForDarkMode(activity: Activity) {
        applyToActivity(activity)
    }

    /** 重新应用文字对比色 + 清除遮挡（供 onResume 等场景调用，Fragment 切换后新 View 可能有背景） */
    fun reapplyTextContrast(activity: Activity) {
        if (activity is com.melodyflow.app.ui.PlayerActivity) return
        val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
        val prefs = activity.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val hasCustomBg = File(activity.filesDir, BG_FILENAME).exists() ||
                (prefs.getInt(KEY_GRADIENT_START, 0) != 0 && prefs.getInt(KEY_GRADIENT_END, 0) != 0)
        val isDark = isNightMode(activity)
        content.post {
            if (hasCustomBg && content.childCount > 0) {
                clearIntermediateBackgrounds(content.getChildAt(0), isDark)
            }
            applyContrastToAllTexts(content)
        }
    }

    /** 检查 pendingUpdate 并刷新；供 Activity.onResume 调用 */
    fun applyIfPending(activity: Activity) {
        if (pendingUpdate) {
            pendingUpdate = false
            applyToActivity(activity)
        }
    }

    // ---- helpers ----

    private fun isNightMode(activity: Activity): Boolean {
        return when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R ->
                activity.resources.configuration.isNightModeActive
            else -> (activity.resources.configuration.uiMode and
                Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
        }
    }

    /**
     * ponytail: 递归遍历 View 树，基于每个卡片/容器的实际背景色设置文字对比色。
     * 策略：找到有背景色的 ViewGroup（卡片），对其内部的 TextView 按层级设置对比色。
     * 主文字(textSize >= 14sp)用 contrastTextColor，辅助文字用 contrastSecondaryColor。
     */
    private fun applyContrastToAllTexts(root: View) {
        resolveTextColors(root, null)
    }

    /**
     * 递归处理：
     * - 如果当前 View 有实色背景（不透明），用该背景色作为后续 TextView 的参考
     * - 如果当前 View 是 TextView，用最近的父级背景色设置对比色
     * - ponytail: 半透明/渐变背景不向下传递——它们通常是装饰性的，
     *   实际内容区的背景由 GlassCard 等实色卡片提供
     */
    private fun resolveTextColors(view: View, parentBgColor: Int?) {
        val ownBg = extractBgColor(view)
        // 只在有实色不透明背景时才更新 bgColor；半透明/渐变不传递
        val bgColor = if (ownBg != null && isOpaqueBackground(view)) ownBg else parentBgColor

        if (view is TextView && bgColor != null) {
            val currentColor = view.currentTextColor
            val contrastPrimary = TextColorHelper.contrastTextColor(bgColor)
            val contrastSecondary = TextColorHelper.contrastSecondaryColor(bgColor)

            val currentLum = TextColorHelper.luminance(currentColor)
            val bgLum = TextColorHelper.luminance(bgColor)
            val ratio = contrastRatio(currentLum, bgLum)

            if (ratio < 3.0) {
                val targetColor = if (view.textSize < 14f * view.resources.displayMetrics.scaledDensity) contrastSecondary else contrastPrimary
                // ponytail: 避免反复 setTextColor 同一颜色导致 marquee 重置/文字闪烁
                if (view.currentTextColor != targetColor) {
                    view.setTextColor(targetColor)
                }
            } else if (ratio < 4.5 && view.textSize >= 14f * view.resources.displayMetrics.scaledDensity) {
                if (view.currentTextColor != contrastPrimary) {
                    view.setTextColor(contrastPrimary)
                }
            }
        }

        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                resolveTextColors(view.getChildAt(i), bgColor)
            }
        }
    }

    /** WCAG 对比度计算 */
    private fun contrastRatio(l1: Double, l2: Double): Double {
        val lighter = maxOf(l1, l2)
        val darker = minOf(l1, l2)
        return (lighter + 0.05) / (darker + 0.05)
    }

    /**
     * ponytail: 判断 View 的背景是否为不透明实色（可安全用于文字对比度计算）。
     * 半透明渐变、LayerDrawable 叠加等装饰性背景不应向下传递。
     */
    private fun isOpaqueBackground(view: View): Boolean {
        val bg = view.background ?: return false
        return when (bg) {
            is android.graphics.drawable.ColorDrawable -> bg.alpha == 255
            is android.graphics.drawable.GradientDrawable -> false
            is android.graphics.drawable.LayerDrawable -> false
            else -> false
        }
    }

    private fun extractBgColor(view: View): Int? {
        val bg = view.background ?: return null
        return try {
            val raw = resolveRawBgColor(bg)
            if (raw == null) return null
            val uiMode = view.context?.resources?.configuration?.uiMode ?: 0
            val isDark = (uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
            blendAlphaToSolid(raw, isDark)
        } catch (_: Exception) { null }
    }

    /** 提取 Drawable 的原始颜色（不考虑 alpha） */
    private fun resolveRawBgColor(bg: android.graphics.drawable.Drawable): Int? {
        return when (bg) {
            is android.graphics.drawable.ColorDrawable -> bg.color
            is android.graphics.drawable.GradientDrawable -> {
                val colors = bg.colors ?: return null
                if (colors.isNotEmpty()) colors[0] else null
            }
            is android.graphics.drawable.LayerDrawable -> {
                if (bg.numberOfLayers > 0) {
                    val base = bg.getDrawable(0)
                    when (base) {
                        is android.graphics.drawable.ColorDrawable -> base.color
                        is android.graphics.drawable.GradientDrawable -> base.colors?.firstOrNull()
                        else -> null
                    }
                } else null
            }
            else -> null
        }
    }

    /**
     * ponytail: 半透明色混合到基底上，得到等效实色。
     * 暗色模式基底=黑(0,0,0)；浅色模式基底=白(255,255,255)。
     */
    private fun blendAlphaToSolid(color: Int, isDark: Boolean): Int {
        val alpha = (color ushr 24) and 0xFF
        if (alpha == 0xFF) return color
        val a = alpha / 255.0
        val rSrc = (color ushr 16) and 0xFF
        val gSrc = (color ushr 8) and 0xFF
        val bSrc = color and 0xFF
        val baseR = if (isDark) 0 else 255
        val baseG = if (isDark) 0 else 255
        val baseB = if (isDark) 0 else 255
        val r = (rSrc * a + baseR * (1.0 - a)).toInt()
        val g = (gSrc * a + baseG * (1.0 - a)).toInt()
        val b = (bSrc * a + baseB * (1.0 - a)).toInt()
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }
}
