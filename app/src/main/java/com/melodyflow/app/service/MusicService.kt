package com.melodyflow.app.service

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.media.AudioManager
import android.media.MediaMetadataRetriever
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.support.v4.media.MediaBrowserCompat
import android.support.v4.media.MediaDescriptionCompat
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.core.app.NotificationCompat
import androidx.media.MediaBrowserServiceCompat
import androidx.media.session.MediaButtonReceiver
import com.bumptech.glide.Glide
import com.melodyflow.app.R
import com.melodyflow.app.data.CacheManager
import com.melodyflow.app.data.MusicRepository
import com.melodyflow.app.model.MusicSource
import com.melodyflow.app.model.MusicSourceManager
import com.melodyflow.app.model.Song
import com.melodyflow.app.model.UnplayableSongsHolder
// ponytail: 不再直接 import PlayerActivity — 用 ComponentName 解耦 service→ui 架构违规
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap

class MusicService : MediaBrowserServiceCompat() {

    companion object {
        const val CHANNEL_ID = "melodyflow_playback_channel"
        const val NOTIFICATION_ID = 1
        // ponytail: V23 电台模式等待异步追加的最大重试次数（每次 400ms）
        const val RADIO_APPEND_MAX_RETRIES = 10
        const val ACTION_PLAY_PAUSE = "action_play_pause"
        const val ACTION_PLAY_SONG = "action_play_song"
        const val ACTION_NEXT = "action_next"
        const val ACTION_PREVIOUS = "action_previous"
        const val ACTION_STOP = "action_stop"
        const val ACTION_SONG_CHANGED = "action_song_changed"
        const val ACTION_SET_SLEEP_TIMER = "action_set_sleep_timer"
        const val ACTION_CANCEL_SLEEP_TIMER = "action_cancel_sleep_timer"
        const val ACTION_SLEEP_TIMER_FIRED = "action_sleep_timer_fired"
        const val EXTRA_TIMER_MINUTES = "timer_minutes"
        const val EXTRA_TIMER_MODE = "timer_mode"
        const val EXTRA_TIMER_SONGS = "timer_songs"
        const val ACTION_WIDGET_REFRESH = "com.melodyflow.app.ACTION_WIDGET_REFRESH"
        const val ACTION_SET_SPATIAL_AUDIO = "action_set_spatial_audio"
        const val EXTRA_SPATIAL_AUDIO_ENABLED = "spatial_audio_enabled"
        const val EXTRA_SONG_TITLE = "song_title"
        const val EXTRA_SONG_ARTIST = "song_artist"
        const val EXTRA_SONG_PIC = "song_pic"
        const val EXTRA_SONG_SOURCE = "song_source"
        const val EXTRA_IS_PLAYING = "is_playing"
        const val EXTRA_POSITION = "position"
        const val EXTRA_DURATION = "duration"
        private const val WIDGET_PROVIDER_4X1 = "com.melodyflow.app.widget.SpectrumWidgetProvider4x1"
        private const val WIDGET_PROVIDER_4X2 = "com.melodyflow.app.widget.SpectrumWidgetProvider4x2"
        private const val RETRY_DELAY_MS = 30 * 60 * 1000L // 30 minutes before allowing retry

        /** G4: 脱机模式开关（SettingsActivity 可切换）。开启后只播缓存/本地文件 */
        fun isOfflineModeEnabled(context: android.content.Context): Boolean =
            context.getSharedPreferences("MelodyFlow", android.content.Context.MODE_PRIVATE)
                .getBoolean("offline_mode", false)

        /**
         * 省流量模式已收归 [com.melodyflow.app.util.DataSaver] 统一裁决（2026-09-26）。
         * 原 `data_saver_enabled` 键全仓库只有「读」没有「写」，UI 早已随旧 SettingsActivity 删除，
         * 默认 true 长期静默生效且语义反了（"省流量"却在整曲下载）。切勿再在本地新增开关读取。
         */
    }

    enum class SleepTimerMode {
        OFF,           // 未开启
        FIXED_TIME,    // 固定时长（15/30/60分钟）
        END_OF_SONG,   // 播放完当前歌曲
        AFTER_SONGS    // 播放完指定数量的歌曲
    }

    private fun notifySongChanged(song: Song?) {
        _currentSong.value = song
        notifyWidgetRefresh()
    }

    private fun notifyPlayStateChanged(isPlaying: Boolean) {
        _isPlaying.value = isPlaying
        updateWifiLock(isPlaying)
        notifyWidgetRefresh()
    }

    // J2: WifiLock 跟随播放状态。所有播放状态变更都汇聚到 notifyPlayStateChanged，故在此收口。
    // 本地文件播放不需要占用 Wi-Fi，只在播放在线流时持锁。
    private fun updateWifiLock(hold: Boolean) {
        try {
            val needLock = hold && isCurrentSongStreaming()
            if (needLock) {
                if (wifiLock == null) {
                    val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                    val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                    } else {
                        @Suppress("DEPRECATION")
                        WifiManager.WIFI_MODE_FULL_HIGH_PERF
                    }
                    wifiLock = wm?.createWifiLock(mode, "MelodyFlow:playback")?.apply {
                        setReferenceCounted(false)
                    }
                }
                wifiLock?.let { if (!it.isHeld) it.acquire() }
            } else {
                wifiLock?.let { if (it.isHeld) it.release() }
            }
        } catch (e: Exception) {
            android.util.Log.w("MusicService", "updateWifiLock failed: ${e.message}")
        }
    }

    // 本地文件 / 已缓存文件走 file 路径，无需 Wi-Fi 锁
    private fun isCurrentSongStreaming(): Boolean {
        val path = currentPlayingPath ?: return true
        return path.startsWith("http://", true) || path.startsWith("https://", true)
    }

    // ponytail: 字符串 ComponentName 定向广播到两个频谱小组件，避免 service 反向 import widget/ 架构违规。
    // 封面 bitmap 不通过广播传（Binder 上限），由 widget 自行用 Glide 解码 pic URL。
    private fun notifyWidgetRefresh() {
        val song = getCurrentSong()
        val playing = isPlaying()
        val position = try { mediaPlayer?.currentPosition?.toLong() ?: 0L } catch (_: Exception) { 0L }
        val duration = try { mediaPlayer?.duration?.toLong() ?: 0L } catch (_: Exception) { 0L }
        val intent = Intent(ACTION_WIDGET_REFRESH).apply {
            putExtra(EXTRA_SONG_TITLE, song?.name ?: "")
            putExtra(EXTRA_SONG_ARTIST, song?.artist ?: "")
            putExtra(EXTRA_SONG_PIC, song?.pic ?: "")
            putExtra(EXTRA_SONG_SOURCE, song?.source ?: "")
            putExtra(EXTRA_IS_PLAYING, playing)
            putExtra(EXTRA_POSITION, position)
            putExtra(EXTRA_DURATION, duration)
        }
        intent.component = ComponentName(packageName, WIDGET_PROVIDER_4X1)
        sendBroadcast(intent)
        intent.component = ComponentName(packageName, WIDGET_PROVIDER_4X2)
        sendBroadcast(intent)
    }

    private fun notifyError(message: String) {
        _errorMessage.value = message
    }

    private fun notifySongCompleted() {
        _songCompleted.value = System.currentTimeMillis()
    }

    // ponytail: F7 Widget 已删除，notifyWidgetUpdate 不再需要

    // StateFlow-based state management
    private val _currentSong = MutableStateFlow<Song?>(null)
    val currentSongFlow: StateFlow<Song?> = _currentSong.asStateFlow()

    private val _isPlaying = MutableStateFlow(false)
    val isPlayingFlow: StateFlow<Boolean> = _isPlaying.asStateFlow()

    private val _playbackProgress = MutableStateFlow(0L)
    val playbackProgressFlow: StateFlow<Long> = _playbackProgress.asStateFlow()

    private val _playbackDuration = MutableStateFlow(0L)
    val playbackDurationFlow: StateFlow<Long> = _playbackDuration.asStateFlow()

    private val _playMode = MutableStateFlow(PlayMode.SEQUENCE)
    val playModeFlow: StateFlow<PlayMode> = _playMode.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessageFlow: StateFlow<String?> = _errorMessage.asStateFlow()

    private val _songCompleted = MutableStateFlow(0L)
    val songCompletedFlow: StateFlow<Long> = _songCompleted.asStateFlow()

    private val _playlist = MutableStateFlow<List<Song>>(emptyList())
    val playlistFlow: StateFlow<List<Song>> = _playlist.asStateFlow()

    // Audio focus management
    private var audioManager: AudioManager? = null
    private var isAudioFocusGranted = false
    // ponytail: 记住失去焦点前是否在播放，AUDIOFOCUS_GAIN 时恢复
    private var wasPlayingBeforeFocusLoss = false

    // ponytail: A2 — 耳机/蓝牙断开自动暂停。ACTION_AUDIO_BECOMING_NOISY 在拔掉有线耳机、
    // 断开蓝牙音频时由系统广播；音频焦点(AudioFocus)不覆盖该场景，必须独立处理。
    private val becomingNoisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                try {
                    if (mediaPlayer?.isPlaying == true) pause()
                } catch (_: Exception) {
                    // ponytail: 后台 MediaPlayer 状态异常时静默
                }
            }
        }
    }

    private val audioFocusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                // Permanent loss - pause playback
                isAudioFocusGranted = false
                // ponytail: try-catch 防止 mediaPlayer 已被系统回收时 isPlaying 抛异常
                wasPlayingBeforeFocusLoss = try { mediaPlayer?.isPlaying == true } catch (_: Exception) { false }
                pause()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                // Temporary loss (e.g., notification sound, incoming call) - pause
                isAudioFocusGranted = false
                wasPlayingBeforeFocusLoss = try { mediaPlayer?.isPlaying == true } catch (_: Exception) { false }
                pause()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                // Lower volume (duck) — keep playing at reduced volume, do NOT pause
                // ponytail: 之前错误地调用 pause()，导致切后台收到 CAN_DUCK 时误停播放
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        mediaPlayer?.setVolume(0.2f, 0.2f)
                    }
                } catch (_: Exception) {}
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                // Regained focus - restore volume and resume if was playing before
                isAudioFocusGranted = true
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        mediaPlayer?.setVolume(1.0f, 1.0f)
                    }
                } catch (_: Exception) {}
                if (wasPlayingBeforeFocusLoss && isPlayerPrepared) {
                    try {
                        if (mediaPlayer?.isPlaying != true) {
                            mediaPlayer?.start()
                            handler.post(updateProgressRunnable)
                            notifyPlayStateChanged(true)
                        }
                    } catch (_: Exception) {
                        // ponytail: player 在后台可能已被回收，恢复失败时静默处理
                        android.util.Log.w("MusicService", "Failed to resume after focus gain")
                    }
                }
                wasPlayingBeforeFocusLoss = false
            }
        }
    }

    private lateinit var mediaSession: MediaSessionCompat
    @Volatile
    private var mediaPlayer: ExoPlayerEngine? = null
    private var isPlayerPrepared = false
    // B1: 音量归一化——LoudnessEnhancer 跟随播放引擎生命周期，释放旧 player 时一并 release
    private var loudnessEnhancer: android.media.audiofx.LoudnessEnhancer? = null

    // J2: 前台服务只保证进程不被回收，不保证 Wi-Fi 不进省电轮询。
    // 本项目以在线流播放为主，息屏后 Wi-Fi 降频会造成缓冲欠载 → 断流。
    // CPU 侧由 MediaPlayer.setWakeMode(PARTIAL_WAKE_LOCK) 负责，这里只补 Wi-Fi 侧。
    private var wifiLock: WifiManager.WifiLock? = null

    // J2: 记录当前 setDataSource 的路径，用于区分在线流与本地/已缓存文件
    @Volatile private var currentPlayingPath: String? = null

    /** B1: 释放响度增强器（native 资源，MediaPlayer 释放后会话已销毁，必须手动 release） */
    private fun releaseLoudnessEnhancer() {
        try {
            loudnessEnhancer?.release()
        } catch (_: Exception) {
        }
        loudnessEnhancer = null
    }

    // J1: 小部件 1Hz AlarmManager 自续期循环已删除（SpectrumWidgetProvider.scheduleTickIfNeeded），
    // 改由本服务既有的 1 秒 Handler 循环节流推送（2s 一次 + 息屏停推）。
    // 状态变化（播放/暂停/切歌）仍走 notifySongChanged / notifyPlayStateChanged 立即推送。
    @Volatile private var lastWidgetRefreshAt = 0L
    private val handler = Handler(Looper.getMainLooper())
    private val serviceJob = SupervisorJob()
    private val serviceScope = CoroutineScope(Dispatchers.Main + serviceJob)
    private lateinit var cacheManager: CacheManager
    private lateinit var musicRepository: MusicRepository
    // ponytail: 整曲落盘预缓存（下一首秒开）。旧 maybePreloadNext 只预取 URL，切歌仍走网络首包缓冲。
    private lateinit var nextPreloader: NextTrackPreloader

    // ponytail: 会话级封面缓存上限 4 张（access-order LRU，最久未用先淘汰），防 Bitmap 无界积累撑爆内存；
    // 超过这约数后切回的旧封面需重拉，但换来有界内存上限。
    private val albumArtCache: MutableMap<String, Bitmap> = java.util.Collections.synchronizedMap(
        object : java.util.LinkedHashMap<String, Bitmap>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>): Boolean = size > 4
        }
    )
    private var cachedNotificationSongId: String? = null
    private var cachedNotificationBitmap: Bitmap? = null

    inner class LocalBinder : android.os.Binder() {
        fun getService(): MusicService = this@MusicService
    }

    private val binder = LocalBinder()

    override fun onBind(intent: Intent?): IBinder {
        // Let MediaBrowserServiceCompat handle MediaBrowser connections (for Android Auto/TV)
        // Only use LocalBinder for internal app binding
        return if (intent?.action == MediaBrowserServiceCompat.SERVICE_INTERFACE) {
            // ponytail: super.onBind 时序异常时可能返回 null，留 local binder 兜底，避免 NPE
            super.onBind(intent) ?: binder
        } else {
            binder
        }
    }

    private val playlist = mutableListOf<Song>()
    private var currentIndex = 0
    private var playMode = PlayMode.SEQUENCE
    private var playJob: Job? = null

    private var songFailCount = 0
    private val failedSongIds = mutableSetOf<String>()

    // 试听片段兜底：记录已对哪首歌做过「跨源找完整版」，防止 30s 片段→跨源→又 30s 片段 死循环。
    // 切到不同歌曲时在 playCurrentWithSource 重置。
    @Volatile
    private var trialFallbackTriedFor: String? = null

    // ponytail: 电台模式——播放列表剩余不足时自动追加新歌，避免3首一断
    var radioSource: String? = null // "netease" or "tencent"
    var isRadioMode: Boolean = false
    // V22: 电台预取锁 — 防止并发 maybeFetchMoreRadio 重复请求
    private var isRadioFetching = false
    // ponytail: V23 电台末尾等待异步追加的重试计数（playNext 400ms 重试，用尽后回跳兜底）
    private var radioAppendRetries = 0

    private var playbackVersion = 0

    // ponytail: 当前歌曲的瞬时错误重试计数，切歌时清零
    private var retryCountForCurrentSong = 0
    // ponytail: 瞬时错误重试时保存的播放位置——URL 过期重试后 seek 回该位置，避免从头播放
    private var pendingSeekOnPrepare: Int = -1
    // ponytail: 最近已知的播放位置——updateProgressRunnable 每秒更新，onError 时 mp.currentPosition 不可靠（返回0），用它作为重试 seek 位置
    @Volatile private var lastKnownPosition: Int = 0

    private var playbackSpeed = 1.0f

    // ponytail: 杜比全景声/空间音频——靠系统 AudioAttributes 触发，不自行解码 E-AC-3 JOC。
    // 开启后 setSpatializationType(AUTO) 让 Android 12+ 系统服务对支持设备应用空间化，
    // CONTENT_TYPE_MUSIC + USAGE_MEDIA 已触发系统杜比处理，二者叠加即「全景声+空间音频」。
    // 天花板：仅对支持设备生效（小米/三星杜比认证机型、Pixel 空间音频耳塞）；无硬件时无副作用。
    // 升级路径：接入 ExoPlayer + Dolby Passthrough，支持 E-AC-3 JOC 码流直通功放。
    @Volatile private var spatialAudioEnabled: Boolean = false
    // ponytail: 暴露给 PlayerActivity 做可视化联动——收集此 flow 驱动粒子进度条扩散环
    private val _spatialAudioEnabledFlow = kotlinx.coroutines.flow.MutableStateFlow(false)
    val spatialAudioEnabledFlow: kotlinx.coroutines.flow.StateFlow<Boolean> = _spatialAudioEnabledFlow

    // 预加载：剩余<30s 时预取下一首 URL，切歌秒播（失败静默，零回归）
    private var enablePreload = true
    private var prefetchedSongId: String? = null
    private val prefetchedUrls = ConcurrentHashMap<String, List<String>>()

    // Sleep timer
    private var sleepTimerEndTime: Long = 0
    private var isSleepTimerActive = false
    private var sleepTimerMode: SleepTimerMode = SleepTimerMode.OFF
    private var remainingSongsCount: Int = 0

    // V3.6: 渐弱定时器
    private var volumeFader: com.melodyflow.app.util.VolumeFader? = null
    private var isSleepFadeInProgress = false

    enum class PlayMode {
        SEQUENCE, RANDOM, SINGLE, LOOP
    }

    private val updateProgressRunnable = object : Runnable {
        override fun run() {
            try {
                mediaPlayer?.let { player ->
                    // ponytail: isPlayerPrepared 为 false 时跳过轮询——player 已损坏或未就绪，
                    // 后台持续轮询会触发 IllegalStateException 崩溃
                    if (!isPlayerPrepared) {
                        handler.removeCallbacks(this)
                        return
                    }
                    if (player.isPlaying) {
                        // ponytail: 每秒快照播放位置，onError 时 mp.currentPosition 不可靠（返回0），用它做重试 seek 位置
                        try { lastKnownPosition = player.currentPosition } catch (_: Exception) {}
                        updatePlaybackState(PlaybackStateCompat.STATE_PLAYING)
                        maybePreloadNext(player)
                        maybeStartSleepFade(player)
                        maybePushWidgetRefresh()   // J1: 取代 widget 自己的 AlarmManager 循环
                    }
                }
            } catch (e: Exception) {
                // ponytail: MediaPlayer 在后台可能进入异常状态（如被系统回收），
                // 停止轮询而不是静默跳过，避免每秒反复触发异常
                android.util.Log.w("MusicService", "Progress update failed, stopping: ${e.message}")
                handler.removeCallbacks(this)
                return
            }
            handler.postDelayed(this, 1000)
        }
    }

    // J1: 节流推送小组件刷新——2s 一次，息屏停推（息屏时小部件不可见，推送纯浪费）。
    // 亮屏后下一拍（≤1s）自动恢复。功耗从 1Hz 系统闹钟唤醒降为进程内广播（进程本来就在跑）。
    private fun maybePushWidgetRefresh() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastWidgetRefreshAt < 2_000L) return
        lastWidgetRefreshAt = now
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        if (!pm.isInteractive()) return
        notifyWidgetRefresh()
    }

    /**
     * 预加载下一首：剩余<30s 时预取下一首的播放 URL 并缓存，
     * [playCurrentWithSource] 切歌时优先消费该缓存，实现秒播。
     * 仅 SEQUENCE/LOOP 生效（RANDOM 不可预测，SINGLE 无下一首）。
     * 全程失败静默，不影响播放。
     */
    private fun maybePreloadNext(player: ExoPlayerEngine) {
        if (!enablePreload) return
        if (playlist.isEmpty()) return
        if (playMode == PlayMode.RANDOM || playMode == PlayMode.SINGLE) return
        // 顺序播放的末曲没有「下一首」可预取（会自动停），预取首曲纯属浪费流量
        if (playMode == PlayMode.SEQUENCE && currentIndex >= playlist.size - 1) return
        val duration = try { player.duration } catch (e: Exception) { return } ?: return
        val position = try { player.currentPosition } catch (e: Exception) { return } ?: return
        // ponytail: 提前预缓存窗口——剩余<90s 或 进度>25% 即铺下一首整曲，比旧60s/45%窗口更早，弱网不怕切歌等待
        if (!nextPreloader.shouldTrigger(position, duration)) return
        val nextIndex = (currentIndex + 1) % playlist.size
        if (nextIndex == currentIndex) return
        val nextSong = playlist[nextIndex]
        if (prefetchedSongId == nextSong.id) return
        prefetchedSongId = nextSong.id
        serviceScope.launch(Dispatchers.IO) {
            try {
                // 已缓存或本地文件则无需预取 URL
                val cachedPath = cacheManager.getCachePath(nextSong.id)
                if (cachedPath != null && java.io.File(cachedPath).exists()) return@launch
                val nextUrl = nextSong.url
                if (nextUrl != null && !nextUrl.startsWith("http") && java.io.File(nextUrl).exists()) return@launch
                // ponytail: Qishui 歌曲走 vid→douyin 预加载，vid 失败走 Meting fallback
                val urls = if (nextSong.source == com.melodyflow.app.model.MusicSource.QISHUI.name.lowercase()) {
                    val vidUrl = if (!nextSong.vid.isNullOrBlank()) musicRepository.getQishuiSongUrl(nextSong.vid.orEmpty()) else null
                    if (!vidUrl.isNullOrBlank()) {
                        listOf(vidUrl)
                    } else {
                        val query = "${nextSong.name} ${nextSong.artist}".trim()
                        val fallbackUrl = if (query.isNotBlank()) musicRepository.getQishuiFallbackUrl(query, nextSong.artist) else null
                        if (!fallbackUrl.isNullOrBlank()) listOf(fallbackUrl) else emptyList()
                    }
                } else {
                    // ponytail: 按歌曲自身 source 选源预加载，避免 QQ 歌曲用网易云 Meting API 导致下一首必败
                    val nextSongSource = nextSong.source.let { src ->
                        com.melodyflow.app.model.MusicSource.entries.find { it.server == src || it.name.lowercase() == src }
                    }
                    if (nextSongSource != null) {
                        musicRepository.getSongUrlFromSource(nextSong.id, nextSongSource, nextSong.mid)
                    } else {
                        musicRepository.getSongUrlCandidatesWithFallback(nextSong.id, nextSong.mid)
                    }
                }
                if (urls.isNotEmpty() && urls.any { it.isNotBlank() }) {
                    prefetchedUrls[nextSong.id] = urls
                    android.util.Log.d("MusicService", "Preloaded ${urls.size} URLs for next song ${nextSong.id}")
                    // 2026-09-26 流量修复：整曲落盘预缓存是本 App 头号流量来源——它会把下一首
                    // **完整音频**（无损可达 30MB+）提前下载到本地，用户一旦跳过就白烧。
                    // 旧实现挂在 default=true 且**无任何 UI 可写**的 `data_saver_enabled` 上，
                    // 等于永久开启。现改由 DataSaver 统一裁决：
                    //   省流量模式开 → 一律不预缓存整曲；
                    //   省流量模式关 → 仅 Wi-Fi 下预缓存，蜂窝网只解析 URL（轻量）。
                    if (com.melodyflow.app.util.DataSaver.allowFullTrackPreload(applicationContext)) {
                        // ponytail: 顺带做整曲落盘预缓存——URL 已解析，喂给 preloader 下载完整音频，
                        // 切歌时优先取本地文件秒开，不再等网络首包缓冲。
                        nextPreloader.plan(nextSong, cachedPath) { urls }
                    }
                }
            } catch (e: Exception) {
                android.util.Log.w("MusicService", "Preload next failed: ${e.message}")
            }
        }
    }

    // ponytail: 电台模式自动追加——剩余<2首时预取新歌，避免3首一断
    // ceiling: 并发追加若API慢可能有短暂空档；升级路径：预取更多+去重
    private fun maybeFetchMoreRadio() {
        if (!isRadioMode || radioSource.isNullOrBlank()) return
        if (isRadioFetching) return // V22: 防止并发
        val remaining = playlist.size - currentIndex - 1
        // V22: 提前到剩余5首时获取，避免播到末尾才加载导致等待
        if (remaining >= 5) return
        isRadioFetching = true
        val src = radioSource ?: run { isRadioFetching = false; return }
        serviceScope.launch(Dispatchers.IO) {
            try {
                val existingIds = playlist.map { it.id }.toSet()
                val newSongs = when (src) {
                    "recommend" -> {
                        // 本地算法续播：复用当日画像与候选池，继续产出未在队列中的歌
                        com.melodyflow.app.recommend.DailyRecommendCoordinator(
                            this@MusicService
                        ).refill(existingIds, com.melodyflow.app.recommend.DailyRecommendCoordinator.REFILL_COUNT)
                    }
                    "netease" -> {
                        // ponytail: V23 服务端单次可能只回1首，批量拉取合并去重，保证电台连续续播
                        val result = musicRepository.getPersonalFmBatch()
                        (result as? com.melodyflow.app.data.ApiResult.Success)?.data ?: emptyList()
                    }
                    "tencent" -> {
                        val result = musicRepository.getQqRadio()
                        (result as? com.melodyflow.app.data.ApiResult.Success)?.data ?: emptyList()
                    }
                    else -> emptyList()
                }
                // 去重：排除已在播放列表中的歌曲
                val unique = newSongs.filter { it.id !in existingIds }
                if (unique.isNotEmpty()) {
                    withContext(Dispatchers.Main) {
                        playlist.addAll(unique)
                        _playlist.value = playlist.toList()
                        android.util.Log.i("MusicService", "Radio auto-appended ${unique.size} songs from $src")
                    }
                }
            } catch (e: Exception) {
                android.util.Log.w("MusicService", "Radio auto-fetch failed: ${e.message}")
            } finally {
                isRadioFetching = false
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        // ponytail: A2 — 注册耳机/蓝牙断开广播，仅播放中收到才暂停
        // ponytail: R6 — 显式 NOT_EXPORTED，消除 lint UnspecifiedRegisterReceiverFlag（受保护系统广播本身也只会投递给本应用）
        // ponytail: 3 参 registerReceiver 带 flag 为 API26+，用 ContextCompat 兼容跨版本（API21+ 均可用）
        androidx.core.content.ContextCompat.registerReceiver(
            this, becomingNoisyReceiver,
            IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
            androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED
        )
        cacheManager = CacheManager.getInstance(this)
        musicRepository = MusicRepository.getInstance(this)
        nextPreloader = NextTrackPreloader(this)
        createNotificationChannel()
        initMediaSession()
        // 加载保存的播放速度
        playbackSpeed = getSharedPreferences("MelodyFlow", MODE_PRIVATE)
            .getFloat("playback_speed", 1.0f)
        // ponytail: 加载杜比/空间音频开关（默认开，支持设备才生效，无副作用）
        spatialAudioEnabled = getSharedPreferences("MelodyFlow", MODE_PRIVATE)
            .getBoolean("spatial_audio_enabled", true)
        _spatialAudioEnabledFlow.value = spatialAudioEnabled
        // ponytail: 播放模式持久化恢复——此前 playMode 只活在内存里，每次冷启动都静默回落
        // 「顺序播放」，用户切的「单曲循环/列表循环」出了 App 就没了（=设置不生效的观感）。
        playMode = getSharedPreferences("MelodyFlow", MODE_PRIVATE)
            .getString("play_mode", null)
            ?.let { runCatching { PlayMode.valueOf(it) }.getOrNull() }
            ?: PlayMode.SEQUENCE
        _playMode.value = playMode
        android.util.Log.i("MusicService", "restored playMode=$playMode")
    }

    /**
     * ponytail: 构建当前设置下的 AudioAttributes。
     * - 始终设置 CONTENT_TYPE_MUSIC + USAGE_MEDIA（触发系统杜比处理的基础）
     * - 开启 spatialAudioEnabled 时，API 32+ 追加 SPATIALIZATION_TYPE_AUTO
     *   用反射调用 setSpatializationType——API 32+ 才有此方法，反射避免 compileSdk 差异，
     *   低版本设备静默跳过，无副作用。
     * 天花板：CONTENT_TYPE_MUSIC + USAGE_MEDIA 已触发系统杜比；空间音频需设备/耳塞支持。
     */
    private fun buildAudioAttributes(): android.media.AudioAttributes {
        val builder = android.media.AudioAttributes.Builder()
            .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC)
            .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
        if (spatialAudioEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                // ponytail: 反射调 setSpatializationType(SPATIALIZATION_TYPE_AUTO=2)
                // 常量值固定 2（AudioAttributes.SPATIALIZATION_TYPE_AUTO），API 32+ 生效
                val spatialType = if (spatialAudioEnabled) 2 else 0 // AUTO=2, NONE=0
                val m = android.media.AudioAttributes.Builder::class.java
                    .getMethod("setSpatializationType", Int::class.javaPrimitiveType)
                m.invoke(builder, spatialType)
            } catch (e: Exception) {
                // 低版本无此方法，静默——CONTENT_TYPE_MUSIC 已触发系统杜比
            }
        }
        return builder.build()
    }

    /** 设置页切换杜比/空间音频；立即应用到当前 player，并持久化 */
    fun setSpatialAudioEnabled(enabled: Boolean) {
        if (spatialAudioEnabled == enabled) return
        spatialAudioEnabled = enabled
        _spatialAudioEnabledFlow.value = enabled
        getSharedPreferences("MelodyFlow", MODE_PRIVATE).edit()
            .putBoolean("spatial_audio_enabled", enabled).apply()
        // ponytail: 对已就绪的 player 立即重应用 AudioAttributes，无需切歌即可生效
        try {
            mediaPlayer?.setAudioAttributes(buildAudioAttributes())
        } catch (e: Exception) {
            android.util.Log.w("MusicService", "Re-apply AudioAttributes failed: ${e.message}")
        }
        android.util.Log.i("MusicService", "Spatial audio ${if (enabled) "ON" else "OFF"}")
    }

    fun isSpatialAudioEnabled(): Boolean = spatialAudioEnabled

    private val musicCacheDir by lazy {
        java.io.File(applicationContext.cacheDir, "music_cache")
    }

    override fun onDestroy() {
        super.onDestroy()
        // ponytail: 释放整曲预缓存的监听与协程
        runCatching { nextPreloader.clearAll() }
        handler.removeCallbacks(updateProgressRunnable)
        cancelSleepTimer()
        serviceJob.cancel()
        audioManager?.abandonAudioFocus(audioFocusChangeListener)
        // ponytail: A2 — 注销耳机/蓝牙断开广播
        try {
            unregisterReceiver(becomingNoisyReceiver)
        } catch (_: Exception) {
            // ponytail: 重复销毁或尚未注册时静默
        }

        // Stop and clear old player callbacks before releasing
        mediaPlayer?.let { oldPlayer ->
            try {
                oldPlayer.onPrepared = null
                oldPlayer.onCompletion = null
                oldPlayer.onError = null
                if (oldPlayer.isPlaying) {
                    oldPlayer.stop()
                }
                oldPlayer.reset()
                oldPlayer.release()
                // B1: 释放跟随旧 player 的响度增强器（native 资源，防泄漏）
                releaseLoudnessEnhancer()
            } catch (e: Exception) {
                android.util.Log.w("MusicService", "Error releasing old player: ${e.message}")
            }
        }
        mediaPlayer = null
        isPlayerPrepared = false
        // J2: 兜底释放 WifiLock，避免服务被销毁后锁残留
        try {
            wifiLock?.let { if (it.isHeld) it.release() }
        } catch (_: Exception) {
        }
        wifiLock = null
        currentPlayingPath = null
        albumArtCache.clear()
        cachedNotificationBitmap = null
        cachedNotificationSongId = null
        
        // Clear all failed song tracking when service is destroyed
        // This prevents songs from being stuck in gray state after app exit
        val idsToRemove = failedSongIds.toList()
        failedSongIds.clear()
        for (id in idsToRemove) {
            UnplayableSongsHolder.remove(id)
        }
        // CQ-4: 释放 MediaSessionCompat——否则系统媒体中心残留、媒体按钮仍可路由到已销毁服务、传输层泄漏
        if (::mediaSession.isInitialized) {
            mediaSession.release()
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID, "Music Playback", NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Music playback controls"
                setShowBadge(false)
            }
            val notificationManager = getSystemService(NotificationManager::class.java)
            notificationManager.createNotificationChannel(channel)
        }
    }

    private fun initMediaSession() {
        mediaSession = MediaSessionCompat(this, "MelodyFlow").apply {
            setCallback(object : MediaSessionCompat.Callback() {
                override fun onPlay() { play() }
                override fun onPause() { pause() }
                override fun onSkipToNext() { playNext() }
                override fun onSkipToPrevious() { playPrevious() }
                override fun onSeekTo(pos: Long) { seekTo(pos.toInt()) }
                override fun onStop() { stopSelf() }
                // E1: 车机点击媒体项播放（mediaId = song:{queueIndex}）
                override fun onPlayFromMediaId(mediaId: String?, extras: Bundle?) {
                    val index = mediaId?.removePrefix("song:")?.toIntOrNull()
                    if (index == null || index !in playlist.indices) return
                    playSong(playlist[index], index)
                }
            })
            // P1 播放服务规范化：补 setSessionActivity，锁屏/媒体中心/车机点击会话可回到首页播放页。
            // 与通知栏 setContentIntent 指向同一入口，避免出现“通知能回、媒体中心点不动”的割裂。
            setSessionActivity(homePendingIntent())
            isActive = true
        }
        sessionToken = mediaSession.sessionToken
    }

    /** 通知栏 / 媒体会话共用的回 App 入口（Web 前端，清栈单例）。 */
    private fun homePendingIntent(): PendingIntent {
        val intent = Intent().apply {
            component = ComponentName(this@MusicService, "com.melodyflow.app.glass.WebPlayerActivity")
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        return PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE)
    }

    override fun onGetRoot(clientPackageName: String, clientUid: Int, rootHints: Bundle?): BrowserRoot? {
        return BrowserRoot("root", null)
    }

    // E1: Android Auto / 车机媒体树——根 → 播放队列（当前播放列表）。
    // 队列项 Song 完整（含 source/mid），可直接播放；收藏/历史实体缺 source 字段，
    // 从实体重建无法可靠取播放链接，暂不暴露（避免交付点不响的坏功能）。
    // mediaId 编码为 "song:{queueIndex}"，onPlayFromMediaId 直接按索引播放。
    override fun onLoadChildren(parentId: String, result: Result<MutableList<MediaBrowserCompat.MediaItem>>) {
        if (parentId == "root") {
            val queueSize = playlist.size
            result.sendResult(mutableListOf(
                mediaCategoryItem("queue", if (queueSize > 0) "播放队列（$queueSize 首）" else "播放队列（空）")
            ))
            return
        }
        if (parentId == "queue") {
            result.sendResult(playlist.mapIndexed { index, song -> songMediaItem(song, index) }.toMutableList())
            return
        }
        result.sendResult(mutableListOf())
    }

    /** E1: 车机点击媒体项播放（mediaId = song:{queueIndex}），见 MediaSessionCompat.Callback.onPlayFromMediaId */
    private fun mediaCategoryItem(id: String, title: String): MediaBrowserCompat.MediaItem =
        MediaBrowserCompat.MediaItem(
            MediaDescriptionCompat.Builder()
                .setMediaId(id)
                .setTitle(title)
                .build(),
            MediaBrowserCompat.MediaItem.FLAG_BROWSABLE
        )

    private fun songMediaItem(song: Song, index: Int): MediaBrowserCompat.MediaItem {
        val desc = MediaDescriptionCompat.Builder()
            .setMediaId("song:$index")
            .setTitle(song.name)
            .setSubtitle(song.artist)
            .apply {
                val cover = song.getCoverUrl()
                if (cover.isNotBlank()) setIconUri(android.net.Uri.parse(cover))
            }
            .build()
        return MediaBrowserCompat.MediaItem(desc, MediaBrowserCompat.MediaItem.FLAG_PLAYABLE)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        MediaButtonReceiver.handleIntent(mediaSession, intent)
        when (intent?.action) {
            ACTION_PLAY_PAUSE -> togglePlayPause()
            ACTION_PLAY_SONG -> {
                val song = intent.getParcelableExtra<Song>("song")
                val position = intent.getIntExtra("position", -1)
                if (song != null) {
                    playSong(song, position)
                }
            }
            ACTION_NEXT -> playNext()
            ACTION_PREVIOUS -> playPrevious()
            ACTION_STOP -> stopSelf()
            ACTION_SET_SLEEP_TIMER -> {
                val mode = intent.getStringExtra(EXTRA_TIMER_MODE) ?: "fixed_time"
                when (mode) {
                    "fixed_time" -> {
                        val minutes = intent.getIntExtra(EXTRA_TIMER_MINUTES, 0)
                        if (minutes > 0) setSleepTimer(minutes)
                    }
                    "end_of_song" -> setSleepTimerEndOfSong()
                    "after_songs" -> {
                        val songs = intent.getIntExtra(EXTRA_TIMER_SONGS, 1)
                        setSleepTimerAfterSongs(songs)
                    }
                }
            }
            ACTION_CANCEL_SLEEP_TIMER -> cancelSleepTimer()
            ACTION_SET_SPATIAL_AUDIO -> {
                val enabled = intent.getBooleanExtra(EXTRA_SPATIAL_AUDIO_ENABLED, true)
                setSpatialAudioEnabled(enabled)
            }
            ACTION_SLEEP_TIMER_FIRED -> {
                android.util.Log.d("MusicService", "sleep timer alarm fired!")
                // ponytail: 不依赖进程内存态判闸。AlarmManager 触发即权威信号（setSleepTimer 才排闹钟，
                // cancelSleepTimer 必取消闹钟）。服务进程被系统回收后内存态重置为 false，
                // 原闸门会让后台 60 分钟定时器静默失效——闹钟照响却不暂停。直接执行暂停。
                performSleepPause()
            }
        }
        return START_STICKY
    }

    fun setPlaylist(songs: List<Song>, index: Int = 0, radioSourceStr: String? = null) {
        playlist.clear()
        playlist.addAll(songs)
        currentIndex = index.coerceIn(0, maxOf(0, playlist.size - 1))
        _playlist.value = playlist.toList()
        // ponytail: radioSourceStr 非空时自动开启电台模式，maybeFetchMoreRadio 持续追加
        if (radioSourceStr != null) {
            isRadioMode = true
            radioSource = radioSourceStr
        } else {
            isRadioMode = false
            radioSource = null
        }
    }

    fun addToPlaylist(song: Song) {
        if (!playlist.contains(song)) {
            playlist.add(song)
            _playlist.value = playlist.toList()
        }
    }

    fun playSong(song: Song, forceIndex: Int = -1) {
        resetSkipGuard()
        var playlistChanged = false
        if (forceIndex in playlist.indices) {
            currentIndex = forceIndex
        } else {
            val index = playlist.indexOfFirst { it.id == song.id }
            if (index >= 0) {
                currentIndex = index
            } else {
                playlist.add(song)
                currentIndex = playlist.size - 1
                playlistChanged = true
            }
        }
        if (playlistChanged) {
            _playlist.value = playlist.toList()
        }
        // notifySongChanged is called synchronously in playCurrentWithSource()
        // after the old player is stopped, so UI updates immediately.
        playCurrent()
    }

    /**
     * 播放器级切换音源：同曲跨平台换源播放。
     * 将当前播放位替换为新的源并立即播放，保持播放队列位置不变。
     */
    fun switchSource(song: Song) {
        resetSkipGuard()
        if (currentIndex in playlist.indices) {
            playlist[currentIndex] = song
        } else {
            playlist.add(song)
            currentIndex = playlist.size - 1
        }
        _playlist.value = playlist.toList()
        playCurrent()
    }

    fun playCurrent() {
        playCurrentWithSource(null)
    }

    /** 切换音质：写入全局偏好后重播当前曲（重新解析 URL 用新音质）。
     *  sourceServer 为 MusicSource.server（如 "kuwo"）；level 为该源 qualityLevels 的档位。
     *  ponytail: getSongUrl 对支持音质的源会按 PlaybackQualityStore.getLevel 解析，
     *  故此处只需更新偏好 + 清当前曲磁盘缓存（防 mp3/flac 串音质再播缓存）+ playCurrent。
     *  天花板：对缓存歌曲强制删缓存重拉，切换会多耗一次网络；数据 saver 开启时同理。 */
    fun switchQuality(sourceServer: String, level: String) {
        com.melodyflow.app.data.PlaybackQualityStore.setLevel(applicationContext, sourceServer, level)
        val cur = playlist.getOrNull(currentIndex)?.id
        if (!cur.isNullOrBlank()) {
            serviceScope.launch {
                try { cacheManager.removeCache(cur) } catch (_: Exception) {}
            }
        }
        android.util.Log.i("MusicService", "switchQuality $sourceServer -> $level")
        playCurrent()
    }

    /** ponytail: 恢复播放（从暂停位置继续），不从头播放。供 PlayerActivity 返回时调用。
     *  自检契约：若 mediaPlayer 为 null 会回退到 playCurrent() 从头播放——这正是用户原始 bug。
     *  该路径在正常暂停场景不应触发（暂停时 mediaPlayer 必然存在），出现即回归信号。 */
    fun resume() {
        if (mediaPlayer == null) {
            android.util.Log.w("MusicService", "resume() called with null mediaPlayer — falling back to playCurrent() (replay-from-start risk)")
        }
        play()
    }
    
    /** ponytail: 判定是否为可直接投递给 MediaPlayer 的本地/URI 音量（非 http 在线链接）。
     *  刻意不依赖 File.exists()——Android 10+ 分区存储下，MediaStore 返回的裸文件路径
     *  exists() 常为 false，用它判本地会导致本地歌曲漏检 → 落网解析 → 播放官方版「混元」。
     *  只要是非 http 的绝对路径/content/file 即按本地播放，投递失败由 MediaPlayer 错误路径接管。 */
    private fun isLocalPlayablePath(p: String?): Boolean {
        if (p.isNullOrBlank()) return false
        if (p.startsWith("http://", ignoreCase = true) || p.startsWith("https://", ignoreCase = true)) return false
        return p.startsWith("/") || p.startsWith("content:", ignoreCase = true) || p.startsWith("file:", ignoreCase = true)
    }

    private fun playCurrentWithSource(forceSource: com.melodyflow.app.model.MusicSource?) {
        if (playlist.isEmpty() || currentIndex >= playlist.size) {
            resetPlayback()
            return
        }

        // G4: 脱机模式——只播缓存/本地文件，跳过全部网络解析。
        // 无缓存则跳过本曲（日志），下次切歌恢复在线再试。
        if (isOfflineModeEnabled(applicationContext)) {
            serviceScope.launch {
                val song0 = playlist[currentIndex]
                // ponytail: 脱机分支提前 return 会跳过常规路径的 notifySongChanged，
                // _currentSong 停留上一首 → UI/队列页与实际播放错位。入口先同步通知。
                notifySongChanged(song0)
                val cachedPath = cacheManager.getCachePath(song0.id)
                if (cachedPath != null && java.io.File(cachedPath).exists()) {
                    android.util.Log.i("MusicService", "Offline mode: playing cached ${song0.id}")
                    startPlayback(song0, cachedPath, true)
                    return@launch
                }
                val local = song0.url
                if (isLocalPlayablePath(local)) {
                    android.util.Log.i("MusicService", "Offline mode: playing local ${song0.id}")
                    startPlayback(song0, local!!, true)
                    return@launch
                }
                android.util.Log.w("MusicService", "Offline mode: no cache/local for ${song0.id}, skipped")
            }
            return
        }

        // V3.6: 切歌时取消渐弱，恢复音量
        volumeFader?.cancel()
        volumeFader = null
        isSleepFadeInProgress = false

        val song = playlist[currentIndex]

        // 试听兜底标记只对当前歌有效，切歌即清
        if (trialFallbackTriedFor != null && trialFallbackTriedFor != song.id) {
            trialFallbackTriedFor = null
        }

        playbackVersion++
        val currentVersion = playbackVersion
        // ponytail: 切歌时重置位置快照，新歌曲从头开始
        lastKnownPosition = 0
        // ponytail: 复位 seek 快照。重试预算不能在指令入口归零——否则瞬态错误重试
        // (L1513 走 playCurrentWithSource(null)) 会把同一首的重试计数重置为 0，
        // 导致"同曲无限重试、永不跳下一首"的全盘卡死(自定义 Meting 源≥2 时触发)。
        // 预算改在真正切歌处(playNext/playPrevious)与播放成功(onPrepared)时归零。
        pendingSeekOnPrepare = -1

        playJob?.cancel()
        playJob = null

        // Stop and clear old player BEFORE any branch that may return early.
        // ponytail: if stop() throws, catch block still attempts reset()/release()
        // to prevent player leaks that cause "old song keeps playing" bugs.
        mediaPlayer?.let { oldPlayer ->
            try {
                oldPlayer.onPrepared = null
                oldPlayer.onCompletion = null
                oldPlayer.onError = null
                if (oldPlayer.isPlaying) {
                    oldPlayer.stop()
                }
                oldPlayer.reset()
                oldPlayer.release()
                // B1: 释放跟随旧 player 的响度增强器（native 资源，防泄漏）
                releaseLoudnessEnhancer()
            } catch (e: Exception) {
                android.util.Log.w("MusicService", "Error releasing old player: ${e.message}")
                try { oldPlayer.reset() } catch (_: Exception) {}
                try { oldPlayer.release() } catch (_: Exception) {}
            }
        }
        mediaPlayer = null
        isPlayerPrepared = false

        // ponytail: 无法播放的歌曲自动跳过——markSongFailed 内部调用 playNext()，
        // 此处 songFailCount>=playlist.size 闸门是整盘兜底，全失败则 resetPlayback 终止。

        if (songFailCount >= playlist.size) {
            resetPlayback()
            songFailCount = 0
            failedSongIds.clear()
            notifyPlayStateChanged(false)
            notifyError("播放失败：所有歌曲均无法播放")
            return
        }

        // Notify UI synchronously AFTER old player is stopped and failed-skip paths are past.
        // ponytail: must be on main thread (this method runs on main thread) so UI updates
        // immediately, avoiding races where startPlayback's async notifySongChanged fires
        // after a subsequent playAt() and shows the wrong song.
        notifySongChanged(song)

        startForeground(NOTIFICATION_ID, buildBasicNotification(song))

        // ponytail: 歌曲有明确来源时不跨源重试——网易云 ID 在 QQ 源必然找不到
        val hasExplicitSource = song.source.let { src ->
            com.melodyflow.app.model.MusicSource.entries.any { it.server == src || it.name.lowercase() == src }
        } && forceSource == null

        playJob = serviceScope.launch {
            // ponytail: 跨源同名曲兜底——同 ID 跨源必败（各家 ID 体系不互通），
            // 但用歌名在他源搜索同名曲可能可播。汽水走 vid 专属路径不跨源。
            // 天花板：同名不同歌手会误匹配；升级路径：getCrossSourceUrl 内加歌手名过滤。
            suspend fun tryCrossSource(): Boolean {
                if (song.source == com.melodyflow.app.model.MusicSource.QISHUI.server) return false
                val crossUrl = musicRepository.getCrossSourceUrl(song)
                if (!crossUrl.isNullOrBlank()) {
                    android.util.Log.i("MusicService", "Cross-source fallback hit for ${song.id}: ${crossUrl.take(50)}")
                    startPlayback(song, crossUrl, false)
                    return true
                }
                return false
            }
            try {
                // 本地缓存永远优先（2026-09-26）：本地文件不耗流量，没有任何理由在有本地副本时
                // 还去拉网络流。原实现把这层挂在"省流量开关"上，关掉反而强制走网络——纯属自找流量。
                run {
                    // First check if song is already cached
                    val cachedPath = cacheManager.getCachePath(song.id)
                    if (cachedPath != null && java.io.File(cachedPath).exists()) {
                        // ponytail: 校验缓存时长——旧试听逻辑可能缓存了59秒残缺片段，<90秒视为残缺删除走API
                        val cacheDurationMs = withContext(Dispatchers.IO) {
                            try {
                                val retriever = MediaMetadataRetriever()
                                retriever.setDataSource(cachedPath)
                                val d = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                                retriever.release()
                                d
                            } catch (e: Exception) { 0L }
                        }
                        // ponytail: 校验缓存时长——旧试听逻辑可能缓存了59秒残缺片段，<90秒视为残缺删除走API。
                        // 但必须有「歌曲本应更长」的上下文（duration>=150s）才判残缺——真实 <90s 的合法短曲
                        // （OST 插曲/广播剧）否则会陷入 删缓存→重下→再删 的无限循环。
                        // ponytail: 校验缓存时长——旧试听逻辑可能缓存了59秒残缺片段，<90秒视为残缺删除走API。
                        // 但须有上下文：已知「歌曲本应更长」（duration>=150s）或时长未知（保守删，宁重下不播残片）
                        // 才判残缺；已知真实 <90s 的合法短曲（OST 插曲/广播剧）放行，避免 删缓存→重下→再删 死循环。
                        if (cacheDurationMs in 1..89_999L && (song.duration >= 150_000L || song.duration <= 0L)) {
                            android.util.Log.w("MusicService", "Cached file for ${song.id} is only ${cacheDurationMs}ms (expected ${song.duration}ms), removing as trial clip")
                            cacheManager.removeCache(song.id)
                        } else {
                            android.util.Log.i("MusicService", "Playing cached file for ${song.id} (${cacheDurationMs}ms)")
                            startPlayback(song, cachedPath, true)
                            return@launch
                        }
                    }

                    // ponytail: 优先消费整曲预缓存——下一首已落盘则本地秒开，免网络首包缓冲
                    nextPreloader.takeAudioPath(song.id)?.let { preloadedPath ->
                        android.util.Log.i("MusicService", "Playing preloaded file for ${song.id}: ${preloadedPath}")
                        startPlayback(song, preloadedPath, true)
                        return@launch
                    }
                }

                // If song has a local file path, use it directly
                // ponytail: 用 isLocalPlayablePath 而非 File.exists()——Android 10+ 分区存储下
                // MediaStore 裸路径 exists() 常为 false，用它会漏检本地曲 → 落网解析 → 播放官方版「混元」。
                // 本地文件本就不耗流量，省流量开关关闭时仍走本地（关闭仅影响「网络曲的缓存优先」）。
                if (isLocalPlayablePath(song.url)) {
                    android.util.Log.i("MusicService", "Playing local file for ${song.id} from ${song.url}")
                    startPlayback(song, song.url.orEmpty(), true)
                    return@launch
                }

                // ponytail: 汽水音乐走 vid→douyin 解析路径，不串源到网易云/QQ
                if (song.source == com.melodyflow.app.model.MusicSource.QISHUI.name.lowercase()) {
                    if (!song.vid.isNullOrBlank()) {
                        android.util.Log.i("MusicService", "Resolving Qishui vid=${song.vid} for ${song.id}")
                        val qishuiUrl = musicRepository.getQishuiSongUrl(song.vid.orEmpty())
                        if (!qishuiUrl.isNullOrBlank()) {
                            startPlayback(song, qishuiUrl, false)
                            return@launch
                        }
                    }
                    android.util.Log.w("MusicService", "Qishui playback failed for ${song.id}, vid=${song.vid}")
                    markSongFailed(song.id)
                    notifyError("无法获取汽水音乐播放链接")
                    return@launch
                }

                // 计划③：网盘(WebDAV) 直链——source 为 webdav 时 url 即流地址，带 Basic 鉴权头，
                // 不走 Meting/插件解析（避免把网盘文件误判为未知歌曲去联网搜）。
                if (song.source == "webdav") {
                    val wurl = song.url
                    if (wurl.isNullOrBlank()) {
                        markSongFailed(song.id)
                        notifyError("网盘文件链接为空")
                        return@launch
                    }
                    android.util.Log.i("MusicService", "WebDAV playback: ${song.id} -> ${wurl.take(60)}")
                    startPlayback(song, wurl, false, authHeader = song.authHeader)
                    return@launch
                }

                // Get song URLs - try specific source or fallback to all sources
                // ponytail: 根据歌曲 source 字段直接选源，避免网易云源超时后再回退 QQ 源（7分钟延迟）
                // 2026-09-28「实事求是」：（原）落雪 JS 插件的 PluginRegistry 分发分支整块移除。
                // 判据：真机确证本栈跑不通标准 LX v2 插件（App 取 `__lxHandlers['search']`，v2 插件
                // 只注册 `__lxHandlers['request']`，且插件是多平台适配器、本 App 是单源模型，模型不匹配）。
                // 移除后，非标准源的歌统一走下方 MusicRepository 的直连 + 跨源回退，链路更健壮、
                // 并消除了「插件解析失败 → 直接 markSongFailed 判死、绕过死曲跳过闸门」这一死角。
                val songSource = song.source.let { src ->
                    com.melodyflow.app.model.MusicSource.entries.find { it.server == src || it.name.lowercase() == src }
                }
                android.util.Log.i("MusicService", "Fetching song URLs for ${song.id}, source=${song.source}, songSource=$songSource, hasExplicitSource=$hasExplicitSource")
                val urls = if (forceSource != null) {
                    musicRepository.getSongUrlFromSource(song.id, forceSource, song.mid)
                } else if (songSource != null) {
                    // 歌曲有明确来源，直接用该源（避免跨源超时）
                    prefetchedUrls.remove(song.id)
                        ?: musicRepository.getSongUrlFromSource(song.id, songSource, song.mid)
                } else {
                    // 优先消费预加载缓存的 URL（命中则免网络请求，实现秒播），未命中则回退全量获取
                    prefetchedUrls.remove(song.id)
                        ?: musicRepository.getSongUrlCandidatesWithFallback(song.id, song.mid)
                }
                android.util.Log.i("MusicService", "Got ${urls.size} URLs for ${song.id}: $urls")

                if (urls.isEmpty() || urls.all { it.isBlank() }) {
                    // ponytail: 歌曲有明确来源时不再跨源重试——网易云 ID 在 QQ 源必然找不到
                    if (!hasExplicitSource && forceSource == null) {
                        val currentSource = com.melodyflow.app.model.MusicSourceManager.getCurrentSource()
                        val otherSource = com.melodyflow.app.model.MusicSourceManager.getOtherSource(currentSource)
                        android.util.Log.i("MusicService", "No source specified, trying other source: ${otherSource.server}")
                        playCurrentWithSource(otherSource)
                        return@launch
                    }

                    android.util.Log.w("MusicService", "No URLs available for ${song.id}, trying cross-source fallback")
                    if (tryCrossSource()) return@launch

                    markSongFailed(song.id)
                    notifyError("无法获取歌曲链接")
                    return@launch
                }

                var selectedUrl = urls.firstOrNull() ?: ""

                if (selectedUrl.isBlank()) {
                    // ponytail: 同上，有明确来源时不跨源
                    if (!hasExplicitSource && forceSource == null) {
                        val currentSource = com.melodyflow.app.model.MusicSourceManager.getCurrentSource()
                        val otherSource = com.melodyflow.app.model.MusicSourceManager.getOtherSource(currentSource)
                        android.util.Log.i("MusicService", "Blank URL, trying other source: ${otherSource.server}")
                        playCurrentWithSource(otherSource)
                        return@launch
                    }

                    android.util.Log.e("MusicService", "No valid URL for ${song.id}, trying cross-source fallback")
                    if (tryCrossSource()) return@launch

                    markSongFailed(song.id)
                    notifyError("无法播放: 没有可用链接")
                    return@launch
                }

                android.util.Log.i("MusicService", "Starting streaming playback for ${song.id}: ${selectedUrl.take(50)}...")
                startPlayback(song, selectedUrl, false)
            } catch (e: CancellationException) {
                // Expected when playbackVersion changes
                android.util.Log.i("MusicService", "Playback cancelled (version change)")
            } catch (e: Exception) {
                android.util.Log.e("MusicService", "playCurrent exception for ${song.id}", e)
                // ponytail: 有明确来源时不跨源重试，避免网易云歌曲去 QQ 源白跑
                if (!hasExplicitSource && forceSource == null) {
                    val currentSource = com.melodyflow.app.model.MusicSourceManager.getCurrentSource()
                    val otherSource = com.melodyflow.app.model.MusicSourceManager.getOtherSource(currentSource)
                    android.util.Log.i("MusicService", "Exception occurred, trying other source: ${otherSource.server}")
                    playCurrentWithSource(otherSource)
                } else {
                    android.util.Log.i("MusicService", "Exception with explicit source, trying cross-source fallback")
                    if (tryCrossSource()) return@launch

                    markSongFailed(song.id)
                    notifyError("播放错误: ${e.message}")
                }
            }
        }
    }

    private fun markSongFailed(songId: String) {
        // 暂时禁用歌曲变灰功能 - 只在内存中记录，不写入 SharedPreferences
        // ponytail: 幂等计数——同一首循环失败只计一次（add 幂等但 ++ 不幂等），
        // 否则坏歌占比高的歌单每循环一圈净增，最终误触发「所有歌曲均无法播放」闸门。
        val newlyFailed = failedSongIds.add(songId)
        if (newlyFailed) songFailCount++
        android.util.Log.i("MusicService", "Song $songId marked as failed (newlyFailed=$newlyFailed, total=${failedSongIds.size}, in-memory only)")
        // ponytail: 检测到无法播放的歌曲 → 可靠跳到下一首。由 playCurrentWithSource 顶部的
        // songFailCount>=playlist.size 闸门统一收口：整张歌单全失败时 resetPlayback + 提示，绝不死循环。
        try { playNext() } catch (e: Exception) {
            android.util.Log.e("MusicService", "Auto-skip after failed song $songId failed: ${e.message}")
        }
    }

    private fun resetPlayback() {
        playJob?.cancel()
        playJob = null

        // Stop and clear old player callbacks before releasing
        mediaPlayer?.let { oldPlayer ->
            try {
                oldPlayer.onPrepared = null
                oldPlayer.onCompletion = null
                oldPlayer.onError = null
                if (oldPlayer.isPlaying) {
                    oldPlayer.stop()
                }
                oldPlayer.reset()
                oldPlayer.release()
                // B1: 释放跟随旧 player 的响度增强器（native 资源，防泄漏）
                releaseLoudnessEnhancer()
            } catch (e: Exception) {
                android.util.Log.w("MusicService", "Error releasing old player: ${e.message}")
            }
        }
        mediaPlayer = null
        isPlayerPrepared = false
        songFailCount = 0
        failedSongIds.clear()
        notifyPlayStateChanged(false)
        stopForeground(false)
    }

    private fun resetSkipGuard() {
        // Save IDs to clear from SharedPreferences before clearing the set
        val idsToRemove = failedSongIds.toList()
        songFailCount = 0
        failedSongIds.clear()
        retryCountForCurrentSong = 0
        pendingSeekOnPrepare = -1
        // 试听兜底标记一并清——用户显式重播同一首歌时，应重新获得跨源找完整版的机会
        trialFallbackTriedFor = null
        // Also clear from UnplayableSongsHolder (SharedPreferences)
        for (id in idsToRemove) {
            UnplayableSongsHolder.remove(id)
        }
    }

    private fun requestAudioFocus(): Boolean {
        if (isAudioFocusGranted) return true
        val result = audioManager?.requestAudioFocus(
            audioFocusChangeListener,
            AudioManager.STREAM_MUSIC,
            AudioManager.AUDIOFOCUS_GAIN
        ) ?: AudioManager.AUDIOFOCUS_REQUEST_FAILED
        isAudioFocusGranted = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        return isAudioFocusGranted
    }

    private suspend fun startPlayback(song: Song, path: String, isCached: Boolean, authHeader: String? = null): Unit = withContext(Dispatchers.Main) {
        // Capture the version at the start of playback
        val versionAtStart = playbackVersion

        // ponytail: 统一守卫——创建新 player 前必须释放当前 player。
        // 常规路径 playCurrentWithSource 已前置释放（此处 mediaPlayer 为 null，no-op），
        // 但 startPlayback 还在 multi处被【直接】调用（cross-source 兜底 / 离线模式），
        // 这些调用复用同一版本号、不释放旧 player，旧曲仍活着时叠第二个同版本 player，
        // 两者 onPrepared 全部通过版本校验而同时 start → 多重奏。此守卫一处关闭所有直接调用点。
        val stalePlayer = mediaPlayer
        if (stalePlayer != null) {
            try {
                stalePlayer.onPrepared = null
                stalePlayer.onCompletion = null
                stalePlayer.onError = null
                if (stalePlayer.isPlaying) stalePlayer.stop()
                stalePlayer.reset()
                stalePlayer.release()
                releaseLoudnessEnhancer()
            } catch (e: Exception) {
                try { stalePlayer.reset() } catch (_: Exception) {}
                try { stalePlayer.release() } catch (_: Exception) {}
            }
            mediaPlayer = null
            isPlayerPrepared = false
        }
        android.util.Log.d("MusicService",
            "startPlayback id=${song.id} version=$versionAtStart stalePlayerReleased=${stalePlayer != null}")

        // A1: 预解析 302 直链，规避 MIUI MediaPlayer 不跟随跨域 302 导致的 MediaPlayer Error(1,-1010)。
        // 仅对 http(s) 在线流做解析；本地/缓存文件原样直出。
        // 计划③：webdav 直链带 Basic 鉴权头，跳过 302 预解析（避免破解鉴权/改写 URL），原样直出。
        val effectivePath = if (!isCached && path.startsWith("http", ignoreCase = true) && song.source != "webdav") {
            val resolved = try {
                musicRepository.resolvePlayableUrl(path)
            } catch (e: Exception) {
                android.util.Log.w("MusicService", "resolvePlayableUrl failed: ${e.message}")
                path
            }
            android.util.Log.i("MusicService", "Resolved audio URL: ${path.take(45)} -> ${resolved.take(60)}")
            resolved
        } else {
            path
        }

        // Request audio focus before playing
        if (!requestAudioFocus()) {
            android.util.Log.w("MusicService", "Audio focus not granted, cannot play")
            return@withContext
        }

        try {
            // notifySongChanged is called synchronously in playCurrentWithSource
            // (before playJob launches) so UI updates immediately on the main thread.

            // Add to playback history
            serviceScope.launch(Dispatchers.IO) {
                try {
                    musicRepository.addToHistory(song)
                } catch (e: Exception) {
                    android.util.Log.w("MusicService", "Failed to add to history", e)
                }
            }

            isPlayerPrepared = false
            // ponytail: 主播放引擎由 MediaPlayer 迁移到 ExoPlayerEngine（media3 ExoPlayer）。
            // - WakeMode 已在 ExoPlayerEngine.create() 内由 player.setWakeMode(C.WAKE_MODE_LOCAL) 处理；
            // - 解码后的真实 16-bit PCM 经 PcmAudioProcessor → PcmSource 投递给前台 PcmWaveformView（不再用 Visualizer/录音权限）；
            // - LoudnessEnhancer 改用引擎固定的 audioSessionId 绑定（引擎与 ExoPlayer 共用同一音频会话）。
            val player = ExoPlayerEngine.create(applicationContext)
            try {
                loudnessEnhancer?.release()
                loudnessEnhancer = android.media.audiofx.LoudnessEnhancer(player.audioSessionId).apply {
                    setTargetGain(300)
                    setEnabled(true)
                }
            } catch (e: Exception) {
                android.util.Log.w("MusicService", "LoudnessEnhancer init failed: ${e.message}")
            }
            player.onPrepared = { it ->
                    fun onPreparedBody(): Unit {
                    // Check if this callback is still valid
                    if (playbackVersion != versionAtStart) {
                        android.util.Log.d("MusicService", "Ignoring onPrepared for old version")
                        return
                    }
                    // [30s试听兜底] 已知歌曲应更长而实际音频 <90s → 试听片段，拒播并跨源找完整版。
                    // 缓存路径已有前置校验，这里统一兜底流播/preload/漏网缓存三条路。
                    // song.duration 为毫秒（netease cloudsearch/163api dt、本地 MediaStore），<150s 视为「未知/本来就短」不误伤。
                    val preparedDuration = try { it.duration.toLong() } catch (_: Exception) { 0L }
                    if (preparedDuration in 1..89_999L && song.duration >= 150_000L) {
                        android.util.Log.w("MusicService", "Trial clip detected for ${song.id}: player=${preparedDuration}ms, expected=${song.duration}ms, path=${path.take(40)}")
                        isPlayerPrepared = false
                        try { it.reset() } catch (_: Exception) {}
                        try { it.release() } catch (_: Exception) {}
                        if (mediaPlayer === it) mediaPlayer = null
                        notifyPlayStateChanged(false)
                        // 试听残片若已落盘（preload/缓存），删除防下次再命中。
                        // 缓存文件走 removeCache 同步清 DB 记录（裸删会留 ghost 缓存记录，isCached 仍 true）；
                        // preload 文件不在缓存库，直接删文件。挂起调用包进协程。
                        if (!path.startsWith("http", ignoreCase = true)) {
                            serviceScope.launch {
                                val cachePath = try { cacheManager.getCachePath(song.id) } catch (_: Exception) { null }
                                if (cachePath != null && java.io.File(cachePath).absolutePath == java.io.File(path).absolutePath) {
                                    cacheManager.removeCache(song.id)
                                } else {
                                    try { java.io.File(path).delete() } catch (_: Exception) {}
                                }
                            }
                        }
                        if (trialFallbackTriedFor == song.id) {
                            android.util.Log.i("MusicService", "Trial fallback already tried for ${song.id}, skip song")
                            markSongFailed(song.id)
                            return
                        }
                        trialFallbackTriedFor = song.id
                        serviceScope.launch {
                            if (playbackVersion != versionAtStart || getCurrentSong()?.id != song.id) return@launch
                            val crossUrl = musicRepository.getCrossSourceUrl(song)
                            if (!crossUrl.isNullOrBlank()) {
                                android.util.Log.i("MusicService", "Cross-source full-version fallback for ${song.id}: ${crossUrl.take(50)}")
                                startPlayback(song, crossUrl, false)
                            } else {
                                notifyError("该歌曲仅提供试听片段，且跨源未找到完整版")
                                markSongFailed(song.id)
                            }
                        }
                        return
                    }
                    isPlayerPrepared = true
                    retryCountForCurrentSong = 0  // ponytail: 播放成功，清零重试计数
                    lastKnownPosition = 0  // 新播放开始，重置位置快照
                    try {
                        it.start()
                    } catch (e: Exception) {
                        // ponytail: MediaPlayer start() 在后台可能因状态异常抛出 IllegalStateException
                        android.util.Log.e("MusicService", "MediaPlayer start() failed", e)
                        isPlayerPrepared = false
                        return
                    }
                    // ponytail: 瞬时错误重试后 seek 回出错前的位置，避免 URL 过期重试从头播放
                    if (pendingSeekOnPrepare > 0) {
                        try { it.seekTo(pendingSeekOnPrepare) } catch (_: Exception) {}
                        android.util.Log.d("MusicService", "Retried playback, seeked to $pendingSeekOnPrepare")
                        pendingSeekOnPrepare = -1
                    }
                    // 应用保存的播放速度（需要 API 23+）
                    if (playbackSpeed != 1.0f) {
                        try {
                            it.setPlaybackSpeed(playbackSpeed)
                        } catch (e: Exception) {
                            android.util.Log.w("MusicService", "Apply speed failed: ${e.message}")
                        }
                    }
                    updateMetadata(song)
                    updatePlaybackState(PlaybackStateCompat.STATE_PLAYING)
                    startForeground(NOTIFICATION_ID, buildNotification())
                    handler.post(updateProgressRunnable)
                    notifyPlayStateChanged(true)

                    // Remove from unplayable list if previously marked
                    UnplayableSongsHolder.remove(song.id)
                    // Also clear from service-level failed tracking
                    // ponytail: 仅在确实从失败集移除时回退计数，与 markSongFailed 的幂等计数配对
                    if (failedSongIds.remove(song.id)) {
                        songFailCount = maxOf(0, songFailCount - 1)
                    }

                    // 自动缓存：只缓存用户喜欢的歌曲
                    if (!isCached) {
                        serviceScope.launch(Dispatchers.IO) {
                            try {
                                // 检查歌曲是否在收藏列表中
                                val isFavorite = musicRepository.isFavoriteSync(song.id)
                                if (isFavorite) {
                                    android.util.Log.i("MusicService", "Auto-caching favorite song: ${song.name}")
                                    cacheManager.cacheSong(song.copy(url = path))
                                } else {
                                    android.util.Log.d("MusicService", "Skipping cache for non-favorite song: ${song.name}")
                                }
                            } catch (e: Exception) {
                                android.util.Log.e("MusicService", "auto-cache favorite song failed", e)
                            }
                        }
                    }
                    }
                    onPreparedBody()
                }
                player.onCompletion = { _ ->
                    fun onCompletionBody(): Unit {
                    // Check if this callback is still valid
                    if (playbackVersion != versionAtStart) {
                        android.util.Log.d("MusicService", "Ignoring onCompletion for old version")
                        return
                    }
                    // ponytail: 切后台时 MediaPlayer 可能被系统回收后误触发 onCompletion，
                    // isPlayerPrepared 为 false 说明 player 已不可用，忽略此回调
                    if (!isPlayerPrepared) {
                        android.util.Log.w("MusicService", "Ignoring onCompletion: player not prepared (likely background recycle)")
                        return
                    }
                    // ponytail: 在 isPlayerPrepared=false 前快照当前歌曲+duration，
                    // 避免 collector 异步执行时拿到下一首且 duration=0 的时序竞态。
                    // 同时直接在 service 落库，不受 Activity 生命周期限制（后台也能记）。
                    val completedSong = getCurrentSong()
                    val completedDuration = try { mediaPlayer?.duration?.toLong() ?: 0L } catch (_: Exception) { 0L }
                    isPlayerPrepared = false
                    notifyPlayStateChanged(false)
                    notifySongCompleted()
                    // 直接在 service 落库听歌记录（root-cause 修复：此前依赖 PlayerActivity collector，存在时序竞态+后台丢失）
                    if (completedSong != null) {
                        ListeningLogger.logPlayback(
                            context = this@MusicService,
                            songId = completedSong.id,
                            songName = completedSong.name,
                            artist = completedSong.artist,
                            duration = completedDuration
                        )
                    }
                    // Handle sleep timer logic (END_OF_SONG / AFTER_SONGS modes)
                    val shouldPauseForSleepTimer = isSleepTimerActive &&
                        (sleepTimerMode == SleepTimerMode.END_OF_SONG ||
                            (sleepTimerMode == SleepTimerMode.AFTER_SONGS && remainingSongsCount <= 1))
                    handleSleepTimerOnSongCompleted()
                    // If sleep timer triggered and paused playback, don't play next
                    if (shouldPauseForSleepTimer) {
                        return
                    }
                    when (playMode) {
                        PlayMode.SINGLE -> {
                            try { playCurrent() } catch (e: Exception) {
                                android.util.Log.e("MusicService", "SINGLE replay failed", e)
                            }
                        }
                        else -> {
                            // ponytail: 直接切歌而非 postDelayed 300ms — 延迟期间若 app 在后台，
                            // MediaPlayer 可能被回收导致 playNext 操作已损坏的 player 崩溃
                            // fromCompletion=true：顺序播放到列表末尾应停，而非回卷重播
                            try { playNext(fromCompletion = true) } catch (e: Exception) {
                                android.util.Log.e("MusicService", "Auto playNext failed", e)
                            }
                        }
                    }
                    }
                    onCompletionBody()
                }
                player.onError = { mp, what, extra ->
                    fun onErrorBody(): Boolean {
                    // Check if this callback is still valid
                    if (playbackVersion != versionAtStart) {
                        android.util.Log.d("MusicService", "Ignoring onError for old version")
                        return true
                    }
                    android.util.Log.e("MusicService", "MediaPlayer error: what=$what, extra=$extra for song ${song.id}")
                    isPlayerPrepared = false
                    handler.removeCallbacks(updateProgressRunnable)
                    notifyPlayStateChanged(false)

                    // ponytail: what=-38 是状态错误（player 已进入 ERROR 态），不重试也不 markSongFailed。
                    // 必须立即 reset+release，否则 MediaPlayer 在 ERROR 态疯狂回调 onError → -38 死循环刷屏。
                    if (what == -38) {
                        android.util.Log.w("MusicService", "State error (-38), resetting player to break loop")
                        try { mp.reset() } catch (_: Exception) {}
                        try { mp.release() } catch (_: Exception) {}
                        if (mediaPlayer === mp) mediaPlayer = null
                        return true
                    }

                    // ponytail: IO/超时类瞬时错误重试——切换 Meting 源后重试（what=1 extra=-1004 IO, extra=-110 超时,
                    // extra=-2147483648 未知/协议错误）。旧代码无差别 markSongFailed 导致整盘锁死。
                    // 天花板：重试次数 = Meting 源数量-1，覆盖所有源；永久错误（what=-38 state error）不重试。
                    val isTransient = what == 1 && (extra == -1004 || extra == -110 || extra == -2147483648)
                    val maxRetries = com.melodyflow.app.data.MusicRepository.METING_BASE_URLS.size - 1
                    if (isTransient && !isCached && retryCountForCurrentSong < maxRetries) {
                        retryCountForCurrentSong++
                        // ponytail: 切换 Meting 源——单一 API 服务器挂掉时自动换源重试
                        com.melodyflow.app.data.MusicRepository.switchMetingSource()
                        // ponytail: 保存出错前的位置，重试成功后 seek 回去。
                        // mp.currentPosition 在 error 后返回0不可靠，用 lastKnownPosition（每秒快照）
                        pendingSeekOnPrepare = lastKnownPosition
                        android.util.Log.w("MusicService", "Transient error, retrying (${retryCountForCurrentSong}/$maxRetries) for ${song.id} at pos=$pendingSeekOnPrepare")
                        // ponytail: reset+release 旧 player，避免 ERROR 态残留触发 -38 死循环
                        try { mp.reset() } catch (_: Exception) {}
                        try { mp.release() } catch (_: Exception) {}
                        if (mediaPlayer === mp) mediaPlayer = null
                        serviceScope.launch {
                            delay(800)
                            if (playbackVersion == versionAtStart && getCurrentSong()?.id == song.id) {
                                android.util.Log.i("MusicService", "Retry playback for ${song.id}")
                                playCurrentWithSource(null)
                            }
                        }
                        return true
                    }

                    // ponytail: 非瞬时错误也必须 reset+release，避免 ERROR 态残留死循环
                    try { mp.reset() } catch (_: Exception) {}
                    try { mp.release() } catch (_: Exception) {}
                    if (mediaPlayer === mp) mediaPlayer = null

                    // ponytail: 重试用完后尝试跨源回退——QQ 会员歌曲在 QQ 源无音频时找网易云同名曲。
                    // ponytail: getCrossSourceUrl 最多挂 8s，期间用户可能已切歌——不加版本守卫时
                    // startPlayback 会按「当前最新版本号」入场，释放新歌 player 播放旧歌（音画错位）。
                    serviceScope.launch {
                        if (playbackVersion != versionAtStart || getCurrentSong()?.id != song.id) {
                            android.util.Log.i("MusicService", "Skip stale cross-source fallback for ${song.id} (song changed)")
                            return@launch
                        }
                        val crossUrl: String? = musicRepository.getCrossSourceUrl(song)
                        if (!crossUrl.isNullOrBlank()) {
                            crossUrl.let { url ->
                                android.util.Log.i("MusicService", "Cross-source fallback after error for ${song.id}: ${url.take(50)}")
                                startPlayback(song, url, false)
                            }
                        } else {
                            notifyError("播放错误 (what=$what, extra=$extra)")
                            markSongFailed(song.id)
                        }
                    }
                    return true
                    }
                    onErrorBody()
                }
                player.setAudioAttributes(buildAudioAttributes())

            // ponytail: content:// URI 需走 setDataSource(Context, Uri) 重载（MediaStore 本地曲）；
            // 其余（文件路径 / http 在线流 / 已解析直链）用 String 重载。
            if (song.source == "webdav" && !authHeader.isNullOrBlank()) {
                // 计划③：WebDAV 需 Basic 鉴权头。media3 1.4.1 的 MediaItem.Builder 无 setHttpHeaders，
                // ExoPlayerEngine.setDataSource(path, headers) 内部改用 DefaultHttpDataSource.Factory
                // .setDefaultRequestProperties + DefaultMediaSourceFactory 透传 Authorization 头。
                player.setDataSource(effectivePath, java.util.HashMap<String, String>().apply { put("Authorization", authHeader) })
            } else if (effectivePath.startsWith("content:", ignoreCase = true)) {
                player.setDataSource(this@MusicService, android.net.Uri.parse(effectivePath))
            } else {
                player.setDataSource(effectivePath)
            }
            currentPlayingPath = path   // J2: 供 updateWifiLock 判断是否为在线流
            player.prepareAsync()
            mediaPlayer = player
        } catch (e: Exception) {
            android.util.Log.e("MusicService", "startPlayback failed", e)
            notifyError("播放初始化失败: ${e.message}")
            markSongFailed(song.id)
            // 自动跳到下一首（markSongFailed 内），整盘全失败由 songFailCount 闸门终止
        }
    }

    private fun buildBasicNotification(song: Song): Notification {
        val clickPendingIntent = homePendingIntent()
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(song.name)
            .setContentText(song.artist)
            .setSmallIcon(R.drawable.ic_music_note)
            .setContentIntent(clickPendingIntent)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun play() {
        if (!requestAudioFocus()) {
            android.util.Log.w("MusicService", "Audio focus not granted, cannot resume playback")
            return
        }
        try {
            mediaPlayer?.let {
                if (!it.isPlaying) {
                    it.start()
                    updatePlaybackState(PlaybackStateCompat.STATE_PLAYING)
                    startForeground(NOTIFICATION_ID, buildNotification())
                    handler.post(updateProgressRunnable)
                    notifyPlayStateChanged(true)
                }
            } ?: playCurrent()
        } catch (e: Exception) {
            android.util.Log.w("MusicService", "play() failed: ${e.message}")
        }
    }

    private fun pause() {
        // ponytail: 先停止进度轮询，无论 player 状态如何，防止后台持续轮询
        handler.removeCallbacks(updateProgressRunnable)
        try {
            mediaPlayer?.let {
                if (it.isPlaying) {
                    it.pause()
                    updatePlaybackState(PlaybackStateCompat.STATE_PAUSED)
                    stopForeground(false)
                    val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    notificationManager.notify(NOTIFICATION_ID, buildNotification())
                    notifyPlayStateChanged(false)
                }
            }
        } catch (e: Exception) {
            // ponytail: MediaPlayer 在后台可能状态异常
            android.util.Log.w("MusicService", "pause() failed: ${e.message}")
        }
    }

    private fun togglePlayPause() {
        try {
            mediaPlayer?.let {
                if (it.isPlaying) pause() else play()
            } ?: playCurrent()
        } catch (e: Exception) {
            android.util.Log.w("MusicService", "togglePlayPause failed: ${e.message}")
        }
    }

    /**
     * 下一首。
     * @param fromCompletion true=由「本曲自动播完」触发（顺序模式在末曲应停）；
     *   false=用户手动切歌 / 跳过错歌（顺序模式在末曲仍回卷第一首，符合通用播放器手感）。
     */
    private fun playNext(fromCompletion: Boolean = false) {
        if (playlist.isEmpty()) return
        // V22: 电台模式 — 不循环，到末尾时追加新歌后继续
        if (isRadioMode && currentIndex >= playlist.size - 1) {
            // 已经在最后一首，先尝试获取更多
            maybeFetchMoreRadio()
            // ponytail: V23 修复"电台只能听一首"——追加是异步的，此前未等追加落地就 currentIndex=0
            // 回跳第一首，导致新追加的歌永远播不到、始终重复第一首。
            // 现改为：追加进行中则有限次延迟重试（等 append 落地后 natural 走到下一首）；
            // 重试用尽仍无新歌才回跳第一首兜底。
            if (currentIndex >= playlist.size - 1) {
                if (isRadioFetching && radioAppendRetries < RADIO_APPEND_MAX_RETRIES) {
                    radioAppendRetries++
                    android.util.Log.d("MusicService", "Radio append in flight, retry #$radioAppendRetries in 400ms")
                    handler.postDelayed({
                        // 重试时若已退出电台模式或切走了歌，不再继续
                        if (isRadioMode) { playNext() }
                    }, 400)
                    return
                }
                radioAppendRetries = 0
                // 追加彻底失败（或未触发）时的兜底：整队列循环
                if (playlist.size > 1) {
                    currentIndex = 0
                }
            } else {
                radioAppendRetries = 0
            }
        } else {
            when (playMode) {
                PlayMode.RANDOM -> {
                    if (playlist.size > 1) {
                        var newIndex: Int
                        do { newIndex = (0 until playlist.size).random() } while (newIndex == currentIndex)
                        currentIndex = newIndex
                    } else {
                        currentIndex = (currentIndex + 1) % playlist.size
                    }
                }
                // 顺序播放 vs 列表循环的**唯一真实差异**：自动播完到末曲时，顺序播放停住不回卷。
                // 此前两者共用 `(index+1) % size` 分支，行为完全一致 → 「顺序播放」名不副实。
                PlayMode.SEQUENCE -> {
                    if (currentIndex >= playlist.size - 1 && fromCompletion) {
                        stopAtPlaylistEnd()
                        return
                    }
                    currentIndex = (currentIndex + 1) % playlist.size
                }
                // 列表循环：无脑回卷
                else -> currentIndex = (currentIndex + 1) % playlist.size
            }
        }
        radioAppendRetries = 0
        maybeFetchMoreRadio()
        // ponytail: 切到下一首=换了新歌，重置同曲瞬态重试预算，避免把上一首的计数带进新歌
        retryCountForCurrentSong = 0
        playCurrent()
    }

    /**
     * 顺序播放走到列表末尾：停在末曲，不回卷、不自动续播。
     * 与 pause() 的区别：本曲已播完时 player 处于非 playing 态，pause() 会整体空转
     * （通知/播放态都不更新，UI 看起来「卡在播放中」），故这里无条件收尾。
     * seekTo(0) 让用户按播放键时从末曲开头重播，而不是停在波形尾部一动不动。
     */
    private fun stopAtPlaylistEnd() {
        android.util.Log.i("MusicService", "SEQUENCE: playlist finished, stop at end (no wrap)")
        handler.removeCallbacks(updateProgressRunnable)
        try {
            mediaPlayer?.let { player ->
                if (player.isPlaying) player.pause()
                player.seekTo(0)
            }
        } catch (e: Exception) {
            android.util.Log.w("MusicService", "stopAtPlaylistEnd player teardown failed: ${e.message}")
        }
        updatePlaybackState(PlaybackStateCompat.STATE_PAUSED)
        try {
            stopForeground(false)
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIFICATION_ID, buildNotification())
        } catch (e: Exception) {
            android.util.Log.w("MusicService", "stopAtPlaylistEnd notify failed: ${e.message}")
        }
        notifyPlayStateChanged(false)
    }

    private fun playPrevious() {
        if (playlist.isEmpty()) return
        currentIndex = if (currentIndex > 0) currentIndex - 1 else playlist.size - 1
        retryCountForCurrentSong = 0
        playCurrent()
    }

    fun seekTo(position: Int) {
        try {
            mediaPlayer?.seekTo(position)
            updatePlaybackState(if (mediaPlayer?.isPlaying == true) PlaybackStateCompat.STATE_PLAYING else PlaybackStateCompat.STATE_PAUSED)
        } catch (e: Exception) {
            android.util.Log.w("MusicService", "seekTo failed: ${e.message}")
        }
    }

    fun setPlayMode(mode: PlayMode) {
        playMode = mode
        _playMode.value = mode
        // 持久化：跨进程/重启保留（无此步则退出 App 后回到「顺序播放」）
        getSharedPreferences("MelodyFlow", MODE_PRIVATE).edit()
            .putString("play_mode", mode.name).apply()
        android.util.Log.i("MusicService", "setPlayMode: $mode (persisted)")
    }
    fun getPlayMode(): PlayMode = playMode
    fun getCurrentSong(): Song? = if (playlist.isNotEmpty() && currentIndex < playlist.size) playlist[currentIndex] else null
    fun getCurrentIndex(): Int = currentIndex
    fun getPlaylist(): List<Song> = playlist.toList()

    // V22: 拖拽排序 — 移动播放列表项
    fun movePlaylistItem(from: Int, to: Int) {
        if (from !in playlist.indices || to !in playlist.indices) return
        val item = playlist.removeAt(from)
        playlist.add(to, item)
        // 更新 currentIndex
        when {
            currentIndex == from -> currentIndex = to
            from < to && currentIndex in (from + 1)..to -> currentIndex--
            from > to && currentIndex in to until from -> currentIndex++
        }
        _playlist.value = playlist.toList()
    }

    fun playAt(index: Int) {
        if (index in playlist.indices) {
            currentIndex = index
            resetSkipGuard()
            playCurrent()
        }
    }

    /** ponytail: 插入到当前歌曲之后，作为「下一首播放」；重复歌曲去重，不打断当前播放 */
    fun playNextInQueue(song: Song) {
        if (playlist.any { it.id == song.id && it.source == song.source }) {
            return
        }
        val insertAt = (currentIndex + 1).coerceIn(0, playlist.size)
        playlist.add(insertAt, song)
        _playlist.value = playlist.toList()
    }

    fun isPlaying(): Boolean = try { mediaPlayer?.isPlaying ?: false } catch (_: Exception) { false }
    fun getCurrentPosition(): Int = try { mediaPlayer?.currentPosition ?: 0 } catch (_: Exception) { 0 }
    fun getDuration(): Int {
        if (!isPlayerPrepared) return 0
        return try {
            mediaPlayer?.duration ?: 0
        } catch (e: Exception) {
            0
        }
    }
    fun isPrepared(): Boolean = isPlayerPrepared

    fun setSpeed(speed: Float) {
        playbackSpeed = speed
        mediaPlayer?.let { player ->
            try {
                player.setPlaybackSpeed(speed)
            } catch (e: Exception) {
                android.util.Log.w("MusicService", "setSpeed failed: ${e.message}")
            }
        }
        // 持久化速度偏好
        getSharedPreferences("MelodyFlow", MODE_PRIVATE)
            .edit().putFloat("playback_speed", speed).apply()
    }

    fun getSpeed(): Float = playbackSpeed

    fun getAudioSessionId(): Int = mediaPlayer?.audioSessionId ?: 0

    // --- Sleep Timer ---

    fun setSleepTimer(minutes: Int) {
        android.util.Log.d("MusicService", "setSleepTimer: minutes=$minutes")
        cancelSleepTimer()

        sleepTimerMode = SleepTimerMode.FIXED_TIME
        sleepTimerEndTime = System.currentTimeMillis() + (minutes * 60 * 1000L)
        isSleepTimerActive = true

        // ponytail: AlarmManager 替代 Handler.postDelayed，Doze 模式下也能准时触发
        val alarmManager = getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(this, MusicService::class.java).apply {
            action = ACTION_SLEEP_TIMER_FIRED
        }
        val pendingIntent = PendingIntent.getService(
            this, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        // ponytail: SCHEDULE_EXACT_ALARM 在 Android 12+ 需用户手动授权，未授权时回退 setAndAllowWhileIdle（精度约 1 分钟，够用）
        val canUseExactAlarm = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            alarmManager.canScheduleExactAlarms()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            if (canUseExactAlarm) {
                alarmManager.setExactAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP, sleepTimerEndTime, pendingIntent
                )
            } else {
                alarmManager.setAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP, sleepTimerEndTime, pendingIntent
                )
            }
        } else {
            alarmManager.setExact(AlarmManager.RTC_WAKEUP, sleepTimerEndTime, pendingIntent)
        }
        android.util.Log.d("MusicService", "setSleepTimer: alarm scheduled via AlarmManager for $minutes minutes")
    }

    fun setSleepTimerEndOfSong() {
        android.util.Log.d("MusicService", "setSleepTimerEndOfSong")
        cancelSleepTimer()
        sleepTimerMode = SleepTimerMode.END_OF_SONG
        isSleepTimerActive = true
        remainingSongsCount = 0
    }

    fun setSleepTimerAfterSongs(songCount: Int) {
        android.util.Log.d("MusicService", "setSleepTimerAfterSongs: songCount=$songCount")
        cancelSleepTimer()
        sleepTimerMode = SleepTimerMode.AFTER_SONGS
        isSleepTimerActive = true
        remainingSongsCount = songCount
    }

    fun cancelSleepTimer() {
        android.util.Log.d("MusicService", "cancelSleepTimer")
        // V3.6: 取消渐弱
        volumeFader?.cancel()
        volumeFader = null
        isSleepFadeInProgress = false
        // ponytail: 用和 set 相同的 flag 构造 PendingIntent 以确保能 cancel
        val alarmManager = getSystemService(Context.ALARM_SERVICE) as? AlarmManager
        val intent = Intent(this, MusicService::class.java).apply {
            action = ACTION_SLEEP_TIMER_FIRED
        }
        val pendingIntent = PendingIntent.getService(
            this, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        alarmManager?.cancel(pendingIntent)
        isSleepTimerActive = false
        sleepTimerEndTime = 0
        sleepTimerMode = SleepTimerMode.OFF
        remainingSongsCount = 0
    }

    fun isSleepTimerActive(): Boolean = isSleepTimerActive
    fun getSleepTimerMode(): SleepTimerMode = sleepTimerMode
    fun getSleepTimerEndTime(): Long = sleepTimerEndTime
    fun getRemainingSongsCount(): Int = remainingSongsCount

    private fun handleSleepTimerOnSongCompleted() {
        android.util.Log.d("MusicService", "handleSleepTimerOnSongCompleted: sleepTimerMode=$sleepTimerMode, remainingSongsCount=$remainingSongsCount")
        if (!isSleepTimerActive) return

        when (sleepTimerMode) {
            SleepTimerMode.END_OF_SONG -> {
                android.util.Log.d("MusicService", "handleSleepTimerOnSongCompleted: END_OF_SONG mode, pausing")
                performSleepPause()
            }
            SleepTimerMode.AFTER_SONGS -> {
                remainingSongsCount--
                android.util.Log.d("MusicService", "handleSleepTimerOnSongCompleted: AFTER_SONGS mode, remaining=$remainingSongsCount")
                if (remainingSongsCount <= 0) {
                    performSleepPause()
                }
            }
            else -> {
                // FIXED_TIME mode, do nothing here (handled by AlarmManager)
            }
        }
    }

    // V3.6: 渐弱定时器 — 读取用户配置，决定是渐弱还是硬切
    private fun getSleepFadeDurationMs(): Long {
        val prefs = getSharedPreferences("MelodyFlow", MODE_PRIVATE)
        if (!prefs.getBoolean("sleep_timer_fade_enabled", true)) return 0
        return prefs.getInt("sleep_timer_fade_duration_sec", 30) * 1000L
    }

    private fun maybeStartSleepFade(player: ExoPlayerEngine) {
        if (isSleepFadeInProgress) return
        val fadeMs = getSleepFadeDurationMs()
        if (fadeMs <= 0) return
        if (!isSleepTimerActive) return

        val duration = try { player.duration } catch (e: Exception) { return } ?: return
        val position = try { player.currentPosition } catch (e: Exception) { return } ?: return
        val remaining = duration - position

        // FIXED_TIME: 基于定时器结束时间计算剩余
        // END_OF_SONG / AFTER_SONGS: 基于歌曲剩余时间计算
        val shouldStartFade = when (sleepTimerMode) {
            SleepTimerMode.FIXED_TIME -> {
                val msUntilTimerEnd = sleepTimerEndTime - System.currentTimeMillis()
                msUntilTimerEnd in 1..fadeMs
            }
            SleepTimerMode.END_OF_SONG -> {
                remaining in 1..fadeMs
            }
            // AFTER_SONGS: 只有**最后一首**才该渐弱。此前与 END_OF_SONG 同分支 →
            // 前几首播到末尾就渐弱并被回调 pause() 掉，整列表只响第一首（潜伏 bug，
            // 由「播完当前列表再关闭」接线后才会暴露）。
            SleepTimerMode.AFTER_SONGS -> {
                remainingSongsCount <= 1 && remaining in 1..fadeMs
            }
            else -> false
        }

        if (shouldStartFade) {
            android.util.Log.d("MusicService", "Starting sleep fade: fadeMs=$fadeMs, remaining=$remaining")
            isSleepFadeInProgress = true
            volumeFader = com.melodyflow.app.util.VolumeFader(player, handler)
            volumeFader?.fadeOut(fadeMs) {
                android.util.Log.d("MusicService", "Sleep fade complete, pausing")
                isSleepFadeInProgress = false
                pause()
                cancelSleepTimer()
            }
        }
    }

    /**
     * 睡眠定时 · 「播完当前列表再关闭」（sleep_timer_finish_playlist）。
     *
     * 语义：固定时长到点时不打断正在播的歌，改为把当前播放列表**这一轮**播完再停。
     * 实现：把定时模式转成 AFTER_SONGS，剩余曲数 = 列表剩余量；到末曲自然触发
     * performSleepPause（此时 mode 已非 FIXED_TIME，不会再次延迟）。
     *
     * 只对 FIXED_TIME 生效 —— 用户显式选「本曲结束」时不该被这个开关改写意图。
     * 到点时若渐弱已启动（fadeMs 与定时窗口有重叠），必须撤销渐弱并复原音量，
     * 否则渐弱回调会在列表中途把播放停掉，与本开关语义相反。
     *
     * @return true = 已接管定时（调用方不得再暂停）
     */
    private fun deferStopToPlaylistEnd(): Boolean {
        if (sleepTimerMode != SleepTimerMode.FIXED_TIME) return false
        val finishPlaylist = getSharedPreferences("MelodyFlow", MODE_PRIVATE)
            .getBoolean("sleep_timer_finish_playlist", false)
        if (!finishPlaylist) return false
        // 列表为空或已在末曲 → 没有「播完列表」可等，直接按固定时长停
        if (playlist.isEmpty() || currentIndex >= playlist.size - 1) return false
        volumeFader?.cancel()
        volumeFader = null
        isSleepFadeInProgress = false
        sleepTimerMode = SleepTimerMode.AFTER_SONGS
        remainingSongsCount = (playlist.size - currentIndex).coerceAtLeast(1)
        android.util.Log.i(
            "MusicService",
            "Sleep timer: defer stop until playlist end (remaining=$remainingSongsCount)"
        )
        return true
    }

    private fun performSleepPause() {
        // 「播完当前列表再关闭」优先：仅对固定时长定时生效，到点不硬切，改为等列表播完再停
        if (deferStopToPlaylistEnd()) return
        val fadeMs = getSleepFadeDurationMs()
        val isPlaying = try { mediaPlayer?.isPlaying == true } catch (_: Exception) { false }
        if (fadeMs > 0 && !isSleepFadeInProgress && isPlaying) {
            // 渐弱尚未开始（定时器精确触发但歌曲未到末尾），立即启动
            isSleepFadeInProgress = true
            volumeFader = try { mediaPlayer?.let { com.melodyflow.app.util.VolumeFader(it, handler) } } catch (_: Exception) { null }
            if (volumeFader != null) {
                volumeFader?.fadeOut(fadeMs) {
                    isSleepFadeInProgress = false
                    pause()
                    cancelSleepTimer()
                }
            } else {
                // ponytail: VolumeFader 创建失败，直接暂停
                isSleepFadeInProgress = false
                pause()
                cancelSleepTimer()
            }
        } else if (!isSleepFadeInProgress) {
            // 渐弱禁用或已通过 maybeStartSleepFade 完成
            pause()
            cancelSleepTimer()
        }
        // 如果 isSleepFadeInProgress == true，渐弱完成后会自动 pause + cancelSleepTimer
    }

    private fun updateMetadata(song: Song) {
        val duration = try { mediaPlayer?.duration?.toLong() ?: 0 } catch (_: Exception) { 0L }
        val metadata = MediaMetadataCompat.Builder()
            .putString(MediaMetadataCompat.METADATA_KEY_MEDIA_ID, song.id)
            .putString(MediaMetadataCompat.METADATA_KEY_TITLE, song.name)
            .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, song.artist)
            .putString(MediaMetadataCompat.METADATA_KEY_ALBUM, song.album)
            .putLong(MediaMetadataCompat.METADATA_KEY_DURATION, duration)
            .build()
        mediaSession.setMetadata(metadata)

        val cachedArt = albumArtCache[song.id]
        if (cachedArt != null) {
            cachedNotificationSongId = song.id
            cachedNotificationBitmap = cachedArt
            val updatedMetadata = MediaMetadataCompat.Builder(metadata)
                .putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, cachedArt)
                .build()
            mediaSession.setMetadata(updatedMetadata)
        } else {
            loadAlbumArt(song.pic) { bitmap ->
                if (bitmap != null) {
                    albumArtCache[song.id] = bitmap
                    cachedNotificationSongId = song.id
                    cachedNotificationBitmap = bitmap
                }
                val updatedMetadata = MediaMetadataCompat.Builder(metadata)
                    .putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, bitmap)
                    .build()
                mediaSession.setMetadata(updatedMetadata)
            }
        }
    }

    private fun loadAlbumArt(url: String, callback: (Bitmap?) -> Unit) {
        serviceScope.launch(Dispatchers.IO) {
            try {
                val future = Glide.with(this@MusicService)
                    .asBitmap()
                    .load(url)
                    .submit(256, 256)
                val bitmap = future.get()
                withContext(Dispatchers.Main) { callback(bitmap) }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) { callback(null) }
            }
        }
    }

    private fun updatePlaybackState(state: Int) {
        val position = try { mediaPlayer?.currentPosition?.toLong() ?: 0 } catch (_: Exception) { 0L }
        _playbackProgress.value = position
        val duration = try { mediaPlayer?.duration?.toLong() ?: 0 } catch (_: Exception) { 0L }
        if (duration > 0) {
            _playbackDuration.value = duration
        }
        val playbackState = PlaybackStateCompat.Builder()
            .setState(state, position, 1.0f)
            .setActions(
                PlaybackStateCompat.ACTION_PLAY or
                PlaybackStateCompat.ACTION_PAUSE or
                PlaybackStateCompat.ACTION_SKIP_TO_NEXT or
                PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS or
                PlaybackStateCompat.ACTION_SEEK_TO or
                PlaybackStateCompat.ACTION_STOP
            )
            .build()
        mediaSession.setPlaybackState(playbackState)
    }

    private fun buildNotification(): Notification {
        val currentSong = getCurrentSong()
        val isPlaying = isPlaying()

        val clickPendingIntent = homePendingIntent()

        val playPauseIntent = Intent(this, MusicService::class.java).apply { action = ACTION_PLAY_PAUSE }
        val playPausePendingIntent = PendingIntent.getService(this, 1, playPauseIntent, PendingIntent.FLAG_IMMUTABLE)

        val nextIntent = Intent(this, MusicService::class.java).apply { action = ACTION_NEXT }
        val nextPendingIntent = PendingIntent.getService(this, 2, nextIntent, PendingIntent.FLAG_IMMUTABLE)

        val previousIntent = Intent(this, MusicService::class.java).apply { action = ACTION_PREVIOUS }
        val previousPendingIntent = PendingIntent.getService(this, 3, previousIntent, PendingIntent.FLAG_IMMUTABLE)

        val largeIcon: Bitmap? = if (currentSong != null && cachedNotificationSongId == currentSong.id) {
            cachedNotificationBitmap
        } else {
            albumArtCache[currentSong?.id]
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(currentSong?.name ?: "悠音流")
            .setContentText(currentSong?.artist ?: "Unknown Artist")
            .setSmallIcon(R.drawable.ic_music_note)
            .setLargeIcon(largeIcon)
            .setContentIntent(clickPendingIntent)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(isPlaying)
            .addAction(R.drawable.ic_previous, "Previous", previousPendingIntent)
            .addAction(
                if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play,
                if (isPlaying) "Pause" else "Play",
                playPausePendingIntent
            )
            .addAction(R.drawable.ic_next, "Next", nextPendingIntent)
            .setStyle(
                androidx.media.app.NotificationCompat.MediaStyle()
                    .setMediaSession(mediaSession.sessionToken)
                    .setShowActionsInCompactView(0, 1, 2)
            )
            .build()
    }
}