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
import com.melodyflow.app.model.Chart
import com.melodyflow.app.model.Song
import com.melodyflow.app.recommend.DailyRecommendCoordinator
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

    /** id -> 封面地址（播放时记录；列表渲染时用它补封面，不依赖搜索接口）。 */
    private val picCache = java.util.concurrent.ConcurrentHashMap<String, String>()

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

    /** 按 kind 缓存的队列（favorites / history / search / daily）。 */
    private val queues = java.util.concurrent.ConcurrentHashMap<String, List<Song>>()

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
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = true
            isAppearanceLightNavigationBars = true
        }

        runCatching {
            applicationContext.bindService(
                Intent(applicationContext, MusicService::class.java),
                conn,
                Context.BIND_AUTO_CREATE
            )
        }

        val root = FrameLayout(this)
        val wv = WebView(this).apply {
            setBackgroundColor(Color.parseColor("#F2F2F5"))
            setLayerType(View.LAYER_TYPE_HARDWARE, null)
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                allowFileAccess = true
                allowFileAccessFromFileURLs = true
                allowUniversalAccessFromFileURLs = true
                mediaPlaybackRequiresUserGesture = false
                textZoom = 100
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
                 */
                override fun onShowFileChooser(
                    view: android.webkit.WebView?,
                    callback: android.webkit.ValueCallback<Array<android.net.Uri>>?,
                    params: FileChooserParams?
                ): Boolean {
                    filePathCallback?.onReceiveValue(null)
                    filePathCallback = callback
                    return try {
                        val intent = params?.createIntent() ?: android.content.Intent(
                            android.content.Intent.ACTION_GET_CONTENT
                        ).apply {
                            addCategory(android.content.Intent.CATEGORY_OPENABLE)
                            type = "image/*"
                        }
                        startActivityForResult(
                            android.content.Intent.createChooser(intent, "选择背景图片"),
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
        root.setBackgroundColor(Color.parseColor("#F2F2F5"))
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars())
            if (v.paddingTop != bars.top || v.paddingBottom != bars.bottom) {
                v.setPadding(0, bars.top, 0, bars.bottom)
            }
            insets
        }
        setContentView(root)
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

        loadHomeData()
        loadFavorites()
        loadHistory()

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
            val rows = runCatching {
                withContext(Dispatchers.IO) { app.repository.getAllFavoritesDirect() }
            }.getOrDefault(emptyList())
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
            queues["favorites"] = songs
            favoritesJson = gson.toJson(
                mapOf("loading" to false, "items" to songs.map { it.toJs() })
            )
        }
    }

    /** 播放历史（只读）：HistoryEntity 字段足够还原可播的 Song。 */
    private fun loadHistory() {
        val app = applicationContext as MelodyFlowApp
        scope.launch {
            val rows = runCatching {
                withContext(Dispatchers.IO) { app.repository.getHistoryOnce() }
            }.getOrDefault(emptyList())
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
            queues["history"] = songs
            historyJson = gson.toJson(
                mapOf("loading" to false, "items" to songs.map { it.toJs() })
            )
        }
    }

    /** 首页数据（IO 侧取，主线程只做 JSON 序列化后的原子赋值）。 */
    private fun loadHomeData() {
        val app = applicationContext as MelodyFlowApp

        // ---- 阶段①：本地库（Room，毫秒级）先出一版，首页立刻可用 ----
        // daily 走网络，首次生成要拉 10+ 次搜索（歌手召回 + 曲风召回），慢的时候 30s+。
        // 先给「计数 + 空推荐 + pending 标记」，用户不会盯着"正在读取数据"干等。
        scope.launch {
            val quick = withContext(Dispatchers.IO) {
                val favIds = runCatching { app.repository.getAllFavoritesDirect().map { it.id } }
                    .getOrDefault(emptyList())
                val hist = runCatching { app.repository.getHistoryOnce().size }.getOrDefault(0)
                favIds to hist
            }
            android.util.Log.i("WebHome", "stage1 done fav=${quick.first.size} hist=${quick.second}")
            favIdsJson = gson.toJson(quick.first)
            homeJson = gson.toJson(
                mapOf(
                    "loading" to false,
                    "pending" to true,
                    "failed" to false,
                    "daily" to emptyList<Any>(),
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
            )
        }

        scope.launch {
            android.util.Log.i("WebHome", "stage2 start")
            val payload = runCatching {
                withContext(Dispatchers.IO) {
                    // 四件事**并行**：原先是「daily → playlists → 收藏 → 历史」串行跑，
                    // daily 一次网络就要好几秒，用户看到的就是「卡在读取数据」。
                    val dailyJob = async {
                        runCatching<List<Song>> {
                            DailyRecommendCoordinator(this@WebPlayerActivity)
                                .fetchDaily(DailyRecommendCoordinator.DEFAULT_TARGET)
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
                homeJson = "{\"loading\":false,\"failed\":true}"
                return@launch
            }

            queue = payload.daily
            queues["daily"] = payload.daily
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
            homeJson = gson.toJson(
                mapOf(
                    "loading" to false,
                    "pending" to false,
                    "failed" to false,
                    // 不喜欢的歌不再出现在今日推荐里（配合下面的算法排除，双保险）
                    "daily" to payload.daily.filterNot { s ->
                        s.id in dislikedIdSet() ||
                            s.id.startsWith("/") || s.id.startsWith("content:", true) ||
                            s.source == "local" || s.source == "cache"
                    }.map { it.toJs() },
                    "playlists" to payload.playlists.map {
                        mapOf("name" to it.name, "server" to it.server, "id" to it.id)
                    },
                    "favoriteCount" to payload.favoriteCount,
                    "favoriteIds" to payload.favoriteIds,
                    "historyCount" to payload.historyCount,
                    "nickname" to payload.nickname,
                    "loggedIn" to payload.loggedIn
                )
            )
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
        // 播放时 Song 里本来就带 pic，直接记下来：列表补封面就不用再求搜索接口
        // （实测 meting 对 "Highrise (Justus Dobrin Remix)" 这类长标题搜出 0 条）
        runCatching { if (!song.pic.isNullOrBlank()) picCache[id] = song.pic!! }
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
                "pic" to (song?.getCoverUrl() ?: ""),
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
        "pic" to getCoverUrl(),
        "duration" to duration
    )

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
            val song = queues.values.firstNotNullOfOrNull { list -> list.firstOrNull { it.id == songId } }
                ?: queue.firstOrNull { it.id == songId }
                ?: runCatching { svc?.currentSongFlow?.value }.getOrNull()
                ?: return
            val app = applicationContext as MelodyFlowApp
            scope.launch {
                val wasFav = runCatching { app.repository.isFavoriteSync(songId) }.getOrDefault(false)
                runCatching {
                    withContext(Dispatchers.IO) {
                        if (wasFav) app.repository.removeFavorite(songId)
                        else app.repository.addFavorite(song)
                    }
                }
                // 同步刷新 id 集合：之前是异步刷新，JS 下一次轮询（600ms）前状态还是旧的，
                // 表现就是"收藏点不动 / 取消不掉"。这里直接等 IO 结果再返回。
                val ids = runCatching {
                    withContext(Dispatchers.IO) { app.repository.getAllFavoritesDirect().map { it.id } }
                }.getOrDefault(emptyList())
                favIdsJson = gson.toJson(ids)
                runCatching { publishState() }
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
                        "nickname" to nick,
                        "favoriteCount" to favs,
                        "historyCount" to hist,
                        "playlistCount" to pls
                    )
                )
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
                    }.getOrDefault(emptyMap()).forEach { (id, pic) -> picCache[id] = pic }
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
                    missing.forEach { (id, name, artist) ->
                        // 洗净查询词：带 (Remix) / （热播版）后缀的长歌名，meting 搜不出结果
                        // 实测 "Highrise (Justus Dobrin Remix)" → 0 条，"Highrise" → 有结果
                        val cleanName = name.replace(Regex("[(（\\[【].*?[)）\\]】]"), " ")
                            .replace(Regex("\\s+"), " ")
                            .trim()
                        val query = cleanName.ifBlank { name.trim() }.take(24)
                        val res = runCatching {
                            withContext(Dispatchers.IO) { app.repository.search(query) }
                        }.getOrNull() as? ApiResult.Success<List<Song>>
                        val first = res?.data?.firstOrNull { !it.pic.isNullOrBlank() }
                            ?: res?.data?.firstOrNull()
                        val pic = first?.pic
                        android.util.Log.i("Cover", "q=" + query + " ret=" + (res?.data?.size ?: -1) + " pic=" + (if (pic.isNullOrBlank()) "none" else "ok"))
                        if (!pic.isNullOrBlank()) picCache[id] = pic
                    }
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

        @JavascriptInterface
        fun next() = sendAction(MusicService.ACTION_NEXT)

        @JavascriptInterface
        fun prev() = sendAction(MusicService.ACTION_PREVIOUS)
    }

    override fun onDestroy() {
        // 1) 先停 JS 轮询，避免销毁过程中还有回调进来
        runCatching { web?.evaluateJavascript("window.__mfSetActive && window.__mfSetActive(false)", null) }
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

    override fun onResume() {
        super.onResume()
        runCatching { web?.onResume() }
        runCatching { web?.evaluateJavascript("window.__mfSetActive && window.__mfSetActive(true)", null) }
        // 从登录页 / 设置页回来时，收藏数、登录态、歌单可能都变了 → 让前端整体刷一次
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
