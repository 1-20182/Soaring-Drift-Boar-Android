package com.melodyflow.app.glass.operit

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

// ═══════════════════════════════════════════════════════════════════════════
// 2026-09-23：从 Operit 照搬的主题偏好运行时。
// `ThemePreferenceValues` 与 Operit 的 data/preferences/ThemePreferenceSnapshot.kt
// 逐字一致（容器 + withX 变更器）；`ThemePreferenceSnapshot` 仅保留**视觉子集**
// （背景 / 配色 / 状态栏 / 字体）——Operit 原版 150 个字段里其余为聊天气泡专用，音乐
// 播放器无对应物，故裁剪。字段名（key）与 Operit 完全一致，便于后续增补。
// ═══════════════════════════════════════════════════════════════════════════

/** 与 Operit UserPreferencesManager.Companion 的取值常量保持一致 */
object OperitThemeConstants {
    const val THEME_MODE_LIGHT = "light"
    const val THEME_MODE_DARK = "dark"

    const val MEDIA_TYPE_IMAGE = "image"
    const val MEDIA_TYPE_VIDEO = "video"

    const val ON_COLOR_MODE_AUTO = "auto"
    const val ON_COLOR_MODE_LIGHT = "light"
    const val ON_COLOR_MODE_DARK = "dark"

    const val FONT_TYPE_SYSTEM = "system"
    const val SYSTEM_FONT_DEFAULT = "default"
}

/** 逐字移植自 Operit ThemePreferenceSnapshot.kt 的 ThemePreferenceValues。 */
data class ThemePreferenceValues(
    val strings: Map<String, String> = emptyMap(),
    val booleans: Map<String, Boolean> = emptyMap(),
    val ints: Map<String, Int> = emptyMap(),
    val floats: Map<String, Float> = emptyMap(),
) {
    fun string(name: String): String? = strings[name]

    fun boolean(name: String): Boolean? = booleans[name]

    fun int(name: String): Int? = ints[name]

    fun float(name: String): Float? = floats[name]

    fun requiredString(name: String): String = requireNotNull(string(name))

    fun requiredBoolean(name: String): Boolean = requireNotNull(boolean(name))

    fun requiredFloat(name: String): Float = requireNotNull(float(name))

    fun withString(name: String, value: String?): ThemePreferenceValues {
        val updated = strings.toMutableMap()
        if (value == null) {
            updated.remove(name)
        } else {
            updated[name] = value
        }
        return copy(strings = updated)
    }

    fun withBoolean(name: String, value: Boolean): ThemePreferenceValues =
        copy(booleans = booleans + (name to value))

    fun withInt(name: String, value: Int?): ThemePreferenceValues {
        val updated = ints.toMutableMap()
        if (value == null) {
            updated.remove(name)
        } else {
            updated[name] = value
        }
        return copy(ints = updated)
    }

    fun withFloat(name: String, value: Float): ThemePreferenceValues =
        copy(floats = floats + (name to value))

    companion object {
        /** 视觉子集默认值。key 与 Operit 完全同名。 */
        fun defaultVisual(): ThemePreferenceValues =
            ThemePreferenceValues(
                strings = mapOf(
                    "theme_mode" to OperitThemeConstants.THEME_MODE_LIGHT,
                    "background_media_type" to OperitThemeConstants.MEDIA_TYPE_IMAGE,
                    "on_color_mode" to OperitThemeConstants.ON_COLOR_MODE_AUTO,
                    "font_type" to OperitThemeConstants.FONT_TYPE_SYSTEM,
                    "system_font_name" to OperitThemeConstants.SYSTEM_FONT_DEFAULT,
                ),
                booleans = mapOf(
                    // MelodyFlow 项目红线是「强制浅色 + 壁纸透明状态栏」，故与 Operit 的默认相反。
                    "use_system_theme" to false,
                    "use_custom_colors" to false,
                    "use_background_image" to false,
                    "video_background_muted" to true,
                    "video_background_loop" to true,
                    "use_background_blur" to false,
                    "status_bar_transparent" to true,
                    "status_bar_hidden" to false,
                    "use_custom_status_bar_color" to false,
                    "use_custom_font" to false,
                ),
                floats = mapOf(
                    "background_image_opacity" to 0.3f,
                    "background_blur_radius" to 10f,
                    "font_scale" to 1f,
                ),
            )
    }
}

/** 视觉子集快照，getter 与 Operit 同名同义。 */
data class ThemePreferenceSnapshot(
    val source: String,
    val sourceId: String? = null,
    val values: ThemePreferenceValues,
) {
    val themeMode: String get() = values.requiredString("theme_mode")
    val useSystemTheme: Boolean get() = values.requiredBoolean("use_system_theme")
    val useCustomColors: Boolean get() = values.requiredBoolean("use_custom_colors")
    val customPrimaryColor: Int? get() = values.int("custom_primary_color")
    val customSecondaryColor: Int? get() = values.int("custom_secondary_color")
    val onColorMode: String get() = values.requiredString("on_color_mode")
    val useBackgroundImage: Boolean get() = values.requiredBoolean("use_background_image")
    val backgroundImageUri: String? get() = values.string("background_image_uri")
    val backgroundMediaType: String get() = values.requiredString("background_media_type")
    val backgroundImageOpacity: Float get() = values.requiredFloat("background_image_opacity")
    val videoBackgroundMuted: Boolean get() = values.requiredBoolean("video_background_muted")
    val videoBackgroundLoop: Boolean get() = values.requiredBoolean("video_background_loop")
    val useBackgroundBlur: Boolean get() = values.requiredBoolean("use_background_blur")
    val backgroundBlurRadius: Float get() = values.requiredFloat("background_blur_radius")
    val useCustomStatusBarColor: Boolean
        get() = values.requiredBoolean("use_custom_status_bar_color")
    val customStatusBarColor: Int? get() = values.int("custom_status_bar_color")
    val statusBarTransparent: Boolean get() = values.requiredBoolean("status_bar_transparent")
    val statusBarHidden: Boolean get() = values.requiredBoolean("status_bar_hidden")
    val useCustomFont: Boolean get() = values.requiredBoolean("use_custom_font")
    val fontType: String get() = values.requiredString("font_type")
    val systemFontName: String get() = values.requiredString("system_font_name")
    val customFontPath: String? get() = values.string("custom_font_path")
    val fontScale: Float get() = values.requiredFloat("font_scale")
}

/**
 * 进程级主题偏好存储（SharedPreferences 持久化 + StateFlow 通知重组）。
 * 对应 Operit 里由 ActivePromptManager 驱动的偏好流；此处简化为单实例。
 */
object ThemePrefsStore {
    private const val PREF = "operit_theme_prefs"

    @Volatile
    private var appContext: Context? = null

    private val _snapshot =
        MutableStateFlow(
            ThemePreferenceSnapshot(
                source = "app",
                sourceId = null,
                values = ThemePreferenceValues.defaultVisual(),
            )
        )
    val snapshot: StateFlow<ThemePreferenceSnapshot> = _snapshot.asStateFlow()

    fun init(context: Context) {
        if (appContext != null) return
        val ctx = context.applicationContext
        appContext = ctx
        val sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val def = ThemePreferenceValues.defaultVisual()
        val values =
            ThemePreferenceValues(
                strings =
                    def.strings.keys.associateWith { k ->
                        sp.getString(k, def.strings[k]) ?: def.strings.getValue(k)
                    },
                booleans =
                    def.booleans.keys.associateWith { k ->
                        sp.getBoolean(k, def.booleans.getValue(k))
                    },
                ints = emptyMap(),
                floats =
                    def.floats.keys.associateWith { k ->
                        sp.getFloat(k, def.floats.getValue(k))
                    },
            )
        _snapshot.value = ThemePreferenceSnapshot(source = "app", sourceId = null, values = values)
    }

    /** 用一份变更器更新快照；自动持久化到 SharedPreferences 并通知订阅者。 */
    fun update(mutate: (ThemePreferenceValues) -> ThemePreferenceValues) {
        val next = mutate(_snapshot.value.values)
        _snapshot.value = _snapshot.value.copy(values = next)
        val ctx = appContext ?: return
        val sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
        next.strings.forEach { (k, v) -> sp.putString(k, v) }
        next.booleans.forEach { (k, v) -> sp.putBoolean(k, v) }
        next.ints.forEach { (k, v) -> sp.putInt(k, v) }
        next.floats.forEach { (k, v) -> sp.putFloat(k, v) }
        sp.apply()
    }

    fun setString(key: String, value: String?) = update { it.withString(key, value) }

    fun setBoolean(key: String, value: Boolean) = update { it.withBoolean(key, value) }

    fun setInt(key: String, value: Int?) = update { it.withInt(key, value) }

    fun setFloat(key: String, value: Float) = update { it.withFloat(key, value) }
}

/** 逐字移植自 Operit ui/theme/ThemePreferenceLocals.kt（未提供即报错）。 */
val LocalThemePreferenceSnapshot =
    compositionLocalOf<ThemePreferenceSnapshot> {
        error("LocalThemePreferenceSnapshot is not provided.")
    }

@Composable
fun rememberActiveThemePreferenceSnapshot(): ThemePreferenceSnapshot {
    val snap by ThemePrefsStore.snapshot.collectAsState()
    return snap
}
