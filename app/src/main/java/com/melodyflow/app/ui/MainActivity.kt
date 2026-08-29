package com.melodyflow.app.ui

import android.Manifest
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.viewpager2.widget.ViewPager2
import com.bumptech.glide.Glide
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.navigationrail.NavigationRailView
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.melodyflow.app.BuildConfig
import com.melodyflow.app.R
import com.melodyflow.app.ui.SoundTrailActivity
import com.melodyflow.app.ui.SecondaryFragment
import com.melodyflow.app.data.AppPages
import com.melodyflow.app.adapter.MainPagerAdapter
import com.melodyflow.app.adapter.PlaylistAdapter
import com.melodyflow.app.data.BackupManager
import com.melodyflow.app.data.LocalScanService
import com.melodyflow.app.model.Song
import com.melodyflow.app.service.MusicService
import com.melodyflow.app.ui.onboarding.OnboardingManager
import com.melodyflow.app.ui.onboarding.OnboardingOverlay
import com.melodyflow.app.ui.onboarding.OnboardingPrefs
import com.melodyflow.app.ui.anim.LgaTransitionController
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

class MainActivity : AppCompatActivity() {

    internal lateinit var viewPager: ViewPager2
    internal var bottomNav: BottomNavigationView? = null
    private var navigationRail: NavigationRailView? = null

    // Phase 2：二级页宿主（常驻覆盖层，承载 SecondaryFragment）
    private lateinit var secondaryHost: View
    private var secondaryFragment: SecondaryFragment? = null
    private lateinit var miniPlayer: View
    private lateinit var ivMiniCover: ImageView
    private lateinit var tvMiniTitle: TextView
    private lateinit var tvMiniArtist: TextView
    private lateinit var btnMiniPlay: ImageButton
    private lateinit var btnMiniNext: ImageButton
    private lateinit var btnMiniPrevious: ImageButton

    // 迷你播放器进度条相关
    private var seekBarMini: com.google.android.material.slider.Slider? = null
    private var tvMiniCurrentTime: TextView? = null
    private var tvMiniTotalTime: TextView? = null
    private var btnMiniPlaylist: ImageButton? = null
    private var btnMiniExpand: ImageButton? = null


    private val miniPlayerHandler = Handler(Looper.getMainLooper())
    private val miniPlayerProgressRunnable = object : Runnable {
        override fun run() {
            updateMiniPlayerProgress()
            miniPlayerHandler.postDelayed(this, 500)
        }
    }

    // ponytail: V7-3 横屏右侧播放队列面板已删除，相关字段/方法/调用点同步移除；
    // 竖屏 showMiniPlaylistDialog() 用局部 rvPlaylist，不依赖这些字段。

    var musicService: MusicService? = null
    private var serviceBound = false

    // ponytail: 协同听歌 deep link——服务绑定后播放的歌曲（冷启动时 service 尚未就绪，暂存）
    // Ceiling: Activity 被回收后丢失；升级路径：持久化到 ViewModel
    @Volatile private var pendingListenSong: Song? = null

    private var miniCoverRotationAnimator: ValueAnimator? = null
    
    // Broadcast receiver for background changes
    private val backgroundChangeReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == "com.melodyflow.app.BACKGROUND_CHANGED") {
                com.melodyflow.app.util.BackgroundManager.pendingUpdate = false
                com.melodyflow.app.util.BackgroundManager.applyToActivity(this@MainActivity)
            }
        }
    }

    // StateFlow observation job references
    private var stateFlowObserverJob: kotlinx.coroutines.Job? = null

    private fun observeMusicServiceStateFlow() {
        stateFlowObserverJob?.cancel()
        stateFlowObserverJob = lifecycleScope.launch {
            lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
                launch {
                    musicService?.currentSongFlow?.collect { song ->
                        updateMiniPlayer()
                    }
                }
                launch {
                    musicService?.isPlayingFlow?.collect { isPlaying ->
                        updateMiniPlayer()
                        if (isPlaying) {
                            startMiniPlayerProgressUpdate()
                        }
                    }
                }
                launch {
                    musicService?.playlistFlow?.collect {
                        // playlistFlow 仅供已删除的横屏播放队列面板使用，保留订阅以触发 mini player 更新
                        updateMiniPlayer()
                    }
                }
            }
        }
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            // ponytail: 异步回调时 Activity 可能已销毁
            if (isFinishing || isDestroyed) return
            musicService = (binder as? MusicService.LocalBinder)?.getService()
            serviceBound = true
            // Observe StateFlow for real-time updates
            observeMusicServiceStateFlow()
            updateMiniPlayer()
            startMiniPlayerProgressUpdate()
            // ponytail: 消费 deep link 暂存的待播歌曲（协同听歌入口）
            pendingListenSong?.let { song ->
                pendingListenSong = null
                musicService?.playSong(song)
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            stateFlowObserverJob?.cancel()
            musicService = null
            serviceBound = false
        }
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ ->
        // Whether notification permission is granted or not, start music service
        startMusicService()
    }

    // Storage permission launcher for Android 10 and below
    private val storagePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val writeGranted = permissions[Manifest.permission.WRITE_EXTERNAL_STORAGE] ?: false
        val readGranted = permissions[Manifest.permission.READ_EXTERNAL_STORAGE] ?: false
        if (writeGranted || readGranted) {
            onStoragePermissionGranted()
        } else {
            // Permission denied, still start music service but skip local scan
            startMusicService()
        }
    }

    // Activity result launcher for MANAGE_EXTERNAL_STORAGE on Android 11+
    private val manageStorageLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { _ ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            if (Environment.isExternalStorageManager()) {
                onStoragePermissionGranted()
            } else {
                // Permission denied, still start music service but skip local scan
                startMusicService()
            }
        }
    }

    // ponytail: L1 — Android 13+ 使用 READ_MEDIA_AUDIO 窄权限扫描本地音乐，无需 All-files-access
    private val mediaAudioPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            onStoragePermissionGranted()
        } else {
            // 权限被拒：仍可播放在线音乐，仅跳过本地扫描
            startMusicService()
        }
    }

    companion object {
        private const val REQUEST_STORAGE_PERMISSION = 1001

        // Static flag to ensure incremental scan runs only once per app session (process lifetime)
        @Volatile
        private var hasScannedThisSession = false

        // ponytail: 进程级标志——赞助弹窗仅冷启动（新进程）弹一次，从后台回前台/从其他页面返回不弹
        @Volatile
        private var hasShownPromoteThisSession = false

        // ponytail: 供 ListenTogetherActivity 等外部页面获取 MusicService 引用
        // Ceiling: Activity 被回收后引用可能过期，调用方需 null 检查
        @Volatile
        @android.annotation.SuppressLint("StaticFieldLeak")
        private var latestInstance: MainActivity? = null

        fun getLatestInstance(): MainActivity? = latestInstance
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        latestInstance = this

        setContentView(R.layout.activity_main)

        com.melodyflow.app.util.BackgroundManager.applyToActivity(this)

        // Register background change receiver
        // P1: 应用内广播，统一用 ContextCompat.registerReceiver 显式 NOT_EXPORTED（跨版本安全，消除 API33+ 未指定标志崩溃）
        ContextCompat.registerReceiver(
            this, backgroundChangeReceiver,
            IntentFilter("com.melodyflow.app.BACKGROUND_CHANGED"),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )

        initViews()
        setupViewPager()
        setupBottomNav()
        setupMiniPlayer()
        setupAnimations()
        registerBackPressed()

        // ponytail: 初始显示占位 MiniPlayer（service 绑定后 updateMiniPlayer 会自动切换为真实数据）
        updateMiniPlayer()

        // 检查启动页面设置 或 外部跳转
        val navTo = intent.getStringExtra("nav_to")
        val searchQuery = intent.getStringExtra("search_query")
        val prefs = getSharedPreferences("MelodyFlow", MODE_PRIVATE)
        val startupPage = prefs.getString("startup_page", "home") ?: "home"
        val startPosition = when {
            navTo == "search" || searchQuery != null -> MainPagerAdapter.POS_SEARCH
            // G3: 启动器快捷方式「我的收藏/播放历史」→ 我的页（收藏/历史/本地音乐入口）
            navTo == "library" -> MainPagerAdapter.POS_LIBRARY
            navTo == "ai" -> 0
            startupPage == "ai" -> 0
            else -> 0
        }
        viewPager.setCurrentItem(startPosition, false)
        // 用户要求：页面切换固定从底部导航点选，取消左右滑动快捷切换手势
        viewPager.isUserInputEnabled = false
        updateNavSelection(startPosition)
        bottomNav?.selectedItemId = when (startPosition) {
            0 -> R.id.nav_home
            MainPagerAdapter.POS_SEARCH -> R.id.nav_search
            MainPagerAdapter.POS_LIBRARY -> R.id.nav_library
            else -> R.id.nav_home
        }

        // 如果是从播放器跳转搜索歌手名，触发自动搜索
        if (!searchQuery.isNullOrEmpty()) {
            val searchFragment = supportFragmentManager.findFragmentByTag("f2") as? com.melodyflow.app.ui.SearchFragment
            searchFragment?.performSearchFromExternal(searchQuery)
        }

        // ponytail: 权限请求与 onboarding/弹窗错开——同时弹多个窗口叠加 fragment 切换会触发 ANR
        // 存储权限立即检查（扫描本地音乐依赖），RECORD_AUDIO 延迟到 onboarding 后（仅频谱可视化用，非必要）
        checkStoragePermission()

        // Auto-check for updates on launch (once per day max) — 延后避免弹窗叠加
        viewPager.postDelayed({ checkForUpdateOnLaunch() }, 1200)

        // Show promote/nag dialog on launch — 延后避免与 info/onboarding 叠加触发 ANR
        viewPager.postDelayed({ showPromoteDialog() }, 2000)

        // ponytail: 协同听歌 deep link——冷启动经由 melodyflow://listen 进入时解析并播放
        handleListenDeepLink(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleListenDeepLink(intent)
    }

    /**
     * ponytail: 协同听歌入口——解析 melodyflow://listen?... deep link，
     * 用歌曲元数据构造 Song 并播放。URL/封面可能过期，MusicService 会按 source+id 重新取流。
     * Ceiling: 跨源 ID 体系不互通，仅在本源有效；升级路径：改为传歌名+歌手，接收方重新搜索。
     */
    private fun handleListenDeepLink(intent: Intent?) {
        if (intent == null || intent.action != Intent.ACTION_VIEW) return
        val data = intent.data ?: return
        if (data.scheme != "melodyflow" || data.host != "listen") return
        playListenUri(data)
        // 清掉 action 避免旋转重建时重复触发
        intent.action = null
    }

    /** 解析 melodyflow://listen URI 并播放 */
    private fun playListenUri(data: android.net.Uri) {
        val name = data.getQueryParameter("name") ?: return
        val artist = data.getQueryParameter("artist") ?: ""
        val id = data.getQueryParameter("id") ?: ""
        if (id.isBlank()) return
        val song = Song(
            id = id,
            name = name,
            artist = artist,
            album = data.getQueryParameter("album") ?: "",
            pic = data.getQueryParameter("pic") ?: "",
            source = data.getQueryParameter("source") ?: "netease",
            mid = data.getQueryParameter("mid")?.takeIf { it.isNotBlank() },
            vid = data.getQueryParameter("vid")?.takeIf { it.isNotBlank() },
            duration = data.getQueryParameter("duration")?.toLongOrNull() ?: 0L
        )
        if (serviceBound && musicService != null) {
            musicService?.playSong(song)
        } else {
            pendingListenSong = song
        }
        android.util.Log.i("MainActivity", "Listen link: ${song.name} - ${song.artist} (${song.source})")
    }

    /**
     * ponytail: 剪贴板检测——用户复制了 melodyflow://listen 链接后打开应用，
     * 弹窗询问是否播放。用 prefs 记录已提示过的链接，避免重复弹窗。
     */
    private fun checkClipboardForListenLink() {
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as? android.content.ClipboardManager ?: return
        val clipText = clipboard.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString() ?: return
        // 从剪贴板文本中提取 melodyflow://listen 链接
        val linkRegex = Regex("melodyflow://listen\\?[^\\s\\n]+")
        val link = linkRegex.find(clipText)?.value ?: return
        val uri = android.net.Uri.parse(link)
        if (uri.scheme != "melodyflow" || uri.host != "listen") return
        val name = uri.getQueryParameter("name") ?: return

        // 去重：同一链接只提示一次
        val prefs = getSharedPreferences("MelodyFlow", MODE_PRIVATE)
        val lastPrompted = prefs.getString("last_clipboard_listen_link", "") ?: ""
        if (lastPrompted == link) return
        prefs.edit().putString("last_clipboard_listen_link", link).apply()

        val artist = uri.getQueryParameter("artist") ?: ""
        val title = if (artist.isNotBlank()) "$name - $artist" else name
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("检测到分享的音乐链接")
            .setMessage("是否一起听：\n$title")
            .setPositiveButton("播放") { _, _ -> playListenUri(uri) }
            .setNegativeButton("取消", null)
            .show()
    }

    private var onboardingOverlay: OnboardingOverlay? = null

    /**
     * Auto-check for updates once per day on launch.
     * Shows update dialog if a new version is available.
     */
    private fun checkForUpdateOnLaunch() {
        val prefs = getSharedPreferences("MelodyFlow", MODE_PRIVATE)
        val lastCheck = prefs.getLong("last_update_check", 0L)
        val lastCheckVersion = prefs.getString("last_update_check_version", "") ?: ""
        val currentVersion = BuildConfig.VERSION_NAME
        val now = System.currentTimeMillis()
        // ponytail: 24h 冷却；版本变更时强制重新检查，避免升级后仍被旧冷却锁住
        if (lastCheckVersion == currentVersion && now - lastCheck < 24 * 60 * 60 * 1000L) {
            android.util.Log.d("UpdateCheck", "Skipping: cooldown active, lastCheck=$lastCheck, lastVersion=$lastCheckVersion, current=$currentVersion")
            return
        }
        android.util.Log.i("UpdateCheck", "Starting update check: lastVersion=$lastCheckVersion, current=$currentVersion, elapsed=${now - lastCheck}ms")

        lifecycleScope.launch {
            val checker = com.melodyflow.app.util.UpdateChecker(this@MainActivity)
            val info = checker.checkForUpdate()
            android.util.Log.i("UpdateCheck", "Result: hasUpdate=${info.hasUpdate}, latestVersion=${info.latestVersion}, changelog=${info.changelog.take(50)}")
            // ponytail: 仅在成功获取到响应时才更新冷却时间，避免网络失败导致24h内不再重试
            if (info.latestVersion.isNotEmpty()) {
                prefs.edit()
                    .putLong("last_update_check", now)
                    .putString("last_update_check_version", currentVersion)
                    .apply()
            }
            if (info.hasUpdate) {
                withContext(kotlinx.coroutines.Dispatchers.Main) {
                    showUpdateDialog(info, checker)
                }
            }
        }
    }

    private fun showUpdateDialog(
        info: com.melodyflow.app.util.UpdateInfo,
        checker: com.melodyflow.app.util.UpdateChecker
    ) {
        val dialogView = layoutInflater.inflate(R.layout.dialog_update, null)
        dialogView.findViewById<TextView>(R.id.tvUpdateVersion).text = info.latestVersion
        dialogView.findViewById<TextView>(R.id.tvUpdateChangelog).text = info.changelog

        val progressBar = dialogView.findViewById<com.google.android.material.progressindicator.LinearProgressIndicator>(R.id.progressUpdate)
        val tvProgress = dialogView.findViewById<TextView>(R.id.tvUpdateProgress)
        val btnUpdateNow = dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnUpdateNow)

        val dialog = androidx.appcompat.app.AlertDialog.Builder(this)
            .setView(dialogView)
            .setCancelable(true)
            .create()
        // 圆角玻璃弹窗（整体优雅风格统一）
        dialog.window?.setBackgroundDrawable(
            ContextCompat.getDrawable(this, R.drawable.bg_dialog_rounded)
        )

        btnUpdateNow.setOnClickListener {
            btnUpdateNow.isEnabled = false
            btnUpdateNow.text = "下载中..."
            progressBar.visibility = View.VISIBLE
            tvProgress.visibility = View.VISIBLE

            lifecycleScope.launch {
                val apkFile = checker.downloadApk(info.downloadUrl) { read, total ->
                    runOnUiThread {
                        if (total > 0) {
                            progressBar.max = 100
                            progressBar.progress = (read * 100 / total).toInt()
                            tvProgress.text = "${read / 1024 / 1024}MB / ${total / 1024 / 1024}MB"
                        }
                    }
                }

                if (apkFile != null) {
                    tvProgress.text = "下载完成，正在安装..."
                    // Check install permission for Android 8+
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !packageManager.canRequestPackageInstalls()) {
                        // Prompt user to grant install permission
                        val installIntent = Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:$packageName"))
                        startActivity(installIntent)
                    }
                    checker.installApk(apkFile)
                    dialog.dismiss()
                } else {
                    btnUpdateNow.isEnabled = true
                    btnUpdateNow.text = "立即更新"
                    progressBar.visibility = View.GONE
                    tvProgress.text = "下载失败，请检查网络或代理设置"
                    tvProgress.setTextColor(ContextCompat.getColor(this@MainActivity, android.R.color.holo_red_dark))
                }
            }
        }

        dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnUpdateLater)
            .setOnClickListener { dialog.dismiss() }

        dialog.show()
    }

    /**
     * Show a cute promotional nag dialog on launch.
     * Frequency controlled by "promote_frequency" pref: every_time / daily / never.
     */
    private fun showPromoteDialog() {
        // ponytail: 仅冷启动（新进程）弹一次；Activity 重建（从后台/其他页面返回）不弹
        if (hasShownPromoteThisSession) return
        hasShownPromoteThisSession = true

        val prefs = getSharedPreferences("MelodyFlow", MODE_PRIVATE)
        // J5: 默认值从 every_time 改为 daily——每次冷启动都弹求 Star 弹窗观感极差，
        // 且叠加权限/协议/onboarding/更新共 5 条弹窗链，主线程窗口竞争易 ANR
        val frequency = prefs.getString("promote_frequency", "daily") ?: "daily"
        if (frequency == "never") return

        val lastShown = prefs.getLong("promote_last_shown", 0L)
        val now = System.currentTimeMillis()
        if (frequency == "daily" && now - lastShown < 24 * 60 * 60 * 1000L) return

        // Mark as shown
        prefs.edit().putLong("promote_last_shown", now).apply()

        // Random cute messages — pick one each time
        val messages = listOf(
            "呜…人家给你唱了好多歌，可是连一个小星星都没有…主人给人家点一个嘛，就一个！🥺",
            "主人～人家好努力在唱歌给你听的！能不能帮忙点个小星星呀？人家会更有动力哒～✨",
            "开发者大大说，再没有人点 Star 的话，人家就要断粮了…呜呜，主人忍心吗？🍜",
            "嘿！人家给你推荐了这么多好歌，你也帮人家一个小忙嘛～给个 Star 好不好～💖",
            "主人～人家每天都在偷偷变乖哦！如果你能给个小星星，人家会超级超级开心的！🌟",
            "叮咚！你的小可爱发来一条请求：帮忙点个 Star 嘛～不点的话…人家就蹲在角落哭给你看！😢",
            "主人你知道吗？每个 Star 都是人家的一口饭呢…你已经用了好久好久啦，喂人家一口嘛～🐱",
            "呜呜…人家真的好想让更多人听到歌声呀…主人帮忙宣传一下好不好嘛？拜托拜托！💕",
            "嘘——人家偷偷跟你说，如果你点了 Star，人家会唱得更好听哦…真的真的！🎵",
            "主人～人家蹲在这里等了好久好久了…就等你点一下那个小星星嘛…求求啦！🥺✨"
        )
        val message = messages.random().replace(
            "主人", com.melodyflow.app.ui.gender.GenderProfile.address(OnboardingPrefs.getGender(this))
        )

        val dialogView = layoutInflater.inflate(R.layout.dialog_promote, null)
        dialogView.findViewById<TextView>(R.id.tvPromoteMessage).text = message

        val dialog = androidx.appcompat.app.AlertDialog.Builder(this)
            .setView(dialogView)
            .setCancelable(true)
            .create()

        // 圆角玻璃弹窗（整体优雅风格统一）
        dialog.window?.setBackgroundDrawable(
            ContextCompat.getDrawable(this, R.drawable.bg_dialog_rounded)
        )

        // Star button → open GitHub repo
        dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnStar)
            .setOnClickListener {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/1-20182/music-app-release")))
                dialog.dismiss()
            }

        // Share button → system share
        dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnShare)
            .setOnClickListener {
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, "推荐一个超好用的音乐播放器悠音流！https://github.com/1-20182/music-app-release")
                }
                startActivity(Intent.createChooser(shareIntent, "分享给朋友"))
                dialog.dismiss()
            }

        // 投喂开发者 → 赞赏页
        dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnFeed)
            ?.setOnClickListener {
                startActivity(Intent(this, DonateActivity::class.java))
                dialog.dismiss()
            }

        // Feedback button → open feedback bottom sheet
        dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnFeedback)
            .setOnClickListener {
                // ponytail: 复用 HomeFragmentV3 的反馈弹窗（ViewPager2 position 0）
                val fragment = supportFragmentManager.findFragmentByTag("f0") as? HomeFragmentV3
                    ?: supportFragmentManager.fragments.firstOrNull { it is HomeFragmentV3 } as? HomeFragmentV3
                fragment?.showFeedbackDialog()
                dialog.dismiss()
            }

        // Dismiss
        dialogView.findViewById<TextView>(R.id.tvDismiss)
            .setOnClickListener { dialog.dismiss() }

        // Delay slightly to not clash with other launch dialogs
        Handler(mainLooper).postDelayed({ dialog.show() }, 1500)
    }

    /** 首页 Tab 且二级页栈为空时记录上次返回时间，2 秒内再次返回才真正退出（避免误触直接退出后重载） */
    private var lastBackPressAt = 0L

    /**
     * 统一返回逻辑（API<33 由 framework 调用本方法；API>=33 由系统直接调度
     * OnBackPressedDispatcher 中的 OnBackPressedCallback）。两者都路由到 dispatcher，
     * 由 registerBackPressed() 注册的回调承载真实逻辑，避免新版系统绕过 onBackPressed
     * 直接 finish() 退出应用。
     */
    override fun onBackPressed() {
        super.onBackPressed()
    }

    /**
     * @return true 表示返回已被消费（不应退出应用）；false 表示应交给调用方决定（首页双击退出）。
     */
    private fun handleAppBack(): Boolean {
        if (onboardingOverlay?.handleBack() == true) return true
        // 二级页优先消费返回（A4 收敛 / 钻取回退）
        if (AppPages.subStack.isNotEmpty()) {
            onSecondaryBack()
            return true
        }
        // 在 搜索/资料库 Tab 时，返回键先回到「发现」，而不是直接退出应用
        if (viewPager.currentItem != MainPagerAdapter.POS_HOME) {
            switchTabInstant(MainPagerAdapter.POS_HOME)
            return true
        }
        return false
    }

    private fun registerBackPressed() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (handleAppBack()) return
                // 首页 Tab：双击退出（2 秒窗口），避免误触直接退出导致重新进入重载
                val now = System.currentTimeMillis()
                if (now - lastBackPressAt <= 2000L) {
                    lastBackPressAt = 0L
                    this@MainActivity.finish()
                } else {
                    lastBackPressAt = now
                    android.widget.Toast.makeText(this@MainActivity, "再按一次退出", android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        })
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val isLandscape = newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE
        // ponytail: 热切换布局 — 旋转时重新加载对应方向的布局，不重建 Activity
        val savedItem = viewPager.currentItem
        setContentView(R.layout.activity_main)
        initViews()
        setupViewPager()
        setupBottomNav()
        setupMiniPlayer()
        setupAnimations()
        com.melodyflow.app.util.BackgroundManager.applyToActivity(this)
        viewPager.setCurrentItem(savedItem, false)
        updateNavSelection(savedItem)
        updateMiniPlayer()
    }

    override fun onResume() {
        super.onResume()
        (application as? com.melodyflow.app.MelodyFlowApp)?.onActivityResumed(this)
        updateMiniPlayer()
        // 从「我的」(SettingsActivity) 等外部页返回后，重新同步底部导航选中态，避免 Tab 错乱
        updateNavSelection(viewPager.currentItem)
        // ponytail: 背景热更换——检测 pendingUpdate 标记并全量刷新
        com.melodyflow.app.util.BackgroundManager.applyIfPending(this)
        // Fragment/RecyclerView 在 onResume 时才完全渲染，重新应用文字对比色
        com.melodyflow.app.util.BackgroundManager.reapplyTextContrast(this)
        // ponytail: 剪贴板检测——好友复制的邀请听歌链接，打开应用时弹窗询问是否播放
        checkClipboardForListenLink()
    }

    override fun onPause() {
        super.onPause()
        (application as? com.melodyflow.app.MelodyFlowApp)?.onActivityPaused(this)
        // ponytail: 自动备份——用 appScope 确保 Activity 销毁后仍能完成写文件
        (application as? com.melodyflow.app.MelodyFlowApp)?.appCoroutineScope()?.launch {
            try { BackupManager.getInstance(this@MainActivity).autoBackup() } catch (_: Exception) {}
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        latestInstance = null
        // Phase 2：清理二级页钻取栈，避免重建后残留旧页
        AppPages.subStack.clear()
        removeSecondaryFragment()
        stopMiniPlayerProgressUpdate()
        stateFlowObserverJob?.cancel()
        if (serviceBound) {
            unbindService(serviceConnection)
            serviceBound = false
        }
        // Unregister background change receiver
        unregisterReceiver(backgroundChangeReceiver)
    }

    private var miniCoverContainer: View? = null
    private var ivMiniCoverInternal: ImageView? = null

    private fun initViews() {
        viewPager = findViewById(R.id.viewPager)

        // Handle both portrait and landscape layouts
        bottomNav = findViewById(R.id.bottomNav)
        navigationRail = findViewById(R.id.navRail)
        secondaryHost = findViewById(R.id.secondaryHost)

        miniPlayer = findViewById(R.id.miniPlayer) ?: findViewById(R.id.miniPlayerContainer)
        miniCoverContainer = miniPlayer.findViewById(R.id.miniCoverContainer)
        ivMiniCover = miniPlayer.findViewById(R.id.ivMiniCover)
        // 获取内部ImageView用于旋转动画
        ivMiniCoverInternal = miniPlayer.findViewById(R.id.ivMiniCover)
        tvMiniTitle = miniPlayer.findViewById(R.id.tvMiniTitle)
        tvMiniArtist = miniPlayer.findViewById(R.id.tvMiniArtist)
        btnMiniPlay = miniPlayer.findViewById(R.id.btnMiniPlay)
        btnMiniNext = miniPlayer.findViewById(R.id.btnMiniNext)
        btnMiniPrevious = miniPlayer.findViewById(R.id.btnMiniPrevious)

        // ponytail: 横屏迷你播放器控件（seekBarMini 等）原属 mini_player_land.xml，
        // 该布局从未被 include，findViewById 返回 null，相关功能一直失效。
        // 布局已作为僵尸文件删除，此处变量保持 null，所有 ?. 调用为 no-op。

        // Initialize landscape navigation — V21: NavigationRailView or legacy custom nav
            val navRailView = findViewById<com.google.android.material.navigationrail.NavigationRailView?>(R.id.navRail)
            navRailView?.setOnItemSelectedListener { item ->
                when (item.itemId) {
                    R.id.nav_home -> switchTabInstant(MainPagerAdapter.POS_HOME)
                    R.id.nav_search -> switchTabInstant(MainPagerAdapter.POS_SEARCH)
                    R.id.nav_library -> switchTabInstant(MainPagerAdapter.POS_LIBRARY)
                    R.id.nav_settings -> {
                        val intent = Intent(this, SettingsActivity::class.java)
                        com.melodyflow.app.ui.anim.LgaTransitionController.launch(this, intent)
                    }
                    else -> return@setOnItemSelectedListener false
                }
                true
            }
    }

    private fun updateNavSelection(position: Int) {
        // V21: NavigationRailView selection（横屏 rail 保留设置项）
        navigationRail?.selectedItemId = when (position) {
            0 -> R.id.nav_home
            MainPagerAdapter.POS_SEARCH -> R.id.nav_search
            MainPagerAdapter.POS_LIBRARY -> R.id.nav_library
            else -> R.id.nav_home
        }
        // 底部导航 3 Tab（发现/搜索/资料库）
        bottomNav?.selectedItemId = when (position) {
            0 -> R.id.nav_home
            MainPagerAdapter.POS_SEARCH -> R.id.nav_search
            MainPagerAdapter.POS_LIBRARY -> R.id.nav_library
            else -> R.id.nav_home
        }
    }

    /** 跳回发现 Tab（供二级页返回复用） */
    fun selectHomeTab() {
        switchTabInstant(0)
    }

    // ===================== Phase 2：二级页宿主（A3/A4 圆形扩散转场） =====================

    /** 入口：从资料库 9 瓷砖 / 设置入口触发，钻取或首开 SecondaryFragment。 */
    fun openSecondary(spec: AppPages.PageSpec, originView: View, isDrillPush: Boolean = false) {
        val (cx, cy) = centerOf(originView)
        val firstOpen = AppPages.subStack.isEmpty()
        AppPages.subStack.addLast(AppPages.PageState(spec, cx, cy))
        if (firstOpen) {
            ensureSecondaryAdded()
            // ponytail: 宿主先盖不透明同款渐变，环外不露一级界面（杜绝「二级混一级」）。
            if (::secondaryHost.isInitialized) {
                secondaryHost.background = com.melodyflow.app.util.BackgroundManager.opaquePreset(this)
            }
            // ⑥ 关键修复：一级界面（ViewPager + 底部导航 + 侧栏）显式隐藏，
            // 彻底消除「二级页与一级页相互重叠」——无论二级层背景是否被其它逻辑清成透明，
            // 一级内容都已不在视图树中，绝无透出/叠加可能。
            setPrimaryChromeVisible(false)
            // 先渲染（注册布局回调触发 reveal），后置 VISIBLE——reveal 从半径 0 起步，
            // 首帧即被裁剪，避免「先整页弹出、再缩回、再扩散」的闪跳。
            secondaryFragment?.renderCurrent(spec, animateReveal = !isDrillPush, cx = cx, cy = cy)
            secondaryHost.visibility = View.VISIBLE
        } else {
            // 多层钻取：复用已可见的覆盖层，仅做 body 推送动画（粉金三停渐变背景始终保留）
            secondaryFragment?.renderCurrent(spec, isDrillPush = true)
        }
    }

    /** 返回键 / 顶栏返回：出栈。栈深>1 回退上一页（无全屏收敛）；栈深=1 触发 A4 收敛并移除。 */
    fun onSecondaryBack() {
        // P1：多选态返回先清多选，不离开页面（左上返回已由 btnBack 拦截，此分支兜底系统返回键）
        val frag = secondaryFragment
        if (frag != null && frag.isInMultiSelect()) {
            frag.exitMultiSelect()
            return
        }
        if (AppPages.subStack.isEmpty()) { removeSecondaryFragment(); return }
        if (AppPages.subStack.size <= 1) {
            closeSecondaryTop(exit = true)
        } else {
            AppPages.subStack.removeLast()
            secondaryFragment?.renderCurrent(AppPages.subStack.last().spec, isDrillPop = true)
        }
    }

    private fun ensureSecondaryAdded() {
        if (secondaryFragment != null) return
        secondaryFragment = SecondaryFragment()
        supportFragmentManager.beginTransaction()
            .add(R.id.secondaryHost, secondaryFragment!!, "secondary")
            .commitNow()
    }

    private fun closeSecondaryTop(exit: Boolean) {
        if (AppPages.subStack.isEmpty()) { removeSecondaryFragment(); return }
        AppPages.subStack.removeLast()
        val frag = secondaryFragment ?: return
        if (exit) {
            val (cx, cy) = frag.getExitCenter()
            val rootView = frag.view
            if (rootView != null) {
                rootView.post {
                    LgaTransitionController.playExitRevealFrom(this, rootView, cx, cy) {
                        removeSecondaryFragment()
                    }
                }
            } else {
                removeSecondaryFragment()
            }
        } else {
            removeSecondaryFragment()
        }
    }

    private fun removeSecondaryFragment() {
        secondaryFragment?.let {
            try {
                supportFragmentManager.beginTransaction().remove(it).commitNowAllowingStateLoss()
            } catch (_: Exception) { }
        }
        secondaryFragment = null
        if (::secondaryHost.isInitialized) secondaryHost.visibility = View.GONE
        // ⑥ 关键修复：二级页完全关闭后恢复一级界面骨架（ViewPager + 底部导航 + 侧栏）
        setPrimaryChromeVisible(true)
    }

    /** 二级页开/关时显隐一级界面骨架（ViewPager + 底部导航 + 侧栏）。
     *  关闭时恢复可见，确保返回一级界面后 Tab/内容完好、且绝不与二级页相互重叠。 */
    private fun setPrimaryChromeVisible(visible: Boolean) {
        val v = if (visible) View.VISIBLE else View.GONE
        if (::viewPager.isInitialized) viewPager.visibility = v
        bottomNav?.visibility = v
        navigationRail?.visibility = v
    }

    private fun centerOf(v: View): Pair<Int, Int> {
        val loc = IntArray(2)
        v.getLocationOnScreen(loc)
        return (loc[0] + v.width / 2) to (loc[1] + v.height / 2)
    }

    private fun setupAnimations() {
        // 设置迷你播放器封面旋转动画 - 只旋转内部ImageView
        miniCoverRotationAnimator = ValueAnimator.ofFloat(0f, 360f).apply {
            duration = 20000
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.RESTART
            interpolator = null
            addUpdateListener { anim ->
                val value = anim.animatedValue as Float
                // 旋转内部的ImageView，保持容器不动
                ivMiniCoverInternal?.rotation = value
            }
        }
    }

    private fun updateMiniCoverAnimation(isPlaying: Boolean) {
        if (isPlaying) {
            if (miniCoverRotationAnimator?.isRunning != true) {
                miniCoverRotationAnimator?.start()
            }
        } else {
            miniCoverRotationAnimator?.pause()
        }
    }

    private fun animateButtonPress(view: View) {
        val scaleDown = ObjectAnimator.ofFloat(view, "scaleX", 1f, 0.9f).apply {
            duration = 100
            interpolator = DecelerateInterpolator()
        }
        val scaleDownY = ObjectAnimator.ofFloat(view, "scaleY", 1f, 0.9f).apply {
            duration = 100
            interpolator = DecelerateInterpolator()
        }
        val scaleUp = ObjectAnimator.ofFloat(view, "scaleX", 0.9f, 1f).apply {
            duration = 150
            interpolator = OvershootInterpolator(1.5f)
            startDelay = 100
        }
        val scaleUpY = ObjectAnimator.ofFloat(view, "scaleY", 0.9f, 1f).apply {
            duration = 150
            interpolator = OvershootInterpolator(1.5f)
            startDelay = 100
        }
        AnimatorSet().apply {
            playTogether(scaleDown, scaleDownY)
            playTogether(scaleUp, scaleUpY)
            start()
        }
    }

    private fun animateMiniPlayerShow() {
        miniPlayer.alpha = 0f
        miniPlayer.translationY = 100f
        miniPlayer.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(400)
            .setInterpolator(DecelerateInterpolator(2f))
            .start()
    }

    private fun animateMiniPlayerHide() {
        miniPlayer.animate()
            .alpha(0f)
            .translationY(100f)
            .setDuration(250)
            .setInterpolator(AccelerateDecelerateInterpolator())
            .start()
    }

    private fun setupViewPager() {
        viewPager.adapter = MainPagerAdapter(this)
        // 用户要求：页面切换固定从底部导航点选，取消左右滑动快捷切换手势
        viewPager.isUserInputEnabled = false
        // ponytail: offscreenPageLimit 设为 OFFSCREEN_PAGE_LIMIT_DEFAULT (0) —
        // 预加载 Fragment 导致非当前 Fragment 的 RecyclerView item 拦截触摸事件
        // （排行榜"新歌榜"覆盖在 QQ 电台封面上，触摸事件穿透 ViewPager2）
        viewPager.offscreenPageLimit = ViewPager2.OFFSCREEN_PAGE_LIMIT_DEFAULT

        // ponytail: pageTransformer — 滑动过渡动画
        // 天花板：失去堆叠视差纵深感，但换来纯净无穿帮
        viewPager.setPageTransformer { page, position ->
            val absPos = kotlin.math.abs(position)
            page.apply {
                alpha = (1f - absPos).coerceIn(0f, 1f)
                translationX = page.width.toFloat() * -position * 0.3f
                scaleX = (1f - absPos * 0.05f).coerceAtLeast(0.95f)
                scaleY = (1f - absPos * 0.05f).coerceAtLeast(0.95f)
            }
        }

        viewPager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                super.onPageSelected(position)
                val itemId = when (position) {
                    0 -> R.id.nav_home
                    MainPagerAdapter.POS_SEARCH -> R.id.nav_search
                    MainPagerAdapter.POS_LIBRARY -> R.id.nav_library
                            else -> R.id.nav_home
                }
                // 底部导航 3 Tab（发现/搜索/资料库）
                bottomNav?.selectedItemId = itemId
                // Update landscape nav selection
                updateNavSelection(position)
                // ponytail: 确保非当前页面的 Fragment View 不拦截触摸事件
                disableNonCurrentPageTouch(position)
                // ponytail: 页面切换后新 Fragment 可能有 ?attr/colorSurface 背景，需清除
                com.melodyflow.app.util.BackgroundManager.reapplyTextContrast(this@MainActivity)
            }
        })

        // ponytail: 初始化后延迟禁用非当前页触摸，确保 ViewPager2 内部 RecyclerView 已填充
        viewPager.post { disableNonCurrentPageTouch(viewPager.currentItem) }
    }

    private fun setupBottomNav() {
        bottomNav?.setOnItemSelectedListener { item ->
            // 兜底：若二级页栈已空但覆盖层未清理（退出动画期间切 tab），立即移除避免遮挡
            if (AppPages.subStack.isEmpty() && secondaryFragment != null) {
                removeSecondaryFragment()
            }
            // 底部导航 3 Tab（发现/搜索/资料库；设置入口在右上角）
            val position = when (item.itemId) {
                R.id.nav_home -> MainPagerAdapter.POS_HOME
                R.id.nav_search -> MainPagerAdapter.POS_SEARCH
                R.id.nav_library -> MainPagerAdapter.POS_LIBRARY
                else -> 0
            }
            switchTabInstant(position)
            true
        }
    }

    /**
     * ponytail(2026-08-29 转场手感修复)：Tab 切换不再平滑滑过中间页。
     * 旧 setCurrentItem(pos, true) 会让 ViewPager2 从中间页上滑过去，而 offscreenPageLimit=0
     * 意味着中间 Fragment 在滑动途中现场 inflate——既掉帧又出现「页面从眼前穿过」的别扭观感。
     * 改为即时切换 + 140ms 轻淡入：内容首帧即出现，仅轻微透明度过渡。
     */
    private fun switchTabInstant(position: Int) {
        if (viewPager.currentItem == position) return
        viewPager.setCurrentItem(position, false)
        viewPager.animate().cancel()
        viewPager.alpha = 0.5f
        viewPager.animate().alpha(1f)
            .setDuration(140L)
            .setInterpolator(DecelerateInterpolator())
            .start()
    }

    // Custom nav rail handling is done separately if needed

    // ponytail: 禁用非当前页面的 Fragment 内部触摸事件
    // ViewPager2 的 FragmentStateAdapter 使用 BEHAVIOR_RESUME_ONLY_CURRENT_FRAGMENT，
    // 非当前 Fragment 只到 onStart 不到 onResume。这里通过 Fragment 生命周期回调控制
    // 触摸事件，而不是操作 ViewPager2 内部的 RecyclerView。
    // 实际修复：在 HomeFragmentV3.onViewCreated 中为 radioQq/radioNetease 设置
    // clickable=true + elevation，确保它们在 Z 轴上优先接收触摸。此方法保留为空。
    private fun disableNonCurrentPageTouch(currentPosition: Int) {
        // ponytail: 不再需要在这里操作——触摸穿透问题通过 offscreenPageLimit=0 和
        // Fragment 的 clickable/elevation 属性修复。如果仍然出现触摸穿透，
        // 可以在此遍历 RecyclerView 子 View 并设置 descendantFocusability。
    }

    private fun setupMiniPlayer() {
        miniPlayer.setOnClickListener {
            animateButtonPress(miniPlayer)
            val intent = Intent(this, PlayerActivity::class.java)
            // ⑥ 封面圆心水波纹转场：从 MiniPlayer 封面破屏展开
            LgaTransitionController.launch(this, miniCoverContainer!!, intent)
        }

        btnMiniPlay.setOnClickListener {
            animateButtonPress(btnMiniPlay)
            val intent = Intent(this, MusicService::class.java).apply {
                action = MusicService.ACTION_PLAY_PAUSE
            }
            startService(intent)
            updateMiniPlayer()
        }

        btnMiniNext.setOnClickListener {
            animateButtonPress(btnMiniNext)
            val intent = Intent(this, MusicService::class.java).apply {
                action = MusicService.ACTION_NEXT
            }
            startService(intent)
            updateMiniPlayer()
        }

        btnMiniPrevious.setOnClickListener {
            animateButtonPress(btnMiniPrevious)
            val intent = Intent(this, MusicService::class.java).apply {
                action = MusicService.ACTION_PREVIOUS
            }
            startService(intent)
            updateMiniPlayer()
        }

        // 横屏迷你播放器额外按钮
        btnMiniPlaylist?.setOnClickListener {
            animateButtonPress(it)
            showMiniPlaylistDialog()
        }

        btnMiniExpand?.setOnClickListener {
            animateButtonPress(it)
            val intent = Intent(this, PlayerActivity::class.java)
            LgaTransitionController.launch(this, miniCoverContainer!!, intent)
        }

        // 设置进度条监听器
        setupMiniPlayerSeekBar()
    }

    private fun setupMiniPlayerSeekBar() {
        seekBarMini?.addOnChangeListener { slider, value, fromUser ->
            if (fromUser) {
                tvMiniCurrentTime?.text = formatTime(value.toInt())
            }
        }

        seekBarMini?.addOnSliderTouchListener(object : com.google.android.material.slider.Slider.OnSliderTouchListener {
            override fun onStartTrackingTouch(slider: com.google.android.material.slider.Slider) {}
            override fun onStopTrackingTouch(slider: com.google.android.material.slider.Slider) {
                musicService?.seekTo(slider.value.toInt())
            }
        })
    }

    private fun startMiniPlayerProgressUpdate() {
        miniPlayerHandler.removeCallbacks(miniPlayerProgressRunnable)
        miniPlayerHandler.post(miniPlayerProgressRunnable)
    }

    private fun stopMiniPlayerProgressUpdate() {
        miniPlayerHandler.removeCallbacks(miniPlayerProgressRunnable)
    }

    private fun updateMiniPlayerProgress() {
        musicService?.let { service ->
            try {
                val position = service.getCurrentPosition()
                val duration = service.getDuration()

                // 更新进度条最大值
                if (duration > 0) {
                    seekBarMini?.valueTo = duration.toFloat()
                    tvMiniTotalTime?.text = formatTime(duration)
                }

                // 更新当前进度
                if (duration > 0 || position > 0) {
                    val safePosition = position.coerceIn(0, duration.coerceAtLeast(0))
                    seekBarMini?.value = safePosition.toFloat()
                    tvMiniCurrentTime?.text = formatTime(safePosition)
                }
            } catch (e: Exception) {
                // 播放器未准备好，跳过更新
            }
        }
    }

    private fun formatTime(milliseconds: Int): String {
        val seconds = (milliseconds / 1000) % 60
        val minutes = (milliseconds / (1000 * 60)) % 60
        return String.format("%d:%02d", minutes, seconds)
    }

    private fun showMiniPlaylistDialog() {
        val playlist = musicService?.getPlaylist() ?: emptyList()
        if (playlist.isEmpty()) {
            android.widget.Toast.makeText(this, "播放列表为空", android.widget.Toast.LENGTH_SHORT).show()
            return
        }

        val dialog = com.google.android.material.bottomsheet.BottomSheetDialog(this)
        val view = layoutInflater.inflate(R.layout.dialog_playlist, null)
        dialog.setContentView(view)

        val rvPlaylist = view.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.rvPlaylist)
        val tvTitle = view.findViewById<TextView>(R.id.tvTitle)
        val btnClose = view.findViewById<ImageButton>(R.id.btnClose)

        tvTitle?.text = "播放列表 (${playlist.size})"

        val currentSongId = musicService?.getCurrentSong()?.id
        val adapter = PlaylistAdapter(currentSongId) { song ->
            musicService?.playSong(song)
            dialog.dismiss()
        }
        adapter.submitList(playlist)

        rvPlaylist?.layoutManager = LinearLayoutManager(this)
        rvPlaylist?.adapter = adapter
        rvPlaylist?.itemAnimator = androidx.recyclerview.widget.DefaultItemAnimator()

        // V22: 拖拽排序 — ItemTouchHelper
        adapter.onItemMoved = { from, to ->
            musicService?.movePlaylistItem(from, to)
        }
        val callback = object : androidx.recyclerview.widget.ItemTouchHelper.SimpleCallback(
            androidx.recyclerview.widget.ItemTouchHelper.UP or androidx.recyclerview.widget.ItemTouchHelper.DOWN,
            0
        ) {
            override fun onMove(
                rv: RecyclerView,
                viewHolder: RecyclerView.ViewHolder,
                target: RecyclerView.ViewHolder
            ): Boolean {
                val from = viewHolder.bindingAdapterPosition
                val to = target.bindingAdapterPosition
                if (from == RecyclerView.NO_POSITION || to == RecyclerView.NO_POSITION) return false
                adapter.moveItem(from, to)
                return true
            }
            override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) {}
            override fun isLongPressDragEnabled(): Boolean = true
        }
        androidx.recyclerview.widget.ItemTouchHelper(callback).attachToRecyclerView(rvPlaylist)

        // 滚动到当前播放歌曲居中
        val currentPos = playlist.indexOfFirst { it.id == currentSongId }
        if (currentPos > 0) {
            rvPlaylist?.post {
                (rvPlaylist?.layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(
                    currentPos,
                    (rvPlaylist.height / 2) - (rvPlaylist.getChildAt(0)?.height?.div(2) ?: 0)
                )
            }
        }

        btnClose?.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()
    }

    private fun checkStoragePermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // Android 13+: 使用 READ_MEDIA_AUDIO 窄权限扫描本地音乐，无需 All-files-access
            if (ContextCompat.checkSelfPermission(
                    this, Manifest.permission.READ_MEDIA_AUDIO
                ) == PackageManager.PERMISSION_GRANTED
            ) {
                onStoragePermissionGranted()
            } else if (ActivityCompat.shouldShowRequestPermissionRationale(
                    this, Manifest.permission.READ_MEDIA_AUDIO
                )
            ) {
                AlertDialog.Builder(this)
                    .setTitle("需要音乐访问权限")
                    .setMessage("悠音流需要读取本地音乐文件的权限来扫描和管理您的音乐库。")
                    .setPositiveButton("授权") { _, _ ->
                        mediaAudioPermissionLauncher.launch(Manifest.permission.READ_MEDIA_AUDIO)
                    }
                    .setNegativeButton("稍后") { _, _ -> startMusicService() }
                    .setCancelable(false)
                    .show()
            } else {
                mediaAudioPermissionLauncher.launch(Manifest.permission.READ_MEDIA_AUDIO)
            }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // Android 11+: Use MANAGE_EXTERNAL_STORAGE
            if (Environment.isExternalStorageManager()) {
                onStoragePermissionGranted()
            } else {
                // Show rationale dialog before opening settings
                AlertDialog.Builder(this)
                    .setTitle("需要存储权限")
                    .setMessage("悠音流需要访问存储权限来扫描本地音乐文件和管理备份。请在设置中授予\"所有文件访问\"权限。")
                    .setPositiveButton("前往设置") { _, _ ->
                        try {
                            val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                                data = Uri.parse("package:$packageName")
                            }
                            manageStorageLauncher.launch(intent)
                        } catch (e: Exception) {
                            // Fallback to generic settings
                            val intent = Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
                            manageStorageLauncher.launch(intent)
                        }
                    }
                    .setNegativeButton("稍后") { _, _ ->
                        // User declined, still start music service
                        startMusicService()
                    }
                    .setCancelable(false)
                    .show()
            }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            // Android 6-10: Use runtime permissions
            val writeGranted = ContextCompat.checkSelfPermission(
                this, Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
            val readGranted = ContextCompat.checkSelfPermission(
                this, Manifest.permission.READ_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED

            if (writeGranted && readGranted) {
                onStoragePermissionGranted()
            } else {
                if (ActivityCompat.shouldShowRequestPermissionRationale(
                        this, Manifest.permission.WRITE_EXTERNAL_STORAGE
                    ) || ActivityCompat.shouldShowRequestPermissionRationale(
                        this, Manifest.permission.READ_EXTERNAL_STORAGE
                    )
                ) {
                    // Show rationale
                    AlertDialog.Builder(this)
                        .setTitle("需要存储权限")
                        .setMessage("悠音流需要存储权限来扫描本地音乐文件和管理备份。")
                        .setPositiveButton("授权") { _, _ ->
                            storagePermissionLauncher.launch(
                                arrayOf(
                                    Manifest.permission.WRITE_EXTERNAL_STORAGE,
                                    Manifest.permission.READ_EXTERNAL_STORAGE
                                )
                            )
                        }
                        .setNegativeButton("稍后") { _, _ ->
                            startMusicService()
                        }
                        .setCancelable(false)
                        .show()
                } else {
                    // First time request
                    storagePermissionLauncher.launch(
                        arrayOf(
                            Manifest.permission.WRITE_EXTERNAL_STORAGE,
                            Manifest.permission.READ_EXTERNAL_STORAGE
                        )
                    )
                }
            }
        } else {
            // Below Android 6: permissions granted at install time
            onStoragePermissionGranted()
        }
    }

    /**
     * Called when storage permission is granted.
     * Triggers: notification permission check -> music service start -> auto scan -> backup check
     */
    private fun onStoragePermissionGranted() {
        // Check notification permission (Android 13+)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            when {
                ContextCompat.checkSelfPermission(
                    this, Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED -> {
                    startMusicService()
                }
                else -> {
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
        } else {
            startMusicService()
        }

        // Trigger incremental scan in background (only once per session)
        triggerIncrementalScan()

        // Check for backup restore opportunity
        checkBackupAndRestore()
    }

    /**
     * Trigger incremental scan on startup, only once per app session.
     * Uses a static flag (not SharedPreferences) so it resets when the app process is killed.
     */
    private fun triggerIncrementalScan() {
        if (hasScannedThisSession) return

        // Mark as scanned for this session
        hasScannedThisSession = true

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val scanService = LocalScanService.getInstance(this@MainActivity)
                val count = scanService.incrementalScan()
                if (count > 0) {
                    android.util.Log.i("MainActivity", "Incremental scan found $count new songs")
                } else {
                    android.util.Log.i("MainActivity", "Incremental scan: no new songs found")
                }
            } catch (e: Exception) {
                android.util.Log.e("MainActivity", "Incremental scan failed", e)
            }
        }
    }

    /**
     * ponytail: 静默自动恢复——检测到备份且数据库为空时直接恢复，不再弹窗打扰用户。
     * 只在首次（auto_restore_done 标志）执行，避免每次启动重复恢复覆盖新数据。
     */
    private fun checkBackupAndRestore() {
        lifecycleScope.launch {
            try {
                val backupManager = BackupManager.getInstance(this@MainActivity)
                val hasBackup = withContext(Dispatchers.IO) { backupManager.hasBackupFile() }
                if (!hasBackup) return@launch

                val isDbEmpty = withContext(Dispatchers.IO) { backupManager.isDatabaseEmpty() }
                if (!isDbEmpty) return@launch

                val backupFile = withContext(Dispatchers.IO) { backupManager.getLatestBackupFile() }
                    ?: return@launch

                val success = withContext(Dispatchers.IO) {
                    backupManager.importBackup(backupFile, BackupManager.ImportOptions())
                }
                if (success) {
                    android.util.Log.i("MainActivity", "Auto-restore from backup succeeded")
                }
            } catch (e: Exception) {
                android.util.Log.e("MainActivity", "Auto-restore failed", e)
            }
        }
    }

    private fun startMusicService() {
        val intent = Intent(this, MusicService::class.java)
        startService(intent)
        bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)
    }

    fun updateMiniPlayer() {
        val service = musicService
        if (service != null) {
            val song = service.getCurrentSong()
            if (song != null) {
                if (miniPlayer.visibility != View.VISIBLE) {
                    miniPlayer.visibility = View.VISIBLE
                    animateMiniPlayerShow()
                }
                tvMiniTitle.text = song.name
                tvMiniArtist.text = song.artist

                val coverSource = if (song.pic.isNotBlank() && !song.pic.startsWith("http")) {
                    val picFile = java.io.File(song.pic)
                    if (picFile.exists()) {
                        android.util.Log.i("MainActivity", "Loading local cover for ${song.name}: ${song.pic}")
                        android.net.Uri.fromFile(picFile)
                    } else {
                        android.util.Log.w("MainActivity", "Local cover file not found: ${song.pic}, falling back to URL")
                        song.getCoverUrl()
                    }
                } else {
                    song.getCoverUrl()
                }
                android.util.Log.i("MainActivity", "Cover source for ${song.name}: $coverSource")

                Glide.with(this)
                    .load(coverSource)
                    .placeholder(R.drawable.ic_music_note)
                    .error(R.drawable.ic_music_note)
                    .centerCrop()
                    .into(ivMiniCover)

                btnMiniPlay.setImageResource(
                    if (service.isPlaying()) R.drawable.ic_pause else R.drawable.ic_play
                )

                updateMiniCoverAnimation(service.isPlaying())

                // 启用控制按钮
                btnMiniPlay.isEnabled = true
                btnMiniPrevious.isEnabled = true
                btnMiniNext.isEnabled = true

                // 更新迷你播放器进度条
                updateMiniPlayerProgress()
            } else {
                // ponytail: 无歌时显示占位文案而非隐藏，播放后自动切换为真实数据
                showMiniPlayerPlaceholder()
            }
        } else {
            // ponytail: service 未绑定时也显示占位
            showMiniPlayerPlaceholder()
        }
    }

    private fun showMiniPlayerPlaceholder() {
        if (miniPlayer.visibility != View.VISIBLE) {
            miniPlayer.visibility = View.VISIBLE
            animateMiniPlayerShow()
        }
        tvMiniTitle.text = "悠音流"
        tvMiniArtist.text = "点击选择歌曲"
        Glide.with(this)
            .load(R.drawable.ic_music_note)
            .centerCrop()
            .into(ivMiniCover)
        btnMiniPlay.setImageResource(R.drawable.ic_play)
        btnMiniPlay.isEnabled = false
        btnMiniPrevious.isEnabled = false
        btnMiniNext.isEnabled = false
        miniCoverRotationAnimator?.cancel()
    }

    fun navigateToPlayer() {
        val intent = Intent(this, PlayerActivity::class.java)
        val options = android.app.ActivityOptions.makeSceneTransitionAnimation(
            this, miniCoverContainer ?: return, "coverTransition"
        )
        startActivity(intent, options.toBundle())
    }
}
