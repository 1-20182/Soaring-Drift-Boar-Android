package com.melodyflow.app.ui

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.MotionEvent
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.melodyflow.app.MelodyFlowApp
import com.melodyflow.app.R
import com.melodyflow.app.databinding.ActivityHeatmapBinding
import com.melodyflow.app.db.MusicDatabase
import com.melodyflow.app.ui.view.HeatmapView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * ponytail: 听歌热力图。过去 365 天 ListeningLog 数据按日聚合，渲染 GitHub 风格 53×7 网格。
 * 统计活跃天数 / 总时长 / 最长连续天数。点击格子弹当日详情。
 *
 * 天花板：固定 365 天窗口，不跨多年度；升级路径：年度切换 + 可缩放。
 */
class HeatmapActivity : AppCompatActivity() {

    private lateinit var binding: ActivityHeatmapBinding
    private val db by lazy { MusicDatabase.getInstance(applicationContext) }
    private val dateFmt = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityHeatmapBinding.inflate(layoutInflater)
        setContentView(binding.root)
        window.statusBarColor = Color.TRANSPARENT

        binding.btnBack.setOnClickListener { finish() }
        loadData()
    }

    private fun loadData() {
        lifecycleScope.launch {
            val now = System.currentTimeMillis()
            val since = now - TimeUnit.DAYS.toMillis(365)
            val dailyStats = withContext(Dispatchers.IO) {
                db.listeningLogDao().getDailyStats(since, now)
            }
            render(dailyStats)
        }
    }

    private fun render(dailyStats: List<com.melodyflow.app.db.DailyListenStat>) {
        // ponytail: date="yyyy-MM-dd" → DayStat(dayOfWeek 0=周一..6=周日, weekIndex 0..52)
        val durationByDate = dailyStats.associateBy { it.date }
        val cal = Calendar.getInstance()
        // 起点：365 天前的周一（让网格左上角对齐周一）
        cal.add(Calendar.DAY_OF_YEAR, -364)
        // ponytail: 回退到本周周一，确保第 0 列是完整一周
        while (cal.get(Calendar.DAY_OF_WEEK) != Calendar.MONDAY) {
            cal.add(Calendar.DAY_OF_YEAR, -1)
        }
        val startCal = cal.clone() as Calendar

        val dayStats = mutableListOf<HeatmapView.DayStat>()
        var activeDays = 0
        var totalMs = 0L
        var maxStreak = 0
        var currentStreak = 0

        // ponytail: 遍历 53 周 × 7 天
        for (week in 0..52) {
            for (dow in 0..6) {
                val dayCal = (startCal.clone() as Calendar).apply {
                    add(Calendar.DAY_OF_YEAR, week * 7 + dow)
                }
                val dateStr = dateFmt.format(dayCal.time)
                val duration = durationByDate[dateStr]?.totalDuration ?: 0L
                // ponytail: 未来日期不绘制
                if (dayCal.timeInMillis > System.currentTimeMillis()) continue
                dayStats.add(HeatmapView.DayStat(dateStr, duration, dow, week))
                if (duration > 0) {
                    activeDays++
                    totalMs += duration
                    currentStreak++
                    if (currentStreak > maxStreak) maxStreak = currentStreak
                } else {
                    currentStreak = 0
                }
            }
        }

        binding.heatmapView.setStats(dayStats)
        binding.textTotalDays.text = activeDays.toString()
        binding.textTotalHours.text = "${totalMs / 3_600_000}h"
        binding.textStreak.text = maxStreak.toString()

        // ponytail: 点击格子弹详情——onTouchEvent 直接命中检测，省去 GestureDetector
        binding.heatmapView.setOnTouchListener { v, ev ->
            if (ev.action == MotionEvent.ACTION_UP) {
                val hit = (v as HeatmapView).hitTest(ev.x, ev.y)
                if (hit != null) Toast.makeText(this, hit, Toast.LENGTH_SHORT).show()
            }
            false
        }
    }
}
