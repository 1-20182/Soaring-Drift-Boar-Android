package com.melodyflow.app.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import com.melodyflow.app.MelodyFlowApp
import com.melodyflow.app.data.MusicRepository
import com.melodyflow.app.model.LyricLine
import com.melodyflow.app.model.Song
import com.melodyflow.app.util.LyricParser
import com.melodyflow.app.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * G2: 悬浮歌词（桌面歌词）。
 *
 * - 系统级悬浮窗（TYPE_APPLICATION_OVERLAY），可拖动，半透明磨砂背景
 * - 歌词数据独立获取：currentSongFlow/getCurrentPosition 来自 MusicService（经 MainActivity 实例），
 *   歌词文本用 repository.getLyrics 自取并按进度取当前行（500ms tick）
 * - v1 只显示文字；封面/多行等增强留后续
 * - 需要 SYSTEM_ALERT_WINDOW 权限（设置页开关引导授权）
 */
class LyricOverlayService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var windowManager: WindowManager
    private var overlayView: TextView? = null
    private var lyrics: List<LyricLine> = emptyList()
    private var currentSongId: String? = null
    private var lyricsLoaded = false
    private val handler = Handler(Looper.getMainLooper())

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
        createOverlayView()
        handler.postDelayed(tickRunnable, TICK_MS)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        loadLyricsForCurrentSong()
        return START_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacks(tickRunnable)
        scope.cancel()
        overlayView?.let { runCatching { windowManager.removeView(it) } }
        overlayView = null
        super.onDestroy()
    }

    /** 创建可拖动悬浮窗（歌词文本视图） */
    private fun createOverlayView() {
        val tv = TextView(this).apply {
            text = "歌词将显示在这里"
            textSize = 16f
            setTextColor(0xEEFFFFFF.toInt())
            setBackgroundColor(0x66000000.toInt())
            setPadding(dp(12), dp(8), dp(12), dp(8))
            typeface = Typeface.DEFAULT_BOLD
            maxWidth = dp(320)
        }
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
        // 拖动：ACTION_DOWN 记录偏移，ACTION_MOVE 更新位置
        var lastX = 0f
        var lastY = 0f
        var startX = 0
        var startY = 0
        tv.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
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
                else -> false
            }
        }
        runCatching { windowManager.addView(tv, params) }
        overlayView = tv
    }

    /** 从 MusicService（经 MainActivity 实例）取当前歌曲，加载其歌词 */
    private fun loadLyricsForCurrentSong() {
        val service = MainActivity.getLatestInstance()?.musicService ?: return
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
        val service = MainActivity.getLatestInstance()?.musicService ?: return
        val position = service.getCurrentPosition()
        var current: LyricLine? = null
        for (line in lyrics) {
            if (line.time <= position) current = line else break
        }
        overlayView?.text = current?.text ?: "♪"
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

        fun stop(context: Context) {
            context.stopService(Intent(context, LyricOverlayService::class.java))
        }
    }
}
