package com.melodyflow.app.ui

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import android.os.IBinder
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.bumptech.glide.Glide
import com.bumptech.glide.request.target.SimpleTarget
import com.bumptech.glide.request.transition.Transition
import com.melodyflow.app.R
import com.melodyflow.app.databinding.ActivitySleepTimerBinding
import com.melodyflow.app.model.Song
import com.melodyflow.app.service.MusicService
import com.melodyflow.app.util.CoverPaletteExtractor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * ponytail: 睡眠定时全屏浅色页。绑定 MusicService 取当前歌，预设/自定义时长 + 渐弱曲线 +
 * 开关组。状态机 IDLE → RUNNING → FADING（最后 30s）→ STOPPED。倒计时 1s tick 读
 * MusicService.getSleepTimerEndTime。渐弱由 MusicService.VolumeFader 执行（Phase 4 注入
 * AudioManager 激活真实音量捕获）。
 *
 * 天花板: localNightMode=NO 固定浅色（设计稿为浅色页），系统切暗色不重建（configChanges 无 uiMode，
 *   重建后仍 localNightMode=NO）。「播完当前列表再关闭」开关已真实接线：MusicService 在定时到点时
 *   读到 sleep_timer_finish_playlist=true 会把模式转成 AFTER_SONGS，等这一轮列表播完再停。
 */
class SleepTimerActivity : AppCompatActivity() {

    companion object {
        private const val STATE_IDLE = 0
        private const val STATE_RUNNING = 1
        private const val STATE_FADING = 2
        private const val PRESET_END_OF_SONG = -1
        private const val PRESET_CUSTOM = -2
        private const val FADE_SECONDS = 30

        private fun fmtCountdown(sec: Int): String {
            val s = sec.coerceAtLeast(0)
            return "%02d:%02d".format(s / 60, s % 60)
        }
    }

    @Suppress("LongParameterList")
    private class PresetHolder(
        val key: Int,
        val card: View,
        val num: TextView,
        val unit: TextView,
        val tag: TextView,
        val icon: ImageView,
        val label: TextView
    )

    private lateinit var binding: ActivitySleepTimerBinding
    private var musicService: MusicService? = null
    private var serviceBound = false
    private var state = STATE_IDLE
    private var selectedPreset = 30
    private var countdownJob: Job? = null
    private var songFlowJob: Job? = null
    private val presets = mutableListOf<PresetHolder>()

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
        // ponytail: 全局已是浅色模式，无需单独设置
        super.onCreate(savedInstanceState)
        binding = ActivitySleepTimerBinding.inflate(layoutInflater)
        setContentView(binding.root)
        window.statusBarColor = Color.TRANSPARENT
        setupViews()
        bindService(
            Intent(this, MusicService::class.java),
            serviceConnection,
            Context.BIND_AUTO_CREATE
        )
    }

    @Suppress("LongMethod")
    private fun setupViews() {
        binding.btnBack.setOnClickListener { finish() }
        binding.btnHelp.setOnClickListener {
            Toast.makeText(this, "设置定时后音乐将在指定时间关闭，最后 30 秒平滑渐弱", Toast.LENGTH_LONG).show()
        }

        // 预设初始化（6 项 include，findViewById 访问子 view）
        val presetDefs = listOf(
            Triple(R.id.preset15, 15, false),
            Triple(R.id.preset30, 30, false),
            Triple(R.id.preset45, 45, false),
            Triple(R.id.preset60, 60, false),
            Triple(R.id.preset90, 90, false),
            Triple(R.id.presetEndOfSong, PRESET_END_OF_SONG, true)
        )
        presetDefs.forEach { (rootId, key, isSpecial) ->
            val root = binding.root.findViewById<View>(rootId)
            val h = PresetHolder(
                key = key,
                card = root.findViewById(R.id.presetCard),
                num = root.findViewById(R.id.presetNum),
                unit = root.findViewById(R.id.presetUnit),
                tag = root.findViewById(R.id.presetTag),
                icon = root.findViewById(R.id.presetIcon),
                label = root.findViewById(R.id.presetLabel)
            )
            if (isSpecial) {
                h.num.visibility = View.GONE
                h.unit.visibility = View.GONE
                h.icon.visibility = View.VISIBLE
                h.label.visibility = View.VISIBLE
            } else {
                h.num.text = key.toString()
            }
            h.card.setOnClickListener { selectPreset(key) }
            presets.add(h)
        }
        binding.presetCustomRow.setOnClickListener { selectPreset(PRESET_CUSTOM) }

        // 自定义输入记忆 + 联动曲线/倒计时
        val prefs = getSharedPreferences("MelodyFlow", Context.MODE_PRIVATE)
        val lastCustom = prefs.getInt("sleep_timer_custom_minutes", 30)
        binding.customMinutesInput.setText(lastCustom.toString())
        binding.customMinutesInput.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) {
                val m = s?.toString()?.toIntOrNull() ?: 30
                prefs.edit().putInt("sleep_timer_custom_minutes", m.coerceIn(1, 999)).apply()
                if (selectedPreset == PRESET_CUSTOM && state == STATE_IDLE) {
                    binding.textCountdown.text = fmtCountdown(m * 60)
                    binding.fadeCurveView.setTotalSeconds(m * 60)
                    binding.fadeCurveView.setRemainingSeconds(m * 60)
                }
            }
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        })

        // 开关持久化（两个 key 都由 MusicService 在运行时读取，非「只写不读」的假开关）
        binding.switchFade.isChecked = prefs.getBoolean("sleep_timer_fade_enabled", true)
        binding.switchFade.setOnCheckedChangeListener { _, checked ->
            prefs.edit().putBoolean("sleep_timer_fade_enabled", checked).apply()
        }
        binding.switchPlaylist.isChecked = prefs.getBoolean("sleep_timer_finish_playlist", false)
        binding.switchPlaylist.setOnCheckedChangeListener { _, checked ->
            prefs.edit().putBoolean("sleep_timer_finish_playlist", checked).apply()
        }
        // Switch track 着色: on=accent, off=surface_container_highest
        val accent = ContextCompat.getColor(this, R.color.mf_accent)
        val trackOff = ContextCompat.getColor(this, R.color.mf_surface_container_highest)
        val trackTint = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(accent, trackOff)
        )
        binding.switchFade.trackTintList = trackTint
        binding.switchPlaylist.trackTintList = trackTint

        binding.btnStartTimer.setOnClickListener { onStartTimerClick() }

        // 恢复选中预设
        val saved = prefs.getInt("sleep_timer_preset", 30)
        val validKeys = presetDefs.map { it.second } + PRESET_CUSTOM
        selectedPreset = if (saved in validKeys) saved else 30
        selectPreset(selectedPreset)

        // ponytail: 渐弱曲线拖动回调 — 持久化渐弱时长到 sleep_timer_fade_duration_sec
        val savedFadeDuration = prefs.getInt("sleep_timer_fade_duration_sec", 30)
        binding.fadeCurveView.setFadeSeconds(savedFadeDuration)
        binding.fadeCurveView.onFadeDurationChanged = { sec ->
            prefs.edit().putInt("sleep_timer_fade_duration_sec", sec).apply()
        }
    }

    private fun onServiceReady() {
        // ponytail: onServiceConnected 异步回调时 Activity 可能已销毁，跳过防止 Glide 崩溃
        if (isFinishing || isDestroyed) return
        val svc = musicService ?: return
        val song = svc.getCurrentSong()
        if (song != null) {
            binding.textSongName.text = song.name
            binding.textSongArtist.text = song.artist
            loadCover(song)
        }
        startCountdown()
        // 观察切歌
        songFlowJob?.cancel()
        songFlowJob = lifecycleScope.launch {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                svc.currentSongFlow.collect { s ->
                    binding.textSongName.text = s?.name ?: "未在播放"
                    binding.textSongArtist.text = s?.artist ?: ""
                    if (s != null) loadCover(s)
                }
            }
        }
    }

    private fun loadCover(song: Song) {
        // ponytail: 防止 Activity 销毁后 Glide.with(this) 抛 IllegalArgumentException
        if (isFinishing || isDestroyed) return
        val url = song.getCoverUrl()
        if (url.isBlank()) {
            binding.ivCover.setImageResource(R.drawable.ic_music_note)
            return
        }
        Glide.with(applicationContext).load(url).circleCrop()
            .placeholder(R.drawable.ic_music_note).into(binding.ivCover)
        // ponytail: 第二次请求走 Glide 缓存，仅用于提取封面主色驱动歌名着色
        Glide.with(applicationContext).asBitmap().load(url).into(object : SimpleTarget<Bitmap>() {
            override fun onResourceReady(resource: Bitmap, transition: Transition<in Bitmap>?) {
                if (isFinishing || isDestroyed) return
                lifecycleScope.launch {
                    val (primary, _) = withContext(Dispatchers.IO) {
                        CoverPaletteExtractor.extract(resource)
                    }
                    binding.textSongName.setTextColor(primary)
                }
            }
        })
    }

    private fun startCountdown() {
        countdownJob?.cancel()
        countdownJob = lifecycleScope.launch {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (isActive) {
                    updateUi()
                    delay(1000)
                }
            }
        }
    }

    private fun updateUi() {
        val svc = musicService
        val active = svc?.isSleepTimerActive() == true
        binding.playingBadge.visibility =
            if (svc?.isPlaying() == true) View.VISIBLE else View.GONE
        if (active && svc != null) {
            when (svc.getSleepTimerMode()) {
                MusicService.SleepTimerMode.FIXED_TIME -> {
                    val remainingSec = ((svc.getSleepTimerEndTime() - System.currentTimeMillis()) / 1000)
                        .toInt().coerceAtLeast(0)
                    state = if (remainingSec <= FADE_SECONDS) STATE_FADING else STATE_RUNNING
                    binding.textCountdown.text = fmtCountdown(remainingSec)
                    binding.fadeCurveView.setRemainingSeconds(remainingSec)
                }
                MusicService.SleepTimerMode.END_OF_SONG -> {
                    state = STATE_RUNNING
                    binding.textCountdown.text = "本曲"
                }
                // AFTER_SONGS：到点后已转为「等列表播完」——显示「列表」而非误报「本曲」
                MusicService.SleepTimerMode.AFTER_SONGS -> {
                    state = STATE_RUNNING
                    binding.textCountdown.text = "列表"
                }
                else -> state = STATE_RUNNING
            }
            binding.textStartTimer.text = "取消定时"
        } else {
            state = STATE_IDLE
            binding.textStartTimer.text = "开始定时"
            val totalMin = when (selectedPreset) {
                PRESET_CUSTOM ->
                    binding.customMinutesInput.text.toString().toIntOrNull()?.coerceIn(1, 999) ?: 30
                PRESET_END_OF_SONG -> 30
                else -> selectedPreset
            }
            binding.textCountdown.text = fmtCountdown(totalMin * 60)
            binding.fadeCurveView.setRemainingSeconds(totalMin * 60)
        }
    }

    private fun selectPreset(key: Int) {
        selectedPreset = key
        getSharedPreferences("MelodyFlow", Context.MODE_PRIVATE)
            .edit().putInt("sleep_timer_preset", key).apply()
        val accent = ContextCompat.getColor(this, R.color.mf_accent)
        val primary = ContextCompat.getColor(this, R.color.mf_text_primary)
        val tertiary = ContextCompat.getColor(this, R.color.mf_text_tertiary)
        val secondary = ContextCompat.getColor(this, R.color.mf_text_secondary)
        presets.forEach { h ->
            val sel = h.key == key
            h.card.backgroundTintList = ColorStateList.valueOf(if (sel) accent else Color.TRANSPARENT)
            h.tag.visibility = if (sel) View.VISIBLE else View.GONE
            h.num.setTextColor(if (sel) Color.WHITE else primary)
            h.unit.setTextColor(if (sel) Color.WHITE else tertiary)
            h.label.setTextColor(if (sel) Color.WHITE else primary)
            h.icon.imageTintList = ColorStateList.valueOf(if (sel) Color.WHITE else secondary)
        }
        // 自定义行选中态
        val customSel = key == PRESET_CUSTOM
        val customColor = if (customSel) accent else Color.TRANSPARENT
        binding.presetCustomRow.backgroundTintList = ColorStateList.valueOf(customColor)
        // IDLE 态联动曲线 total + 倒计时默认值
        if (state == STATE_IDLE) {
            val totalMin = when (key) {
                PRESET_CUSTOM ->
                    binding.customMinutesInput.text.toString().toIntOrNull()?.coerceIn(1, 999) ?: 30
                PRESET_END_OF_SONG -> 30
                else -> key
            }
            binding.fadeCurveView.setTotalSeconds(totalMin * 60)
            binding.fadeCurveView.setRemainingSeconds(totalMin * 60)
            binding.textCountdown.text = fmtCountdown(totalMin * 60)
        }
    }

    private fun onStartTimerClick() {
        val svc = musicService
        if (svc != null && svc.isSleepTimerActive()) {
            svc.cancelSleepTimer()
            Toast.makeText(this, "已取消定时", Toast.LENGTH_SHORT).show()
            updateUi()
            return
        }
        val minutes = when (selectedPreset) {
            PRESET_END_OF_SONG -> { svc?.setSleepTimerEndOfSong(); null }
            PRESET_CUSTOM -> binding.customMinutesInput.text.toString().toIntOrNull()?.coerceIn(1, 999)
            else -> selectedPreset
        }
        if (selectedPreset != PRESET_END_OF_SONG) {
            if (minutes == null || minutes <= 0) {
                Toast.makeText(this, "请输入有效分钟数", Toast.LENGTH_SHORT).show()
                return
            }
            svc?.setSleepTimer(minutes)
        }
        // 持久化渐弱开关与「播完当前列表」开关（MusicService 读同一批 key）
        getSharedPreferences("MelodyFlow", Context.MODE_PRIVATE)
            .edit()
            .putBoolean("sleep_timer_fade_enabled", binding.switchFade.isChecked)
            .putBoolean("sleep_timer_finish_playlist", binding.switchPlaylist.isChecked)
            .apply()
        Toast.makeText(this, "已设置定时", Toast.LENGTH_SHORT).show()
        updateUi()
    }

    override fun onResume() {
        super.onResume()
        (application as? com.melodyflow.app.MelodyFlowApp)?.onActivityResumed(this)
        com.melodyflow.app.util.BackgroundManager.applyIfPending(this)
    }

    override fun onPause() {
        super.onPause()
        (application as? com.melodyflow.app.MelodyFlowApp)?.onActivityPaused(this)
    }

    override fun onDestroy() {
        super.onDestroy()
        countdownJob?.cancel()
        songFlowJob?.cancel()
        if (serviceBound) {
            unbindService(serviceConnection)
            serviceBound = false
        }
    }
}
