package com.melodyflow.app.ui

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.TextureView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.bumptech.glide.Glide
import com.melodyflow.app.R
import com.melodyflow.app.service.MusicService
import com.melodyflow.app.util.EasterEggManager
import com.melodyflow.app.util.Logger
import java.io.File

/**
 * 鸣潮爱弥斯彩蛋视频播放界面（spec: player-easter-egg-aimisi-video · Task 3）。
 *
 * 横屏全屏沉浸式：TextureView + MediaPlayer 静音循环播放本地 MP4 背景，
 * 歌曲音频由 MusicService 继续播放不受影响。悬浮层显示歌曲信息 + 控制 + 进度。
 *
 * ponytail: 视频必须 TextureView+MediaPlayer（不能用 VideoView）——VideoView 不暴露
 * MediaPlayer.setVolume，改系统音量会同时影响歌曲音频。
 */
class EasterEggVideoActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_VIDEO_PATH = "extra_video_path"
        const val EXTRA_SONG_TITLE = "extra_song_title"
        const val EXTRA_SONG_ARTIST = "extra_song_artist"
        const val EXTRA_SONG_PIC = "extra_song_pic"
        private const val PROGRESS_INTERVAL_MS = 500L
    }

    private lateinit var textureVideo: TextureView
    private lateinit var btnExit: ImageButton
    private lateinit var btnPrev: ImageButton
    private lateinit var btnPlayPause: ImageButton
    private lateinit var btnNext: ImageButton
    private lateinit var ivCover: ImageView
    private lateinit var tvTitle: TextView
    private lateinit var tvArtist: TextView
    private lateinit var tvLyric: TextView
    private lateinit var tvTimeCurrent: TextView
    private lateinit var tvTimeTotal: TextView
    private lateinit var seekProgress: SeekBar

    private var mediaPlayer: MediaPlayer? = null
    private var videoPath: String? = null

    private var musicService: MusicService? = null
    private var serviceBound = false
    private var isSeeking = false

    private val handler = Handler(Looper.getMainLooper())
    private val progressRunnable = object : Runnable {
        override fun run() {
            if (isFinishing || isDestroyed) return
            musicService?.let { s ->
                try {
                    val pos = s.getCurrentPosition()
                    val dur = s.getDuration()
                    if (dur > 0 && !isSeeking) {
                        seekProgress.max = dur
                        seekProgress.progress = pos
                        tvTimeCurrent.text = formatTime(pos.toLong())
                        tvTimeTotal.text = formatTime(dur.toLong())
                    }
                    updatePlayButton(s.isPlaying())
                } catch (_: Exception) {
                    // Service 尚未 prepare 完，跳过本次更新
                }
            }
            handler.postDelayed(this, PROGRESS_INTERVAL_MS)
        }
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            if (isFinishing || isDestroyed) return
            musicService = (binder as? MusicService.LocalBinder)?.getService()
            serviceBound = true
        }
        override fun onServiceDisconnected(name: ComponentName?) {
            musicService = null
            serviceBound = false
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // spec Requirement「沉浸式视觉」+ 强制横屏
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        WindowCompat.getInsetsController(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            // ponytail: 滑动边缘 transient 唤出系统栏，不永久占用屏幕
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }

        setContentView(R.layout.activity_easter_egg_video)

        bindViews()
        setupControls()
        loadSongInfo()
        prepareVideo()

        // ponytail: 绑定 Service 读进度/播放态；控制按钮用 startService action 不依赖绑定顺序
        bindService(Intent(this, MusicService::class.java), serviceConnection, Context.BIND_AUTO_CREATE)
    }

    private fun bindViews() {
        textureVideo = findViewById(R.id.textureVideo)
        btnExit = findViewById(R.id.btnExit)
        btnPrev = findViewById(R.id.btnPrev)
        btnPlayPause = findViewById(R.id.btnPlayPause)
        btnNext = findViewById(R.id.btnNext)
        ivCover = findViewById(R.id.ivCover)
        tvTitle = findViewById(R.id.tvTitle)
        tvArtist = findViewById(R.id.tvArtist)
        tvLyric = findViewById(R.id.tvLyric)
        tvTimeCurrent = findViewById(R.id.tvTimeCurrent)
        tvTimeTotal = findViewById(R.id.tvTimeTotal)
        seekProgress = findViewById(R.id.seekProgress)
    }

    private fun setupControls() {
        btnExit.setOnClickListener { finish() }
        // ponytail: 复用 MusicService onStartCommand 已有的 action 分发，零额外协议
        btnPrev.setOnClickListener { sendMusicAction(MusicService.ACTION_PREVIOUS) }
        btnNext.setOnClickListener { sendMusicAction(MusicService.ACTION_NEXT) }
        btnPlayPause.setOnClickListener { sendMusicAction(MusicService.ACTION_PLAY_PAUSE) }
        seekProgress.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) tvTimeCurrent.text = formatTime(progress.toLong())
            }
            override fun onStartTrackingTouch(sb: SeekBar?) { isSeeking = true }
            override fun onStopTrackingTouch(sb: SeekBar?) {
                musicService?.seekTo(sb?.progress ?: 0)
                isSeeking = false
            }
        })
    }

    private fun sendMusicAction(action: String) {
        startService(Intent(this, MusicService::class.java).apply { this.action = action })
    }

    private fun loadSongInfo() {
        tvTitle.text = intent.getStringExtra(EXTRA_SONG_TITLE) ?: "雪落长离"
        tvArtist.text = intent.getStringExtra(EXTRA_SONG_ARTIST) ?: "爱弥斯 · 鸣潮原声"
        val pic = intent.getStringExtra(EXTRA_SONG_PIC).orEmpty()
        if (pic.isNotEmpty()) {
            Glide.with(this).load(pic).placeholder(R.drawable.ic_music_note).into(ivCover)
        } else {
            ivCover.setImageResource(R.drawable.ic_music_note)
        }
    }

    private fun prepareVideo() {
        videoPath = intent.getStringExtra(EXTRA_VIDEO_PATH) ?: EasterEggManager.pickVideoPath()
        // ponytail: TextureView 必须等 SurfaceTexture 就绪才能挂 MediaPlayer，否则 setSurface 无效
        textureVideo.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(surface: SurfaceTexture, w: Int, h: Int) {
                startVideo(surface)
            }
            override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, w: Int, h: Int) {}
            override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean = true
            override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {}
        }
    }

    private fun startVideo(surface: SurfaceTexture) {
        val path = videoPath
        if (path.isNullOrEmpty() || !File(path).exists()) {
            Toast.makeText(this, "彩蛋视频未找到：$path", Toast.LENGTH_LONG).show()
            Logger.e("EasterEggVideo", "video not found: $path")
            return
        }
        releasePlayer()
        mediaPlayer = MediaPlayer().apply {
            setSurface(android.view.Surface(surface))
            setDataSource(path)
            // spec Requirement「视频静音」——setVolume 0 只影响此 MediaPlayer，歌曲音频由 MusicService 独立播放
            setVolume(0f, 0f)
            // spec Requirement「视频循环」
            isLooping = true
            setOnVideoSizeChangedListener { _, w, h -> applyCenterCrop(w, h) }
            setOnPreparedListener { it.start() }
            setOnErrorListener { _, what, extra ->
                Logger.e("EasterEggVideo", "MediaPlayer error what=$what extra=$extra")
                Toast.makeText(this@EasterEggVideoActivity, "视频播放失败", Toast.LENGTH_SHORT).show()
                true
            }
            prepareAsync()
        }
    }

    /**
     * ponytail: center-crop 全屏填充——按较大边缩放并平移居中，超出部分裁切。
     * ceiling：纯 Matrix 变换，无旋转/透视校正；对横屏 16:9 视频在 16:9 屏上几乎无裁切。
     */
    private fun applyCenterCrop(videoW: Int, videoH: Int) {
        val viewW = textureVideo.width
        val viewH = textureVideo.height
        if (viewW == 0 || viewH == 0 || videoW == 0 || videoH == 0) return
        val scale = maxOf(viewW.toFloat() / videoW, viewH.toFloat() / videoH)
        val matrix = Matrix().apply {
            setScale(scale, scale)
            postTranslate((viewW - videoW * scale) / 2f, (viewH - videoH * scale) / 2f)
        }
        textureVideo.setTransform(matrix)
    }

    private fun updatePlayButton(isPlaying: Boolean) {
        btnPlayPause.setImageResource(if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play)
    }

    /** ponytail: mm:ss（<1h）/ h:mm:ss，与 PlayerActivity.formatTime 对齐。 */
    private fun formatTime(ms: Long): String {
        val totalSec = (ms / 1000).coerceAtLeast(0L)
        val m = totalSec / 60
        val s = totalSec % 60
        return if (m >= 60) "%d:%02d:%02d".format(m / 60, m % 60, s)
        else "%02d:%02d".format(m, s)
    }

    override fun onResume() {
        super.onResume()
        handler.postDelayed(progressRunnable, PROGRESS_INTERVAL_MS)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(progressRunnable)
    }

    private fun releasePlayer() {
        mediaPlayer?.let { mp ->
            try { mp.stop() } catch (_: Exception) { }
            mp.release()
        }
        mediaPlayer = null
    }

    override fun onDestroy() {
        handler.removeCallbacks(progressRunnable)
        releasePlayer()
        if (serviceBound) {
            unbindService(serviceConnection)
            serviceBound = false
        }
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // ponytail: 重新获焦时再次隐藏系统栏——弹窗/切前台后系统栏会恢复显示
        if (hasFocus && !isFinishing) {
            WindowCompat.getInsetsController(window, window.decorView)
                .hide(WindowInsetsCompat.Type.systemBars())
        }
    }
}
