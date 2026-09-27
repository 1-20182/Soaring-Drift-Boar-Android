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

    // ---- 2026-09-26 字体拆分：全局字体 / 歌词字体 两套独立配置 ----
    // 背景：拆分前「设置 → 字体」只有一个 family + 一个 scale，同时驱动全局 UI 与歌词，
    // 改哪个都会串味。现按用户要求拆开：全局的改全局（字体族 + 全局字号），歌词的改歌词
    // （字体族 + 字号 + 颜色 + 字重），互不影响。
    // 迁移策略：两套新键的**默认值都回落到旧的 font_family**，老用户升级后观感零变化，
    // 之后再各自微调即可。
    private const val KEY_LYRIC_FAMILY = "lyric_font_family"
    private const val KEY_GLOBAL_FAMILY = "global_font_family"
    private const val KEY_GLOBAL_SCALE = "global_font_scale"
    private const val KEY_LYRIC_COLOR = "lyric_color"
    private const val KEY_LYRIC_WEIGHT = "lyric_weight"

    /** 全局字号范围（"最小的字显示有多大"）。刻意收敛上限，防止 1.4x 撑爆固定高度布局。 */
    const val MIN_GLOBAL_SCALE = 0.85f
    const val MAX_GLOBAL_SCALE = 1.30f

    /** 歌词颜色预设（0 = 跟随封面自动取色）。 */
    val LYRIC_COLORS: List<Triple<String, Int, Int>> = listOf(
        Triple("跟随封面", 0, 0),
        Triple("月白", 0xFFF2F3F7.toInt(), 0xFFF2F3F7.toInt()),
        Triple("暖金", 0xFFE9C46A.toInt(), 0xFFE9C46A.toInt()),
        Triple("青碧", 0xFF6FE3D0.toInt(), 0xFF6FE3D0.toInt()),
        Triple("藕粉", 0xFFF0A6C8.toInt(), 0xFFF0A6C8.toInt()),
        Triple("天青", 0xFF8FC7FF.toInt(), 0xFF8FC7FF.toInt())
    )

    /** 歌词字重预设。 */
    val LYRIC_WEIGHTS: List<Pair<String, Int>> = listOf(
        "常规" to 0, "加粗" to 1
    )

    // ---------------- 全局字体（App 全体） ----------------

    /** 全局字体族键。默认回落到旧 font_family，兼容拆分前的用户选择。 */
    fun getGlobalFamily(): String = readFamily(KEY_GLOBAL_FAMILY)

    fun setGlobalFamily(key: String) {
        if (FONTS.any { it.key == key }) {
            prefs().edit().putString(KEY_GLOBAL_FAMILY, key).apply()
        }
    }

    fun getGlobalTypeface(): Typeface = resolveTypeface(getGlobalFamily())

    /** 全局字号倍率（作用于全 App 文本，含所有 View 页）。 */
    fun getGlobalScale(): Float =
        prefs().getFloat(KEY_GLOBAL_SCALE, 1f).coerceIn(MIN_GLOBAL_SCALE, MAX_GLOBAL_SCALE)

    fun setGlobalScale(scale: Float) {
        prefs().edit().putFloat(KEY_GLOBAL_SCALE, scale.coerceIn(MIN_GLOBAL_SCALE, MAX_GLOBAL_SCALE)).apply()
    }

    // ---------------- 歌词字体（仅播放页歌词） ----------------

    /** 歌词字体族键。默认回落到旧 font_family。 */
    fun getLyricFamily(): String = readFamily(KEY_LYRIC_FAMILY)

    fun setLyricFamily(key: String) {
        if (FONTS.any { it.key == key }) {
            prefs().edit().putString(KEY_LYRIC_FAMILY, key).apply()
        }
    }

    fun getLyricTypeface(): Typeface = resolveTypeface(getLyricFamily())

    /**
     * 安全派生「带字重」的歌词字体（2026-09-27，修复"已播/在播那句歌词字体回退"）。
     *
     * ⚠️ 坑：assets 里的中文艺术字（楷书/行书）大多**只带一个常规字重**。对它调
     * `Typeface.create(base, Typeface.BOLD)` 时，Android 在字体家族里找不到 Bold 权重，
     * 会**静默回退成系统默认粗体** —— 用户观感就是"别的行还是我要的字体，一旦这句变成
     * 正在播放/已播放，字体就跳回原本的"。这里加一层守卫：派生结果若塌回系统默认族，
     * 就保留原字体族（宁可少一层加粗，也不要换字形）。
     */
    fun styledLyricTypeface(): Typeface = safeStyled(getLyricTypeface(), lyricWeightStyle())

    /** 歌词字重对应的 Typeface 常量（设置 → 歌词字体 → 显示形式）。 */
    fun lyricWeightStyle(): Int = if (getLyricWeight() == 1) Typeface.BOLD else Typeface.NORMAL

    /**
     * 安全派生带样式的字体族，供所有歌词渲染面复用（见 [styledLyricTypeface] 的说明）。
     * 带缓存：字体族 + 字重为键，避免每次 bind 都新建 Typeface。
     */
    fun safeStyled(base: Typeface, style: Int): Typeface {
        if (style == Typeface.NORMAL) return base
        val key = "${System.identityHashCode(base)}#$style"
        styledCache[key]?.let { return it }
        val derived = Typeface.create(base, style)
        val baseIsSystemDefault = base === Typeface.DEFAULT || base === Typeface.DEFAULT_BOLD ||
            base === Typeface.SERIF || base === Typeface.MONOSPACE || base === Typeface.SANS_SERIF
        val result =
            if (!baseIsSystemDefault && (derived === Typeface.DEFAULT || derived === Typeface.DEFAULT_BOLD)) {
                base
            } else {
                derived
            }
        styledCache[key] = result
        return result
    }

    private val styledCache = mutableMapOf<String, Typeface>()

    /** 歌词颜色：0 = 跟随封面自动取色（保留原行为）；非 0 = 用户强制指定的色值。 */
    fun getLyricColor(): Int = prefs().getInt(KEY_LYRIC_COLOR, 0)

    fun setLyricColor(color: Int) {
        prefs().edit().putInt(KEY_LYRIC_COLOR, color).apply()
    }

    /** 歌词字重：0 = 常规，1 = 加粗。 */
    fun getLyricWeight(): Int = prefs().getInt(KEY_LYRIC_WEIGHT, 1).coerceIn(0, 1)

    fun setLyricWeight(w: Int) {
        prefs().edit().putInt(KEY_LYRIC_WEIGHT, w.coerceIn(0, 1)).apply()
    }

    /**
     * 读取某套字体族键：优先取该键；未设置过则回落到旧的 font_family（拆分前唯一真源），
     * 保证老用户升级后观感不变。
     */
    private fun readFamily(key: String): String {
        val p = prefs()
        val saved = p.getString(key, null) ?: p.getString(KEY_FAMILY, FONTS.first().key)
        return if (FONTS.any { it.key == saved }) saved ?: FONTS.first().key else FONTS.first().key
    }

    private fun prefs() =
        MelodyFlowApp.getInstance().getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    const val MIN_SCALE = 0.7f
    const val MAX_SCALE = 2.2f
    private const val DEFAULT_SCALE = 1.0f

    fun getScale(): Float {
        val p = prefs()
        return p.getFloat(KEY_SCALE, DEFAULT_SCALE).coerceIn(MIN_SCALE, MAX_SCALE)
    }

    /** 歌词字体族（= [getLyricFamily]，命名保留以兼容既有调用）。 */
    fun getFamily(): String = getLyricFamily()

    fun setScale(scale: Float) {
        prefs().edit().putFloat(KEY_SCALE, scale.coerceIn(MIN_SCALE, MAX_SCALE)).apply()
    }

    /**
     * 旧入口：一次设置两套字体（保持拆分前「一个字体管全局+歌词」的行为）。
     * 新代码请按需用 [setGlobalFamily] / [setLyricFamily] 分开设置。
     */
    fun setFamily(key: String) {
        setGlobalFamily(key)
        setLyricFamily(key)
    }

    /** 歌词字体 Typeface（= [getLyricTypeface]）。 */
    fun getActiveTypeface(): Typeface = getLyricTypeface()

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
