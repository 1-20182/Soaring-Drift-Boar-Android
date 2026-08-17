package com.melodyflow.app.util

import android.content.Context
import android.graphics.Typeface
import android.util.Log
import com.melodyflow.app.MelodyFlowApp

/**
 * ponytail: 歌词样式管理器 — 字号倍率 + 字体族，持久化到 SharedPreferences。
 *
 * 字体注册表（FONTS）：系统字族（默认/纤细/粗黑/紧凑/衬线/等宽）+ 已打包装饰体（Cinzel）
 * + assets/fonts 下其余 ttf/otf 自动发现。新增创意字体只需往 assets/fonts 丢文件即可生效。
 *
 * 取值范围：字号倍率 0.7x ~ 2.2x；切换即时持久化，下次进入歌词界面自动恢复。
 */
object LyricStyleManager {

    private const val PREFS = "melodyflow_lyric_style"
    private const val KEY_SCALE = "font_scale"
    private const val KEY_FAMILY = "font_family"

    const val MIN_SCALE = 0.7f
    const val MAX_SCALE = 2.2f
    private const val DEFAULT_SCALE = 1.0f

    fun getScale(): Float {
        val p = MelodyFlowApp.getInstance().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return p.getFloat(KEY_SCALE, DEFAULT_SCALE).coerceIn(MIN_SCALE, MAX_SCALE)
    }

    fun getFamily(): String {
        val p = MelodyFlowApp.getInstance().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val saved = p.getString(KEY_FAMILY, FONTS.first().key)
        return if (FONTS.any { it.key == saved }) saved ?: FONTS.first().key else FONTS.first().key
    }

    fun setScale(scale: Float) {
        MelodyFlowApp.getInstance().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putFloat(KEY_SCALE, scale.coerceIn(MIN_SCALE, MAX_SCALE)).apply()
    }

    fun setFamily(key: String) {
        if (FONTS.any { it.key == key }) {
            MelodyFlowApp.getInstance().getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_FAMILY, key).apply()
        }
    }

    fun getActiveTypeface(): Typeface = resolveTypeface(getFamily())

    data class LyricFont(val key: String, val label: String, val loader: () -> Typeface)

    val FONTS: List<LyricFont> by lazy {
        val list = mutableListOf<LyricFont>()
        list.add(LyricFont("default", "默认", { Typeface.DEFAULT }))
        list.add(LyricFont("light", "纤细", { Typeface.create("sans-serif-light", Typeface.NORMAL) }))
        list.add(LyricFont("black", "粗黑", { Typeface.create("sans-serif-black", Typeface.NORMAL) }))
        list.add(LyricFont("condensed", "紧凑", { Typeface.create("sans-serif-condensed", Typeface.NORMAL) }))
        list.add(LyricFont("serif", "衬线", { Typeface.SERIF }))
        list.add(LyricFont("mono", "等宽", { Typeface.MONOSPACE }))
        // 装饰体（已打包资源，复古罗马体）
        list.add(LyricFont("decor", "装饰体", { loadAssetFont("fonts/CinzelDecorative-Bold.ttf", Typeface.DEFAULT_BOLD) }))
        // 自动发现 assets/fonts 下其余 ttf/otf，命名即展示名（下划线转空格）
        try {
            val files = MelodyFlowApp.getInstance().assets.list("fonts") ?: emptyArray()
            files.forEach { f ->
                val lower = f.lowercase()
                if ((lower.endsWith(".ttf") || lower.endsWith(".otf")) && f != "CinzelDecorative-Bold.ttf") {
                    val name = f.substringBeforeLast(".").replace("_", " ").replace("-", " ")
                    list.add(LyricFont("asset:$f", name, { loadAssetFont("fonts/$f", Typeface.DEFAULT) }))
                }
            }
        } catch (e: Exception) {
            Log.w("LyricStyle", "scan assets/fonts failed", e)
        }
        list
    }

    fun getFontLabel(key: String): String = FONTS.find { it.key == key }?.label ?: FONTS.first().label

    private val typefaceCache = mutableMapOf<String, Typeface>()

    private fun resolveTypeface(key: String): Typeface {
        typefaceCache[key]?.let { return it }
        val font = FONTS.find { it.key == key } ?: FONTS.first()
        return runCatching { font.loader() }.getOrElse { Typeface.DEFAULT }.also { typefaceCache[key] = it }
    }

    private fun loadAssetFont(path: String, fallback: Typeface): Typeface =
        runCatching { Typeface.createFromAsset(MelodyFlowApp.getInstance().assets, path) }
            .getOrElse { fallback }
}
