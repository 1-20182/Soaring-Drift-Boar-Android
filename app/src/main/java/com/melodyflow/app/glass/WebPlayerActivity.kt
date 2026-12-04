package com.melodyflow.app.glass

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.graphics.Color
import android.os.Bundle
import android.os.IBinder
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.google.gson.Gson
import com.melodyflow.app.MelodyFlowApp
import com.melodyflow.app.data.ApiResult
import com.melodyflow.app.data.PlaylistImportParser
import com.melodyflow.app.model.Chart
import com.melodyflow.app.model.Song
import com.melodyflow.app.recommend.DailyRecommendCoordinator
import com.melodyflow.app.recommend.ExploreBatch
import com.melodyflow.app.recommend.ExploreReason
import com.melodyflow.app.service.MusicService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Web 前端 · 最小可听版（MVP）。
 *
 * 目标：**先把「用真实数据听歌」这条链路跑通**，视觉直接吃 `prototype-minimal-glass`
 * 的 CSS（设计唯一真源），不重画。
 *
 * 数据怎么来（全部**只读**现有数据层，没有任何 schema 变更、没有数据迁移）：
 *  - 今日歌单：`DailyRecommendCoordinator.fetchDaily()`（与 Compose 首页同一来源）
 *  - 歌单切换：`repository.getRecommendPlaylists()`，空则回落 `getCharts()`
 *  - 曲目：`repository.getChart(server, id)`
 *  - 收藏/历史计数：`getAllFavoritesDirect()` / `getHistoryOnce()`
 * 播放怎么来：绑定已在运行的 [MusicService]，`setPlaylist + playCurrent`，
 * 暂停/继续/上下首走 service 既有方法 —— 播放链路一行未改。
 *
 * 升级安全性：本页不写数据库、不改 SharedPreferences、不注册任何启动入口，
 * 因此老版本用户升级后数据原样保留；旧的主界面（GlassHomeActivity）也完全不变，
 * 随时可回退。
 */
class WebPlayerActivity : androidx.fragment.app.FragmentActivity() {

    private var web: WebView? = null

    /** 沉浸态方向锁是否打开：onConfigurationChanged 据此主动通知前端重排。 */
    @Volatile
    private var immersiveOrientationOn = false

    /** 根容器（WebView 的宿主）。三档主题切档时要重刷它的底色 —— insets padding 区露的就是它。 */
    private var rootView: FrameLayout? = null

    // ==================== 三档主题（跟随系统 / 浅色 / 深色）====================
    //
    // 整个原生侧**只允许这里**出现颜色字面量（用户拍板 2026-10-29；2026-10-30 增补皮肤两色）：
    // 窗口底 / WebView 底 / 根容器底三者必须同色，否则首帧与 insets padding 区会露白条；
    // 其余颜色一律走资源限定符（values-night/*、drawable-night/*）。
    // 浅色取 #F2F2F5（= @color/mf_window_bg 之外的 Web 页浅色底），深色取暖中性深灰 #131211，
    // 与 values-night/colors_night.xml 的 mf_window_bg / md_theme_background 同值，接缝不可见。
    private companion object {
        const val PAGE_BG_LIGHT = 0xFFF2F2F5.toInt()
        const val PAGE_BG_DARK = 0xFF131211.toInt()

        // ---- 游戏皮肤（鸣潮 / 卡拉彼丘，2026-10-30）----
        // 皮肤**只**换「页面底色 + 系统栏图标深浅」，绝不写 `theme_mode`：
        // 退出皮肤后 `pageBackgroundColor()` / `applyTheme()` 自然回落到三档解析值，
        // 用户原来的 system/light/dark 原样恢复（用户拍板口径）。
        /** 无皮肤（缺省值，也是「退出皮肤」的入参）。 */
        const val SKIN_NONE = ""
        /** 鸣潮：深色机能底。与 Web 侧 `[data-skin="wuwa"]` 同值。 */
        const val SKIN_WUWA = "wuwa"
        /** 卡拉彼丘：纸白底。与 Web 侧 `[data-skin="kala"]` 同值。 */
        const val SKIN_KALA = "kala"
        const val SKIN_BG_WUWA = 0xFF0A0A0C.toInt()
        const val SKIN_BG_KALA = 0xFFF0EFEB.toInt()
        /** 与三档主题共用 prefs，但键独立（`theme_mode` 与 `game_skin` 互不覆盖）。 */
        const val PREFS_SETTINGS = "melodyflow_settings"
        const val KEY_GAME_SKIN = "game_skin"

        // ---- 「尝点新东西」探索（2026-10-30）----
        // 三种 JSON 形态都是与 Web 侧钉死的契约，**字段名/结构不得改**（见 Bridge.explore()）。
        /** 还没加载 / 正在加载：前端据 `loading:true` 显示骨架屏。 */
        const val EXPLORE_LOADING_JSON = "{\"loading\":true}"
        /** 空结果 / 失败回落：三档计数全 0，前端按空态处理。 */
        const val EXPLORE_EMPTY_JSON =
            "{\"loading\":false,\"items\":[],\"counts\":{\"familiar\":0,\"adjacent\":0,\"fresh\":0}}"
        /**
         * 失败后的自动重试冷却（毫秒）。
         *
         * 前端是「每 600ms 轮询 explore()」的模式，若把「失败」也当成「未加载」，
         * 一次断网就会被放大成每秒一次的全量召回请求。这里失败后 15s 内不再自动起请求，
         * 用户点「换一批」（refreshExplore → force）可随时绕过冷却立即重抽。
         */
        const val EXPLORE_RETRY_COOLDOWN_MS = 15_000L
    }

    /** 解析后的当前主题（true = 深色）。切档 / 系统配置变化由 [applyTheme] 刷新；JS 线程也会读。 */
    @Volatile
    private var isDarkTheme: Boolean = false

    /**
     * 当前游戏皮肤："" / "wuwa" / "kala"。
     *
     * Activity 创建时从 prefs 读一次（[onCreate] 里、`applyTheme()` 之前），`Bridge.setSkin()` 时更新。
     * `@Volatile`：桥方法可能在 JS 线程读，`applyTheme()` 在主线程读。
     * **皮肤与三档主题是两个独立维度**：它不改 `isDarkTheme`（[Bridge.theme] 语义不变），
     * 只叠加一层「锁定底色 + 锁定系统栏图标深浅」。
     */
    @Volatile
    private var activeSkin: String = SKIN_NONE

    /**
     * 本类是 `FragmentActivity`，**AppCompat 的夜间档管不到它**（见 util/ThemeMode.kt 类注释）。
     * 所以在 base context 里把档位写进 configuration，`values-night` / `drawable-night`
     * 才会按档位解析（例如「系统深色 + 用户选浅色」时，识曲弹窗等宿主主题资源不会翻成夜间色）。
     */
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(com.melodyflow.app.util.ThemeMode.wrap(newBase))
    }

    /** 皮肤锁定的深浅：`true` = 皮肤是深底，`false` = 浅底，`null` = 未启用皮肤（回落三档主题）。 */
    private fun skinIsDark(): Boolean? = when (activeSkin) {
        SKIN_WUWA -> true
        SKIN_KALA -> false
        else -> null
    }

    /**
     * 页面底色（窗口 / WebView / 根容器三处同源，insets padding 区露的就是它）。
     *
     * 皮肤激活时**锁定**皮肤底色，否则回落三档主题。皮肤判定必须内建在这里（而不是只在
     * `setSkin` 里刷一次）：`applyTheme()` 会被 `onResume` / `onConfigurationChanged` 反复调用，
     * 只刷一次的话切个后台回来就被刷回主题色了。
     */
    private fun pageBackgroundColor(): Int = when (activeSkin) {
        SKIN_WUWA -> SKIN_BG_WUWA
        SKIN_KALA -> SKIN_BG_KALA
        else -> if (isDarkTheme) PAGE_BG_DARK else PAGE_BG_LIGHT
    }

    /**
     * 刷新「系统栏图标 + 窗口底 + WebView 底 + 根容器底」，**不重建 Activity、不重载 URL**。
     *
     * @param notifyWeb 是否顺带推 `__mfThemeChanged('<resolved>')`（冷启动首帧不需要，前端自己会读 [Bridge.theme]）
     * @param config `onConfigurationChanged` 的新配置（最准）；null 时回落到 Application 的系统配置。
     *   不能读本活动的 resources —— attachBaseContext 里的强制档 override 会粘住，导致
     *   「强制深色 → 跟随系统」永远停在深色（2026-10-29 真机实测）。
     */
    private fun applyTheme(notifyWeb: Boolean = false, config: android.content.res.Configuration? = null) {
        isDarkTheme = com.melodyflow.app.util.ThemeMode.resolve(this, config)
        val dark = isDarkTheme
        // 皮肤激活时按**皮肤**深浅决定图标（wuwa 深底 → 浅图标 false；kala 白底 → 深图标 true），
        // 否则按三档主题。与 [pageBackgroundColor] 同一判定源 —— 这样 onResume /
        // onConfigurationChanged 重跑 applyTheme 也不会把皮肤底色/图标刷回主题色。
        val lightIcons = skinIsDark()?.let { !it } ?: !dark
        WindowInsetsControllerCompat(window, window.decorView).apply {
            // 深色页面 → 浅色图标（false）；浅色页面 → 深色图标（true）
            isAppearanceLightStatusBars = lightIcons
            isAppearanceLightNavigationBars = lightIcons
        }
        val bg = pageBackgroundColor()
        // windowBackground 是**创建窗口时**解析的 theme drawable，不重建就永远停在旧色 →
        // 「不重建」路线必须显式覆盖，否则切档后新建的窗口 / 未重绘区域仍露浅底。
        runCatching { window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(bg)) }
        runCatching { web?.setBackgroundColor(bg) }
        runCatching { rootView?.setBackgroundColor(bg) }
        if (notifyWeb) notifyThemeChanged()
    }

    /** 推 JS 钩子（写档位 / 系统深浅切换都要推：前端只认这个钩子重上色）。 */
    private fun notifyThemeChanged() {
        val resolved = if (isDarkTheme) "dark" else "light"
        runCatching {
            web?.evaluateJavascript(
                "(window.__mfThemeChanged && window.__mfThemeChanged('$resolved'))", null
            )
        }
    }

    /** 从 prefs 读皮肤（缺键 / 脏值一律回落「无皮肤」；只读一次，见 [onCreate]）。 */
    private fun readSkinFromPrefs(): String = runCatching {
        getSharedPreferences(PREFS_SETTINGS, Context.MODE_PRIVATE)
            .getString(KEY_GAME_SKIN, SKIN_NONE)
    }.getOrNull()?.takeIf { it == SKIN_WUWA || it == SKIN_KALA } ?: SKIN_NONE

    /**
     * 切皮肤：落库 + 立即刷新「系统栏图标 + 窗口 / WebView / 根容器底色」+ 推 `__mfSkinChanged`。
     *
     * **不 recreate、不重载 URL、不碰 `theme_mode`**：WebView 的 DOM / 滚动位置 / 当前 tab /
     * 浮层全部保留，播放本身也不受影响。退出皮肤（id = ""）走同一条路，
     * 底色由 [pageBackgroundColor] 自动回落到用户原来的三档主题值。
     *
     * 只由 [Bridge.setSkin] 调用（入参已校验）。状态字段先更新（JS 线程可能正读），
     * UI 与钩子动作统一回主线程。
     */
    private fun applySkin(id: String) {
        activeSkin = id
        if (id == SKIN_NONE) {
            getSharedPreferences(PREFS_SETTINGS, Context.MODE_PRIVATE).edit()
                .remove(KEY_GAME_SKIN).apply()
        } else {
            getSharedPreferences(PREFS_SETTINGS, Context.MODE_PRIVATE).edit()
                .putString(KEY_GAME_SKIN, id).apply()
        }
        runOnUiThread {
            // 复用三档主题那条刷新链：底色与系统栏图标都已按皮肤取值。
            // 不推 __mfThemeChanged —— 主题档位一个字节都没变，前端只认 __mfSkinChanged。
            runCatching { applyTheme(notifyWeb = false) }
            runCatching {
                web?.evaluateJavascript(
                    "(window.__mfSkinChanged && window.__mfSkinChanged('$id'))", null
                )
            }
        }
    }

    /**
     * id -> 封面地址。三处来源：播放时 Song 自带、按 id 批量详情、按歌名兜底搜索。
     *
     * 2026-10-28：加**落盘**（`cover_cache`）。原来只是内存 Map，进程一死全丢，
     * 每次冷启动都要把整张列表的封面重新求一遍 —— 这是「每次进首页都要等封面」的另一半原因。
     */
    private val picCache = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val picPrefs by lazy { getSharedPreferences("cover_cache", Context.MODE_PRIVATE) }

    /** 封面缓存上限：超了就不再落盘（prefs 不能无限长）。 */
    private val maxCoverCache = 2000

    /** 冷启动把上次记下的封面灌回内存。 */
    private fun warmCoverCache() {
        runCatching {
            picPrefs.all.forEach { (id, value) ->
                if (value is String && value.isNotBlank() && picCache.size < maxCoverCache) {
                    picCache[id] = value
                }
            }
        }
    }

    /**
     * 取封面：Song 自带的优先，没有就用记下的（播放时 / 上一次补到的）。
     *
     * 这样「补到过的封面」在下一次冷启动就能直接出现在首屏列表里，
     * 不必再等前端 `covers()` 那一轮往返。
     */
    private fun coverFor(song: Song): String =
        song.getCoverUrl().ifBlank { picCache[song.id] ?: "" }

    /** 记封面：内存 + 落盘（一次 edit 批量写，避免每条一次 apply）。 */
    private fun rememberCovers(map: Map<String, String>) {
        if (map.isEmpty()) return
        var dirty = false
        val editor = picPrefs.edit()
        map.forEach { (id, pic) ->
            if (id.isBlank() || pic.isBlank() || !pic.startsWith("http")) return@forEach
            if (picCache[id] == pic) return@forEach
            picCache[id] = pic
            // 落盘只留前 maxCoverCache 条：prefs 不能无限长；内存继续收着，本次运行照样命中
            if (picCache.size <= maxCoverCache) {
                editor.putString(id, pic)
                dirty = true
            }
        }
        if (dirty) editor.apply()
    }

    /**
     * 发布首页数据并**主动通知前端重绘**。
     *
     * 2026-10-28：有了「当日缓存首帧上屏」之后，前端不再走「pending → 兜底 → 6s 轮询等算法」
     * 那条路，于是阶段②（歌单墙 / 计数 / 校准后的 daily）更新完**没有任何东西通知页面**，
     * 「资料库 0 张」会一直挂着。这里改成一有更新就推一次，前端收到后重读 home() 重绘
     * （内容没变的节点由 setHTML 的等值判断跳过，不会闪）。
     */
    private fun publishHome(json: String) {
        homeJson = json
        // 记下这份数据属于哪一天：跨天判定（refreshTodayIfNeeded）和前端标签共用同一个日期键
        homeDayKey = com.melodyflow.app.util.AppClock.dateKey()
        runCatching {
            web?.evaluateJavascript("(window.__mfHomePushed && window.__mfHomePushed())", null)
        }
    }

    // ============================================================
    // 「今天」的判定（2026-10-29）
    // ============================================================

    /**
     * 跨天检查：日期键变了就把内存里的首页数据当成过期，重新走一遍
     * 「当日缓存 → 无缓存则重新生成」的流程（新的一天必然读不到昨天的缓存）。
     *
     * 三个入口都调它：① Activity 回到前台（onResume）② 前台挂着到 00:00（定时器）
     * ③ 前端发现日期变了主动问（Bridge.syncDay）。
     */
    private fun refreshTodayIfNeeded() {
        if (isFinishing || isDestroyed) return
        val today = com.melodyflow.app.util.AppClock.dateKey()
        if (today == homeDayKey) return
        android.util.Log.i("WebHome", "day changed $homeDayKey -> $today, regenerate today's daily")
        homeJson = "{\"loading\":true}"
        runCatching { loadHomeData() }
    }

    /** 排下一次零点检查（+1.5s 缓冲，避免卡在 23:59:59.999 反复触发）。 */
    private fun scheduleDayRollover() {
        dayRolloverHandler.removeCallbacks(dayRolloverTask)
        val delay = com.melodyflow.app.util.AppClock.msUntilNextDay() + 1500L
        // 留一行可排查的日志：真机验证「跨天定时器是否按本地零点排上了」
        android.util.Log.i(
            "WebHome",
            "day rollover scheduled in ${delay}ms (today=${com.melodyflow.app.util.AppClock.dateKey()})"
        )
        dayRolloverHandler.postDelayed(dayRolloverTask, delay)
    }

    /**
     * 后台把列表里还缺封面的歌批量补齐并落盘（一次请求）。
     *
     * 用在「当日推荐刚生成完」那一刻：把封面提前拿到手，下一次进入/下一次重绘直接命中缓存，
     * 不用再走前端那轮 covers() 往返。
     */
    private fun prefetchMissingCovers(songs: List<Song>) {
        if (songs.isEmpty()) return
        val ids = songs.asSequence()
            .filter { it.pic.isBlank() }
            .map { it.id }
            .filter { it.length in 4..12 && it.all { c -> c.isDigit() } && !picCache.containsKey(it) }
            .distinct()
            .take(50)
            .toList()
        if (ids.isEmpty()) return
        val app = applicationContext as MelodyFlowApp
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    app.repository.fetchCoversByNeteaseIds("[" + ids.joinToString(",") + "]")
                }
            }.getOrDefault(emptyMap()).also { rememberCovers(it) }
        }
    }

    /** <input type=file> 的回调（背景图导入）。 */
    private var filePathCallback: android.webkit.ValueCallback<Array<android.net.Uri>>? = null

    private val FILE_CHOOSER_REQUEST = 4001
    private var svc: MusicService? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val gson = Gson()

    /** 当前队列（点击曲目时整体下发，保证「下一首」在真实队列里走）。 */
    private var queue: List<Song> = emptyList()
    private var playlists: List<Chart> = emptyList()

    /** 首页数据 JS 侧可直接读；未加载完时返 loading。 */
    @Volatile
    private var homeJson: String = "{\"loading\":true}"

    /**
     * 内存里这份首页数据属于哪一天（`yyyyMMdd`，见 [com.melodyflow.app.util.AppClock]）。
     *
     * 2026-10-29：**跨天必须重算**。之前 `homeJson` 是纯内存缓存、只有进程死掉才会重读，
     * 于是 App 挂后台过零点后再回来：日期标签已经变成今天，列表还是昨天的「今日推荐」
     * —— 这就是用户看到的「主页今日推荐的时间判断不对」。
     */
    @Volatile
    private var homeDayKey: String = com.melodyflow.app.util.AppClock.dateKey()

    /** 跨零点定时器（前台挂着过 00:00 也照样换新一天的推荐）。 */
    private val dayRolloverHandler by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }
    private val dayRolloverTask = object : Runnable {
        override fun run() {
            refreshTodayIfNeeded()
            scheduleDayRollover()
        }
    }

    /** 播放态（由 service 的 Flow 同步过来，JS 用轮询读）。 */
    @Volatile
    private var stateJson: String = "{}"

    /** 收藏 / 历史 列表 JSON（进页面时异步预热，切 tab 立刻有内容）。 */
    @Volatile
    private var favoritesJson: String = "{\"loading\":true,\"items\":[]}"
    @Volatile
    private var historyJson: String = "{\"loading\":true,\"items\":[]}"

    /** 搜索：JS 触发 + 轮询结果（seq 防串台），避免 evaluateJavascript 回调的复杂度。 */
    @Volatile
    private var searchJson: String = "{\"seq\":0,\"loading\":false,\"items\":[]}"
    private var searchSeq = 0

    /** 当前歌曲歌词（LRC 原文）；JS 侧解析成时间轴。按歌曲 id 缓存，切歌才重新拉。 */
    @Volatile
    private var lyricsJson: String = "{\"loading\":false,\"lrc\":\"\"}"
    private var lyricsSongId: String? = null

    /** 「我的」（侧边栏）数据：昵称 / 登录态 / 三个计数。 */
    @Volatile
    private var profileJson: String = "{\"loading\":true}"

    /** 「不喜欢」的歌曲 id 集合（与推荐侧共用同一份 SharedPreferences）。 */
    private fun dislikedIdSet(): Set<String> = runCatching {
        getSharedPreferences("web_dislike", MODE_PRIVATE).getStringSet("ids", emptySet()) ?: emptySet()
    }.getOrDefault(emptySet())

    /** 本地音乐（MediaStore 扫描结果）。 */
    @Volatile
    private var localJson: String = "{\"loading\":true,\"scanning\":false,\"items\":[]}"

    @Volatile
    private var localScanning: Boolean = false

    /** 已缓存（CacheManager）。 */
    @Volatile
    private var cacheJson: String = "{\"loading\":true,\"items\":[]}"

    /** 我的歌单（自定义歌单）列表 JSON。 */
    @Volatile
    private var myPlaylistsJson: String = "{\"loading\":true,\"items\":[]}"

    /** 选中歌单的曲目（JS 轮询 myPlaylistTracksResult）。 */
    @Volatile
    private var myPlaylistJson: String = "{\"seq\":0,\"loading\":false,\"index\":-1,\"title\":\"\",\"items\":[]}"
    private var myPlaylistSeq = 0

    /** 收藏 id 集合（JS 用来点亮心形）。随收藏变化整体刷新。 */
    @Volatile
    private var favIdsJson: String = "[]"

    /** 「我的歌单」逐张曲目：openPlaylist(i) 触发，JS 轮询 playlistTracksResult()。 */
    @Volatile
    private var playlistJson: String = "{\"seq\":0,\"loading\":false,\"index\":-1,\"title\":\"\",\"items\":[]}"
    private var playlistSeq = 0

    /** 按 kind 缓存的队列（favorites / history / search / daily / exp）。 */
    private val queues = java.util.concurrent.ConcurrentHashMap<String, List<Song>>()

    // ==================== 「尝点新东西」探索（2026-10-30）====================
    //
    // 探索与今日推荐的差别在**档位配额**（熟悉 40% / 同类曲风 40% / 全新 20%，见 ExploreEngine），
    // 数据由 DailyRecommendCoordinator.explore() 现算，本身不落库、不写当日缓存。
    // 这里只做三件事：①缓存一份 JSON 给 Bridge.explore() 同步读 ②缓存一份 Song 表给 playExplore 入队
    // ③算完推 __mfExplorePushed 让前端重绘（前端拿不到原生字段的变更，只能靠钩子）。

    /** 探索结果 JSON 快照（[Bridge.explore] 直接返回，无 IO）。初始 = loading，首次询问时才起请求。 */
    @Volatile
    private var exploreJson: String = EXPLORE_LOADING_JSON

    /** 探索结果曲目表（`queues["exp"]` 同源，playExplore 整表入队用）。 */
    @Volatile
    private var exploreSongs: List<Song> = emptyList()

    /**
     * 最近一次**成功**的 JSON。
     *
     * 失败回滚用：refreshExplore() 会先把 [exploreJson] 置成 `{"loading":true}`，
     * 若那次强制重抽失败（断网），没有这份备份前端就会**永远停在骨架屏**
     * （loading:true 是终态假象）。失败时把这份写回去，前端至少能看到上一批。
     */
    @Volatile
    private var exploreLastJson: String = EXPLORE_EMPTY_JSON

    /**
     * 请求在飞。`true` 期间的任何 explore()/refreshExplore() 都不重复打网络
     * （一次召回要 2~9s，重复请求只会让结果互相覆盖）。
     */
    @Volatile
    private var exploreLoading: Boolean = false

    /** 是否已经成功加载过一批（空结果也算「加载过」）—— 决定 explore() 首次要不要顺手起请求。 */
    @Volatile
    private var exploreLoaded: Boolean = false

    /** 失败后的冷却截止时间戳（ms），仅用于「自动重试」，force 刷新不受它限制。 */
    @Volatile
    private var exploreRetryAt: Long = 0L

    /** 在飞期间又收到了 force 刷新（用户连点「换一批」）：等当前这批回来立刻重抽，别把点击丢掉。 */
    @Volatile
    private var explorePendingForce: Boolean = false

    private val conn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            svc = (binder as? MusicService.LocalBinder)?.getService()
            svc?.let { s ->
                scope.launch {
                    s.currentSongFlow.collect { publishState() }
                }
                scope.launch {
                    s.isPlayingFlow.collect { publishState() }
                }
                // 播放页进度条要跟着真实播放进度走（progress/duration 都是 StateFlow）
                scope.launch {
                    s.playbackProgressFlow.collect { publishState() }
                }
                scope.launch {
                    s.playbackDurationFlow.collect { publishState() }
                }
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            svc = null
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 游戏皮肤：整个活动生命周期只在这里从 prefs 读一次，且**必须在 applyTheme() 之前** ——
        // 首帧的窗口 / WebView / 根容器底色与系统栏图标都要按皮肤取值，
        // 否则皮肤用户冷启动会先闪一帧主题色（白闪源又多一个）。
        activeSkin = readSkinFromPrefs()
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        // 三档主题（2026-10-29）：系统栏图标风格（原为恒 true）与窗口底色按**解析后的档位**，
        // 不再硬编码浅色 —— 原写法在深色下是「深底 + 深图标 = 看不见」，也会让 insets 区露白。
        applyTheme()

        runCatching {
            applicationContext.bindService(
                Intent(applicationContext, MusicService::class.java),
                conn,
                Context.BIND_AUTO_CREATE
            )
        }

        val root = FrameLayout(this)
        // 三档主题：WebView 自身底色（HTML 未绘制前的首帧可见）与根容器底色同源，
        // 原为硬编码 #F2F2F5 → 深色下整屏浅灰（白闪源 ②③）。
        val pageBg = pageBackgroundColor()
        val wv = WebView(this).apply {
            setBackgroundColor(pageBg)
            setLayerType(View.LAYER_TYPE_HARDWARE, null)
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                allowFileAccess = true
                allowFileAccessFromFileURLs = true
                allowUniversalAccessFromFileURLs = true
                mediaPlaybackRequiresUserGesture = false
                textZoom = 100
                // 沉浸双指手势：禁掉 WebView 内置 pinch-zoom，否则双指被系统缩放吞掉，
                // JS 的 touchstart/touchmove 收不到完整两指事件（2026-11-24 真机定位）。
                setSupportZoom(false)
                builtInZoomControls = false
                displayZoomControls = false
                // 三档主题：Web 前端自带 data-theme 令牌，禁止 WebView 再做一次算法反色
                // （否则深色页面会被「二次压暗/反色」变脏）。targetSdk 34 在 Android 13+ 默认已关，
                // 这里显式钉死以抹平机型差异（API 29 起才能设 forceDark）。
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                    forceDark = android.webkit.WebSettings.FORCE_DARK_OFF
                }
                if (android.os.Build.VERSION.SDK_INT >= 33) {
                    setAlgorithmicDarkeningAllowed(false)
                }
            }
            addJavascriptInterface(Bridge(), "Native")
            webChromeClient = object : android.webkit.WebChromeClient() {
                override fun onConsoleMessage(m: android.webkit.ConsoleMessage?): Boolean {
                    m?.let { android.util.Log.w("WebConsole", "${it.message()} @${it.lineNumber()}") }
                    return true
                }

                /**
                 * `<input type="file">` 必须由宿主实现这里才会弹出选择器。
                 * 之前没实现 → 点「选择图片」毫无反应（背景图换不了的真正原因）。
                 * 2026-11-17：同一回调同时服务「歌单导入」——[params.acceptTypes] 带 m3u/json/txt
                 * 时按歌单文案出选择器，不再写死「选择背景图片」。
                 */
                override fun onShowFileChooser(
                    view: android.webkit.WebView?,
                    callback: android.webkit.ValueCallback<Array<android.net.Uri>>?,
                    params: FileChooserParams?
                ): Boolean {
                    filePathCallback?.onReceiveValue(null)
                    filePathCallback = callback
                    val isPlaylistPick = params?.acceptTypes?.any {
                        it.contains("m3u") || it.contains("json") || it.contains("txt") || it.contains("text/plain")
                    } == true
                    return try {
                        val intent = params?.createIntent() ?: android.content.Intent(
                            android.content.Intent.ACTION_GET_CONTENT
                        ).apply {
                            addCategory(android.content.Intent.CATEGORY_OPENABLE)
                            type = "image/*"
                        }
                        startActivityForResult(
                            android.content.Intent.createChooser(
                                intent,
                                if (isPlaylistPick) "选择歌单文件" else "选择背景图片"
                            ),
                            FILE_CHOOSER_REQUEST
                        )
                        true
                    } catch (e: Exception) {
                        filePathCallback = null
                        false
                    }
                }
            }
        }
        root.addView(
            wv,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        // ⚠️ 关键：WebView 里 `env(safe-area-inset-*)` 在 Android 上恒为 0，
        // 靠 CSS 让开状态栏是无效的（汉堡键会被系统时间压住，实测）。
        // 由原生把系统栏高度变成根容器的 padding：WebView 视口因此整体下移，
        // 页内 fixed 元素（胶囊 dock / tabbar）也自动落在安全区内。
        // 三档主题：根容器底色＝窗口/WebView 同色（insets padding 区露的就是这一层）
        root.setBackgroundColor(pageBg)
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars())
            if (v.paddingTop != bars.top || v.paddingBottom != bars.bottom) {
                v.setPadding(0, bars.top, 0, bars.bottom)
            }
            insets
        }
        setContentView(root)
        rootView = root
        web = wv
        wv.loadUrl("file:///android_asset/webmvp/index.html")

        // 返回键分两层：先让 Web 决定「是否还能回上一级」，它说不能才退出应用。
        // 规则（与用户口径一致）：抽屉 / 播放页打开 → 关掉；不在推荐 tab → 回推荐；
        // 已经在首页推荐且没有浮层 → 交还给系统（退出 App）。
        onBackPressedDispatcher.addCallback(this, 
            object : androidx.activity.OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    val wv = web
                    if (wv == null) {
                        finish()
                        return
                    }
                    wv.evaluateJavascript("(window.__mfBack ? window.__mfBack() : false)") { r ->
                        // evaluateJavascript 的返回值是 JSON：true / false
                        if (r != "true") finish()
                    }
                }
            }
        )

        // 先把上次记住的封面灌进内存：stage1 渲染当日缓存时 toJs() 就能直接用，不必等 covers()
        warmCoverCache()
        loadHomeData()
        loadFavorites()
        loadHistory()
        // 前台挂着过零点也要换新一天的推荐（后台不跑，回前台由 onResume 补）
        scheduleDayRollover()

        // 首次进入后台探一次音源（结果落盘，getVisibleSources 据此排除坏源）
        runCatching {
            val app = applicationContext as MelodyFlowApp
            if (com.melodyflow.app.model.SourceHealth.healthyServers(this) == null) {
                scope.launch {
                    kotlinx.coroutines.delay(2500)
                    val r = withContext(Dispatchers.IO) {
                        com.melodyflow.app.model.SourceHealth.probe(this@WebPlayerActivity, app.repository)
                    }
                    r.forEach { android.util.Log.i("Probe", it.server + " ok=" + it.ok + " n=" + it.count) }
                    com.melodyflow.app.model.SourceHealth.saveResults(
                        this@WebPlayerActivity, r.filter { it.ok }.map { it.server }.toSet()
                    )
                }
            }
        }
    }

    /** 收藏（只读，不改任何写入逻辑）。 */
    private fun loadFavorites() {
        val app = applicationContext as MelodyFlowApp
        scope.launch {
            // 反序列化 + toJs + JSON 序列化都在 IO 做：105~200 条在主线程跑会和首屏渲染抢主线程
            val built = withContext(Dispatchers.IO) {
                val rows = runCatching { app.repository.getAllFavoritesDirect() }
                    .getOrDefault(emptyList())
                // FavoriteEntity 与 HistoryEntity 字段同构，还原成可播的 Song 再交给播放器
                val songs = rows.map { f ->
                    Song(
                        id = f.id,
                        name = f.name,
                        artist = f.artist,
                        album = f.album,
                        pic = f.pic,
                        url = f.url,
                        source = f.source,
                        mid = f.mid,
                        vid = f.vid
                    )
                }
                songs to gson.toJson(
                    mapOf("loading" to false, "items" to songs.map { it.toJs() })
                )
            }
            queues["favorites"] = built.first
            favoritesJson = built.second
        }
    }

    /** 播放历史（只读）：HistoryEntity 字段足够还原可播的 Song。 */
    private fun loadHistory() {
        val app = applicationContext as MelodyFlowApp
        scope.launch {
            // 同 loadFavorites：整表映射与 JSON 序列化放 IO，别占首屏主线程。
            // 2026-11-01：历史保留上限提到 1000 首（见 HistoryDao.HISTORY_LIMIT）
            val built = withContext(Dispatchers.IO) {
                val rows = runCatching { app.repository.getHistoryOnce() }
                    .getOrDefault(emptyList())
                val songs = rows.map { h ->
                    Song(
                        id = h.id,
                        name = h.name,
                        artist = h.artist,
                        album = h.album,
                        pic = h.pic,
                        url = h.url,
                        source = h.source,
                        mid = h.mid,
                        vid = h.vid
                    )
                }
                songs to gson.toJson(
                    mapOf("loading" to false, "items" to songs.map { it.toJs() })
                )
            }
            queues["history"] = built.first
            historyJson = built.second
        }
    }

    /**
     * 首页数据（IO 侧取，主线程只做 JSON 序列化后的原子赋值）。
     *
     * @param forceDaily `true` = 手动「换一批」（Bridge.refreshDaily）：**绕过当日缓存**重算今日推荐。
     *   其余调用点（onCreate / onResume / refreshHome / syncDay / 备份恢复）一律走默认 `false`，
     *   即「当天算过就直接用缓存」，不会每次回前台都重算。
     */
    private fun loadHomeData(forceDaily: Boolean = false) {
        val app = applicationContext as MelodyFlowApp

        // ---- 阶段①：本地库 + **当日已算好的推荐**，首帧直接上屏 ----
        // 2026-10-28：原来这里只给「空推荐 + pending」，前端于是先渲染一次「收藏随机兜底」，
        // 等算法回来再整表替换 —— 观感就是每次冷启动都卡一下、还闪一次。
        // 现在把「今天是否已经算过」的判断提到首帧：有当日缓存就**直接用它**（pending=false）；
        // 只有新的一天才走「兜底 + 生成」，生成完写缓存，当天后续每次进入都秒开。
        scope.launch {
            val quick = withContext(Dispatchers.IO) {
                val favIds = runCatching { app.repository.getAllFavoritesDirect().map { it.id } }
                    .getOrDefault(emptyList())
                val hist = runCatching { app.repository.getHistoryOnce().size }.getOrDefault(0)
                val disliked = dislikedIdSet()
                // 2026-10-29：显式传「今天」的日期键（与标签 / 跨天判定同一个键）
                val cachedDaily = runCatching {
                    DailyRecommendCoordinator(this@WebPlayerActivity)
                        .readTodayCache(com.melodyflow.app.util.AppClock.dateKey())
                }.getOrNull().orEmpty().filterNot { s ->
                    s.id in disliked ||
                        s.id.startsWith("/") || s.id.startsWith("content:", true) ||
                        s.source == "local" || s.source == "cache"
                }
                Triple(favIds, hist, cachedDaily)
            }
            val cachedDaily = quick.third
            // 首帧也带上推荐理由（readTodayCache 已从缓存里读出 reasons 表）
            val reasons = DailyRecommendCoordinator.reasonsSnapshot()
            android.util.Log.i(
                "WebHome",
                "stage1 done fav=${quick.first.size} hist=${quick.second} cachedDaily=${cachedDaily.size}"
            )
            if (cachedDaily.isNotEmpty()) {
                // 首帧就能点播：今日推荐表先按缓存填上，stage2 回来再校准。
                // 播放队列只在**空**的时候才跟着填 —— 跨天/重算会在用户听歌途中重新跑这里，
                // 无条件覆盖 queue 会把正在听的歌单换成今日推荐（下一首直接跳歌）。
                queues["daily"] = cachedDaily
                if (queue.isEmpty()) queue = cachedDaily
            }
            favIdsJson = gson.toJson(quick.first)
            publishHome(gson.toJson(
                mapOf(
                    "loading" to false,
                    "pending" to cachedDaily.isEmpty(),
                    "failed" to false,
                    // 这份首屏数据属于哪一天（前端据此校验标签与列表是否同一天）
                    "day" to com.melodyflow.app.util.AppClock.dateKey(),
                    "dayLabel" to com.melodyflow.app.util.AppClock.dayLabel(),
                    "daily" to cachedDaily.map { it.toJsWithWhy(reasons) },
                    "playlists" to emptyList<Any>(),
                    "favoriteCount" to quick.first.size,
                    "favoriteIds" to quick.first,
                    "historyCount" to quick.second,
                    "nickname" to "",
                    "loggedIn" to runCatching {
                        com.melodyflow.app.data.NeteaseAuthManager.isLoggedIn() ||
                            com.melodyflow.app.data.QqAuthManager.isLoggedIn()
                    }.getOrDefault(false)
                )
            ))
        }

        scope.launch {
            android.util.Log.i("WebHome", "stage2 start forceDaily=$forceDaily")
            val payload = runCatching {
                withContext(Dispatchers.IO) {
                    // 四件事**并行**：原先是「daily → playlists → 收藏 → 历史」串行跑，
                    // daily 一次网络就要好几秒，用户看到的就是「卡在读取数据」。
                    val dailyJob = async {
                        runCatching<List<Song>> {
                            // forceDaily=true 时 fetchDaily 内部的当日缓存被绕过，且种子叠加刷新计数
                            // → 同一天内连点几次「换一批」就换几批（用户口径）
                            DailyRecommendCoordinator(this@WebPlayerActivity)
                                .fetchDaily(DailyRecommendCoordinator.DEFAULT_TARGET, force = forceDaily)
                        }.getOrDefault(emptyList())
                    }
                    val playlistsJob = async {
                        runCatching {
                            val r = app.repository.getRecommendPlaylists()
                            val list = (r as? ApiResult.Success<List<Chart>>)?.data ?: emptyList()
                            if (list.isNotEmpty()) list else app.repository.getCharts()
                        }.getOrDefault(emptyList())
                    }
                    val favJob = async {
                        runCatching {
                            app.repository.getAllFavoritesDirect().map { it.id }
                        }.getOrDefault(emptyList())
                    }
                    val histJob = async {
                        runCatching<Int> { app.repository.getHistoryOnce().size }.getOrDefault(0)
                    }

                    val neteaseIn = runCatching {
                        com.melodyflow.app.data.NeteaseAuthManager.isLoggedIn()
                    }.getOrDefault(false)
                    val qqIn = runCatching {
                        com.melodyflow.app.data.QqAuthManager.isLoggedIn()
                    }.getOrDefault(false)
                    val nick = runCatching {
                        if (neteaseIn && com.melodyflow.app.data.NeteaseAuthManager.getNickname().isNotBlank()) {
                            com.melodyflow.app.data.NeteaseAuthManager.getNickname()
                        } else if (qqIn && com.melodyflow.app.data.QqAuthManager.getNickname().isNotBlank()) {
                            com.melodyflow.app.data.QqAuthManager.getNickname()
                        } else ""
                    }.getOrDefault("")

                    val favIds = favJob.await()
                    HomePayload(
                        daily = dailyJob.await(),
                        playlists = playlistsJob.await(),
                        favoriteCount = favIds.size,
                        favoriteIds = favIds,
                        historyCount = histJob.await(),
                        nickname = nick,
                        loggedIn = neteaseIn || qqIn
                    )
                }
            }.getOrNull()

            android.util.Log.i("WebHome", "stage2 done null=${payload == null}")
            if (payload == null) {
                publishHome("{\"loading\":false,\"failed\":true}")
                return@launch
            }

            // 阶段②拿不到结果（断网 / 召回失败）时**保留阶段①的当日缓存**，
            // 否则首屏刚显示出来的当天歌单会被"空列表"反手抹掉。
            // ⚠️ 2026-10-29：这里原来回退到 `queue`（当前播放队列）—— 播放队列可能是刚播的
            // 搜索结果/别的歌单，拿它当今日推荐等于「今日推荐 = 刚播过的那张表」。
            // 现在只回退到 `queues["daily"]`（上一版今日推荐本身）。
            val previousDailyIds = queues["daily"].orEmpty().map { it.id }
            val dailySongs = payload.daily.ifEmpty { queues["daily"].orEmpty() }
            // 推荐理由：与列表同一批生成（rankWithReasons），这里只取快照
            val dailyReasons = DailyRecommendCoordinator.reasonsSnapshot()
            queues["daily"] = dailySongs
            // 播放队列只在「空」或「本来就是上一版今日推荐」时才跟随，别把用户正在听的歌单冲掉
            if (queue.isEmpty() || queue.map { it.id } == previousDailyIds) queue = dailySongs
            playlists = payload.playlists
            favIdsJson = gson.toJson(payload.favoriteIds)
            profileJson = gson.toJson(
                mapOf(
                    "loading" to false,
                    "nickname" to payload.nickname,
                    "loggedIn" to payload.loggedIn,
                    "favoriteCount" to payload.favoriteCount,
                    "favoriteIds" to payload.favoriteIds,
                    "historyCount" to payload.historyCount,
                    "playlistCount" to payload.playlists.size
                )
            )
            publishHome(gson.toJson(
                mapOf(
                    "loading" to false,
                    "pending" to false,
                    "failed" to false,
                    // 这份数据属于哪一天（前端用它核对「标签 vs 列表」是不是同一天）
                    "day" to com.melodyflow.app.util.AppClock.dateKey(),
                    "dayLabel" to com.melodyflow.app.util.AppClock.dayLabel(),
                    // 不喜欢的歌不再出现在今日推荐里（配合下面的算法排除，双保险）
                    "daily" to dailySongs.filterNot { s ->
                        s.id in dislikedIdSet() ||
                            s.id.startsWith("/") || s.id.startsWith("content:", true) ||
                            s.source == "local" || s.source == "cache"
                    }.map { it.toJsWithWhy(dailyReasons) },
                    "playlists" to payload.playlists.map {
                        mapOf("name" to it.name, "server" to it.server, "id" to it.id)
                    },
                    "favoriteCount" to payload.favoriteCount,
                    "favoriteIds" to payload.favoriteIds,
                    "historyCount" to payload.historyCount,
                    "nickname" to payload.nickname,
                    "loggedIn" to payload.loggedIn
                )
            ))
            // 当日推荐刚生成完：顺手把缺的封面补齐落盘，下次进入就是"列表+封面一起到位"
            prefetchMissingCovers(dailySongs)
        }
    }

    // ============================================================
    // 「尝点新东西」探索（2026-10-30）
    // ============================================================

    /**
     * 把一批探索结果序列化成**前端契约** JSON。
     *
     * 形状（字段名与 Web 侧钉死，不得改）：
     * `{"loading":false,"items":[{id,name,artist,album,pic,duration,why,whyLabel}],"counts":{familiar,adjacent,fresh}}`
     *
     * - 基础字段复用 [toJs]（含 `coverFor()` 封面兜底），只在末尾追加 `why` / `whyLabel`；
     * - `why` = [ExploreReason.key]（familiar / adjacent / fresh，前端按它分三组渲染），
     *   `whyLabel` = 中文标签（熟悉的歌手 / 同类曲风 · 新人 / 全新发现）；
     * - `counts` 恒含三个键（某档 0 首也给 0，前端不用判空）。
     */
    private fun explorePayload(batch: ExploreBatch?): String {
        val picks = batch?.picks.orEmpty()
        val counts = batch?.counts().orEmpty()
        return gson.toJson(
            mapOf(
                "loading" to false,
                "items" to picks.map { pick ->
                    // toMutableMap() 返回保序的 LinkedHashMap：基础字段后紧跟 why / whyLabel
                    // （顺序仅供人读日志，前端一律按 key 取）
                    val base = pick.song.toJs().toMutableMap()
                    base["why"] = pick.reason.key
                    base["whyLabel"] = pick.reason.label
                    base
                },
                "counts" to mapOf(
                    "familiar" to (counts[ExploreReason.FAMILIAR] ?: 0),
                    "adjacent" to (counts[ExploreReason.ADJACENT] ?: 0),
                    "fresh" to (counts[ExploreReason.FRESH] ?: 0)
                )
            )
        )
    }

    /** 推 `__mfExplorePushed()`：前端据此重读 [Bridge.explore] 重绘（原生字段变化只能靠钩子通知）。 */
    private fun pushExploreChanged() {
        runCatching {
            web?.evaluateJavascript("(window.__mfExplorePushed && window.__mfExplorePushed())", null)
        }
    }

    /**
     * 拉一批探索结果（每次「换一批」/首次进页面）。
     *
     * @param force `true` = 绕过 coordinator 的会话缓存重抽（用户点「换一批」）。
     *
     * 约定：
     * - 已有请求在飞时**不并发**：force 请求记到 [explorePendingForce]，等当前这批回来立刻重抽；
     * - 成功 → 覆盖 [exploreJson] / [exploreSongs] / `queues["exp"]`，推一次钩子；
     * - 失败 → JSON 回滚到 [exploreLastJson]（上一批成功结果，没有就是空态），开 15s 冷却防轮询风暴，
     *   再推一次钩子 —— 前端据此退出骨架屏，不会卡在 `loading:true`。
     */
    private fun loadExplore(force: Boolean) {
        if (isFinishing || isDestroyed) return
        if (exploreLoading) {
            // 在飞：force 请求不能丢（否则「连点换一批」看着像没反应）
            if (force) explorePendingForce = true
            return
        }
        exploreLoading = true
        scope.launch {
            // coordinator.explore() 内部已是 withContext(Dispatchers.IO)，这里**不再**包一层
            val batch = runCatching {
                DailyRecommendCoordinator(this@WebPlayerActivity)
                    .explore(DailyRecommendCoordinator.DEFAULT_EXPLORE, force = force)
            }.getOrNull()
            exploreLoading = false
            if (batch != null) {
                exploreLoaded = true
                exploreRetryAt = 0L
                val songs = batch.songs()
                exploreSongs = songs
                // 播放队列与「探索页当前这张表」同源：playExplore 用同一份，避免索引错位
                if (songs.isNotEmpty()) queues["exp"] = songs
                exploreLastJson = explorePayload(batch)
                exploreJson = exploreLastJson
            } else {
                // 失败：不标记已加载（下次进页面还能自动重试），但开冷却；
                // JSON 回滚到**上一批成功结果**（没有就空态）—— 绝不能留在 loading:true 骗前端
                exploreRetryAt = System.currentTimeMillis() + EXPLORE_RETRY_COOLDOWN_MS
                exploreJson = exploreLastJson
            }
            android.util.Log.i(
                "WebExplore",
                "explore done force=$force ok=${batch != null} picks=${exploreSongs.size}"
            )
            pushExploreChanged()
            if (explorePendingForce) {
                explorePendingForce = false
                loadExplore(force = true)
            }
        }
    }

    /**
     * 走既有的服务 action（与通知栏 / 小组件 / 耳机键同一条链路）。
     * MusicService 的 `togglePlayPause/playNext/playPrevious` 是 private，
     * 这里不发新 API、不改服务，只复用已经存在的 intent 入口。
     */
    private fun sendAction(action: String) {
        runCatching {
            startService(Intent(this, MusicService::class.java).apply { this.action = action })
        }
    }

    /** 在主线程同步执行并拿返回值（Bridge 方法不能是 suspend，又要读 service 状态）。 */
    private fun <T> runOnUiThread2(block: () -> T): T? {
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) return block()
        val latch = java.util.concurrent.CountDownLatch(1)
        var result: T? = null
        runOnUiThread {
            result = runCatching(block).getOrNull()
            latch.countDown()
        }
        runCatching { latch.await(300, java.util.concurrent.TimeUnit.MILLISECONDS) }
        return result
    }

    private data class HomePayload(
        val daily: List<Song>,
        val playlists: List<Chart>,
        val favoriteCount: Int,
        val favoriteIds: List<String>,
        val historyCount: Int,
        val nickname: String,
        val loggedIn: Boolean
    )

    /** 已触发过缓存的歌曲 id（避免每 600ms 轮询都发一次缓存任务）。 */
    @Volatile
    private var cachedSongId: String? = null

    /**
     * 边听边缓存。
     *
     * 旧实现里 `CacheManager.cacheSong()` 是在已删除的 PlayerActivity 里调的，
     * 换到 Web 前端后**没有任何地方再写缓存** → 听再久「已缓存」也是空的。
     * 这里在切歌时补上，仅对在线歌曲生效（本地曲 cacheSong 会自行跳过）。
     */
    private fun ensureCached(song: Song?) {
        val id = song?.id ?: return
        // 播放时 Song 里本来就带 pic，直接记下来（落盘）：列表补封面就不用再求搜索接口
        // （实测 meting 对 "Highrise (Justus Dobrin Remix)" 这类长标题搜出 0 条）
        runCatching { rememberCovers(mapOf(id to (song.pic ?: ""))) }
        if (id == cachedSongId) return
        cachedSongId = id
        if (song.url != null && !song.url!!.startsWith("http", ignoreCase = true)) return
        val app = applicationContext as MelodyFlowApp
        scope.launch {
            // 只缓存**已收藏**的歌。
            // 之前是"播过就缓存"，听一天下来几 GB —— 用户明确要求只留喜欢的。
            val isFav = runCatching {
                withContext(Dispatchers.IO) { app.repository.isFavoriteSync(id) }
            }.getOrDefault(false)
            if (!isFav) {
                cachedSongId = null      // 没收藏的不占坑，下次收藏后还能再触发
                return@launch
            }
            runCatching {
                withContext(Dispatchers.IO) {
                    com.melodyflow.app.data.CacheManager.getInstance(app).cacheSong(song)
                }
            }
        }
    }

    /** 当前歌曲变化时异步取歌词（只在 id 变化时发请求，避免每帧轮询都打网络）。 */
    private fun ensureLyrics(song: Song?) {
        if (song == null) {
            lyricsSongId = null
            lyricsJson = "{\"loading\":false,\"lrc\":\"\"}"
            return
        }
        if (song.id == lyricsSongId) return
        lyricsSongId = song.id
        lyricsJson = "{\"loading\":true,\"lrc\":\"\"}"
        val app = applicationContext as MelodyFlowApp
        val src = runCatching {
            com.melodyflow.app.model.MusicSource.entries.firstOrNull { it.server == song.source }
        }.getOrNull()
        scope.launch {
            val lrc = runCatching {
                withContext(Dispatchers.IO) {
                    app.repository.getLyrics(
                        id = song.id,
                        source = src,
                        existingLrc = song.lrc,
                        mid = song.mid,
                        title = song.name,
                        artist = song.artist
                    )
                }
            }.getOrNull()
            if (lyricsSongId != song.id) return@launch
            lyricsJson = gson.toJson(mapOf("loading" to false, "lrc" to (lrc ?: "")))
        }
    }

    private fun publishState() {
        val s = svc ?: return
        val song = runCatching { s.currentSongFlow.value }.getOrNull()
        ensureLyrics(song)
        ensureCached(song)
        val playing = runCatching { s.isPlayingFlow.value }.getOrDefault(false)
        val pos = runCatching { s.playbackProgressFlow.value }.getOrDefault(0L)
        val dur = runCatching { s.playbackDurationFlow.value }.getOrDefault(0L)
        val err = runCatching { s.errorMessageFlow.value }.getOrDefault(null as String?)
        val mode = runCatching { s.playModeFlow.value.name }.getOrDefault("SEQUENCE")
        stateJson = gson.toJson(
            mapOf(
                "hasSong" to (song != null),
                "id" to (song?.id ?: ""),
                "playing" to playing,
                "title" to (song?.name ?: ""),
                "artist" to (song?.artist ?: ""),
                "album" to (song?.album ?: ""),
                "pic" to (song?.let { coverFor(it) } ?: ""),
                "position" to pos,
                "duration" to dur,
                "error" to (err ?: ""),
                "mode" to mode,
                "favorite" to (song?.id?.let { id ->
                    runCatching { favIdsJson.contains("\"" + id + "\"") }.getOrDefault(false)
                } ?: false)
            )
        )
    }

    private fun Song.toJs(): Map<String, Any?> = mapOf(
        "id" to id,
        "name" to name,
        "artist" to artist,
        "album" to album,
        // 用记下的封面兜底：补到过的封面下次首屏直接可见，不用再等前端那一轮 covers()
        "pic" to coverFor(this),
        "duration" to duration
    )

    /**
     * 列表项 + 推荐理由（一行小字）。
     *
     * 2026-11-28：用户反馈「推荐不知道为什么推这首」。理由由
     * `DailyRecommendEngine.rankWithReasons()` 给出，按 songId 存在 `DailyRecommendCoordinator` 里，
     * 这里只负责拼进 JSON（前端读 `song.why`），**不改列表其余字段**。
     */
    private fun Song.toJsWithWhy(reasons: Map<String, String>): Map<String, Any?> {
        val why = reasons[id]
        return if (why.isNullOrBlank()) toJs() else toJs() + ("why" to why)
    }

    /** JS ↔ 原生：只暴露最小面（列表/播放/收藏），全部在主线程处理。 */
    inner class Bridge {

        @JavascriptInterface
        fun jsError(msg: String) {
            android.util.Log.e("WebConsole", "JS ERROR: $msg")
        }

        @JavascriptInterface
        fun home(): String = homeJson

        /**
         * 强制重建首页数据。
         * 之前前端只能读 homeJson（内存里那份），点完"不喜欢"重新拉到的还是旧列表 ——
         * 所以那首歌一直挂在今日推荐里。
         */
        @JavascriptInterface
        fun refreshHome() {
            runCatching { this@WebPlayerActivity.loadHomeData() }
        }

        @JavascriptInterface
        fun state(): String = stateJson

        /**
         * 沉浸播放器进出时锁定/恢复 Activity 方向（2026-11-26 · 2.5.16 精修）。
         * 用户要求「无论横竖屏，进入沉浸固定横屏」：
         * · 进入用 SCREEN_ORIENTATION_LANDSCAPE **硬锁**（不依赖重力传感器/自动旋转开关）——
         *   SENSOR_LANDSCAPE 在 MIUI / Android 15+ 上会被「自动旋转关闭」等系统策略覆盖，
         *   真机实测过窄屏竖持进入仍是竖屏（audit/.../immersive-refine-2516/01-before-*.png）。
         *   硬锁对横/竖屏物理起点都稳定，旋转到横屏后 configChanges 接住、前端主动重排。
         * · 退出恢复 USER（跟随系统），一次配对、不留残留锁。
         * configChanges 已含 orientation/screenSize，Activity 不重建、WebView DOM 不丢。
         */
        @JavascriptInterface
        fun immersiveOrientation(on: Boolean) {
            runOnUiThread {
                runCatching {
                    immersiveOrientationOn = on
                    requestedOrientation = if (on) {
                        android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                    } else {
                        android.content.pm.ActivityInfo.SCREEN_ORIENTATION_USER
                    }
                    android.util.Log.i("ImmersiveOrientation", "immersive=$on requestedOrientation=$requestedOrientation")
                }
            }
        }

        /** 前端 60fps 自检采样上报，logcat 打点（不打印用户数据）。 */
        @JavascriptInterface
        fun immersivePerf(tag: String) {
            android.util.Log.i("ImmersivePerf", tag)
        }

        /** 沉浸层进入：订阅真实 PCM 频谱（退沉浸必须配对 release，后台零开销）。 */
        @JavascriptInterface
        fun immersiveSpectrumStart() {
            com.melodyflow.app.audio.ImmersiveSpectrum.acquire()
        }

        /** 沉浸层退出：释放频谱订阅并清零。 */
        @JavascriptInterface
        fun immersiveSpectrumStop() {
            com.melodyflow.app.audio.ImmersiveSpectrum.release()
        }

        /** 24 条对数分频能量（0..1 JSON 数组），由真实 ExoPlayer PCM FFT 计算。 */
        @JavascriptInterface
        fun immersiveSpectrum(): String =
            com.melodyflow.app.audio.ImmersiveSpectrum.bandsJson()

        @JavascriptInterface
        fun playDaily(index: Int) {
            runOnUiThread {
                val q = queue
                if (q.isEmpty() || index !in q.indices) return@runOnUiThread
                svc?.let {
                    it.setPlaylist(q, index)
                    it.playCurrent()
                }
            }
        }

        /** 播放推荐歌单第 [index] 张：曲目现拉，拉回后整体入队并起播。 */
        @JavascriptInterface
        fun playPlaylist(index: Int) {
            val chart = playlists.getOrNull(index) ?: return
            val app = applicationContext as MelodyFlowApp
            scope.launch {
                val songs = runCatching {
                    withContext(Dispatchers.IO) { app.repository.getChart(chart.server, chart.id) }
                }.getOrDefault(emptyList())
                if (songs.isEmpty()) return@launch
                queue = songs
                svc?.let {
                    it.setPlaylist(songs, 0)
                    it.playCurrent()
                }
            }
        }

        @JavascriptInterface
        fun favoriteIds(): String = favIdsJson

        /**
         * 切换收藏。写库走既有 repository（addFavorite / removeFavorite），不新增任何表。
         *
         * ⚠️ 这三个方法都是 suspend，`@JavascriptInterface` 又不能是 suspend，
         * 所以这里「乐观返回 + 异步落库」：JS 立即反转心形，下一轮 favoriteIds() 轮询校正真值。
         */
        @JavascriptInterface
        fun toggleFavorite(songId: String) {
            // 队列里找不到时退回「正在播放的那首歌」：
            // 用户从搜索/收藏等入口播的歌不一定在当前队列里，之前这里直接 return
            // → 点收藏毫无反应（"收藏功能没做"的观感来源）。
            // 2026-10-28：再补两道兜底 —— songId 为空时直接用当前曲；队列里按 id 找不到时也用当前曲，
            // 并把实际写入的 id 对齐（跨源回退后 service 里的 Song 可能与队列里的 id 不同）。
            val current = runCatching { svc?.currentSongFlow?.value }.getOrNull()
            val targetId = songId.ifBlank { current?.id ?: "" }
            if (targetId.isBlank()) {
                android.util.Log.w("Fav", "toggle ignored: empty id (songId=$songId svc=${svc != null})")
                return
            }
            val found = queues.values.firstNotNullOfOrNull { list -> list.firstOrNull { it.id == targetId } }
                ?: queue.firstOrNull { it.id == targetId }
            val song = found ?: current
            if (song == null) {
                android.util.Log.w("Fav", "toggle ignored: no Song for id=$targetId (queues=${queues.size})")
                return
            }
            val entity = if (song.id == targetId) song else song.copy(id = targetId)
            val app = applicationContext as MelodyFlowApp
            scope.launch {
                val wasFav = runCatching { app.repository.isFavoriteSync(targetId) }.getOrDefault(false)
                val err = runCatching {
                    withContext(Dispatchers.IO) {
                        if (wasFav) app.repository.removeFavorite(targetId)
                        else app.repository.addFavorite(entity)
                    }
                }.exceptionOrNull()
                // 落库后回读真值：写失败（Room 约束/并发）时这里会暴露出来，而不是静默"点不动"
                val nowFav = runCatching { app.repository.isFavoriteSync(targetId) }.getOrDefault(false)
                android.util.Log.i(
                    "Fav",
                    "toggle id=$targetId from=${if (found != null) "queue" else "service"} " +
                        "was=$wasFav now=$nowFav err=${err?.message}"
                )
                if (!wasFav && !nowFav) {
                    android.util.Log.e("Fav", "favorite NOT persisted for $targetId (${entity.name})")
                }
                // 同步刷新 id 集合：之前是异步刷新，JS 下一次轮询（600ms）前状态还是旧的，
                // 表现就是"收藏点不动 / 取消不掉"。这里直接等 IO 结果再返回。
                val rows = runCatching {
                    withContext(Dispatchers.IO) { app.repository.getAllFavoritesDirect() }
                }.getOrDefault(emptyList())
                // 2026-10-29：**列表也要同步**。之前只刷新了 id 集合，`favoritesJson`（「我喜欢」页的数据源）
                // 仍是上一次 loadFavorites 的旧快照 → 收藏完必须重启 App 才能在列表里看到。
                val songs = rows.map { f ->
                    Song(
                        id = f.id, name = f.name, artist = f.artist, album = f.album,
                        pic = f.pic, url = f.url, source = f.source, mid = f.mid, vid = f.vid
                    )
                }
                queues["favorites"] = songs
                favoritesJson = gson.toJson(
                    mapOf("loading" to false, "items" to songs.map { it.toJs() })
                )
                favIdsJson = gson.toJson(songs.map { it.id })
                runCatching { publishState() }
                // 通知前端：收藏集合变了（重画「我喜欢」列表 + 各处计数）
                runCatching {
                    web?.evaluateJavascript("(window.__mfFavChanged && window.__mfFavChanged())", null)
                }
            }
        }

        /** 打开第 [index] 张推荐歌单：拉曲目后缓存为 kind = "pl<index>"。 */
        @JavascriptInterface
        fun openPlaylist(index: Int) {
            val chart = playlists.getOrNull(index) ?: return
            playlistSeq += 1
            val my = playlistSeq
            playlistJson = "{\"seq\":$my,\"loading\":true,\"index\":$index,\"title\":\"\",\"items\":[]}"
            val app = applicationContext as MelodyFlowApp
            scope.launch {
                val songs = runCatching {
                    withContext(Dispatchers.IO) { app.repository.getChart(chart.server, chart.id) }
                }.getOrDefault(emptyList())
                if (my != playlistSeq) return@launch
                queues["pl$index"] = songs
                playlistJson = gson.toJson(
                    mapOf(
                        "seq" to my,
                        "loading" to false,
                        "index" to index,
                        "title" to chart.name,
                        "items" to songs.map { it.toJs() }
                    )
                )
            }
        }

        @JavascriptInterface
        fun playlistTracksResult(): String = playlistJson

        @JavascriptInterface
        fun lyrics(): String = lyricsJson

        @JavascriptInterface
        fun profile(): String = profileJson

        /** 重新计算账号态（登录/退出后调用）。 */
        fun loadProfile() {
            val app = applicationContext as MelodyFlowApp
            scope.launch {
                val ne = runCatching { com.melodyflow.app.data.NeteaseAuthManager.isLoggedIn() }.getOrDefault(false)
                val qq = runCatching { com.melodyflow.app.data.QqAuthManager.isLoggedIn() }.getOrDefault(false)
                val nick = runCatching {
                    if (ne) com.melodyflow.app.data.NeteaseAuthManager.getNickname()
                    else if (qq) com.melodyflow.app.data.QqAuthManager.getNickname()
                    else ""
                }.getOrDefault("")
                val favs = runCatching {
                    withContext(Dispatchers.IO) { app.repository.getAllFavoritesDirect().size }
                }.getOrDefault(0)
                val hist = runCatching {
                    withContext(Dispatchers.IO) { app.repository.getHistoryOnce().size }
                }.getOrDefault(0)
                val pls = runCatching {
                    withContext(Dispatchers.IO) {
                        com.melodyflow.app.data.CustomPlaylistRepository(
                            com.melodyflow.app.db.MusicDatabase.getInstance(app)
                        ).getPlaylistsOnce().size
                    }
                }.getOrDefault(0)
                profileJson = gson.toJson(
                    mapOf(
                        "loading" to false,
                        "loggedIn" to (ne || qq),
                        // 平台标志：设置页据此显示「退出登录」或对应平台的登录入口（实时同步）
                        "netease" to ne,
                        "qq" to qq,
                        "nickname" to nick,
                        "favoriteCount" to favs,
                        "historyCount" to hist,
                        "playlistCount" to pls
                    )
                )
                // 账号态可能变了（登录页返回 / 退出登录）→ 推给前端立即重绘
                runCatching {
                    web?.evaluateJavascript("(window.__mfProfileChanged && window.__mfProfileChanged())", null)
                }
            }
        }

        @JavascriptInterface
        fun favorites(): String = favoritesJson

        @JavascriptInterface
        fun history(): String = historyJson

        /** 触发一次搜索；结果由 [searchResult] 轮询取（seq 对不上就继续等）。 */
        @JavascriptInterface
        fun search(q: String) {
            val keyword = q.trim()
            if (keyword.isEmpty()) {
                searchJson = "{\"seq\":0,\"loading\":false,\"items\":[]}"
                return
            }
            searchSeq += 1
            val my = searchSeq
            searchJson = "{\"seq\":$my,\"loading\":true,\"items\":[]}"
            val app = applicationContext as MelodyFlowApp
            scope.launch {
                val result = runCatching {
                    withContext(Dispatchers.IO) {
                        when (val r = app.repository.search(keyword)) {
                            is ApiResult.Success -> r.data
                            else -> emptyList()
                        }
                    }
                }.getOrDefault(emptyList())
                if (my != searchSeq) return@launch
                queues["search"] = result
                searchJson = gson.toJson(
                    mapOf("seq" to my, "loading" to false, "items" to result.map { it.toJs() })
                )
            }
        }

        @JavascriptInterface
        fun searchResult(): String = searchJson

        /** 播放某个列表（daily / favorites / history / search）里的第 [index] 首。 */
        @JavascriptInterface
        fun playList(kind: String, index: Int) {
            runOnUiThread {
                val q = queues[kind] ?: if (kind == "daily") queue else return@runOnUiThread
                if (q.isEmpty() || index !in q.indices) return@runOnUiThread
                queue = q
                svc?.let {
                    it.setPlaylist(q, index)
                    it.playCurrent()
                }
            }
        }

        /**
         * 按 songId 播放 —— **列表点击必须走这里，不要用索引**。
         *
         * 事故：JS 渲染的顺序和原生 `queues[kind]` 的顺序可能不一致
         * （首页兜底列表 = 「历史里过滤掉收藏」的子集，索引整体错位），
         * 结果点 A 播成 B。这里改为在所有队列里按 id 反查真实索引。
         */
        @JavascriptInterface
        fun playSong(songId: String) {
            runOnUiThread {
                val hit = queues.entries.firstOrNull { e -> e.value.any { it.id == songId } }
                val list = hit?.value ?: queue
                val idx = list.indexOfFirst { it.id == songId }
                if (idx < 0 || list.isEmpty()) {
                    android.util.Log.w("WebPlayer", "playSong miss: $songId (queue size=${list.size})")
                    return@runOnUiThread
                }
                queue = list
                svc?.let {
                    it.setPlaylist(list, idx)
                    it.playCurrent()
                }
            }
        }

        /** 拖动进度条：直接走 MusicService 现有的 seekTo（MediaPlayer.seekTo）。 */
        /** 循环切换播放模式：顺序 → 随机 → 单曲 → 列表循环。返回切换后的模式名。 */
        @JavascriptInterface
        fun cyclePlayMode(): String {
            val s = svc ?: return "SEQUENCE"
            return runOnUiThread2 {
                val order = MusicService.PlayMode.entries
                val cur = runCatching { s.playModeFlow.value }.getOrDefault(MusicService.PlayMode.SEQUENCE)
                val next = order[(order.indexOf(cur) + 1) % order.size]
                runCatching { s.setPlayMode(next) }
                // 立刻回推一次状态：不等 600ms 轮询，避免「点了没反应/模式不同步」
                runCatching { publishState() }
                next.name
            } ?: "SEQUENCE"
        }

        /** 定时关闭（分钟）；0 = 取消。走既有 ACTION_SET_SLEEP_TIMER。 */
        @JavascriptInterface
        fun sleepTimer(minutes: Int) {
            runCatching {
                startService(
                    Intent(this@WebPlayerActivity, MusicService::class.java).apply {
                        action = MusicService.ACTION_SET_SLEEP_TIMER
                        putExtra(MusicService.EXTRA_TIMER_MINUTES, minutes)
                    }
                )
            }
        }

        /** 当前播放队列（用于播放器的「队列」浮层）。 */
        @JavascriptInterface
        fun queue(): String {
            val list = queue
            return gson.toJson(mapOf("items" to list.map { it.toJs() }))
        }

        /** 听歌识曲：以底部弹层打开（与旧主界面同一个 RecognizerFragment）。 */
        /** 构建「我的歌单」JSON（同步，供增删改后立刻回显）。 */
        private suspend fun buildMyPlaylistsJson(): String {
            val app = applicationContext as MelodyFlowApp
            val list = runCatching {
                withContext(Dispatchers.IO) {
                    val repo = com.melodyflow.app.data.CustomPlaylistRepository(
                        com.melodyflow.app.db.MusicDatabase.getInstance(app)
                    )
                    repo.getPlaylistsOnce().map { p ->
                        mapOf(
                            "id" to p.id,
                            "name" to p.name,
                            "source" to p.source,
                            "count" to runCatching { repo.getPlaylistSongs(p.id).size }.getOrDefault(0)
                        )
                    }
                }
            }.getOrDefault(emptyList())
            return gson.toJson(mapOf("loading" to false, "items" to list))
        }

        /**
         * 拉一次「我的歌单」。
         *
         * ⚠️ 这里用同步等待（≤900ms）而不是纯异步：删除/重命名后前端会立刻调用它重绘，
         * 若还是异步，前端读到的仍是旧 JSON —— 表现就是"删了但列表没变"。
         */
        @JavascriptInterface
        fun loadMyPlaylists() {
            val json = runBlockingShort { buildMyPlaylistsJson() }
            if (json != null) myPlaylistsJson = json
        }

        @JavascriptInterface
        fun myPlaylists(): String = myPlaylistsJson

        /** 打开我的歌单第 [index] 张，曲目缓存为 kind = "my<index>"。 */
        @JavascriptInterface
        fun openMyPlaylist(index: Int) {
            val raw = runCatching {
                gson.fromJson(myPlaylistsJson, Map::class.java)["items"]
            }.getOrNull() ?: return
            val items = runCatching { raw as List<Map<String, Any>> }.getOrNull() ?: return
            val item = items.getOrNull(index) ?: return
            val id = (item["id"] as? Number)?.toLong() ?: return
            val title = item["name"] as? String ?: ""
            myPlaylistSeq += 1
            val my = myPlaylistSeq
            myPlaylistJson = "{\"seq\":$my,\"loading\":true,\"index\":$index,\"title\":\"\",\"items\":[]}"
            val app = applicationContext as MelodyFlowApp
            scope.launch {
                val songs = runCatching {
                    withContext(Dispatchers.IO) {
                        com.melodyflow.app.data.CustomPlaylistRepository(
                            com.melodyflow.app.db.MusicDatabase.getInstance(app)
                        ).getPlaylistSongsAsSong(id)
                    }
                }.getOrDefault(emptyList())
                if (my != myPlaylistSeq) return@launch
                queues["my$index"] = songs
                myPlaylistJson = gson.toJson(
                    mapOf("seq" to my, "loading" to false, "index" to index, "title" to title,
                        "items" to songs.map { it.toJs() })
                )
            }
        }

        @JavascriptInterface
        fun myPlaylistTracksResult(): String = myPlaylistJson

        /** 已缓存歌曲数 / 本地歌曲数（资料库计数用，只读）。 */
        @JavascriptInterface
        fun libraryStats(): String {
            val app = applicationContext as MelodyFlowApp
            val cached = runCatching {
                java.io.File(app.cacheDir, "audio").listFiles()?.count { it.length() > 0 } ?: 0
            }.getOrDefault(0)
            val local = 0
            return gson.toJson(mapOf("cached" to cached, "local" to local))
        }

        /** 打开登录页（"netease" / "qq"）。登录模块必须保留入口。 */
        // ==================== 封面补全 ====================

        /**
         * 给列表补封面。
         *
         * 收藏记录里 `pic` 是空的（收藏时只存了 id/歌名/歌手），所以「我喜欢的歌」
         * 拼出来的列表全是占位符。这里按 id 批量回查网易云封面：
         * 命中的立刻返回，缺失的异步补齐（下次轮询就能看到）。
         */
        @JavascriptInterface
        fun covers(idsCsv: String): String {
            val ids = idsCsv.split(",").map { it.trim() }.filter { it.isNotEmpty() }
            if (ids.isEmpty()) return "{}"
            val hit = LinkedHashMap<String, String>()
            ids.forEach { id -> picCache[id]?.let { hit[id] = it } }

            // 只对"像网易云 id"的缺失项发请求（纯数字、长度合理）
            val missing = ids.filter { id ->
                id !in hit && id.length in 4..12 && id.all { it.isDigit() }
            }.take(30)
            if (missing.isNotEmpty()) {
                val app = applicationContext as MelodyFlowApp
                scope.launch {
                    runCatching {
                        val arg = "[" + missing.joinToString(",") + "]"
                        withContext(Dispatchers.IO) { app.repository.fetchCoversByNeteaseIds(arg) }
                    }.getOrDefault(emptyMap())
                        // 命中即落盘：下次冷启动直接可用，不再走网络
                        .also { rememberCovers(it) }
                }
            }
            android.util.Log.i("CoverLog", "byId ids=" + ids.size + " hit=" + hit.size + " miss=" + missing.size)
            return gson.toJson(hit)
        }

        /**
         * 按「歌名 + 歌手」补封面。
         *
         * `covers()` 只能处理纯数字的网易云 id；QQ / 酷我 / B站的 id 结构不同，
         * 那些歌就永远补不上（用户看到的"还有部分歌没封面"）。
         * 这里用搜索兜底：每次最多补 8 首，避免一次性发太多请求拖慢页面。
         *
         * 2026-10-28：8 首改成**并行**发起。原来是同一协程里逐个 await，
         * 每首一次完整搜索（600ms~2s），8 首串着走要 5~15 秒，
         * 而前端只有 6 轮重试窗口 —— 结果就是"补到一半就停了"。
         */
        @JavascriptInterface
        fun coversByText(pairsCsv: String): String {
            val out = LinkedHashMap<String, String>()
            val items = pairsCsv.split(",").mapNotNull { p ->
                val parts = p.split("|")
                if (parts.size < 2) return@mapNotNull null
                Triple(parts[0].trim(), parts[1].trim(), parts.getOrElse(2) { "" }.trim())
            }.filter { it.first.isNotBlank() && it.second.isNotBlank() }

            items.forEach { (id, _, _) -> picCache[id]?.let { out[id] = it } }
            val missing = items.filter { it.first !in out }.take(8)
            android.util.Log.i("CoverLog", "byText items=" + items.size + " hit=" + out.size + " missing=" + missing.size)
            if (missing.isEmpty()) return gson.toJson(out)

            val app = applicationContext as MelodyFlowApp
            scope.launch {
                val found = missing.map { (id, name, artist) ->
                    async(Dispatchers.IO) {
                        // 洗净查询词：带 (Remix) / （热播版）后缀的长歌名，meting 搜不出结果
                        // 实测 "Highrise (Justus Dobrin Remix)" → 0 条，"Highrise" → 有结果
                        val cleanName = name.replace(Regex("[(（\\[【].*?[)）\\]】]"), " ")
                            .replace(Regex("\\s+"), " ")
                            .trim()
                        val query = cleanName.ifBlank { name.trim() }.take(24)
                        val res = runCatching { app.repository.search(query) }.getOrNull()
                            as? ApiResult.Success<List<Song>>
                        val first = res?.data?.firstOrNull { !it.pic.isNullOrBlank() }
                            ?: res?.data?.firstOrNull()
                        val pic = first?.pic
                        android.util.Log.i(
                            "Cover",
                            "q=" + query + " ret=" + (res?.data?.size ?: -1) +
                                " pic=" + (if (pic.isNullOrBlank()) "none" else "ok")
                        )
                        if (pic.isNullOrBlank()) id to "" else id to pic
                    }
                }.mapNotNull { job -> job.await().takeIf { it.second.isNotBlank() } }.toMap()
                rememberCovers(found)
            }
            return gson.toJson(out)
        }

        // ==================== 音源自检 ====================
        @Volatile
        private var sourceHealthJson: String = "{\"loading\":true,\"items\":[]}"

        @JavascriptInterface
        fun sourceHealth(): String = sourceHealthJson

        /** 逐源探测搜索是否可用；结果落盘，不可用的源从此不进可见列表。 */
        @JavascriptInterface
        fun probeSources() {
            val app = applicationContext as MelodyFlowApp
            scope.launch {
                sourceHealthJson = "{\"loading\":true,\"items\":[]}"
                val results = runCatching {
                    withContext(Dispatchers.IO) {
                        com.melodyflow.app.model.SourceHealth.probe(this@WebPlayerActivity, app.repository)
                    }
                }.getOrDefault(emptyList())
                val ok = results.filter { it.ok }.map { it.server }.toSet()
                if (results.isNotEmpty()) {
                    com.melodyflow.app.model.SourceHealth.saveResults(this@WebPlayerActivity, ok)
                }
                results.forEach { android.util.Log.i("Probe", it.server + " ok=" + it.ok + " n=" + it.count) }
                sourceHealthJson = gson.toJson(
                    mapOf(
                        "loading" to false,
                        "items" to results.map {
                            mapOf(
                                "server" to it.server, "name" to it.name, "ok" to it.ok,
                                "count" to it.count, "ms" to it.ms, "error" to it.error
                            )
                        },
                        "okCount" to ok.size,
                        "total" to results.size
                    )
                )
            }
        }

        // ==================== 背景图自定义 ====================
        /**
         * 保存用户选的背景图（前端已压到 1440 内再传 base64，避免大图 OOM）。
         * 存应用私有目录，返回绝对路径给前端拼 file:// URL。
         */
        @JavascriptInterface
        fun saveBackground(dataUrl: String): String {
            return runCatching {
                val base64 = dataUrl.substringAfter(",", dataUrl)
                val bytes = android.util.Base64.decode(base64, android.util.Base64.DEFAULT)
                val dir = java.io.File(filesDir, "webmvp").apply { mkdirs() }
                val f = java.io.File(dir, "custom_bg.jpg")
                f.writeBytes(bytes)
                f.absolutePath
            }.getOrDefault("")
        }

        @JavascriptInterface
        fun backgroundPath(): String {
            val f = java.io.File(filesDir, "webmvp/custom_bg.jpg")
            return if (f.exists() && f.length() > 0) f.absolutePath else ""
        }

        @JavascriptInterface
        fun clearBackground() {
            runCatching { java.io.File(filesDir, "webmvp/custom_bg.jpg").delete() }
        }

        // ==================== 缓存维护 ====================
        /**
         * 重新缓存：把「已缓存」列表里的每一首都重新走一次下载。
         *
         * 之前的按钮只是清空（空壳）。这里真的重新下载：先清空旧缓存，
         * 再逐首 CacheManager.cacheSong()，并把进度写进 cacheJson.progress 供前端显示。
         */
        @JavascriptInterface
        fun recacheAll() {
            val app = applicationContext as MelodyFlowApp
            scope.launch {
                val cm = com.melodyflow.app.data.CacheManager.getInstance(app)
                // 目标列表：优先用「已缓存」页当前的歌曲，其次回落到 DB 里的缓存记录，
                // 最后才用当前播放队列 —— 之前只读 queues，没进过已缓存页就永远是空的（点了没反应）。
                var targets = queues["cache"].orEmpty()
                if (targets.isEmpty()) {
                    targets = runCatching {
                        withContext(Dispatchers.IO) {
                            cm.getCachedSongs().first().map { e ->
                                Song(
                                    id = e.songId, name = e.songName, artist = e.artist,
                                    album = e.album, pic = e.pic,
                                    // ⚠️ url 必须留空：cacheSong() 见到非 http 路径会直接 return false
                                    // （那是给"本地文件不缓存"用的判断），传 filePath 就等于永远重载失败。
                                    url = null,
                                    duration = 0, source = "cache"
                                )
                            }
                        }
                    }.getOrDefault(emptyList())
                }
                if (targets.isEmpty()) targets = queue
                if (targets.isEmpty()) {
                    // 没有任何可重载的目标：明确回一个 failed，前端据此提示，而不是静默无反应
                    cacheJson = gson.toJson(
                        mapOf(
                            "loading" to false,
                            "items" to emptyList<Any>(),
                            "progress" to 0,
                            "total" to 0,
                            "message" to "没有可重新缓存的歌曲"
                        )
                    )
                    return@launch
                }
                myRecacheTotal = targets.size
                myRecacheDone = 0
                runCatching { withContext(Dispatchers.IO) { cm.clearAllCache() } }
                for (song in targets) {
                    runCatching { withContext(Dispatchers.IO) { cm.cacheSong(song) } }
                    myRecacheDone += 1
                    loadCachedSongs()
                    cacheJson = cacheJson.replaceFirst("}", ",\"progress\":$myRecacheDone,\"total\":$myRecacheTotal}")
                }
                loadCachedSongs()
            }
        }

        @Volatile
        private var myRecacheDone = 0

        @Volatile
        private var myRecacheTotal = 0

        // ==================== 账号 ====================
        /** 退出登录：kind = netease / qq / all */
        @JavascriptInterface
        fun logout(kind: String) {
            val app = applicationContext as MelodyFlowApp
            scope.launch {
                withContext(Dispatchers.IO) {
                    if (kind == "netease" || kind == "all") {
                        runCatching { com.melodyflow.app.data.NeteaseAuthManager.clearLogin() }
                    }
                    if (kind == "qq" || kind == "all") {
                        runCatching { com.melodyflow.app.data.QqAuthManager.clearLogin() }
                    }
                    if (kind == "netease" || kind == "all") {
                        runCatching { app.repository.logout() }
                    }
                }
                // 清完立刻刷新账号态与首页
                runCatching { loadProfile() }
                runCatching { loadHomeData() }
            }
        }

        // ==================== 登录账号的收藏歌单 ====================
        @Volatile
        private var userPlJson: String = "{\"loading\":true,\"items\":[]}"

        @Volatile
        private var userPlList: List<Chart> = emptyList()

        @JavascriptInterface
        fun userPlaylists(): String = userPlJson

        /** 拉取当前登录账号的收藏歌单（网易云 + QQ 合并）。 */
        @JavascriptInterface
        fun loadUserPlaylists() {
            val app = applicationContext as MelodyFlowApp
            scope.launch {
                val list = runCatching {
                    withContext(Dispatchers.IO) {
                        val ne = runCatching { app.repository.getCurrentNeteaseUserPlaylists() }.getOrNull()
                        val qq = runCatching { app.repository.getQqUserPlaylists() }.getOrNull()
                        val a = (ne as? ApiResult.Success<List<Chart>>)?.data.orEmpty()
                        val b = (qq as? ApiResult.Success<List<Chart>>)?.data.orEmpty()
                        (a + b).distinctBy { it.server + it.id }
                    }
                }.getOrDefault(emptyList())
                userPlList = list
                userPlJson = gson.toJson(
                    mapOf(
                        "loading" to false,
                        "items" to list.map {
                            mapOf("id" to it.id, "name" to it.name, "server" to it.server)
                        }
                    )
                )
            }
        }

        /** 打开收藏歌单第 [index] 张（曲目缓存为 kind = "up<index>"）。 */
        @JavascriptInterface
        fun openUserPlaylist(index: Int) {
            val chart = userPlList.getOrNull(index) ?: return
            myPlaylistSeq += 1
            val my = myPlaylistSeq
            myPlaylistJson = "{\"seq\":$my,\"loading\":true,\"index\":$index,\"title\":\"\",\"items\":[]}"
            val app = applicationContext as MelodyFlowApp
            scope.launch {
                val songs = runCatching {
                    withContext(Dispatchers.IO) { app.repository.getChart(chart.server, chart.id) }
                }.getOrDefault(emptyList())
                if (my != myPlaylistSeq) return@launch
                queues["up$index"] = songs
                myPlaylistJson = gson.toJson(
                    mapOf(
                        "seq" to my,
                        "loading" to false,
                        "index" to index,
                        "title" to chart.name,
                        "items" to songs.map { it.toJs() }
                    )
                )
            }
        }

        // ==================== 我的歌单 增删改 ====================
        /**
         * 这些方法都用「最多等 800ms」的同步等待把结果带回给 JS：
         * Room 写操作通常几毫秒就完成，同步返回能让前端立刻刷新列表，
         * 不必再引入一轮轮询协议（简单、可控）。
         */
        private fun plRepo(): com.melodyflow.app.data.CustomPlaylistRepository =
            com.melodyflow.app.data.CustomPlaylistRepository(
                com.melodyflow.app.db.MusicDatabase.getInstance(applicationContext)
            )

        private fun <T> runBlockingShort(timeoutMs: Long = 900, block: suspend () -> T): T? {
            var out: T? = null
            val latch = java.util.concurrent.CountDownLatch(1)
            scope.launch {
                out = runCatching { withContext(Dispatchers.IO) { block() } }.getOrNull()
                latch.countDown()
            }
            runCatching { latch.await(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS) }
            return out
        }

        @JavascriptInterface
        fun createPlaylist(name: String): Boolean {
            val n = name.trim()
            if (n.isEmpty()) return false
            val ok = runBlockingShort {
                val repo = plRepo()
                if (repo.isNameTaken(n)) false
                else { repo.createPlaylist(n); true }
            } ?: false
            if (ok) runCatching { loadMyPlaylists() }
            return ok
        }

        @JavascriptInterface
        fun renamePlaylist(index: Int, name: String): Boolean {
            val n = name.trim()
            if (n.isEmpty()) return false
            val id = playlistIdAt(index) ?: return false
            val ok = runBlockingShort {
                val repo = plRepo()
                if (repo.isNameTaken(n, excludeId = id)) false
                else { repo.renamePlaylist(id, n); true }
            } ?: false
            if (ok) runCatching { loadMyPlaylists() }
            return ok
        }

        @JavascriptInterface
        fun deletePlaylist(index: Int): Boolean {
            val id = playlistIdAt(index) ?: return false
            val ok = runBlockingShort { plRepo().deletePlaylist(id); true } ?: false
            if (ok) runCatching { loadMyPlaylists() }
            return ok
        }

        /** 从第 [index] 张歌单里移除第 [songIndex] 首。 */
        @JavascriptInterface
        fun removePlaylistSong(index: Int, songIndex: Int): Boolean {
            val id = playlistIdAt(index) ?: return false
            val ok = runBlockingShort {
                val repo = plRepo()
                val entities = repo.getPlaylistSongs(id)
                val target = entities.getOrNull(songIndex)
                if (target == null) false else { repo.removeSong(id, target); true }
            } ?: false
            if (ok) runCatching { openMyPlaylist(index) }
            return ok
        }

        /** 从缓存的「我的歌单」JSON 里取第 index 张的 id。 */
        private fun playlistIdAt(index: Int): Long? = runCatching {
            val root = gson.fromJson(myPlaylistsJson, Map::class.java)
            val items = root["items"] as List<Map<String, Any>>
            (items.getOrNull(index)?.get("id") as? Number)?.toLong()
        }.getOrNull()

        // ==================== 歌单导入（2026-11-17，v2.5.6）====================
        // 契约（与前端钉死，字段名不得改）：
        //   importProbe(text) → {stage, message}   链接探测（同步、≤3s）
        //   importStart(payload, name) → Boolean  启动导入（异步，进度/结果走 importResult 轮询）
        //   importResult() → {seq, stage, message, name?, found?, missing?, duplicates?, skipped?, done?, total?}
        // stage ∈ idle | loading | done | error | unsupported
        @Volatile
        private var importJson: String = "{\"stage\":\"idle\"}"
        private var importSeq = 0

        /** 线程安全地写导入状态（JS 线程轮询读，导入协程写）。 */
        private fun importPut(map: Map<String, Any?>) {
            importJson = gson.toJson(map)
        }

        /**
         * 链接探测：识别平台并回提示（不拉曲目，不建歌单）。
         * 网易云短链 163cn.tv 会在线跟随一次 302（≤3s）；失败仍返回短链提示，点「开始导入」会重试。
         */
        @JavascriptInterface
        fun importProbe(text: String): String {
            val t = text.trim()
            if (t.isEmpty()) return "{\"stage\":\"idle\"}"
            val repo = (applicationContext as MelodyFlowApp).repository
            val link = runBlockingShort(3500) { repo.resolvePlaylistLink(t) }
                ?: PlaylistImportParser.parseLink(t)
            return when (link) {
                is PlaylistImportParser.LinkParseResult.Platform ->
                    "{\"stage\":\"link\",\"message\":\"已识别 " + link.source.displayName + " 歌单，点开始导入拉取\"}"
                is PlaylistImportParser.LinkParseResult.FallbackId -> {
                    val cur = com.melodyflow.app.model.MusicSourceManager.getCurrentSource()
                    "{\"stage\":\"link\",\"message\":\"未认出平台，将按当前音源（" + cur.displayName + "）解析\"}"
                }
                is PlaylistImportParser.LinkParseResult.ShortLink ->
                    "{\"stage\":\"shortlink\",\"message\":\"网易云短链需要联网解析，请检查网络后重试\"}"
                is PlaylistImportParser.LinkParseResult.UnsupportedPlatform ->
                    "{\"stage\":\"unsupported\",\"message\":\"暂不支持从这个平台导入歌单（支持网易云 / QQ / 酷狗分享链接）\"}"
                is PlaylistImportParser.LinkParseResult.NotALink ->
                    "{\"stage\":\"text\",\"message\":\"将按文本 / 文件格式解析（每行「歌手 - 歌名」）\"}"
            }
        }

        /**
         * 启动导入。链接口令走 [resolvePlaylistLink] + [fetchImportTracks]；
         * 文本 / 文件内容走 [PlaylistImportParser.parseText] + [matchImportTracks] 逐首同名匹配。
         * 结果写入 [importJson]，前端轮询 [importResult]。
         */
        @JavascriptInterface
        fun importStart(payload: String, name: String): Boolean {
            val t = payload.trim()
            if (t.isEmpty()) {
                importPut(mapOf("stage" to "error", "message" to "内容是空的，先粘贴链接或选择文件"))
                return false
            }
            val seq = ++importSeq
            importJson = gson.toJson(
                mapOf("seq" to seq, "stage" to "loading", "message" to "正在解析…", "done" to 0, "total" to 0)
            )
            scope.launch { runImport(seq, t, name.trim()) }
            return true
        }

        @JavascriptInterface
        fun importResult(): String = importJson

        /** 导入主流程（[importStart] 的协程体）。任何出口都保证写一次终态。 */
        private suspend fun runImport(seq: Int, payload: String, requestedName: String) {
            fun put(stage: String, vararg extra: Pair<String, Any?>) {
                if (seq != importSeq) return
                importJson = gson.toJson(mapOf("seq" to seq, "stage" to stage, *extra))
            }
            try {
                put("loading", "message" to "正在解析…", "done" to 0, "total" to 0)
                val repo = (applicationContext as MelodyFlowApp).repository
                var playlistName = requestedName
                var duplicates = 0
                var skipped = 0
                var origin = ""

                // ---- 1) 拿到曲目清单：链接直拉 或 文本解析 ----
                val tracks: List<PlaylistImportParser.ParsedTrack>
                when (val link = repo.resolvePlaylistLink(payload)) {
                    is PlaylistImportParser.LinkParseResult.Platform -> {
                        put("loading", "message" to "正在拉取" + link.source.displayName + "歌单…", "done" to 0, "total" to 0)
                        val songs = repo.fetchImportTracks(link.source, link.id)
                        if (songs == null) {
                            put("error", "message" to (link.source.displayName + "暂时拉不到这个歌单，稍后再试"))
                            return
                        }
                        if (songs.isEmpty()) {
                            put("error", "message" to "这个歌单是空的（或已下架）")
                            return
                        }
                        tracks = songs.map {
                            PlaylistImportParser.ParsedTrack(name = it.name, artist = it.artist, album = it.album)
                        }
                        origin = "link:" + link.source.server + ":" + link.id
                    }
                    is PlaylistImportParser.LinkParseResult.FallbackId -> {
                        val cur = com.melodyflow.app.model.MusicSourceManager.getCurrentSource()
                        put("loading", "message" to "正在按" + cur.displayName + "拉取歌单…", "done" to 0, "total" to 0)
                        val songs = repo.fetchImportTracks(cur, link.id)
                        if (songs.isNullOrEmpty()) {
                            put("error", "message" to (cur.displayName + "拉不到这个歌单（id=" + link.id + "），确认链接后重试"))
                            return
                        }
                        tracks = songs.map {
                            PlaylistImportParser.ParsedTrack(name = it.name, artist = it.artist, album = it.album)
                        }
                        origin = "link:" + cur.server + ":" + link.id
                    }
                    is PlaylistImportParser.LinkParseResult.ShortLink -> {
                        put("error", "message" to "网易云短链需要联网解析，请检查网络后重试")
                        return
                    }
                    is PlaylistImportParser.LinkParseResult.UnsupportedPlatform -> {
                        put(
                            "unsupported",
                            "message" to "暂不支持从这个平台导入歌单（支持网易云 / QQ / 酷狗分享链接；其他平台可导出 M3U / TXT 后用文件导入）"
                        )
                        return
                    }
                    is PlaylistImportParser.LinkParseResult.NotALink -> {
                        when (val r = PlaylistImportParser.parseText(payload)) {
                            is PlaylistImportParser.TextResult.Ok -> {
                                tracks = r.tracks
                                if (playlistName.isEmpty()) playlistName = r.playlistTitle
                                duplicates = r.duplicatesRemoved
                                skipped = r.skippedLines
                            }
                            is PlaylistImportParser.TextResult.Fail -> {
                                put(if (r.code == "unsupported") "unsupported" else "error", "message" to r.message)
                                return
                            }
                        }
                    }
                    else -> {
                        put("error", "message" to "无法识别这份内容，请检查后重试")
                        return
                    }
                }
                if (tracks.isEmpty()) {
                    put("error", "message" to "这个歌单没有可导入的曲目")
                    return
                }

                // ---- 2) 逐首匹配成真实曲目（链接曲目已是全量信息，M3U 直链不搜索）----
                put("loading", "message" to "正在匹配曲目 0/" + tracks.size, "done" to 0, "total" to tracks.size)
                var lastPush = 0L
                val matched = repo.matchImportTracks(tracks) { done, total ->
                    val now = System.currentTimeMillis()
                    if (now - lastPush >= 300) {
                        lastPush = now
                        put("loading", "message" to "正在匹配曲目 $done/$total", "done" to done, "total" to total)
                    }
                }
                val seenIds = HashSet<String>()
                val unique = matched.mapNotNull { it.second }.filter { seenIds.add(it.id) }
                val found = unique.size
                val missing = tracks.size - found
                if (found == 0) {
                    put(
                        "error",
                        "message" to (tracks.size.toString() + " 首都没匹配到，试试更完整的「歌手 - 歌名」格式")
                    )
                    return
                }

                // ---- 3) 命名（留空自动命名；重名自动加后缀，不阻塞导入）----
                val base = playlistName.ifBlank {
                    "导入歌单 " + java.text.SimpleDateFormat("MMdd HH:mm", java.util.Locale.CHINA)
                        .format(java.util.Date())
                }
                var finalName = base
                var n = 2
                while (runCatching { plRepo().isNameTaken(finalName) }.getOrDefault(true)) {
                    finalName = "$base ($n)"
                    if (++n > 20) {
                        finalName = base + " " + (System.currentTimeMillis() % 100000)
                        break
                    }
                }

                // ---- 4) 落库：source=import（与手动创建分开展示）----
                put("loading", "message" to "正在写入歌单…", "done" to tracks.size, "total" to tracks.size)
                val plId = plRepo().createPlaylist(finalName, com.melodyflow.app.db.PlaylistEntity.SOURCE_IMPORT)
                unique.forEach { runCatching { plRepo().addSong(plId, it) } }
                runCatching { loadMyPlaylists() }
                android.util.Log.i("WebPlayer", "import done: origin=$origin name=$finalName found=$found missing=$missing")
                put(
                    "done",
                    "name" to finalName,
                    "found" to found,
                    "missing" to missing,
                    "duplicates" to duplicates,
                    "skipped" to skipped,
                    "message" to "已导入 $found 首到「$finalName」"
                )
            } catch (e: Exception) {
                android.util.Log.e("WebPlayer", "import failed", e)
                put("error", "message" to "导入失败：" + (e.message ?: "未知错误"))
            }
        }

        // ==================== 本地音乐 ====================
        @JavascriptInterface
        fun localSongs(): String = localJson

        /** 触发一次全量扫描（MediaStore），完成后自动刷新列表。 */
        @JavascriptInterface
        fun scanLocal() {
            if (localScanning) return
            localScanning = true
            localJson = localJson.replace("\"scanning\":false", "\"scanning\":true")
            val app = applicationContext as MelodyFlowApp
            scope.launch {
                runCatching {
                    withContext(Dispatchers.IO) {
                        com.melodyflow.app.data.LocalScanService.getInstance(this@WebPlayerActivity)
                            .fullScan()
                    }
                }
                localScanning = false
                loadLocalSongs()
            }
        }

        @JavascriptInterface
        fun loadLocalSongs() {
            val app = applicationContext as MelodyFlowApp
            scope.launch {
                val songs = runCatching {
                    withContext(Dispatchers.IO) {
                        app.repository.getLocalSongs().first().map { e ->
                            Song(
                                id = e.filePath,
                                name = e.title,
                                artist = e.artist.ifBlank { "未知歌手" },
                                album = e.album,
                                pic = "",
                                url = e.filePath,     // 本地路径 → MusicService 走 isLocalPlayablePath
                                duration = e.duration,
                                source = "local"
                            )
                        }
                    }
                }.getOrDefault(emptyList())
                queues["local"] = songs
                localJson = gson.toJson(
                    mapOf(
                        "loading" to false,
                        "scanning" to localScanning,
                        "items" to songs.map { it.toJs() }
                    )
                )
            }
        }

        // ==================== 已缓存 ====================
        @JavascriptInterface
        fun cachedSongs(): String = cacheJson

        @JavascriptInterface
        fun loadCachedSongs() {
            val app = applicationContext as MelodyFlowApp
            scope.launch {
                val songs = runCatching {
                    withContext(Dispatchers.IO) {
                        com.melodyflow.app.data.CacheManager.getInstance(app)
                            .getCachedSongs().first()
                            // 目录从公共存储迁到私有目录后，旧记录指向 /sdcard/悠音流/... 已失效；
                            // 文件不在就不该继续显示（否则点了播不出来，还以为"缓存坏了"）。
                            .filter { e -> java.io.File(e.filePath).exists() }
                            .map { e ->
                                Song(
                                    id = e.songId,
                                    name = e.songName,
                                    artist = e.artist.ifBlank { "未知歌手" },
                                    album = e.album,
                                    pic = e.pic,
                                    url = e.filePath,
                                    duration = 0,
                                    source = "cache"
                                )
                            }
                    }
                }.getOrDefault(emptyList())
                queues["cache"] = songs
                cacheJson = gson.toJson(
                    mapOf("loading" to false, "items" to songs.map { it.toJs() })
                )
            }
        }

        @JavascriptInterface
        fun clearCache() {
            val app = applicationContext as MelodyFlowApp
            scope.launch {
                runCatching {
                    withContext(Dispatchers.IO) {
                        com.melodyflow.app.data.CacheManager.getInstance(app).clearAllCache()
                    }
                }
                loadCachedSongs()
            }
        }

        // ==================== 音源 ====================
        @JavascriptInterface
        fun sources(): String {
            val current = runCatching {
                com.melodyflow.app.model.MusicSourceManager.getCurrentSource().server
            }.getOrDefault("")
            val list = com.melodyflow.app.model.MusicSource.entries.map { src ->
                mapOf(
                    "server" to src.server,
                    "name" to src.displayName,
                    "sealed" to src.isSealed,
                    "current" to (src.server == current)
                )
            }
            return gson.toJson(mapOf("items" to list, "current" to current))
        }

        /** 切换当前音源；封存源拒绝切换。 */
        @JavascriptInterface
        fun setSource(server: String): Boolean {
            val src = com.melodyflow.app.model.MusicSource.entries
                .firstOrNull { it.server == server } ?: return false
            if (src.isSealed) return false
            return runCatching {
                com.melodyflow.app.model.MusicSourceManager.setCurrentSource(src)
                true
            }.getOrDefault(false)
        }

        @JavascriptInterface
        fun openLogin(kind: String) {
            runOnUiThread {
                runCatching {
                    val target = if (kind == "qq") com.melodyflow.app.ui.QqLoginActivity::class.java
                    else com.melodyflow.app.ui.NeteaseLoginActivity::class.java
                    startActivity(android.content.Intent(this@WebPlayerActivity, target))
                }.onFailure {
                    android.util.Log.w("WebPlayer", "login failed: ${it.message}")
                }
            }
        }

        @JavascriptInterface
        fun openRecognizer() {
            runOnUiThread {
                runCatching {
                    com.melodyflow.app.recognizer.RecognizerFragment()
                        .show(supportFragmentManager, "recognizer")
                }.onFailure {
                    android.util.Log.w("WebPlayer", "recognizer failed: ${it.message}")
                }
            }
        }

        @JavascriptInterface
        fun seek(ms: Int) {
            runOnUiThread { svc?.seekTo(ms) }
        }

        /**
         * 不喜欢当前歌曲：
         *  ① 记到本机负反馈集合（推荐排序时可用它做排除/降权）；
         *  ② 立刻跳到下一首，给出"点了有反应"的即时反馈。
         */
        @JavascriptInterface
        fun dislike() {
            val s = svc ?: return
            val song = runCatching { s.currentSongFlow.value }.getOrNull()
            if (song != null && song.id.isNotBlank()) {
                runCatching {
                    val prefs = getSharedPreferences("web_dislike", MODE_PRIVATE)
                    val cur = prefs.getStringSet("ids", emptySet()) ?: emptySet()
                    prefs.edit().putStringSet("ids", cur + song.id).apply()
                }
            }
            sendAction(MusicService.ACTION_NEXT)
            // 立刻重建首页数据：该歌要从今日推荐里消失
            runCatching { this@WebPlayerActivity.loadHomeData() }
        }

        /** 读取"不喜欢"的歌曲 id 列表（供推荐侧排除）。 */
        @JavascriptInterface
        fun dislikedIds(): String {
            val ids = runCatching {
                getSharedPreferences("web_dislike", MODE_PRIVATE)
                    .getStringSet("ids", emptySet())?.toList() ?: emptyList()
            }.getOrDefault(emptyList())
            return gson.toJson(ids)
        }

        @JavascriptInterface
        fun toggle() = sendAction(MusicService.ACTION_PLAY_PAUSE)

        // ==================== 关于 / 更新 / 备份 / 彩蛋（2026-10-29） ====================

        /** 关于页数据：版本号、本次更新日志、素材文件名、备份目录。 */
        @JavascriptInterface
        /**
         * 关于页数据。
         *
         * 2026-10-29：`sponsorQr` 字段随「支持我们 · 微信赞赏码」整块移除（用户要求去掉赞助码），
         * 不再向网页下发赞赏码地址；`assets/webmvp/sponsor_qr.jpg` 一并删除，不再打进安装包。
         */
        fun appInfo(): String = gson.toJson(
            mapOf(
                "version" to runCatching { com.melodyflow.app.BuildConfig.VERSION_NAME }.getOrDefault(""),
                "changelog" to com.melodyflow.app.Changelog.LATEST_RELEASE,
                "groupQr" to "group_qr.jpg",
                "backupDir" to com.melodyflow.app.data.BackupManager.BACKUP_DIR.absolutePath
            )
        )

        /**
         * 统一时钟（2026-10-29）。
         *
         * 前端**不再**自己 `new Date()` 算「今天」——那会和原生每日推荐缓存键（AppClock.dateKey）
         * 分成两套判断，一旦时区/零点/长驻进程跨天，就会出现「标签是今天、列表是昨天」。
         * 现在日期标签、时段问候、跨零点定时全用这一份返回值。
         */
        @JavascriptInterface
        fun clock(): String = gson.toJson(
            mapOf(
                "ts" to com.melodyflow.app.util.AppClock.now(),
                "dateKey" to com.melodyflow.app.util.AppClock.dateKey(),
                "dayLabel" to com.melodyflow.app.util.AppClock.dayLabel(),
                "slot" to com.melodyflow.app.util.AppClock.timeSlot(),
                "slotName" to com.melodyflow.app.util.AppClock.slotName(),
                "greeting" to com.melodyflow.app.util.AppClock.greetingLine(),
                "hour" to com.melodyflow.app.util.AppClock.hourOf(),
                "minute" to com.melodyflow.app.util.AppClock.minuteOf(),
                "tz" to com.melodyflow.app.util.AppClock.timeZoneId(),
                "msToMidnight" to com.melodyflow.app.util.AppClock.msUntilNextDay(),
                // 当前首页数据属于哪一天：前端据此判断「标签和列表是不是同一天」
                "homeDayKey" to homeDayKey
            )
        )

        /**
         * 前端发现日期变了（零点定时 / 回前台）时问一次：原生若判定跨天就重算今日推荐，
         * 结果通过 __mfHomePushed 推回前端。
         */
        @JavascriptInterface
        fun syncDay() {
            runOnUiThread { runCatching { refreshTodayIfNeeded() } }
        }

        /**
         * 版本更新要点（升级弹窗）。
         *
         * show 的判定来自 [com.melodyflow.app.util.WhatsNew]：上次运行版本 < 当前 versionCode
         * 且本版本要点没看过才为 true；正文统一取 [com.melodyflow.app.Changelog.WHATS_NEW_BODY]。
         */
        @JavascriptInterface
        fun whatsNew(): String {
            val body = com.melodyflow.app.Changelog.WHATS_NEW_BODY
            val show = body.isNotBlank() &&
                runCatching { com.melodyflow.app.util.WhatsNew.shouldShow(this@WebPlayerActivity) }
                    .getOrDefault(false)
            return gson.toJson(
                mapOf(
                    "show" to show,
                    "version" to runCatching { com.melodyflow.app.BuildConfig.VERSION_NAME }.getOrDefault(""),
                    "title" to "更新要点",
                    "body" to body
                )
            )
        }

        /** 用户关掉更新弹窗 → 记下本版本已读（下次同版本不再弹）。 */
        @JavascriptInterface
        fun dismissWhatsNew() {
            runCatching { com.melodyflow.app.util.WhatsNew.markShown(this@WebPlayerActivity) }
        }

        /** 检查更新结果（前端轮询）：idle / checking / done / fail */
        @Volatile
        private var updateJson: String = "{\"state\":\"idle\"}"

        @JavascriptInterface
        fun updateResult(): String = updateJson

        /** 检查更新（异步）。 */
        @JavascriptInterface
        fun checkUpdate() {
            updateJson = "{\"state\":\"checking\"}"
            scope.launch {
                val info = runCatching {
                    withContext(Dispatchers.IO) {
                        com.melodyflow.app.util.UpdateChecker(this@WebPlayerActivity).checkForUpdate()
                    }
                }.getOrNull()
                updateJson = if (info == null) {
                    gson.toJson(mapOf("state" to "fail"))
                } else {
                    gson.toJson(
                        mapOf(
                            "state" to "done",
                            "hasUpdate" to info.hasUpdate,
                            "version" to info.latestVersion,
                            "notes" to info.changelog,
                            "url" to info.downloadUrl
                        )
                    )
                }
            }
        }

        /** 备份面板：上次自动/手动备份状态 + 备份目录里的文件列表。 */
        @JavascriptInterface
        fun backupStatus(): String {
            val bm = com.melodyflow.app.data.BackupManager.getInstance(this@WebPlayerActivity)
            val auto = runCatching { bm.lastAutoBackupState() }.getOrNull()
            val manual = runCatching { bm.lastManualBackupState() }.getOrNull()
            return gson.toJson(
                mapOf(
                    "dir" to com.melodyflow.app.data.BackupManager.BACKUP_DIR.absolutePath,
                    "auto" to mapOf(
                        "ts" to (auto?.first ?: 0L),
                        "ok" to (auto?.second ?: false),
                        "msg" to (auto?.third ?: "")
                    ),
                    "manual" to mapOf(
                        "ts" to (manual?.first ?: 0L),
                        "ok" to (manual?.second ?: false),
                        "msg" to (manual?.third ?: "")
                    ),
                    "files" to backupFiles()
                )
            )
        }

        @JavascriptInterface
        fun backupList(): String = gson.toJson(mapOf("files" to backupFiles()))

        private fun backupFiles(): List<Map<String, Any?>> {
            val dir = com.melodyflow.app.data.BackupManager.BACKUP_DIR
            val files = runCatching {
                dir.listFiles { f -> f.isFile && f.name.endsWith(".json") }
                    ?.sortedByDescending { it.lastModified() }
            }.getOrNull().orEmpty()
            return files.map {
                mapOf(
                    "name" to it.name,
                    "size" to it.length(),
                    "time" to it.lastModified(),
                    "auto" to (it.name == com.melodyflow.app.data.BackupManager.AUTO_BACKUP_FILE)
                )
            }
        }

        /** 立即备份（手动，不受「内容没变就跳过」限制）。 */
        @JavascriptInterface
        fun backupNow() {
            scope.launch {
                val bm = com.melodyflow.app.data.BackupManager.getInstance(this@WebPlayerActivity)
                val file = runCatching { withContext(Dispatchers.IO) { bm.manualBackup() } }.getOrNull()
                android.util.Log.i("Backup", "manualBackup -> ${file?.name}")
                runCatching {
                    web?.evaluateJavascript(
                        "(window.__mfBackupChanged && window.__mfBackupChanged(" + (file != null) + "))",
                        null
                    )
                }
            }
        }

        /**
         * 从备份文件恢复。**覆盖当前数据**，前端必须先二次确认再调。
         * @param name 备份目录内的文件名
         */
        @JavascriptInterface
        fun restoreBackup(name: String) {
            val dir = com.melodyflow.app.data.BackupManager.BACKUP_DIR
            val file = runCatching { java.io.File(dir, name) }.getOrNull() ?: return
            if (!file.exists() || !file.name.endsWith(".json")) return
            scope.launch {
                val bm = com.melodyflow.app.data.BackupManager.getInstance(this@WebPlayerActivity)
                val ok = runCatching {
                    withContext(Dispatchers.IO) {
                        bm.importBackup(
                            file,
                            com.melodyflow.app.data.BackupManager.ImportOptions(
                                importFavorites = true,
                                importHistory = true,
                                importCalendar = true,
                                importDiaries = true
                            )
                        )
                    }
                }.getOrDefault(false)
                android.util.Log.i("Backup", "restore $name -> $ok")
                if (ok) {
                    // 数据全变了：首页/收藏/历史/账号计数全部重取
                    runCatching { loadFavorites() }
                    runCatching { loadHistory() }
                    runCatching { loadHomeData() }
                    runCatching { loadProfile() }
                }
                runCatching {
                    web?.evaluateJavascript(
                        "(window.__mfBackupRestored && window.__mfBackupRestored(" + ok + "))",
                        null
                    )
                }
            }
        }

        // ==================== 主题（三档：跟随系统 / 浅色 / 深色）====================
        // 契约（与 Web 侧固定，不得改名）：
        //   theme()      → "light" | "dark"（**解析值**，前端 <head> 同步脚本首帧用）
        //   themeMode()  → "system" | "light" | "dark"（设置页三档胶囊回显）
        //   setTheme(m)  → Boolean（落库 + 立即改系统栏/底色 + 推 __mfThemeChanged）
        // prefs：melodyflow_settings#theme_mode，缺省 system（见 util/ThemeMode.kt）

        /** 解析后的当前主题。只读内存字段，无 IO，可在 JS 线程直接调用（桥在 loadUrl 之前注册）。 */
        @JavascriptInterface
        fun theme(): String = if (isDarkTheme) "dark" else "light"

        /** 当前档位（system / light / dark）。 */
        @JavascriptInterface
        fun themeMode(): String =
            com.melodyflow.app.util.ThemeMode.read(this@WebPlayerActivity).key

        /**
         * 切档：落库 → AppCompat 短页面（开屏/登录页）下次创建即生效 → 本页系统栏与三个底色
         * **立即**变 → 推 `__mfThemeChanged('<解析值>')` 让前端换 `dataset.theme`。
         *
         * **不调用 recreate、不重载 URL**：WebView 的 DOM / 滚动位置 / 当前 tab / 浮层全部保留，
         * 播放本身也不受影响（`MusicService` 独立存活）。非法入参直接返回 false 且不改任何状态。
         */
        @JavascriptInterface
        fun setTheme(mode: String): Boolean {
            val target = com.melodyflow.app.util.ThemeMode.parse(mode) ?: return false
            com.melodyflow.app.util.ThemeMode.write(this@WebPlayerActivity, target)
            runOnUiThread {
                runCatching {
                    // 只影响 AppCompat 活动（本类不是 AppCompat → 此处 0 次 recreate）
                    com.melodyflow.app.util.ThemeMode.applyDefaultNightMode(this@WebPlayerActivity)
                    applyTheme(notifyWeb = true)
                }
            }
            return true
        }

        /** 当前歌曲命中的彩蛋："" / "wuwa"（鸣潮）/ "calibiyo"（卡拉彼丘）。 */
        @JavascriptInterface
        fun eggMode(): String {
            val song = runCatching { svc?.currentSongFlow?.value }.getOrNull() ?: return ""
            return runCatching {
                when (com.melodyflow.app.util.EggModeManager.detectSong(song.name, song.artist)) {
                    com.melodyflow.app.util.EggModeManager.EggMode.WUWA -> "wuwa"
                    com.melodyflow.app.util.EggModeManager.EggMode.CALABIYAU -> "calibiyo"
                    else -> ""
                }
            }.getOrDefault("")
        }

        // ==================== 游戏皮肤（鸣潮 / 卡拉彼丘，2026-10-30）====================
        // 契约（与 Web 侧固定，不得改名）：
        //   skin()      → "" | "wuwa" | "kala"（首帧 + 设置页回显）
        //   setSkin(id) → Boolean（落库 + 立即改系统栏/底色 + 推 __mfSkinChanged）
        // prefs：melodyflow_settings#game_skin，缺省 ""。**绝不写 theme_mode**。

        /** 当前皮肤。只读内存字段，无 IO，可在 JS 线程直接调用（桥在 loadUrl 之前注册）。 */
        @JavascriptInterface
        fun skin(): String = activeSkin

        /**
         * 切皮肤 / 退出皮肤（id = ""）。
         *
         * 合法 → 落库 + 系统栏与三个底色**立即**变 + 推 `__mfSkinChanged('<id>')`，返回 true。
         * 非法入参（不是 "" / "wuwa" / "kala"）→ 返回 false 且**不改任何状态**。
         *
         * **不调用 recreate、不重载 URL**：皮肤退出后三档主题（system/light/dark）原样恢复，
         * 因为 `theme_mode` 从头到尾没被碰过 —— 底色由 [pageBackgroundColor] 自然回落。
         */
        @JavascriptInterface
        fun setSkin(id: String): Boolean {
            if (id != SKIN_NONE && id != SKIN_WUWA && id != SKIN_KALA) return false
            applySkin(id)
            return true
        }

        // ==================== 今日推荐换一批 + 尝点新东西（2026-10-30）====================
        // 契约（与 Web 侧固定，不得改名）：
        //   refreshDaily(force) → Boolean   手动换一批今日推荐（跑完走既有 publishHome → __mfHomePushed）
        //   explore()           → String    探索结果 JSON（只读内存；首次询问会顺手起请求并先返 loading:true）
        //   refreshExplore()    → Boolean   重抽一批（立刻回 loading:true 并推一次，抽完再推一次）
        //   playExplore(index)  → Unit      探索列表整表入队并起播（queues["exp"]）
        // 时序要点：这四条**都不阻塞 JS 线程**（explore 只读 @Volatile 字段），
        // 真实数据靠 __mfExplorePushed() / __mfHomePushed() 钩子推回前端重绘。

        /**
         * 手动「换一批」今日推荐。
         *
         * 当前实现**一律强制重算**（force 入参保留是为了以后可能要「静默拉一次」时不改签名）：
         * 走 [loadHomeData] 的 forceDaily=true，绕过当日缓存 + 种子叠加刷新计数，
         * 跑完由 [publishHome] 推 `__mfHomePushed()`，前端收到后重读 `home()` 收尾。
         * 返回 `true` 只表示「已受理」，不代表数据已就绪。
         */
        @JavascriptInterface
        fun refreshDaily(force: Boolean): Boolean {
            android.util.Log.i("WebHome", "refreshDaily(force=$force) -> forced regenerate")
            runCatching { this@WebPlayerActivity.loadHomeData(forceDaily = true) }
            return true
        }

        /**
         * 读当前探索结果（同步、只读内存字段、无 IO，可在 JS 线程直接调）。
         *
         * 首次询问（还没加载过 + 没有请求在飞 + 不在失败冷却期）会**顺手起一个请求**，
         * 本次先返回 `{"loading":true}`；算完推 `__mfExplorePushed()`，前端再来读。
         */
        @JavascriptInterface
        fun explore(): String {
            val now = System.currentTimeMillis()
            if (!exploreLoaded && !exploreLoading && now >= exploreRetryAt) {
                exploreJson = EXPLORE_LOADING_JSON
                loadExplore(force = false)
            }
            return exploreJson
        }

        /**
         * 「换一批」：强制重抽。
         *
         * 立刻把内存里的结果置回 `{"loading":true}` 并推一次钩子（前端马上看到骨架屏，不用等网络），
         * 抽完再推一次。返回 `true` = 已受理。
         */
        @JavascriptInterface
        fun refreshExplore(): Boolean {
            exploreJson = EXPLORE_LOADING_JSON
            exploreLoaded = false
            exploreRetryAt = 0L
            pushExploreChanged()
            loadExplore(force = true)
            return true
        }

        /**
         * 播放探索列表第 [index] 首：**整表入队**（照 [playDaily] 的写法，只是列表换成 [exploreSongs]）。
         *
         * 索引越界 / 还没加载出结果 / service 未绑定 → 直接 return（静默，不改任何状态）。
         * 入队同时维护 `queues["exp"]`，与 `playList("exp", i)` / 前端按 id 反查（playSong）保持同一份。
         */
        @JavascriptInterface
        fun playExplore(index: Int) {
            runOnUiThread {
                val songs = exploreSongs
                if (songs.isEmpty() || index !in songs.indices) return@runOnUiThread
                queues["exp"] = songs
                queue = songs
                svc?.let {
                    it.setPlaylist(songs, index)
                    it.playCurrent()
                }
            }
        }

        @JavascriptInterface
        fun next() = sendAction(MusicService.ACTION_NEXT)

        @JavascriptInterface
        fun prev() = sendAction(MusicService.ACTION_PREVIOUS)
    }

    override fun onDestroy() {
        // 1) 先停 JS 轮询，避免销毁过程中还有回调进来
        runCatching { web?.evaluateJavascript("window.__mfSetActive && window.__mfSetActive(false)", null) }
        // 跨零点定时器必须摘掉：Handler 持有 Runnable/Activity，留着就是泄漏
        runCatching { dayRolloverHandler.removeCallbacks(dayRolloverTask) }
        // 2) 取消自建 CoroutineScope —— 否则 IO 请求回来的回调仍持有 Activity（典型泄漏）
        runCatching { scope.cancel() }
        runCatching { applicationContext.unbindService(conn) }
        val wv = web
        web = null
        runCatching {
            wv?.stopLoading()
            wv?.webChromeClient = null
            
            wv?.loadUrl("about:blank")
            // 3) 拆掉 Java↔JS 的强引用环，再 destroy
            wv?.removeJavascriptInterface("Native")
            wv?.removeAllViews()
            (wv?.parent as? android.view.ViewGroup)?.removeView(wv)
            wv?.destroy()
        }
        super.onDestroy()
    }

    // 切后台就停轮询：此前 JS 每 600ms 还在跑，等于后台一直耗电、且拖住 WebView 不回收
    override fun onPause() {
        super.onPause()
        // 备份随旧界面入口一起丢了（原来挂在 MainActivity.onPause），这里补回来：
        // 切后台即自动备份一次（BackupManager 内部有 5 分钟节流 + 空库跳过）。
        runCatching {
            val app = applicationContext as MelodyFlowApp
            scope.launch {
                runCatching {
                    withContext(Dispatchers.IO) {
                        com.melodyflow.app.data.BackupManager.getInstance(app).autoBackup()
                    }
                }
            }
        }
        runCatching { web?.evaluateJavascript("window.__mfSetActive && window.__mfSetActive(false)", null) }
        runCatching { web?.onPause() }
    }

    /**
     * 系统深色/浅色切换（Manifest 的 `configChanges` 已含 `uiMode`）。
     *
     * **不重建、不重载 URL** —— 只重算档位解析值、刷新系统栏与三个底色、把新主题推给前端。
     * 档位为「浅色 / 深色」时解析值不变（attachBaseContext 已把 uiMode 覆写死），等于空操作，
     * 不会把用户的强制档位顶掉。
     */
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        // 把新配置直接喂给判定：本活动的 resources 可能还带着 attachBaseContext 的旧 override。
        runCatching { applyTheme(notifyWeb = true, config = newConfig) }
        // 沉浸硬锁横屏会触发 orientation/screenSize 配置变化；Activity 不重建，
        // 但 WebView 的 resize/orientationchange 事件在部分 ROM 上滞后或漏发 →
        // 主动推一次重排钩子，保证旋转后立刻是横屏沉浸布局（不重排就还是竖屏构图硬塞）。
        if (immersiveOrientationOn) {
            web?.postDelayed({
                runCatching { web?.evaluateJavascript("window.__mfImmersiveRelayout && window.__mfImmersiveRelayout()", null) }
            }, 120)
        }
    }

    override fun onResume() {
        super.onResume()
        // 从登录页/设置页回来时系统深浅可能已经变过（或档位在别的页面被改）→
        // 先把系统栏与底色对齐，再让前端整体刷一次。
        runCatching { applyTheme(notifyWeb = true) }
        runCatching { web?.onResume() }
        runCatching { web?.evaluateJavascript("window.__mfSetActive && window.__mfSetActive(true)", null) }
        // 2026-10-29：跨天判定必须在前台恢复的最前面做 —— 挂后台过夜的 App 一回来
        // 就要把昨天的「今日推荐」换掉，否则日期标签是今天、列表还是昨天的。
        runCatching { refreshTodayIfNeeded() }
        runCatching { scheduleDayRollover() }
        // 从登录页 / 设置页回来时，收藏数、登录态、歌单可能都变了 → 让前端整体刷一次
        // 2026-10-29：先让原生重算账号态（profileJson 只有 loadProfile 会刷新），
        // 它内部会推 __mfProfileChanged 让前端重绘；否则要等下次冷启动才看到"已登录"。
        runCatching { Bridge().loadProfile() }
        runCatching { web?.evaluateJavascript("window.__mfRefreshAll && window.__mfRefreshAll()", null) }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: android.content.Intent?) {
        if (requestCode == FILE_CHOOSER_REQUEST) {
            val cb = filePathCallback
            filePathCallback = null
            if (cb != null) {
                val uris = runCatching {
                    android.webkit.WebChromeClient.FileChooserParams.parseResult(resultCode, data)
                }.getOrNull()
                cb.onReceiveValue(uris)
            }
            return
        }
        super.onActivityResult(requestCode, resultCode, data)
    }
}
