package com.melodyflow.app.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.appcompat.app.AppCompatActivity
import com.melodyflow.app.R
import com.melodyflow.app.util.BackgroundManager
import com.melodyflow.app.ui.view.PowerSparkView
import java.io.BufferedReader

/**
 * 开发者工具 · 轻量功耗监视器。
 * 零外部依赖：用系统 [BatteryManager] 读取实时电流/电量/温度/电压，
 * 用 /proc/stat 与 /proc/self/stat 计算系统与本应用 CPU 占用，1Hz 采样刷新。
 */
class DeveloperToolsActivity : AppCompatActivity() {

    private lateinit var tvCurrent: android.widget.TextView
    private lateinit var tvCurrentState: android.widget.TextView
    private lateinit var tvLevel: android.widget.TextView
    private lateinit var tvTemp: android.widget.TextView
    private lateinit var tvVoltage: android.widget.TextView
    private lateinit var tvHealth: android.widget.TextView
    private lateinit var tvSysCpu: android.widget.TextView
    private lateinit var tvAppCpu: android.widget.TextView
    private lateinit var spark: PowerSparkView

    private val handler = Handler(Looper.getMainLooper())
    private var charging = false

    // CPU 采样缓存
    private var lastAppCpu = -1L
    private var lastSampleMs = 0L
    private val appPctHistory = mutableListOf<Double>()

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, intent: Intent?) {
            if (intent == null) return
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
            val pct = if (level >= 0 && scale > 0) (level * 100 / scale) else -1
            val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                    status == BatteryManager.BATTERY_STATUS_FULL
            val temp = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1) // 0.1 °C
            val volt = intent.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1) // mV
            val health = intent.getIntExtra(BatteryManager.EXTRA_HEALTH, -1)
            tvLevel.text = if (pct >= 0) "$pct%" else "--"
            tvTemp.text = if (temp > 0) String.format("%.1f℃", temp / 10f) else "--"
            tvVoltage.text = if (volt > 0) String.format("%.2fV", volt / 1000f) else "--"
            tvHealth.text = healthText(health)
            tvCurrentState.text = when {
                charging -> "充电中（电流为正）"
                else -> "放电中（电流为负）"
            }
        }
    }

    private val tick = object : Runnable {
        override fun run() {
            samplePower()
            handler.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_developer_tools)
        BackgroundManager.applyToActivity(this)

        val toolbar = findViewById<com.google.android.material.appbar.MaterialToolbar>(R.id.toolbar)
        toolbar.setNavigationOnClickListener { finish() }

        tvCurrent = findViewById(R.id.tvCurrent)
        tvCurrentState = findViewById(R.id.tvCurrentState)
        tvLevel = findViewById(R.id.tvLevel)
        tvTemp = findViewById(R.id.tvTemp)
        tvVoltage = findViewById(R.id.tvVoltage)
        tvHealth = findViewById(R.id.tvHealth)
        tvSysCpu = findViewById(R.id.tvSysCpu)
        tvAppCpu = findViewById(R.id.tvAppCpu)
        spark = findViewById(R.id.spark)

        // 悬浮功耗窗开关：启动/停止 PowerOverlayService（TYPE_APPLICATION_OVERLAY 浮在所有界面上）
        val swOverlay = findViewById<com.google.android.material.materialswitch.MaterialSwitch>(R.id.swOverlay)
        swOverlay.isChecked = PowerOverlayService.isRunning
        swOverlay.setOnCheckedChangeListener { _, on ->
            val intent = Intent(this, PowerOverlayService::class.java)
            if (on) {
                // Android 6+ 需 SYSTEM_ALERT_WINDOW 权限；服务内部会引导授权，未授予则不显示
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !android.provider.Settings.canDrawOverlays(this)) {
                    try {
                        startActivity(Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    } catch (_: Exception) { }
                    swOverlay.isChecked = false
                    return@setOnCheckedChangeListener
                }
                startService(intent)
            } else {
                stopService(intent)
            }
        }

        registerReceiver(batteryReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    }

    override fun onResume() {
        super.onResume()
        // 立即采一次，再每 1 秒刷新
        samplePower()
        handler.postDelayed(tick, 1000)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(tick)
    }

    override fun onDestroy() {
        super.onDestroy()
        runCatching { unregisterReceiver(batteryReceiver) }
        handler.removeCallbacks(tick)
    }

    private fun samplePower() {
        val bm = getSystemService(BATTERY_SERVICE) as BatteryManager
        val rawUa = runCatching { bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW) }.getOrDefault(Int.MIN_VALUE)
        if (rawUa != Int.MIN_VALUE && rawUa != 0) {
            val mA = rawUa / 1000f
            tvCurrent.text = String.format("%.0f", Math.abs(mA))
            spark.push(Math.abs(mA))
        } else {
            // 设备不支持瞬时电流：用 BATTERY_PROPERTY_CHARGE_COUNTER / 电量差估算
            tvCurrent.text = "N/A"
        }
        sampleCpu()
    }

    private fun sampleCpu() {
        val now = System.currentTimeMillis()
        val app = readAppCpu()
        // /proc 全局文件（stat/loadavg/uptime）自 Android 8~11 起对应用 SELinux 禁读，
        // 系统级指标改用可稳定获取的应用内存 PSS（ActivityManager 公开 API）。
        val memMb = readAppMemoryMb()
        tvSysCpu.text = if (memMb > 0f) String.format("%.0f MB", memMb) else "--"
        if (lastAppCpu >= 0 && lastSampleMs > 0) {
            val dtMs = (now - lastSampleMs).coerceAtLeast(1)
            val clkTck = try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                    android.system.Os.sysconf(android.system.OsConstants._SC_CLK_TCK).toInt()
                } else 100
            } catch (_: Throwable) { 100 }
            val intervalTicks = clkTck * dtMs / 1000.0
            val appPct = if (intervalTicks > 0) (app - lastAppCpu) / intervalTicks * 100.0 else 0.0
            // 3 样本滑动平均：滤掉开页/切页瞬间的单核尖峰，读数更接近稳态
            appPctHistory.add(appPct.coerceIn(0.0, 100.0))
            if (appPctHistory.size > 3) appPctHistory.removeAt(0)
            tvAppCpu.text = String.format("%.1f%%", appPctHistory.average())
        }
        lastAppCpu = app
        lastSampleMs = now
    }

    private fun readAppMemoryMb(): Float {
        val am = getSystemService(ACTIVITY_SERVICE) as? android.app.ActivityManager ?: return -1f
        return runCatching {
            am.getProcessMemoryInfo(intArrayOf(android.os.Process.myPid()))
                .firstOrNull()?.totalPss ?: 0
        }.getOrDefault(0) / 1024f
    }

    private fun readAppCpu(): Long {
        return runCatching {
            val raw = java.io.File("/proc/self/stat").readText()
            val idx = raw.lastIndexOf(')')
            val parts = raw.substring(idx + 1).trim().split(Regex("\\s+"))
            // utime=parts[11], stime=parts[12]（相对 ')' 之后从 0 计）
            (parts.getOrNull(11)?.toLongOrNull() ?: 0L) + (parts.getOrNull(12)?.toLongOrNull() ?: 0L)
        }.getOrDefault(0L)
    }

    private fun healthText(health: Int): String = when (health) {
        BatteryManager.BATTERY_HEALTH_GOOD -> "良好"
        BatteryManager.BATTERY_HEALTH_OVERHEAT -> "过热"
        BatteryManager.BATTERY_HEALTH_DEAD -> "损坏"
        BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "过压"
        BatteryManager.BATTERY_HEALTH_COLD -> "过冷"
        else -> "未知"
    }
}
