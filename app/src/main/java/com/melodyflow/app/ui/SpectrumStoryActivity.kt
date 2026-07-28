package com.melodyflow.app.ui

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.IBinder
import android.view.View
import android.widget.SeekBar
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.bumptech.glide.Glide
import com.bumptech.glide.request.target.SimpleTarget
import com.bumptech.glide.request.transition.Transition
import com.melodyflow.app.R
import com.melodyflow.app.databinding.ActivitySpectrumStoryBinding
import com.melodyflow.app.model.Song
import com.melodyflow.app.service.MusicService
import com.melodyflow.app.util.CoverPaletteExtractor
import com.melodyflow.app.util.SpectrumRecorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * ponytail: 频谱录制全屏暗色页。绑定 MusicService 取当前歌封面/歌名，RadialSpectrumView 作
 * 视觉主体与录制源。状态机 IDLE → RECORDING → COMPLETED → IDLE（可重新录制）。
 * SpectrumRecorder 以 RadialSpectrumView 为源录制 3-15s H.264 无音频视频，MediaStore 保存相册。
 *
 * 天花板：PixelCopy 15fps 录制（recorder 内部），Activity 侧 REC 计时 50ms 步进 UI 仅展示用。
 */
class SpectrumStoryActivity : AppCompatActivity() {

    companion object {
        private const val STATE_IDLE = 0
        private const val STATE_RECORDING = 1
        private const val STATE_COMPLETED = 2
        private const val REC_BLINK_MS = 600L
        private const val REC_TIMER_STEP_MS = 50L
        private const val SONG_PROG_STEP_MS = 200L

        private fun fmtTime(ms: Long): String {
            val s = (ms / 1000).coerceAtLeast(0)
            return "%02d:%02d".format(s / 60, s % 60)
        }
    }

    private lateinit var binding: ActivitySpectrumStoryBinding
    private var musicService: MusicService? = null
    private var serviceBound = false
    private var state = STATE_IDLE
    private var durationSec = 10
    private var recorder: SpectrumRecorder? = null
    private var recordedUri: Uri? = null
    private var recJob: Job? = null
    private var songJob: Job? = null
    private var blinkAnim: android.animation.ObjectAnimator? = null
    private var pulseAnim: android.animation.ObjectAnimator? = null
    private var ringAnim: android.animation.ObjectAnimator? = null
    private val dens by lazy { resources.displayMetrics.density }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            musicService = (binder as? MusicService.LocalBinder)?.getService()
            serviceBound = true
            onServiceReady()
        }
        override fun onServiceDisconnected(name: ComponentName?) {
            musicService = null
            serviceBound = false
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySpectrumStoryBinding.inflate(layoutInflater)
        setContentView(binding.root)
        window.statusBarColor = Color.TRANSPARENT

        binding.btnBack.setOnClickListener { finish() }
        binding.btnHelp.setOnClickListener {
            Toast.makeText(this, "录制频谱动画为视频，可分享或保存相册", Toast.LENGTH_SHORT).show()
        }
        setupViews()
        // 录制钮外圈渐变弧环旋转 + IDLE 态脉冲（常驻动画，view visibility 控制显隐）
        ringAnim = android.animation.ObjectAnimator.ofFloat(binding.recRing, "rotation", 0f, 360f).apply {
            duration = 3200
            repeatMode = android.animation.ObjectAnimator.RESTART
            repeatCount = android.animation.ObjectAnimator.INFINITE
            start()
        }
        pulseAnim = android.animation.ObjectAnimator.ofPropertyValuesHolder(
            binding.recPulse,
            android.animation.PropertyValuesHolder.ofFloat("scaleX", 1f, 1.55f),
            android.animation.PropertyValuesHolder.ofFloat("scaleY", 1f, 1.55f),
            android.animation.PropertyValuesHolder.ofFloat("alpha", 0.9f, 0f)
        ).apply {
            duration = 1600
            repeatMode = android.animation.ObjectAnimator.RESTART
            repeatCount = android.animation.ObjectAnimator.INFINITE
            start()
        }
        bindService(Intent(this, MusicService::class.java), serviceConnection, Context.BIND_AUTO_CREATE)
    }

    private fun setupViews() {
        binding.durationSlider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                durationSec = progress + 3
                binding.durationLabel.text = "${durationSec}s"
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })
        binding.durationSlider.progress = durationSec - 3
        binding.durationLabel.text = "${durationSec}s"
        binding.progFill.pivotX = 0f
        binding.progFill.scaleX = 0f
        binding.btnRecord.setOnClickListener {
            when (state) {
                STATE_IDLE, STATE_COMPLETED -> startRecording()
                STATE_RECORDING -> recorder?.stop()
            }
        }
        // ponytail: recPulse 红色描边环（设计 .mf-rec-pulse border:2px solid #FF3B47）
        binding.recPulse.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setStroke((2 * dens).toInt(), 0xFFFF3B30.toInt())
        }
        val capsules = listOf(
            binding.shareWechat to "分享到微信",
            binding.shareMoments to "分享到朋友圈",
            binding.shareQq to "分享到QQ",
            binding.shareWeibo to "分享到微博"
        )
        capsules.forEach { (v, label) -> v.setOnClickListener { shareVideo(label) } }
        binding.shareSave.setOnClickListener {
            if (recordedUri != null) Toast.makeText(this, "已保存到相册", Toast.LENGTH_SHORT).show()
        }
    }

    private fun onServiceReady() {
        // ponytail: onServiceConnected 异步回调时 Activity 可能已销毁
        if (isFinishing || isDestroyed) return
        val svc = musicService ?: return
        val song = svc.getCurrentSong()
        if (song != null) {
            binding.textSongName.text = song.name
            binding.textSongArtist.text = song.artist
            loadCover(song)
        }
        songJob?.cancel()
        songJob = lifecycleScope.launch {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (isActive) {
                    val pos = svc.getCurrentPosition().toLong().coerceAtLeast(0)
                    val total = svc.getDuration().toLong().coerceAtLeast(1)
                    binding.progTime.text = "${fmtTime(pos)} / ${fmtTime(total)}"
                    binding.progFill.scaleX = (pos.toFloat() / total).coerceIn(0f, 1f)
                    delay(SONG_PROG_STEP_MS)
                }
            }
        }
    }

    private fun loadCover(song: Song) {
        // ponytail: 防止 Activity 销毁后 Glide.with(this) 抛 IllegalArgumentException
        if (isFinishing || isDestroyed) return
        val url = song.getCoverUrl()
        if (url.isBlank()) {
            binding.radialSpectrum.setCoverBitmap(null)
            return
        }
        Glide.with(applicationContext).asBitmap().load(url).into(object : SimpleTarget<Bitmap>() {
            override fun onResourceReady(resource: Bitmap, transition: Transition<in Bitmap>?) {
                if (isFinishing || isDestroyed) return
                binding.radialSpectrum.setCoverBitmap(resource)
                lifecycleScope.launch {
                    val (primary, secondary) = withContext(Dispatchers.IO) {
                        CoverPaletteExtractor.extract(resource)
                    }
                    binding.radialSpectrum.setPaletteColors(primary, secondary)
                    binding.textSongName.setTextColor(primary)
                }
            }
        })
    }

    private fun startRecording() {
        state = STATE_RECORDING
        recordedUri = null
        setSharesEnabled(false)
        binding.recBadge.visibility = View.VISIBLE
        binding.recHint.text = "录制中 · 再次轻触结束"
        // 录制钮 → 停止态（accent 方块）
        setDotShape(square = true, color = ContextCompat.getColor(this, R.color.mf_accent), dp = 22)
        binding.recPulse.visibility = View.GONE
        blinkAnim?.cancel()
        blinkAnim = android.animation.ObjectAnimator.ofFloat(binding.recDot, "alpha", 1f, 0.3f).apply {
            duration = REC_BLINK_MS
            repeatMode = android.animation.ObjectAnimator.REVERSE
            repeatCount = android.animation.ObjectAnimator.INFINITE
            start()
        }
        recJob?.cancel()
        recJob = lifecycleScope.launch {
            val startMs = System.currentTimeMillis()
            val totalMs = durationSec * 1000L
            while (isActive && state == STATE_RECORDING) {
                val elapsed = (System.currentTimeMillis() - startMs).coerceAtMost(totalMs)
                binding.recTime.text = fmtTime(elapsed)
                if (elapsed >= totalMs) break
                delay(REC_TIMER_STEP_MS)
            }
        }
        val songName = binding.textSongName.text?.toString().orEmpty()
        val cacheDir = File(cacheDir, "spectrum_recordings").apply { mkdirs() }
        recorder?.cancel()
        recorder = SpectrumRecorder(binding.radialSpectrum, cacheDir)
        recorder?.start(durationSec, songName) { uri -> runOnUiThread { onRecordComplete(uri) } }
    }

    private fun onRecordComplete(uri: Uri?) {
        if (state != STATE_RECORDING) return
        recJob?.cancel()
        blinkAnim?.cancel()
        binding.recDot.alpha = 1f
        binding.recBadge.visibility = View.GONE
        // 录制钮 → 回到 IDLE 态（红点 + 脉冲）
        setDotShape(square = false, color = 0xFFFF3B30.toInt(), dp = 26)
        binding.recPulse.visibility = View.VISIBLE
        if (uri != null) {
            state = STATE_COMPLETED
            binding.recHint.text = "录制完成 · 可分享或重新录制"
            setSharesEnabled(true)
            Toast.makeText(this, "已保存到相册", Toast.LENGTH_SHORT).show()
        } else {
            state = STATE_IDLE
            binding.recHint.text = "录制失败 · 重新轻触录制"
            Toast.makeText(this, "录制失败，请重试", Toast.LENGTH_SHORT).show()
        }
    }

    private fun setDotShape(square: Boolean, color: Int, dp: Int) {
        val dot = binding.recDotCenter
        val lp = dot.layoutParams
        lp.width = (dp * dens).toInt()
        lp.height = (dp * dens).toInt()
        dot.layoutParams = lp
        val gd = GradientDrawable().apply {
            shape = if (square) GradientDrawable.RECTANGLE else GradientDrawable.OVAL
            if (square) cornerRadius = (6 * dens).toFloat()
            setColor(color)
        }
        dot.background = gd
    }

    private fun setSharesEnabled(enabled: Boolean) {
        listOf(binding.shareWechat, binding.shareMoments, binding.shareQq,
            binding.shareWeibo, binding.shareSave).forEach {
            it.isEnabled = enabled
            it.alpha = if (enabled) 1f else 0.4f
        }
    }

    private fun shareVideo(label: String) {
        val uri = recordedUri ?: return
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "video/mp4"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(shareIntent, label))
    }

    override fun onResume() {
        super.onResume()
        (application as? com.melodyflow.app.MelodyFlowApp)?.onActivityResumed(this)
    }

    override fun onPause() {
        super.onPause()
        (application as? com.melodyflow.app.MelodyFlowApp)?.onActivityPaused(this)
    }

    override fun onDestroy() {
        super.onDestroy()
        recJob?.cancel()
        songJob?.cancel()
        blinkAnim?.cancel()
        pulseAnim?.cancel()
        ringAnim?.cancel()
        recorder?.cancel()
        recorder = null
        if (serviceBound) {
            unbindService(serviceConnection)
            serviceBound = false
        }
    }
}
