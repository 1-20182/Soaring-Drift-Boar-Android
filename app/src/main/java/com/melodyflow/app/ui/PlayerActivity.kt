package com.melodyflow.app.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.ClipboardManager
import android.content.ClipData
import android.content.res.Configuration
import java.net.URLEncoder
import androidx.appcompat.app.AlertDialog
import android.graphics.Outline
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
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
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.GridLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import java.io.File
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import androidx.activity.OnBackPressedCallback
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
import com.melodyflow.app.anim.MfMotion
import com.melodyflow.app.anim.MfPageTransitions
import com.melodyflow.app.anim.MfSpring
import com.melodyflow.app.anim.MfSpringFloat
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
    // 2026-09-21: 音质切换胶囊（横竖屏均有 ID，仅当前源支持多音质时显示 → GONE 默认）
    private var btnQuality: TextView? = null
    // ponytail: 新拟物 均衡器凸起按钮（竖屏布局新增，横屏无 ID → nullable）
    private var btnEq: ImageButton? = null

    // ponytail: 新拟物 hero（圆形凸起封面 + 外圈扩散环频谱），竖屏专属，横屏布局无此 ID → nullable
    private var coverRingView: com.melodyflow.app.ui.view.CoverRingView? = null
    // ponytail: 持有"更多"对话框引用，onPause 时 dismiss，防止切到 ListenTogetherActivity 后对话框浮在上层误触
    private var moreDialog: com.google.android.material.bottomsheet.BottomSheetDialog? = null
    private lateinit var btnPlayMode: ImageButton
    private lateinit var btnPrevious: ImageButton
    private lateinit var btnPlayPause: com.google.android.material.floatingactionbutton.FloatingActionButton
    private lateinit var btnNext: ImageButton
    private lateinit var btnPlaylist: ImageButton
    private lateinit var tvTitle: TextView
    private lateinit var tvArtist: TextView
    // V21: landscape 布局无此 ID（源胶囊为竖屏专属 UI），故可空——对齐 btnLyrics/btnComments 的取向安全模式
    private var tvSource: TextView? = null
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
    private var lyricViewX: com.dirror.lyricviewx.LyricViewX? = null
    // ponytail: 黑胶唱片 View — Canvas 圆形封面 + 40s 旋转，替代 GL 双星球封面盘
    private var vinylDiscView: com.melodyflow.app.ui.view.VinylDiscView? = null
    // V21: 叠加透明 SeekBar（可拖动）
    private var seekBarProgress: android.widget.SeekBar? = null
    // 2026-09-26: 流星式进度条（可见视觉；拖拽仍由上层透明 SeekBar 承担）
    private var meteorProgress: com.melodyflow.app.ui.view.MeteorProgressBar? = null
    private var isSeeking = false
    // V14: cover-flow 队列 overlay + 旋转转场目标
    private var rootLayout: View? = null
    // 视频模式歌词舞台开关：applyLyricsToUI 置 true / showNoLyrics 置 false
    private var lyricLoaded = false
    private var coverQueueOverlay: com.melodyflow.app.ui.view.CoverQueueOverlay? = null
    // V19: 均衡器改为悬浮 overlay（与播放队列一致），不再跳独立 Activity
    private var equalizerOverlay: com.melodyflow.app.ui.view.EqualizerOverlay? = null
    private var queueObserverJob: kotlinx.coroutines.Job? = null
    // Background blur
    private var bgBlurImage: ImageView? = null
    // ponytail: Glide CustomTarget 跟踪 — 切歌时必须 clear 旧 Target，否则 onResourceReady 不触发新 Target
    private var bgBlurTarget: com.bumptech.glide.request.target.CustomTarget<android.graphics.drawable.Drawable>? = null
    private var galaxyCoverTarget: com.bumptech.glide.request.target.CustomTarget<android.graphics.drawable.Drawable>? = null
    // ponytail: 播放器封面解码上限——专辑原图可能达 1400px，但圆盘/模糊星球/调色板都在屏内显示，
    // 限定到屏幕短边解码，省 2~4 倍 Bitmap 内存；与全库列表封面 override 策略一致。
    private val coverDecodeBound: Int by lazy {
        minOf(resources.displayMetrics.widthPixels, resources.displayMetrics.heightPixels)
    }
    // V13: bgGradientMask 移除（用 bg_player_scrim 替代）
    // Lyrics preview (landscape mode)
    private var rvLyricsPreview: RecyclerView? = null
    private var tvNoLyricsPreview: TextView? = null
    // Lyrics overlay (fullscreen)
    private lateinit var lyricsFocusOverlay: View
    private lateinit var btnCloseLyrics: ImageButton
    private lateinit var rvLyricsFocus: RecyclerView
    private lateinit var tvNoLyricsFocus: TextView
    /** V29: 主播放页（封面模式）的内联无词提示；tvNoLyricsFocus 在全屏歌词容器里，封面模式下不可见 */
    private var tvNoLyricsInline: TextView? = null
    private var btnLyricFont: TextView? = null
    // V9: 沉浸式玻璃歌词 header（仅竖屏布局存在，横屏 findViewById 返回 null）
    private var lyricsBgBlur: ImageView? = null
    private var lyricsMiniCover: ImageView? = null
    private var lyricsMiniTitle: TextView? = null
    private var lyricsMiniArtist: TextView? = null

    // ==================================================================
    // V28 横屏沉浸式覆盖层（仅横屏布局存在；定稿原型 prototype-landscape-ui v5）
    // 左封面切片+斜线分割 | 右上玻璃歌词卡 | 贴底实时频谱 | 底中迷你控制条
    // ==================================================================
    private var immersiveOverlay: View? = null
    private var immMetaView: View? = null
    // 2026-09-30：沉浸歌词由「四行固定卡」改为滚动歌词列表（rvImmLyrics + ImmersiveLyricAdapter）。
    // 旧字段 immLyricPrev/Current/Next/Next2 及其布局节点已一并移除。
    private var rvImmLyrics: androidx.recyclerview.widget.RecyclerView? = null
    private var immLyricAdapter: com.melodyflow.app.adapter.ImmersiveLyricAdapter? = null
    /** 用户手指正压在沉浸歌词列表上拖动时，暂停「跟随播放进度自动滚动」，松手后恢复。 */
    private var immLyricUserScrolling = false
    /**
     * 刚换过歌词表，下一次行号校正也要走「无动画落位」而不是平滑滚动。
     * 见 [updateImmersiveLyric]：换表后锚点取自上一首的遗留下标，若用平滑滚动校正，
     * 就会看到歌词从旧位置一路滑到新位置（滑动期间当前行不在屏内 = 整屏无高亮）。
     */
    private var immLyricNeedsInstantJump = false
    /**
     * 已灌入沉浸歌词列表的内容签名（songId + 行数 + 首行文本）。
     * 与当前歌词的签名不同才整表同步，否则只推进 [ImmersiveLyricAdapter.setCurrentIndex]。
     * 用三元组而非单独的 songId：同一首歌在「无歌词 → 纯文本歌词 → 逐行 LRC」的替换链路上
     * songId 不变而行数/内容会变，只看 songId 会漏掉这几次替换，歌词列停在旧内容上。
     * 用 Triple 而非拼接字符串：文本里可能带任意字符，拼接后存在分隔符歧义。
     */
    private var immLyricSignature: Triple<String?, Int, String?>? = null
    /** 尚在排队的「无动画对中」请求；同一时刻只允许存在一个（见 [jumpToCurrentAfterNextLayout]）。 */
    private var immLyricPendingJump: Runnable? = null
    /** 与 [immLyricPendingJump] 配套的布局完成监听器，取消时必须一并摘除，否则会在 ViewTreeObserver 上泄漏。 */
    private var immLyricPendingLayoutListener: android.view.ViewTreeObserver.OnGlobalLayoutListener? = null
    private var immTitle: TextView? = null
    private var immArtist: TextView? = null
    private var immPlayPause: ImageButton? = null
    private var immPlayModeBtn: ImageButton? = null
    private var isImmersiveActive = false
    // 2026-09-29 恢复：沉浸背景层（封面切片 + Ken Burns + 斜线分割）与贴底实时频谱
    //（2026-09-22 性能大改曾删除，用户要求「全量恢复」；依赖 PcmWaveEngine / bg_immersive_right 均在）
    private var immBackdrop: com.melodyflow.app.ui.view.ImmersiveBackdropView? = null
    private var immViz: com.melodyflow.app.ui.view.ImmersiveVizView? = null
    /** 沉浸层左上黑胶唱片（复用 VinylDiscView，封面作盘心、播放时旋转） */
    private var immDisc: com.melodyflow.app.ui.view.VinylDiscView? = null
    /** 沉浸态临时的 cutout 模式备份（API 28+；-1=未进入沉浸） */
    private var savedCutoutMode = -1
    /** 沉浸态临时清零前备份的 rootLayout padding */
    private var savedPadLeft = 0
    private var savedPadTop = 0
    private var savedPadRight = 0
    private var savedPadBottom = 0

    private val handler = Handler(Looper.getMainLooper())

    private val viewModel: PlayerViewModel by viewModels()


    internal var musicService: MusicService? = null
    private var serviceBound = false
    private var currentSong: Song? = null
    private var pendingPlaylist: List<Song>? = null
    private var clickIndexExtra: Int = -1
    private var radioSourceExtra: String? = null
    private var sourceOptions: List<Song> = emptyList()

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
    // ponytail: 歌词磁盘缓存——进程重启/内存缓存回收后仍可秒显，消除「反复进播放器歌词延后/消失」
    private val lyricDiskCache by lazy { com.melodyflow.app.util.LyricDiskCache(applicationContext) }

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
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            stateFlowObserverJob?.cancel()
            musicService = null
            serviceBound = false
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
                        // 2026-09-29：沉浸层黑胶唱片同步旋转
                        immDisc?.setPlaying(isPlaying)
                        // V19: 粒子进度条圆点呼吸动画
                        // V28: 沉浸式迷你控制条播放态同步
                        immPlayPause?.setImageResource(if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play)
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
                    }
                }
            }
        }
    }

    // A1: 播放页入场编排是否需播放（仅首次进入；旋转由 configChanges 接住不重建 → 不重播）
    private var shouldPlayEnterReveal = true
    // B4: 共享元素进入时是否已 postpone 窗口转场（等封面位图就绪再放行）
    private var sharedEnterPending = false
    private var sharedEnterReleased = false

    /**
     * 入场动画的「待放行」队列（2026-09-27 · 导航与动画同步修复）。
     *
     * 病灶：共享元素进入时窗口被 [postponeEnterTransition] 挂起（等封面位图解码，可能 200~600ms），
     * 但入场动画原先在 onCreate / onResume 里**立即**开跑 —— 于是整段动画在「尚不可见的窗口」上播完，
     * 等窗口真正显示时只剩尾巴。用户观感 = 页面创建瞬间「实底砸出」+ 封面单独闪一下 = 割裂。
     *
     * 修法：把两类入场动画都缓存成 lambda，由 [releaseSharedEnterTransition] 在
     * `startPostponedEnterTransition()` 之后**同一帧统一放行**，保证正确次序：
     * 「页面创建 → 窗口可见 → 动画开始」。二者同帧启动 ⇒ 封面 morph 与非封面内容共用一条时间轴。
     *
     * 安全性：lambda 只在 [sharedEnterPending] 为真时挂起，而该路径**必有** 600ms 兜底放行
     * （onCreate 里 `postDelayed({ releaseSharedEnterTransition() }, 600L)`）⇒ 永不悬挂导致内容卡死。
     */
    private var pendingEnterMorph: (() -> Unit)? = null
    private var pendingEnterReveal: (() -> Unit)? = null

    /** 退出编排门闩：退出动画播放期间置 true，禁止再次触发导航（连按返回不再叠加双动画 / 双 finish）。 */
    private var exitAnimating = false
    /** 退出收尾幂等闸：morph 结束回调与超时兜底都调 [endExitAndFinish]，只允许真正 finish 一次。 */
    private var exitFinished = false

    /**
     * 放行被 [postponeEnterTransition] 推迟的窗口转场。
     * 由封面位图上屏（[updateCoverView] 的 Glide 回调）或 600ms 兜底计时器触发，二者先到先得、幂等。
     */
    private fun releaseSharedEnterTransition() {
        if (!sharedEnterPending || sharedEnterReleased) return
        sharedEnterReleased = true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            startPostponedEnterTransition()
        }
        // 窗口放行后的**下一帧**才启动入场动画 —— 保证动画画在「已经可见的窗口」上，
        // 而不是被 postpone 期间在不可见窗口里空转（2026-09-27 割裂感修复）。
        // 封面 morph 与内容缓入在此同帧开始，因此共享同一条时间轴。
        window.decorView.post { runPendingEnterAnimations() }
    }

    /**
     * 统一启动被 [releaseSharedEnterTransition] 放行的入场动画。
     * 幂等：lambda 取出即置空，重复调用（兜底计时器 + 封面就绪回调先到先得）不会重播。
     */
    private fun runPendingEnterAnimations() {
        pendingEnterMorph?.let { it(); pendingEnterMorph = null }
        pendingEnterReveal?.let { it(); pendingEnterReveal = null }
    }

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
                        tvControlTime?.text = "${formatTime(position.toLong())} / ${formatTime(duration.toLong())}"
                        viewModel.updateProgress(position.toLong(), duration.toLong())
                        updateLyricsFocusPosition(position)
                        // V21: 同步 SeekBar（拖动时不覆盖用户操作）
                        if (!isSeeking) {
                            seekBarProgress?.max = duration
                            seekBarProgress?.progress = position
                            meteorProgress?.setProgress(ratio)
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
        // B4 · 返回键统一入口（P0 修复）
        // ------------------------------------------------------------------
        // manifest 的 android:enableOnBackInvokedCallback="true"（挂在 <application>）生效后，
        // API 33+ 框架**不再调用 onBackPressed()**，改走 OnBackInvokedDispatcher；
        // 于是本类原先覆写并全接管的 onBackPressed() 成了长期无人调用的死代码。
        // 实测症状：返回键退出播放页耗时 185ms，远小于回程补间 D_REVEAL=400ms → 补间从未执行。
        // 修法不自研：注册到 AndroidX 官方的 onBackPressedDispatcher（ComponentActivity 在 API 33+
        // 自动桥接 OnBackInvokedDispatcher，<33 走传统 onBackPressed 分发），一套回调覆盖全版本。
        registerBackHandling()
        // B4 · L2 真·共享元素（迷你/列表封面 ↔ 全屏封面，**进出双向**）
        // ------------------------------------------------------------------
        // 「让用户感觉到是同一张封面在连续变化」必须进出都 morph，只做单向会在返回时断掉：
        //   · sharedElementEnterTransition  = res/transition/shared_cover.xml —— 展开：mini 圆封面 morph 成全屏封面；
        //   · sharedElementReturnTransition = 同一资源 —— 返回：全屏封面 morph 回 mini 条（连续性闭环）；
        //   · enter = 瞬时 Fade(1ms) —— 只为向平台声明"本页自带上场动画"，防止平台叠加默认窗口交叉淡入；
        //   · exit  = Fade(OUT) 且**显式排除封面**（excludeTarget 用 transitionName）——
        //     封面若同时被 Fade 与 morph 驱动会「一边淡出一边飞」，故内容层淡出只管非封面元素；
        //   · return / reenter 置 null —— 下层主页不被二次推动（本页是「盖上去」的全屏层）。
        // 未通过 makeSceneTransitionAnimation 进入时（通知栏/深链），共享元素为空 → 本组转场静默不生效，仅剩 Fade。
        val sharedEnter = intent.getBooleanExtra(MfPageTransitions.EXTRA_SHARED_ENTER, false)
        try {
            val tInflater = android.transition.TransitionInflater.from(this)
            if (sharedEnter) {
                // 共享元素入口：封面 morph（进出双向）+ 非封面内容 Fade（排除封面，避免双动画）
                window.sharedElementEnterTransition = tInflater.inflateTransition(R.transition.shared_cover)
                window.sharedElementReturnTransition = tInflater.inflateTransition(R.transition.shared_cover)
                // enter 用**瞬时** Fade（duration=1）：不是真要淡，而是向平台**声明"本页自带上场动画"**。
                // 实测（120332d0 / MIUI Shell Transition）：enter 为 null 时，平台会自行对整个进入窗口做
                // 默认交叉淡入（日志 `animated by com.android.wm.shell.transition.DefaultTransitionHandler`），
                // 连不透明根背景一起变半透明 → 转场期间"透视"到下层主页，把封面 morph 淹没成渐变。
                // 给一个 ~0 时长的 enter 后，窗口立即以实底出现，封面 morph 才能独立可见。
                window.enterTransition = android.transition.Fade(android.transition.Fade.IN).apply {
                    duration = 1L
                }
                // exit **置 null**：退出身份改为 app 内回程补间（全屏封面飞回迷你条，见 playSharedCoverReturnIfNeeded）。
                // 若保留整页 Fade(OUT)，封面 overlay 作为 rootLayout 的子节点会被一起淡掉 →
                // 回程变成"半透明淡出"，看不出"同一张封面飞回去"。
                window.exitTransition = null
            } else {
                // 非共享元素入口（通知栏/深链）：无共享元素可用 → 框架层全部置 null，
                // 窗口转场完全交给本页手写的 Fade+Scale 入场 / overridePendingTransition 退场，避免双层。
                window.sharedElementEnterTransition = null
                window.sharedElementReturnTransition = null
                window.enterTransition = null
                window.exitTransition = null
            }
            window.returnTransition = null
            window.reenterTransition = null
        } catch (_: Exception) { /* 低版本 / 资源异常时退化为无共享元素，不影响正常进入 */ }
        // 共享元素进入：**推迟窗口转场**，等封面位图真正上屏再放行。
        // 根因：目标封面是 Glide 异步解码（galaxyCoverTarget.onResourceReady → coverRingView.setCoverBitmap），
        // 转场若立刻开始，morph 起点/终点会落在「尚未解码」的占位封面上 → 表现为封面凭空闪现、不连续。
        sharedEnterPending = sharedEnter && savedInstanceState == null && MfPageTransitions.sharedElementSupported
        if (sharedEnterPending) {
            postponeEnterTransition()
            // 兜底：封面加载失败/超时也必须放行，绝不把用户卡在空白页（600ms 后无条件开门）。
            window.decorView.postDelayed({ releaseSharedEnterTransition() }, 600L)
        }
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
            sourceOptions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableArrayListExtra("sourceOptions", Song::class.java) ?: emptyList()
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableArrayListExtra<Song>("sourceOptions") ?: emptyList()
            }

            if (currentSong != null) {
                retainedSong = currentSong
                updateCoverView(currentSong!!)
                loadLyrics(currentSong!!)
            }

            // ponytail: 竖屏直入（非旋转）时必须在此创建鸣潮特殊渐变背景；
            // 旧代码 setupBackground 仅从 onConfigurationChanged 调用，导致直入竖屏 galaxyContainer 未建、背景缺失。
            setupBackground()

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
        // 入口圆心已随圆形扩散转场移除（MD 合规：仅 Fade / Scale / Shared Element），
        // 退出改用 Fade + Scale，无需再为"回缩到被点封面"保留圆心。
        setIntent(intent)
        val song = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra("song", Song::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra("song") as? Song
        }
        val clickIndex = intent.getIntExtra("clickIndex", -1)
        radioSourceExtra = intent.getStringExtra("radioSource")
        sourceOptions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableArrayListExtra("sourceOptions", Song::class.java) ?: emptyList()
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableArrayListExtra<Song>("sourceOptions") ?: emptyList()
        }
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
        playSharedCoverTransitionIfNeeded()
    }

    /**
     * 返回键统一注册。
     * 走 AndroidX `onBackPressedDispatcher`：ComponentActivity 在 API 33+ 会自动把框架的
     * `OnBackInvokedDispatcher` 桥接到此处，<33 走传统 `onBackPressed` 分发，
     * 因此**一套回调覆盖全版本**，无需手写 `registerOnBackInvokedCallback` 与版本分支。
     */
    private fun registerBackHandling() {
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() = handleBackNavigation()
            }
        )
    }

    /**
     * 分层返回：逐层收起 overlay / 聚焦态，最后才走自定义转场退出。
     * ⚠️ 不要改回「覆写 onBackPressed()」——manifest 的
     * `android:enableOnBackInvokedCallback="true"` 会让 API 33+ 框架绕过该覆写。
     */
    private fun handleBackNavigation() {
        when {
            // V28: 沉浸式最上层——返回键先退出沉浸，再走原退出链
            isImmersiveActive -> exitImmersive()
            equalizerOverlay?.isShowing() == true -> equalizerOverlay?.hide()
            coverQueueOverlay?.isQueueShowing() == true -> hideCoverQueue()
            isLyricsFocusMode -> collapseLyricsFocus()
            else -> {
                playExitAndFinish()
            }
        }
    }

    @Deprecated("Deprecated in Java")
    // 兜底：个别 OEM / 三方路径仍可能直接触发 onBackPressed，转发到统一入口，避免行为分叉。
    @android.annotation.SuppressLint("MissingSuperCall")
    override fun onBackPressed() = handleBackNavigation()

    /**
     * 播放页退出转场。
     * 退出身份 = **app 内回程封面补间**（全屏封面 morph 回迷你条 / 列表原位），与入场完全对称，
     * 且不依赖系统转场设置（见 [playSharedCoverReturnIfNeeded]）。
     * 补间播完自行 finish；无补间可用（非封面入口 / 位图未就绪 / 减少动效）时直接 finish。
     */
    private fun playExitAndFinish() {
        // 门闩①：退出动画播放期间再次按返回 → 直接忽略，不再叠加第二次导航。
        // （此前无此闸：连按返回会启动第二个 morph + 第二次 finish，页面上出现两条飞行封面。）
        if (exitAnimating) return
        if (!LgaTransitionController.transitionAnimEnabled(this) || LgaMotion.reducedMotion(this)) {
            MfPageTransitions.close(this)
            finish()
            return
        }
        exitAnimating = true

        // ===== 退出编排（2026-09-27 · 整体退场）=====
        // 目标：封面 / 频谱环 / 歌词 / 控制区 / 视频背景 走**同一条时间轴**，
        //       全部播完才执行导航（finish）—— 即"动画结束后再导航"。
        // 旧实现的两个病灶已消除：
        //   ① `galaxyContainer.visibility = INVISIBLE` 立即执行 → 视频背景比封面早 400ms 消失；
        //   ② 除封面外全部静止，morph 一结束整页硬切 → "封面单独飞走、页面瞬间消失"。
        playExitReveal()                       // 非封面内容整体退场（与封面 morph 并行、同时长）
        if (playSharedCoverReturnIfNeeded()) return   // 封面回程 morph 会自行调用 endExitAndFinish()
        // 无回程 morph 可用（非封面入口 / 位图未就绪）：等内容退场播完 + 余量再收尾。
        rootLayout?.postDelayed({ endExitAndFinish() }, MfMotion.D_REVEAL + 40L)
    }

    /**
     * 退出编排的**唯一收尾点**：所有退场动画播完后才真正执行导航。
     *
     * 幂等闸 [exitFinished]：morph 的结束回调与 [playExitAndFinish] 的超时兜底可能都调到这里，
     * 只允许第一到达者真正 finish。
     *
     * 窗口转场交给 [MfPageTransitions.close]，与全 App 导航手感一致 —— 它负责退掉**根底图**
     * （rootLayout 的静态背景 / 窗口背景），露出下层主页；app 内动画负责内容与封面。
     */
    private fun endExitAndFinish() {
        if (exitFinished || isFinishing || isDestroyed) return
        exitFinished = true
        MfPageTransitions.close(this)
        finish()
    }

    /**
     * 退出侧的**非封面内容整体退场** —— [animateSharedNonCoverContent] 的严格镜像（2026-09-27）。
     *
     * 与入场逐项对称：同一时长（[MfMotion.D_REVEAL]）、同一曲线（decelerate）、反向位移（上浮 → 下沉）。
     * 与封面回程 morph **并行启动、同时结束**，因此用户看到的是"整页一起退、封面领着退"，
     * 而不是旧实现的"封面单独飞走、其余原地不动、然后整页硬切"。
     *
     * ⚠️ 刻意**不碰** rootLayout 的整体 alpha：封面回程 morph 的临时 ImageView 是 rootLayout 的子节点，
     * 整体淡出会把它一起淡掉（即"一边飞一边淡"，正是进入侧注释里要避免的双动画叠加）。
     * 根底图改由窗口转场 [endExitAndFinish] 收尾，形成"内容先退、底色后退"的自然纵深。
     */
    private fun playExitReveal() {
        val shift = 10f * resources.displayMetrics.density
        val dur = MfMotion.D_REVEAL.toLong()
        val interp = LgaMotion.decelerate(this)

        // ① 频谱环：渐隐（**不再瞬时 alpha=0**）。封面圆由回程 morph 的飞行 ImageView 于同位置接管，
        //    该 ImageView 挂在 rootLayout 最上层会盖住环内封面圆，故不会出现"两个封面"的重影。
        coverRingView?.let { ring ->
            ring.animate().cancel()
            ring.animate().alpha(0f).setDuration(dur).setInterpolator(interp).start()
        }
        // ② 视频背景：与整体同步淡出（旧代码在此处 `visibility = INVISIBLE`，是"提前消失"的元凶之一）。
        galaxyContainer?.let { gc ->
            gc.animate().cancel()
            gc.animate().alpha(0f).setDuration(dur).setInterpolator(interp).start()
        }
        // ③ 封面气息底图（"玻璃背景"的一部分）：随整体退。
        //    注意字段名是 bgBlurImage（承载 R.id.ivAlbumBg），不是 ivAlbumBg。
        listOfNotNull(bgBlurImage, ivAlbumBgPrev, vinylDiscView).forEach { v ->
            v.animate().cancel()
            v.animate().alpha(0f).setDuration(dur).setInterpolator(interp).start()
        }
        // ④ 主内容块：控制条 → 歌词面板，与入场同序（保持整体感）。
        listOfNotNull(
            findViewById<View>(R.id.bottomBar),
            findViewById<View>(R.id.lyricsPreviewContainer),
            findViewById<View>(R.id.lyricViewX)
        ).forEach { v ->
            v.animate().cancel()
            v.animate().alpha(0f).translationY(shift)
                .setDuration(dur).setInterpolator(interp).start()
        }
        // ⑤ 顶部图标行
        listOfNotNull(btnClose, btnMore, btnLyrics, btnQuality).forEach { v ->
            v.animate().cancel()
            v.animate().alpha(0f).setDuration(dur).setInterpolator(interp).start()
        }
        // ⑥ 标题 / 歌手 / 来源
        listOfNotNull(tvTitle, tvArtist, tvSource).forEach { v ->
            v.animate().cancel()
            v.animate().alpha(0f).translationY(shift)
                .setDuration(dur).setInterpolator(interp).start()
        }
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
            playSharedCoverTransitionIfNeeded()
        } catch (e: Exception) {
            // ponytail: CQ-2——避免"一键吞异常"。onCreate 与旋转复用此方法，失败仍保留进度/状态恢复路径（外层继续跑），
            // 同时打全栈日志便于定位真正故障点（曾误导为"旋转专属"）。
            Logger.e("PlayerActivity", "setupPlayerUI failed (onCreate/rotation)", e)
        }
    }

    /**
     * 列表 / 迷你封面 → 全屏封面 **app 内补间**（不依赖系统转场）。
     *
     * 为什么不用系统共享元素（`makeSceneTransitionAnimation`）：系统转场由 Shell 执行，
     * 吃的是**设备**的 `window/transition_animation_scale`；设备一开「移除动画」就整段消失。
     * app 内补间走 `ValueAnimator`（进程内已被强制缩放=1，见 [com.melodyflow.app.MelodyFlowApp]），
     * **不受设备设置影响**，"同一张封面在连续变化"恒可见。
     *
     * 起点矩形来自 [com.melodyflow.app.anim.SharedCoverBridge]（列表行 / 迷你条在点击瞬间上报的屏幕坐标），
     * 终点是英雄封面 coverRingView 的在屏矩形。补间期间隐藏真实封面，结束还原。
     */
    private fun lerp(a: Float, b: Float, p: Float) = a + (b - a) * p

    /** 进入补间的起点（**屏幕坐标**）。退出时作为回程终点，保证"同一张封面"飞回原位。 */
    private var sharedCoverSrcRect: android.graphics.Rect? = null

    private fun playSharedCoverTransitionIfNeeded() {
        val (url, src) = com.melodyflow.app.anim.SharedCoverBridge.consume()
        val ring = coverRingView ?: return
        if (url.isNullOrBlank() || src == null) return
        sharedCoverSrcRect = android.graphics.Rect(src)
        val startMorph: () -> Unit = {
            ring.post {
                // 终点取「封面圆」的精确矩形，而非整个 coverRingView：
                // View 里封面只占中心 60%（外圈是波形环），用整 View 当终点会让飞入的封面大一圈、
                // 落位瞬间"啪"地缩小 —— 这就是"进播放器那下不平滑"的来源。
                val target = android.graphics.Rect()
                if (!ring.coverCircleBounds(target)) { ring.alpha = 1f; return@post }
                ring.alpha = 0f
                runCoverMorph(url, null, src, target) { ring.alpha = 1f }
            }
        }
        if (sharedEnterPending && !sharedEnterReleased) {
            // 进入转场尚未放行（窗口尚不可见）：**先藏真封面** ——
            // 否则窗口显示的那一帧会在终点位置闪一下「根本没开始飞」的封面；随后挂起 morph，
            // 等 [releaseSharedEnterTransition] 放行后与内容缓入同帧起飞。
            ring.alpha = 0f
            pendingEnterMorph = startMorph
        } else {
            startMorph()
        }
    }

    /**
     * 退出**回程**补间：全屏封面 morph 回进入时的起点（迷你条 / 列表行原位）。
     * 起点位图直接取 [CoverRingView.coverBitmap]（已在屏的那张），不重新联网、不依赖 URL 有效期。
     * @return 是否已接管退出（true 表示调用方不要再 finish，动画结束会自行 finish）。
     */
    private fun playSharedCoverReturnIfNeeded(): Boolean {
        val src = sharedCoverSrcRect ?: return false
        val ring = coverRingView ?: return false
        val bmp = ring.coverBitmap() ?: return false
        // 起点同样取「封面圆」矩形（理由见 playSharedCoverTransitionIfNeeded 的注释）
        val from = android.graphics.Rect()
        if (!ring.coverCircleBounds(from)) return false
        // 注意：这里**不再** `ring.alpha = 0f`（瞬时）。环的隐藏已由 [playExitReveal] 以 D_REVEAL
        // 渐隐承接；若在此瞬时归零，用户列的"频谱环"就会在封面起飞的同一帧突兀消失。
        runCoverMorph(null, bmp, from, src) {
            // ⚠️ 此处**不要**恢复 ring.alpha —— 封面已经"飞回"迷你条/列表原位，
            // 若恢复可见，平台执行 exit 淡出的那 ~200ms 里封面会弹回全屏原位，
            // 把"同一张封面连续飞回去"打断（实测：飞完约 200ms 内可见封面回到全屏位，再整体淡出）。
            // 补间播完 → 整体退场已到时间轴末端 → 由门闩执行导航（"动画结束后再导航"）。
            if (!isFinishing) endExitAndFinish()
        }
        return true
    }

    /**
     * 通用封面补间：一张瞬时圆形封面从 [startRect] 插值到 [endRect]（均为**屏幕坐标**）。
     * IV 基准尺寸取两端较大者 —— 避免小图被放大成糊图。
     */
    private fun runCoverMorph(
        url: String?,
        bmp: android.graphics.Bitmap?,
        startRect: android.graphics.Rect,
        endRect: android.graphics.Rect,
        onEnd: (() -> Unit)? = null
    ) {
        val root = rootLayout as? ViewGroup ?: run { onEnd?.invoke(); return }
        val bw = maxOf(startRect.width(), endRect.width()).coerceAtLeast(1)
        val bh = maxOf(startRect.height(), endRect.height()).coerceAtLeast(1)
        val rootLoc = IntArray(2); root.getLocationOnScreen(rootLoc)
        val iv = android.widget.ImageView(this)
        iv.scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
        iv.clipToOutline = true
        iv.outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(view: android.view.View, outline: android.graphics.Outline) {
                outline.setOval(0, 0, view.width, view.height)
            }
        }
        // 用 ViewGroup.LayoutParams（无 margin）——rootLayout 是 ConstraintLayout，
        // FrameLayout.LayoutParams 的 margin 会被丢弃；位置完全由 pivot + translation 决定。
        root.addView(iv, android.view.ViewGroup.LayoutParams(bw, bh))
        if (bmp != null) {
            iv.setImageBitmap(bmp)
        } else if (!url.isNullOrBlank()) {
            com.bumptech.glide.Glide.with(this)
                .load(url)
                .placeholder(R.drawable.ic_music_note)
                .error(R.drawable.ic_music_note)
                .centerCrop()
                .into(iv)
        }
        val pivotX = bw / 2f; val pivotY = bh / 2f
        iv.pivotX = pivotX; iv.pivotY = pivotY
        // 等比缩放以"覆盖"目标矩形（min 取法 → 短边贴合，长边溢出被圆裁切吃掉）
        fun scaleOf(r: android.graphics.Rect) =
            (r.width().toFloat() / bw).coerceAtMost(r.height().toFloat() / bh)
        fun transX(r: android.graphics.Rect) = ((r.left - rootLoc[0]) + r.width() / 2f) - pivotX
        fun transY(r: android.graphics.Rect) = ((r.top - rootLoc[1]) + r.height() / 2f) - pivotY
        val s0 = scaleOf(startRect); val s1 = scaleOf(endRect)
        val x0 = transX(startRect); val x1 = transX(endRect)
        val y0 = transY(startRect); val y1 = transY(endRect)
        iv.scaleX = s0; iv.scaleY = s0
        iv.translationX = x0; iv.translationY = y0
        val anim = android.animation.ValueAnimator.ofFloat(0f, 1f)
        anim.duration = MfMotion.D_REVEAL.toLong()
        // 曲线走统一令牌（= res/interpolator/lga_ease_decelerate，cubic-bezier(.05,.7,.1,1)），
        // 不再就地 new 一个 PathInterpolator —— 原地字面量正是"第 N 套平行动效源"的来源。
        anim.interpolator = LgaMotion.decelerate(this)
        anim.addUpdateListener { a ->
            val p = a.animatedValue as Float
            val sc = lerp(s0, s1, p)
            iv.scaleX = sc; iv.scaleY = sc
            iv.translationX = lerp(x0, x1, p)
            iv.translationY = lerp(y0, y1, p)
        }
        anim.addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: android.animation.Animator) {
                root.removeView(iv); onEnd?.invoke()
            }
            override fun onAnimationCancel(animation: android.animation.Animator) {
                root.removeView(iv); onEnd?.invoke()
            }
        })
        anim.start()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)

        // Update background for dark/light mode switch
        BackgroundManager.updateForDarkMode(this)

        // ponytail: 防御性清理——setContentView 会销毁旧 View 树，必须先停掉所有旧回调/动画
        handler.removeCallbacks(updateProgressRunnable)
        listOfNotNull(
            lyricViewX,
            tvControlTime, ivControlCover, tvControlTitle, tvControlArtist
        ).forEach { it.animate().cancel() }
        listOf(tvTitle, tvArtist).forEach { it.animate().cancel() }

        // 保存当前歌词模式状态，切换布局后恢复
        val wasLyricsFocusMode = isLyricsFocusMode
        // 旋转前先同步歌词加载标记，使 setupPlayerUI→setupBackground→applyVideoModeUi 能正确决定 lyricViewX 显隐
        lyricLoaded = lyricsList.isNotEmpty()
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
        // V3: 旋转重建后把已加载歌词重新喂入 lyricViewX（新 View 无数据会空白/不滚动/不高亮）
        reapplyLyricViews()
        // 旋转后重新绑定音频馈送，确保新 inflate 的波形/封面环持续收到 PCM（避免底部音频条变直线）
        bindAudioFeeds()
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
        // 沉浸歌词的排队任务同样必须在这里清掉：它们持有 Activity 引用，
        // 且会往 RecyclerView 上发滚动指令，页面销毁后不应再跑。
        immLyricUserScrolling = false
        cancelPendingImmersiveLyricJump()
        handler.removeCallbacks(updateProgressRunnable)
        stateFlowObserverJob?.cancel()
        queueObserverJob?.cancel()
        // 鸣潮视频背景：销毁前显式 release MediaPlayer（destroyed 标记防 prepareAsync 回调竞态），
        // 必须在 super 拆 View 树前调用，避免 onSurfaceTextureDestroyed 重复 release 阻塞主线程。
        (backgroundView as? com.melodyflow.app.ui.view.VideoBackgroundView)?.releaseForDestroy()
        backgroundView = null
        galaxyContainer?.removeAllViews()
        galaxyContainer = null
        coverQueueOverlay?.detach()
        coverQueueOverlay = null
        equalizerOverlay?.detach()
        equalizerOverlay = null
        if (serviceBound) {
            com.melodyflow.app.audio.PcmSource.clear()  // 撤销波形订阅，防持 Activity 泄漏
            // 引擎引用计数**不在此归还**：acquire 已在 onStart、release 已在 onStop 成对完成。
            // 历史上这里多 release 一次，会把 refCount 打到 0 并 stop() 引擎，而玻璃壳仍 resumed，
            // 导致「进过一次播放页再返回 → 动态背景/频谱条静默失效」。见 MfMotion 报告 BUG-VIZ-01。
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
        // 2026-09-29：兜底——非沉浸态必须确保系统栏可见+根布局吃 inset。旋转重建等场景
        // 沉浸态字段会重置为 false，若不恢复，会卡在「无栏/异形挖孔」的白边白屏态。
        if (!isImmersiveActive) {
            showSystemBarsAfterImmersive()
            // 旋转重建等场景若残留 FLAG_LAYOUT_NO_LIMITS，一并清掉（正常窗口边界）
            window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS)
            // padding 不在此还原：新实例由 insets 派发自动重算，只有 exitImmersive 按备份还原
        }
        // 2026-09-26 字体拆分：从设置页改完「歌词字体」（族/字号/颜色/字重）返回播放页时，
        // 让歌词立即套用新样式，不必等下次切歌。
        // 2026-09-27 补齐：四个歌词渲染面必须一起刷新，此前只刷了 rvLyricsFocus 一个，
        // 另外三个（横屏预览 / 内嵌 LyricViewX / 沉浸式歌词）留在旧字体上 → 用户看到"字体不一致/回退"。
        if (::lyricsFocusAdapter.isInitialized) {
            runCatching { lyricsFocusAdapter.applyStyle() }
        }
        if (::lyricsPreviewAdapter.isInitialized) {
            runCatching { lyricsPreviewAdapter.applyStyle() }
        }
        runCatching { applyLyricTypeface() }
        (application as? com.melodyflow.app.MelodyFlowApp)?.onActivityResumed(this)
        // 鸣潮视频背景：回前台续播（仅 prepared 后生效，VideoBackgroundView 内部有状态守卫）
        (backgroundView as? com.melodyflow.app.ui.view.VideoBackgroundView)?.onActivityResume()
        BackgroundManager.applyIfPending(this)
        updateBackgroundOverlayVisibility()
        handler.post(updateProgressRunnable)

        // ponytail: 波形经 PcmSource 总线喂入（真实 PCM）；前台订阅、后台撤销
        // V28: 沉浸式打开时汇点复用——同一块 PCM 同时喂波形与沉浸频谱（单订阅者总线多路分发）
        // 统一走 bindAudioFeeds()（读取字段而非捕获局部变量），旋转重建后重绑也不会指向已销毁的旧 View
        bindAudioFeeds()

        // FEAT：音乐能量引擎的 acquire/release 已移至 onStart/onStop（框架保证成对），
        // 此处不再自行 acquire，避免与 onPause/onDestroy 的 release 次数错配。见 BUG-VIZ-01。

        // 歌词兜底：回前台时若歌词视图未显示但已有歌词数据，立即重显；
        // 若完全无歌词且当前歌无在途请求，则补一次加载。修复「退出迷你播放器再回来歌词消失」。
        val curSong = currentSong
        if (curSong != null) {
            if (lyricsList.isNotEmpty() && lyricViewX?.visibility != View.VISIBLE) {
                reapplyLyricViews()
            } else if (lyricsList.isEmpty() && lyricViewX?.visibility != View.VISIBLE
                && !lyricsInFlight.contains(curSong.id)) {
                loadLyrics(curSong)
            }
        }

        // A1: 播放页入场（MD 合规：仅 Fade / Scale / Shared Element）。
        // 移除原圆形扩散 + 水波纹涟漪（属被 MD 禁止的"第 4 类转场 + 粒子装饰"）。
        // 入场动画的**责任划分**（关键：三者若都作用于封面会叠加成三重动画）：
        //   · 封面        → 系统共享元素 morph（onCreate 的 sharedElementEnterTransition）；
        //   · 非封面内容   → 框架 window.enterTransition = Fade（已在 onCreate exclude 封面 transitionName）；
        //   · 本处只负责   → 视频背景解码编排 + 文字错峰浮现。
        // 因此**不再对 rootLayout 整体 alpha/scale**：共享元素入口若再整体淡入，封面会「一边 morph 一边淡出」。
        // 仅非共享元素入口（通知栏/深链，无共享元素可用）才补一次 Fade + Scale(0.96→1.0) 作为页面身份。
        if (shouldPlayEnterReveal) {
            shouldPlayEnterReveal = false
            val shared = intent.getBooleanExtra(MfPageTransitions.EXTRA_SHARED_ENTER, false)
            rootLayout?.post {
                rootLayout?.let { rv ->
                    // 转场性能编排：鸣潮视频背景转场期间暂停解码，避免 TextureView 被重采样掉帧；
                    // 转场结束后 revealVideoAfterTransition 淡入恢复并续播。
                    (backgroundView as? com.melodyflow.app.ui.view.VideoBackgroundView)?.onActivityPause()
                    galaxyContainer?.visibility = View.VISIBLE
                    galaxyContainer?.alpha = 0f
                    // 入场「揭示」主体（显式标 Unit：尾句 postDelayed 返回 Boolean，需收敛类型）。
                    // 必须与封面 morph 同帧启动，否则又是一次"内容先跑完、封面单独飞"。
                    val reveal: () -> Unit = {
                        if (!shared) {
                            // 非共享元素入口：整页 Fade + Scale 入场（硬件层合成，alpha/scale 只做单张纹理合成）
                            rv.setLayerType(View.LAYER_TYPE_HARDWARE, null)
                            rv.alpha = 0f; rv.scaleX = 0.96f; rv.scaleY = 0.96f
                            rv.animate().alpha(1f).scaleX(1f).scaleY(1f)
                                .setDuration(MfMotion.D_REVEAL.toLong())
                                .setInterpolator(LgaMotion.emphasized(this@PlayerActivity))
                                .withEndAction { rv.setLayerType(View.LAYER_TYPE_NONE, null) }.start()
                        } else {
                            // 共享元素入口（迷你条 / 列表行 → 播放页）：非封面内容补一次与封面同档的缓入。
                            // 不加这段的话，除封面外的一切都在 0ms 内"实底砸出"——用户观感即
                            // "从迷你条进来特别快、很突兀"（2026-09-25 用户反馈）。
                            animateSharedNonCoverContent()
                        }
                        animateStaggerText()
                        // 视频恢复统一挂在转场时间轴末端（共享元素 morph 与框架 Fade 同为 D_REVEAL 档）
                        rv.postDelayed({
                            if (isFinishing || isDestroyed) return@postDelayed
                            (backgroundView as? com.melodyflow.app.ui.view.VideoBackgroundView)?.onActivityResume()
                            revealVideoAfterTransition()
                        }, MfMotion.D_REVEAL.toLong())
                    }
                    // 共享元素入口且窗口仍被 postpone → 揭示挂到放行队列，与封面 morph 同帧起飞；
                    // 否则（非共享入口 / 已放行）立即播放，保持原行为。
                    if (shared && sharedEnterPending && !sharedEnterReleased) {
                        // 内容初值必须在窗口可见**之前**落地（否则会先露出终态一帧、再突降归零 = 闪烁）；
                        // 动画本体挂起，等放行后与封面 morph 同帧启动。
                        prepareSharedNonCoverContent()
                        prepareStaggerText()
                        pendingEnterReveal = reveal
                    } else {
                        reveal()
                    }
                }
            }
        }
    }

    /**
     * 转场结束后恢复视频背景：淡入 galaxyContainer 并继续播放。
     * 转场期间为避免 TextureView 被 scale 每帧重采样掉帧，视频保持 INVISIBLE 且暂停解码。
     */
    /**
     * 统一绑定音频馈送：把 PcmSource 单订阅者总线节流后分发到当前有效的封面环。
     * 旋转重建后只需再次调用本方法即可让新 inflate 的 View 立即接管 PCM，旧 View 自动失活。
     */
    private fun bindAudioFeeds() {
        val ring = coverRingView
        val viz = immViz
        // PERF：PCM 总线节流到 ~33ms（≈30fps）仅喂封面环，降低 CPU/GPU 占用、延长续航。
        // 沉浸态下同时把同一份 PCM 喂给贴底频谱（不额外订阅，复用单订阅者总线）。
        var lastFeedMs = 0L
        com.melodyflow.app.audio.PcmSource.listener = listener@{ data ->
            val now = System.currentTimeMillis()
            if (now - lastFeedMs < 33L) return@listener
            lastFeedMs = now
            ring?.feedPcmData(data)
            if (isImmersiveActive) viz?.feedPcmData(data)
        }
    }

    private fun revealVideoAfterTransition() {
        val container = galaxyContainer ?: return
        container.alpha = 0f
        container.visibility = View.VISIBLE
        container.animate().alpha(1f).setDuration(LgaMotion.DUR_MEDIUM)
            .setInterpolator(LgaMotion.decelerate(this))
            .start()
    }

    /**
     * 文字错峰入场的**初值**（透明 + 下移 8dp）。
     * ⚠️ 必须与动画启动分离（见 [animateStaggerText]）：共享元素进入时窗口被 postpone，
     * 初值要在**窗口可见之前**落地 —— 否则内容会先以 alpha=1 露出一帧，
     * 等放行后再被突降到 0 重新淡入 = 一次可见的闪烁。
     */
    private fun prepareStaggerText() {
        val shift = 8f * resources.displayMetrics.density
        listOfNotNull(tvTitle, tvArtist, tvSource).forEach { v ->
            v.alpha = 0f
            v.translationY = shift
        }
    }

    /**
     * 入场文字错峰淡入（MD §PLAYER TRANSITION：Text staggered fade）—— **动画段**。
     * 标题 / 歌手 / 来源依次轻微上移 + 淡入，营造"信息逐层浮现"的层次，而非整体硬切。
     * 在 galaxyContainer 整体淡入之上叠加，三层文字各自错峰（间隔 70ms）。
     * 放行后调用；内部重设初值，故可独立调用（初值提前落地见 [prepareStaggerText]）。
     */
    private fun animateStaggerText() {
        val targets = listOfNotNull(tvTitle, tvArtist, tvSource)
        if (targets.isEmpty()) return
        val shift = 8f * resources.displayMetrics.density
        targets.forEachIndexed { i, v ->
            v.alpha = 0f
            v.translationY = shift
            v.animate().alpha(1f).translationY(0f)
                .setStartDelay((i * 70L))
                .setDuration(MfMotion.D_FAST.toLong())
                .setInterpolator(LgaMotion.decelerate(this))
                .start()
        }
    }

    /**
     * 共享入口非封面内容的**初值**（alpha=0 + 下移 10dp）。
     * ⚠️ 与动画启动分离的原因同 [prepareStaggerText]：初值必须先于窗口可见落地，
     * 否则会"先以终态可见一帧 → 突降归零 → 再淡入"，反而制造一次闪烁。
     */
    private fun prepareSharedNonCoverContent() {
        val shift = 10f * resources.displayMetrics.density
        listOfNotNull(
            findViewById<View>(R.id.bottomBar),
            findViewById<View>(R.id.lyricsPreviewContainer),
            findViewById<View>(R.id.lyricViewX)
        ).forEach { v ->
            v.alpha = 0f
            v.translationY = shift
        }
        listOfNotNull(btnClose, btnMore, btnLyrics, btnQuality).forEach { v ->
            v.alpha = 0f
        }
    }

    /**
     * 共享元素入口的**非封面内容缓入**（2026-09-25；2026-09-27 拆出动画段）—— **动画段**。
     *
     * 背景：共享入口把 `window.enterTransition` 压成 **1ms** —— 那是为了向平台声明"本页自带上场动画"，
     * 防止平台自行叠加默认窗口交叉淡入、把封面 morph 冲淡（见 onCreate 转场设置处的长注释）。
     * 副作用是**除封面之外的一切**（底部控制条 / 歌词面板 / 顶部图标）都在 0ms 内"实底砸出"，
     * 只有那一张封面在 400ms 里飞行 —— 用户观感就是"从迷你条进来特别快、很突兀"。
     *
     * 修法：给这些非封面元素补一次与封面**同档**（[MfMotion.D_REVEAL]）的淡入 + 轻微上移，并按 60ms
     * 级错峰，让"封面飞行"与"内容浮现"落在同一条时间轴上。刻意**不碰** ivAlbumBg / scrim 这类
     * 自带固定 alpha 的图层（对它们写 alpha=1 会破坏设计好的透明层次）。
     *
     * 本函数只负责**动画段**；初值由 [prepareSharedNonCoverContent] 在窗口可见前预置。
     */
    private fun animateSharedNonCoverContent() {
        val shift = 10f * resources.displayMetrics.density
        val dur = MfMotion.D_REVEAL.toLong()
        val interp = LgaMotion.decelerate(this)
        // 主内容块：底部控制条 → 歌词面板（横屏 lyricsPreviewContainer / 竖屏 lyricViewX），依次 60ms 错峰
        listOfNotNull(
            findViewById<View>(R.id.bottomBar),
            findViewById<View>(R.id.lyricsPreviewContainer),
            findViewById<View>(R.id.lyricViewX)
        ).forEachIndexed { i, v ->
            v.animate().cancel()
            v.alpha = 0f
            v.translationY = shift
            v.animate().alpha(1f).translationY(0f)
                .setStartDelay(i * 60L)
                .setDuration(dur)
                .setInterpolator(interp)
                .start()
        }
        // 顶部图标行：稍早于内容块浮现，避免"图标已经在那、控制条还在往上浮"的割裂
        listOfNotNull(btnClose, btnMore, btnLyrics, btnQuality).forEachIndexed { i, v ->
            v.animate().cancel()
            v.alpha = 0f
            v.animate().alpha(1f)
                .setStartDelay(40L + i * 40L)
                .setDuration(dur)
                .setInterpolator(interp)
                .start()
        }
    }

    // F-01: 退到后台(完全不可见)时释放视频解码缓冲区，Native Heap 回落；回前台 onResume 自动重建续播。
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            // 视频背景已在 onPause 暂停解码（onActivityPause）；UI 隐藏后 TextureView 缓冲由系统回收
        }
    }

    override fun onPause() {
        super.onPause()
        (application as? com.melodyflow.app.MelodyFlowApp)?.onActivityPaused(this)
        // 鸣潮视频背景：退后台暂停解码，回前台 onResume 续播
        (backgroundView as? com.melodyflow.app.ui.view.VideoBackgroundView)?.onActivityPause()
        handler.removeCallbacks(updateProgressRunnable)
        // ponytail: 关闭"更多"对话框，防止切到其他 Activity（如一起听歌）后对话框浮在上层误触
        moreDialog?.dismiss()
        moreDialog = null
        // ponytail: 退后台时撤销波形订阅（后台零分配，避免抢占兄弟页面订阅）
        com.melodyflow.app.audio.PcmSource.clear()
        // 引擎引用计数不在此归还：与 onStart 的 acquire 成对的是 onStop，改由 onStop 收口。
    }

    // ---- 音乐能量引擎引用计数：统一与 onStart/onStop 配对（框架保证二者严格成对）----
    // onResume/onPause 会在「被对话框或透明页覆盖」时多触发，用它做配对会漏减或超减；
    // 历史 bug：onResume(+1) + onPause(-1) + onDestroy(-1) → 每进一次播放页净 -1，
    // 会把引擎 refCount 打到 0 并 stop()，令玻璃壳的动态背景/频谱条静默失效（BUG-VIZ-01）。
    override fun onStart() {
        super.onStart()
    }

    override fun onStop() {
        super.onStop()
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
        // 2026-09-25：横屏改回「封面取色 / 平铺模糊」背景（用户指令）；竖屏维持原观感。
        // 仅当用户自定义了背景图/渐变时才隐藏，否则两向都展示封面模糊底。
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
        // 统一按压弹道：图标档物理弹簧（可中断），全 App 同一手感（B 动效重建）
        LgaMotion.attachPressIcon(btnClose, btnFavorite, btnComments, btnLyrics, btnMore)
        btnQuality = findViewById(R.id.btnQuality)
        btnQuality?.setOnClickListener { showQualitySwitchDialog() }
        coverRingView = findViewById(R.id.coverRingView)
        // B4 · L2 共享元素终点：与 GlassHomeActivity 的 mini 封面锚点同名，
        // 系统据此把锚点 bounds/内容 morph 到全屏封面（res/transition/shared_cover.xml）。
        coverRingView?.transitionName = MfPageTransitions.TRANSITION_NAME_COVER
        btnPlayMode = findViewById(R.id.btnPlayMode)
        btnPrevious = findViewById(R.id.btnPrevious)
        btnPlayPause = findViewById(R.id.btnPlayPause)
        btnNext = findViewById(R.id.btnNext)
        btnPlaylist = findViewById(R.id.btnPlaylist)

        tvTitle = findViewById(R.id.tvTitle)
        tvArtist = findViewById(R.id.tvArtist)
        tvSource = findViewById(R.id.tvSource)
        tvSource?.setOnClickListener { showSourceSwitchDialog() }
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
        // 新拟物改版：ivControlCover/ivControlCoverPrev/tvControlTitle/tvControlArtist 已随旧底栏删除，
        // R.id 不存在，不再 findViewById；字段保留 nullable 兼容既有引用
        ivAlbumBgPrev = findViewById(R.id.ivAlbumBgPrev)
        tvControlTime = findViewById(R.id.tvControlTime)
        // V1: 银河粒子壁纸（竖横屏都有）
        galaxyContainer = findViewById(R.id.galaxyView)
        // 旋转/重建布局后旧背景 View 已脱离视图树（旋转不重建 Activity，仅重 setContentView），
        // 必须作废旧引用，让 setupBackground 重新创建背景——否则 existing 非 null 会跳过重建，旋转后背景消失。
        // 旧 TextureView 拆树时 onSurfaceTextureDestroyed 自动 release MediaPlayer。
        backgroundView = null
        setupBackground()
        // V21: 叠加透明 SeekBar（可拖动）
        seekBarProgress = findViewById(R.id.seekBarProgress)
        // 2026-09-26: 流星进度条（显示层）
        meteorProgress = findViewById(R.id.meteorProgress)
        // V14: 旋转转场目标
        rootLayout = findViewById(R.id.rootLayout)
        // 封面模糊背景（ivAlbumBg 在 galaxyView 之下，scale(1.4) 覆盖边缘）
        bgBlurImage = findViewById(R.id.ivAlbumBg)
        updateBackgroundOverlayVisibility()

        // Lyrics preview（landscape 走 rvLyricsPreview/tvNoLyricsPreview；V13 起仅保留字段 null 安全跳过）
        // V28.1：横屏右列改横版逐行歌词，重新接上 RecyclerView
        rvLyricsPreview = findViewById(R.id.rvLyricsPreview)
        tvNoLyricsPreview = findViewById(R.id.tvNoLyricsPreview)
        // V3: 内嵌新拟物歌词 — LyricViewX（竖屏/横屏布局同 id，横屏为 null 安全跳过）
        lyricViewX = findViewById(R.id.lyricViewX)
        lyricViewX?.let { lv ->
            // 纯白底（2026-09-29）：普通行中灰、当前行品牌紫；字号按 dp 换算 px
            val density = resources.displayMetrics.density
            lv.setNormalColor(ContextCompat.getColor(this, R.color.player_ink_lyric))
            lv.setCurrentColor(ContextCompat.getColor(this, R.color.player_accent))
            lv.setNormalTextSize(16f * density)
            lv.setCurrentTextSize(19f * density)
            lv.setLabel("暂无歌词")
            // 2026-09-27 修复"歌词字体回退"：内嵌歌词此前**完全没接**用户「歌词字体」，
            // 永远渲染 LyricViewX 的库默认字体。库确实提供 setLyricTypeface（已对 1.3.1 字节码核实）。
            lv.setLyricTypeface(com.melodyflow.app.util.LyricStyleManager.getLyricTypeface())
        }
        // ponytail: 黑胶唱片 — 绑定并接入双击唤起播放队列
        vinylDiscView = findViewById(R.id.vinylDiscView)
        // ponytail: Phase7-2 黑胶改 hero-cover 大封面。字段/引用保留（避免大面积重构），运行时隐藏黑胶盘，hero 接管封面展示。
        // V28 横屏重设计：横屏左列以旋转黑胶为主角（定稿原型），hero-cover 是竖屏专属 → 仅竖屏隐藏黑胶。
        if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) {
            vinylDiscView?.visibility = View.VISIBLE
        } else {
            vinylDiscView?.visibility = View.GONE
        }

        // Lyrics overlay views (fullscreen)
        lyricsFocusOverlay = findViewById(R.id.lyricsFocusOverlay)
        btnCloseLyrics = findViewById(R.id.btnCloseLyrics)
        rvLyricsFocus = findViewById(R.id.rvLyricsFocus)
        tvNoLyricsFocus = findViewById(R.id.tvNoLyricsFocus)
        // V29: 主播放页内联无词提示（横屏布局若无此 ID 返回 null 安全跳过）
        tvNoLyricsInline = findViewById(R.id.tvNoLyricsInline)
        // V9: 沉浸式玻璃歌词 header（横屏布局无此 ID，返回 null 安全跳过）
        lyricsBgBlur = findViewById(R.id.lyricsBgBlur)
        lyricsMiniCover = findViewById(R.id.lyricsMiniCover)
        lyricsMiniTitle = findViewById(R.id.lyricsMiniTitle)
        lyricsMiniArtist = findViewById(R.id.lyricsMiniArtist)
        btnLyricFont = findViewById(R.id.btnLyricFont)

        // ==================================================================
        // V28 沉浸式覆盖层绑定（仅横屏布局有这些 ID；竖屏 findViewById 全 null 安全跳过）
        // ==================================================================
        immersiveOverlay = findViewById(R.id.immersiveOverlay)
        immMetaView = findViewById(R.id.immTopLeft)
        immDisc = findViewById(R.id.immDisc)
        // 沉浸歌词滚动列表（横屏专属；竖屏 find 返回 null，此处全部 null-safe）
        rvImmLyrics = findViewById(R.id.rvImmLyrics)
        // ⚠️ 必须关掉 ItemAnimator。默认 DefaultItemAnimator 在 notifyItemChanged 时会
        // `oldHolder.itemView.setAlpha(0)` 并跑自己的 change 动画，与 adapter 内部给当前行做的
        // 「alpha 0→1 淡入」互相取消/覆盖 → 当前行最终停在 alpha=0，**整行不可见**
        //（实测：日志每次 bind CURRENT 都正常，但截图上当前行是一片空白）。
        // 沉浸歌词的视觉完全由 ImmersiveLyricAdapter 自己控，不需要 RecyclerView 的项动画。
        rvImmLyrics?.itemAnimator = null
        // 让**首行与末行也能滚到可视区正中**（歌中段的当前行位置不受影响，见 applyImmersiveLyricEdgePadding）。
        // ⚠️ 必须 post 到布局结束之后再做：直接在 onLayoutChange 里 setPadding 会调 requestLayout，
        // 而此时正处于布局过程中，RecyclerView.requestLayout 会把它记成 mLayoutWasDefered 而不再补跑，
        // 结果是 padding 值变了、子视图仍按旧 padding 排布（实测：日志显示 pad=405 已设，首行却仍在顶部）。
        rvImmLyrics?.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            // 只在**高度真的变了**时重算：沉浸态的频谱/装饰动画会让本视图频繁重排，
            // 不判高就会每秒 post 一次（虽然会被下面的等值 guard 短路，但白产生垃圾）。
            if (bottom - top != oldBottom - oldTop) rvImmLyrics?.post { applyImmersiveLyricEdgePadding() }
        }
        immLyricAdapter = com.melodyflow.app.adapter.ImmersiveLyricAdapter(this).also { adapter ->
            rvImmLyrics?.adapter = adapter
            rvImmLyrics?.layoutManager = androidx.recyclerview.widget.LinearLayoutManager(this)
            // 只有**真实手指触摸**才算"用户在滚动"。
            // ⚠️ 不能用 OnScrollListener 的 SCROLL_STATE_SETTLING 判断：平滑滚动本身就是 SETTLING，
            // 会把自动跟随误判成用户操作，而 IDLE 时的"补偿再滚"又立刻把它推回 SETTLING ——
            // 于是 immLyricUserScrolling 长期为 true，updateImmersiveLyric 的滚动分支被永久跳过，
            // 实测表现为「歌词列表不再跟随、当前行越飘越靠下」（22:05 日志定位）。
            rvImmLyrics?.addOnItemTouchListener(
                object : androidx.recyclerview.widget.RecyclerView.SimpleOnItemTouchListener() {
                    override fun onInterceptTouchEvent(
                        rv: androidx.recyclerview.widget.RecyclerView,
                        e: android.view.MotionEvent
                    ): Boolean {
                        when (e.actionMasked) {
                            android.view.MotionEvent.ACTION_DOWN -> {
                                immLyricUserScrolling = true
                                // 手指接手 → 后续定位不再享受"无动画"特权，一律按平滑滚动走
                                immLyricNeedsInstantJump = false
                                // 手指一按下就掐掉正在排队的"无动画对中"，否则它会在本次拖动途中触发，
                                // 把列表从指下拽走。
                                cancelPendingImmersiveLyricJump()
                            }
                            android.view.MotionEvent.ACTION_UP,
                            android.view.MotionEvent.ACTION_CANCEL -> {
                                // 松手后不再单独排"拉回中心"的任务：进度心跳（200ms 一次）里的
                                // ensureImmersiveLyricCentered 会在惯性滚停（IDLE）后自动把当前行拉回
                                // 正中。少一条并行路径 = 少一处"两条代码抢同一个滚动"的机会。
                                immLyricUserScrolling = false
                            }
                        }
                        return false // 不拦截，RecyclerView 照常处理手势
                    }
                }
            )
        }
        // ⚠️ 定行高必须放在 adapter 创建**之后**：applyImmersiveLyricEdgePadding 要把算出的行高
        // 注入 ImmersiveLyricAdapter（setLineHeight），adapter 还没建时调用会整条落空，
        // 之后视口高度不再变化 → layoutChange 不再触发 → 行高永远停在 XML 兜底的 46dp（= 满屏 11 行）。
        rvImmLyrics?.post { applyImmersiveLyricEdgePadding() }
        immTitle = findViewById(R.id.immTitle)
        immArtist = findViewById(R.id.immArtist)
        immPlayPause = findViewById(R.id.immPlayPause)
        immPlayModeBtn = findViewById(R.id.immPlayMode)
        // 2026-09-29 恢复：沉浸背景层 + 贴底频谱（横屏专属，竖屏 find 返回 null 自动跳过）
        immBackdrop = findViewById(R.id.immBackdrop)
        immViz = findViewById(R.id.immViz)
        findViewById<TextView?>(R.id.btnImmersive)?.setOnClickListener { enterImmersive() }
        findViewById<View?>(R.id.btnExitImmersive)?.setOnClickListener { exitImmersive() }
        // 沉浸式迷你控制条：复用主控制条的动作（performClick 保持单一行为真源）
        findViewById<View?>(R.id.immPrev)?.setOnClickListener { btnPrevious.performClick() }
        findViewById<View?>(R.id.immNext)?.setOnClickListener { btnNext.performClick() }
        findViewById<View?>(R.id.immPlaylist)?.setOnClickListener { btnPlaylist.performClick() }
        immPlayModeBtn?.setOnClickListener { btnPlayMode.performClick() }
        immPlayPause?.setOnClickListener { togglePlayPause() }
        // V28: 横竖旋转重建后若此前处于沉浸式，直接恢复覆盖层（无动画，避免卡在"已激活但不可见"）
        if (isImmersiveActive) {
            immersiveOverlay?.visibility = View.VISIBLE
            immersiveOverlay?.alpha = 1f
            immersiveOverlay?.translationX = 0f
            applyImmersiveTextColors()
            updateImmersiveLyric()
        }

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
        // ponytail: 黑胶唱片同样支持双击唤起播放队列（隐藏后 galaxyContainer 空白区仍可双唤起）
        vinylDiscView?.setOnClickListener(doubleTapListener)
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
            lyricViewX,
            vinylDiscView,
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

    /** 切歌时更新标题/歌手/底栏封面并触发多彩取色。 */
    private fun updateCoverView(song: Song) {
        // ponytail: 防止 Activity 销毁后 Glide 加载崩溃
        if (isDestroyed) return
        tvTitle.text = song.name
        tvArtist.text = song.artist
        updateSourcePill(song)
        updateQualityButton(song)
        // V28: 沉浸式左下歌曲信息同步
        immTitle?.text = song.name
        immArtist?.text = song.artist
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
            ivControlCover?.setImageResource(R.drawable.ic_music_note)
            immBackdrop?.setCoverBitmap(null)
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
                                        // 2026-09-29：底图改纯白后，封面气息不能再"压暗"（压暗叠白底 = 一层灰脏水，
                                        // 实测整页从 #FFFFFF 掉到 #E1E1E1）。改为**向白提亮**的极淡气息，
                                        // 只保留一丝封面配色倾向，页面主体仍为干净纯白。
                                        com.melodyflow.app.util.BlurUtil.blurCoverToWhite(bmp, sampleSize = 8, tint = 0.86f, saturation = 1.35f)
                                    }
                                    bgImage.setImageBitmap(blurred)
                                    // 2026-09-29：底图改纯白后，封面气息统一压到极淡 0.12（横竖同值），
                                    // 只留一丝配色氛围，不再有"封面模糊铺满"的花哨感。
                                    val bgTargetAlpha = 0.12f
                                    ivAlbumBgPrev?.let { prev ->
                                        bgBlurImage?.drawable?.let { oldDrawable ->
                                            prev.setImageDrawable(oldDrawable)
                                            prev.visibility = View.VISIBLE
                                            prev.alpha = bgTargetAlpha
                                        }
                                        bgImage.alpha = 0f
                                        bgImage.animate().alpha(bgTargetAlpha).setDuration(MfMotion.D_CROSSFADE_LARGE.toLong()).setInterpolator(LgaMotion.decelerate(this@PlayerActivity)).start()
                                        prev.animate().alpha(0f).setDuration(MfMotion.D_CROSSFADE_LARGE.toLong()).setInterpolator(LgaMotion.decelerate(this@PlayerActivity)).withEndAction {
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
                        .override(coverDecodeBound, coverDecodeBound)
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
                iv.animate().alpha(1f).setDuration(LgaMotion.DUR_SLOW).setInterpolator(LgaMotion.decelerate(this@PlayerActivity)).start()
                ivControlCoverPrev?.animate()?.alpha(0f)?.setDuration(LgaMotion.DUR_SLOW)?.setInterpolator(LgaMotion.decelerate(this@PlayerActivity))?.withEndAction {
                    ivControlCoverPrev?.visibility = View.GONE
                }?.start()
            }

            // ponytail: 顶部圆形封面（heroCover）已删除——底部控制栏已展示封面，圆圈纯属摆设。
            // 取色由下方 galaxyCoverTarget 独立 Glide 加载 coverUrl 触发，与封面 UI 无关，删除后照常工作。

            // V15: 封面恢复 — 圆形清晰封面 + 进度环（歌词居中叠加在封面之上）
            // V28.1：不再依赖 backgroundView 非空——横屏纯色背景（无 backgroundView）时
            // 黑胶盘、沉浸式封面切片、全局色彩渗透都依赖这条加载链，必须照常执行。
            run {
                galaxyCoverTarget?.let { Glide.with(applicationContext).clear(it) }
                galaxyCoverTarget = object : com.bumptech.glide.request.target.CustomTarget<android.graphics.drawable.Drawable>() {
                    override fun onResourceReady(
                        resource: android.graphics.drawable.Drawable,
                        transition: com.bumptech.glide.request.transition.Transition<in android.graphics.drawable.Drawable>?
                    ) {
                        (resource as? android.graphics.drawable.BitmapDrawable)?.bitmap?.let { bmp ->
                            // ponytail: coverparallax 场景下封面给背景做视差，黑胶盘不接管避免重复
                            val gv = backgroundView
                            val isParallax = (gv is com.melodyflow.app.ui.view.gl.CosmicBackgroundView) &&
                                currentPreset.sceneId == "coverparallax"
                            if (isParallax) {
                                gv?.setCoverBitmap(bmp)
                            } else {
                                vinylDiscView?.setCoverBitmap(bmp)
                                gv?.setCoverBitmapClear(null)
                                coverRingView?.setCoverBitmap(bmp)
                            }
                            // 2026-09-29 恢复：沉浸式左侧封面切片同步（横屏专属，竖屏为 null 跳过）
                            immBackdrop?.setCoverBitmap(bmp)
                            // 2026-09-29：沉浸式左上黑胶唱片同步封面（复用封面盘心）
                            immDisc?.setCoverBitmap(bmp)
                            immDisc?.setTint(0xFF7A63C4.toInt())   // 品牌紫辉光，贴合 App 主题
                            // B4 共享元素：目标封面位图已就绪 → 放行被 postpone 的进入转场。
                            // 放下一帧（post）确保位图真正完成绘制，否则 morph 起点仍可能是上一帧的空封面。
                            coverRingView?.post { releaseSharedEnterTransition() }
                            // V28: 沉浸式左侧封面切片同步（横屏专属，竖屏为 null 跳过）
                            lifecycleScope.launch {
                                val (primary, secondary) = com.melodyflow.app.util.CoverPalette.extract(bmp)
                                backgroundView?.setTint(primary, secondary)
                                vinylDiscView?.setTint(primary)
                                applyTitleGradient(primary, secondary)
                                // V3.6: 封面色彩渗透 — 背景/文字/按钮/状态栏全部跟随封面色
                                val scheme = com.melodyflow.app.util.CoverPalette.extractScheme(bmp)
                                        // ponytail: 极简白底——停用封面全屏染色（PlayerColorBinder 曾用 SRC_ATOP
                                        // 把模糊背景刷成封面色，制造暖橙大色块，与纯白底冲突）。仅保留逐元素取色。
                                        // V3.6: 歌词颜色同步封面色彩渗透
                                lyricsFocusAdapter.setColorScheme(scheme)
                                lyricsPreviewAdapter.setColorScheme(scheme)
                                // 扩散环同步品牌紫——封面浅色时原取色(setAccent)会让环隐形
                                coverRingView?.setAccent(ContextCompat.getColor(this@PlayerActivity, R.color.player_accent))
                                // 内嵌歌词当前行色同步品牌紫 accent（与频谱/扩散环一致）
                                lyricViewX?.setCurrentColor(ContextCompat.getColor(this@PlayerActivity, R.color.player_accent))
                            }
                        }
                    }
                    override fun onLoadCleared(placeholder: android.graphics.drawable.Drawable?) {}
                }
                Glide.with(applicationContext)
                    .load(coverUrl)
                    .override(coverDecodeBound, coverDecodeBound)
                    .signature(com.bumptech.glide.signature.ObjectKey(coverUrl))
                    .centerCrop()
                    .into(galaxyCoverTarget!!)
            }
        } catch (e: Exception) {
            Logger.e("PlayerActivity", "Error loading cover: ${e.message}", e)
        }
    }

    // 2026-09-29：底图改纯白后，标题不再上渐变 shader（花哨来源之一），统一纯色墨字。
    // 保留方法签名与 brighten 依赖，避免影响调用方与取色链路。
    private fun applyTitleGradient(primary: Int, secondary: Int) {
        tvTitle.paint.shader = null
        tvTitle.setTextColor(ContextCompat.getColor(this, R.color.player_ink))
        tvTitle.setShadowLayer(0f, 0f, 0f, 0)
        tvTitle.invalidate()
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

        // ponytail: 均衡器凸起按钮已随旧布局删除，入口收敛到「更多」面板（showMoreDialog 内）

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
                val max0 = seekBar?.max?.coerceAtLeast(1) ?: 1
                // 2026-09-26: 流星头跟手走（拖动与程序推进都同步，视觉永远一致）
                meteorProgress?.setProgress(progress.toFloat() / max0)
                if (fromUser) {
                    val max = seekBar?.max?.coerceAtLeast(1) ?: 1
                    val ratio = progress.toFloat() / max
                    val duration = musicService?.getDuration() ?: 0
                    if (duration > 0) {
                        val pos = (ratio * duration).toInt()
                        tvControlTime?.text = "${formatTime(pos.toLong())} / ${formatTime(duration.toLong())}"
                    }
                }
            }
            override fun onStartTrackingTouch(seekBar: android.widget.SeekBar?) {
                isSeeking = true
                // 拖动期间冻结尾焰呼吸，避免"手指在拖、尾巴在抖"的割裂感
                meteorProgress?.setPlaying(false)
            }
            override fun onStopTrackingTouch(seekBar: android.widget.SeekBar?) {
                isSeeking = false
                val progress = seekBar?.progress ?: 0
                musicService?.seekTo(progress)
                meteorProgress?.setPlaying(musicService?.isPlaying() == true)
            }
        })

        // 歌词界面通过左右滑动手势进入/退出
        // 保留关闭按钮作为辅助退出方式
    }

    private fun showLyricFontDialog() {
        Logger.d("PlayerActivity", "showLyricFontDialog")
        val dialog = LyricFontDialog(this) {
            lyricsFocusAdapter.applyStyle()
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

    /**
     * L1 drag 松手回弹弹簧（B 动效重建）。
     * 每次松手新建（手势是离散的），但手指再次落下会 [MfSpringFloat.cancel] 掉在途的那条 ——
     * 这是"可中断"的关键：不是等动画播完，而是立刻从当前位移接管。
     */
    private var swipeDismissSpring: MfSpringFloat? = null

    /**
     * 本次手势是否起于底部控制条（[R.id.bottomBar] 内的 HorizontalScrollView）。
     *
     * 2026-09-28 修复「播放页手势抢方向」：底栏 7 个控制键（收藏/评论/上一首/播放/下一首/
     * 列表/模式）总宽约 308dp，窄屏（320dp）下放不下 → 必须能横滑；但横滑会先被
     * [GestureDetector.onFling] 认成「左滑进入歌词页」而抢走方向，导致末尾的播放模式键
     * **永远够不着**。故凡落点在控制条上的手势，本帧不再喂给 gestureDetector。
     * 用屏幕坐标（[MotionEvent.rawX]/[rawY]）比对，避免 rootLayout 在下滑关闭时被
     * 平移（translationY）导致窗口坐标与视图坐标错位。
     */
    private var gestureStartedOnControlBar = false

    private fun isTouchOnControlBar(ev: MotionEvent): Boolean {
        val bar = findViewById<android.view.View>(R.id.bottomBar) ?: return false
        if (bar.visibility != android.view.View.VISIBLE) return false
        val loc = IntArray(2)
        bar.getLocationOnScreen(loc)
        return ev.rawX >= loc[0] && ev.rawX <= loc[0] + bar.width &&
            ev.rawY >= loc[1] && ev.rawY <= loc[1] + bar.height
    }

    override fun dispatchTouchEvent(ev: MotionEvent?): Boolean {
        if (ev != null) {
            // 只在新手势起点（ACTION_DOWN）重新判定归属；MOVE/UP 沿用同一判定，
            // 否则手指滑出控制条范围后判定会翻转、把半截手势喂给 fling。
            if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
                gestureStartedOnControlBar = isTouchOnControlBar(ev)
            }
            if (!gestureStartedOnControlBar) {
                gestureDetector.onTouchEvent(ev)
            }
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
                    // 上一次松手的回弹弹簧可能还在跑；手指落下必须立刻接管，
                    // 否则弹簧会把 translationY 从手指下方"拽"回去（跟手断裂）。
                    swipeDismissSpring?.cancel()
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (isSwipeDownDismissTracking) {
                    val deltaY = ev.rawY - swipeDownStartY
                    if (deltaY > 0) {
                        // 跟手：位移与手指 1:1（MD 明令禁止 Rubber band effects，移除 0.5 衰减）。
                        val follow = deltaY
                        rootLayout?.translationY = swipeDownStartTranslationY + follow
                        // 同步降低 alpha（随下拉距离线性变淡，无衰减曲线）
                        val alphaRatio = 1f - (follow / screenHeight) * 0.5f
                        rootLayout?.alpha = alphaRatio.coerceIn(0.3f, 1f)
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (isSwipeDownDismissTracking) {
                    isSwipeDownDismissTracking = false
                    val currentTranslationY = rootLayout?.translationY ?: 0f
                    if (currentTranslationY > dismissThreshold) {
                        // 超过阈值 → 滑出关闭（一次性退场：加速曲线，不做弹簧，避免"想关又舍不得"的犹豫感）
                        swipeDismissSpring?.cancel()
                        rootLayout?.animate()
                            ?.translationY(screenHeight)
                            ?.alpha(0f)
                            ?.setDuration(LgaMotion.DUR_SLOW)
                            ?.setInterpolator(LgaMotion.accelerate(this))
                            ?.withEndAction {
                                // 下滑退场本身已把整页滑出+淡出，故不再叠**回程**封面补间
                                // （此刻 rootLayout 已透明/离屏，overlay 也会跟着不可见）。
                                // 返回键退出的回程 morph 见 playExitAndFinish / playSharedCoverReturnIfNeeded。
                                finish()
                            }
                            ?.start()
                    } else {
                        // 未达阈值 → 弹回原位。
                        // L1 drag 松手必须是**物理弹簧**（可中断）：手指再次落下时 [swipeDismissSpring]
                        // 会被 cancel 并从当前位移接管，不会出现"上一段动画跑完才响应"的排队感。
                        // 改造前是 ViewPropertyAnimator + OvershootInterpolator(0.6f)：固定曲线、不可中断、
                        // 且与 alpha 各自一条动画（两条时间轴，掉帧时位移与透明度会错拍）。
                        val root = rootLayout
                        if (root != null) {
                            val startY = swipeDownStartTranslationY
                            val spring = MfSpringFloat(
                                MfSpring.STIFF_GENTLE, MfMotion.SPRING_DAMP_GENTLE
                            ) { y ->
                                root.translationY = y
                                root.alpha = (1f - (y / screenHeight) * 0.5f).coerceIn(0.3f, 1f)
                            }
                            spring.snapTo(root.translationY)
                            swipeDismissSpring = spring
                            spring.animateTo(startY)
                        }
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
        val duration = LgaMotion.DUR_SLOW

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
                    // V3.9: 歌词页背景做"全模糊"——wasabeef BlurTransformation 半径上限仅 25，
                    // 改用 BlurUtil 大 sampleSize 下采样模糊 + 压暗，歌词可读性更稳（封面作背景不抢字）。
                    val tv = object : com.bumptech.glide.request.target.CustomTarget<android.graphics.drawable.Drawable>() {
                        override fun onResourceReady(
                            resource: android.graphics.drawable.Drawable,
                            transition: com.bumptech.glide.request.transition.Transition<in android.graphics.drawable.Drawable>?
                        ) {
                            val bmp = (resource as? android.graphics.drawable.BitmapDrawable)?.bitmap
                            if (bmp != null && !isFinishing && !isDestroyed) {
                                lifecycleScope.launch {
                                    val blurred = withContext(Dispatchers.IO) {
                                        com.melodyflow.app.util.BlurUtil.blurCover(
                                            bmp, sampleSize = 14, brightness = 0.14f, saturation = 1.7f
                                        )
                                    }
                                    if (!isFinishing && !isDestroyed) bg.setImageBitmap(blurred)
                                }
                            } else {
                                bg.setImageDrawable(resource)
                            }
                        }
                        override fun onLoadCleared(placeholder: android.graphics.drawable.Drawable?) {
                            bg.setImageDrawable(placeholder)
                        }
                    }
                    Glide.with(applicationContext)
                        .load(coverUrl)
                        .centerCrop()
                        .into(tv)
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
            .setInterpolator(LgaMotion.decelerate(this))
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
            .setInterpolator(LgaMotion.decelerate(this))
            .start()
    }

    private fun collapseLyricsFocus() {
        Logger.d("PlayerActivity", "collapseLyricsFocus: isLyricsFocusMode=$isLyricsFocusMode")
        if (!isLyricsFocusMode || isLyricsTransitioning) return
        isLyricsTransitioning = true
        isLyricsFocusMode = false
        Logger.d("PlayerActivity", "collapseLyricsFocus: exiting lyrics mode")
        val duration = LgaMotion.DUR_MEDIUM

        btnCloseLyrics.animate()
            .alpha(0f)
            .setDuration(duration)
            .setInterpolator(LgaMotion.standard(this))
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
            .setInterpolator(LgaMotion.standard(this))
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

        // V28: 沉浸歌词卡同步。
        // ⚠️ 必须放在上面的 if **之外** —— 每 200ms 一次的心跳刷新，是"某次对中被丢弃/被打断"
        // 这类失败唯一的自愈通道（见 updateImmersiveLyric / ensureImmersiveLyricCentered）。
        // 放在 if 里就只在"行号变化"时才刷，一次失败的定位会一直烂到下一句歌词（实测换歌采样
        // 中 10 帧里有 2 帧落在"整屏无高亮"）。方法内部幂等，行号没变时只做一次比较 + 一次
        // findViewByPosition 查询，开销可忽略。
        updateImmersiveLyric()

        // V3: 内嵌 LyricViewX — 每进度 tick 驱动当前行高亮（与 newIndex 变化解耦，不随 if 分支跳过）
        lyricViewX?.updateTime(adjusted.toLong())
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

    /** 控制键"闪一下"确认（纯 alpha，非弹道属性 —— 色彩/透明度用短缓动而非弹簧） */
    private fun animateControlButton(button: View) {
        button.alpha = 0.5f
        button.animate()
            .alpha(1f)
            .setDuration(LgaMotion.DUR_FAST)
            .setInterpolator(LgaMotion.decelerate(this))
            .start()
    }

    /**
     * 播放键按压脉冲。
     *
     * B 动效重建：原先 4 个 ObjectAnimator + AnimatorSet（100ms 压下 → 250ms Overshoot 弹回），
     * 现在收敛到 [LgaMotion.punch] 单条物理弹簧链（峰值 0.85 → 自动回 1.0），
     * 弹道取**图标档**（1050 刚度 / 0.70 阻尼）与 [LgaMotion.attachPressIcon] 同源。
     * 连点可中断、落点精确，不会两套 Animator 抢改 scale。
     */
    @Suppress("UNUSED_PARAMETER")
    private fun animatePlayButton(isPlaying: Boolean) {
        LgaMotion.punch(
            btnPlayPause,
            peak = 0.85f,
            stiffness = MfSpring.STIFF_PRESS_ICON,
            dampingRatio = MfMotion.SPRING_DAMP_PRESS_ICON
        )
    }

    private fun updatePlayButtonState(isPlaying: Boolean) {
        // 2026-09-26: 流星进度条随播放态呼吸 / 静止
        meteorProgress?.setPlaying(isPlaying)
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

    // ==================================================================
    // V28 沉浸式进/出（定稿原型 v5：斜向擦幕转场 + 进场 stagger）
    // ==================================================================

    /** 进入沉浸式：斜向擦幕从右扫入（0.7s 强缓动）→ 歌词卡/信息/频谱/控制条错峰浮起 */
    private fun enterImmersive() {
        val overlay = immersiveOverlay ?: return
        if (isImmersiveActive) return
        isImmersiveActive = true
        // 沉浸态隐藏标准底栏：两者都锚「底部居中」，扫入动画期间会同屏出现两套播放键
        //（用户反馈"沉浸模式和标准的按钮重合"）。与 exitImmersive 的恢复成对。
        findViewById<View>(R.id.bottomBar)?.visibility = View.INVISIBLE
        overlay.visibility = View.VISIBLE
        overlay.alpha = 1f
        val w = rootLayout?.width?.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
        overlay.translationX = w.toFloat()
        overlay.animate().translationX(0f)
            .setDuration(LgaMotion.DUR_XSLOW)
            .setInterpolator(LgaMotion.decelerate(this))
            .withEndAction { overlay.translationX = 0f }
            .start()
        // 频谱归零重新起势；PCM 汇点必须在此重挂——onResume 挂的汇点不含沉浸分支，
        // 若只在 onResume 挂，进入沉浸后 PcmSource 单订阅者总线仍只喂波形、频谱永远无数据
        immViz?.resetViz()
        bindAudioFeeds()
        applyImmersiveTextColors()
        updateImmersiveLyric()
        // 进入沉浸后强制对中一次（放到下一帧，让 overlay 的 VISIBLE 布局先生效）：
        // 沉浸层 GONE → VISIBLE 会整体重跑一次布局，RecyclerView 的滚动位置可能已经丢了，
        // 此时单靠 updateImmersiveLyric 的「内容没变 → smoothScroll」路径会表现为"歌词从别处滑过来"。
        immersiveOverlay?.post { if (isImmersiveActive) applyImmersiveLyricEdgePadding(forceCenter = true) }
        // 2026-09-29：左上黑胶唱片进入即按当前播放态旋转（播放态流不一定立即重发；
        // 封面由 Glide 回调 setCoverBitmap 喂入，无需在此重取）
        immDisc?.setPlaying(retainedIsPlaying)
        // 2026-09-29：真全屏——隐藏状态栏+导航栏，否则 rootLayout 的 fitsSystemWindows
        // 把布局 inset 一圈，透明系统栏背后露出白底 window → 沉浸层四周白边。
        hideSystemBarsForImmersive()
        // 2026-09-29 关键：MIUI 在窗口/显示层强制把横屏挖孔区裁掉并填白（实测左白条 161px，
        // 单纯改 fitsSystemWindows / cutoutMode / padding 都救不了——app 窗口本身被 inset）。
        // 唯一有效手段是 FLAG_LAYOUT_NO_LIMITS（全屏视频/沉浸游戏的标准做法），让窗口无视
        // cutout 与导航栏整体铺满显示区；退出成对清除。
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS)
        // 2026-09-29 补：挖孔屏横屏左侧白边根因——cutout inset。横屏默认 cutoutMode 不允许
        // 内容进入挖孔区，且 fitsSystemWindows 会把 cutout 算进 padding（实测左白条 161px）。
        // 注意 shortEdges 只放行「短边」挖孔（竖屏顶部）；横屏挖孔在长边（左侧）必须 ALWAYS
        //（API 30+，实测 shortEdges 下左白条依旧）。API 28-29 退回 SHORT_EDGES。
        // 与临时关 fitsSystemWindows 成对，退出还原。
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            savedCutoutMode = window.attributes.layoutInDisplayCutoutMode
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode =
                    android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            savedCutoutMode = window.attributes.layoutInDisplayCutoutMode
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode =
                    android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        rootLayout?.let { rl ->
            // 2026-09-29：fitsSystemWindows=false 不会清掉「已应用」的 cutout padding
            //（实测左白条 161px 就是 rootLayout 自己的白背景从 padding 里露出来），
            // 必须显式清零，退出时按备份还原。
            savedPadLeft = rl.paddingLeft; savedPadTop = rl.paddingTop
            savedPadRight = rl.paddingRight; savedPadBottom = rl.paddingBottom
            rl.fitsSystemWindows = false
            rl.setPadding(0, 0, 0, 0)
        }
        // 进场 stagger（定稿口径：0.18/0.28/0.38/0.48 错峰浮起）
        staggerIn(findViewById(R.id.immLyricCard), 180L)
        staggerIn(immMetaView, 280L)
        staggerIn(immViz, 380L)
        staggerIn(findViewById(R.id.immControls), 480L)
        // 防御：入场 stagger 完成后补一次同步。覆盖两种「进入时歌词空白」场景：
        // ① 歌曲暂停在 0s、播放进度 tick 未触发（updateLyricsFocusPosition 不跑）→ 不会刷歌词；
        // ② 歌词异步加载晚于 enterImmersive 调用 → 进入瞬间 lyricsList 仍空。
        // 700ms 晚于最后一档 stagger(480)+DUR_SLOW(400) 收尾，确保卡片已可见后再兜底喂词。
        immersiveOverlay?.postDelayed({
            if (isImmersiveActive && !isFinishing && !isDestroyed) updateImmersiveLyric()
        }, 700L)
        // 防御：退出沉浸按钮在横屏布局声明即 VISIBLE，但任何动态改动/布局覆盖都在此兜底，
        // 保证进入沉浸后「退出沉浸」药丸一定可见可点（用户反馈横屏沉浸看不到退出按钮）。
        findViewById<View?>(R.id.btnExitImmersive)?.let { b ->
            b.visibility = View.VISIBLE
            b.bringToFront()
        }
    }

    /** 退出沉浸式：反向擦幕收场，播完才 GONE（杜绝硬切） */
    private fun exitImmersive() {
        val overlay = immersiveOverlay ?: return
        if (!isImmersiveActive) return
        isImmersiveActive = false
        // 退出沉浸：撤掉还在排队的"无动画对中"，
        // 避免页面已经收场、还有回调去滚动一个正在滑出的列表。
        cancelPendingImmersiveLyricJump()
        val w = rootLayout?.width?.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
        overlay.animate().translationX(w.toFloat())
            .setDuration(LgaMotion.DUR_XSLOW)
            .setInterpolator(LgaMotion.accelerate(this))
            .withEndAction {
                overlay.visibility = View.GONE
                overlay.translationX = 0f
                // 恢复标准底栏（与 enterImmersive 的隐藏成对，保证退出沉浸后控制条回来）
                findViewById<View>(R.id.bottomBar)?.visibility = View.VISIBLE
                // 恢复 cutout 模式、fitsSystemWindows 与 padding（与 enterImmersive 成对；动画结束后再还原避免滑出过程露白）
                rootLayout?.let { rl ->
                    rl.fitsSystemWindows = true
                    rl.setPadding(savedPadLeft, savedPadTop, savedPadRight, savedPadBottom)
                }
                // 清除 FLAG_LAYOUT_NO_LIMITS（与 enterImmersive 成对，恢复普通窗口边界）
                window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && savedCutoutMode >= 0) {
                    window.attributes = window.attributes.apply {
                        layoutInDisplayCutoutMode = savedCutoutMode
                    }
                    savedCutoutMode = -1
                }
            }
            .start()
        // 退出沉浸：汇点还原为仅封面环（coverRing 仍接）；频谱清零避免残留
        immViz?.resetViz()
        bindAudioFeeds()
        // 2026-09-29：恢复状态栏+导航栏（与 enterImmersive 的隐藏成对）
        showSystemBarsAfterImmersive()
    }

    /** 沉浸态真全屏：隐藏状态栏与导航栏（BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE 让上滑临时唤出，不退出应用） */
    private fun hideSystemBarsForImmersive() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.insetsController?.let { c ->
                c.hide(WindowInsets.Type.systemBars())
                c.systemBarsBehavior =
                    WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_FULLSCREEN
                    or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                )
        }
    }

    /** 退出沉浸：恢复状态栏与导航栏 */
    private fun showSystemBarsAfterImmersive() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.insetsController?.show(WindowInsets.Type.systemBars())
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_VISIBLE
        }
    }

    /** 进场错峰浮起：alpha 0→1 + 轻微上移 */
    private fun staggerIn(v: View?, delayMs: Long) {
        v ?: return
        v.animate().cancel()
        v.alpha = 0f
        v.translationY = 36f
        v.postDelayed({
            if (isFinishing || isDestroyed) return@postDelayed
            v.animate().alpha(1f).translationY(0f)
                .setDuration(LgaMotion.DUR_SLOW)
                .setInterpolator(LgaMotion.decelerate(this))
                .start()
        }, delayMs)
    }

    /**
     * 沉浸层文字色显式重设（2026-09-30）。
     *
     * 背景：沉浸覆盖层铺的是深酒红渐变 + 封面切片，文字刻意用「浅字 + 品牌粉当前行」。
     * 但 [com.melodyflow.app.util.BackgroundManager] 的自动对比色会在 onResume / 换背景时
     * 递归遍历整个 content 树按「最近的不透明背景」重算文字色；沉浸层自己的渐变背景被判为
     * 非不透明，于是父级纯白 rootLayout 的底色一路继承 → 粉字/浅字全被改写成 contrast_ink
     * #1D1B20（浅底深字）→ 深酒红底上「黑歌词、黑歌名、黑退出按钮」（用户报「点进沉浸模式
     * 歌词是黑色的」）。BackgroundManager 侧已按 id 跳过该子树；此处再做一次显式兜底，
     * 保证任何时序（换背景 / 旋转重建 / 深色模式刷新）下进入沉浸的文字色都正确。
     */
    private fun applyImmersiveTextColors() {
        val primary = ContextCompat.getColor(this, R.color.overlay_text_primary)
        val secondary = ContextCompat.getColor(this, R.color.overlay_text_secondary)
        immTitle?.setTextColor(primary)
        immArtist?.setTextColor(secondary)
        findViewById<TextView?>(R.id.btnExitImmersive)?.setTextColor(primary)
        // 歌词行的三档颜色（当前行 chart_pink / 邻行 secondary / 远行 muted）由
        // ImmersiveLyricAdapter 在 bind 时**直接用 code 色值**写入，不读 XML 属性；
        // 这里只让 adapter 重绑一次做兜底（RecyclerView 只会重建可见项，开销可忽略）。
        immLyricAdapter?.refreshColors()
    }

    /**
     * 沉浸歌词刷新（2026-09-30 重构：四行固定卡 → 滚动歌词列表）。
     *
     * 旧实现只替换 4 个 TextView 的文本、且仅当前行淡入 → 观感是"闪一下"而非"滚动"，用户多次
     * 反馈"不平滑"。现在数据交给 [com.melodyflow.app.adapter.ImmersiveLyricAdapter]，当前行变化时由
     * [smoothScrollImmersiveLyric] 把该行**平滑**滚到可视区中心（与全屏歌词页同一套中心对齐口径，
     * 但时间曲线更缓）。用户手指拖动期间不自作主张滚动（[immLyricUserScrolling]）。
     *
     * 本方法**每个进度心跳（200ms）都会被调用一次**，因此必须幂等且廉价：
     * - 内容未变时只做一次 `Triple` 比较 + 一次下标比较，不触发任何通知；
     * - 只有"行号真的变了"才起平滑补间；其余情况交给 [ensureImmersiveLyricCentered] 兜底自愈。
     * 这样即使某次对中被丢弃 / 被打断，也能在 200ms 内自愈，而不是烂到下一句歌词。
     */
    private fun updateImmersiveLyric() {
        if (!isImmersiveActive) return
        val rv = rvImmLyrics ?: return
        val adapter = immLyricAdapter ?: return
        // ⚠️ 用兜底重算过的行号，**不能直接用 currentLyricIndex**（切歌瞬间它往往还是上一首的
        // 下标，详见 [immersiveLyricAnchorIndex] 的 KDoc）——这是「换歌后整屏无高亮 + 顶行被
        // 齐腰裁掉」的根因。
        val idx = immersiveLyricAnchorIndex()
        // 内容签名：songId + 行数 + 首行文本。三者任一变化都视为"换了歌词"，需要整表同步。
        // ⚠️ 只比 songId 会漏掉「同一首歌的歌词被后续增量替换」这条链路
        //（无歌词 → 纯文本歌词 → 逐行 LRC，网络/本地缓存先后到达时都会发生），
        // 那时 songId 没变但内容变了，歌词列会一直停在旧内容上。
        val signature = Triple(activeLyricSongId, lyricsList.size, lyricsList.firstOrNull()?.text)
        val dataChanged = immLyricSignature != signature
        if (dataChanged) {
            immLyricSignature = signature
            // 换歌：上一首歌可能还有一段平滑滚动在跑，它对新的歌词列表已经无意义。
            // 不停掉的话，紧接着的"无动画对中"会因为让位而推迟，表现为切歌后歌词要等一两秒才归位。
            // 注意别打断用户正在进行的拖动（此时本来就该以手指为准）。
            if (!immLyricUserScrolling) rv.stopScroll()
            // 直接带上当前行：避免"先全部按远行样式渲染一帧、再补高亮"造成的闪烁
            // （adapter 内部会把越界下标收敛成 -1，不会因此画出错行）
            adapter.setLyrics(lyricsList, idx)
            if (lyricsList.isEmpty()) {
                // 新歌无词：表已清空，别让在途的"无动画对中"拿着旧行号再跑一趟
                cancelPendingImmersiveLyricJump()
                return
            }
        }
        if (idx < 0) return
        // setLyrics 已把 currentIndex 设成 idx，故这里要先取值再比较，才能知道"行号有没有真的变"
        val indexChanged = adapter.getCurrentIndex() != idx
        adapter.setCurrentIndex(idx)
        if (immLyricUserScrolling) return
        when {
            // 新数据：无动画把当前行摆到可视区中部（否则从第 0 行一路滚到第 80 行要一两秒）。
            // setLyrics → notifyDataSetChanged 也会触发一次布局，故要等布局跑完再定位。
            dataChanged -> {
                // 换表后落位的行号取自"上一首遗留的 currentLyricIndex"，对新表未必是正确行；
                // 紧接着的第一次行号校正因此也必须**无动画**，否则会从旧锚点一路"滑"过去 ——
                // 滑动期间当前行不在屏内，观感就是"换歌后一两秒整屏没有高亮"。
                immLyricNeedsInstantJump = true
                jumpToCurrentAfterNextLayout()
            }
            indexChanged -> if (immLyricNeedsInstantJump) {
                immLyricNeedsInstantJump = false
                jumpToCurrentAfterNextLayout()
            } else {
                smoothScrollImmersiveLyric(idx)
            }
            // 行号没变：兜底自愈（对中被丢弃/被打断的情况，见 ensureImmersiveLyricCentered）
            else -> ensureImmersiveLyricCentered(idx)
        }
    }

    /**
     * 沉浸歌词要落位的行号 —— **一定在 `lyricsList` 范围内**（列表为空时返回 -1）。
     *
     * ⚠️ 为什么不直接用 [currentLyricIndex]：它在"刚换歌"的窗口里是**上一首**的下标，两个已知成因：
     * 1. `applyLyricsToUI`（歌词换表）早于进度 tick —— 新歌歌词（磁盘缓存命中时是毫秒级）先落地，
     *    而 `currentLyricIndex` 要等下一次 `updateLyricsFocusPosition`（200ms 一次）才重算；
     * 2. 上一首**没有歌词**时 `updateLyricsFocusPosition` 会在 `lyricsList.isEmpty()` 处提前
     *    `return`，下标就此**冻结**在更早那首歌的值上（能冻在很靠后的行号）。
     *
     * 越界下标会造成两个叠加故障（实测于「谜底」切歌后）：
     * - [ImmersiveLyricAdapter.setLyrics] 把它收敛成 -1 → **整屏没有任何一行是高亮**；
     * - 本方法原来紧跟着 `if (idx >= lyricsList.size) return`，**归位也被跳过** →
     *   列表保留上一首歌的滚动锚点，窗口落在一段无关的行上、顶部露出一行被齐腰裁掉的歌词。
     *
     * 兜底策略：**回到第 0 行**。这里刻意不用播放进度反推 —— `lastLyricPosition` 同样要等
     * 下一次 tick 才更新，换歌瞬间它还是上一首的值，反推可能直接落在**末行**，观感是
     * "歌词先闪到末尾、再滚回开头"。锚定第 0 行则是最小惊讶：换歌后本就是从第一句开始看，
     * 而真正的纠正由紧随其后的进度 tick（≤200ms）完成，两者不会冲突。
     */
    private fun immersiveLyricAnchorIndex(): Int {
        val size = lyricsList.size
        if (size == 0) return -1
        if (currentLyricIndex in 0 until size) return currentLyricIndex
        // 兜底分支被走到 = "换歌瞬间拿到了上一首的越界下标"，属于降级路径：这一帧没法按进度
        // 定位，只能锚第 0 行、把纠正让给紧接着的进度 tick。按项目口径（禁静默失败）留一条日志，
        // 便于日后定位"换歌后歌词跳一下"这类偶发反馈。
        Logger.e(
            "PlayerActivity",
            "immersiveLyricAnchorIndex FALLBACK: stale idx=$currentLyricIndex size=$size " +
                "song=$activeLyricSongId -> anchor 0"
        )
        return 0
    }

    /**
     * 给歌词列表定行高 + 上下补对称 padding。
     *
     * ## 每屏句数（用户 2026-09-30 追加口径："每次只出 3 到 4 句歌词就行了"）
     * 行高 **不写死在 XML**，而是 `视口高 ÷ [IMM_LYRIC_VISIBLE_LINES]`（3.6）。原因：沉浸只有
     * 横屏布局，同一份 dp 在平板（本机 891px 视口）与手机横屏（≈600px）下占屏比例差一倍，
     * 写死会在其中一端失准。取 3.6 而非整数 4：当前行居中后上下各铺 1.8 行，视觉上是
     * **3 行完整 + 首尾各半行淡出**，既满足"3~4 句"又保留"列表还在滚"的暗示。
     * （旧值 46dp 在 891px 视口里能塞 11 行，用户反馈太密。）
     *
     * ## 为什么必须补 padding（首/末行居中）
     * RecyclerView 的滚动上限是 `内容高 + paddingTop + paddingBottom − 视口高`。上下 padding 为 0
     * 时，滚动到列表末尾只能是「末项的底边对齐视口底边」—— 实测播到最后一支歌词（idx=63/64）
     * 时日志为 `first=53 last=63`，当前行**贴在列表最底部**，与中段「当前行恒在正中」的口径
     * 不一致（这是滚动列表替代四行固定卡后新引入的问题）。
     *
     * 补 `(视口高 − 行高)/2` 后：
     * - 首行可被推到正中（顶部那份 padding 就是它的"上家"）；
     * - 末行的中心可达 `H/2`（需要 `pad ≥ (H − 末行高)/2`，此处恰好取等）；
     * - `calculateDtToFit` 的 box 变成 `[pad, H − pad]`，**中心恒为 H/2**，与 padding 前完全一致
     *   → 歌中段的当前行位置一分不动，只修末端。
     *
     * 依赖 XML 上已设的 `android:clipToPadding="false"`（否则 padding 区被裁剪，余量不生效）。
     */
    private fun applyImmersiveLyricEdgePadding(forceCenter: Boolean = false) {
        val rv = rvImmLyrics ?: return
        val h = rv.height
        if (h <= 0) return
        val itemH = immersiveLyricItemHeight()
        // ⚠️ 行高注入与 padding 设置必须**各自判等**，不能共用一条 early-return：
        // 曾经写成"padding 相等就 return"，结果一旦 padding 恰好已经正确，adapter 的
        // setLineHeight 就被整条吞掉，lineHeightPx 永远停在 0（行高退回 XML 的 46dp 兜底）。
        val lineHeightChanged = immLyricAdapter?.setLineHeight(itemH) == true
        val pad = ((h - itemH) / 2).coerceAtLeast(0)
        val paddingChanged = rv.paddingTop != pad || rv.paddingBottom != pad
        if (paddingChanged) {
            // 用 setPaddingRelative 保留 XML 的 paddingEnd（右侧让位给斜线分割）
            rv.setPaddingRelative(rv.paddingStart, pad, rv.paddingEnd, pad)
        }
        // 行高 / 滚动上限变了，已落位的当前行需要重新对中（无动画，避免进沉浸就先滑一下）。
        // forceCenter 供「进入沉浸」使用：沉浸层 GONE → VISIBLE 会整体重跑一次布局，
        // 滚动位置可能已经丢了，此时即使行高与 padding 都没变也必须重新对中。
        if (forceCenter || paddingChanged || lineHeightChanged) jumpToCurrentAfterNextLayout()
    }

    /**
     * 等「当前这次布局」真正跑完，再 post 一帧把当前行无动画对中。
     *
     * ⚠️ 为什么不能直接 `rv.post { jump }`：`setPaddingRelative` / `setLineHeight` 刚触发过
     * `requestLayout`，此刻 RecyclerView 处于 `mLayoutWasDefered` 状态，紧接着调
     * `scrollToPositionWithOffset` 会被它**当成本次布局的一部分而丢弃** —— 实测日志为
     * `afterJump pos=1 vTop=284 vCenter=345 scrollY=0 first=0 last=0`（`last=0` = 当时压根还没
     * 布出子项），当前行因此停在中线下方整整一个行高。（与 `setPadding` 那个坑同源。）
     * 这里用 `OnGlobalLayoutListener` 等价于"布局完成回调"，再 `post` 一帧把定位放到布局之外。
     */
    private fun jumpToCurrentAfterNextLayout() {
        val rv = rvImmLyrics ?: return
        // 同一时刻只允许存在一个"待对中"请求。叠加调用会挂上多个 GlobalLayoutListener、
        // 排多个 postDelayed，各自再发一次 scrollToPositionWithOffset —— 后发的覆盖先发的，
        // 观感就是"刚对齐又被顶走一下"。
        cancelPendingImmersiveLyricJump()
        // 用「我还是不是最新的那个请求」代替一次性布尔量：jump 可能因为让位给正在跑的补间
        // 而需要重试，一次性布尔量没法表达"重试时仍然有效"。
        val jump = object : Runnable {
            private var retries = 0

            override fun run() {
                // 已被更晚的请求（或 cancel）顶掉 → 直接退出，避免旧请求把新状态滚错。
                if (immLyricPendingJump !== this) return
                val idx = immLyricAdapter?.getCurrentIndex() ?: -1
                if (idx < 0 || immLyricUserScrolling || !isImmersiveActive) {
                    immLyricPendingJump = null
                    return
                }
                if (rv.scrollState != androidx.recyclerview.widget.RecyclerView.SCROLL_STATE_IDLE) {
                    // 还有补间在跑。本请求是"换歌/换表后的强制对中"，旧补间已无意义
                    // （用户拖动的情况上面已经让路了）→ 先停掉它，再等下一拍落位。
                    // ⚠️ 不能只靠"重试到上限就放弃"：一旦放弃，当前行会停在半截，
                    // 一直等到下一次歌词推进才被纠正（实测：切歌后 5s 仍偏下 91px）。
                    rv.stopScroll()
                    if (++retries <= IMM_LYRIC_JUMP_MAX_RETRY) {
                        rv.postDelayed(this, IMM_LYRIC_JUMP_RETRY_MS)
                    } else {
                        immLyricPendingJump = null
                    }
                    return
                }
                immLyricPendingJump = null
                jumpImmersiveLyricToCenter(idx)
            }
        }
        immLyricPendingJump = jump
        val listener = object : android.view.ViewTreeObserver.OnGlobalLayoutListener {
            override fun onGlobalLayout() {
                detachImmersiveLyricLayoutListener(rv)
                rv.post(jump)
            }
        }
        immLyricPendingLayoutListener = listener
        rv.viewTreeObserver.addOnGlobalLayoutListener(listener)
        // 兜底：万一本次没有新的 layout 周期（例如行高与 padding 都没变），别让定位彻底落空
        rv.postDelayed(jump, IMM_LYRIC_JUMP_FALLBACK_MS)
    }

    /**
     * 撤掉尚在排队的"无动画对中"请求（布局监听器 + 延迟任务 + 待执行的 Runnable）。
     *
     * 必须在「用户开始拖动」「平滑滚动接管」「退出沉浸」「Activity 销毁」四处调用：
     * 否则会残留一个挂在 ViewTreeObserver 上的监听器（直到下次布局才被摘掉）
     * 和一个 postDelayed 回调，随时可能把用户的手势或正在跑的补间顶掉。
     */
    private fun cancelPendingImmersiveLyricJump() {
        immLyricPendingJump?.let { rvImmLyrics?.removeCallbacks(it) }
        immLyricPendingJump = null
        detachImmersiveLyricLayoutListener(rvImmLyrics)
    }

    /** 摘除 [immLyricPendingLayoutListener]。ViewTreeObserver 可能已不可用，故整体 runCatching。 */
    private fun detachImmersiveLyricLayoutListener(rv: androidx.recyclerview.widget.RecyclerView?) {
        val listener = immLyricPendingLayoutListener ?: return
        immLyricPendingLayoutListener = null
        runCatching { rv?.viewTreeObserver?.removeOnGlobalLayoutListener(listener) }
    }

    /**
     * 自愈：确保第 [position] 行确实落在可视区**正中**，偏离就补一次平滑滚动。
     *
     * 为什么需要它：沉浸歌词的刷新此前只在「行号变化」时被调用（见
     * [updateLyricsFocusPosition]），而"把当前行摆到正中"这一步依赖 RecyclerView 的滚动 ——
     * 滚动请求可能被丢弃（换表竞态下的 `mLayoutWasDefered`）、被打断（另一次平滑滚动接管），
     * 一旦失败就**没有任何补偿**：当前行会一直停在可视区之外，观感是"整屏没有一行高亮"，
     * 要等到下一句歌词推进才恢复（实测：10 次换歌采样里有 2 帧落在这种状态）。
     *
     * 现在由进度心跳每 200ms 调一次本方法兜底，代价只是一次 `findViewByPosition` 查询：
     * - 补间正在跑（`scrollState != IDLE`）→ 直接返回，绝不插队打断动画；
     * - 用户手指还压着 → 由调用方 [updateImmersiveLyric] 提前 return，以手指为准；
     * - 偏离量不足半行 → 不动，避免"每 tick 起一次补间"导致画面抖。
     */
    private fun ensureImmersiveLyricCentered(position: Int) {
        val rv = rvImmLyrics ?: return
        if (rv.height <= 0) return
        if (rv.scrollState != androidx.recyclerview.widget.RecyclerView.SCROLL_STATE_IDLE) return
        val lm = rv.layoutManager as? LinearLayoutManager ?: return
        val view = lm.findViewByPosition(position)
        val rowCenter = if (view != null) (view.top + view.bottom) / 2 else Int.MIN_VALUE
        val drift = kotlin.math.abs(rowCenter - rv.height / 2)
        // 容差取行高的 1/4（≈31px）而非 1/2：2026-10-01 真机实测，**退出→重进沉浸**时
        // 落位请求若被在途滚动打断，会停在距中心约 40~60px 处；这个量落在 1/2 容差（≈61px）
        // 之内 → 心跳判定"够近了"→ 永不自愈，视觉上当前行明显偏半行（round3 实测 366 vs 324）。
        // 收紧到 1/4 后这类半行偏移会被心跳拉回；而滚动/字形本身带来的 ±15px 探针读数抖动
        // 仍在容差内，不会引发无谓的反复滚动。
        val tolerance = immersiveLyricItemHeight() / 4
        if (rowCenter == Int.MIN_VALUE || drift > tolerance) {
            smoothScrollImmersiveLyric(position)
        }
    }

    /**
     * 沉浸歌词的单行行高（px）：视口高 ÷ 每屏句数。
     * rv 尚未量出高度时（首次 post 可能早于 layout）退回 XML 兜底行高
     * [IMM_LYRIC_ITEM_H_DP] —— 后续 [applyImmersiveLyricEdgePadding] 会在拿到真实高度后重算。
     */
    private fun immersiveLyricItemHeight(): Int {
        val h = rvImmLyrics?.height ?: 0
        return if (h > 0) {
            (h / IMM_LYRIC_VISIBLE_LINES).toInt()
        } else {
            (resources.displayMetrics.density * IMM_LYRIC_ITEM_H_DP).toInt()
        }
    }

    /**
     * 无动画定位：把第 [position] 行摆到列表可视区中部。
     * 仅用于「首次进入沉浸 / 换歌灌入新歌词」——此时用平滑滚动会让整列从顶部一路滑过来，
     * 既不必要也拖沓；后续行切换才走 [smoothScrollImmersiveLyric] 的平滑补间。
     */
    private fun jumpImmersiveLyricToCenter(position: Int) {
        if (position < 0) return
        val rv = rvImmLyrics ?: return
        val lm = rv.layoutManager as? LinearLayoutManager ?: return
        // 防御：位置超出当前表长时（换表竞态）直接放弃，避免 RecyclerView 落在不存在的行上
        val count = immLyricAdapter?.itemCount ?: 0
        if (position >= count) return
        // ⚠️ offset 必须减掉 paddingTop。scrollToPositionWithOffset 的语义是
        // 「item 顶 = paddingTop + offset」（探针实测：padTop=161、offset=161 → vTop=322），
        // 而 [applyImmersiveLyricEdgePadding] 补的 paddingTop 本身就是 (rvH − itemH)/2 ——
        // 也就是**居中量已经由 padding 付过了**。不减就会多顶一个 padding，当前行落到中线下方
        // 整整一个 padding（实测 vCenter=383，rvH/2 只有 222）。
        // padding 尚未注入时（padTop=0）该式自动退化成 (rvH − itemH)/2，即居中所需的完整偏移。
        val offset = ((rv.height - immersiveLyricItemHeight()) / 2 - rv.paddingTop).coerceAtLeast(0)
        lm.scrollToPositionWithOffset(position, offset)
    }

    /**
     * 把第 [position] 行平滑滚到歌词列表的垂直中心。
     *
     * 与 [smoothScrollToCenter] 同源（都走 LinearSmoothScroller + center 对齐），但时间曲线不同：
     * 全屏歌词页用的是库默认的"按像素速度"（`calculateSpeedPerPixel`），在本页 30sp 大字号 + 行高不
     * 一致的排版下会显得抢拍；这里改为**按距离给补间时长**（每像素 2.2ms，夹在 180–520ms），
     * 用户要求的"滚动再平滑一点"由此落地。
     */
    private fun smoothScrollImmersiveLyric(position: Int) {
        val rv = rvImmLyrics ?: return
        val lm = rv.layoutManager as? LinearLayoutManager ?: return
        // 平滑滚动优先：撤掉还在排队的"无动画对中"，否则它会在补间跑到一半时把列表瞬移走。
        cancelPendingImmersiveLyricJump()
        val scroller = object : LinearSmoothScroller(rv.context) {
            override fun calculateTimeForScrolling(dx: Int): Int =
                (Math.abs(dx) * IMM_LYRIC_MS_PER_PX).toInt().coerceIn(IMM_LYRIC_MIN_MS, IMM_LYRIC_MAX_MS)

            override fun calculateDtToFit(
                viewStart: Int,
                viewEnd: Int,
                boxStart: Int,
                boxEnd: Int,
                snapPreference: Int
            ): Int {
                // 行高不一致（当前行 30sp、远行 17sp），故按「view 中心 ↔ 容器中心」算距离
                return (boxStart + (boxEnd - boxStart) / 2) - (viewStart + (viewEnd - viewStart) / 2)
            }
        }
        scroller.targetPosition = position
        lm.startSmoothScroll(scroller)
    }

    private fun updatePlayModeIcon(mode: MusicService.PlayMode) {
        val modeIcon = when (mode) {
            // 顺序播放用「列表+箭头」专用图标：原先与 LOOP 共用 ic_repeat，两者图标一致 →
            // 用户看不出「播到列表末尾会停」还是「回卷循环」。
            MusicService.PlayMode.SEQUENCE -> R.drawable.ic_play_sequence
            MusicService.PlayMode.RANDOM -> R.drawable.ic_shuffle
            MusicService.PlayMode.SINGLE -> R.drawable.ic_repeat_one
            MusicService.PlayMode.LOOP -> R.drawable.ic_repeat
        }
        btnPlayMode.setImageResource(modeIcon)
        val color = if (mode == MusicService.PlayMode.RANDOM || mode == MusicService.PlayMode.SINGLE) {
            ContextCompat.getColor(this, R.color.primary)
        } else {
            ContextCompat.getColor(this, R.color.text_secondary)
        }
        btnPlayMode.setColorFilter(color)
        // V28: 沉浸式迷你控制条模式图标同步（白色系）
        immPlayModeBtn?.setImageResource(modeIcon)
        immPlayModeBtn?.setColorFilter(ContextCompat.getColor(this, R.color.white))
    }

    private fun updateFavoriteIcon(isFav: Boolean) {
        btnFavorite.setImageResource(
            if (isFav) R.drawable.ic_favorite else R.drawable.ic_favorite_border
        )
    }

    // K1: in-flight 去重——同一首歌已在加载中（快速切歌又切回）则跳过，避免并发请求放大
    private val lyricsInFlight = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    /** 最近一次成功显示歌词的 songId；用于判断重进是否同一首歌，避免无脑清空 */
    private var displayedLyricSongId: String? = null
    /** 本次 loadLyrics 正在处理的 songId；applyLyricsToUI 成功时写入 displayedLyricSongId */
    private var activeLyricSongId: String? = null

    private fun loadLyrics(song: Song) {
        // V3 修复：仅在「从已显示的另一首歌切换到新歌」时清空旧歌词视图；
        // 同一首歌重进（退出迷你播放器再回来）保留已显示歌词，杜绝「歌词消失 / 闪空」。
        // 首次加载某首歌（displayedLyricSongId 为 null）也不清空——视图默认即空白，无需多此一举。
        if (displayedLyricSongId != null && song.id != displayedLyricSongId) {
            lyricViewX?.visibility = View.GONE
        }
        // ponytail: F2 — 记录当前歌曲，供设置页按 songId 微调时间轴偏移
        com.melodyflow.app.util.LyricOffsetManager.setCurrentSongId(this, song.id)
        // ponytail: F2 — 读取本曲已保存的偏移
        currentLyricOffsetMs = com.melodyflow.app.util.LyricOffsetManager.getOffset(this, song.id)
        // K1: 已有在途请求则直接返回，等其完成后回调刷新 UI（applyLyricsToUI 会覆盖展示）
        if (!lyricsInFlight.add(song.id)) {
            Logger.d("PlayerActivity", "loadLyrics: in-flight request exists for ${song.id}, skip")
            return
        }
        activeLyricSongId = song.id
        // 首进/无缓存：网络等待期先给出「歌词加载中…」占位，避免歌词区静默空白
        // （此前空白态让用户误判为「没有歌词」，与听歌体验脱节）
        if (lyricsList.isEmpty()) {
            tvNoLyricsFocus.visibility = View.VISIBLE
            tvNoLyricsFocus.text = "歌词加载中…"
            tvNoLyricsFocus.setOnClickListener(null)
            tvNoLyricsInline?.let { tv ->
                tv.visibility = View.VISIBLE
                tv.text = "歌词加载中…"
                tv.setOnClickListener(null)
            }
        }
        lifecycleScope.launch {
            try {
                // C1: 翻译开关（默认开）；F1: 罗马音开关（默认开）
                val prefs = getSharedPreferences("MelodyFlow", MODE_PRIVATE)
                val showTranslation = prefs.getBoolean("show_lyric_translation", true)
                val showRomanization = prefs.getBoolean("show_lyric_romanization", true)

                // K1: 负缓存命中（本曲已确认无词，TTL 内不再请求）
                if (LyricsCache.isMissCached(song.id)) {
                    Logger.e("PlayerActivity", "loadLyrics MISS-CACHE id=${song.id} src=${song.source} name=${song.name} artist=${song.artist} -> showNoLyrics")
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

                // K1.5: 磁盘缓存命中——进程重启/内存缓存被回收后仍能秒显，
                // 避免每次进播放器都重新走网络（表现为「歌词延后出现 / 切换时短暂消失」）
                val disk = lyricDiskCache.get(song.id)
                // 2026-09-30：disk.lrc 现在可空（旧版本/别的构建写过的文件可能缺字段）——
                // 非空判断必须显式做，绝不能把 null 传给 LyricParser.parse(lrcText: String)（会崩）。
                val diskLrc = disk?.lrc
                if (!diskLrc.isNullOrBlank()) {
                    val parsed = com.melodyflow.app.util.LyricParser.parse(
                        diskLrc,
                        if (showTranslation) disk.translation else null,
                        if (showRomanization) disk.romaji else null
                    ).let { lines ->
                        val yrc = disk.yrc
                        if (!yrc.isNullOrBlank()) com.melodyflow.app.util.LyricParser.attachWords(lines, yrc) else lines
                    }
                    if (parsed.isNotEmpty()) {
                        lyricsList = parsed
                        viewModel.updateLyrics(parsed)
                        LyricsCache.put(song.id, parsed)
                        applyLyricsToUI(parsed)
                        return@launch
                    }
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
                        // K1.5: 落盘，下次进播放器秒显（原始文本，翻译/罗马音开关变化时按当前偏好重解）
                        lyricDiskCache.put(song.id, com.melodyflow.app.util.LyricDiskCache.LyricBundle(
                            lrc = lrcText,
                            translation = translationText,
                            romaji = romajiText,
                            yrc = yrcText
                        ))
                        applyLyricsToUI(parsed)
                        return@launch
                    }
                }
                // K1: 整条兜底链确认无词——写入负缓存，下次直接跳过
                LyricsCache.putMissing(song.id)
                Logger.e("PlayerActivity", "loadLyrics FALLBACK-NO-LYRICS id=${song.id} src=${song.source} name=${song.name} artist=${song.artist} -> putMissing+showNoLyrics")
                lyricsList = emptyList()
                viewModel.updateLyrics(emptyList())
                showNoLyrics()
            } catch (e: Exception) {
                Logger.e("PlayerActivity", "loadLyrics EXCEPTION id=${song.id} src=${song.source} name=${song.name} artist=${song.artist}", e)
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
            // 全部重试均因网络/IO 异常失败：抛给上层 catch 处理（显示「加载失败」但不写负缓存）。
            // 根因修复：此前异常被吞成 return null，上层无法区分「网络抖动/镜像超时」与「歌曲真无词」，
            // 统统 putMissing 写入负缓存 → 10 分钟内该歌永远「加载失败」（用户报「有歌词的歌找不到」即此）。
            // 只有 getLyrics 明确返回 null（非异常）才算真无词，走下方 return null → putMissing。
            Logger.e("PlayerActivity", "loadLyrics all $maxRetries retries failed for $songId", lastException)
            throw lastException
        }
        return null // 真无词（getLyrics 明确返回 null，非异常）
    }

    private fun applyLyricsToUI(parsed: List<LyricLine>) {
        displayedLyricSongId = activeLyricSongId
        lyricsFocusAdapter.setLyrics(parsed)
        lyricsPreviewAdapter.setLyrics(parsed)
        lyricLoaded = true
        // V3: 内嵌 LyricViewX 喂入 LRC 文本并显示（横屏复用同 id）
        // 2026-09-30 防御：LyricViewX.loadLyric 是第三方库，个别输入/状态可能抛异常；
        // 必须单独 try-catch，绝不能让它冒泡到 loadLyrics 的 catch 被误判为「歌词加载失败」
        // （主歌词已解析成功，只是某个渲染面炸了）——否则歌词其实有却显示「加载失败」。
        lyricViewX?.let { lv ->
            try {
                lv.loadLyricDedup(buildLrcText(parsed))
                lv.visibility = View.VISIBLE
            } catch (le: Exception) {
                Logger.e("PlayerActivity", "applyLyricsToUI: LyricViewX load failed id=${activeLyricSongId}", le)
            }
        }
        tvNoLyricsFocus.visibility = View.GONE
        rvLyricsFocus.visibility = View.VISIBLE
        tvNoLyricsInline?.visibility = View.GONE
        tvNoLyricsPreview?.visibility = View.GONE
        rvLyricsPreview?.visibility = View.VISIBLE
        // 2026-09-29 修复：歌词异步加载（网络 fetch 实测 ~2.2s）若晚于 enterImmersive 调用才抵达，
        // enterImmersive 的 700ms 兜底补同步早已跑过、lyricsList 当时仍空 → 沉浸歌词永久空白，
        // 只能等下一行进度变化才刷新（暂停时永不刷新）。此处歌词一落盘立即补一次沉浸歌词刷新，
        // 与进度 tick 的刷新互为冗余，保证「进入沉浸后歌词才到」也能即时可见。updateImmersiveLyric
        // 自带 isImmersiveActive 守卫，常规播放页为 no-op。
        updateImmersiveLyric()
        if (isLyricsFocusMode) {
            lyricsFocusAdapter.notifyDataSetChanged()
            lyricsPreviewAdapter.notifyDataSetChanged()
        }
    }

    /**
     * 旋转重建后，把已加载歌词重新喂入新 inflate 的 lyricViewX（否则新 View 无数据 → 空白/不滚动/不高亮）。
     * 同时按当前播放进度定位到对应行，保证旋转瞬间歌词不跳变、与播放位置对齐。
     */
    private fun reapplyLyricViews() {
        if (lyricsList.isEmpty()) return
        lyricViewX?.let { lv ->
            lv.loadLyricDedup(buildLrcText(lyricsList))
            lv.visibility = View.VISIBLE
            val pos = (lastLyricPosition + currentLyricOffsetMs).toLong().coerceAtLeast(0L)
            lv.updateTime(pos)
        }
    }

    /**
     * 2026-09-27：把用户「歌词字体」同步到**非 RecyclerView 的两个歌词渲染面**——内嵌 LyricViewX
     * 与横屏沉浸式 4 行歌词；RecyclerView 面（rvLyricsFocus / rvLyricsPreview）由各自 adapter 的
     * applyStyle() 负责。四个面合起来才覆盖播放页全部歌词显示路径。
     *
     * 当前行用 [com.melodyflow.app.util.LyricStyleManager.styledLyricTypeface]（带字重 + 字体族守卫），
     * 其余行用常规字重，与 LyricAdapter 口径完全一致。
     */
    private fun applyLyricTypeface() {
        val tf = com.melodyflow.app.util.LyricStyleManager.getLyricTypeface()
        lyricViewX?.setLyricTypeface(tf)
        // 沉浸歌词**不参与**这里的字体同步：用户 2026-09-30 拍板沉浸模式固定用「志莽行书」艺术字
        //（见 ImmersiveLyricAdapter.ART_FONT_ASSET）。之前这里把 immLyric* 四个 TextView 一并
        // 设成设置里的歌词字体，正是"沉浸模式没有艺术字"的原因；RecyclerView 面的字体统一在
        // 各自 adapter 的 bind 阶段取，避免两处口径打架。
    }

    /**
     * ponytail: 歌词重复行修复。LyricViewX 1.3.1 的 loadLyric 实现为
     * 「主线程 reset() + 后台线程解析 + onLrcLoaded 中 lyricEntryList.addAll() 追加」
     * （反编译字节码确认：onLrcLoaded 只 addAll 不清空）。旋转横竖屏时 reapplyLyricViews
     * 与在途异步 applyLyricsToUI 会快速连发两次 loadLyric：第二次 reset 先于第一次
     * append 执行，随后两次 append 依次落到主线程 → 歌词整份叠加，表现为旋转后成片重复行。
     * 用 view tag 记录已载入文本指纹：同实例同文本直接跳过，保证每个实例对同一份歌词
     * 只喂一次，从根上消除 append 叠加竞态。
     */
    private fun com.dirror.lyricviewx.LyricViewX.loadLyricDedup(text: String?) {
        if (text == null) {
            loadLyric(null)
            tag = null
            return
        }
        val fingerprint = text.hashCode()
        if (tag as? Int == fingerprint) return
        loadLyric(text)
        tag = fingerprint
    }

    private fun showNoLyrics() {
        // V3: 关停内嵌歌词并复位（下次有词时 applyLyricsToUI 重新显示）
        lyricViewX?.let { lv ->
            lv.loadLyricDedup(null)
            lv.visibility = View.GONE
            lyricLoaded = false
        }
        tvNoLyricsFocus.visibility = View.VISIBLE
        // ponytail: F3 — 歌词加载失败/确认为空时提供手动匹配入口（LRCLIB 候选搜索弹窗）
        tvNoLyricsFocus.text = "歌词加载失败，点击手动匹配"
        tvNoLyricsFocus.setOnClickListener { showManualLyricMatchDialog() }
        rvLyricsFocus.visibility = View.GONE
        // V29: 封面模式下全屏歌词容器不可见，同步在内联位置给出提示（同样支持点击手动匹配）
        tvNoLyricsInline?.let { tv ->
            tv.visibility = View.VISIBLE
            tv.text = "歌词加载失败，点击手动匹配"
            tv.setOnClickListener { showManualLyricMatchDialog() }
        }
        tvNoLyricsPreview?.visibility = View.VISIBLE
        tvNoLyricsPreview?.text = "歌词加载失败"
        rvLyricsPreview?.visibility = View.GONE
    }

    // V3: 把解析后的 [LyricLine] 还原回 LRC 文本（LyricViewX.loadLyric 吃 LRC 文本，而非行模型）
    private fun buildLrcText(lines: List<LyricLine>): String = buildString(lines.size * 24) {
        for (l in lines) {
            val min = l.time / 60000
            val sec = (l.time % 60000) / 1000
            val ms = l.time % 1000
            append("[%02d:%02d.%02d]%s\n".format(min, sec, ms / 10, l.text))
        }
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

    // ponytail: 新拟物背景——取消全线视频背景（含普通风景/氛围/自定义）。
    // 仅鸣潮彩蛋歌曲保留视频背景 bg_mingchao_*，其余歌曲用新拟物浅色底（galaxyContainer 置空，露布局底层）。
    private fun setupBackground() {
        val song = currentSong ?: retainedSong
        val isSpecial = song != null && EasterEggManager.match(song) != null
        if (isSpecial) {
            createSpecialBackground()
        } else {
            clearBackgroundVideo()
        }
        applyPreset(currentPreset)
        // V3: 视频模式（现为渐变特殊模式）UI 同步
        applyVideoModeUi(isSpecial)
    }

    /**
     * 鸣潮彩蛋「特殊模式」动态渐变背景：取代原视频文件方案（产品决策 2026-09-15 取消视频背景打包）。
     * 纯 Canvas 缓动渐变，横竖屏通用、开销极低；galaxyContainer 承载于内容层之下。
     */
    private fun createSpecialBackground() {
        val container = galaxyContainer ?: return
        val existing = backgroundView as? com.melodyflow.app.ui.view.VideoBackgroundView
        if (existing == null) {
            // 鸣潮彩蛋视频背景（用户拍板恢复）：仅彩蛋歌打包 2 个小体积 mp4（合计约 2.3MB），普通歌曲无视频。
            val videoRes = if (Math.random() < 0.5) R.raw.bg_mingchao_1 else R.raw.bg_mingchao_2
            val video = com.melodyflow.app.ui.view.VideoBackgroundView(this).apply {
                layoutParams = android.widget.FrameLayout.LayoutParams(
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT
                )
                setVideoUri(android.net.Uri.parse("android.resource://${context.packageName}/$videoRes"))
            }
            container.removeAllViews()
            backgroundView = video
            container.addView(video)
        }
        container.visibility = View.VISIBLE
    }

    /** 非鸣潮歌曲：清空视频背景，galaxyContainer 置空露出布局浅色底。 */
    private fun clearBackgroundVideo() {
        backgroundView = null
        val container = galaxyContainer ?: return
        container.removeAllViews()
        container.visibility = View.GONE
    }

    /** ponytail: 切歌同步背景——鸣潮切渐变特殊模式，其余清空。 */
    private fun switchBackgroundForSong(song: com.melodyflow.app.model.Song) {
        if (EasterEggManager.match(song) != null) {
            createSpecialBackground()
        } else {
            clearBackgroundVideo()
        }
        // V3: 渐变特殊模式 UI 同步
        applyVideoModeUi(EasterEggManager.match(song) != null)
    }

    // V3: 鸣潮视频模式 UI 切换——隐藏封面圆盘、歌名作者上移白字、歌词居中（竖屏）；横屏标题上移
    private fun applyVideoModeUi(isVideo: Boolean) {
        val landscape = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
        val white = android.graphics.Color.WHITE
        val whiteSub = ContextCompat.getColor(this, R.color.overlay_text_secondary)
        val ink = ContextCompat.getColor(this, R.color.player_ink)
        val inkSub = ContextCompat.getColor(this, R.color.player_ink_sub)
        coverRingView?.visibility = if (isVideo) View.GONE else View.VISIBLE
        tvTitle.setTextColor(if (isVideo) white else ink)
        tvArtist.setTextColor(if (isVideo) whiteSub else inkSub)
        val root = rootLayout as? androidx.constraintlayout.widget.ConstraintLayout ?: return
        val cs = androidx.constraintlayout.widget.ConstraintSet()
        cs.clone(root)
        val TOP = androidx.constraintlayout.widget.ConstraintSet.TOP
        val BOTTOM = androidx.constraintlayout.widget.ConstraintSet.BOTTOM
        if (landscape) {
            if (isVideo) {
                cs.clear(R.id.tvTitle, BOTTOM)
                cs.connect(R.id.tvTitle, TOP, R.id.btnClose, BOTTOM, 16)
                cs.clear(R.id.tvArtist, BOTTOM)
                cs.connect(R.id.tvArtist, TOP, R.id.tvTitle, BOTTOM, 3)
            } else {
                cs.clear(R.id.tvTitle, TOP)
                cs.connect(R.id.tvTitle, BOTTOM, R.id.tvArtist, TOP, 0)
                cs.clear(R.id.tvArtist, TOP)
                cs.connect(R.id.tvArtist, BOTTOM, R.id.bottomBar, TOP, 0)
            }
        } else {
            if (isVideo) {
                cs.clear(R.id.lyricViewX, TOP)
                cs.clear(R.id.lyricViewX, BOTTOM)
                cs.connect(R.id.lyricViewX, TOP, R.id.btnClose, BOTTOM, (resources.displayMetrics.heightPixels * 0.22).toInt())
                cs.connect(R.id.lyricViewX, BOTTOM, R.id.bottomBar, TOP, 0)
                lyricViewX?.visibility = if (lyricLoaded) View.VISIBLE else View.GONE
                lyricViewX?.setCurrentColor(white)
                lyricViewX?.setNormalColor(whiteSub)
            } else {
                cs.clear(R.id.lyricViewX, TOP)
                cs.clear(R.id.lyricViewX, BOTTOM)
                cs.connect(R.id.lyricViewX, TOP, R.id.coverRingView, BOTTOM, 14)
                cs.connect(R.id.lyricViewX, BOTTOM, R.id.bottomBar, TOP, 0)
                lyricViewX?.visibility = if (lyricLoaded) View.VISIBLE else View.GONE
                lyricViewX?.setCurrentColor(ContextCompat.getColor(this, R.color.player_accent))
                lyricViewX?.setNormalColor(ContextCompat.getColor(this, R.color.player_ink_lyric))
            }
        }
        cs.applyTo(root)
    }

    // V20: 应用视觉预设
    private fun applyPreset(preset: com.melodyflow.app.ui.view.VisualPreset) {
        currentPreset = preset
        backgroundView?.applyPreset(preset)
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

    /** ponytail: 均衡器悬浮 overlay——主界面凸起按钮与更多对话框共用此入口 */
    private fun showEqualizerOverlay() {
        val audioSessionId = musicService?.getAudioSessionId() ?: 0
        val overlay = equalizerOverlay ?: com.melodyflow.app.ui.view.EqualizerOverlay(this).also {
            equalizerOverlay = it
        }
        val contentView = findViewById<ViewGroup>(android.R.id.content)
        overlay.attach(contentView)
        overlay.show(audioSessionId)
    }

    /**
     * 一起听歌（链接式）：把当前歌曲编码成 melodyflow://listen 深链并分享。
     * 好友打开该链接（或复制后打开软件）即弹出「一起听」邀请，点「立即一起听」即可播放同一首歌。
     */
    private fun shareListenTogetherLink(song: Song) {
        val link = buildString {
            append("melodyflow://listen?")
            append("song=").append(song.id)
            append("&src=").append(song.source)
            if (!song.mid.isNullOrBlank()) append("&mid=").append(song.mid)
            append("&name=").append(URLEncoder.encode(song.name, "UTF-8"))
            append("&artist=").append(URLEncoder.encode(song.artist ?: "", "UTF-8"))
        }
        val tip = "把下面链接发给好友，对方在悠音流打开即可和你一起听《${song.name}》🎧"
        AlertDialog.Builder(this)
            .setTitle("邀请好友一起听")
            .setMessage("$tip\n\n$link")
            .setPositiveButton("复制链接") { _, _ ->
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("melodyflow-listen", link))
                Toast.makeText(this, "链接已复制，去发给好友吧~", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("分享") { _, _ ->
                val si = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, "$tip\n$link")
                }
                startActivity(Intent.createChooser(si, "分享一起听链接"))
            }
            .setNeutralButton("取消", null)
            .show()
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

        // 一起听歌（链接式）：生成可分享深链 melodyflow://listen?...，好友打开软件即弹出邀请。
        // 不再走 LAN/REMOTE 实时同步房（后端已下线），而是把当前歌曲分享给好友一起听。
        view.findViewById<View>(R.id.btnListenTogether)?.setOnClickListener {
            dialog.dismiss()
            // 优先用意图传入的 retainedSong（带完整 name/artist），其次界面 currentSong；
            // 服务内重解析的歌常丢标题，不可作为链接元数据来源。
            val song = retainedSong ?: currentSong ?: musicService?.getCurrentSong()
            if (song == null) {
                Toast.makeText(this@PlayerActivity, "当前没有正在播放的歌曲", Toast.LENGTH_SHORT).show()
            } else {
                shareListenTogetherLink(song)
            }
        }

        // 播放模式（主控制区入口收进更多菜单，V3）
        view.findViewById<View>(R.id.btnPlayModeDialog)?.setOnClickListener {
            btnPlayMode.performClick()
            dialog.dismiss()
        }

        // 关闭对话框
        btnClose.setOnClickListener {
            dialog.dismiss()
        }

        // ponytail: Phase7-5 播放工具 4 入口（设计稿 §7 playertools）
        // FEAT-C 氛围空间（挂载：播放器「更多」浮窗）——已删除，普通视频背景能力整体下线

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
        // AI 钢琴谱（实时转录 · 瀑布流/键盘/乐谱），仅钢琴/纯器乐推荐
        view.findViewById<View>(R.id.btnPiano)?.setOnClickListener {
            dialog.dismiss()
            try {
                startActivity(Intent(this, com.melodyflow.app.piano.ui.PianoRollActivity::class.java))
            } catch (e: Exception) {
                Toast.makeText(this, "无法打开AI钢琴谱", Toast.LENGTH_SHORT).show()
            }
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
        // Music Insight：理解音乐——BPM/能量/情绪/频率分布/Song DNA（计划书 Understand Music）
        view.findViewById<View>(R.id.btnInsight)?.setOnClickListener {
            dialog.dismiss()
            val song = musicService?.getCurrentSong() ?: currentSong ?: retainedSong
            if (song == null) {
                Toast.makeText(this, "当前没有播放歌曲", Toast.LENGTH_SHORT).show()
            } else {
                startActivity(
                    Intent(this, MusicInsightActivity::class.java).putExtra("song", song)
                )
            }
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
            showEqualizerOverlay()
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

    /** 更新播放器顶部当前源胶囊（仅搜索入口带多源 options 时显示）。 */
    private fun updateSourcePill(song: Song) {
        if (sourceOptions.size <= 1) {
            tvSource?.visibility = View.GONE
            return
        }
        val (label, color) = sourceMeta(song.source) ?: run {
            tvSource?.visibility = View.GONE
            return
        }
        val density = resources.displayMetrics.density
        tvSource?.background = buildPillDrawable(color, true, density)
        tvSource?.setTextColor(android.graphics.Color.WHITE)
        tvSource?.text = label
        tvSource?.visibility = View.VISIBLE
    }

    /** 更新顶部音质切换胶囊：仅当前曲源支持多音质时显示，标签=当前档位。 */
    private fun updateQualityButton(song: Song) {
        val sourceEnum = com.melodyflow.app.model.MusicSource.entries
            .find { it.server == song.source || it.name.lowercase() == song.source }
        if (sourceEnum == null || !sourceEnum.supportsQualitySwitch) {
            btnQuality?.visibility = View.GONE
            return
        }
        val cur = com.melodyflow.app.data.PlaybackQualityStore.getLevel(sourceEnum.server)
        val label = sourceEnum.qualityLevels.find { it.first == cur }?.second ?: sourceEnum.qualityLevels.first().second
        btnQuality?.text = label
        btnQuality?.visibility = View.VISIBLE
    }

    /** 音质切换弹窗：列出当前源全部档位，点选即写入偏好并重播当前曲。 */
    private fun showQualitySwitchDialog() {
        val s = currentSong ?: return
        val sourceEnum = com.melodyflow.app.model.MusicSource.entries
            .find { it.server == s.source || it.name.lowercase() == s.source } ?: return
        val levels = sourceEnum.qualityLevels
        if (levels.isEmpty()) return
        val cur = com.melodyflow.app.data.PlaybackQualityStore.getLevel(sourceEnum.server)
        val labels = levels.map { it.second }.toTypedArray()
        android.app.AlertDialog.Builder(this)
            .setTitle("音质 · ${sourceEnum.displayName}")
            .setSingleChoiceItems(labels, levels.indexOfFirst { it.first == cur }.coerceAtLeast(0)) { d, which ->
                val (lvl, _) = levels[which]
                d.dismiss()
                if (lvl != cur) {
                    btnQuality?.text = levels[which].second
                    musicService?.switchQuality(sourceEnum.server, lvl)
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    /** 显示音源切换弹窗：列出同曲可选源，点选即切。 */
    private fun showSourceSwitchDialog() {
        if (sourceOptions.size <= 1 || currentSong == null) return
        val current = currentSong!!
        val dialog = com.google.android.material.bottomsheet.BottomSheetDialog(this)
        val view = layoutInflater.inflate(R.layout.dialog_source_switch, null)
        val grid = view.findViewById<GridLayout>(R.id.sourceGrid)
        val density = resources.displayMetrics.density
        for (opt in sourceOptions) {
            val (label, color) = sourceMeta(opt.source) ?: continue
            val isCurrent = opt.source == current.source && opt.id == current.id
            val pill = TextView(this).apply {
                text = label
                textSize = 13f
                gravity = android.view.Gravity.CENTER
                setTextColor(if (isCurrent) android.graphics.Color.WHITE else color)
                background = buildPillDrawable(color, isCurrent, density)
                val pad = (10f * density).toInt()
                setPadding(pad, (6f * density).toInt(), pad, (6f * density).toInt())
                setOnClickListener {
                    dialog.dismiss()
                    musicService?.switchSource(opt)
                }
            }
            grid.addView(pill)
        }
        dialog.setContentView(view)
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.show()
    }

    /** 半透明描边/实心胶囊 Drawable（与搜索结果源胶囊风格一致）。 */
    private fun buildPillDrawable(color: Int, filled: Boolean, density: Float): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 16f * density
            if (filled) {
                setColor(color)
            } else {
                setColor(androidx.core.graphics.ColorUtils.setAlphaComponent(color, 0x22))
                setStroke((1.5f * density).toInt(), color)
            }
        }
    }

    /** 平台源 → (显示文本, 品牌色)。 */
    private fun sourceMeta(source: String): Pair<String, Int>? {
        return when (source) {
            "netease" -> "网易" to ContextCompat.getColor(this, R.color.mf_platform_netease)
            "tencent", "qq" -> "QQ" to ContextCompat.getColor(this, R.color.mf_platform_qq)
            "kugou" -> "酷狗" to ContextCompat.getColor(this, R.color.mf_platform_kugou)
            "qishui" -> "汽水" to ContextCompat.getColor(this, R.color.mf_platform_soda)
            else -> null
        }
    }
}

// CQ: LyricsFocusAdapter 已独立搬迁至 LyricsFocusAdapter.kt

// ponytail: V6 双击封面唤起 3D 架的间隔阈值
private const val DOUBLE_CLICK_INTERVAL_MS = 350L

// 2026-09-30：沉浸歌词滚动的时间曲线（用户诉求「滚动再平滑一点」）。
// 每像素 2.2ms；按 3.6 句/屏算单行约 240px → 单次推进 ≈530ms（夹到 520ms 上限），
// 跨段跳转同样封顶，避免长距离时"嗖"地掠过。见 PlayerActivity.smoothScrollImmersiveLyric()。
private const val IMM_LYRIC_MS_PER_PX = 2.2f
private const val IMM_LYRIC_MIN_MS = 180
private const val IMM_LYRIC_MAX_MS = 520

/**
 * 「无动画对中」的兜底延迟（ms）：等 [PlayerActivity.jumpToCurrentAfterNextLayout] 的
 * 布局完成回调；若本次压根没有新的 layout 周期（例如行高与 padding 都没变），
 * 由这个延迟把定位补上，避免"当前行停在半截"。
 */
private const val IMM_LYRIC_JUMP_FALLBACK_MS = 400L

/** 「无动画对中」撞上正在跑的平滑滚动时的重试间隔（ms）与次数上限（合计最多多等约 1s）。 */
private const val IMM_LYRIC_JUMP_RETRY_MS = 250L
private const val IMM_LYRIC_JUMP_MAX_RETRY = 4

/**
 * 沉浸歌词"每屏句数"（用户 2026-09-30 追加口径："每次只出 3 到 4 句歌词就行了"）。
 * 行高 = 视口高 ÷ 本值，见 PlayerActivity.immersiveLyricItemHeight()。
 * 取 3.6 = 3 行完整 + 首尾各半行淡出；调大行更矮更密，调小行更高更疏。
 */
private const val IMM_LYRIC_VISIBLE_LINES = 3.6f

/** 沉浸歌词 item 的兜底行高（dp）：视口尚未量出高度时先用它，量到后会被真实行高覆盖。 */
private const val IMM_LYRIC_ITEM_H_DP = 46f
