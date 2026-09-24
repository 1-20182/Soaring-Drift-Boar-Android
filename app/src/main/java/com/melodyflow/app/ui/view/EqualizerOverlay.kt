package com.melodyflow.app.ui.view

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ObjectAnimator
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Color
import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import android.media.audiofx.Virtualizer
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.ArrayAdapter
import android.widget.TextView
import android.widget.Toast
import android.widget.AdapterView
import androidx.core.content.ContextCompat
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.card.MaterialCardView
import com.google.android.material.slider.Slider
import com.google.android.material.switchmaterial.SwitchMaterial
import com.melodyflow.app.R
import com.melodyflow.app.ui.view.lga.LgaMotion

/**
 * ponytail: V19 均衡器悬浮 overlay — 替代 EqualizerActivity 的独立 Activity 跳转。
 *
 * 设计：挂在 android.R.id.content 上的 FrameLayout，从底部滑入 + 淡入。
 * scrim 80% 黑（比 CoverQueueOverlay 的 5% 更暗，因 EQ 需要专注操作）。
 * toolbar 返回键 → hide()。音频效果在 show() 时建、hide() 时释放。
 *
 * 天花板：复用 activity_equalizer.xml 布局（卡片实色背景保可读性）；
 * 升级路径：专用 overlay 布局 + 毛玻璃卡片（RenderEffect API31+）。
 */
class EqualizerOverlay(
    context: Context
) : FrameLayout(context) {

    private val density = resources.displayMetrics.density

    private lateinit var toolbar: MaterialToolbar
    private lateinit var spinnerPreset: Spinner
    private lateinit var switchEnable: SwitchMaterial
    private lateinit var layoutBands: LinearLayout
    private lateinit var sliderBass: Slider
    private lateinit var sliderVirtualizer: Slider
    private lateinit var tvBassValue: TextView
    private lateinit var tvVirtualizerValue: TextView
    private lateinit var tvBandRange: TextView
    private lateinit var cardEnable: MaterialCardView

    private var equalizer: Equalizer? = null
    private var bassBoost: BassBoost? = null
    private var virtualizer: Virtualizer? = null

    private val bandSliders = mutableListOf<Slider>()
    private val presets = mutableListOf<String>()
    private val presetNamesMap = mutableMapOf<String, String>()
    private var currentPreset = 0

    private lateinit var prefs: SharedPreferences
    private var audioSessionId = 0

    @Volatile private var isShowing = false
    private var currentEnterAnim: ObjectAnimator? = null
    private var currentExitAnim: ObjectAnimator? = null

    init {
        // 80% 黑 scrim — 比 CoverQueueOverlay 暗，因 EQ 需要专注操作
        setBackgroundColor((0xCC000000).toInt())
        isClickable = true

        LayoutInflater.from(context).inflate(R.layout.activity_equalizer, this, true)
        initViews()
    }

    private fun initViews() {
        toolbar = findViewById(R.id.toolbar)
        spinnerPreset = findViewById(R.id.spinnerPreset)
        switchEnable = findViewById(R.id.switchEnable)
        layoutBands = findViewById(R.id.layoutBands)
        sliderBass = findViewById(R.id.sliderBass)
        sliderVirtualizer = findViewById(R.id.sliderVirtualizer)
        tvBassValue = findViewById(R.id.tvBassValue)
        tvVirtualizerValue = findViewById(R.id.tvVirtualizerValue)
        tvBandRange = findViewById(R.id.tvBandRange)
        cardEnable = findViewById(R.id.cardEnable)

        toolbar.setNavigationOnClickListener { hide() }

        switchEnable.setOnCheckedChangeListener { _, isChecked ->
            setEqualizerEnabled(isChecked)
            prefs.edit().putBoolean("eq_enabled", isChecked).apply()
        }

        sliderBass.addOnChangeListener { _, value, fromUser ->
            if (fromUser) {
                setBassBoost(value.toInt())
                prefs.edit().putInt("eq_bass", value.toInt()).apply()
                tvBassValue.text = "${value.toInt() / 10}%"
            }
        }

        sliderVirtualizer.addOnChangeListener { _, value, fromUser ->
            if (fromUser) {
                setVirtualizer(value.toInt())
                prefs.edit().putInt("eq_virtualizer", value.toInt()).apply()
                tvVirtualizerValue.text = "${value.toInt() / 10}%"
            }
        }

        // 点击 scrim 空白区域关闭（toolbar 外的区域）
        setOnClickListener { if (isShowing) hide() }
        // 但点击内容区域不关闭
        toolbar.setOnClickListener { /* consume, don't close */ }
    }

    fun attach(parent: ViewGroup) {
        if (parent !== this.parent) {
            (this.parent as? ViewGroup)?.removeView(this)
            parent.addView(this, ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            ))
        }
        visibility = GONE
        alpha = 0f
        translationY = height.toFloat()
    }

    fun detach() {
        currentEnterAnim?.cancel()
        currentExitAnim?.cancel()
        releaseAudioEffects()
        (parent as? ViewGroup)?.removeView(this)
        isShowing = false
    }

    fun show(audioSessionId: Int) {
        this.audioSessionId = audioSessionId
        prefs = context.getSharedPreferences("MelodyFlow", Context.MODE_PRIVATE)

        // 每次显示重建音频效果（sessionId 可能变化）
        releaseAudioEffects()
        initAudioEffects()
        loadSettings()

        visibility = VISIBLE
        alpha = 0f
        translationY = (height.toFloat().coerceAtLeast(800f * density))

        currentEnterAnim?.cancel()
        currentExitAnim?.cancel()
        val enter = ObjectAnimator.ofFloat(this, "translationY", translationY, 0f).apply {
            duration = LgaMotion.DUR_SLOW
            interpolator = LgaMotion.decelerate(context)
        }
        val fade = ObjectAnimator.ofFloat(this, "alpha", 0f, 1f).apply {
            duration = LgaMotion.DUR_SLOW
            interpolator = LgaMotion.decelerate(context)
        }
        isShowing = true
        currentEnterAnim = enter
        enter.start()
        fade.start()
    }

    fun hide() {
        if (!isShowing) return
        currentEnterAnim?.cancel()
        currentExitAnim?.cancel()
        val exit = ObjectAnimator.ofFloat(this, "translationY", 0f, height.toFloat()).apply {
            duration = LgaMotion.DUR_MEDIUM
            interpolator = LgaMotion.accelerate(context)
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    visibility = GONE
                    isShowing = false
                    releaseAudioEffects()
                }
            })
        }
        val fade = ObjectAnimator.ofFloat(this, "alpha", 1f, 0f).apply {
            duration = LgaMotion.DUR_MEDIUM
            interpolator = LgaMotion.accelerate(context)
        }
        currentExitAnim = exit
        exit.start()
        fade.start()
    }

    fun isShowing(): Boolean = isShowing

    private fun initAudioEffects() {
        try {
            // V22: sessionId=0 无效，直接拒绝创建 Equalizer
            val sessionId = audioSessionId
            if (sessionId <= 0) {
                android.util.Log.w("EqualizerOverlay", "Invalid audioSessionId=$sessionId, skip EQ init")
                Toast.makeText(context, "播放器未就绪，无法打开均衡器", Toast.LENGTH_SHORT).show()
                return
            }
            equalizer = try {
                Equalizer(0, sessionId)
            } catch (e: Exception) {
                android.util.Log.w("EqualizerOverlay", "Failed to create Equalizer: ${e.message}")
                Toast.makeText(context, "无法初始化均衡器", Toast.LENGTH_SHORT).show()
                null
            }
            if (equalizer != null) {
                setupEqualizerBands()
            }
            try {
                bassBoost = BassBoost(0, sessionId)
                bassBoost?.enabled = false
            } catch (e: Exception) {
                android.util.Log.w("EqualizerOverlay", "BassBoost not supported: ${e.message}")
            }
            try {
                virtualizer = Virtualizer(0, sessionId)
                virtualizer?.enabled = false
            } catch (e: Exception) {
                android.util.Log.w("EqualizerOverlay", "Virtualizer not supported: ${e.message}")
            }
        } catch (e: Exception) {
            android.util.Log.e("EqualizerOverlay", "init audio effects failed", e)
            Toast.makeText(context, "均衡器功能暂不可用", Toast.LENGTH_SHORT).show()
        }
    }

    private fun releaseAudioEffects() {
        try { equalizer?.enabled = false; equalizer?.release() } catch (_: Exception) {}
        try { bassBoost?.enabled = false; bassBoost?.release() } catch (_: Exception) {}
        try { virtualizer?.enabled = false; virtualizer?.release() } catch (_: Exception) {}
        equalizer = null
        bassBoost = null
        virtualizer = null
    }

    private fun setupEqualizerBands() {
        equalizer?.let { eq ->
            try {
            val numBands = eq.numberOfBands
            val range = eq.bandLevelRange
            val minLevel = range[0]
            val maxLevel = range[1]

            val firstFreq = formatFrequency(eq.getCenterFreq(0.toShort()) / 1000)
            val lastFreq = formatFrequency(eq.getCenterFreq((numBands - 1).toShort()) / 1000)
            tvBandRange.text = "${firstFreq} ~ ${lastFreq}"

            val nameTranslation = mapOf(
                "Normal" to "标准", "Classical" to "古典", "Dance" to "舞曲",
                "Flat" to "平坦", "Folk" to "民谣", "Heavy Metal" to "重金属",
                "Hip Hop" to "嘻哈", "Jazz" to "爵士", "Pop" to "流行",
                "Rock" to "摇滚", "Bass Booster" to "低音增强",
                "Treble Booster" to "高音增强", "Vocal Booster" to "人声增强",
                "Acoustic" to "原声", "Country" to "乡村", "Latin" to "拉丁",
                "Party" to "派对", "Piano" to "钢琴", "R&B" to "节奏蓝调",
                "Ska" to "斯卡", "Soft Rock" to "轻摇滚", "Soul" to "灵魂",
                "Reggae" to "雷鬼", "Blues" to "布鲁斯", "Electronic" to "电子",
                "Default" to "默认", "Custom" to "自定义"
            )

            presets.clear()
            presetNamesMap.clear()
            presets.add("自定义")
            presetNamesMap["Custom"] = "自定义"

            for (i in 0 until eq.numberOfPresets) {
                val systemName = eq.getPresetName(i.toShort())
                val chineseName = nameTranslation[systemName] ?: systemName
                presets.add(chineseName)
                presetNamesMap[systemName] = chineseName
            }

            val adapter = ArrayAdapter(context, android.R.layout.simple_spinner_item, presets)
            adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            spinnerPreset.adapter = adapter

            spinnerPreset.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                    currentPreset = position
                    if (position == 0) {
                        prefs.edit().putInt("eq_preset", position).apply()
                        return
                    }
                    val systemPresetIndex = (position - 1).toShort()
                    try { eq.usePreset(systemPresetIndex) } catch (_: Exception) {} // V22: 防已释放 crash
                    animatePresetChange()
                    prefs.edit().putInt("eq_preset", position).apply()
                }
                override fun onNothingSelected(parent: AdapterView<*>?) {}
            }

            bandSliders.clear()
            layoutBands.removeAllViews()

            for (i in 0 until numBands) {
                val bandLayout = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
                    gravity = android.view.Gravity.CENTER
                }

                val slider = Slider(context).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
                    )
                    stepSize = 1f
                    valueFrom = minLevel.toFloat()
                    valueTo = maxLevel.toFloat()
                    value = eq.getBandLevel(i.toShort()).toFloat()
                    addOnChangeListener { _, value, fromUser ->
                        if (fromUser) {
                            try { eq.setBandLevel(i.toShort(), value.toInt().toShort()) } catch (_: Exception) {} // V22: 防已释放 crash
                            prefs.edit().putInt("eq_band_$i", value.toInt()).apply()
                            if (currentPreset != 0) {
                                spinnerPreset.setSelection(0)
                            }
                        }
                    }
                }
                slider.thumbRadius = context.resources.getDimensionPixelSize(R.dimen.corner_radius_small)
                slider.trackHeight = context.resources.getDimensionPixelSize(R.dimen.spacing_xs)

                val freqText = formatFrequency(eq.getCenterFreq(i.toShort()) / 1000)
                val label = TextView(context).apply {
                    text = freqText
                    setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
                    textSize = 10f
                    gravity = android.view.Gravity.CENTER
                }
                bandLayout.addView(label)
                bandLayout.addView(slider)
                layoutBands.addView(bandLayout)
                bandSliders.add(slider)
            }
            } catch (e: Exception) {
                // V22: Equalizer 可能已被释放或设备不支持
                android.util.Log.e("EqualizerOverlay", "setupEqualizerBands failed", e)
                Toast.makeText(context, "均衡器初始化失败", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun formatFrequency(freq: Int): String =
        if (freq >= 1000) "${freq / 1000}K" else "$freq"

    private fun animatePresetChange() {
        equalizer?.let { eq ->
            try {
            for (i in bandSliders.indices) {
                val targetValue = eq.getBandLevel(i.toShort()).toFloat()
                val currentValue = bandSliders[i].value
                if (currentValue != targetValue) {
                    animateSliderValue(bandSliders[i], currentValue, targetValue, LgaMotion.DUR_MEDIUM)
                }
            }
            } catch (_: Exception) {} // V22: 防已释放 crash
        }
    }

    private fun animateSliderValue(slider: Slider, start: Float, end: Float, duration: Long) {
        ObjectAnimator.ofFloat(slider, "value", start, end).apply {
            this.duration = duration
            interpolator = LgaMotion.decelerate(context)
            start()
        }
    }

    private fun setEqualizerEnabled(enabled: Boolean) {
        try { equalizer?.enabled = enabled } catch (_: Exception) {} // V22: 防已释放 crash
        try { bassBoost?.enabled = enabled } catch (_: Exception) {}
        try { virtualizer?.enabled = enabled } catch (_: Exception) {}
        sliderBass.isEnabled = enabled
        sliderVirtualizer.isEnabled = enabled
        bandSliders.forEach { it.isEnabled = enabled }
        spinnerPreset.isEnabled = enabled
        val alpha = if (enabled) 1f else 0.5f
        cardEnable.animate().alpha(alpha).setDuration(LgaMotion.DUR_MEDIUM)
            .setInterpolator(LgaMotion.decelerate(context)).start()
    }

    private fun setBassBoost(strength: Int) {
        try { bassBoost?.setStrength(strength.toShort()) } catch (e: Exception) { android.util.Log.e("EqualizerOverlay", "set bass boost failed", e) }
    }

    private fun setVirtualizer(strength: Int) {
        try { virtualizer?.setStrength(strength.toShort()) } catch (e: Exception) { android.util.Log.e("EqualizerOverlay", "set virtualizer failed", e) }
    }

    private fun loadSettings() {
        try {
        val enabled = prefs.getBoolean("eq_enabled", false)
        switchEnable.isChecked = enabled
        setEqualizerEnabled(enabled)

        val preset = prefs.getInt("eq_preset", 0)
        if (preset in presets.indices) {
            spinnerPreset.setSelection(preset)
        }

        // ponytail: clamp 到 stepSize(100) 倍数，防止旧版存了非整百值导致 Slider 崩溃
        val bass = (prefs.getInt("eq_bass", 0) / 100 * 100).coerceIn(0, 1000)
        // V22: 安全设置 slider value — 先检查 range
        if (bass.toFloat() in sliderBass.valueFrom..sliderBass.valueTo) {
            sliderBass.value = bass.toFloat()
        }
        tvBassValue.text = "${bass / 10}%"

        val virtualizerStrength = (prefs.getInt("eq_virtualizer", 0) / 100 * 100).coerceIn(0, 1000)
        if (virtualizerStrength.toFloat() in sliderVirtualizer.valueFrom..sliderVirtualizer.valueTo) {
            sliderVirtualizer.value = virtualizerStrength.toFloat()
        }
        tvVirtualizerValue.text = "${virtualizerStrength / 10}%"
        } catch (e: Exception) {
            // V22: 防止 Slider range 不匹配 crash
            android.util.Log.w("EqualizerOverlay", "loadSettings failed: ${e.message}")
        }
    }

    // B 动效重建：本地 ENTER_DURATION(350) / EXIT_DURATION(250) / ANIM_DURATION(300) 已删除 ——
    // 统一取 LgaMotion.DUR_SLOW（进入）/ DUR_MEDIUM（退出、滑杆回填），
    // 与 CoverQueueOverlay / 沉浸式浮层同一套面板时长档位，曲线全部来自 res/interpolator/lga_ease_*。
}
