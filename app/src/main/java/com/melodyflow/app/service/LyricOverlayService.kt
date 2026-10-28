package com.melodyflow.app.service

import android.animation.ValueAnimator
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.TextView
import com.melodyflow.app.MelodyFlowApp
import com.melodyflow.app.model.LyricLine
import com.melodyflow.app.util.LyricParser
import com.melodyflow.app.ui.view.lga.LgaMotion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.core.content.ContextCompat
import com.melodyflow.app.R

/**
 * G2: 悬浮歌词（桌面歌词）。
 *
 * - 系统级悬浮窗（TYPE_APPLICATION_OVERLAY），可拖动，半透明磨砂背景
 * - 歌词数据独立获取：currentSongFlow/getCurrentPosition 来自 MusicService
 *   （**自身直接 bind MusicService**；旧版曾借道 MainActivity.getLatestInstance()，
 *    而 MainActivity 老壳已作废、永不启动，该路径恒为 null，属历史遗留缺陷，已一并修正）
 * - 歌词文本用 repository.getLyrics 自取并按进度取当前行（500ms tick）
 * - v1 只显示文字；封面/多行等增强留后续
 * - 需要 SYSTEM_ALERT_WINDOW 权限（设置页开关引导授权）
 *
 * 动效（规范 §4.3「歌词悬浮窗：slideInVertically + fadeIn 出现，fadeOut 消失；
 * 位置变化使用 Animatable 平滑跟随」/ §4.4 减少动效直接跳终态）：
 * - 出现：[createOverlayView] 里 translationY(-12dp→0) + alpha(0→1)
 * - 消失：[fadeOutAndStop] 里 alpha→0 + translationY→-12dp，动画结束才真正 removeView/stopSelf
 * - 换行：[renderLine] 旧行淡出上移 → 换字 → 新行淡入回落（对应 slideInVertically + fadeIn 的列表语义）
 * - 拖动：跟手期间 1:1 直跟（动画会让手指与浮窗脱节），松手后若越界用 [settleIntoBounds]
 *   以 spring-soft 平滑贴回屏幕内 —— 这就是「位置变化平滑跟随」落点
 */
class LyricOverlayService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var windowManager: WindowManager
    private var overlayView: TextView? = null
    private var lyrics: List<LyricLine> = emptyList()
    private var currentSongId: String? = null
    private var lyricsLoaded = false
    private var lastRenderedLine: String? = null
    private var bound = false
    private var settleAnimator: ValueAnimator? = null
    private val handler = Handler(Looper.getMainLooper())

    /** 直连的 MusicService（替代已废弃的 MainActivity 静态实例桥） */
    @Volatile
    private var musicService: MusicService? = null

    private val serviceConn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            musicService = (binder as? MusicService.LocalBinder)?.getService()
            loadLyricsForCurrentSong()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            musicService = null
        }
    }

    private val tickRunnable = object : Runnable {
        override fun run() {
            updateCurrentLine()
            handler.postDelayed(this, TICK_MS)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // 关闭走 ACTION_STOP：先播退场动画，动画结束再 stopSelf —— 直接 stopService 会硬切消失
        if (intent?.action == ACTION_STOP) {
            fadeOutAndStop()
            return START_NOT_STICKY
        }
        // 先建视图 → 再 bind → 再起 tick。全部推迟到 onStartCommand，
        // 避免「只为关闭服务也被 onCreate 建一次窗」的闪烁
        if (overlayView == null) {
            createOverlayView()
            bindMusicService()
            handler.removeCallbacks(tickRunnable)
            handler.postDelayed(tickRunnable, TICK_MS)
        }
        loadLyricsForCurrentSong()
        return START_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacks(tickRunnable)
        settleAnimator?.cancel()
        settleAnimator = null
        scope.cancel()
        if (bound) {
            runCatching { unbindService(serviceConn) }
            bound = false
        }
        musicService = null
        removeOverlayNow()
        super.onDestroy()
    }

    private fun bindMusicService() {
        if (bound) return
        bound = runCatching {
            bindService(Intent(this, MusicService::class.java), serviceConn, Context.BIND_AUTO_CREATE)
        }.getOrDefault(false)
    }

    /** 创建可拖动悬浮窗（歌词文本视图） */
    private fun createOverlayView() {
        val tv = TextView(this).apply {
            text = "歌词将显示在这里"
            textSize = 16f
            setTextColor(ContextCompat.getColor(this@LyricOverlayService, R.color.overlay_text_primary))
            setBackgroundColor(ContextCompat.getColor(this@LyricOverlayService, R.color.overlay_scrim_mid))
            setPadding(dp(12), dp(8), dp(12), dp(8))
            typeface = Typeface.DEFAULT_BOLD
            maxWidth = dp(320)
        }
        lastRenderedLine = tv.text?.toString()
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(16)
            y = dp(160)
        }
        // 拖动：ACTION_DOWN 记录偏移，ACTION_MOVE 直跟，ACTION_UP 越界时平滑贴回
        var lastX = 0f
        var lastY = 0f
        var startX = 0
        var startY = 0
        tv.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    settleAnimator?.cancel()
                    lastX = event.rawX
                    lastY = event.rawY
                    startX = params.x
                    startY = params.y
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = startX + (event.rawX - lastX).toInt()
                    params.y = startY + (event.rawY - lastY).toInt()
                    runCatching { windowManager.updateViewLayout(tv, params) }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    settleIntoBounds(tv, params)
                    true
                }
                else -> false
            }
        }

        // 出现动画：先摆到「上方 12dp + 全透明」，addView 后再收敛到终态
        val reduceMotion = LgaMotion.reducedMotion(this)
        if (!reduceMotion) {
            tv.alpha = 0f
            tv.translationY = -dp(12).toFloat()
        }
        runCatching { windowManager.addView(tv, params) }
        overlayView = tv
        if (!reduceMotion) {
            tv.animate().alpha(1f).translationY(0f)
                .setDuration(LgaMotion.DUR_MEDIUM)
                .setInterpolator(LgaMotion.springSoft(this))
                .start()
        }
    }

    /**
     * 松手后把越界的悬浮窗平滑贴回屏幕内。
     * 拖动过程本身必须 1:1 跟手（加动画会脱节），平滑只作用于「位置变化」的收尾。
     * Reduce Motion 时直接落位。
     */
    private fun settleIntoBounds(tv: TextView, params: WindowManager.LayoutParams) {
        val dm = resources.displayMetrics
        val maxX = (dm.widthPixels - tv.width).coerceAtLeast(0)
        val maxY = (dm.heightPixels - tv.height).coerceAtLeast(0)
        val targetX = params.x.coerceIn(0, maxX)
        val targetY = params.y.coerceIn(0, maxY)
        if (targetX == params.x && targetY == params.y) return
        if (LgaMotion.reducedMotion(this)) {
            params.x = targetX
            params.y = targetY
            runCatching { windowManager.updateViewLayout(tv, params) }
            return
        }
        val fromX = params.x
        val fromY = params.y
        settleAnimator?.cancel()
        settleAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = LgaMotion.DUR_MEDIUM
            interpolator = LgaMotion.springSoft(this@LyricOverlayService)
            addUpdateListener { animator ->
                val t = animator.animatedValue as Float
                params.x = fromX + ((targetX - fromX) * t).toInt()
                params.y = fromY + ((targetY - fromY) * t).toInt()
                runCatching { windowManager.updateViewLayout(tv, params) }
            }
            start()
        }
    }

    /** 退场：淡出 + 上移，动画结束后才移除窗口并停服 */
    private fun fadeOutAndStop() {
        handler.removeCallbacks(tickRunnable)
        val tv = overlayView
        if (tv == null || LgaMotion.reducedMotion(this)) {
            removeOverlayNow()
            stopSelf()
            return
        }
        tv.animate().cancel()
        tv.animate().alpha(0f).translationY(-dp(12).toFloat())
            .setDuration(LgaMotion.DUR_MEDIUM)
            .setInterpolator(LgaMotion.decelerate(this))
            .withEndAction {
                removeOverlayNow()
                stopSelf()
            }
            .start()
    }

    private fun removeOverlayNow() {
        overlayView?.let { runCatching { windowManager.removeView(it) } }
        overlayView = null
        lastRenderedLine = null
    }

    /** 从 MusicService 取当前歌曲，加载其歌词 */
    private fun loadLyricsForCurrentSong() {
        val service = musicService ?: return
        val song = service.getCurrentSong() ?: return
        if (song.id == currentSongId) return
        currentSongId = song.id
        lyricsLoaded = false
        scope.launch {
            val repo = (application as MelodyFlowApp).repository
            val lrc = withContext(Dispatchers.IO) {
                repo.getLyrics(song.id, source = com.melodyflow.app.model.MusicSource.entries.firstOrNull { it.server == song.source || it.name.lowercase() == song.source }, mid = song.mid, title = song.name, artist = song.artist)
            }
            lyrics = LyricParser.parse(lrc ?: "")
            lyricsLoaded = true
        }
    }

    /** 按播放进度更新当前歌词行 */
    private fun updateCurrentLine() {
        if (!lyricsLoaded || lyrics.isEmpty()) return
        val service = musicService ?: return
        val position = service.getCurrentPosition()
        var current: LyricLine? = null
        for (line in lyrics) {
            if (line.time <= position) current = line else break
        }
        renderLine(current?.text ?: "♪")
    }

    /**
     * 换行：旧行淡出上移 → 换字 → 新行淡入从下方回落。
     * 500ms tick 下绝大多数换行不会重叠；偶发重叠时 cancel 后从当前值重起，不闪。
     */
    private fun renderLine(text: String) {
        val tv = overlayView ?: return
        if (text == lastRenderedLine) return
        lastRenderedLine = text
        if (LgaMotion.reducedMotion(this)) {
            tv.alpha = 1f
            tv.translationY = 0f
            tv.text = text
            return
        }
        val dy = dp(4).toFloat()
        tv.animate().cancel()
        tv.animate().alpha(0f).translationY(-dy)
            .setDuration(LgaMotion.DUR_FAST)
            .setInterpolator(LgaMotion.decelerate(this))
            .withEndAction {
                tv.text = text
                tv.translationY = dy
                tv.animate().alpha(1f).translationY(0f)
                    .setDuration(LgaMotion.DUR_MEDIUM)
                    .setInterpolator(LgaMotion.springSoft(this))
                    .start()
            }
            .start()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    companion object {
        private const val TICK_MS = 500L
        const val ACTION_START = "com.melodyflow.app.action.LYRIC_OVERLAY_START"
        const val ACTION_STOP = "com.melodyflow.app.action.LYRIC_OVERLAY_STOP"

        fun isOverlayEnabled(context: Context): Boolean =
            context.getSharedPreferences("MelodyFlow", Context.MODE_PRIVATE)
                .getBoolean("lyric_overlay_enabled", false)

        fun setOverlayEnabled(context: Context, enabled: Boolean) {
            context.getSharedPreferences("MelodyFlow", Context.MODE_PRIVATE)
                .edit().putBoolean("lyric_overlay_enabled", enabled).apply()
        }

        fun start(context: Context) {
            context.startService(Intent(context, LyricOverlayService::class.java).setAction(ACTION_START))
        }

        /** 走 ACTION_STOP 而非 stopService：给服务一次播退场动画的机会 */
        fun stop(context: Context) {
            context.startService(Intent(context, LyricOverlayService::class.java).setAction(ACTION_STOP))
        }
    }
}
