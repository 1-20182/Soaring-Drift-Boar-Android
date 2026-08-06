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
import com.melodyflow.app.adapter.MainPagerAdapter
import com.melodyflow.app.adapter.PlaylistAdapter
import com.melodyflow.app.data.BackupManager
import com.melodyflow.app.data.LocalScanService
import com.melodyflow.app.model.Song
import com.melodyflow.app.service.MusicService
import com.melodyflow.app.ui.onboarding.OnboardingManager
import com.melodyflow.app.ui.onboarding.OnboardingOverlay
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

class MainActivity : AppCompatActivity() {

    internal lateinit var viewPager: ViewPager2
    internal var bottomNav: BottomNavigationView? = null
    private var navigationRail: NavigationRailView? = null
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
        private var latestInstance: MainActivity? = null

        fun getLatestInstance(): MainActivity? = latestInstance
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        latestInstance = this

        setContentView(R.layout.activity_main)

        com.melodyflow.app.util.BackgroundManager.applyToActivity(this)

        // Register background change receiver
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(backgroundChangeReceiver, IntentFilter("com.melodyflow.app.BACKGROUND_CHANGED"), Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(backgroundChangeReceiver, IntentFilter("com.melodyflow.app.BACKGROUND_CHANGED"))
        }

        initViews()
        setupViewPager()
        setupBottomNav()
        setupMiniPlayer()
        setupAnimations()

        // ponytail: 初始显示占位 MiniPlayer（service 绑定后 updateMiniPlayer 会自动切换为真实数据）
        updateMiniPlayer()

        // 检查启动页面设置 或 外部跳转
        val navTo = intent.getStringExtra("nav_to")
        val searchQuery = intent.getStringExtra("search_query")
        val prefs = getSharedPreferences("MelodyFlow", MODE_PRIVATE)
        val startupPage = prefs.getString("startup_page", "home") ?: "home"
        val startPosition = when {
            navTo == "search" || searchQuery != null -> 1
            navTo == "ai" -> 0
            startupPage == "ai" -> 0
            else -> 0
        }
        viewPager.setCurrentItem(startPosition, false)
        updateNavSelection(startPosition)
        bottomNav?.selectedItemId = when (startPosition) {
            0 -> R.id.nav_home
            1 -> R.id.nav_search
            2 -> R.id.nav_library
            else -> R.id.nav_home
        }

        // 如果是从播放器跳转搜索歌手名，触发自动搜索
        if (!searchQuery.isNullOrEmpty()) {
            val searchFragment = supportFragmentManager.findFragmentByTag("f1") as? com.melodyflow.app.ui.SearchFragment
            searchFragment?.performSearchFromExternal(searchQuery)
        }

        checkPermissions()
        checkAndShowInfoDialog()
        checkAndShowOnboarding()

        // Auto-check for updates on launch (once per day max)
        checkForUpdateOnLaunch()

        // Show promote/nag dialog on launch
        showPromoteDialog()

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
                    tvProgress.setTextColor(getColor(android.R.color.holo_red_dark))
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
        val frequency = prefs.getString("promote_frequency", "every_time") ?: "every_time"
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
        val message = messages.random()

        val dialogView = layoutInflater.inflate(R.layout.dialog_promote, null)
        dialogView.findViewById<TextView>(R.id.tvPromoteMessage).text = message

        val dialog = androidx.appcompat.app.AlertDialog.Builder(this)
            .setView(dialogView)
            .setCancelable(true)
            .create()

        // Star button → open GitHub repo
        dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnStar)
            .setOnClickListener {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/1-20182/melodyflow-android")))
                dialog.dismiss()
            }

        // Share button → system share
        dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnShare)
            .setOnClickListener {
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, "推荐一个超好用的音乐播放器 MelodyFlow！https://github.com/1-20182/melodyflow-android")
                }
                startActivity(Intent.createChooser(shareIntent, "分享给朋友"))
                dialog.dismiss()
            }

        // Feed button → open donate page directly
        dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnFeed)
            .setOnClickListener {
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

    private fun checkAndShowOnboarding() {
        if (!OnboardingManager.isCompleted(this)) {
            onboardingOverlay = OnboardingOverlay.show(this)
            onboardingOverlay?.onPageChange = { page ->
                viewPager.setCurrentItem(page, true)
                bottomNav?.selectedItemId = when (page) {
                    1 -> R.id.nav_search
                    2 -> R.id.nav_library
                    else -> R.id.nav_home
                }
            }
        }
    }

    override fun onBackPressed() {
        if (onboardingOverlay?.handleBack() == true) return
        super.onBackPressed()
    }

    private fun checkAndShowInfoDialog() {
        val prefs = getSharedPreferences("MelodyFlow", MODE_PRIVATE)
        val lastVersionCode = prefs.getInt("last_version_code", 0)
        val currentVersionCode = BuildConfig.VERSION_CODE
        val hasAgreed = prefs.getBoolean("has_agreed_to_terms", false)

        when {
            !hasAgreed -> {
                // 首次使用，显示用户协议
                val intent = Intent(this, InfoDialogActivity::class.java).apply {
                    putExtra(InfoDialogActivity.EXTRA_FIRST_TIME, true)
                }
                startActivity(intent)
                // 首次使用时同时设置同意协议和当前版本号，避免下次启动误判为版本更新
                prefs.edit()
                    .putBoolean("has_agreed_to_terms", true)
                    .putInt("last_version_code", currentVersionCode)
                    .apply()
            }
            currentVersionCode > lastVersionCode -> {
                // 版本更新，显示更新日志和捐赠提示
                val intent = Intent(this, InfoDialogActivity::class.java).apply {
                    putExtra(InfoDialogActivity.EXTRA_SHOW_ONLY_CHANGELOG, true)
                    putExtra(InfoDialogActivity.EXTRA_SHOW_PROMOTION, true)
                }
                startActivity(intent)
                // 延迟更新版本号，确保弹窗显示完成
                Handler(mainLooper).postDelayed({
                    prefs.edit().putInt("last_version_code", currentVersionCode).apply()
                }, 500)
                return
            }
        }

        // 更新最后版本号（仅在非更新弹窗情况下）
        prefs.edit().putInt("last_version_code", currentVersionCode).apply()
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
    }

    override fun onDestroy() {
        super.onDestroy()
        latestInstance = null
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
                R.id.nav_home -> viewPager.setCurrentItem(0, true)
                R.id.nav_search -> viewPager.setCurrentItem(1, true)
                R.id.nav_library -> viewPager.setCurrentItem(2, true)
            }
            true
        }
    }

    private fun updateNavSelection(position: Int) {
        // V21: NavigationRailView selection
        navigationRail?.selectedItemId = when (position) {
            0 -> R.id.nav_home
            1 -> R.id.nav_search
            else -> R.id.nav_library
        }
        bottomNav?.selectedItemId = when (position) {
            0 -> R.id.nav_home
            1 -> R.id.nav_search
            else -> R.id.nav_library
        }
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
        viewPager.isUserInputEnabled = true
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
                    1 -> R.id.nav_search
                    2 -> R.id.nav_library
                    else -> R.id.nav_home
                }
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
            // TODO: nav_sound_trail 暂隐藏，重新设计后开放
            val position = when (item.itemId) {
                R.id.nav_home -> 0
                R.id.nav_search -> 1
                R.id.nav_library -> 2
                else -> 0
            }
            viewPager.setCurrentItem(position, true)
            true
        }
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
            // V22: 共享元素过渡 — mini 封面 → player 背景
            val options = android.app.ActivityOptions.makeSceneTransitionAnimation(
                this, miniCoverContainer!!, "coverTransition"
            )
            startActivity(intent, options.toBundle())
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
            val options = android.app.ActivityOptions.makeSceneTransitionAnimation(
                this, miniCoverContainer!!, "coverTransition"
            )
            startActivity(intent, options.toBundle())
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

    private fun checkPermissions() {
        // Step 1: Check and request storage permission first
        checkStoragePermission()
        // Step 2: Request RECORD_AUDIO for Visualizer (频谱分析)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), 1002)
            }
        }
    }

    private fun checkStoragePermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // Android 11+: Use MANAGE_EXTERNAL_STORAGE
            if (Environment.isExternalStorageManager()) {
                onStoragePermissionGranted()
            } else {
                // Show rationale dialog before opening settings
                AlertDialog.Builder(this)
                    .setTitle("需要存储权限")
                    .setMessage("MelodyFlow 需要访问存储权限来扫描本地音乐文件和管理备份。请在设置中授予\"所有文件访问\"权限。")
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
                        .setMessage("MelodyFlow 需要存储权限来扫描本地音乐文件和管理备份。")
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
     * Check if there is a backup file and the database is empty.
     * If so, show a dialog asking if the user wants to restore from backup.
     */
    private fun checkBackupAndRestore() {
        lifecycleScope.launch {
            try {
                val backupManager = BackupManager.getInstance(this@MainActivity)
                val hasBackup = withContext(Dispatchers.IO) { backupManager.hasBackupFile() }
                if (!hasBackup) return@launch

                val isDbEmpty = withContext(Dispatchers.IO) { backupManager.isDatabaseEmpty() }
                if (!isDbEmpty) return@launch

                // Both conditions met: backup exists and database is empty
                val backupFile = withContext(Dispatchers.IO) { backupManager.getLatestBackupFile() }
                    ?: return@launch

                val preview = withContext(Dispatchers.IO) { backupManager.previewBackup(backupFile) }
                    ?: return@launch

                // Build preview info text
                val dateFormat = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.getDefault())
                val dateStr = dateFormat.format(java.util.Date(preview.exportDate))
                val infoBuilder = StringBuilder()
                infoBuilder.appendLine("备份时间: $dateStr")
                if (preview.favoriteCount > 0) infoBuilder.appendLine("收藏: ${preview.favoriteCount} 首")
                if (preview.historyCount > 0) infoBuilder.appendLine("历史: ${preview.historyCount} 条")
                if (preview.calendarEventCount > 0) infoBuilder.appendLine("日历事件: ${preview.calendarEventCount} 个")
                if (preview.diaryCount > 0) infoBuilder.appendLine("日记: ${preview.diaryCount} 篇")

                // Show restore dialog with custom view
                val dialogView = layoutInflater.inflate(R.layout.dialog_backup_restore, null)
                val tvBackupInfo = dialogView.findViewById<TextView>(R.id.tvBackupInfo)
                val progressBar = dialogView.findViewById<android.widget.ProgressBar>(R.id.progressBar)
                val tvStatus = dialogView.findViewById<TextView>(R.id.tvStatus)

                tvBackupInfo?.text = infoBuilder.toString().trim()
                progressBar?.visibility = View.GONE
                tvStatus?.visibility = View.GONE

                val dialog = AlertDialog.Builder(this@MainActivity)
                    .setTitle("检测到备份数据")
                    .setView(dialogView)
                    .setPositiveButton("恢复", null)
                    .setNegativeButton("跳过", null)
                    .setCancelable(false)
                    .create()

                // Override positive button click to prevent auto-dismiss
                dialog.setOnShowListener {
                    val positiveButton = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                    positiveButton.setOnClickListener {
                        // Disable buttons during restore
                        positiveButton.isEnabled = false
                        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).isEnabled = false

                        // Show progress
                        progressBar?.visibility = View.VISIBLE
                        tvStatus?.visibility = View.VISIBLE
                        tvStatus?.text = "正在恢复数据..."

                        lifecycleScope.launch {
                            val success = withContext(Dispatchers.IO) {
                                backupManager.importBackup(
                                    backupFile,
                                    BackupManager.ImportOptions()
                                )
                            }
                            if (success) {
                                android.widget.Toast.makeText(
                                    this@MainActivity,
                                    "数据恢复成功",
                                    android.widget.Toast.LENGTH_SHORT
                                ).show()
                            } else {
                                android.widget.Toast.makeText(
                                    this@MainActivity,
                                    "数据恢复失败",
                                    android.widget.Toast.LENGTH_SHORT
                                ).show()
                            }
                            dialog.dismiss()
                        }
                    }
                }

                dialog.show()
            } catch (e: Exception) {
                android.util.Log.e("MainActivity", "Backup check failed", e)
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
        tvMiniTitle.text = "MelodyFlow"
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
