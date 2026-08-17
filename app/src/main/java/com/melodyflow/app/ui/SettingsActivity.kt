package com.melodyflow.app.ui

import android.app.AlertDialog
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.slider.Slider
import com.google.android.material.switchmaterial.SwitchMaterial
import com.melodyflow.app.BuildConfig
import com.melodyflow.app.R
import com.melodyflow.app.data.BackupManager
import com.melodyflow.app.data.CacheManager
import com.melodyflow.app.data.LocalScanService
import com.melodyflow.app.util.FavoriteSyncManager
import com.melodyflow.app.util.FavoriteSyncWorker
import com.melodyflow.app.util.ProxyLine
import com.melodyflow.app.util.UpdateChecker
import com.melodyflow.app.viewmodel.SettingsViewModel
import com.melodyflow.app.ui.onboarding.OnboardingManager
import com.melodyflow.app.ui.onboarding.OnboardingOverlay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

class SettingsActivity : AppCompatActivity() {

    private lateinit var tvCacheSize: TextView
    private lateinit var tvMusicCacheSize: TextView
    private lateinit var tvTotalCacheSize: TextView
    private lateinit var sliderCacheLimit: Slider
    private lateinit var tvCacheLimitValue: TextView
    private lateinit var btnClearAllCache: MaterialButton
    private lateinit var btnClearCache: MaterialButton
    private lateinit var btnClearMusicCache: MaterialButton
    private lateinit var btnImportBackup: MaterialButton
    private lateinit var switchAutoBackup: SwitchMaterial
    private lateinit var layoutCustomScanDirs: LinearLayout
    private lateinit var tvNoCustomDirs: TextView
    private lateinit var tvDefaultScanDirs: TextView
    private lateinit var btnAddScanDir: MaterialButton
    private lateinit var ivBackgroundPreview: ImageView
    private lateinit var btnSelectBackground: MaterialButton
    private lateinit var btnConfirmBackground: MaterialButton
    private lateinit var btnResetBackground: MaterialButton
    private lateinit var gradientPresetGroup: RadioGroup
    private lateinit var switchSyncNetease: SwitchMaterial
    private lateinit var switchSyncQq: SwitchMaterial
    private lateinit var btnManualSync: MaterialButton
    private lateinit var tvLastSyncTime: TextView
    private lateinit var switchAutoSync: SwitchMaterial
    private lateinit var layoutAutoSyncFreq: LinearLayout
    private lateinit var toggleSyncFreq: com.google.android.material.button.MaterialButtonToggleGroup
    private lateinit var etSyncPlaylistName: com.google.android.material.textfield.TextInputEditText
    private lateinit var rgStartupPage: RadioGroup
    private lateinit var rbStartupHome: RadioButton
    private lateinit var rbStartupAI: RadioButton

    // Proxy line radio buttons (id -> RadioButton), managed by setupProxyConfig
    private val radioButtons = mutableMapOf<String, RadioButton>()
    private val dp8 by lazy { (8 * resources.displayMetrics.density).toInt() }
    private val dp32 by lazy { (32 * resources.displayMetrics.density).toInt() }
    private val dp72 by lazy { (72 * resources.displayMetrics.density).toInt() }

    private val bgFile: File get() = File(filesDir, "custom_background.jpg")
    private val cacheManager: CacheManager by lazy { CacheManager.getInstance(this) }
    private val backupManager: BackupManager by lazy { BackupManager.getInstance(this) }
    private val localScanService: LocalScanService by lazy { LocalScanService.getInstance(this) }
    private val repository by lazy { com.melodyflow.app.data.MusicRepository.getInstance(this) }

    private lateinit var viewModel: SettingsViewModel

    private val gradientPresets = listOf(
        intArrayOf(0xFF667EEA.toInt(), 0xFF764BA2.toInt()),    // Purple gradient
        intArrayOf(0xFFF093FB.toInt(), 0xFFF5576C.toInt()),    // Pink gradient
        intArrayOf(0xFF4FACFE.toInt(), 0xFF00F2FE.toInt()),    // Blue gradient
        intArrayOf(0xFF43E97B.toInt(), 0xFF38F9D7.toInt()),    // Green gradient
        intArrayOf(0xFFFF9A9E.toInt(), 0xFFFECFEF.toInt()),    // Peach gradient
        intArrayOf(0xFFFA709A.toInt(), 0xFFFEE140.toInt())     // Orange gradient
    )

    /** 预览中的渐变色（未确认），null = 无待确认的渐变预览 */
    private var pendingGradient: IntArray? = null

    private val pickImageLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        uri?.let { saveBackground(it) }
    }

    private val pickBackupLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        uri?.let { importBackupFromUri(it) }
    }

    private val pickDirLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? ->
        uri?.let { addScanDirectory(it) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        com.melodyflow.app.util.BackgroundManager.applyToActivity(this)

        viewModel = ViewModelProvider(this).get(SettingsViewModel::class.java)

        val toolbar: MaterialToolbar = findViewById(R.id.toolbar)
        toolbar.setNavigationOnClickListener { finish() }

        // --- Cache Management ---
        tvCacheSize = findViewById(R.id.tvCacheSize)
        tvMusicCacheSize = findViewById(R.id.tvMusicCacheSize)
        tvTotalCacheSize = findViewById(R.id.tvTotalCacheSize)
        sliderCacheLimit = findViewById(R.id.sliderCacheLimit)
        tvCacheLimitValue = findViewById(R.id.tvCacheLimitValue)
        btnClearAllCache = findViewById(R.id.btnClearAllCache)
        btnClearCache = findViewById(R.id.btnClearCache)
        btnClearMusicCache = findViewById(R.id.btnClearMusicCache)

        // --- Auto Backup ---
        btnImportBackup = findViewById(R.id.btnImportBackup)
        switchAutoBackup = findViewById(R.id.switchAutoBackup)

        // --- Scan Directory Management ---
        layoutCustomScanDirs = findViewById(R.id.layoutCustomScanDirs)
        tvNoCustomDirs = findViewById(R.id.tvNoCustomDirs)
        tvDefaultScanDirs = findViewById(R.id.tvDefaultScanDirs)
        btnAddScanDir = findViewById(R.id.btnAddScanDir)

        // --- Background ---
        ivBackgroundPreview = findViewById(R.id.ivBackgroundPreview)
        btnSelectBackground = findViewById(R.id.btnSelectBackground)
        btnConfirmBackground = findViewById(R.id.btnConfirmBackground)
        btnResetBackground = findViewById(R.id.btnResetBackground)
        gradientPresetGroup = findViewById(R.id.gradientPresetGroup)

        // --- Sync ---
        switchSyncNetease = findViewById(R.id.switchSyncNetease)
        switchSyncQq = findViewById(R.id.switchSyncQq)
        btnManualSync = findViewById(R.id.btnManualSync)
        tvLastSyncTime = findViewById(R.id.tvLastSyncTime)
        switchAutoSync = findViewById(R.id.switchAutoSync)
        layoutAutoSyncFreq = findViewById(R.id.layoutAutoSyncFreq)
        toggleSyncFreq = findViewById(R.id.toggleSyncFreq)
        etSyncPlaylistName = findViewById(R.id.etSyncPlaylistName)

        // Initialize data
        updateCacheSize()
        setupCacheLimitSlider()
        loadBackgroundPreview()
        setupGradientPresets()
        setupVersionDisplay()
        setupBackupSettings()
        setupScanDirectoryManagement()
        setupSyncSettings()

        // --- Click listeners ---
        btnClearAllCache.setOnClickListener { clearAllCache() }
        btnClearCache.setOnClickListener { clearCache() }
        btnClearMusicCache.setOnClickListener { clearMusicCache() }
        btnImportBackup.setOnClickListener { importBackup() }
        btnSelectBackground.setOnClickListener {
            pickImageLauncher.launch("image/*")
        }
        btnConfirmBackground.setOnClickListener { confirmBackground() }
        btnResetBackground.setOnClickListener { resetBackground() }
        btnAddScanDir.setOnClickListener {
            pickDirLauncher.launch(null)
        }
        gradientPresetGroup.setOnCheckedChangeListener { _, checkedId ->
            previewGradientPreset(checkedId)
        }

        // View Changelog button
        findViewById<com.google.android.material.button.MaterialButton>(R.id.btnViewChangelog)?.setOnClickListener {
            startActivity(Intent(this, InfoDialogActivity::class.java).apply {
                putExtra(InfoDialogActivity.EXTRA_SHOW_ONLY_CHANGELOG, true)
            })
        }

        // Check Update button
        findViewById<com.google.android.material.button.MaterialButton>(R.id.btnCheckUpdate)?.setOnClickListener {
            checkForUpdate()
        }

        // Feedback button → open QQ group link
        findViewById<com.google.android.material.button.MaterialButton>(R.id.btnSettingsFeedback)?.setOnClickListener {
            val clipboard = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
            clipboard.setPrimaryClip(android.content.ClipData.newPlainText("QQ群号", "1070171969"))
            Toast.makeText(this, "群号 1070171969 已复制到剪贴板", Toast.LENGTH_SHORT).show()
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://qm.qq.com/q/eDv9IMrsI2")))
        }

        // Proxy configuration
        setupProxyConfig()

        // Donate button (v3.0 LibraryFragment rewrite removed the original entry; restored here)
        findViewById<com.google.android.material.button.MaterialButton>(R.id.btnDonate)?.setOnClickListener {
            startActivity(Intent(this, DonateActivity::class.java))
        }

        // Onboarding / 新手引导
        findViewById<com.google.android.material.button.MaterialButton>(R.id.btnOnboarding)?.setOnClickListener {
            OnboardingManager.reset(this)
            OnboardingOverlay.show(this)
        }

        // Promote frequency toggle
        setupPromoteFrequencyToggle()
        setupBgQualityOverrideToggle()
        setupSpatialAudioToggle()
        setupLyricTranslationToggle()
        setupLyricRomanizationToggle()
        setupLyricOffsetSeekBar()
        setupLyricOverlayToggle()
        setupOfflineModeToggle()

        // Custom icon picker
        setupIconPicker()

        observeViewModel()
    }

    private fun setupProxyConfig() {
        val checker = UpdateChecker(this)
        val container = findViewById<LinearLayout>(R.id.proxyLineContainer) ?: return
        val btnTestAll = findViewById<com.google.android.material.button.MaterialButton>(R.id.btnTestAllLines) ?: return
        val selectedLine = checker.getSelectedLine()

        // Latency cache: lineId -> ms (-1 = failed, null = not tested)
        val latencyMap = mutableMapOf<String, Long?>()

        // Dynamically create a row for each proxy line
        val lineViews = mutableMapOf<String, TextView>() // lineId -> latency label

        for (line in UpdateChecker.PROXY_LINES) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { setPadding(0, dp8, 0, dp8) }
                gravity = Gravity.CENTER_VERTICAL
            }

            // Radio-like selection indicator
            val radioBtn = RadioButton(this).apply {
                id = View.generateViewId()
                isChecked = line.id == selectedLine.id
                isClickable = true
                setPadding(dp8, 0, dp8, 0)
                setOnClickListener {
                    checker.saveSelectedLine(line.id)
                    // Uncheck all others
                    for ((id, btn) in radioButtons) {
                        btn.isChecked = id == line.id
                    }
                    Toast.makeText(this@SettingsActivity, "已选择：${line.label}", Toast.LENGTH_SHORT).show()
                }
            }
            radioButtons[line.id] = radioBtn

            // Line info (label + description)
            val infoLayout = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }

            val tvLabel = TextView(this).apply {
                text = line.label
                setTextColor(resources.getColor(R.color.text_primary, theme))
                textSize = 15f
                setTypeface(null, Typeface.BOLD)
            }
            val tvDesc = TextView(this).apply {
                text = line.description
                setTextColor(resources.getColor(R.color.text_secondary, theme))
                textSize = 12f
            }
            infoLayout.addView(tvLabel)
            infoLayout.addView(tvDesc)

            // Latency label
            val tvLatency = TextView(this).apply {
                text = "未测试"
                setTextColor(resources.getColor(R.color.text_secondary, theme))
                textSize = 13f
                setPadding(dp8, 0, dp8, 0)
                minWidth = dp72
                gravity = Gravity.CENTER
            }
            lineViews[line.id] = tvLatency

            // Test single line button
            val btnTest = com.google.android.material.button.MaterialButton(this).apply {
                text = "测速"
                textSize = 12f
                setPadding(dp8, 0, dp8, 0)
                minimumHeight = dp32
                setOnClickListener {
                    text = "..."
                    isEnabled = false
                    lifecycleScope.launch {
                        val ms = checker.testLatency(line)
                        latencyMap[line.id] = ms
                        withContext(Dispatchers.Main) {
                            if (isFinishing || isDestroyed) return@withContext
                            updateLatencyLabel(tvLatency, ms)
                            text = "测速"
                            isEnabled = true
                        }
                    }
                }
            }

            row.addView(radioBtn)
            row.addView(infoLayout)
            row.addView(tvLatency)
            row.addView(btnTest)
            container.addView(row)
        }

        // One-click test all
        btnTestAll.setOnClickListener {
            btnTestAll.isEnabled = false
            btnTestAll.text = "测速中..."
            lifecycleScope.launch {
                for (line in UpdateChecker.PROXY_LINES) {
                    val ms = checker.testLatency(line)
                    latencyMap[line.id] = ms
                    withContext(Dispatchers.Main) {
                        if (isFinishing || isDestroyed) return@withContext
                        lineViews[line.id]?.let { updateLatencyLabel(it, ms) }
                    }
                }
                withContext(Dispatchers.Main) {
                    if (isFinishing || isDestroyed) return@withContext
                    btnTestAll.isEnabled = true
                    btnTestAll.text = "一键测速"

                    // Auto-select lowest latency line
                    val best = latencyMap.entries
                        .filter { it.value != null && it.value!! >= 0 }
                        .minByOrNull { it.value!! }
                    if (best != null) {
                        checker.saveSelectedLine(best.key)
                        val bestLine = UpdateChecker.PROXY_LINES.find { it.id == best.key }
                        for ((id, btn) in radioButtons) {
                            btn.isChecked = id == best.key
                        }
                        Toast.makeText(
                            this@SettingsActivity,
                            "已自动选择最快线路：${bestLine?.label}（${best.value}ms）",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
        }
    }

    private fun updateLatencyLabel(tv: TextView, ms: Long) {
        // ponytail: 用高对比度色替代 holo_ 系列（深色模式 holo 红绿在暗底上不可读）
        val red = getColor(com.google.android.material.R.color.design_default_color_error)
        val green = getColor(android.R.color.holo_green_light)
        val orange = getColor(android.R.color.holo_orange_light)
        when {
            ms < 0 -> {
                tv.text = "不可用"
                tv.setTextColor(red)
            }
            ms < 500 -> {
                tv.text = "${ms}ms"
                tv.setTextColor(green)
            }
            ms < 2000 -> {
                tv.text = "${ms}ms"
                tv.setTextColor(orange)
            }
            else -> {
                tv.text = "${ms}ms"
                tv.setTextColor(red)
            }
        }
    }

    // ponytail: 自定义图标选择 — 14 种图标通过 activity-alias 切换
    private fun setupIconPicker() {
        val container = findViewById<LinearLayout>(R.id.iconPickerContainer) ?: return
        val tvCurrent = findViewById<TextView>(R.id.tvCurrentIconName) ?: return

        data class IconOption(val aliasSuffix: String, val drawableName: String, val label: String)

        val icons = listOf(
            IconOption("default", "mf_icon_24_pastel_rainbow_note", "彩虹音符（默认）"),
            IconOption("02_indigo_neon", "mf_icon_02_indigo_neon", "靛蓝霓虹"),
            IconOption("04_coral_sunset_play", "mf_icon_04_coral_sunset_play", "珊瑚日落"),
            IconOption("05_pink_coral_note", "mf_icon_05_pink_coral_note", "粉红珊瑚"),
            IconOption("07_coral_cream_headphones", "mf_icon_07_coral_cream_headphones", "奶油耳机"),
            IconOption("08_mint_vinyl", "mf_icon_08_mint_vinyl", "薄荷黑胶"),
            IconOption("10_emerald_gold_play", "mf_icon_10_emerald_gold_play", "翡翠金辉"),
            IconOption("11_sage_peach_ring", "mf_icon_11_sage_peach_ring", "鼠尾草桃环"),
            IconOption("19_magenta_cyan_spectrum", "mf_icon_19_magenta_cyan_spectrum", "品红光谱"),
            IconOption("21_amber_retro_vinyl", "mf_icon_21_amber_retro_vinyl", "琥珀复古"),
            IconOption("26_pastel_play_button", "mf_icon_26_pastel_play_button", "柔彩播放"),
            IconOption("27_pastel_mint_vinyl", "mf_icon_27_pastel_mint_vinyl", "柔薄荷胶"),
            IconOption("28_peach_lavender_headphones", "mf_icon_28_peach_lavender_headphones", "桃薰耳机"),
            IconOption("30_dark_neon_pink_note", "mf_icon_30_dark_neon_pink_note", "暗霓虹粉"),
        )

        val pkg = packageName
        val pm = packageManager
        val prefs = getSharedPreferences("MelodyFlow", MODE_PRIVATE)
        val currentAlias = prefs.getString("icon_alias", "default") ?: "default"

        tvCurrent.text = icons.find { it.aliasSuffix == currentAlias }?.label ?: "默认"

        val dens = resources.displayMetrics.density
        val accentColor = resources.getColor(R.color.mf_accent, theme)
        val selectedBorder = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 14 * dens
            setStroke((2 * dens).toInt(), accentColor)
            setColor(0x1A000000) // 10% black tint
        }
        val unselectedBorder = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 14 * dens
            setStroke((1 * dens).toInt(), 0x1A000000) // thin subtle border
        }

        for (icon in icons) {
            val iconSize = (56 * dens).toInt()
            val padding = (8 * dens).toInt()
            val selected = icon.aliasSuffix == currentAlias

            val wrapper = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(padding, 0, padding, 0) }
            }

            // H2: 图标源是 drawable-nodpi 下 1920x1920 的 PNG，裸 setImageResource 会按原像素解码
            // (14.06MB/张 × 14 ≈ 197MB 位图)，打开设置页即可能 OOM。改走 Glide 按显示尺寸 56dp 采样加载。
            val resId = resources.getIdentifier(icon.drawableName, "drawable", pkg)
            val iv = ImageView(this).apply {
                layoutParams = LinearLayout.LayoutParams(iconSize, iconSize)
                scaleType = ImageView.ScaleType.FIT_CENTER
                val pad = (6 * dens).toInt()
                setPadding(pad, pad, pad, pad)
                background = if (selected) selectedBorder.constantState?.newDrawable()?.mutate()
                    else unselectedBorder.constantState?.newDrawable()?.mutate()
            }
            if (resId != 0) {
                com.bumptech.glide.Glide.with(this@SettingsActivity)
                    .load(resId)
                    .override(iconSize, iconSize)
                    .into(iv)
            }

            val tv = TextView(this).apply {
                text = icon.label.take(4)
                textSize = 10f
                setTextColor(
                    if (selected) accentColor
                    else resources.getColor(R.color.text_secondary, theme)
                )
                gravity = Gravity.CENTER
                maxLines = 1
                setPadding(0, (4 * dens).toInt(), 0, 0)
            }

            wrapper.addView(iv)
            wrapper.addView(tv)
            container.addView(wrapper)

            wrapper.setOnClickListener {
                if (icon.aliasSuffix == currentAlias) return@setOnClickListener

                for (other in icons) {
                    val otherAliasName = "$pkg.alias_icon_${other.aliasSuffix}"
                    val otherAlias = ComponentName(pkg, otherAliasName)
                    pm.setComponentEnabledSetting(
                        otherAlias,
                        if (other.aliasSuffix == icon.aliasSuffix)
                            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                        else
                            PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                        PackageManager.DONT_KILL_APP
                    )
                }

                prefs.edit().putString("icon_alias", icon.aliasSuffix).apply()
                tvCurrent.text = icon.label
                Toast.makeText(this, "图标已切换为「${icon.label}」", Toast.LENGTH_SHORT).show()
                recreate()
            }
        }
    }

    private fun setupPromoteFrequencyToggle() {
        val toggle = findViewById<com.google.android.material.button.MaterialButtonToggleGroup>(R.id.togglePromoteFrequency) ?: return
        val prefs = getSharedPreferences("MelodyFlow", MODE_PRIVATE)
        // J5: 默认值同步改为 daily（与 MainActivity.showPromoteDialog 一致）
        val current = prefs.getString("promote_frequency", "daily") ?: "daily"

        when (current) {
            "every_time" -> toggle.check(R.id.btnPromoteEveryTime)
            "never" -> toggle.check(R.id.btnPromoteNever)
            else -> toggle.check(R.id.btnPromoteDaily)
        }

        toggle.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            val value = when (checkedId) {
                R.id.btnPromoteEveryTime -> "every_time"
                R.id.btnPromoteNever -> "never"
                else -> "daily"
            }
            prefs.edit().putString("promote_frequency", value).apply()
        }
    }

    private fun setupBgQualityOverrideToggle() {
        val sw = findViewById<SwitchMaterial>(R.id.switchBgQualityOverride) ?: return
        val prefs = getSharedPreferences("MelodyFlow", MODE_PRIVATE)
        sw.isChecked = prefs.getBoolean("bg_quality_override", false)
        sw.setOnCheckedChangeListener { _, checked ->
            prefs.edit().putBoolean("bg_quality_override", checked).apply()
            com.melodyflow.app.ui.view.gl.BackgroundQualityManager.clearCache(this)
        }
    }

    /**
     * G4: 脱机模式开关。开启后 MusicService 只播已缓存/本地文件，
     * 无网络也可播放已缓存曲目；未缓存的曲目自动跳过。
     */
    private fun setupOfflineModeToggle() {
        val sw = findViewById<SwitchMaterial>(R.id.switchOfflineMode) ?: return
        val prefs = getSharedPreferences("MelodyFlow", MODE_PRIVATE)
        sw.isChecked = prefs.getBoolean("offline_mode", false)
        sw.setOnCheckedChangeListener { _, checked ->
            prefs.edit().putBoolean("offline_mode", checked).apply()
            android.widget.Toast.makeText(
                this,
                if (checked) "已开启脱机模式，仅播放已缓存歌曲" else "已关闭脱机模式",
                android.widget.Toast.LENGTH_SHORT
            ).show()
        }
    }

    /**
     * G2: 悬浮歌词开关。开启时先检查 SYSTEM_ALERT_WINDOW 权限——
     * 未授权则跳系统授权页（Settings.ACTION_MANAGE_OVERLAY_PERMISSION），
     * 授权后启动 LyricOverlayService；关闭时停止并持久化。
     */
    private fun setupLyricOverlayToggle() {
        val sw = findViewById<SwitchMaterial>(R.id.switchLyricOverlay) ?: return
        sw.isChecked = com.melodyflow.app.service.LyricOverlayService.isOverlayEnabled(this)
        sw.setOnCheckedChangeListener { _, checked ->
            if (checked) {
                if (!android.provider.Settings.canDrawOverlays(this)) {
                    sw.isChecked = false
                    android.widget.Toast.makeText(this, "需要悬浮窗权限，请在弹出的页面允许", android.widget.Toast.LENGTH_LONG).show()
                    runCatching {
                        startActivity(Intent(
                            android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            android.net.Uri.parse("package:$packageName")
                        ))
                    }
                } else {
                    com.melodyflow.app.service.LyricOverlayService.setOverlayEnabled(this, true)
                    com.melodyflow.app.service.LyricOverlayService.start(this)
                }
            } else {
                com.melodyflow.app.service.LyricOverlayService.setOverlayEnabled(this, false)
                com.melodyflow.app.service.LyricOverlayService.stop(this)
            }
        }
    }

    /**
     * ponytail: 杜比全景声/空间音频开关。MusicService 读取同一 pref，
     * 切歌时按 buildAudioAttributes() 生效；此处额外发 Intent 让当前播放立即应用。
     * 天花板：服务未运行时 Intent 静默丢弃，下次启动服务 onCreate 读 pref 仍生效。
     */
    private fun setupSpatialAudioToggle() {
        val sw = findViewById<SwitchMaterial>(R.id.switchSpatialAudio) ?: return
        val prefs = getSharedPreferences("MelodyFlow", MODE_PRIVATE)
        sw.isChecked = prefs.getBoolean("spatial_audio_enabled", true)
        sw.setOnCheckedChangeListener { _, checked ->
            prefs.edit().putBoolean("spatial_audio_enabled", checked).apply()
            val intent = Intent(this, com.melodyflow.app.service.MusicService::class.java).apply {
                action = com.melodyflow.app.service.MusicService.ACTION_SET_SPATIAL_AUDIO
                putExtra(
                    com.melodyflow.app.service.MusicService.EXTRA_SPATIAL_AUDIO_ENABLED,
                    checked
                )
            }
            try {
                startService(intent)
            } catch (_: Exception) {
                // ponytail: 后台限制下 startService 可能抛异常，pref 已落盘，下次播放生效
            }
        }
    }

    // ponytail: C1 — 歌词翻译开关
    private fun setupLyricTranslationToggle() {
        val sw = findViewById<SwitchMaterial>(R.id.switchLyricTranslation) ?: return
        val prefs = getSharedPreferences("MelodyFlow", MODE_PRIVATE)
        sw.isChecked = prefs.getBoolean("show_lyric_translation", true)
        sw.setOnCheckedChangeListener { _, checked ->
            prefs.edit().putBoolean("show_lyric_translation", checked).apply()
        }
    }

    // ponytail: F1 — 罗马音/音译开关（默认开）
    private fun setupLyricRomanizationToggle() {
        val sw = findViewById<SwitchMaterial>(R.id.switchLyricRomanization) ?: return
        val prefs = getSharedPreferences("MelodyFlow", MODE_PRIVATE)
        sw.isChecked = prefs.getBoolean("show_lyric_romanization", true)
        sw.setOnCheckedChangeListener { _, checked ->
            prefs.edit().putBoolean("show_lyric_romanization", checked).apply()
        }
    }

    // ponytail: F2 — 歌词时间轴偏移滑杆（范围 -5.0s ~ +5.0s，步长 0.1s），按当前歌曲持久化并实时下发
    private fun setupLyricOffsetSeekBar() {
        val seekBar = findViewById<SeekBar>(R.id.seekBarLyricOffset) ?: return
        val tvValue = findViewById<TextView>(R.id.tvLyricOffsetValue) ?: return
        val songId = com.melodyflow.app.util.LyricOffsetManager.getCurrentSongId(this)
        val currentOffset = if (songId != null) {
            com.melodyflow.app.util.LyricOffsetManager.getOffset(this, songId)
        } else 0L
        seekBar.progress = ((currentOffset / 100) + 50).toInt().coerceIn(0, 100)
        tvValue.text = formatOffset(currentOffset)

        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                tvValue.text = formatOffset((progress - 50) * 100L)
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                val offset = ((seekBar?.progress ?: 50) - 50) * 100L
                val sid = com.melodyflow.app.util.LyricOffsetManager.getCurrentSongId(this@SettingsActivity) ?: return
                com.melodyflow.app.util.LyricOffsetManager.setOffset(this@SettingsActivity, sid, offset)
                // F2: 实时下发，播放器若在前台则立即按新偏移重算当前行
                val intent = android.content.Intent(com.melodyflow.app.util.LyricOffsetManager.ACTION_LYRIC_OFFSET_CHANGED).apply {
                    putExtra(com.melodyflow.app.util.LyricOffsetManager.EXTRA_OFFSET_MS, offset)
                    putExtra(com.melodyflow.app.util.LyricOffsetManager.EXTRA_SONG_ID, sid)
                }
                sendBroadcast(intent)
            }
        })
    }

    private fun formatOffset(ms: Long): String {
        val sign = if (ms > 0) "+" else ""
        return "$sign${"%.1f".format(ms / 1000.0)}s"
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

    private fun observeViewModel() {
        lifecycleScope.launch {
            lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
                viewModel.state.collect { state ->
                    // Update music cache info from ViewModel
                    tvMusicCacheSize.text = "${formatSize(state.cacheSize)} (${state.cacheCount} 首歌曲)"

                    // Update cache limit slider
                    sliderCacheLimit.value = state.cacheLimitMb.toFloat().coerceIn(100f, 2000f)
                    tvCacheLimitValue.text = "${state.cacheLimitMb} MB"

                    // Update auto backup switch
                    switchAutoBackup.isChecked = state.isAutoBackupEnabled

                    // Update scan directories
                    refreshCustomScanDirsFromState(state.scanDirectories)
                }
            }
        }
    }

    // ============================================================
    // Cache Management
    // ============================================================

    private fun setupCacheLimitSlider() {
        sliderCacheLimit.addOnChangeListener { _, value, fromUser ->
            if (fromUser) {
                val limitMb = value.toInt()
                tvCacheLimitValue.text = "${limitMb} MB"
            }
        }

        sliderCacheLimit.addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
            override fun onStartTrackingTouch(slider: Slider) {}
            override fun onStopTrackingTouch(slider: Slider) {
                val limitMb = slider.value.toInt()
                viewModel.setCacheLimitMb(limitMb)
                // Enforce the new limit
                lifecycleScope.launch {
                    cacheManager.enforceCacheLimit()
                    updateMusicCacheSize()
                    updateTotalCacheSize()
                }
            }
        })
    }

    private fun updateTotalCacheSize() {
        lifecycleScope.launch(Dispatchers.IO) {
            var totalSize = 0L

            // Image cache size
            val imageCacheDir = File(applicationContext.cacheDir, "image_manager_disk_cache")
            if (imageCacheDir.exists()) {
                totalSize += getFolderSize(imageCacheDir)
            }

            // Music cache size
            totalSize += cacheManager.getCacheSize()

            val formatted = formatSize(totalSize)
            withContext(Dispatchers.Main) {
                tvTotalCacheSize.text = formatted
            }
        }
    }

    private fun clearAllCache() {
        AlertDialog.Builder(this)
            .setTitle("清除全部缓存")
            .setMessage("确定要清除所有缓存（图片缓存和音乐缓存）吗？此操作不可撤销。")
            .setPositiveButton("清除") { _, _ ->
                lifecycleScope.launch {
                    withContext(Dispatchers.IO) {
                        // Clear image cache
                        try {
                            com.bumptech.glide.Glide.get(this@SettingsActivity).clearDiskCache()
                        } catch (e: Exception) {
                            // Ignore
                        }
                        // Clear music cache via ViewModel
                        viewModel.clearAllCache()
                    }
                    if (isFinishing || isDestroyed) return@launch
                    updateCacheSize()
                    updateTotalCacheSize()
                    Toast.makeText(this@SettingsActivity, "全部缓存已清除", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun setupGradientPresets() {
        gradientPresets.forEachIndexed { index, colors ->
            val radioButton = RadioButton(this).apply {
                id = index + 1
                buttonDrawable = null
                setPadding(8, 16, 8, 16)
                layoutParams = RadioGroup.LayoutParams(
                    0,  // width=0, 用 weight 分配
                    (48 * resources.displayMetrics.density).toInt(),  // 48dp 高，足够宽容易点击
                    1f  // weight
                )
            }
            val gradientDrawable = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                colors
            ).apply {
                cornerRadius = 8f
            }
            radioButton.background = gradientDrawable
            gradientPresetGroup.addView(radioButton)
        }
    }


    private fun setupVersionDisplay() {
        val tvVersion = findViewById<TextView>(R.id.tvVersion)
        tvVersion.text = getString(R.string.setting_version, BuildConfig.VERSION_NAME)
    }

    // ============================================================
    // Sync Settings
    // ============================================================

    private fun setupSyncSettings() {
        val syncManager = FavoriteSyncManager
        switchSyncNetease.isChecked = syncManager.neteaseSyncEnabled
        switchSyncQq.isChecked = syncManager.qqSyncEnabled
        switchAutoSync.isChecked = syncManager.autoSyncEnabled
        etSyncPlaylistName.setText(syncManager.syncPlaylistName)

        switchSyncNetease.setOnCheckedChangeListener { _, isChecked ->
            syncManager.neteaseSyncEnabled = isChecked
            Toast.makeText(this, if (isChecked) "网易云同步已开启" else "网易云同步已关闭", Toast.LENGTH_SHORT).show()
        }

        switchSyncQq.setOnCheckedChangeListener { _, isChecked ->
            syncManager.qqSyncEnabled = isChecked
            Toast.makeText(this, if (isChecked) "QQ同步已开启" else "QQ同步已关闭", Toast.LENGTH_SHORT).show()
        }

        // ===== 自动同步开关 =====
        layoutAutoSyncFreq.visibility = if (syncManager.autoSyncEnabled) View.VISIBLE else View.GONE
        switchAutoSync.setOnCheckedChangeListener { _, isChecked ->
            syncManager.autoSyncEnabled = isChecked
            layoutAutoSyncFreq.visibility = if (isChecked) View.VISIBLE else View.GONE
            FavoriteSyncWorker.scheduleAutoSync(this)
            Toast.makeText(this, if (isChecked) "自动同步已开启" else "自动同步已关闭", Toast.LENGTH_SHORT).show()
        }

        // ===== 自动同步频率 =====
        val freqMap = mapOf(R.id.btnFreq1h to 1, R.id.btnFreq6h to 6, R.id.btnFreq12h to 12, R.id.btnFreq24h to 24)
        val currentFreq = syncManager.autoSyncIntervalHours
        val checkId = freqMap.entries.find { it.value == currentFreq }?.key ?: R.id.btnFreq6h
        toggleSyncFreq.check(checkId)
        toggleSyncFreq.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (isChecked) {
                val hours = freqMap[checkedId] ?: 6
                syncManager.autoSyncIntervalHours = hours
                FavoriteSyncWorker.scheduleAutoSync(this)
                Toast.makeText(this, "同步频率已设为${hours}小时", Toast.LENGTH_SHORT).show()
            }
        }

        // ===== 歌单名称 =====
        etSyncPlaylistName.setOnFocusChangeListener { _, hasFocus ->
            if (!hasFocus) {
                val newName = etSyncPlaylistName.text?.toString()?.trim()?.ifBlank { "悠音流收藏" } ?: "悠音流收藏"
                if (newName != syncManager.syncPlaylistName) {
                    syncManager.syncPlaylistName = newName
                    syncManager.clearCachedPlaylistIds()
                    Toast.makeText(this, "歌单名称已更新为：$newName", Toast.LENGTH_SHORT).show()
                }
            }
        }

        // ===== 手动同步 + 可视化进度对话框 =====
        btnManualSync.setOnClickListener {
            // 构建进度对话框布局
            val dialogLayout = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp32, dp32 / 2, dp32, dp32 / 2)
            }
            val progressBar = LinearProgressIndicator(this).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                max = 100
                progress = 0
            }
            val progressText = TextView(this).apply {
                textSize = 14f
                setTextColor(resources.getColor(R.color.text_secondary, theme))
                setPadding(0, dp8, 0, 0)
            }
            dialogLayout.addView(progressBar)
            dialogLayout.addView(progressText)

            val progressDialog = com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setTitle("同步进度")
                .setView(dialogLayout)
                .setCancelable(false)
                .setNegativeButton("后台运行") { dialog, _ ->
                    dialog.dismiss()
                }
                .create()

            progressDialog.show()

            btnManualSync.isEnabled = false
            btnManualSync.text = "同步中..."

            lifecycleScope.launch {
                try {
                    val progressJob = launch {
                        syncManager.progressFlow.collect { p ->
                            if (isFinishing || isDestroyed) return@collect
                            val text = if (p.isDone) {
                                val r = p.result
                                progressBar.progress = 100
                                buildString {
                                    append("同步完成！\n")
                                    append("网易云：${r?.neteaseSynced ?: 0}首成功")
                                    if ((r?.neteaseFailed ?: 0) > 0) append("，${r?.neteaseFailed}首失败")
                                    append("\nQQ音乐：${r?.qqSynced ?: 0}首成功")
                                    if ((r?.qqFailed ?: 0) > 0) append("，${r?.qqFailed}首失败")
                                }
                            } else {
                                val pct = if (p.total > 0) p.current * 100 / p.total else 0
                                progressBar.progress = pct
                                "${p.stage} ${p.current}/${p.total}\n当前：${p.songName}"
                            }
                            progressText.text = text
                        }
                    }
                    val favorites = repository.getAllFavoritesDirect()
                    syncManager.syncFavorites(favorites, repository)
                    kotlinx.coroutines.delay(1500)
                    progressJob.cancel()
                    updateLastSyncTime()
                    if (!isFinishing && !isDestroyed) {
                        val r = syncManager.progressFlow.value.result
                        val msg = buildString {
                            append("同步完成：")
                            append("网易云${r?.neteaseSynced ?: 0}首")
                            if ((r?.neteaseFailed ?: 0) > 0) append("(失败${r?.neteaseFailed}首)")
                            append("，QQ音乐${r?.qqSynced ?: 0}首")
                            if ((r?.qqFailed ?: 0) > 0) append("(失败${r?.qqFailed}首)")
                            if ((r?.totalSynced ?: 0) == 0 && (r?.totalFailed ?: 0) > 0) {
                                append("\n请检查是否已登录对应平台")
                            }
                        }
                        progressDialog.dismiss()
                        Toast.makeText(this@SettingsActivity, msg, Toast.LENGTH_LONG).show()
                    }
                } catch (e: Exception) {
                    if (!isFinishing && !isDestroyed) {
                        progressDialog.dismiss()
                        Toast.makeText(this@SettingsActivity, "同步失败: ${e.message}", Toast.LENGTH_SHORT).show()
                    }
                } finally {
                    if (!isFinishing && !isDestroyed) {
                        btnManualSync.isEnabled = true
                        btnManualSync.text = "立即同步"
                    }
                }
            }
        }

        updateLastSyncTime()
    }

    private fun updateLastSyncTime() {
        val prefs = getSharedPreferences("MelodyFlow", MODE_PRIVATE)
        val lastTime = prefs.getLong("last_sync_time", 0)
        if (lastTime > 0) {
            val sdf = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.getDefault())
            tvLastSyncTime.text = "上次同步：${sdf.format(java.util.Date(lastTime))}"
        } else {
            tvLastSyncTime.text = "上次同步：从未"
        }
    }

    // ============================================================
    // Auto Backup
    // ============================================================

    private fun setupBackupSettings() {
        switchAutoBackup.setOnCheckedChangeListener { _, isChecked ->
            viewModel.setAutoBackupEnabled(isChecked)
            Toast.makeText(this, if (isChecked) "自动备份已开启" else "自动备份已关闭", Toast.LENGTH_SHORT).show()
            // ponytail: 开启时立即触发一次备份
            if (isChecked) {
                (application as? com.melodyflow.app.MelodyFlowApp)?.appCoroutineScope()?.launch {
                    try { backupManager.autoBackup() } catch (_: Exception) {}
                }
            }
        }
    }

    private fun importBackup() {
        pickBackupLauncher.launch("application/json")
    }

    private fun importBackupFromUri(uri: Uri) {
        btnImportBackup.isEnabled = false
        btnImportBackup.text = "导入中..."

        lifecycleScope.launch {
            try {
                val file = copyUriToTempFile(uri)
                if (file == null) {
                    if (!isFinishing && !isDestroyed)
                        Toast.makeText(this@SettingsActivity, "无法读取备份文件", Toast.LENGTH_SHORT).show()
                    return@launch
                }

                // Preview the backup first
                val preview = backupManager.previewBackup(file)
                if (preview == null) {
                    if (!isFinishing && !isDestroyed)
                        Toast.makeText(this@SettingsActivity, "无效的备份文件", Toast.LENGTH_SHORT).show()
                    file.delete()
                    return@launch
                }

                if (isFinishing || isDestroyed) { file.delete(); return@launch }

                // Show confirmation dialog with preview info
                val dateFormat = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.getDefault())
                val dateStr = dateFormat.format(java.util.Date(preview.exportDate))
                val message = buildString {
                    append("备份日期: $dateStr\n")
                    append("收藏: ${preview.favoriteCount} 首\n")
                    append("播放历史: ${preview.historyCount} 条\n")
                    append("日历事件: ${preview.calendarEventCount} 个\n")
                    append("日记: ${preview.diaryCount} 篇\n\n")
                    append("确定要导入此备份吗？")
                }

                AlertDialog.Builder(this@SettingsActivity)
                    .setTitle("导入备份")
                    .setMessage(message)
                    .setPositiveButton("导入") { _, _ ->
                        lifecycleScope.launch {
                            val success = backupManager.importBackup(
                                file,
                                BackupManager.ImportOptions()
                            )
                            if (!isFinishing && !isDestroyed) {
                                if (success) {
                                    Toast.makeText(this@SettingsActivity, "备份导入成功", Toast.LENGTH_SHORT).show()
                                } else {
                                    Toast.makeText(this@SettingsActivity, "备份导入失败", Toast.LENGTH_SHORT).show()
                                }
                            }
                            file.delete()
                        }
                    }
                    .setNegativeButton("取消") { _, _ ->
                        file.delete()
                    }
                    .show()
            } catch (e: Exception) {
                if (!isFinishing && !isDestroyed)
                    Toast.makeText(this@SettingsActivity, "导入失败: ${e.message}", Toast.LENGTH_SHORT).show()
            } finally {
                if (!isFinishing && !isDestroyed) {
                    btnImportBackup.isEnabled = true
                    btnImportBackup.text = "导入备份"
                }
            }
        }
    }

    private suspend fun copyUriToTempFile(uri: Uri): File? = withContext(Dispatchers.IO) {
        try {
            val inputStream = contentResolver.openInputStream(uri) ?: return@withContext null
            val tempFile = File(cacheDir, "import_backup_temp.json")
            tempFile.outputStream().use { output ->
                inputStream.use { input ->
                    input.copyTo(output)
                }
            }
            tempFile
        } catch (e: Exception) {
            null
        }
    }

    // ============================================================
    // Scan Directory Management
    // ============================================================

    private fun setupScanDirectoryManagement() {
        // Display default directories
        val defaultDirs = localScanService.getDefaultScanDirectories()
        if (defaultDirs.isEmpty()) {
            tvDefaultScanDirs.text = "无可用默认目录"
        } else {
            tvDefaultScanDirs.text = defaultDirs.joinToString("\n") { it.absolutePath }
        }

        // Custom directories are loaded from ViewModel state in observeViewModel()
    }

    private fun refreshCustomScanDirsFromState(scanDirs: List<String>) {
        layoutCustomScanDirs.removeAllViews()

        if (scanDirs.isEmpty()) {
            tvNoCustomDirs.visibility = View.VISIBLE
        } else {
            tvNoCustomDirs.visibility = View.GONE
            for (dirPath in scanDirs) {
                val itemView = layoutInflater.inflate(
                    android.R.layout.simple_list_item_2,
                    layoutCustomScanDirs,
                    false
                )
                val dirFile = File(dirPath)
                itemView.findViewById<TextView>(android.R.id.text1).apply {
                    text = dirFile.name
                    setTextColor(getColor(R.color.text_primary))
                    textSize = 14f
                }
                itemView.findViewById<TextView>(android.R.id.text2).apply {
                    text = dirPath
                    setTextColor(getColor(R.color.text_secondary))
                    textSize = 12f
                }
                itemView.setOnClickListener {
                    showRemoveDirectoryDialog(dirPath)
                }
                layoutCustomScanDirs.addView(itemView)
            }
        }
    }

    private fun addScanDirectory(uri: Uri) {
        // Convert tree URI to a file path
        val path = uri.path ?: return
        // Extract the actual path from the document tree URI
        // Format: /tree/primary:Music -> /storage/emulated/0/Music
        val filePath = convertUriToFilePath(path)
        if (filePath == null) {
            Toast.makeText(this, "无法识别目录路径", Toast.LENGTH_SHORT).show()
            return
        }

        viewModel.addScanDirectory(filePath)
        Toast.makeText(this, "目录已添加: $filePath", Toast.LENGTH_SHORT).show()
    }

    private fun convertUriToFilePath(uriPath: String): String? {
        // Handle common URI path formats from SAF
        // /tree/primary:Music -> /storage/emulated/0/Music
        // /tree/XXXX-XXXX:Music -> /storage/XXXX-XXXX/Music
        val colonIndex = uriPath.indexOf(':')
        if (colonIndex == -1) return null

        val treePrefix = uriPath.substring(0, colonIndex)
        val relativePath = uriPath.substring(colonIndex + 1)

        val basePath = when {
            treePrefix.endsWith("/primary") -> "/storage/emulated/0"
            treePrefix.contains("/") -> {
                // Extract volume ID like /tree/XXXX-XXXX -> /storage/XXXX-XXXX
                val volumeId = treePrefix.substringAfterLast("/")
                "/storage/$volumeId"
            }
            else -> return null
        }

        return if (relativePath.isNotEmpty()) "$basePath/$relativePath" else basePath
    }

    private fun showRemoveDirectoryDialog(dirPath: String) {
        AlertDialog.Builder(this)
            .setTitle("移除目录")
            .setMessage("确定要从扫描目录中移除以下路径吗？\n\n$dirPath")
            .setPositiveButton("移除") { _, _ ->
                viewModel.removeScanDirectory(dirPath)
                Toast.makeText(this, "目录已移除", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    // ============================================================
    // Background & Gradient
    // ============================================================

    /** 渐变选择 → 仅预览，不持久化，显示确认按钮 */
    private fun previewGradientPreset(checkedId: Int) {
        val index = checkedId - 1
        if (index >= 0 && index < gradientPresets.size) {
            pendingGradient = gradientPresets[index]
            // 预览：更新预览图
            val gradientDrawable = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(gradientPresets[index][0], gradientPresets[index][1])
            ).apply { cornerRadius = 12f }
            ivBackgroundPreview.background = gradientDrawable
            ivBackgroundPreview.setImageDrawable(null)
            btnConfirmBackground.visibility = View.VISIBLE
        } else {
            pendingGradient = null
            btnConfirmBackground.visibility = View.GONE
        }
    }

    /** 确认使用当前预览的背景（渐变或图片），持久化 + 热更换 */
    private fun confirmBackground() {
        val grad = pendingGradient
        if (grad != null) {
            // 确认渐变
            val editor = getSharedPreferences("MelodyFlow", MODE_PRIVATE).edit()
            editor.putInt("gradient_start", grad[0])
            editor.putInt("gradient_end", grad[1])
            editor.apply()
            if (bgFile.exists()) bgFile.delete()
            pendingGradient = null
        }
        // 图片背景已在 saveBackground 中写入文件，无需额外持久化

        // 热更换：标记 + 广播 + 当前页面刷新
        com.melodyflow.app.util.BackgroundManager.pendingUpdate = true
        com.melodyflow.app.util.BackgroundManager.applyToActivity(this)
        sendBroadcast(Intent("com.melodyflow.app.BACKGROUND_CHANGED"))

        btnConfirmBackground.visibility = View.GONE
        loadBackgroundPreview()
        Toast.makeText(this, "背景已应用", Toast.LENGTH_SHORT).show()
    }

    private fun updateCacheSize() {
        try {
            val cacheDir = File(applicationContext.cacheDir, "image_manager_disk_cache")
            if (cacheDir.exists()) {
                val size = getFolderSize(cacheDir)
                tvCacheSize.text = formatSize(size)
            } else {
                tvCacheSize.text = "0 MB"
            }
        } catch (e: Exception) {
            tvCacheSize.text = "未知"
        }
    }

    private fun updateMusicCacheSize() {
        lifecycleScope.launch(Dispatchers.IO) {
            val size = cacheManager.getCacheSize()
            val count = cacheManager.getCacheCount()
            withContext(Dispatchers.Main) {
                tvMusicCacheSize.text = "${formatSize(size)} ($count 首歌曲)"
            }
        }
    }

    private fun clearCache() {
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                com.bumptech.glide.Glide.get(this@SettingsActivity).clearDiskCache()
                withContext(Dispatchers.Main) {
                    updateCacheSize()
                    updateTotalCacheSize()
                    Toast.makeText(this@SettingsActivity, "图片缓存已清除", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@SettingsActivity, "清除失败", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun clearMusicCache() {
        lifecycleScope.launch(Dispatchers.IO) {
            viewModel.clearAllCache()
            withContext(Dispatchers.Main) {
                updateMusicCacheSize()
                updateTotalCacheSize()
                Toast.makeText(this@SettingsActivity, "音乐缓存已清除", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun saveBackground(uri: Uri) {
        // ponytail: Bitmap 解码 + 缩放 + JPEG 压缩三段都是 CPU 密集操作，主线程执行会 ANR。
        // 整段丢到 IO 线程，主线程只更新 UI。
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                try {
                    val bitmap = contentResolver.openInputStream(uri)?.use { ins ->
                        android.graphics.BitmapFactory.decodeStream(ins)
                    } ?: return@withContext false
                    val scaled = Bitmap.createScaledBitmap(bitmap, 1080, 1920, true)
                    FileOutputStream(bgFile).use { out ->
                        scaled.compress(Bitmap.CompressFormat.JPEG, 80, out)
                    }
                    if (!bitmap.isRecycled) bitmap.recycle()
                    true
                } catch (e: Exception) {
                    android.util.Log.e("SettingsActivity", "save background failed", e)
                    false
                }
            }
            if (ok) {
                gradientPresetGroup.clearCheck()
                pendingGradient = null
                com.bumptech.glide.Glide.with(this@SettingsActivity)
                    .load(bgFile)
                    .centerCrop()
                    .into(ivBackgroundPreview)
                btnConfirmBackground.visibility = View.VISIBLE
                Toast.makeText(this@SettingsActivity, "已选择图片，点击「确认使用此背景」应用", Toast.LENGTH_LONG).show()
            } else {
                Toast.makeText(this@SettingsActivity, "设置失败，无法读取图片", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun loadBackgroundPreview() {
        try {
            val prefs = getSharedPreferences("MelodyFlow", MODE_PRIVATE)
            val gradientStart = prefs.getInt("gradient_start", 0)
            val gradientEnd = prefs.getInt("gradient_end", 0)

            if (bgFile.exists()) {
                com.bumptech.glide.Glide.with(this)
                    .load(bgFile)
                    .centerCrop()
                    .into(ivBackgroundPreview)
            } else if (gradientStart != 0 && gradientEnd != 0) {
                val gradientDrawable = GradientDrawable(
                    GradientDrawable.Orientation.LEFT_RIGHT,
                    intArrayOf(gradientStart, gradientEnd)
                ).apply {
                    cornerRadius = 12f
                }
                ivBackgroundPreview.background = gradientDrawable
                ivBackgroundPreview.setImageDrawable(null)
            } else {
                ivBackgroundPreview.setImageResource(R.drawable.ic_music_note)
                ivBackgroundPreview.setBackgroundColor(getColor(R.color.surface_variant))
            }
        } catch (e: Exception) {
            ivBackgroundPreview.visibility = View.GONE
        }
    }

    private fun resetBackground() {
        if (bgFile.exists()) bgFile.delete()
        val editor = getSharedPreferences("MelodyFlow", MODE_PRIVATE).edit()
        editor.remove("gradient_start")
        editor.remove("gradient_end")
        editor.apply()
        gradientPresetGroup.clearCheck()
        pendingGradient = null

        // 热更换
        com.melodyflow.app.util.BackgroundManager.pendingUpdate = true
        com.melodyflow.app.util.BackgroundManager.applyToActivity(this)
        sendBroadcast(Intent("com.melodyflow.app.BACKGROUND_CHANGED"))

        btnConfirmBackground.visibility = View.GONE
        loadBackgroundPreview()
        Toast.makeText(this, "已恢复默认背景", Toast.LENGTH_SHORT).show()
    }

    // ============================================================
    // Update Check
    // ============================================================

    private fun checkForUpdate() {
        val btn = findViewById<com.google.android.material.button.MaterialButton>(R.id.btnCheckUpdate)
        btn?.isEnabled = false
        btn?.text = "检查中..."

        lifecycleScope.launch {
            val checker = UpdateChecker(this@SettingsActivity)
            val updateInfo = checker.checkForUpdate()

            btn?.isEnabled = true
            btn?.text = "检查更新"

            if (!updateInfo.hasUpdate) {
                Toast.makeText(this@SettingsActivity, "当前已是最新版本", Toast.LENGTH_SHORT).show()
                return@launch
            }

            showUpdateDialog(updateInfo, checker)
        }
    }

    private fun showUpdateDialog(
        info: com.melodyflow.app.util.UpdateInfo,
        checker: com.melodyflow.app.util.UpdateChecker
    ) {
        val dialogView = layoutInflater.inflate(R.layout.dialog_update, null)
        dialogView.findViewById<TextView>(R.id.tvUpdateVersion).text = info.latestVersion
        dialogView.findViewById<TextView>(R.id.tvUpdateChangelog).text = info.changelog

        val progressBar = dialogView.findViewById<com.google.android.material.progressindicator.LinearProgressIndicator>(R.id.progressUpdate)
        val tvProgress = dialogView.findViewById<TextView>(R.id.tvUpdateProgress)
        val btnUpdateNow = dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnUpdateNow)

        val dialog = AlertDialog.Builder(this)
            .setView(dialogView)
            .setCancelable(true)
            .create()

        btnUpdateNow.setOnClickListener {
            btnUpdateNow.isEnabled = false
            btnUpdateNow.text = "下载中..."
            progressBar.visibility = View.VISIBLE
            tvProgress.visibility = View.VISIBLE

            lifecycleScope.launch {
                val apkFile = checker.downloadApk(info.downloadUrl) { read, total ->
                    runOnUiThread {
                        if (total > 0) {
                            progressBar.max = 100
                            progressBar.progress = (read * 100 / total).toInt()
                            tvProgress.text = "${read / 1024 / 1024}MB / ${total / 1024 / 1024}MB"
                        }
                    }
                }

                if (apkFile != null) {
                    tvProgress.text = "下载完成，正在安装..."
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !packageManager.canRequestPackageInstalls()) {
                        startActivity(Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:$packageName")))
                    }
                    checker.installApk(apkFile)
                    dialog.dismiss()
                } else {
                    btnUpdateNow.isEnabled = true
                    btnUpdateNow.text = "立即更新"
                    progressBar.visibility = View.GONE
                    tvProgress.text = "下载失败，请检查网络或代理设置"
                    tvProgress.setTextColor(getColor(com.google.android.material.R.color.design_default_color_error))
                }
            }
        }

        dialogView.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnUpdateLater)
            .setOnClickListener { dialog.dismiss() }

        dialog.show()
    }

    // ============================================================
    // Utility
    // ============================================================

    private fun getFolderSize(file: File): Long {
        var size = 0L
        if (file.isDirectory) {
            file.listFiles()?.forEach { size += getFolderSize(it) }
        } else {
            size += file.length()
        }
        return size
    }

    private fun formatSize(bytes: Long): String {
        return when {
            bytes < 1024 -> "$bytes B"
            bytes < 1024 * 1024 -> "${bytes / 1024} KB"
            else -> "${"%.1f".format(bytes.toDouble() / (1024 * 1024))} MB"
        }
    }
}
