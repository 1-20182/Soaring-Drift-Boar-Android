package com.melodyflow.app.ui

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.IBinder
import android.provider.MediaStore
import android.view.View
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.melodyflow.app.R
import com.melodyflow.app.service.MusicService
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * FEAT-C Aura 氛围空间（PRD：deliverables/prd/FEAT-C-Aura-Space.md，设计：ui-design/prototype-v18.html）。
 *
 * 全屏沉浸极光：[AuraSpectrumView] 随当前播放频谱呼吸流动；玻璃控制条常隐、触摸唤出
 * （播放/切歌/预设/截图/退出）；预设冥想/专注/助眠调呼吸节奏与暗化。退出释放 GL/频谱资源。
 * 挂载：播放器「更多」浮窗 → 氛围空间（不新增底部 Tab 红线）。
 */
class AuraSpaceActivity : AppCompatActivity() {

    private var musicService: MusicService? = null
    private var serviceBound = false
    private var sessionPollJob: kotlinx.coroutines.Job? = null

    private lateinit var canvasView: com.melodyflow.app.ui.view.lga.AuraBarsView
    private lateinit var videoView: com.melodyflow.app.ui.view.VideoBackgroundView
    private lateinit var ctrlBar: View
    private lateinit var hint: TextView
    private lateinit var tvTitle: TextView
    private lateinit var tvArtist: TextView
    private lateinit var btnPlayPause: ImageButton

    // 预设（冥想/专注/助眠）：调极光底呼吸节奏 + 整体亮度（aura_preset 持久化）
    private val presetButtons by lazy {
        mapOf(
            AuraPreset.MEDITATION to findViewById<MaterialButton>(R.id.btnPresetMeditation),
            AuraPreset.FOCUS to findViewById<MaterialButton>(R.id.btnPresetFocus),
            AuraPreset.SLEEP to findViewById<MaterialButton>(R.id.btnPresetSleep)
        )
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            if (isFinishing || isDestroyed) return
            musicService = (binder as? MusicService.LocalBinder)?.getService()
            serviceBound = true
            observeServiceState()
            pollAudioSession()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            musicService = null
            serviceBound = false
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_aura_space)
        hideSystemBars()

        canvasView = findViewById(R.id.auraCanvas)
        videoView = findViewById(R.id.auraVideo)
        ctrlBar = findViewById(R.id.auraCtrlBar)
        hint = findViewById(R.id.tvAuraHint)
        tvTitle = findViewById(R.id.tvAuraTitle)
        tvArtist = findViewById(R.id.tvAuraArtist)
        btnPlayPause = findViewById(R.id.btnAuraPlayPause)

        applyPreset(loadPreset(), save = false)

        // 触摸任意处唤出/隐藏控制条（3s 无操作再隐由用户手动收起即可，首版从简）
        findViewById<View>(R.id.auraRoot).setOnClickListener {
            val show = ctrlBar.visibility != View.VISIBLE
            ctrlBar.visibility = if (show) View.VISIBLE else View.GONE
            hint.visibility = if (show) View.GONE else View.VISIBLE
        }

        // 播控：走 MusicService 标准动作（与通知栏/耳机线控同链路）
        findViewById<ImageButton>(R.id.btnAuraPrev).setOnClickListener { sendServiceAction(MusicService.ACTION_PREVIOUS) }
        findViewById<ImageButton>(R.id.btnAuraNext).setOnClickListener { sendServiceAction(MusicService.ACTION_NEXT) }
        btnPlayPause.setOnClickListener { sendServiceAction(MusicService.ACTION_PLAY_PAUSE) }

        presetButtons.forEach { (preset, btn) ->
            btn.setOnClickListener { applyPreset(preset, save = true) }
        }
        findViewById<TextView>(R.id.btnAuraExit).setOnClickListener { finish() }
        findViewById<TextView>(R.id.btnAuraShot).setOnClickListener { saveScreenshot() }

        // v2：视频背景（极光视频循环，接入容易+性能开销低于逐帧自绘；播放失败露出下层极光 canvas 兜底）
        videoView.setVideoUri(android.net.Uri.parse("android.resource://${packageName}/${R.raw.bg_aura_1}"))

        // 服务未起时先拉起（无歌可播则纯呼吸模式，不报错）
        startService(Intent(this, MusicService::class.java))
        bindService(Intent(this, MusicService::class.java), serviceConnection, Context.BIND_AUTO_CREATE)
    }

    private fun sendServiceAction(action: String) {
        startService(Intent(this, MusicService::class.java).setAction(action))
    }

    private fun observeServiceState() {
        val svc = musicService ?: return
        lifecycleScope.launch {
            svc.currentSongFlow.collect { song ->
                if (isFinishing || isDestroyed) return@collect
                if (song != null) {
                    tvTitle.text = song.name
                    tvArtist.text = song.artist
                }
            }
        }
        lifecycleScope.launch {
            svc.isPlayingFlow.collect { playing ->
                btnPlayPause.setImageResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play)
            }
        }
    }

    /** 轮询拿播放会话（切歌会换 session，periodic 刷新；失败保持纯呼吸模式） */
    private fun pollAudioSession() {
        sessionPollJob?.cancel()
        sessionPollJob = lifecycleScope.launch {
            var lastId = 0
            while (!isFinishing && !isDestroyed) {
                val id = musicService?.getAudioSessionId() ?: 0
                if (id != 0 && id != lastId && canvasView.attachSession(id)) {
                    lastId = id
                }
                delay(2000)
            }
        }
    }

    private fun applyPreset(preset: AuraPreset, save: Boolean) {
        // 预设调极光底整体亮度（助眠最暗不刺眼，UI-C §3）；呼吸节奏由 LgaAuroraBackgroundView 内置周期承担
        findViewById<View>(R.id.auraGlow).alpha = preset.glowAlpha
        presetButtons.forEach { (p, btn) ->
            val on = p == preset
            btn.strokeWidth = if (on) resources.displayMetrics.density.toInt() * 2 else 1
            btn.alpha = if (on) 1f else 0.55f
        }
        if (save) getSharedPreferences("melodyflow_settings", Context.MODE_PRIVATE)
            .edit().putString("aura_preset", preset.name).apply()
    }

    /** 氛围预设：亮度分级（冥想柔和 / 专注全亮 / 助眠最暗） */
    enum class AuraPreset(val glowAlpha: Float) { MEDITATION(0.5f), FOCUS(0.72f), SLEEP(0.3f) }

    private fun loadPreset(): AuraPreset {
        val name = getSharedPreferences("melodyflow_settings", Context.MODE_PRIVATE)
            .getString("aura_preset", null) ?: return AuraPreset.FOCUS
        return runCatching { AuraPreset.valueOf(name) }.getOrDefault(AuraPreset.FOCUS)
    }

    /**
     * 截帧存 MediaStore。PixelCopy 直接拷贝窗口合成结果（View.draw 拿不到 RenderThread
     * 合成内容，真机实测存出纯色空图）；API<26 回退 View.draw。失败仅 Toast 不阻断。
     */
    private fun saveScreenshot() {
        try {
            val root = findViewById<View>(R.id.auraRoot)
            val bmp = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val latch = java.util.concurrent.CountDownLatch(1)
                var copyOk = false
                android.view.PixelCopy.request(window, bmp,
                    object : android.view.PixelCopy.OnPixelCopyFinishedListener {
                        override fun onPixelCopyFinished(result: Int) {
                            copyOk = result == android.view.PixelCopy.SUCCESS
                            latch.countDown()
                        }
                    },
                    android.os.Handler(android.os.Looper.getMainLooper()))
                latch.await(2, java.util.concurrent.TimeUnit.SECONDS)
                if (!copyOk) root.draw(Canvas(bmp))
            } else {
                root.draw(Canvas(bmp))
            }
            val name = "aura_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())}.png"
            val values = android.content.ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/悠音流")
                }
            }
            val uri: Uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("MediaStore 插入失败")
            contentResolver.openOutputStream(uri)?.use { os ->
                bmp.compress(Bitmap.CompressFormat.PNG, 100, os)
            }
            bmp.recycle()
            Toast.makeText(this, "已保存到 Pictures/悠音流，可分享", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "截图失败：${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun hideSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.hide(WindowInsetsCompat.Type.systemBars())
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    override fun onResume() {
        super.onResume()
        canvasView.startRendering()
        videoView.onActivityResume()
    }

    override fun onPause() {
        // 离开即停渲染/频谱/视频（PRD：防 GPU 常驻耗电，关联 PERF-P5）
        canvasView.stopRendering()
        canvasView.detachSession()
        videoView.onActivityPause()
        super.onPause()
    }

    override fun onDestroy() {
        sessionPollJob?.cancel()
        videoView.releaseForDestroy()
        if (serviceBound) {
            try { unbindService(serviceConnection) } catch (_: Exception) {}
            serviceBound = false
        }
        super.onDestroy()
    }
}
