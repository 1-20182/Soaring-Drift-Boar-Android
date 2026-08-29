package com.melodyflow.app.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.res.Configuration
import android.graphics.Outline
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import java.io.File
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import androidx.activity.viewModels
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.LinearSmoothScroller
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide


import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.melodyflow.app.MelodyFlowApp
import com.melodyflow.app.R
import com.melodyflow.app.adapter.LyricAdapter
import com.melodyflow.app.data.DownloadProgressBus
import com.melodyflow.app.model.LyricLine
import com.melodyflow.app.model.Song
import com.melodyflow.app.service.ListeningLogger
import com.melodyflow.app.service.MusicService
import com.melodyflow.app.util.BackgroundManager
import com.melodyflow.app.util.EasterEggManager
import com.melodyflow.app.util.Logger
import com.melodyflow.app.util.LyricParser
import com.melodyflow.app.util.LyricsCache
import com.melodyflow.app.util.LyricStyleManager
import com.melodyflow.app.viewmodel.PlayerViewModel
import com.melodyflow.app.ui.anim.LgaTransitionController
import com.melodyflow.app.ui.view.lga.LgaMotion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class PlayerActivity : AppCompatActivity() {

    private lateinit var btnClose: ImageButton
    private lateinit var btnFavorite: ImageButton
    // CQ-2 回归修复: btnComments 改 nullable——横屏 layout-land/activity_player.xml 无该 ID，findViewById 返回 null，
    // 原 lateinit+直接赋值在横屏旋转时 NPE 崩溃，与下方 btnLyrics 同一套处理方式。
    private var btnComments: ImageButton? = null
    // V19: btnLyrics 改 nullable——竖屏布局移除了该按钮（入口由滑动手势承担），横屏仍保留
    private var btnLyrics: ImageButton? = null
    private var btnMore: ImageButton? = null

    // FEAT：播放页实时频谱矮条（进度条上方，品牌紫，随播放律动；无会话时静默平线）
    private var playerSpectrum: com.melodyflow.app.ui.view.lga.AuraBarsView? = null
    private var spectrumPollJob: kotlinx.coroutines.Job? = null
    // 视频背景自定义：系统文件选择器持久化 URI
    private val videoBgPicker =
        registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
            uri ?: return@registerForActivityResult
            runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            com.melodyflow.app.data.VideoBgPrefs.setCustom(this, uri)
            applyCustomBackground(uri)
            Toast.makeText(this, "已设置自定义视频背景", Toast.LENGTH_SHORT).show()
        }
    // ponytail: 持有"更多"对话框引用，onPause 时 dismiss，防止切到 ListenTogetherActivity 后对话框浮在上层误触
    private var moreDialog: com.google.android.material.bottomsheet.BottomSheetDialog? = null
    private lateinit var btnPlayMode: ImageButton
    private lateinit var btnPrevious: ImageButton
    private lateinit var btnPlayPause: com.google.android.material.floatingactionbutton.FloatingActionButton
    private lateinit var btnNext: ImageButton
    private lateinit var btnPlaylist: ImageButton
    private lateinit var tvTitle: TextView
    private lateinit var tvArtist: TextView
    // V21: 底栏控制区（封面+歌名+歌手+时间）
    private var ivControlCover: ImageView? = null
    private var tvControlTitle: TextView? = null
    private var tvControlArtist: TextView? = null
    private var tvControlTime: TextView? = null
    // V22: 封面 crossfade — 双层 ImageView
    private var ivControlCoverPrev: ImageView? = null
    private var ivAlbumBgPrev: ImageView? = null
    private var isCoverCrossfading = false
    // V1 动态背景容器（运行时塞入 GalaxySurfaceView[Canvas] 或 CosmicBackgroundView[GL]，统一 PlayerBackground 接口）
    private var backgroundView: com.melodyflow.app.ui.view.PlayerBackground? = null
    private var galaxyContainer: android.widget.FrameLayout? = null
    // V3 当前行歌词舞台
    private var lyricStageView: com.melodyflow.app.ui.view.LyricStageView? = null
    // ponytail: 黑胶唱片 View — Canvas 圆形封面 + 40s 旋转，替代 GL 双星球封面盘
    private var vinylDiscView: com.melodyflow.app.ui.view.VinylDiscView? = null
    // ponytail: Phase7-2 hero-cover 大封面（design-glass §6：248×248 圆角30，双图层交叉淡入）。取代黑胶盘接管封面展示。
    private var heroCover: android.widget.ImageView? = null
    private var heroCoverPrev: android.widget.ImageView? = null
    // V19: 粒子进度条（替代竖屏频谱，更直观）
    private var particleProgressView: com.melodyflow.app.ui.view.ParticleProgressView? = null
    // V21: 叠加透明 SeekBar（可拖动）
    private var seekBarProgress: android.widget.SeekBar? = null
    private var isSeeking = false
    // V14: cover-flow 队列 overlay + 旋转转场目标
    private var rootLayout: View? = null
    private var coverQueueOverlay: com.melodyflow.app.ui.view.CoverQueueOverlay? = null
    // V19: 均衡器改为悬浮 overlay（与播放队列一致），不再跳独立 Activity
    private var equalizerOverlay: com.melodyflow.app.ui.view.EqualizerOverlay? = null
    private var queueObserverJob: kotlinx.coroutines.Job? = null
    // Background blur
    private var bgBlurImage: ImageView? = null
    // ponytail: Glide CustomTarget 跟踪 — 切歌时必须 clear 旧 Target，否则 onResourceReady 不触发新 Target
    private var bgBlurTarget: com.bumptech.glide.request.target.CustomTarget<android.graphics.drawable.Drawable>? = null
    private var galaxyCoverTarget: com.bumptech.glide.request.target.CustomTarget<android.graphics.drawable.Drawable>? = null
    // V13: bgGradientMask 移除（用 bg_player_scrim 替代）
    // Lyrics preview (landscape mode)
    private var rvLyricsPreview: RecyclerView? = null
    private var tvNoLyricsPreview: TextView? = null
    // Lyrics overlay (fullscreen)
    private lateinit var lyricsFocusOverlay: View
    private lateinit var btnCloseLyrics: ImageButton
    private lateinit var rvLyricsFocus: RecyclerView
    private lateinit var tvNoLyricsFocus: TextView
    private var btnLyricFont: TextView? = null
    // V9: 沉浸式玻璃歌词 header（仅竖屏布局存在，横屏 findViewById 返回 null）
    private var lyricsBgBlur: ImageView? = null
    private var lyricsMiniCover: ImageView? = null
    private var lyricsMiniTitle: TextView? = null
    private var lyricsMiniArtist: TextView? = null

    private val handler = Handler(Looper.getMainLooper())

    private val viewModel: PlayerViewModel by viewModels()


    internal var musicService: MusicService? = null
    private var serviceBound = false
    private var currentSong: Song? = null
    private var pendingPlaylist: List<Song>? = null
    private var clickIndexExtra: Int = -1
    private var radioSourceExtra: String? = null

    private var retainedSong: Song? = null
    private var retainedIsPlaying = false

    private lateinit var gestureDetector: android.view.GestureDetector

    // Swipe gesture debounce
    private var lastSwipeTime = 0L
    private val swipeCooldownMs = 300L
    private var isLyricsTransitioning = false

    private var isLyricsFocusMode = false
    private var lyricsList = listOf<LyricLine>()
    private var currentLyricIndex = -1
    // ponytail: F2 — 本曲歌词时间轴偏移（毫秒），由设置页按 songId 微调后实时下发
    private var currentLyricOffsetMs: Long = 0L
    // ponytail: F2 — 记录最近一次播放进度，供偏移广播到达后即时重算当前行
    private var lastLyricPosition: Int = 0
    private lateinit var lyricsFocusAdapter: LyricAdapter
    private lateinit var lyricsPreviewAdapter: LyricsFocusAdapter

    // ponytail: F2 — 接收设置页歌词偏移变更广播，实时重算当前行（含焦点/预览/舞台三处）
    private val lyricOffsetReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: android.content.Context?, intent: android.content.Intent?) {
            val offset = intent?.getLongExtra(com.melodyflow.app.util.LyricOffsetManager.EXTRA_OFFSET_MS, 0L) ?: 0L
            currentLyricOffsetMs = offset
            updateLyricsFocusPosition(lastLyricPosition)
        }
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            // ponytail: 异步回调时 Activity 可能已销毁
            if (isFinishing || isDestroyed) return
            musicService = (binder as? MusicService.LocalBinder)?.getService()
            serviceBound = true
            observeMusicServiceStateFlow()
            initPlayer()
            startSpectrumSessionPoll()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            stateFlowObserverJob?.cancel()
            musicService = null
            serviceBound = false
        }
    }

    // StateFlow observation job references
    private var stateFlowObserverJob: kotlinx.coroutines.Job? = null

    /** 频谱条会话轮询：切歌会换 audioSession，2s 周期对齐 */
    private fun startSpectrumSessionPoll() {
        spectrumPollJob?.cancel()
        spectrumPollJob = lifecycleScope.launch {
            var lastId = 0
            while (!isFinishing && !isDestroyed) {
                val id = musicService?.getAudioSessionId() ?: 0
                // 仅 attach 成功才记 lastId——Visualizer 偶发 transient 失败（wrong state）时
                // 下轮轮询对同会话重试，避免频谱条永久失联
                if (id != 0 && id != lastId && playerSpectrum?.attachSession(id) == true) {
                    lastId = id
                }
                delay(2000)
            }
        }
    }

    private fun observeMusicServiceStateFlow() {
        stateFlowObserverJob?.cancel()
        stateFlowObserverJob = lifecycleScope.launch {
            lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
                launch {
                    musicService?.currentSongFlow?.collect { song ->
                        if (isFinishing || isDestroyed) return@collect
                        Logger.d("PlayerActivity", "onSongChanged: song=${song?.name}")
                        song?.let {
                            currentSong = it
                            retainedSong = it
                            // 鸣潮歌曲切换视频背景 / 非鸣潮歌曲切回动态背景
                            switchBackgroundForSong(it)
                            viewModel.updateCurrentSong(it)
                            updateCoverView(it)
                            loadLyrics(it)
                            // V19: 环形进度 + 粒子进度条归零
                            backgroundView?.setProgress(0f)
                            particleProgressView?.setProgress(0f)
                            tvControlTime?.text = "00:00"
                            // Reset lyrics position
                            lyricsFocusAdapter.setCurrentIndex(-1)
                            lyricsPreviewAdapter.setCurrentIndex(-1)
                            rvLyricsFocus.scrollToPosition(0)
                        }
                    }
                }
                launch {
                    musicService?.isPlayingFlow?.collect { isPlaying ->
                        if (isFinishing || isDestroyed) return@collect
                        retainedIsPlaying = isPlaying
                        viewModel.updatePlayState(isPlaying)
                        updatePlayButtonState(isPlaying)
                        // V1: 动态背景播放态加成（速度 +0.010，亮度 +0.035）
                        backgroundView?.setPlaying(isPlaying)
                        // ponytail: 黑胶唱片跟随播放/暂停旋转
                        vinylDiscView?.setPlaying(isPlaying)
                        // V19: 粒子进度条圆点呼吸动画
                        particleProgressView?.setPlaying(isPlaying)
                    }
                }
                launch {
                    musicService?.errorMessageFlow?.collect { message ->
                        if (isFinishing || isDestroyed) return@collect
                        if (!message.isNullOrEmpty()) {
                            Toast.makeText(this@PlayerActivity, message, Toast.LENGTH_SHORT).show()
                        }
                    }
                }
                launch {
                    // ponytail: 听歌落库已移至 MusicService.notifySongCompleted()，
                    // 在 isPlayerPrepared=false 前快照歌曲+duration，避免时序竞态+后台丢失。
                    // 此 collector 仅保留用于未来扩展，当前无操作。
                    musicService?.songCompletedFlow?.collect { }
                }
                launch {
                    // ponytail: 杜比/空间音频可视化联动——收集开关状态驱动粒子进度条扩散环
                    musicService?.spatialAudioEnabledFlow?.collect { enabled ->
                        if (isFinishing || isDestroyed) return@collect
                        particleProgressView?.setSpatialMode(enabled)
                    }
                }
            }
        }
    }

    // A1: 播放页入口圆形扩散 + 水波纹转场是否需播放（仅首次进入；旋转由 configChanges 接住不重建 → 不重播）
    private var shouldPlayEnterReveal = true
    // V3.6: 当前视觉预设
    private var currentPreset: com.melodyflow.app.ui.view.VisualPreset = com.melodyflow.app.ui.view.VisualPreset.PRESETS[0]

    private val updateProgressRunnable = object : Runnable {
        override fun run() {
            // ponytail: Activity 销毁后停止 handler 循环，避免访问已销毁 UI
            if (isFinishing || isDestroyed) {
                handler.removeCallbacks(this)
                return
            }
            musicService?.let { service ->
                try {
                    val position = service.getCurrentPosition()
                    val duration = service.getDuration()

                    // V19: 环形进度（galaxy 内）+ 线性粒子进度条 + 时间行
                    if (duration > 0) {
                        val ratio = position.toFloat() / duration.toFloat()
                        backgroundView?.setProgress(ratio)
                        particleProgressView?.setProgress(ratio)
                        tvControlTime?.text = "${formatTime(position.toLong())} / ${formatTime(duration.toLong())}"
                        viewModel.updateProgress(position.toLong(), duration.toLong())
                        updateLyricsFocusPosition(position)
                        // V21: 同步 SeekBar（拖动时不覆盖用户操作）
                        if (!isSeeking) {
                            seekBarProgress?.max = duration
                            seekBarProgress?.progress = position
                        }
                    }

                    updatePlayButtonState(service.isPlaying())
                } catch (e: Exception) {
                    // Player not ready yet, skip this update
                    Logger.d("PlayerActivity", "Progress update skipped: player not ready")
                }
            }
            handler.postDelayed(this, 200)
        }
    }

    /** ponytail: V19 时间行格式化 — mm:ss，<1h 单行；升级路径：>1h 显示 h:mm:ss */
    private fun formatTime(ms: Long): String {
        val totalSec = (ms / 1000).coerceAtLeast(0L)
        val m = totalSec / 60
        val s = totalSec % 60
        return if (m >= 60) {
            val h = m / 60
            "%d:%02d:%02d".format(h, m % 60, s)
        } else {
            "%02d:%02d".format(m, s)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // ponytail: 不再强制深色模式，跟随全局浅色模式
        super.onCreate(savedInstanceState)
        // A1: 禁用框架默认窗口转场，改由 LGA 圆形扩散 + 水波纹独占进出场（避免双层动画、保证优雅）
        window.enterTransition = null
        window.returnTransition = null
        window.exitTransition = null
        window.reenterTransition = null
        // 入口转场仅首次进入播放（旋转由 configChanges 接住不重建 → 不重播）
        shouldPlayEnterReveal = (savedInstanceState == null)
        // ponytail: F2 — 注册歌词偏移变更广播（设置页微调时实时下发），在 onDestroy 注销
        try {
            androidx.core.content.ContextCompat.registerReceiver(
                this,
                lyricOffsetReceiver,
                android.content.IntentFilter(com.melodyflow.app.util.LyricOffsetManager.ACTION_LYRIC_OFFSET_CHANGED),
                androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED
            )
        } catch (_: Exception) { }
        // ponytail: 透明系统栏沉浸式。天花板：未做 edge-to-edge 真实内容延伸到状态栏下，靠 fitsSystemWindows 兜底。
        // 升级路径：WindowCompat.setDecorFitsSystemWindows(false) + ViewCompat.setOnApplyWindowInsetsListener。
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        window.navigationBarColor = android.graphics.Color.TRANSPARENT
        try {
            setupPlayerUI()

            currentSong = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra("song", Song::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra("song") as? Song
            }
            clickIndexExtra = intent.getIntExtra("clickIndex", -1)
            radioSourceExtra = intent.getStringExtra("radioSource")

            if (currentSong != null) {
                retainedSong = currentSong
                updateCoverView(currentSong!!)
                loadLyrics(currentSong!!)
            }

            if (clickIndexExtra >= 0) {
                pendingPlaylist = (application as MelodyFlowApp).repository.getPendingPlaylist()
            }

            val serviceIntent = Intent(this, MusicService::class.java)
            bindService(serviceIntent, serviceConnection, Context.BIND_AUTO_CREATE)
            startService(serviceIntent)
        } catch (e: Exception) {
            Logger.e("PlayerActivity", "player init failed", e)
            Toast.makeText(this, "播放器初始化失败: ${e.message}", Toast.LENGTH_LONG).show()
            finish()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // 保留入口来源圆心：新 intent 若未带转场圆心，沿用旧值，
        // 保证退出动画收缩回「被点封面」（最近播放等入口），而非漂移到别处
        if (!intent.hasExtra(LgaTransitionController.KEY_REVEAL_CX)) {
            val oldCx = this.intent.getIntExtra(LgaTransitionController.KEY_REVEAL_CX, -1)
            val oldCy = this.intent.getIntExtra(LgaTransitionController.KEY_REVEAL_CY, -1)
            if (oldCx >= 0 && oldCy >= 0) {
                intent.putExtra(LgaTransitionController.KEY_REVEAL_CX, oldCx)
                intent.putExtra(LgaTransitionController.KEY_REVEAL_CY, oldCy)
            }
        }
        setIntent(intent)
        val song = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra("song", Song::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra("song") as? Song
        }
        val clickIndex = intent.getIntExtra("clickIndex", -1)
        radioSourceExtra = intent.getStringExtra("radioSource")
        if (song != null) {
            currentSong = song
            retainedSong = song
            updateCoverView(song)
            loadLyrics(song)
        }
        if (clickIndex >= 0) {
            pendingPlaylist = (application as MelodyFlowApp).repository.getPendingPlaylist()
        }
        clickIndexExtra = clickIndex
        // ponytail: 已绑 Service 时直接切换，不等 onServiceConnected
        musicService?.let { service ->
            if (pendingPlaylist != null && clickIndex >= 0) {
                service.setPlaylist(pendingPlaylist!!, clickIndex, radioSourceExtra)
                service.playCurrent()
            } else if (song != null) {
                // ponytail: 同一首歌不重新播放——只恢复播放状态，避免从头开始
                if (service.getCurrentSong()?.id != song.id) {
                    service.playSong(song)
                } else if (!service.isPlaying()) {
                    service.resume()
                }
            }
        }
    }

    @Deprecated("Deprecated in Java")
    // ponytail: 全接管返回——逐层收起 overlay/focus 后走自定义转场退出，非默认返回，故不调 super
    @android.annotation.SuppressLint("MissingSuperCall")
    override fun onBackPressed() {
        when {
            equalizerOverlay?.isShowing() == true -> equalizerOverlay?.hide()
            coverQueueOverlay?.isQueueShowing() == true -> hideCoverQueue()
            isLyricsFocusMode -> collapseLyricsFocus()
            else -> {
                playExitAndFinish()
            }
        }
    }

    /**
     * A1: 播放页退出转场——反向圆形收缩收拢回被点封面圆心（与入口同源 KEY_REVEAL_CX/CY）。
     * 转场开关关闭或减少动效时直接 finish，无动画。
     */
    private fun playExitAndFinish() {
        val root = rootLayout
        if (root == null || !LgaTransitionController.transitionAnimEnabled(this) || LgaMotion.reducedMotion(this)) {
            finish()
            return
        }
        LgaTransitionController.playExitReveal(this, root) { finish() }
    }

    private fun setupPlayerUI() {
        try {
            setContentView(R.layout.activity_player)

            BackgroundManager.applyToActivity(this)

            initViews()
            setupLyricsFocusAdapter()
            setupListeners()
            setupSwipeGestures()
            observeViewModel()
        } catch (e: Exception) {
            // ponytail: CQ-2——避免"一键吞异常"。onCreate 与旋转复用此方法，失败仍保留进度/状态恢复路径（外层继续跑），
            // 同时打全栈日志便于定位真正故障点（曾误导为"旋转专属"）。
            Logger.e("PlayerActivity", "setupPlayerUI failed (onCreate/rotation)", e)
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)

        // Update background for dark/light mode switch
        BackgroundManager.updateForDarkMode(this)

        // ponytail: 防御性清理——setContentView 会销毁旧 View 树，必须先停掉所有旧回调/动画
        handler.removeCallbacks(updateProgressRunnable)
        listOfNotNull(
            lyricStageView, particleProgressView,
            tvControlTime, ivControlCover, tvControlTitle, tvControlArtist
        ).forEach { it.animate().cancel() }
        listOf(tvTitle, tvArtist).forEach { it.animate().cancel() }

        // 保存当前歌词模式状态，切换布局后恢复
        val wasLyricsFocusMode = isLyricsFocusMode
        // ponytail: 不调用 collapseLyricsFocus()——旧 View 树即将被 setContentView 销毁
        isLyricsFocusMode = false
        isLyricsTransitioning = false
        // V14: 旋转队列 overlay 重建（setContentView 后 rootLayout 引用刷新）
        coverQueueOverlay?.detach()
        coverQueueOverlay = null
        // V19: 均衡器 overlay 同步释放（旋转后布局重建，旧 overlay 失效）
        equalizerOverlay?.detach()
        equalizerOverlay = null
        queueObserverJob?.cancel()

        // 重新加载对应方向的布局
        setupPlayerUI()

        // 恢复界面状态
        retainedSong?.let { song ->
            updateCoverView(song)
            // 优先使用已加载的歌词恢复界面，避免异步加载导致歌词模式恢复失败
            if (lyricsList.isNotEmpty()) {
                lyricsFocusAdapter.setLyrics(lyricsList)
                lyricsPreviewAdapter.setLyrics(lyricsList)
                tvNoLyricsPreview?.visibility = View.GONE
                rvLyricsPreview?.visibility = View.VISIBLE
            } else {
                loadLyrics(song)
            }
        }
        updatePlayButtonState(retainedIsPlaying)
        musicService?.let { service ->
            updatePlayModeIcon(service.getPlayMode())
        }
        // isFavorite is now observed through ViewModel state

        // 如果之前在歌词模式且歌词已加载，恢复歌词界面
        if (wasLyricsFocusMode && lyricsList.isNotEmpty()) {
            expandLyricsFocus()
        }

        // ponytail: CQ-2——configChanges 旋转不触发 onResume，进度循环在上方被 remove 后无人重启 → 时间冻结归零。
        // 这里随 song 状态显式重启，进度从 service 现时位置继续而非归零。
        handler.post(updateProgressRunnable)
    }

    override fun onDestroy() {
        // ponytail: F2 — 注销歌词偏移广播接收器
        try { unregisterReceiver(lyricOffsetReceiver) } catch (_: Exception) { }
        // ponytail: 所有自定义清理必须在 super.onDestroy() 之前完成。
        // 旧代码 super 在最前，View 树拆卸时 VideoBackgroundView.onSurfaceTextureDestroyed
        // → MediaPlayer.release() 在主线程同步阻塞（切歌后视频正在 prepareAsync 时尤为严重）→ ANR/卡死。
        // 现按「停回调→释放播放器→解绑服务→清 View 引用」顺序，最后才 super。
        handler.removeCallbacks(updateProgressRunnable)
        stateFlowObserverJob?.cancel()
        queueObserverJob?.cancel()
        // 显式释放视频背景 MediaPlayer，不依赖 super 触发的 View detach（时机不可控）。
        (backgroundView as? com.melodyflow.app.ui.view.VideoBackgroundView)?.releaseForDestroy()
        backgroundView = null
        galaxyContainer?.removeAllViews()
        galaxyContainer = null
        coverQueueOverlay?.detach()
        coverQueueOverlay = null
        equalizerOverlay?.detach()
        equalizerOverlay = null
        if (serviceBound) {
            spectrumPollJob?.cancel()
            playerSpectrum?.detachSession()
            try { unbindService(serviceConnection) } catch (_: Exception) { }
            serviceBound = false
        }
        bgBlurTarget?.let { Glide.with(applicationContext).clear(it) }
        galaxyCoverTarget?.let { Glide.with(applicationContext).clear(it) }
        super.onDestroy()
    }

    private fun observeViewModel() {
        lifecycleScope.launch {
            lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
                viewModel.state.collect { state ->
                    updateFavoriteIcon(state.isFavorite)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        (application as? com.melodyflow.app.MelodyFlowApp)?.onActivityResumed(this)
        (backgroundView as? com.melodyflow.app.ui.view.VideoBackgroundView)?.onActivityResume()
        BackgroundManager.applyIfPending(this)
        updateBackgroundOverlayVisibility()
        handler.post(updateProgressRunnable)

        // A1: 播放页入口圆形扩散 + 水波纹转场（从被点封面圆心破屏展开）
        if (shouldPlayEnterReveal) {
            shouldPlayEnterReveal = false
            rootLayout?.post {
                rootLayout?.let { LgaTransitionController.playEnterReveal(this, it) }
            }
        }
    }

    override fun onPause() {
        super.onPause()
        (application as? com.melodyflow.app.MelodyFlowApp)?.onActivityPaused(this)
        (backgroundView as? com.melodyflow.app.ui.view.VideoBackgroundView)?.onActivityPause()
        handler.removeCallbacks(updateProgressRunnable)
        // ponytail: 关闭"更多"对话框，防止切到其他 Activity（如一起听歌）后对话框浮在上层误触
        moreDialog?.dismiss()
        moreDialog = null
    }

    /**
     * Check whether the user has set a custom background image or gradient.
     */
    private fun hasCustomBackground(): Boolean {
        val prefs = getSharedPreferences("MelodyFlow", Context.MODE_PRIVATE)
        val bgFile = File(filesDir, "custom_background.jpg")
        val gradientStart = prefs.getInt("gradient_start", 0)
        val gradientEnd = prefs.getInt("gradient_end", 0)
        return bgFile.exists() || (gradientStart != 0 && gradientEnd != 0)
    }

    /**
     * Show/hide the landscape cover-blur and gradient mask so that a user-set
     * custom background is not hidden behind them.
     */
    private fun updateBackgroundOverlayVisibility() {
        val custom = hasCustomBackground()
        bgBlurImage?.visibility = if (custom) View.GONE else View.VISIBLE
    }

    private fun initViews() {
        btnClose = findViewById(R.id.btnClose)
        btnFavorite = findViewById(R.id.btnFavorite)
        btnComments = findViewById(R.id.btnComments)
        // V19: btnLyrics nullable——竖屏布局已无此 ID，findViewById 返回 null
        btnLyrics = findViewById(R.id.btnLyrics)
        btnMore = findViewById(R.id.btnMore)
        findViewById<com.melodyflow.app.ui.view.lga.AuraBarsView?>(R.id.playerSpectrum)?.let { spec ->
            playerSpectrum = spec
            // 品牌紫主色；条带上限即 26dp 视图高（areaHeightFraction=1f），左右不再内缩（布局已收边）
            spec.configure(0xFF7050C0.toInt(), 1f, 0f, 80, 215)
            spec.startRendering()
        }
        btnPlayMode = findViewById(R.id.btnPlayMode)
        btnPrevious = findViewById(R.id.btnPrevious)
        btnPlayPause = findViewById(R.id.btnPlayPause)
        btnNext = findViewById(R.id.btnNext)
        btnPlaylist = findViewById(R.id.btnPlaylist)

        tvTitle = findViewById(R.id.tvTitle)
        tvArtist = findViewById(R.id.tvArtist)
        tvArtist.setOnClickListener {
            val artist = tvArtist.text?.toString()?.trim()
            if (!artist.isNullOrEmpty()) {
                // V22: 跳转歌手详情页（SongListActivity artist 模式）
                val intent = Intent(this, SongListActivity::class.java).apply {
                    putExtra("load_mode", "artist")
                    putExtra("artist_query", artist)
                }
                startActivity(intent)
            }
        }
        // V21: 底栏控制区（竖横屏都有）
        ivControlCover = findViewById(R.id.ivControlCover)
        // V22: crossfade prev layer
        ivControlCoverPrev = findViewById(R.id.ivControlCoverPrev)
        ivAlbumBgPrev = findViewById(R.id.ivAlbumBgPrev)
        tvControlTitle = findViewById(R.id.tvControlTitle)
        tvControlArtist = findViewById(R.id.tvControlArtist)
        tvControlTime = findViewById(R.id.tvControlTime)
        // V1: 银河粒子壁纸（竖横屏都有）
        galaxyContainer = findViewById(R.id.galaxyView)
        setupBackground()
        // V19: 粒子进度条（竖屏布局）
        particleProgressView = findViewById(R.id.particleProgressView)
        // V21: 叠加透明 SeekBar（可拖动）
        seekBarProgress = findViewById(R.id.seekBarProgress)
        // V14: 旋转转场目标
        rootLayout = findViewById(R.id.rootLayout)
        // 封面模糊背景（ivAlbumBg 在 galaxyView 之下，scale(1.4) 覆盖边缘）
        bgBlurImage = findViewById(R.id.ivAlbumBg)
        updateBackgroundOverlayVisibility()

        // Lyrics preview（landscape 走 rvLyricsPreview/tvNoLyricsPreview；V13 起仅保留字段 null 安全跳过）
        // V3: 当前行歌词舞台
        lyricStageView = findViewById(R.id.lyricStageView)
        // V3.9: 应用已保存的歌词字体样式
        lyricStageView?.setLyricTypeface(LyricStyleManager.getActiveTypeface())
        lyricStageView?.setLyricScale(LyricStyleManager.getScale())
        // ponytail: 黑胶唱片 — 绑定并接入双击唤起播放队列
        vinylDiscView = findViewById(R.id.vinylDiscView)
        // ponytail: Phase7-2 黑胶改 hero-cover 大封面。字段/引用保留（避免大面积重构），运行时隐藏黑胶盘，hero 接管封面展示。
        heroCover = findViewById(R.id.heroCover)
        heroCoverPrev = findViewById(R.id.heroCoverPrev)
        setupHeroCoverOutline()
        vinylDiscView?.visibility = View.GONE

        // Lyrics overlay views (fullscreen)
        lyricsFocusOverlay = findViewById(R.id.lyricsFocusOverlay)
        btnCloseLyrics = findViewById(R.id.btnCloseLyrics)
        rvLyricsFocus = findViewById(R.id.rvLyricsFocus)
        tvNoLyricsFocus = findViewById(R.id.tvNoLyricsFocus)
        // V9: 沉浸式玻璃歌词 header（横屏布局无此 ID，返回 null 安全跳过）
        lyricsBgBlur = findViewById(R.id.lyricsBgBlur)
        lyricsMiniCover = findViewById(R.id.lyricsMiniCover)
        lyricsMiniTitle = findViewById(R.id.lyricsMiniTitle)
        lyricsMiniArtist = findViewById(R.id.lyricsMiniArtist)
        btnLyricFont = findViewById(R.id.btnLyricFont)

        // V13: 双击银河空白处唤起悬浮播放队列
        val doubleTapListener = View.OnClickListener {
            val now = System.currentTimeMillis()
            if (now - lastCoverClickTime < DOUBLE_CLICK_INTERVAL_MS) {
                showCoverQueue()
                lastCoverClickTime = 0L
            } else {
                lastCoverClickTime = now
            }
        }
        galaxyContainer?.setOnClickListener(doubleTapListener)
        // ponytail: 黑胶唱片同样支持双击唤起播放队列
        vinylDiscView?.setOnClickListener(doubleTapListener)
        // ponytail: Phase7-2 hero-cover 大封面同样双击唤起播放队列（黑胶 GONE 后保留此交互）
        heroCover?.setOnClickListener(doubleTapListener)

        // ponytail: 旋转重建后重置 3D 歌词舞台残留属性
        lyricStageView?.let {
            it.rotationX = 0f
            it.rotationY = 0f
            it.scaleX = 1f
            it.scaleY = 1f
            it.alpha = 1f
            it.translationX = 0f
        }
    }

    private var lastCoverClickTime = 0L

    private fun showCoverQueue() {
        val service = musicService
        if (service == null) {
            Toast.makeText(this, "服务未就绪", Toast.LENGTH_SHORT).show()
            return
        }
        val root = rootLayout ?: return
        val overlay = coverQueueOverlay ?: com.melodyflow.app.ui.view.CoverQueueOverlay(this).also {
            coverQueueOverlay = it
            // V22: overlay 自身 dismiss 时（点击空白区域）也要恢复 UI 状态
            it.onDismiss = { hideCoverQueue() }
        }
        val contentView = findViewById<ViewGroup>(android.R.id.content)
        overlay.attach(contentView)
        overlay.submit(service.playlistFlow.value, service.currentSongFlow.value?.id)
        overlay.show(root) { idx -> service.playAt(idx) }
        // V15: 内容元素折叠让位 — rotationY + scale + translationX + alpha（"旋转动画"感，galaxy/按钮不动）
        foldContent(true)
        // 持续观察队列/当前歌变化 → 高亮迁移（修旧 FloatingQueueDialog playAt 不刷新隐患）
        queueObserverJob?.cancel()
        queueObserverJob = lifecycleScope.launch {
            kotlinx.coroutines.flow.combine(
                service.playlistFlow, service.currentSongFlow
            ) { songs, cur -> songs to cur?.id }
                .collect { (songs, id) -> coverQueueOverlay?.submit(songs, id) }
        }
    }

    private fun hideCoverQueue() {
        queueObserverJob?.cancel()
        if (coverQueueOverlay?.isQueueShowing() == true) {
            coverQueueOverlay?.hide()
        }
        // V15: 内容元素展开恢复 — 反向 rotationY/scale/translationX/alpha
        foldContent(false)
        // V19: 修复切歌后退出队列歌词不显示 — loadLyrics 设 visibility=GONE，
        // 退出队列后需重新评估可见性（等动画结束后再刷新，避免被动画覆盖）
        handler.postDelayed({
            musicService?.let { service ->
                try {
                    updateLyricsFocusPosition(service.getCurrentPosition())
                } catch (_: Exception) {}
            }
        }, 320L)
    }

    /** V15: 内容元素折叠/展开 — rotationY 向左折叠 + 缩放 + 左移 + 淡出（galaxy 粒子与底部按钮不受影响） */
    private var isContentFolded = false // V22: 防止重复 fold/unfold

    private fun foldContent(fold: Boolean) {
        if (isContentFolded == fold) return // V22: 幂等保护
        isContentFolded = fold
        val duration = if (fold) 450L else 300L
        val rot = if (fold) -25f else 0f
        val alpha = if (fold) 0f else 1f
        val scale = if (fold) 0.8f else 1f
        val tx = if (fold) -40f * resources.displayMetrics.density else 0f
        // tvTitle/tvArtist 是 lateinit，调用此方法时已确保初始化（onCreate → initViews 先于任何用户交互）
        val views: List<View> = listOfNotNull(
            lyricStageView,
            vinylDiscView,
            particleProgressView,
            tvControlTime,
            ivControlCover,
            tvControlTitle,
            tvControlArtist
        ) + listOf(tvTitle, tvArtist)
        views.forEach { v ->
            v.animate().cancel()
            v.animate()
                .rotationY(rot).alpha(alpha).scaleX(scale).scaleY(scale).translationX(tx)
                .setDuration(duration)
                .withEndAction {
                    // ponytail: 展开完成后强制归位（防止 cancel 残留中间值）
                    if (!fold) {
                        v.alpha = 1f
                        v.rotationY = 0f
                        v.scaleX = 1f
                        v.scaleY = 1f
                        v.translationX = 0f
                    }
                }
                .start()
        }
    }

    private fun togglePlayPause() {
        val intent = Intent(this, MusicService::class.java).apply {
            action = MusicService.ACTION_PLAY_PAUSE
        }
        startService(intent)
    }

    /** ponytail: hero-cover 圆形封面（用户要求圆形非方形；outline.setOval 把 248×248 裁成标准圆形）。 */
    private fun setupHeroCoverOutline() {
        listOf(heroCover, heroCoverPrev).forEach { iv ->
            iv?.outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setOval(0, 0, view.width, view.height)
                }
            }
        }
    }

    private fun updateCoverView(song: Song) {
        // ponytail: 防止 Activity 销毁后 Glide 加载崩溃
        if (isDestroyed) return
        tvTitle.text = song.name
        tvArtist.text = song.artist
        // V21: 同步底栏封面/歌名/歌手
        tvControlTitle?.text = song.name
        tvControlArtist?.text = song.artist

        val coverUrl = song.getCoverUrl()

        Logger.d("PlayerActivity", "updateCoverView: song=${song.name}, pic=${song.pic}, coverUrl=$coverUrl")

        // Clear background blur
        bgBlurImage?.let {
            Glide.with(applicationContext).clear(it)
            it.setImageDrawable(null)
        }

        if (coverUrl.isBlank()) {
            Logger.w("PlayerActivity", "Cover URL is blank, using placeholder")
            // ponytail: 封面为空时也要清除旧封面，避免切歌后显示上一首封面
            backgroundView?.setCoverBitmapClear(null)
            vinylDiscView?.setCoverBitmap(null)
            heroCoverPrev?.visibility = View.GONE
            heroCover?.let {
                Glide.with(applicationContext).clear(it)
                it.setImageResource(R.drawable.ic_music_note)
                it.alpha = 1f
            }
            ivControlCover?.setImageResource(R.drawable.ic_music_note)
            return
        }

        try {
            // Load background blur only when no custom background is set
            if (!hasCustomBackground()) {
                bgBlurImage?.let { bgImage ->
                    bgBlurTarget?.let { Glide.with(applicationContext).clear(it) }
                    bgBlurTarget = object : com.bumptech.glide.request.target.CustomTarget<android.graphics.drawable.Drawable>() {
                        override fun onResourceReady(
                            resource: android.graphics.drawable.Drawable,
                            transition: com.bumptech.glide.request.transition.Transition<in android.graphics.drawable.Drawable>?
                        ) {
                            (resource as? android.graphics.drawable.BitmapDrawable)?.bitmap?.let { bmp ->
                                lifecycleScope.launch {
                                    val blurred = withContext(Dispatchers.IO) {
                                        com.melodyflow.app.util.BlurUtil.blurCover(bmp, sampleSize = 8, brightness = 0.22f, saturation = 1.6f)
                                    }
                                    bgImage.setImageBitmap(blurred)
                                    // V22: 背景 blur crossfade
                                    ivAlbumBgPrev?.let { prev ->
                                        bgBlurImage?.drawable?.let { oldDrawable ->
                                            prev.setImageDrawable(oldDrawable)
                                            prev.visibility = View.VISIBLE
                                            prev.alpha = 0.55f
                                        }
                                        bgImage.alpha = 0f
                                        bgImage.animate().alpha(0.55f).setDuration(600).setInterpolator(DecelerateInterpolator(2f)).start()
                                        prev.animate().alpha(0f).setDuration(600).setInterpolator(DecelerateInterpolator(2f)).withEndAction {
                                            prev.visibility = View.GONE
                                        }.start()
                                    }
                                }
                            }
                        }
                        override fun onLoadCleared(placeholder: android.graphics.drawable.Drawable?) {
                            bgImage.setImageDrawable(null)
                        }
                    }
                    Glide.with(applicationContext)
                        .load(coverUrl)
                        .centerCrop()
                        .into(bgBlurTarget!!)
                }
            }

            // V21: 底栏封面同步（V22: crossfade 淡入淡出）
            ivControlCoverPrev?.let { prev ->
                ivControlCover?.drawable?.let { oldDrawable ->
                    prev.setImageDrawable(oldDrawable)
                    prev.visibility = View.VISIBLE
                    prev.alpha = 1f
                }
            }
            ivControlCover?.let { iv ->
                iv.alpha = 0f
                Glide.with(applicationContext).clear(iv)
                Glide.with(applicationContext)
                    .load(coverUrl)
                    .signature(com.bumptech.glide.signature.ObjectKey(coverUrl))
                    .placeholder(R.drawable.ic_music_note)
                    .error(R.drawable.ic_music_note)
                    .centerCrop()
                    .into(iv)
                // V22: crossfade 新封面淡入
                iv.animate().alpha(1f).setDuration(400).setInterpolator(DecelerateInterpolator(2f)).start()
                ivControlCoverPrev?.animate()?.alpha(0f)?.setDuration(400)?.setInterpolator(DecelerateInterpolator(2f))?.withEndAction {
                    ivControlCoverPrev?.visibility = View.GONE
                }?.start()
            }

            // ponytail: Phase7-2 hero-cover 大封面 crossfade（design-glass 双图层 cl-a/cl-b 交叉淡入）
            heroCoverPrev?.let { prevHero ->
                heroCover?.drawable?.let { oldDrawable ->
                    prevHero.setImageDrawable(oldDrawable)
                    prevHero.visibility = View.VISIBLE
                    prevHero.alpha = 1f
                }
            }
            heroCover?.let { hc ->
                hc.alpha = 0f
                Glide.with(applicationContext).clear(hc)
                Glide.with(applicationContext)
                    .load(coverUrl)
                    .signature(com.bumptech.glide.signature.ObjectKey(coverUrl))
                    .error(R.drawable.ic_music_note)
                    .centerCrop()
                    .into(hc)
                hc.animate().alpha(1f).setDuration(400).setInterpolator(DecelerateInterpolator(2f)).start()
                heroCoverPrev?.animate()?.alpha(0f)?.setDuration(400)?.setInterpolator(DecelerateInterpolator(2f))?.withEndAction {
                    heroCoverPrev?.visibility = View.GONE
                }?.start()
            }

            // V15: 封面恢复 — 圆形清晰封面 + 进度环（歌词居中叠加在封面之上）
            backgroundView?.let { gv ->
                galaxyCoverTarget?.let { Glide.with(applicationContext).clear(it) }
                galaxyCoverTarget = object : com.bumptech.glide.request.target.CustomTarget<android.graphics.drawable.Drawable>() {
                    override fun onResourceReady(
                        resource: android.graphics.drawable.Drawable,
                        transition: com.bumptech.glide.request.transition.Transition<in android.graphics.drawable.Drawable>?
                    ) {
                        (resource as? android.graphics.drawable.BitmapDrawable)?.bitmap?.let { bmp ->
                            // ponytail: coverparallax 场景下封面给背景做视差，黑胶盘不接管避免重复
                            val isParallax = (gv is com.melodyflow.app.ui.view.gl.CosmicBackgroundView) &&
                                currentPreset.sceneId == "coverparallax"
                            if (isParallax) {
                                gv.setCoverBitmap(bmp)
                            } else {
                                vinylDiscView?.setCoverBitmap(bmp)
                                gv.setCoverBitmapClear(null)
                            }
                            lifecycleScope.launch {
                                val (primary, secondary) = com.melodyflow.app.util.CoverPalette.extract(bmp)
                                backgroundView?.setTint(primary, secondary)
                                vinylDiscView?.setTint(primary)
                                lyricStageView?.setGradient(primary, secondary)
                                applyTitleGradient(primary, secondary)
                                particleProgressView?.setGradient(primary, secondary)
                                // V3.6: 封面色彩渗透 — 背景/文字/按钮/状态栏全部跟随封面色
                                val scheme = com.melodyflow.app.util.CoverPalette.extractScheme(bmp)
                                com.melodyflow.app.ui.view.PlayerColorBinder.apply(
                                    findViewById(R.id.rootLayout), scheme
                                )
                                // V3.6: 歌词颜色同步封面色彩渗透
                                lyricsFocusAdapter.setColorScheme(scheme)
                                lyricsPreviewAdapter.setColorScheme(scheme)
                            }
                        }
                    }
                    override fun onLoadCleared(placeholder: android.graphics.drawable.Drawable?) {}
                }
                Glide.with(applicationContext)
                    .load(coverUrl)
                    .signature(com.bumptech.glide.signature.ObjectKey(coverUrl))
                    .centerCrop()
                    .into(galaxyCoverTarget!!)
            }
        } catch (e: Exception) {
            Logger.e("PlayerActivity", "Error loading cover: ${e.message}", e)
        }
    }

    // V13: 歌曲名渐变（primary→secondary 同步歌词）— brighten 提升暗色封面可读性 + 暗阴影兜底
    private fun applyTitleGradient(primary: Int, secondary: Int) {
        val bp = brighten(primary)
        val bs = brighten(secondary)
        tvTitle.setTextColor(android.graphics.Color.WHITE)
        tvTitle.setShadowLayer(6f, 0f, 2f, 0xCC000000.toInt())
        tvTitle.post {
            val w = tvTitle.width.toFloat().coerceAtLeast(1f)
            tvTitle.paint.shader = android.graphics.LinearGradient(
                0f, 0f, w, 0f, bp, bs, android.graphics.Shader.TileMode.CLAMP
            )
            tvTitle.invalidate()
        }
    }

    private fun brighten(argb: Int): Int {
        val hsv = FloatArray(3)
        android.graphics.Color.colorToHSV(argb, hsv)
        hsv[2] = hsv[2] * 0.55f + 0.45f
        hsv[1] = hsv[1] * 0.85f
        return android.graphics.Color.HSVToColor(argb ushr 24, hsv)
    }

    private fun setupLyricsFocusAdapter() {
        lyricsFocusAdapter = LyricAdapter()
        rvLyricsFocus.adapter = lyricsFocusAdapter
        rvLyricsFocus.layoutManager = LinearLayoutManager(this)

        lyricsPreviewAdapter = LyricsFocusAdapter()
        rvLyricsPreview?.adapter = lyricsPreviewAdapter
        rvLyricsPreview?.layoutManager = LinearLayoutManager(this)
    }

    private fun setupListeners() {
        btnClose.setOnClickListener {
            if (isLyricsFocusMode) {
                collapseLyricsFocus()
            } else {
                playExitAndFinish()
            }
        }

        btnFavorite.setOnClickListener {
            viewModel.toggleFavorite()
        }

        btnMore?.setOnClickListener {
            showMoreDialog()
        }

        btnComments?.setOnClickListener {
            openComments()
        }

        btnPlayPause.setOnClickListener {
            animatePlayButton(musicService?.isPlaying() != true)
            val intent = Intent(this, MusicService::class.java).apply {
                action = MusicService.ACTION_PLAY_PAUSE
            }
            startService(intent)
        }

        btnNext.setOnClickListener {
            animateControlButton(btnNext)
            val intent = Intent(this, MusicService::class.java).apply {
                action = MusicService.ACTION_NEXT
            }
            startService(intent)
        }

        btnPrevious.setOnClickListener {
            animateControlButton(btnPrevious)
            val intent = Intent(this, MusicService::class.java).apply {
                action = MusicService.ACTION_PREVIOUS
            }
            startService(intent)
        }

        btnPlayMode.setOnClickListener {
            musicService?.let { service ->
                val newMode = when (service.getPlayMode()) {
                    MusicService.PlayMode.SEQUENCE -> MusicService.PlayMode.RANDOM
                    MusicService.PlayMode.RANDOM -> MusicService.PlayMode.SINGLE
                    MusicService.PlayMode.SINGLE -> MusicService.PlayMode.LOOP
                    MusicService.PlayMode.LOOP -> MusicService.PlayMode.SEQUENCE
                }
                service.setPlayMode(newMode)
                viewModel.updatePlayMode(newMode)
                updatePlayModeIcon(newMode)
            }
        }

        btnPlaylist.setOnClickListener {
            if (coverQueueOverlay?.isQueueShowing() == true) {
                hideCoverQueue()
            } else {
                showCoverQueue()
            }
        }

        btnCloseLyrics.setOnClickListener {
            Logger.d("PlayerActivity", "btnCloseLyrics clicked")
            collapseLyricsFocus()
        }

        btnLyricFont?.setOnClickListener {
            Logger.d("PlayerActivity", "btnLyricFont clicked")
            showLyricFontDialog()
        }

        // V21: 透明 SeekBar 拖动进度
        seekBarProgress?.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    val max = seekBar?.max?.coerceAtLeast(1) ?: 1
                    val ratio = progress.toFloat() / max
                    particleProgressView?.setProgress(ratio)
                    val duration = musicService?.getDuration() ?: 0
                    if (duration > 0) {
                        val pos = (ratio * duration).toInt()
                        tvControlTime?.text = "${formatTime(pos.toLong())} / ${formatTime(duration.toLong())}"
                    }
                }
            }
            override fun onStartTrackingTouch(seekBar: android.widget.SeekBar?) {
                isSeeking = true
            }
            override fun onStopTrackingTouch(seekBar: android.widget.SeekBar?) {
                isSeeking = false
                val progress = seekBar?.progress ?: 0
                musicService?.seekTo(progress)
            }
        })

        // 歌词界面通过左右滑动手势进入/退出
        // 保留关闭按钮作为辅助退出方式
    }

    private fun showLyricFontDialog() {
        Logger.d("PlayerActivity", "showLyricFontDialog")
        val dialog = LyricFontDialog(this) {
            lyricsFocusAdapter.applyStyle()
            lyricStageView?.setLyricTypeface(LyricStyleManager.getActiveTypeface())
            lyricStageView?.setLyricScale(LyricStyleManager.getScale())
        }
        dialog.show()
    }

    private fun setupSwipeGestures() {
        gestureDetector = android.view.GestureDetector(this, object : android.view.GestureDetector.SimpleOnGestureListener() {
            private val swipeThreshold = 100
            private val swipeVelocityThreshold = 100

            override fun onFling(
                e1: MotionEvent?,
                e2: MotionEvent,
                velocityX: Float,
                velocityY: Float
            ): Boolean {
                if (e1 == null) return false
                // V15: 横屏禁用滑动手势（用户反馈"右滑空白页"）
                if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) return false
                // Debounce: ignore rapid repeated swipes
                val now = System.currentTimeMillis()
                if (now - lastSwipeTime < swipeCooldownMs) return false
                // Prevent swipe during transition animation
                if (isLyricsTransitioning) return false
                val diffX: Float = e2.x - e1.x
                val diffY: Float = e2.y - e1.y
                if (kotlin.math.abs(diffX) > kotlin.math.abs(diffY)) {
                    if (kotlin.math.abs(diffX) > swipeThreshold && kotlin.math.abs(velocityX) > swipeVelocityThreshold) {
                        lastSwipeTime = now
                        if (diffX < 0) {
                            // 从右向左滑：进入歌词页
                            if (!isLyricsFocusMode) {
                                expandLyricsFocus()
                            }
                        } else {
                            // 从左向右滑：退出歌词页
                            if (isLyricsFocusMode) {
                                collapseLyricsFocus()
                            }
                        }
                        return true
                    }
                }
                return false
            }
        })
    }

    // V22: 下滑关闭手势状态
    private var isSwipeDownDismissTracking = false
    private var swipeDownStartY = 0f
    private var swipeDownStartTranslationY = 0f

    override fun dispatchTouchEvent(ev: MotionEvent?): Boolean {
        if (ev != null) {
            gestureDetector.onTouchEvent(ev)
            // V22: 下滑关闭手势处理（仅竖屏 + 非歌词模式）
            handleSwipeDownDismiss(ev)
        }
        return super.dispatchTouchEvent(ev)
    }

    /** V22: 从顶部区域下拉关闭 PlayerActivity（Spotify/Apple Music 风格） */
    private fun handleSwipeDownDismiss(ev: MotionEvent) {
        // 约束：竖屏 + 非歌词焦点模式
        if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) return
        if (isLyricsFocusMode) return

        val topThreshold = 200 * resources.displayMetrics.density // 200dp
        val dismissThreshold = 180 * resources.displayMetrics.density // 180dp
        val screenHeight = resources.displayMetrics.heightPixels.toFloat()

        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (ev.y < topThreshold) {
                    isSwipeDownDismissTracking = true
                    swipeDownStartY = ev.rawY
                    swipeDownStartTranslationY = rootLayout?.translationY ?: 0f
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (isSwipeDownDismissTracking) {
                    val deltaY = ev.rawY - swipeDownStartY
                    if (deltaY > 0) {
                        // Rubber-band: 移动量随距离递减
                        val rubberBand = deltaY * 0.5f
                        rootLayout?.translationY = swipeDownStartTranslationY + rubberBand
                        // 同步降低 alpha
                        val alphaRatio = 1f - (rubberBand / screenHeight) * 0.5f
                        rootLayout?.alpha = alphaRatio.coerceIn(0.3f, 1f)
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (isSwipeDownDismissTracking) {
                    isSwipeDownDismissTracking = false
                    val currentTranslationY = rootLayout?.translationY ?: 0f
                    if (currentTranslationY > dismissThreshold) {
                        // 超过阈值 → 滑出关闭
                        rootLayout?.animate()
                            ?.translationY(screenHeight)
                            ?.alpha(0f)
                            ?.setDuration(300)
                            ?.setInterpolator(AccelerateInterpolator())
                            ?.withEndAction {
                                finishAfterTransition()
                                overridePendingTransition(0, R.anim.slide_down_fade_out)
                            }
                            ?.start()
                    } else {
                        // 弹回原位
                        rootLayout?.animate()
                            ?.translationY(swipeDownStartTranslationY)
                            ?.alpha(1f)
                            ?.setDuration(280)
                            ?.setInterpolator(OvershootInterpolator(0.6f))
                            ?.start()
                    }
                }
            }
        }
    }

    private fun expandLyricsFocus() {
        Logger.d("PlayerActivity", "expandLyricsFocus: lyricsList.isEmpty=${lyricsList.isEmpty()}, isLyricsFocusMode=$isLyricsFocusMode")
        if (lyricsList.isEmpty() || isLyricsFocusMode || isLyricsTransitioning) return

        isLyricsTransitioning = true
        isLyricsFocusMode = true
        Logger.d("PlayerActivity", "expandLyricsFocus: entering lyrics mode")
        val duration = 350L

        lyricsFocusAdapter.setLyrics(lyricsList)
        lyricsFocusAdapter.setCurrentIndex(currentLyricIndex)
        lyricsPreviewAdapter.setLyrics(lyricsList)
        lyricsPreviewAdapter.setCurrentIndex(currentLyricIndex)

        // V9: 填充沉浸式玻璃 header（迷你封面 + 歌名/歌手 + 模糊封面背景）
        currentSong?.let { song ->
            lyricsMiniTitle?.text = song.name
            lyricsMiniArtist?.text = song.artist
            val coverUrl = song.getCoverUrl()
            if (coverUrl.isNotBlank()) {
                lyricsMiniCover?.let { iv ->
                    Glide.with(applicationContext)
                        .load(coverUrl)
                        .placeholder(R.drawable.ic_music_note)
                        .error(R.drawable.ic_music_note)
                        .centerCrop()
                        .into(iv)
                }
                lyricsBgBlur?.let { bg ->
                    Glide.with(applicationContext)
                        .load(coverUrl)
                        .centerCrop()
                        .transform(jp.wasabeef.glide.transformations.BlurTransformation(25, 3))
                        .into(bg)
                }
            } else {
                lyricsMiniCover?.setImageResource(R.drawable.ic_music_note)
            }
        }

        // V9: 淡入 + 微缩放（从顶部缩放，非 horizontal slide）
        lyricsFocusOverlay.pivotY = 0f
        lyricsFocusOverlay.visibility = View.VISIBLE
        lyricsFocusOverlay.alpha = 0f
        lyricsFocusOverlay.scaleX = 0.92f
        lyricsFocusOverlay.scaleY = 0.92f
        lyricsFocusOverlay.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(duration)
            .setInterpolator(DecelerateInterpolator())
            .setListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    isLyricsTransitioning = false
                }
            })
            .start()

        btnCloseLyrics.visibility = View.VISIBLE
        btnCloseLyrics.alpha = 0f
        btnCloseLyrics.animate()
            .alpha(1f)
            .setDuration(duration)
            .setInterpolator(DecelerateInterpolator())
            .start()
    }

    private fun collapseLyricsFocus() {
        Logger.d("PlayerActivity", "collapseLyricsFocus: isLyricsFocusMode=$isLyricsFocusMode")
        if (!isLyricsFocusMode || isLyricsTransitioning) return
        isLyricsTransitioning = true
        isLyricsFocusMode = false
        Logger.d("PlayerActivity", "collapseLyricsFocus: exiting lyrics mode")
        val duration = 250L

        btnCloseLyrics.animate()
            .alpha(0f)
            .setDuration(duration)
            .setInterpolator(AccelerateDecelerateInterpolator())
            .setListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    btnCloseLyrics.visibility = View.GONE
                }
            })
            .start()

        // V9: 淡出 + 微缩（从顶部缩放）
        lyricsFocusOverlay.pivotY = 0f
        lyricsFocusOverlay.animate()
            .alpha(0f)
            .scaleX(0.95f)
            .scaleY(0.95f)
            .setDuration(duration)
            .setInterpolator(AccelerateDecelerateInterpolator())
            .setListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    lyricsFocusOverlay.visibility = View.GONE
                    lyricsFocusOverlay.scaleX = 1f
                    lyricsFocusOverlay.scaleY = 1f
                    isLyricsTransitioning = false
                }
            })
            .start()
    }

    private fun updateLyricsFocusPosition(position: Int) {
        if (lyricsList.isEmpty()) return

        // ponytail: F2 — 时间轴偏移：把播放进度按本曲偏移量平移，统一影响
        // 焦点列表 / 预览列表 / 舞台视图的当前行判定。
        lastLyricPosition = position
        val adjusted = (position + currentLyricOffsetMs).toInt()
        val newIndex = findLyricIndexByPosition(adjusted)
        if (newIndex != currentLyricIndex) {
            currentLyricIndex = newIndex
            viewModel.updateLyricIndex(newIndex)
            lyricsFocusAdapter.setCurrentIndex(newIndex)
            lyricsPreviewAdapter.setCurrentIndex(newIndex)

            // Scroll fullscreen lyrics if in focus mode, centered
            if (isLyricsFocusMode) {
                smoothScrollToCenter(rvLyricsFocus, newIndex)
            }

            // Also scroll preview lyrics (landscape mode), centered
            rvLyricsPreview?.let { previewRv ->
                smoothScrollToCenter(previewRv, newIndex)
            }
        }

        // V3: 当前行歌词舞台 — 先设 nextLineTime（animate3DEntrance 需要用），再设 lyricLine
        lyricStageView?.let { stage ->
            if (newIndex in lyricsList.indices) {
                val line = lyricsList[newIndex]
                stage.setNextLineTime(
                    lyricsList.getOrNull(newIndex + 1)?.time ?: (line.time + 5000L)
                )
                stage.setLyricLine(line)
                stage.setProgress(adjusted.toLong())
                stage.visibility = View.VISIBLE
            } else {
                stage.visibility = View.GONE
            }
        }
    }

    private fun smoothScrollToCenter(recyclerView: RecyclerView, position: Int) {
        val smoothScroller = object : LinearSmoothScroller(recyclerView.context) {
            // ponytail: 降低滚动速度让歌词切换更柔和（默认 ~25ms/dp太快）
            override fun calculateSpeedPerPixel(displayMetrics: android.util.DisplayMetrics): Float {
                return 0.4f / displayMetrics.densityDpi // ~40ms/inch，参考网易云/AutoLink 效果
            }

            override fun calculateDtToFit(
                viewStart: Int,
                viewEnd: Int,
                boxStart: Int,
                boxEnd: Int,
                snapPreference: Int
            ): Int {
                // Center the item in the RecyclerView
                return (boxStart + (boxEnd - boxStart) / 2) - (viewStart + (viewEnd - viewStart) / 2)
            }
        }
        smoothScroller.targetPosition = position
        recyclerView.layoutManager?.startSmoothScroll(smoothScroller)
    }

    private fun findLyricIndexByPosition(position: Int): Int {
        if (lyricsList.isEmpty()) return -1
        // Binary search: find the first index where time > position,
        // then return the previous index (the current lyric line)
        var left = 0
        var right = lyricsList.size
        while (left < right) {
            val mid = (left + right) / 2
            if (lyricsList[mid].time <= position) {
                left = mid + 1
            } else {
                right = mid
            }
        }
        return maxOf(0, left - 1)
    }

    private fun animateControlButton(button: View) {
        button.alpha = 0.5f
        button.animate()
            .alpha(1f)
            .setDuration(150)
            .setInterpolator(DecelerateInterpolator())
            .start()
    }

    private fun animatePlayButton(isPlaying: Boolean) {
        val scaleDown = ObjectAnimator.ofFloat(btnPlayPause, "scaleX", 1f, 0.85f)
        val scaleDownY = ObjectAnimator.ofFloat(btnPlayPause, "scaleY", 1f, 0.85f)
        val scaleUp = ObjectAnimator.ofFloat(btnPlayPause, "scaleX", 0.85f, 1f)
        val scaleUpY = ObjectAnimator.ofFloat(btnPlayPause, "scaleY", 0.85f, 1f)

        scaleDown.duration = 100
        scaleDownY.duration = 100
        scaleUp.duration = 250
        scaleUpY.duration = 250
        scaleUp.interpolator = OvershootInterpolator()
        scaleUpY.interpolator = OvershootInterpolator()

        val animatorSet = AnimatorSet()
        animatorSet.play(scaleDown).with(scaleDownY)
        animatorSet.play(scaleUp).with(scaleUpY).after(scaleDown)
        animatorSet.start()
    }

    private fun updatePlayButtonState(isPlaying: Boolean) {
        // V22: AVD morph animation（play ↔ pause path 平滑变形）
        try {
            val avd = androidx.vectordrawable.graphics.drawable.AnimatedVectorDrawableCompat.create(
                this,
                if (isPlaying) R.drawable.avd_play_to_pause else R.drawable.avd_pause_to_play
            )
            if (avd != null) {
                btnPlayPause.setImageDrawable(avd)
                avd.start()
                return
            }
        } catch (_: Exception) { /* fallback below */ }
        // Fallback: 直接替换
        btnPlayPause.setImageResource(
            if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play
        )
    }

    private fun updatePlayModeIcon(mode: MusicService.PlayMode) {
        btnPlayMode.setImageResource(
            when (mode) {
                MusicService.PlayMode.SEQUENCE -> R.drawable.ic_repeat
                MusicService.PlayMode.RANDOM -> R.drawable.ic_shuffle
                MusicService.PlayMode.SINGLE -> R.drawable.ic_repeat_one
                MusicService.PlayMode.LOOP -> R.drawable.ic_repeat
            }
        )
        val color = if (mode == MusicService.PlayMode.RANDOM || mode == MusicService.PlayMode.SINGLE) {
            ContextCompat.getColor(this, R.color.primary)
        } else {
            ContextCompat.getColor(this, R.color.text_secondary)
        }
        btnPlayMode.setColorFilter(color)
    }

    private fun updateFavoriteIcon(isFav: Boolean) {
        btnFavorite.setImageResource(
            if (isFav) R.drawable.ic_favorite else R.drawable.ic_favorite_border
        )
    }

    // K1: in-flight 去重——同一首歌已在加载中（快速切歌又切回）则跳过，避免并发请求放大
    private val lyricsInFlight = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    private fun loadLyrics(song: Song) {
        // V3: 切歌时隐藏歌词舞台，等首行命中再显示
        lyricStageView?.visibility = View.GONE
        // ponytail: F2 — 记录当前歌曲，供设置页按 songId 微调时间轴偏移
        com.melodyflow.app.util.LyricOffsetManager.setCurrentSongId(this, song.id)
        // ponytail: F2 — 读取本曲已保存的偏移
        currentLyricOffsetMs = com.melodyflow.app.util.LyricOffsetManager.getOffset(this, song.id)
        // K1: 已有在途请求则直接返回，等其完成后回调刷新 UI（applyLyricsToUI 会覆盖展示）
        if (!lyricsInFlight.add(song.id)) {
            Logger.d("PlayerActivity", "loadLyrics: in-flight request exists for ${song.id}, skip")
            return
        }
        lifecycleScope.launch {
            try {
                // C1: 翻译开关（默认开）；F1: 罗马音开关（默认开）
                val prefs = getSharedPreferences("MelodyFlow", MODE_PRIVATE)
                val showTranslation = prefs.getBoolean("show_lyric_translation", true)
                val showRomanization = prefs.getBoolean("show_lyric_romanization", true)

                // K1: 负缓存命中（本曲已确认无词，TTL 内不再请求）
                if (LyricsCache.isMissCached(song.id)) {
                    lyricsList = emptyList()
                    viewModel.updateLyrics(emptyList())
                    showNoLyrics()
                    return@launch
                }

                // Check cache first
                val cached = LyricsCache.get(song.id)
                if (cached != null) {
                    lyricsList = cached
                    viewModel.updateLyrics(cached)
                    applyLyricsToUI(cached)
                    return@launch
                }

                // Load from network with retry
                val lrcText = loadLyricsWithRetry(song.id, song.mid, song.source, song.name, song.artist)
                if (!lrcText.isNullOrBlank()) {
                    // C1/F1/G1: 一次请求同时取翻译、罗马音与 YRC 词级歌词（网易云管道）。
                    // G1 修复：始终调用——yrc 逐字是独立功能，不随翻译/罗马音开关关闭而失效
                    val (translationText, romajiText, yrcText) = fetchLyricExtras(song)
                    var parsed = LyricParser.parse(
                        lrcText,
                        if (showTranslation) translationText else null,
                        if (showRomanization) romajiText else null
                    )
                    // G1: YRC 词级时间戳挂载——渲染层 LyricStageView 已支持 words 逐字插值，此前恒 null 空转
                    if (!yrcText.isNullOrBlank()) {
                        parsed = LyricParser.attachWords(parsed, yrcText)
                    }
                    if (parsed.isNotEmpty()) {
                        lyricsList = parsed
                        viewModel.updateLyrics(parsed)
                        LyricsCache.put(song.id, parsed)
                        applyLyricsToUI(parsed)
                        return@launch
                    }
                }
                // K1: 整条兜底链确认无词——写入负缓存，下次直接跳过
                LyricsCache.putMissing(song.id)
                lyricsList = emptyList()
                viewModel.updateLyrics(emptyList())
                showNoLyrics()
            } catch (e: Exception) {
                Logger.e("PlayerActivity", "Failed to load lyrics for ${song.id}", e)
                lyricsList = emptyList()
                viewModel.updateLyrics(emptyList())
                showNoLyrics()
            } finally {
                lyricsInFlight.remove(song.id)
            }
        }
    }

    // ponytail: F1 — 取歌词增强（网易云 tlyric 翻译 + romalrc 罗马音 + yrc 词级歌词）。
    // 非网易云音源先解析网易云 id。返回 (翻译, 罗马音, YRC) 三元组。
    private suspend fun fetchLyricExtras(song: Song): Triple<String?, String?, String?> {
        val repo = (application as MelodyFlowApp).repository
        return withContext(Dispatchers.IO) {
            repo.getLyricExtras(
                neteaseId = if (song.source == "netease") song.id else null,
                title = song.name,
                artist = song.artist
            )
        }
    }

    private suspend fun loadLyricsWithRetry(
        songId: String,
        mid: String? = null,
        songSource: String? = null,
        title: String? = null,
        artist: String? = null,
        maxRetries: Int = 3
    ): String? {
        val repo = (application as MelodyFlowApp).repository
        val source = songSource?.let { src ->
            com.melodyflow.app.model.MusicSource.entries.find { it.server == src || it.name.lowercase() == src }
        }
        var lastException: Exception? = null
        for (attempt in 1..maxRetries) {
            try {
                // ponytail: C2 — 传入标题/歌手供 LRCLIB 兜底
                val result = withContext(Dispatchers.IO) {
                    repo.getLyrics(songId, source = source, mid = mid, title = title, artist = artist)
                }
                if (!result.isNullOrBlank()) return result
                // ponytail: K1 — 整条兜底链确定查无此词（null/空），重试不会改变结果，
                // 原来这里会零间隔连打 maxRetries 轮，改为立即返回（由调用点写负缓存）
                Logger.d("PlayerActivity", "loadLyrics: confirmed no lyrics for $songId (attempt $attempt)")
                return null
            } catch (e: Exception) {
                lastException = e
                Logger.w("PlayerActivity", "loadLyrics attempt $attempt failed for $songId: ${e.message}")
                if (attempt < maxRetries) {
                    delay(1000L * attempt) // Exponential backoff: 1s, 2s, 3s
                }
            }
        }
        if (lastException != null) {
            Logger.e("PlayerActivity", "loadLyrics all $maxRetries retries failed for $songId", lastException)
        }
        return null
    }

    private fun applyLyricsToUI(parsed: List<LyricLine>) {
        lyricsFocusAdapter.setLyrics(parsed)
        lyricsPreviewAdapter.setLyrics(parsed)
        tvNoLyricsFocus.visibility = View.GONE
        rvLyricsFocus.visibility = View.VISIBLE
        tvNoLyricsPreview?.visibility = View.GONE
        rvLyricsPreview?.visibility = View.VISIBLE
        if (isLyricsFocusMode) {
            lyricsFocusAdapter.notifyDataSetChanged()
            lyricsPreviewAdapter.notifyDataSetChanged()
        }
    }

    private fun showNoLyrics() {
        tvNoLyricsFocus.visibility = View.VISIBLE
        // ponytail: F3 — 歌词加载失败/确认为空时提供手动匹配入口（LRCLIB 候选搜索弹窗）
        tvNoLyricsFocus.text = "歌词加载失败，点击手动匹配"
        tvNoLyricsFocus.setOnClickListener { showManualLyricMatchDialog() }
        rvLyricsFocus.visibility = View.GONE
        tvNoLyricsPreview?.visibility = View.VISIBLE
        tvNoLyricsPreview?.text = "歌词加载失败"
        rvLyricsPreview?.visibility = View.GONE
    }

    // ============================================================
    // F3: 手动歌词匹配（LRCLIB 候选搜索 + 选择弹窗）
    // ============================================================

    /**
     * F3: 打开手动歌词匹配弹窗。自动匹配失败/不准时，用户可手动搜索 LRCLIB 候选并选择。
     * 歌名/歌手预填当前播放歌曲，可修改；选择后解析应用并写入缓存（自动清除 K1 负缓存）。
     */
    private fun showManualLyricMatchDialog() {
        val song = currentSong ?: return
        val dialog = com.google.android.material.bottomsheet.BottomSheetDialog(this)
        val ctx = dialog.context
        val dp = ctx.resources.displayMetrics.density
        fun pad(dpV: Float): Int = (dpV * dp).toInt()

        val container = android.widget.LinearLayout(ctx).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(pad(16f), pad(16f), pad(16f), pad(16f))
        }

        container.addView(TextView(ctx).apply {
            text = "手动匹配歌词"
            textSize = 18f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, 0, 0, pad(8f))
        })

        val trackInput = android.widget.EditText(ctx).apply {
            hint = "歌名"
            setText(song.name)
            isSingleLine = true
            setPadding(0, pad(6f), 0, pad(6f))
        }
        container.addView(trackInput)

        val artistInput = android.widget.EditText(ctx).apply {
            hint = "歌手"
            setText(song.artist)
            isSingleLine = true
            setPadding(0, pad(6f), 0, pad(6f))
        }
        container.addView(artistInput)

        val resultList = android.widget.LinearLayout(ctx).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(0, pad(8f), 0, 0)
        }
        val scroll = android.widget.ScrollView(ctx).apply {
            addView(
                resultList,
                android.widget.FrameLayout.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT, pad(280f)
                )
            )
        }
        container.addView(scroll)

        container.addView(
            android.widget.Button(ctx).apply {
                text = "搜索"
                setOnClickListener {
                    val repo = (application as MelodyFlowApp).repository
                    val track = trackInput.text.toString().trim()
                    val artist = artistInput.text.toString().trim()
                    if (track.isEmpty()) {
                        android.widget.Toast.makeText(
                            this@PlayerActivity, "请输入歌名", android.widget.Toast.LENGTH_SHORT
                        ).show()
                        return@setOnClickListener
                    }
                    resultList.removeAllViews()
                    resultList.addView(
                        TextView(ctx).apply {
                            text = "搜索中…"
                            setPadding(0, pad(10f), 0, pad(10f))
                        }
                    )
                    lifecycleScope.launch {
                        val hits = repo.searchLrclibTracks(track, artist)
                        resultList.removeAllViews()
                        if (hits.isEmpty()) {
                            resultList.addView(
                                TextView(ctx).apply {
                                    text = "未找到匹配歌词，试试修改歌名/歌手"
                                    setPadding(0, pad(10f), 0, pad(10f))
                                }
                            )
                        } else {
                            hits.forEach { hit ->
                                resultList.addView(
                                    TextView(ctx).apply {
                                        text = "${hit.trackName} - ${hit.artistName}"
                                        textSize = 15f
                                        setPadding(0, pad(10f), 0, pad(10f))
                                        setOnClickListener {
                                            val lrc = hit.syncedLyrics
                                            if (!lrc.isNullOrBlank()) {
                                                dialog.dismiss()
                                                applyManualLyrics(song, lrc)
                                            }
                                        }
                                    }
                                )
                            }
                        }
                    }
                }
            }
        )

        dialog.setContentView(container)
        dialog.show()
    }

    /**
     * F3: 应用手动选定的歌词——解析 + 缓存 + 刷新 UI（翻译/罗马音按现有开关对齐）。
     */
    private fun applyManualLyrics(song: Song, lrcText: String) {
        val prefs = getSharedPreferences("MelodyFlow", MODE_PRIVATE)
        val showTranslation = prefs.getBoolean("show_lyric_translation", true)
        val showRomanization = prefs.getBoolean("show_lyric_romanization", true)
        lifecycleScope.launch {
            try {
                val (translationText, romajiText, _) = fetchLyricExtras(song)
                val parsed = LyricParser.parse(
                    lrcText,
                    if (showTranslation) translationText else null,
                    if (showRomanization) romajiText else null
                )
                if (parsed.isNotEmpty()) {
                    lyricsList = parsed
                    viewModel.updateLyrics(parsed)
                    // put 会顺带清除 K1 负缓存项——手动匹配成功即解除「无词」标记
                    LyricsCache.put(song.id, parsed)
                    applyLyricsToUI(parsed)
                    android.widget.Toast.makeText(
                        this@PlayerActivity, "歌词已更新", android.widget.Toast.LENGTH_SHORT
                    ).show()
                } else {
                    android.widget.Toast.makeText(
                        this@PlayerActivity, "该歌词无有效内容", android.widget.Toast.LENGTH_SHORT
                    ).show()
                }
            } catch (e: Exception) {
                Logger.e("PlayerActivity", "apply manual lyrics failed", e)
                android.widget.Toast.makeText(
                    this@PlayerActivity, "歌词应用失败：${e.message}", android.widget.Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    private fun initPlayer() {
        android.util.Log.i("PlayerActivity", "initPlayer: pendingPlaylist=${pendingPlaylist?.size} songs, clickIndexExtra=$clickIndexExtra, radioSourceExtra=$radioSourceExtra, currentSong=${currentSong?.let { "${it.name} source=${it.source}" }}")
        musicService?.let { service ->
            if (pendingPlaylist != null && clickIndexExtra >= 0) {
                service.setPlaylist(pendingPlaylist!!, clickIndexExtra, radioSourceExtra)
                // ponytail: 用户点击歌曲就应该播放，不能依赖 autoPlay 标志
                service.playCurrent()
            } else if (currentSong != null) {
                if (service.getCurrentSong()?.id != currentSong?.id) {
                    service.playSong(currentSong!!)
                } else if (!service.isPlaying()) {
                    // ponytail: 同一首歌且暂停状态——用 resume() 从暂停位置继续，不用 playCurrent() 从头播放
                    service.resume()
                }
            }

            val mode = service.getPlayMode()
            viewModel.updatePlayMode(mode)
            updatePlayModeIcon(mode)
            updatePlayButtonState(service.isPlaying())

            // Use currentSong from intent if available, otherwise use service's current song
            val songToDisplay = currentSong ?: service.getCurrentSong()
            Logger.d("PlayerActivity", "initPlayer: currentSong=$currentSong, serviceSong=${service.getCurrentSong()}, songToDisplay=$songToDisplay")
            if (songToDisplay != null) {
                viewModel.updateCurrentSong(songToDisplay)
                updateCoverView(songToDisplay)
                loadLyrics(songToDisplay)
            }

            // isFavorite is now observed through ViewModel state
        }
    }

    // ponytail: 全线视频背景——取消 GL/Canvas 动态背景。鸣潮歌曲用 bg_mingchao_*，其余用 bg_scenery_*。
    private fun setupBackground() {
        createVideoBackground(resolveBackgroundUri(currentSong ?: retainedSong))
        applyPreset(currentPreset)
    }

    private fun pickMingchaoVideoRes() =
        if (kotlin.random.Random.nextBoolean()) R.raw.bg_mingchao_1 else R.raw.bg_mingchao_2

    private fun pickSceneryVideoRes() =
        if (kotlin.random.Random.nextBoolean()) R.raw.bg_scenery_1 else R.raw.bg_scenery_2

    /**
     * 背景视频解析——用户已自选则优先用自选（双层自适应由 VideoBackgroundView 保证：前景 contain 完整显示、背景 cover 模糊填充，无裁剪无白边不变形）；
     * 否则按 鸣潮/风景 内置池随机抽取。自选开关对切歌生效，切歌不再覆盖自选。
     */
    private fun resolveBackgroundUri(song: com.melodyflow.app.model.Song?): android.net.Uri {
        com.melodyflow.app.data.VideoBgPrefs.getCustom(this)?.let { return it }
        val isEgg = song != null && EasterEggManager.match(song) != null
        val res = if (isEgg) pickMingchaoVideoRes() else pickSceneryVideoRes()
        return android.net.Uri.parse("android.resource://com.melodyflow.app/$res")
    }

    private fun createVideoBackground(uri: android.net.Uri) {
        val video = com.melodyflow.app.ui.view.VideoBackgroundView(this).apply {
            setVideoUri(uri)
            layoutParams = android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        galaxyContainer?.removeAllViews()
        galaxyContainer?.addView(video)
        backgroundView = video
    }

    /** 立即把选中的自选视频套到当前背景（无背景时重建）。 */
    private fun applyCustomBackground(uri: android.net.Uri) {
        val existing = backgroundView as? com.melodyflow.app.ui.view.VideoBackgroundView
        if (existing != null) {
            existing.setVideoUri(uri)
        } else {
            createVideoBackground(uri)
            backgroundView?.setPlaying(retainedIsPlaying)
        }
    }

    /** 系统文件选择器挑选本地视频作为播放器背景。 */
    private fun launchVideoBgPicker() {
        videoBgPicker.launch(arrayOf("video/*"))
    }

    /**
     * ponytail: 切歌同步切换视频——鸣潮用鸣潮池，其余用风景池；自选背景时保持不变。
     * 复用已有 VideoBackgroundView 直接换源(setVideoUri 内部 release+重建 MediaPlayer)，避免 View 重建闪烁。
     */
    private fun switchBackgroundForSong(song: com.melodyflow.app.model.Song) {
        val uri = resolveBackgroundUri(song)
        val existing = backgroundView as? com.melodyflow.app.ui.view.VideoBackgroundView
        if (existing != null) {
            existing.setVideoUri(uri)
        } else {
            createVideoBackground(uri)
            backgroundView?.setPlaying(retainedIsPlaying)
        }
    }

    // V20: 应用视觉预设
    private fun applyPreset(preset: com.melodyflow.app.ui.view.VisualPreset) {
        currentPreset = preset
        backgroundView?.applyPreset(preset)
        lyricStageView?.applyPreset(preset)
    }

    // V20: 显示预设控制台
    /** ponytail: 打开精选评论页——复用顶栏/更多浮层共用入口 */
    private fun openComments() {
        val song = musicService?.getCurrentSong() ?: currentSong ?: retainedSong
        if (song == null) {
            Toast.makeText(this, "当前没有播放歌曲", Toast.LENGTH_SHORT).show()
        } else {
            startActivity(
                Intent(this, CommentsActivity::class.java).putExtra("song", song)
            )
        }
    }

    private fun showMoreDialog() {
        Logger.d("PlayerActivity", "showMoreDialog: START")
        val dialog = BottomSheetDialog(this)
        val view = layoutInflater.inflate(R.layout.dialog_player_more, null)
        dialog.setContentView(view)
        moreDialog = dialog
        Logger.d("PlayerActivity", "showMoreDialog: dialog content set")

        val btnClose = view.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnClose)

        // V3.6: 跨源音质对比 — 搜索各源同名曲，从URL推断音质等级并展示
        view.findViewById<View>(R.id.btnQualityCompare)?.setOnClickListener {
            dialog.dismiss()
            val song = musicService?.getCurrentSong()
            if (song == null) {
                Toast.makeText(this, "无正在播放的歌曲", Toast.LENGTH_SHORT).show()
            } else {
                showQualityCompareResult(song)
            }
        }

        // ponytail: 协同听歌——生成 melodyflow://listen deep link 分享给好友，点击在 MelodyFlow 内直接播放
        view.findViewById<View>(R.id.btnListenTogether)?.setOnClickListener {
            dialog.dismiss()
            val song = musicService?.getCurrentSong() ?: currentSong ?: retainedSong
            if (song == null) {
                Toast.makeText(this, "当前没有播放歌曲", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val link = android.net.Uri.Builder()
                .scheme("melodyflow").authority("listen")
                .appendQueryParameter("id", song.id)
                .appendQueryParameter("name", song.name)
                .appendQueryParameter("artist", song.artist)
                .appendQueryParameter("source", song.source)
                .apply {
                    if (!song.mid.isNullOrBlank()) appendQueryParameter("mid", song.mid)
                    if (!song.vid.isNullOrBlank()) appendQueryParameter("vid", song.vid)
                    if (song.pic.isNotBlank()) appendQueryParameter("pic", song.pic)
                    if (song.duration > 0) appendQueryParameter("duration", song.duration.toString())
                }
                .build()
                .toString()
            val shareText = "和我一起听 ${song.name} - ${song.artist}\n用悠音流打开此链接：\n$link"
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, shareText)
            }
            try {
                startActivity(Intent.createChooser(shareIntent, "邀请好友一起听"))
            } catch (e: Exception) {
                Toast.makeText(this@PlayerActivity, "无法打开分享", Toast.LENGTH_SHORT).show()
            }
        }

        // 关闭对话框
        btnClose.setOnClickListener {
            dialog.dismiss()
        }

        // ponytail: Phase7-5 播放工具 4 入口（设计稿 §7 playertools）
        // FEAT-C 氛围空间（挂载：播放器「更多」浮窗）
        view.findViewById<View>(R.id.btnAuraSpace)?.setOnClickListener {
            dialog.dismiss()
            startActivity(Intent(this, com.melodyflow.app.ui.AuraSpaceActivity::class.java))
        }

        // 歌词卡
        view.findViewById<View>(R.id.btnLyricCard)?.setOnClickListener {
            dialog.dismiss()
            startActivity(Intent(this, LyricCardActivity::class.java))
        }
        // 跨源匹配
        view.findViewById<View>(R.id.btnCrossMatch)?.setOnClickListener {
            dialog.dismiss()
            startActivity(Intent(this, CrossMatchActivity::class.java))
        }
        // 定时关闭
        view.findViewById<View>(R.id.btnSleep)?.setOnClickListener {
            dialog.dismiss()
            startActivity(Intent(this, SleepTimerActivity::class.java))
        }
        // 歌曲详情（需要当前歌曲 Parcelable）
        view.findViewById<View>(R.id.btnSongDetail)?.setOnClickListener {
            dialog.dismiss()
            val song = musicService?.getCurrentSong() ?: currentSong ?: retainedSong
            if (song == null) {
                Toast.makeText(this, "当前没有播放歌曲", Toast.LENGTH_SHORT).show()
            } else {
                startActivity(
                    Intent(this, SongDetailActivity::class.java).putExtra("song", song)
                )
            }
        }

        // 精选评论
        view.findViewById<View>(R.id.btnComments)?.setOnClickListener {
            dialog.dismiss()
            openComments()
        }

        // --- 倍速播放相关控件（滑条） ---
        val sliderSpeed = view.findViewById<com.google.android.material.slider.Slider>(R.id.sliderSpeed)
        val tvSpeedLabel = view.findViewById<TextView>(R.id.tvSpeedLabel)
        val currentSpeed = musicService?.getSpeed() ?: 1.0f
        sliderSpeed.value = currentSpeed.coerceIn(0.5f, 3.0f)
        tvSpeedLabel.text = "${currentSpeed}x"

        sliderSpeed.addOnChangeListener { _, value, fromUser ->
            if (fromUser) {
                musicService?.setSpeed(value)
                tvSpeedLabel.text = "${value}x"
            }
        }

        // --- 均衡器入口 ---
        val btnEqualizer = view.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnEqualizer)
        btnEqualizer.setOnClickListener {
            val audioSessionId = musicService?.getAudioSessionId() ?: 0
            val overlay = equalizerOverlay ?: com.melodyflow.app.ui.view.EqualizerOverlay(this).also {
                equalizerOverlay = it
            }
            val contentView = findViewById<ViewGroup>(android.R.id.content)
            overlay.attach(contentView)
            overlay.show(audioSessionId)
            dialog.dismiss()
        }

        // V22: 分享功能（含平台链接）
        val btnShare = view.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnShare)
        btnShare?.setOnClickListener {
            dialog.dismiss()
            val song = currentSong ?: retainedSong
            if (song != null) {
                // ponytail: 拼接平台链接让分享内容可点击（微信/QQ自动识别URL）
                val platformLink = when (song.source) {
                    "netease" -> "https://music.163.com/#/song?id=${song.id}"
                    "qq" -> if (!song.mid.isNullOrBlank()) "https://y.qq.com/n/ryqq/songDetail/${song.mid}" else null
                    else -> null
                }
                val shareText = buildString {
                    append("🎵 ${song.name} - ${song.artist} #悠音流")
                    if (!platformLink.isNullOrBlank()) {
                        append("\n🎧 $platformLink")
                    }
                }
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, shareText)
                    if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.M) {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                }
                try {
                    startActivity(Intent.createChooser(shareIntent, "分享到"))
                } catch (e: Exception) {
                    Toast.makeText(this@PlayerActivity, "无法打开分享", Toast.LENGTH_SHORT).show()
                }
            } else {
                Toast.makeText(this@PlayerActivity, "当前没有播放歌曲", Toast.LENGTH_SHORT).show()
            }
        }

        // 视频背景自定义：选择本地视频作为播放器背景（resolveBackgroundUri 优先使用用户自定义 URI）
        view.findViewById<View>(R.id.btnVideoBg)?.setOnClickListener {
            dialog.dismiss()
            launchVideoBgPicker()
        }
        // 长按卡片恢复默认内置背景（清空自选 URI，切歌后按鸣潮/风景池重选）
        view.findViewById<View>(R.id.cardVideoBg)?.setOnLongClickListener {
            dialog.dismiss()
            com.melodyflow.app.data.VideoBgPrefs.clear(this)
            applyCustomBackground(resolveBackgroundUri(currentSong ?: retainedSong))
            Toast.makeText(this, "已恢复默认视频背景", Toast.LENGTH_SHORT).show()
            true
        }

        // 下载当前歌曲：真实写入 CacheManager（离线收听），并同步到下载管理进度
        view.findViewById<View>(R.id.cardDownload)?.setOnClickListener {
            dialog.dismiss()
            val song = musicService?.getCurrentSong() ?: currentSong ?: retainedSong
            if (song == null) {
                Toast.makeText(this, "当前没有播放歌曲", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val cm = (application as MelodyFlowApp).cacheManager
            lifecycleScope.launch {
                val already = withContext(Dispatchers.IO) { cm.isCached(song.id) }
                if (already) {
                    Toast.makeText(this@PlayerActivity, "歌曲已在下载列表", Toast.LENGTH_SHORT).show()
                    return@launch
                }
                DownloadProgressBus.start(song.id, song.name, song.artist)
                val ok = withContext(Dispatchers.IO) {
                    cm.cacheSong(song) { pct -> DownloadProgressBus.update(song.id, pct) }
                }
                DownloadProgressBus.finish(song.id)
                Toast.makeText(
                    this@PlayerActivity,
                    if (ok) "已开始下载：${song.name}" else "下载失败，请稍后重试",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }

        dialog.show()
        // V21: 横屏平板上 BottomSheetDialog 默认折叠到 peekHeight，定时器/倍速等按钮不可见。强制展开。
        dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        dialog.behavior.skipCollapsed = true
    }

    /**
     * ponytail: 跨源音质对比——协程异步查询各源同名曲音质，AlertDialog 展示结果。
     * 天花板：URL推断非精确比特率；查询需3源串行搜索，约3-6秒。升级路径：并行搜索+精确br字段。
     */
    private fun showQualityCompareResult(song: com.melodyflow.app.model.Song) {
        val loading = android.app.AlertDialog.Builder(this)
            .setTitle("跨源音质对比")
            .setMessage("正在搜索各平台「${song.name}」...")
            .setCancelable(false)
            .show()
        lifecycleScope.launch {
            val results = try {
                (application as com.melodyflow.app.MelodyFlowApp).repository.compareCrossSourceQuality(song)
            } catch (e: Exception) {
                loading.dismiss()
                Toast.makeText(this@PlayerActivity, "查询失败: ${e.message}", Toast.LENGTH_SHORT).show()
                return@launch
            }
            loading.dismiss()
            if (isFinishing || isDestroyed) return@launch

            val bestBitrate = results.filter { it.available }.maxOfOrNull { it.bitrate } ?: 0
            val sb = StringBuilder()
            sb.append("「${song.name}」跨源音质对比\n\n")
            results.forEach { info ->
                val marker = if (info.available && info.bitrate == bestBitrate && bestBitrate > 0) " ★ 最佳" else ""
                sb.append("${info.source.displayName}: ")
                sb.append(if (info.available) "${info.qualityLabel}${marker}" else info.qualityLabel)
                sb.append("\n")
            }
            sb.append("\n★ 标记为当前可用的最高音质\n（音质从URL特征推断，仅供参考）")

            android.app.AlertDialog.Builder(this@PlayerActivity)
                .setTitle("跨源音质对比")
                .setMessage(sb.toString())
                .setPositiveButton("确定", null)
                .show()
        }
    }

    private fun showPlaylistPage() {
        PlaylistActivity.start(this)
    }
}

// CQ: LyricsFocusAdapter 已独立搬迁至 LyricsFocusAdapter.kt

// ponytail: V6 双击封面唤起 3D 架的间隔阈值
private const val DOUBLE_CLICK_INTERVAL_MS = 350L
