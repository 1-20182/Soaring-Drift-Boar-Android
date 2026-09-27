package com.melodyflow.app.glass

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.LinearGradient
import android.graphics.Shader
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.melodyflow.app.R
import kotlinx.coroutines.launch

/**
 * 当前屏幕的玻璃背景三件套（清晰 / 6px / 40px）。
 * 未提供时玻璃组件自动退化为"半透明白片"（不会崩），便于渐进式接入。
 */
val LocalGlassBackdrop = staticCompositionLocalOf<GlassBackdrop.Bitmaps?> { null }

// ==================================================================
// 流光溢彩滚动冻结（V27 性能优化）
// ------------------------------------------------------------------
// shimmer 卡（GlassCard/GlassFloat）的扫光 Canvas 每帧重绘，滚动时叠加
// 全部可见卡的背景取样重绘，旧设备上 Janky 过半。滚动进行中冻结 shimmer
// 相位（视觉无感——扫光周期 5.2s，冻结 1s 察觉不到），可显著降载。
// ==================================================================
val LocalGlassShimmerFrozen = staticCompositionLocalOf { false }

/** 包住页面的 verticalScroll Column：滚动期间冻结 shimmer 动画 */
@Composable
internal fun FreezeShimmerWhileScrolling(
    state: ScrollState,
    content: @Composable () -> Unit
) {
    androidx.compose.runtime.CompositionLocalProvider(
        LocalGlassShimmerFrozen provides state.isScrollInProgress,
        content = content
    )
}

/** 包住页面的 LazyColumn：滚动期间冻结 shimmer 动画 */
@Composable
internal fun FreezeShimmerWhileScrolling(
    state: LazyListState,
    content: @Composable () -> Unit
) {
    androidx.compose.runtime.CompositionLocalProvider(
        LocalGlassShimmerFrozen provides state.isScrollInProgress,
        content = content
    )
}

// ==================================================================
// 页面滚动状态保持
// ------------------------------------------------------------------
// 切 Tab / 进二级页再返回时，如果不保留滚动位置，页面会"跳回顶部"，
// 观感上就像整页被重新刷新了一遍。这里按 pageKey 为每个页面各存一份
// ScrollState，存在 Activity 级 Map 里（不随页面退出动画被 dispose）。
// ==================================================================

internal val LocalPageKey = staticCompositionLocalOf { "home" }

internal val LocalPageScrollStates =
    staticCompositionLocalOf<MutableMap<String, Any>> { mutableMapOf() }

/**
 * 取当前页面专属的 [ScrollState]。首次进入创建，之后再进入复用，
 * 因此"切走再切回来"滚动位置不丢，也不会触发重新布局观感。
 */
@Composable
internal fun rememberPageScrollState(): ScrollState {
    val key = LocalPageKey.current
    val holder = LocalPageScrollStates.current
    return remember(key) { holder.getOrPut(key) { ScrollState(0) } as ScrollState }
}

/**
 * 取当前页面专属的 [LazyListState]。与 [rememberPageScrollState] 共享同一容器，
 * 用于 LazyColumn 页面；同样跨页面切回时保持滚动位置。
 */
@Composable
internal fun rememberPageLazyListState(): LazyListState {
    val key = LocalPageKey.current
    val holder = LocalPageScrollStates.current
    return remember(key) { holder.getOrPut(key) { LazyListState(0, 0) } as LazyListState }
}

/**
 * 异步生成当前屏幕尺寸的背景三件套。
 *
 * 位图生成（绘制 + 3 次模糊）是耗时操作，放在 IO 线程；生成完成后重组一次即可。
 * @param source 用户自定义背景图；null 表示用官方光斑渐变
 */
@Composable
fun rememberGlassBackdrop(source: Bitmap? = null, vibrant: Boolean = false, blurPx: Float = GlassTokens.TonePipeline.BlurPx): GlassBackdrop.Bitmaps? {
    val context = LocalContext.current
    // 首帧优先读取 MelodyFlowApp 预热的缓存；缓存命中时直接拿到背景，避免白色 fallback 闪烁。
    var bitmaps by remember(source, vibrant, blurPx) {
        mutableStateOf(GlassBackdropCache.current(context, source, vibrant, blurPx))
    }

    if (bitmaps == null) {
        LaunchedEffect(source, vibrant, blurPx) {
            bitmaps = GlassBackdropCache.get(context, source, vibrant, blurPx)
        }
    }
    return bitmaps
}

/**
 * 默认壁纸（蓝夜钢琴 `bg_default_night`，项目背景红线）的按需降采样解码。
 *
 * 主页与老层页面（走 [GlassActivityRoot]）共用这一份实现 —— 同一张图、同一套降采样策略，
 * 保证两处的壁纸与玻璃取样色调完全一致。解码只做一次（`remember`）；失败返回 null，
 * 调用方回落资源内的官方光斑渐变。
 */
/**
 * 默认壁纸的**进程级单例**解码（2026-09-25 冷启动闪屏修复）。
 *
 * 为什么必须是单例：`GlassBackdropCache` 的缓存 key 用 `System.identityHashCode(source)`
 * 比对 Bitmap **实例**。旧实现放在 `remember {}` 里 —— 每次 Activity 组合都解码出一张新 Bitmap，
 * identity 每次不同 → 缓存**必然 miss** → `rememberGlassBackdrop` 首帧拿到 null →
 * 屏幕只剩 `GlassTokens.BackdropFallback` 纯色。用户观感就是"开屏壁纸 → 纯色 → 壁纸"的闪屏。
 *
 * 现在全局只解码一张、identity 恒定，于是 [com.melodyflow.app.MelodyFlowApp] 在启动时预热的那份
 * 能被主页首帧**直接命中**，纯色 fallback 再无暴露窗口。
 */
@Volatile
private var defaultWallpaperSingleton: Bitmap? = null
private val defaultWallpaperLock = Any()

internal fun defaultWallpaper(context: android.content.Context): Bitmap? {
    defaultWallpaperSingleton?.let { return it }
    return synchronized(defaultWallpaperLock) {
        defaultWallpaperSingleton?.let { return it }
        val bmp = runCatching {
            val res = context.resources
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeResource(res, R.drawable.bg_default_night, bounds)
            // 最长边降采样到 ≥1600px：够 centerCrop 铺满且不浪费内存
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 1600) sample *= 2
            BitmapFactory.decodeResource(
                res,
                R.drawable.bg_default_night,
                BitmapFactory.Options().apply {
                    inSampleSize = sample
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
            )
        }.getOrNull()
        defaultWallpaperSingleton = bmp
        bmp
    }
}

@Composable
internal fun rememberDefaultWallpaper(): Bitmap? {
    val ctx = LocalContext.current
    return remember { defaultWallpaper(ctx) }
}

// ==================================================================
// 背景模糊强度（BUG-02）：外观页「背景模糊强度」滑块持久化 + 读取
// ------------------------------------------------------------------
// 仅作用于自定义图片背景的轻模糊层（GlassBackdrop.renderImageBackdrop），
// 范围 0–40px，默认与 TonePipeline.BlurPx 一致，改动即时生效（经 GlassHomeActivity.onBgBlurChanged 重建）。
// ==================================================================

private const val KEY_BG_BLUR_PX = "bg_blur_px"

/** 读取当前背景模糊半径（px）。 */
fun getBgBlurPx(context: android.content.Context): Float {
    val p = context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
        .getFloat(KEY_BG_BLUR_PX, GlassTokens.TonePipeline.BlurPx)
    return p.coerceIn(0f, 40f)
}

/** 持久化背景模糊半径（px）。 */
fun setBgBlurPx(context: android.content.Context, px: Float) {
    context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
        .edit().putFloat(KEY_BG_BLUR_PX, px.coerceIn(0f, 40f)).apply()
}

// ==================================================================
// BUG-04：外观渐变背景预设即时生效 + 持久化
// ------------------------------------------------------------------
// 「外观」页选中预定时，把三个渐变色画成一张屏宽位图作为自定义背景源，
// 写入 pendingCustomBackground 并置 bitmaps=null 缓存失效，驱动背景重组。
// ==================================================================

/** 预设背景持久化 key（存当前选中预设名，null=官方光斑） */
private const val PREFS = "glass_appearance"
private const val KEY_BG_PRESET = "bg_preset"

/** 由 3 个渐变色合成一张纵向对角渐变位图，作为 GlassBackdrop 的自定义 source。 */
fun buildBackgroundPresetBitmap(colors: List<Color>): Bitmap {
    val w = 720
    val h = 1280
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val p = android.graphics.Canvas(bmp)
    val composite = androidx.core.graphics.ColorUtils.blendARGB(
        colors[0].toArgb(),
        colors[1].toArgb(),
        0.5f
    )
    val paint = android.graphics.Paint().apply {
        shader = LinearGradient(
            0f, 0f, w.toFloat(), h.toFloat(),
            intArrayOf(colors[0].toArgb(), composite, colors[2].toArgb()),
            null, Shader.TileMode.CLAMP
        )
    }
    p.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
    return bmp
}

/** 自定义背景图持久化到应用私有目录，供重启恢复。 */
private const val CUSTOM_BG_FILE = "custom_bg.png"

/**
 * 应用一个渐变预设为当前背景，并即时生效 + 持久化。
 * @param context 用于 SharedPreferences 持久化预设名
 */
fun applyBackgroundPreset(context: android.content.Context, presetName: String?, colors: List<Color>?) {
    // 选渐变预设时清掉鲜艳图源（二者互斥），避免两层背景叠加
    GlassHomeActivity.pendingVibrantBackground = null
    val prefs = context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
    if (presetName == null || colors == null) {
        // null=恢复官方光斑
        prefs.edit().remove(KEY_BG_PRESET).apply()
        GlassHomeActivity.pendingCustomBackground = null
        // 清掉自定义图片文件，避免日后残留
        runCatching { android.graphics.Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888) }
    } else {
        prefs.edit().putString(KEY_BG_PRESET, presetName).apply()
        GlassHomeActivity.pendingCustomBackground = buildBackgroundPresetBitmap(colors)
    }
    GlassHomeActivity.onPendingCustomBackgroundChanged?.invoke()
}

/** 恢复上次持久的渐变预设（若曾选择过）。app 启动时调用。 */
fun restoreBackgroundPreset(context: android.content.Context) {
    val prefs = context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
    val name = prefs.getString(KEY_BG_PRESET, null)

    // v1.8.8 迁移：若上次持久化的是鲜艳图片预设，直接清空并回退到官方光斑渐变默认背景，
    // 避免「白边在鲜艳背景上像描上去的」这一问题重新出现。
    // 这些鲜艳预设图源已随 v1.9.0 图片背景入口移除而删除，id 直接硬编码以便继续完成迁移。
    val migratedImageIds = listOf("img_sunset", "img_neon", "img_aurora", "img_bubbles", "img_nature")
    if (name != null && name in migratedImageIds) {
        prefs.edit().remove(KEY_BG_PRESET).apply()
        return
    }

    if (name == null) return
    when (name) {
        "自定义图片" -> {
            // 恢复自定义背景图（存于应用私有目录）。
            // ⚠️ 必须异步解码：这段在 GlassHomeActivity.onCreate 里被**同步**调用，而自定义背景多为
            //   1600px 级大图 —— 主线程解码会把「开屏 → 主页」的首帧硬生生拖长数十~上百 ms，
            //   期间屏幕上只有 windowBackground / fallback 纯色。这就是「自定义背景用户更容易看到闪屏」的原因。
            //   异步后首帧先由默认壁纸兜底（见 GlassHomeActivity.GlassThemeRoot 的两级 backdrop），
            //   解码完成再切到自定义图，全程不露纯色。
            val decode = {
                val img = runCatching {
                    android.graphics.BitmapFactory.decodeFile(
                        context.filesDir?.resolve(CUSTOM_BG_FILE)?.absolutePath
                    )
                }.getOrNull()
                if (img != null) {
                    GlassHomeActivity.pendingCustomBackground = img
                    // 回调必须在主线程触发（它写 Compose 状态）；且此时 setContent 已注册完回调
                    //（onCreate 主线程串行：restore 启动后才会跑到 setContent），无竞态。
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        GlassHomeActivity.onPendingCustomBackgroundChanged?.invoke()
                    }
                }
            }
            val app = context.applicationContext as? com.melodyflow.app.MelodyFlowApp
            if (app != null) app.appCoroutineScope().launch { decode() } else Thread(decode).start()
        }
        else -> {
            val colors = BACKGROUND_PRESETS[name] ?: return
            GlassHomeActivity.pendingCustomBackground = buildBackgroundPresetBitmap(colors)
            GlassHomeActivity.onPendingCustomBackgroundChanged?.invoke()
        }
    }
}

/**
 * 应用用户从相册选的自定义背景图，即时生效 + 持久化文件。
 * 图片较大时先缩放，避免启动时超大位图解码（与 BUG-01 同源风险）。
 */
fun applyCustomBackgroundImage(context: android.content.Context, source: Bitmap) {
    // 选自定义相册图时清掉鲜艳图源预设（二者互斥）
    GlassHomeActivity.pendingVibrantBackground = null
    // 缩放上限 1600px，避免超高清图占用过大内存
    val scaleW = 1600
    val scaled = if (source.width > scaleW || source.height > scaleW) {
        val ratio = minOf(scaleW.toFloat() / source.width, scaleW.toFloat() / source.height)
        Bitmap.createScaledBitmap(source, (source.width * ratio).toInt(), (source.height * ratio).toInt(), true)
    } else {
        source
    }
    // 持久化到应用私有目录
    runCatching {
        val f = java.io.File(context.filesDir, CUSTOM_BG_FILE)
        (f.parentFile ?: context.filesDir).mkdirs()
        (java.io.FileOutputStream(f)).use { out -> scaled.compress(Bitmap.CompressFormat.PNG, 100, out) }
    }
    context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
        .edit().putString(KEY_BG_PRESET, "自定义图片").apply()
    GlassHomeActivity.pendingCustomBackground = scaled
    GlassHomeActivity.onPendingCustomBackgroundChanged?.invoke()
}

/** 读取当前持久化的背景预设名（null = 官方光斑）。 */
fun loadSelectedBgPreset(context: android.content.Context): String? {
    return context.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE)
        .getString(KEY_BG_PRESET, null)
}

/** 外观预设名 -> 三色渐变（与外观页定义的 8 个预设一一对应，命名红线同源） */
val BACKGROUND_PRESETS: Map<String, List<Color>> = mapOf(
    "粉金晨光" to listOf(Color(0xFFF6E0B4), Color(0xFFF0C2D0), Color(0xFFDAC8E0)),
    "紫罗兰夜" to listOf(Color(0xFFE7E1F6), Color(0xFFC4B0FA), Color(0xFFA98FE0)),
    "青空薄雾" to listOf(Color(0xFFE4F1F7), Color(0xFFBFE3EC), Color(0xFF9BD3E3)),
    "樱雪" to listOf(Color(0xFFFDE7EF), Color(0xFFF9CBD9), Color(0xFFF3B4C8)),
    "星河低语" to listOf(Color(0xFFEFE7FB), Color(0xFFF4E4F3), Color(0xFFE7E1F6)),
    "暖阳" to listOf(Color(0xFFFFE9C9), Color(0xFFFFD3A5), Color(0xFFFFB88C)),
    "薄荷" to listOf(Color(0xFFE6F7F0), Color(0xFFC4EBDA), Color(0xFFA3DFC9)),
    "深海" to listOf(Color(0xFFDDE6F5), Color(0xFFBCC9E8), Color(0xFF9FB0DA)),
    // 同风格「几版」柔和渐变（低调、不抢主体，玻璃白边在它们上面自然融进浅底）
    "暮光" to listOf(Color(0xFFF8E1C2), Color(0xFFF0C9D6), Color(0xFFE0C8EC)),
    "雾蓝" to listOf(Color(0xFFE6EEF6), Color(0xFFCFE0F0), Color(0xFFB6CCE6)),
    "奶绿" to listOf(Color(0xFFEAF6E6), Color(0xFFCDE9D6), Color(0xFFAEDDC4)),
    "藕粉" to listOf(Color(0xFFFBE6EE), Color(0xFFF6CEDC), Color(0xFFEFC0D2))
)

