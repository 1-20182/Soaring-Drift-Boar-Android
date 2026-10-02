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
import androidx.core.content.ContextCompat
import com.bumptech.glide.Glide
import com.melodyflow.app.R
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
    /**
     * 当前选中的官方背景预设 id（如 pinkgold / peach …）；为空时用主题默认粉金渐变。
     * 设计稿 03-TOKENS §4：SharedPreferences 存 preset id（非完整渐变串），键名统一为 mf-bg。
     */
    private const val KEY_BG_PRESET = "mf-bg"
    /** 兼容旧版 2 色 / 3 色自定义渐变存储 */
    private const val KEY_GRADIENT_START = "gradient_start"
    private const val KEY_GRADIENT_MID = "gradient_mid"
    private const val KEY_GRADIENT_END = "gradient_end"
    private const val BG_FILENAME = "custom_background.jpg"

    /** 官方背景预设（设计稿 03-TOKENS §4）：三停 180deg 竖向渐变，低饱和 pastel */
    data class BgPreset(val id: String, val name: String, val start: Int, val mid: Int, val end: Int)

    // token-audit-exempt-begin 内容数据：8 套官方背景预设三停色（同 colors.xml mf_bg_*）
    val BG_PRESETS: List<BgPreset> = listOf(
        BgPreset("pinkgold", "粉金极光", 0xFFffe2b0.toInt(), 0xFFd4b3ff.toInt(), 0xFFb6ecff.toInt()),
        BgPreset("peach",    "蜜桃", 0xFFFFE0C2.toInt(), 0xFFFBC9C2.toInt(), 0xFFF3CFE0.toInt()),
        BgPreset("mist",     "晨雾", 0xFFD6E4F0.toInt(), 0xFFE8DDF0.toInt(), 0xFFF0E6E8.toInt()),
        BgPreset("mint",     "薄荷", 0xFFD5F0E0.toInt(), 0xFFCDEAF0.toInt(), 0xFFE0EAF0.toInt()),
        BgPreset("twilight", "暮光", 0xFFC9C2F0.toInt(), 0xFFD8C2E8.toInt(), 0xFFE8D2DE.toInt()),
        BgPreset("amber",    "琥珀", 0xFFF5E0A8.toInt(), 0xFFF0D2B0.toInt(), 0xFFE9CBD8.toInt()),
        BgPreset("rose",     "雾粉", 0xFFF0D8DE.toInt(), 0xFFECD8E8.toInt(), 0xFFE4DCEE.toInt()),
        BgPreset("cloud",    "云白", 0xFFFFFFFF.toInt(), 0xFFFBFAFC.toInt(), 0xFFF2F1F6.toInt())
    )
    // token-audit-exempt-end
    const val DEFAULT_PRESET_ID = "pinkgold"
    fun getPreset(id: String): BgPreset = BG_PRESETS.firstOrNull { it.id == id } ?: BG_PRESETS[0]

    /** ponytail: 当前预设的不透明三停渐变。二级页宿主用它盖住一级界面，圆形扩散进入时环外吃到同款渐变，
     *  杜绝「二级界面和一级界面混在一起」。与 SecondaryFragment 根的渐变一致，转场无缝。 */
    fun opaquePreset(ctx: Context): GradientDrawable {
        val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val id = prefs.getString(KEY_BG_PRESET, null) ?: DEFAULT_PRESET_ID
        val p = getPreset(id)
        return GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(p.start, p.mid, p.end)
        )
    }

    fun applyToActivity(activity: Activity) {
        val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
        val prefs = activity.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val bgFile = File(activity.filesDir, BG_FILENAME)
        val presetId = prefs.getString(KEY_BG_PRESET, null)
        val hasPreset = presetId != null
        val hasLegacy = prefs.getInt(KEY_GRADIENT_START, 0) != 0 && prefs.getInt(KEY_GRADIENT_END, 0) != 0
        val isDark = isNightMode(activity)

        // 默认态（无预设/无自定义）：不覆盖 content，让主题 windowBackground（粉金三停渐变）透出
        val isDefault = !bgFile.exists() && !hasPreset && !hasLegacy
        if (!isDefault) {
            // 自定义/预设背景：清空 Window 背景避免与内容层叠加
            activity.window.setBackgroundDrawable(null)
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.LOLLIPOP) {
                activity.window.navigationBarColor = android.graphics.Color.TRANSPARENT
            }
        }

        when {
            bgFile.exists() -> applyImageBackground(activity, content, bgFile)
            hasPreset -> {
                val p = getPreset(presetId!!)
                applyGradientBackground(activity, content, p.start, p.mid, p.end)
            }
            hasLegacy -> {
                val s = prefs.getInt(KEY_GRADIENT_START, 0)
                val m = prefs.getInt(KEY_GRADIENT_MID, s)
                val e = prefs.getInt(KEY_GRADIENT_END, 0)
                applyGradientBackground(activity, content, s, m, e)
            }
            else -> {
                // 默认：content 透明，露出主题粉金渐变
                content.background = null
            }
        }

        // ponytail: 延迟执行——onCreate 时 Fragment/ViewPager 子 View 尚未创建，
        // 必须等 post 回调里再跑一次清除（保证渐变不被父布局不透明背景挡住）+ 文字对比度
        // 只在 post 中执行一次，避免同步+异步双重调用导致文字闪烁。
        // 2026-09-26：默认态保护播放页根背景（原为 bg_player_portrait 位图资产；
        // 2026-09-29 该底图已换成纯白 @color/player_bg_white）——根 View 背景是刻意设置的
        // 播放页底色，不能被下方「中间容器清底」误杀，否则会露出主题兜底（用户看到的"黑黑的"）。
        // 2026-09-29 注意：现在是 ColorDrawable（不是 GradientDrawable），保护逻辑同样必需。有自定义背景时仍清。
        content.post {
            if (content.childCount > 0) {
                clearIntermediateBackgrounds(
                    content.getChildAt(0), isDark,
                    protectedRootId = if (isDefault) R.id.rootLayout else View.NO_ID
                )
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
    private fun clearIntermediateBackgrounds(view: View, isDark: Boolean, protectedRootId: Int = View.NO_ID) {
        // 受保护的根节点（播放页 rootLayout）：其背景是刻意的资产底图，绝不清空
        if (protectedRootId != View.NO_ID && view.id == protectedRootId) return
        // ⑥ 关键修复：二级页宿主（R.id.secondaryHost）及其整棵子树（SecondaryFragment 视图）
        // 背景由「宿主 opaquePreset + 根 applyTo」显式注入不透明渐变，绝不能参与「中间容器清背景」逻辑，
        // 否则二级页会变透明、透出一级界面（「二级混一级」重叠）。直接跳过该子树，保留其不透明背景。
        if (view.id == com.melodyflow.app.R.id.secondaryHost) return
        // 非容器直接跳过（TextView、ImageView 等叶子节点）
        if (view !is ViewGroup) return

        // LGA 玻璃可视面守卫（2026-09 三 Tab 壳重构）：圆角渐变/玻璃卡是刻意绘制的表面，
        // 不得当「中间容器」清底；触摸涟漪容器同理。其余容器维持原清底行为。
        when (view.background) {
            is android.graphics.drawable.GradientDrawable, is android.graphics.drawable.RippleDrawable -> return
        }

        // ---- 特殊处理的视觉组件 ----

        // MaterialCardView → 半透明毛玻璃（保留圆角和描边）
        if (view is com.google.android.material.card.MaterialCardView) {
            val glassColor = if (isDark) ContextCompat.getColor(view.context, R.color.bg_glass_dark) else ContextCompat.getColor(view.context, R.color.bg_glass_light)
            view.setCardBackgroundColor(glassColor)
            for (i in 0 until view.childCount) {
                clearIntermediateBackgrounds(view.getChildAt(i), isDark, protectedRootId)
            }
            return
        }

        // Toolbar → 半透明毛玻璃
        if (view is com.google.android.material.appbar.MaterialToolbar) {
            val glassColor = if (isDark) ContextCompat.getColor(view.context, R.color.bg_glass_dark) else ContextCompat.getColor(view.context, R.color.bg_glass_light)
            view.setBackgroundColor(glassColor)
            for (i in 0 until view.childCount) {
                clearIntermediateBackgrounds(view.getChildAt(i), isDark, protectedRootId)
            }
            return
        }

        // BottomNavigationView → 保留 XML 里 bg_bottom_nav_pill 的圆角玻璃浮条。
        // ponytail: 之前直接 setBackgroundColor 平铺成方块色，覆盖了 30dp 圆角 —— 这是底部标签栏尖角的根因。
        if (view is com.google.android.material.bottomnavigation.BottomNavigationView) {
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
            clearIntermediateBackgrounds(view.getChildAt(i), isDark, protectedRootId)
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
                                intArrayOf(ContextCompat.getColor(activity, R.color.overlay_scrim_strong), ContextCompat.getColor(activity, R.color.overlay_scrim_strong))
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
                                        intArrayOf(ContextCompat.getColor(activity, R.color.overlay_scrim_strong), ContextCompat.getColor(activity, R.color.overlay_scrim_strong))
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

    private fun applyGradientBackground(activity: Activity, content: ViewGroup, start: Int, mid: Int, end: Int) {
        val isDark = isNightMode(activity)
        // 设计稿 03-TOKENS §4：三停 180deg 竖向渐变（TOP_BOTTOM = 180deg）
        val gradient = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(start, mid, end)
        )
        if (isDark) {
            val overlay = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(ContextCompat.getColor(activity, R.color.overlay_scrim_mid), ContextCompat.getColor(activity, R.color.overlay_scrim_mid))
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
        val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
        val prefs = activity.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val hasCustomBg = File(activity.filesDir, BG_FILENAME).exists() ||
                prefs.getString(KEY_BG_PRESET, null) != null ||
                (prefs.getInt(KEY_GRADIENT_START, 0) != 0 && prefs.getInt(KEY_GRADIENT_END, 0) != 0)
        val isDark = isNightMode(activity)
        content.post {
            if (content.childCount > 0) {
                // 与 applyToActivity 同规则：无自定义背景时保护播放页根底图
                clearIntermediateBackgrounds(
                    content.getChildAt(0), isDark,
                    protectedRootId = if (!hasCustomBg) R.id.rootLayout else View.NO_ID
                )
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

    /**
     * ponytail/kou：把三停渐变预设直接画到任意 View（如二级页 Fragment 根），
     * 使其「透明吃 --app-bg」。供 SecondaryFragment 根布局使用，监听 BACKGROUND_CHANGED 后重绘。
     * 不走 Activity content 路径，不影响主 Activity 背景。
     */
    @JvmOverloads
    fun applyTo(rootView: View, presetId: String? = null) {
        val ctx = rootView.context ?: return
        val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val id = presetId ?: prefs.getString(KEY_BG_PRESET, null) ?: DEFAULT_PRESET_ID
        val p = getPreset(id)
        val isDark = isNightMode(ctx as Activity)
        val gradient = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(p.start, p.mid, p.end)
        )
        if (isDark) {
            val overlay = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(ContextCompat.getColor(ctx, R.color.overlay_scrim_mid), ContextCompat.getColor(ctx, R.color.overlay_scrim_mid))
            )
            rootView.background = android.graphics.drawable.LayerDrawable(
                arrayOf(gradient, overlay)
            )
        } else {
            rootView.background = gradient
        }
        applyContrastToAllTexts(rootView)
    }

    // ---- 官方背景预设持久化（设计稿 03-TOKENS §4：存 preset id，非完整渐变串） ----

    /** 选中并持久化一个官方预设（热更换由调用方置 pendingUpdate + applyToActivity 完成） */
    fun setPreset(context: Context, id: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().apply {
            putString(KEY_BG_PRESET, id)
            remove(KEY_GRADIENT_START); remove(KEY_GRADIENT_MID); remove(KEY_GRADIENT_END)
            apply()
        }
    }

    /** 当前预设 id（无选择时回退默认粉金） */
    fun getPresetId(context: Context): String {
        val p = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_BG_PRESET, null)
        return p ?: DEFAULT_PRESET_ID
    }

    /** 清除预设，恢复主题默认粉金渐变 */
    fun clearPreset(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().apply {
            remove(KEY_BG_PRESET); remove(KEY_GRADIENT_START); remove(KEY_GRADIENT_MID); remove(KEY_GRADIENT_END)
            apply()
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
        // 2026-09-30：沉浸覆盖层整棵子树跳过（用户报「点进沉浸模式歌词是黑的」）。
        // 该层自带深色设计底（bg_immersive_right 深酒红渐变 + 封面切片），浅字/品牌粉是刻意取值；
        // 而本函数按「最近的不透明背景色」算对比度，沉浸层的渐变背景被 isOpaqueBackground()
        // 判为非不透明 → 父级 rootLayout 的纯白底(player_bg_white)一路继承进来 →
        // 粉字(#EC4899)/浅字被当成「白底上的低对比字」改写成 contrast_ink(#1D1B20) →
        // 深酒红底上出现黑歌词、黑歌名、黑「退出沉浸」。该层文字色改由
        // PlayerActivity.applyImmersiveTextColors() 显式维持，不参与自动对比。
        if (view.id == com.melodyflow.app.R.id.immersiveOverlay) return
        val ownBg = extractBgColor(view)
        // 只在有实色不透明背景时才更新 bgColor；半透明/渐变不传递
        val bgColor = if (ownBg != null && isOpaqueBackground(view)) ownBg else parentBgColor

        if (view is TextView && bgColor != null) {
            val currentColor = view.currentTextColor
            val contrastPrimary = TextColorHelper.contrastTextColor(view.context, bgColor)
            val contrastSecondary = TextColorHelper.contrastSecondaryColor(view.context, bgColor)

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
                // ponytail: getColors() 为 API24+，Android 6/5 上调用即 NoSuchMethodError；低版本回退 null（走默认色）
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) null
                else {
                    val colors = bg.colors ?: return null
                    if (colors.isNotEmpty()) colors[0] else null
                }
            }
            is android.graphics.drawable.LayerDrawable -> {
                if (bg.numberOfLayers > 0) {
                    val base = bg.getDrawable(0)
                    when (base) {
                        is android.graphics.drawable.ColorDrawable -> base.color
                        is android.graphics.drawable.GradientDrawable -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) base.colors?.firstOrNull() else null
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
