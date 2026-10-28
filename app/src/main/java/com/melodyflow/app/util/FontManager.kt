package com.melodyflow.app.util

import android.app.Activity
import android.app.Application
import android.content.Context
import android.graphics.Typeface
import android.os.Bundle
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.view.LayoutInflaterCompat
import androidx.recyclerview.widget.RecyclerView
import java.util.WeakHashMap
import java.lang.reflect.Field

/**
 * 全局字体管理器（设置 → 外观 → 字体）。
 *
 * - 内置免费 OFL 字体（系统默认 + 中文楷书/行书 + Latin 艺术字），均置于 assets/fonts 下，
 *   可商用、无外部网络依赖。
 * - 通过 LayoutInflater.Factory2 在视图创建时注入 Typeface，覆盖 Activity / Fragment /
 *   RecyclerView 列表项；再于 onActivityStarted 对已完成 inflate 的视图树补一次遍历，双保险全局生效。
 * - 切换字体写入 SharedPreferences，调用方 recreate() 即可整体重排生效（工厂读取最新 currentId）。
 *
 * 【字体子集化说明｜2026-10-26，依据《悠音流 v2.0.33 优化规范》第二阶段 1】
 * assets/fonts 下的两个中文字体原先各含 7017 字形（9.46MB），占 APK 体积近 20%，是最大可削减项。
 * 已用 fontTools 做子集化裁剪到 **2600 个常用汉字**（项目源码实际用字 1986 个全量保留 +
 * GB2312 一级常用字补足），并移除 DSIG / OpenType 布局表 / hinting（该字体仅作 UI 展示，
 * 无连字与复杂排版需求）：mashanzheng 5721KB→2027KB、zhimangxing 3968KB→1421KB，
 * 合计 9.46MB→3.37MB（-64.4%）。
 * 代价与兜底：字体外的生僻字（多为歌曲名/歌手名）由 Android 系统字体自动 fallback 渲染，
 * 表现为单字字形回退而**不是豆腐块**，可读性不受影响；新增中文文案若用到新字，
 * 需按同一口径重跑 fontTools 子集化（项目全量用字 ∪ GB2312 一级字，上限 2600 汉字）。
 */
object FontManager {

    data class FontOption(
        val id: String,
        val name: String,
        val asset: String?,   // null = 系统默认
        val tag: String       // 副标题：脚本 / 风格
    )

    val OPTIONS = listOf(
        FontOption("default", "系统默认", null, "跟随系统"),
        FontOption("mashanzheng", "马善政楷书", "fonts/mashanzheng.ttf", "中文 · 楷书"),
        FontOption("zhimangxing", "志莽行书", "fonts/zhimangxing.ttf", "中文 · 行书"),
        FontOption("cinzel", "Cinzel 装饰体", "fonts/CinzelDecorative-Bold.ttf", "Latin · 典雅"),
        FontOption("pacifico", "Pacifico", "fonts/pacifico.ttf", "Latin · 手写"),
        FontOption("lobster", "Lobster", "fonts/lobster.ttf", "Latin · 圆润")
    )

    private const val PREFS = "mf_prefs"
    private const val KEY = "mf_font"

    /**
     * 2026-09-27：歌词文字的"归属标记"。
     *
     * 歌词的字体族/字号/颜色/字重由 [LyricStyleManager] 一套真源管，与全局字体**互不串味**。
     * 但本类的 [applyToView] 会遍历整棵视图树（含歌词 RecyclerView 及其子项）并把每个 TextView
     * 刷成**全局字体** —— 于是每次 Activity 启动、每次列表项挂载，歌词字体都被悄悄覆盖回全局字体。
     * 用户观感即"已播放/正在播放那句歌词字体回退为原本的字体"（尤其当全局字体是系统默认时）。
     *
     * 约定：item_lyric.xml / item_lyric_focus.xml 的歌词 TextView 带 `android:tag="@string/..."`，
     * 本类识别该标记后**整体跳过**，不再干预。
     */
    const val LYRIC_MANAGED_TAG = "mf_lyric_managed"

    private val cache = HashMap<String, Typeface?>()
    @Volatile private var currentId = "default"
    private val installed = WeakHashMap<LayoutInflater, Boolean>()
    private val appliedActivities = WeakHashMap<Activity, Boolean>()

    fun init(app: Application) {
        val sp = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        currentId = sp.getString(KEY, "default") ?: "default"
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            // 注意：不在 onActivityPreCreated 安装工厂。AppCompat 会在 super.onCreate 里安装自己的
            // Factory2；若我们抢先设置，会阻止 AppCompat 注入并导致视图/主题异常。
            // 在 onActivityCreated 时 AppCompat 工厂已就位，我们把它包进来即可。
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
                installFactory(activity)
            }
            override fun onActivityStarted(activity: Activity) {
                // 全树遍历放在下一帧空闲时，避免在 Activity 启动关键路径上触发大量 requestLayout。
                // 工厂已在 inflate 时注入字体；这里是兜底：补回 onCreate 中早于工厂安装创建的视图。
                if (appliedActivities[activity] == true) return
                appliedActivities[activity] = true
                activity.window.decorView.post { applyToView(activity.window.decorView) }
            }
            override fun onActivityResumed(activity: Activity) {}
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivityStopped(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {}
        })
    }

    fun setFont(context: Context, id: String) {
        currentId = id
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, id).apply()
        // V26 全局字体统一真源：旧入口的选择映射到 LyricStyleManager（与设置→字体同一份），
        // View 页与 Compose 玻璃 UI / 歌词从此共用一个字体选择。
        val lyricKey = when (id) {
            "mashanzheng" -> "asset:mashanzheng.ttf"
            "zhimangxing" -> "asset:zhimangxing.ttf"
            "cinzel" -> "decor"
            "pacifico" -> "asset:pacifico.ttf"
            "lobster" -> "asset:lobster.ttf"
            else -> "default"
        }
        if (LyricStyleManager.FONTS.any { it.key == lyricKey }) {
            LyricStyleManager.setFamily(lyricKey)
        }
        runCatching { com.melodyflow.app.glass.GlassGlobalFont.refresh() }
    }

    fun currentOption(): FontOption = OPTIONS.firstOrNull { it.id == currentId } ?: OPTIONS[0]

    /**
     * 全局字体真源（2026-09-26 拆分后指向「全局字体」那套键，与歌词字体互不影响）。
     * 返回 null 表示系统默认（applyFont 会回退 DEFAULT 并保留粗斜体样式）。
     */
    fun getTypeface(context: Context): Typeface? {
        val key = LyricStyleManager.getGlobalFamily()
        if (key == "default") return null
        return LyricStyleManager.getGlobalTypeface()
    }

    /**
     * 遍历视图树，对所有 TextView 套用当前字体（保留粗体 / 斜体样式）。
     * WebView 仍跳过（其内容为 HTML，套字体无效）。
     * RecyclerView（含 ViewPager2 内部 RV）：对已挂载子项递归套用，再挂
     * OnChildAttachStateChangeListener，让滚动后新绑定的列表项也能即时套艺术字，
     * 解决「列表项不套字体」问题（工厂注入仅覆盖就地 inflate 的项）。
     */
    fun applyToView(view: View) {
        // 歌词区整体让路：歌词字体由 LyricStyleManager 独占，全局注入器不碰（见 LYRIC_MANAGED_TAG）
        if (view.tag == LYRIC_MANAGED_TAG) return
        if (view is TextView) {
            applyFont(view)
            return
        }
        if (view is android.webkit.WebView) return
        if (view is RecyclerView) {
            applyRecycler(view)
            return
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) applyToView(view.getChildAt(i))
        }
    }

    private val recyclers = WeakHashMap<RecyclerView, Boolean>()

    /** 挂子项附着监听 + 先套已挂载的项（含 ViewPager2：其内部也是 RecyclerView）。 */
    private fun applyRecycler(rv: RecyclerView) {
        if (recyclers[rv] == true) return
        recyclers[rv] = true
        rv.addOnChildAttachStateChangeListener(object : RecyclerView.OnChildAttachStateChangeListener {
            override fun onChildViewAttachedToWindow(child: View) {
                applyToView(child)
            }
            override fun onChildViewDetachedFromWindow(child: View) {}
        })
        for (i in 0 until rv.childCount) applyToView(rv.getChildAt(i))
    }

    /**
     * 全局字号基准尺寸缓存：`TextView` 首次套用时记下其原始 px 字号，
     * 之后每次按 [LyricStyleManager.getGlobalScale] 乘算。**必须缓存基准值**，
     * 否则反复 applyFont（每次 Activity 启动都会全树遍历）会把字号越乘越大。
     */
    private val baseTextSizes = WeakHashMap<TextView, Float>()

    private fun applyFont(tv: TextView) {
        if (tv.tag == LYRIC_MANAGED_TAG) return
        val tf = getTypeface(tv.context)
        val style = tv.typeface?.style ?: Typeface.NORMAL
        tv.typeface = tf?.let { Typeface.create(it, style) } ?: Typeface.create(Typeface.DEFAULT, style)
        // 全局字号（2026-09-26）：View 页（播放页等）也要跟随「全局字体 → 字号」
        val scale = LyricStyleManager.getGlobalScale()
        val base = baseTextSizes[tv] ?: tv.textSize.also { baseTextSizes[tv] = it }
        if (scale == 1f) {
            if (tv.textSize != base) tv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, base)
        } else {
            val target = base * scale
            if (kotlin.math.abs(tv.textSize - target) > 0.5f) {
                tv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, target)
            }
        }
    }

    private fun installFactory(activity: Activity) {
        val inflater = activity.layoutInflater
        if (installed[inflater] == true) return
        installed[inflater] = true
        val existing = inflater.factory2 ?: inflater.factory
        val wrap = object : LayoutInflater.Factory2 {
            override fun onCreateView(parent: View?, name: String, context: Context, attrs: AttributeSet): View? {
                val v = when (existing) {
                    is LayoutInflater.Factory2 -> existing.onCreateView(parent, name, context, attrs)
                    is LayoutInflater.Factory -> existing.onCreateView(name, context, attrs)
                    else -> null
                }
                if (v is TextView) applyFont(v)
                return v
            }
            override fun onCreateView(name: String, context: Context, attrs: AttributeSet): View? =
                onCreateView(null, name, context, attrs)
        }
        try {
            LayoutInflaterCompat.setFactory2(inflater, wrap)
        } catch (e: IllegalStateException) {
            // AppCompat 已设置过 factory（mFactorySet=true）；反射重置后重试一次
            try {
                val f: Field = LayoutInflater::class.java.getDeclaredField("mFactorySet")
                f.isAccessible = true
                f.set(inflater, false)
                LayoutInflaterCompat.setFactory2(inflater, wrap)
            } catch (_: Exception) {
                // 注入失败：onActivityStarted 的遍历兜底仍会让已创建视图生效
            }
        }
    }
}
