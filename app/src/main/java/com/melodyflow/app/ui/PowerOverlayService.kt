package com.melodyflow.app.ui

import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs
import androidx.core.content.ContextCompat
import com.melodyflow.app.R

/**
 * 悬浮功耗监视器：用 WindowManager.TYPE_APPLICATION_OVERLAY 在所有界面顶部绘制一个可拖动的
 * 小卡片，实时显示电流(mA)、电量与掉电速率(%/h)、本应用 CPU 占用、内存(PSS)。
 *
 * 用途：用户要求的「功耗测试工具要能悬浮显示在软件各个界面」——前台亮屏开/关波形可视化、
 * 后台播放等场景都能边用边看实时功耗，直接对照目标（后台 0.8~1.5%/h、前台开可视化 3~4.5%/h）。
 */
class PowerOverlayService : Service() {

    companion object {
        /** 供开发者工具开关回显当前是否在运行 */
        @Volatile var isRunning = false
    }

    private lateinit var windowManager: WindowManager
    private lateinit var overlayView: LinearLayout
    private lateinit var params: WindowManager.LayoutParams

    private lateinit var tvCurrent: TextView
    private lateinit var tvLevel: TextView
    private lateinit var tvCpu: TextView
    private lateinit var tvMem: TextView

    private val handler = Handler(Looper.getMainLooper())

    // 掉电速率估算：记录起始电量与时刻，按监测窗口推算 %/h
    private var baseLevel = -1
    private var baseTime = 0L
    private var lastAppCpu = -1L
    private var lastSampleMs = 0L

    private val tick = object : Runnable {
        override fun run() {
            sample()
            handler.postDelayed(this, 1000)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        buildOverlay()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // 权限兜底：未授予悬浮窗权限时引导去设置页（SYSTEM_ALERT_WINDOW）
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
            try {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: Exception) { }
            stopSelf()
            return START_NOT_STICKY
        }
        if (!::overlayView.isInitialized) buildOverlay()
        if (overlayView.parent == null) {
            try { windowManager.addView(overlayView, params) } catch (_: Exception) { }
        }
        baseLevel = readLevel()
        baseTime = System.currentTimeMillis()
        handler.removeCallbacks(tick)
        handler.postDelayed(tick, 500)
        isRunning = true
        return START_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        isRunning = false
        handler.removeCallbacks(tick)
        if (::overlayView.isInitialized && overlayView.parent != null) {
            try { windowManager.removeView(overlayView) } catch (_: Exception) { }
        }
    }

    private fun buildOverlay() {
        val ctx = this
        overlayView = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (12 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad, pad, pad)
            val bg = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 18f * resources.displayMetrics.density
                setColor(ContextCompat.getColor(this@PowerOverlayService, R.color.overlay_scrim_deep))
                setStroke((1.2f * resources.displayMetrics.density).toInt(), ContextCompat.getColor(this@PowerOverlayService, R.color.overlay_hairline))
            }
            background = bg
        }

        // 标题栏（拖动区）+ 关闭按钮
        val titleRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
        }
        val title = TextView(ctx).apply {
            text = "功耗监测"
            textSize = 12f
            setTextColor(Color.WHITE)
            setTypeface(null, android.graphics.Typeface.BOLD)
        }
        val close = TextView(ctx).apply {
            text = "✕"
            textSize = 16f
            setTextColor(Color.WHITE)
            setTypeface(null, android.graphics.Typeface.BOLD)
            val s = (18 * resources.displayMetrics.density).toInt()
            layoutParams = LinearLayout.LayoutParams(s, s).apply { gravity = android.view.Gravity.END }
            setPadding(8, 4, 8, 4)
            setOnClickListener { stopSelf() }
        }
        titleRow.addView(title, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        titleRow.addView(close)
        overlayView.addView(titleRow)

        tvCurrent = metricLine("电流 -- mA")
        tvLevel = metricLine("电量 --")
        tvCpu = metricLine("CPU --")
        tvMem = metricLine("内存 -- MB")
        overlayView.addView(tvCurrent)
        overlayView.addView(tvLevel)
        overlayView.addView(tvCpu)
        overlayView.addView(tvMem)

        val hint = TextView(ctx).apply {
            text = "拖动移动 · 点 × 关闭"
            textSize = 10f
            setTextColor(ContextCompat.getColor(this@PowerOverlayService, R.color.overlay_text_muted))
            val m = (6 * resources.displayMetrics.density).toInt()
            setPadding(0, m, 0, 0)
        }
        overlayView.addView(hint)

        params = WindowManager.LayoutParams().apply {
            width = WindowManager.LayoutParams.WRAP_CONTENT
            height = WindowManager.LayoutParams.WRAP_CONTENT
            type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
            format = android.graphics.PixelFormat.TRANSLUCENT
            gravity = Gravity.TOP or Gravity.START
            x = (18 * resources.displayMetrics.density).toInt()
            y = (160 * resources.displayMetrics.density).toInt()
        }

        // 拖动：在卡片上按下拖动移动窗口（关闭按钮单独消费点击）
        overlayView.setOnTouchListener(object : android.view.View.OnTouchListener {
            private var downX = 0f
            private var downY = 0f
            private var startX = 0
            private var startY = 0
            private var moved = false
            override fun onTouch(v: android.view.View?, ev: MotionEvent): Boolean {
                when (ev.action) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = ev.rawX
                        downY = ev.rawY
                        startX = params.x
                        startY = params.y
                        moved = false
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = (ev.rawX - downX).toInt()
                        val dy = (ev.rawY - downY).toInt()
                        if (abs(dx) > 4 || abs(dy) > 4) moved = true
                        params.x = startX + dx
                        params.y = startY + dy
                        try { windowManager.updateViewLayout(overlayView, params) } catch (_: Exception) { }
                        return true
                    }
                    MotionEvent.ACTION_UP -> return true
                }
                return false
            }
        })
    }

    private fun metricLine(text: String): TextView {
        return TextView(this).apply {
            this.text = text
            textSize = 12f
            setTextColor(ContextCompat.getColor(this@PowerOverlayService, R.color.overlay_text_primary))
            val m = (3 * resources.displayMetrics.density).toInt()
            setPadding(0, m, 0, m)
        }
    }

    private fun readLevel(): Int {
        val bm = getSystemService(BATTERY_SERVICE) as BatteryManager
        val i = applicationContext.registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = i?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = i?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        return if (level >= 0 && scale > 0) level * 100 / scale else -1
    }

    private fun sample() {
        if (!::overlayView.isInitialized) return
        val bm = getSystemService(BATTERY_SERVICE) as BatteryManager
        val rawUa = runCatching { bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW) }.getOrDefault(Int.MIN_VALUE)
        val curText = if (rawUa != Int.MIN_VALUE && rawUa != 0) {
            val mA = rawUa / 1000f
            // 放电电流为正值展示（便于读数），充电时标注「充」
            val status = (applicationContext.registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                ?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1)
            val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
            String.format("电流 %.0f mA%s", abs(mA), if (charging) " ·充" else "")
        } else "电流 N/A"

        val level = readLevel()
        // 掉电速率估算（%/h）= 监测窗口内掉电百分比 / 分钟 * 60
        val now = System.currentTimeMillis()
        val perHour = if (baseLevel >= 0 && level >= 0 && level < baseLevel) {
            val dropped = baseLevel - level
            val min = ((now - baseTime) / 60000.0).coerceAtLeast(0.05)
            dropped / min * 60.0
        } else -1.0
        val levelText = buildString {
            append("电量 ")
            append(if (level >= 0) "$level%" else "--")
            if (perHour > 0) append(String.format(" · ≈%.1f%%/h", perHour))
            else if (baseTime > 0) append(" · 监测中")
        }

        // 应用 CPU 占用（3 样本滑动平均，与开发者工具同算法）
        val now2 = System.currentTimeMillis()
        val app = readAppCpu()
        val memMb = readAppMemoryMb()
        val cpuText = if (lastAppCpu >= 0 && lastSampleMs > 0) {
            val dt = (now2 - lastSampleMs).coerceAtLeast(1)
            val clk = try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP)
                    android.system.Os.sysconf(android.system.OsConstants._SC_CLK_TCK).toInt() else 100
            } catch (_: Throwable) { 100 }
            val interval = clk * dt / 1000.0
            val pct = if (interval > 0) (app - lastAppCpu) / interval * 100.0 else 0.0
            String.format("CPU %.1f%%", pct.coerceIn(0.0, 100.0))
        } else "CPU --"
        lastAppCpu = app
        lastSampleMs = now2

        tvCurrent.text = curText
        tvLevel.text = levelText
        tvCpu.text = cpuText
        tvMem.text = if (memMb > 0f) String.format("内存 %.0f MB", memMb) else "内存 --"
    }

    private fun readAppMemoryMb(): Float {
        val am = getSystemService(ACTIVITY_SERVICE) as? android.app.ActivityManager ?: return -1f
        return runCatching {
            am.getProcessMemoryInfo(intArrayOf(android.os.Process.myPid())).firstOrNull()?.totalPss ?: 0
        }.getOrDefault(0) / 1024f
    }

    private fun readAppCpu(): Long {
        return runCatching {
            val raw = java.io.File("/proc/self/stat").readText()
            val idx = raw.lastIndexOf(')')
            val parts = raw.substring(idx + 1).trim().split(Regex("\\s+"))
            (parts.getOrNull(11)?.toLongOrNull() ?: 0L) + (parts.getOrNull(12)?.toLongOrNull() ?: 0L)
        }.getOrDefault(0L)
    }
}
