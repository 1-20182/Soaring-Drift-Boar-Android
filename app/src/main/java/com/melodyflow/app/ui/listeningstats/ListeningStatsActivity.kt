package com.melodyflow.app.ui.listeningstats

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.melodyflow.app.db.MusicDatabase
import com.melodyflow.app.util.BackgroundManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Calendar
import com.melodyflow.app.R

/**
 * 听歌统计 — 每日/每周/每月/每年四维统计 + 音乐人格推断。
 *
 * ponytail: 复用 ListeningLogDao 已有查询，不新增 DAO 方法。
 * UI 用 ScrollView + LinearLayout 程序化构建卡片，避免引入 ViewPager2 + 多 Fragment 的复杂度。
 * 单 Activity 承载 5 屏内容（总览/人格/排行/趋势/品味），顶部 4 Tab 切换时间维度。
 */
class ListeningStatsActivity : AppCompatActivity() {

    private val db by lazy { MusicDatabase.getInstance(applicationContext) }
    private var currentPeriod = ListeningStatsData.PERIOD_WEEK
    private var topBarId: Int = 0

    private lateinit var scrollContainer: LinearLayout
    private lateinit var tabButtons: List<View>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT

        val root = buildRootLayout()
        setContentView(root)

        setupWindowInsets()
        loadData(currentPeriod)
    }

    override fun onResume() {
        super.onResume()
        BackgroundManager.applyIfPending(this)
    }

    private fun setupWindowInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(android.R.id.content)) { _, insets ->
            val sysBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val topBar = findViewById<View>(topBarId)
            topBar?.setPadding(topBar.paddingLeft, sysBars.top, topBar.paddingRight, topBar.paddingBottom)
            insets
        }
    }

    private fun loadData(period: Int) {
        currentPeriod = period
        updateTabButtons(period)
        lifecycleScope.launch {
            val data = withContext(Dispatchers.IO) { queryStats(period) }
            renderStats(data)
        }
    }

    private suspend fun queryStats(period: Int): ListeningStatsData {
        val cal = Calendar.getInstance()
        val endTime = cal.timeInMillis
        cal.add(Calendar.DAY_OF_YEAR, when (period) {
            ListeningStatsData.PERIOD_DAY -> -1
            ListeningStatsData.PERIOD_WEEK -> -7
            ListeningStatsData.PERIOD_MONTH -> -30
            else -> -365
        })
        val startTime = cal.timeInMillis

        val logDao = db.listeningLogDao()
        val totalDurationMs = logDao.getTotalDuration(startTime)
        val totalPlays = logDao.getTotalPlayCount(startTime)
        val uniqueSongs = logDao.getUniqueSongCount(startTime)
        val uniqueArtists = logDao.getUniqueArtistCount(startTime)
        val topArtists = logDao.getTopArtistsByLog(startTime, 10)
        val dailyStats = logDao.getDailyStats(startTime, endTime)
        val hourRaw = logDao.getHourlyDistribution(startTime)
        val topSongs = logDao.getTopSongDetails(startTime, 20)

        val hourMap = hourRaw.associate { it.hour to it.playCount }
        val hourlyDistribution = (0..23).map { h -> com.melodyflow.app.db.HourPlayCount(h, hourMap[h] ?: 0) }
        val peakHour = hourlyDistribution.maxByOrNull { it.playCount }?.hour ?: 0

        val periodLabel = when (period) {
            ListeningStatsData.PERIOD_DAY -> "今日"
            ListeningStatsData.PERIOD_WEEK -> "本周"
            ListeningStatsData.PERIOD_MONTH -> "本月"
            else -> "本年"
        }

        return ListeningStatsData(
            periodIndex = period,
            periodLabel = periodLabel,
            totalDurationMs = totalDurationMs,
            totalPlays = totalPlays,
            uniqueSongs = uniqueSongs,
            uniqueArtists = uniqueArtists,
            topSongs = topSongs,
            topArtists = topArtists,
            dailyStats = dailyStats,
            hourlyDistribution = hourlyDistribution,
            peakHour = peakHour
        )
    }

    // ===== UI 构建 =====

    private fun buildRootLayout(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(getColor(R.color.mf_bg_light))
        }
        root.addView(buildTopBar())
        scrollContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(32))
        }
        val scrollView = ScrollView(this).apply { addView(scrollContainer) }
        root.addView(scrollView, LinearLayout.LayoutParams(-1, 0, 1f))
        return root
    }

    private fun buildTopBar(): View {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(getColor(R.color.mf_surface_container))
            setPadding(dp(16), dp(8), dp(16), dp(12))
        }
        topBarId = View.generateViewId()
        bar.id = topBarId
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val back = TextView(this).apply {
            text = "←"
            textSize = 22f
            setTextColor(getColor(R.color.mf_primary))
            setPadding(dp(8), dp(4), dp(16), dp(4))
            setOnClickListener { finish() }
        }
        val title = TextView(this).apply {
            text = "听歌统计"
            textSize = 20f
            setTextColor(getColor(R.color.mf_text_primary))
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }
        titleRow.addView(back)
        titleRow.addView(title)
        bar.addView(titleRow)

        val tabRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, 0)
        }
        val tabs = listOf("每日" to ListeningStatsData.PERIOD_DAY,
                          "每周" to ListeningStatsData.PERIOD_WEEK,
                          "每月" to ListeningStatsData.PERIOD_MONTH,
                          "每年" to ListeningStatsData.PERIOD_YEAR)
        tabButtons = tabs.map { (label, period) ->
            buildTabButton(label, period).also { tabRow.addView(it) }
        }
        bar.addView(tabRow)
        return bar
    }

    private fun buildTabButton(label: String, period: Int): View {
        val tv = TextView(this).apply {
            text = label
            textSize = 13f
            setPadding(dp(20), dp(8), dp(20), dp(8))
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setOnClickListener { loadData(period) }
            tag = period
        }
        return tv
    }

    private fun updateTabButtons(period: Int) {
        tabButtons.forEach { btn ->
            val tv = btn as TextView
            val isActive = tv.tag == period
            tv.background = if (isActive) {
                GradientDrawable().apply {
                    cornerRadius = dp(16).toFloat()
                    setColor(getColor(R.color.mf_primary))
                }
            } else null
            tv.setTextColor(if (isActive) Color.WHITE else getColor(R.color.mf_text_secondary))
        }
    }

    private fun renderStats(data: ListeningStatsData) {
        scrollContainer.removeAllViews()
        // ponytail: totalPlays=0 时不渲染人格卡——所有维度都是 0 会算出 "ISTC" 误导用户。
        // 改为显示空状态提示，引导用户先听完一首歌。
        if (data.totalPlays == 0) {
            scrollContainer.addView(buildEmptyStateCard("暂无听歌数据", "完整听完一首歌后，这里会显示你的音乐人格、听歌时长、排行和 24 小时分布"))
            return
        }
        scrollContainer.addView(buildPersonaHeroCard(data))
        scrollContainer.addView(buildGaugeGridCard(data))
        scrollContainer.addView(buildLineChartCard(data))
        scrollContainer.addView(buildTopSongsCard(data))
        scrollContainer.addView(buildHourlyCard(data))
    }

    private fun buildEmptyStateCard(title: String, desc: String): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = glassBg()
            setPadding(dp(24), dp(40), dp(24), dp(40))
            gravity = Gravity.CENTER
        }
        card.addView(TextView(this).apply {
            text = "♪"
            textSize = 48f
            setTextColor(getColor(R.color.mf_primary))
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(16))
        })
        card.addView(TextView(this).apply {
            text = title
            textSize = 18f
            setTextColor(getColor(R.color.mf_text_primary))
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(8))
        })
        card.addView(TextView(this).apply {
            text = desc
            textSize = 13f
            setTextColor(getColor(R.color.mf_text_tertiary))
            gravity = Gravity.CENTER
            setLineSpacing(dp(2).toFloat(), 1f)
        })
        return card
    }

    // ===== 卡片：人格 hero =====
    private fun buildPersonaHeroCard(data: ListeningStatsData): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = glassBg()
            setPadding(0, 0, 0, dp(18))
        }
        // 人格意象图
        val art = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            layoutParams = LinearLayout.LayoutParams(-1, dp(168))
        }
        try {
            val assetPath = ListeningStatsData.personaAsset(data.personalityCode)
            val ims = assets.open(assetPath)
            val drawable = android.graphics.drawable.Drawable.createFromStream(ims, null)
            ims.close()
            art.setImageDrawable(drawable)
        } catch (_: Exception) {
            art.setBackgroundColor(getColor(R.color.mf_primary))
        }
        card.addView(art)

        val inner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(4), dp(22), 0)
        }
        val badge = TextView(this).apply {
            text = "基于${data.periodLabel}听歌行为 · ${data.personalityCode}"
            textSize = 11f
            setTextColor(getColor(R.color.mf_primary))
            setPadding(dp(10), dp(4), dp(10), dp(4))
            background = GradientDrawable().apply {
                cornerRadius = dp(100).toFloat()
                setColor(getColor(R.color.mf_primary_container))
            }
        }
        val badgeRow = LinearLayout(this).apply { setPadding(0, dp(12), 0, dp(8)) }
        badgeRow.addView(badge)
        inner.addView(badgeRow)

        val title = TextView(this).apply {
            text = data.personalityTitle
            textSize = 30f
            setTextColor(getColor(R.color.mf_text_primary))
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, dp(6))
        }
        inner.addView(title)

        val desc = TextView(this).apply {
            text = data.personalityDescription
            textSize = 13f
            setTextColor(getColor(R.color.mf_text_secondary))
            setLineSpacing(dp(2).toFloat(), 1f)
            setPadding(0, 0, 0, dp(12))
        }
        inner.addView(desc)

        // 四维百分比条
        listOf(
            "E 探索" to data.explorationPct,
            "N 新声" to data.noveltyPct,
            "V 夜行" to data.vesperalPct,
            "R 循环" to data.repeatPct
        ).forEach { (label, pct) ->
            inner.addView(buildDimBar(label, pct))
        }
        card.addView(inner)
        return card
    }

    private fun buildDimBar(label: String, pct: Int): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(4))
        }
        val tv = TextView(this).apply {
            text = label
            textSize = 11f
            setTextColor(getColor(R.color.mf_text_secondary))
            layoutParams = LinearLayout.LayoutParams(dp(72), -2)
        }
        row.addView(tv)
        val track = View(this).apply {
            background = GradientDrawable().apply {
                cornerRadius = dp(4).toFloat()
                setColor(getColor(R.color.mf_outline_variant))
            }
            layoutParams = LinearLayout.LayoutParams(0, dp(8), 1f)
        }
        val fill = View(this).apply {
            background = GradientDrawable().apply {
                cornerRadius = dp(4).toFloat()
                setColor(getColor(R.color.mf_primary))
            }
        }
        val trackContainer = android.widget.FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(8), 1f)
            addView(track, android.widget.FrameLayout.LayoutParams(-1, -1))
            addView(fill, android.widget.FrameLayout.LayoutParams(0, -1).apply {
                val w = (resources.displayMetrics.widthPixels - dp(72) - dp(60)) * pct / 100
                this.width = w.coerceAtLeast(dp(2))
            })
        }
        row.addView(trackContainer)
        val pctTv = TextView(this).apply {
            text = "$pct%"
            textSize = 11f
            setTextColor(getColor(R.color.mf_primary))
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setPadding(dp(8), 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(dp(52), -2)
        }
        row.addView(pctTv)
        return row
    }

    // ===== 卡片：4 圆环仪表盘 =====
    private fun buildGaugeGridCard(data: ListeningStatsData): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = glassBg()
            setPadding(dp(12), dp(16), dp(12), dp(16))
            val lp = LinearLayout.LayoutParams(-1, -2)
            lp.topMargin = dp(12)
            layoutParams = lp
        }
        val grid = android.widget.GridLayout(this).apply {
            columnCount = 2
            rowCount = 2
            useDefaultMargins = true
        }
        data class Gauge(val label: String, val value: String, val startColor: Int, val endColor: Int)
        listOf(
            Gauge("累计时长", String.format("%.1fh", data.totalHours), getColor(R.color.champagne), getColor(R.color.chart_amber)),
            Gauge("播放次数", "${data.totalPlays}次", getColor(R.color.chart_green), getColor(R.color.mf_accent)),
            Gauge("独立歌曲", "${data.uniqueSongs}首", getColor(R.color.chart_cyan), getColor(R.color.mf_accent)),
            Gauge("独立歌手", "${data.uniqueArtists}位", getColor(R.color.mf_st_purple), getColor(R.color.astro_purple))
        ).forEach { g ->
            grid.addView(buildGauge(g.label, g.value, g.startColor, g.endColor))
        }
        card.addView(grid)
        return card
    }

    private fun buildGauge(label: String, value: String, startColor: Int, endColor: Int): View {
        val cell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = glassBg()
        }
        val labelTv = TextView(this).apply {
            text = label
            textSize = 10.5f
            setTextColor(getColor(R.color.mf_text_tertiary))
            setPadding(0, 0, 0, dp(8))
        }
        cell.addView(labelTv)
        // 简化版：用圆环 SVG 太复杂，用大数字+渐变色块代替
        val valueTv = TextView(this).apply {
            text = value
            textSize = 24f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(startColor)
            setPadding(0, 0, 0, dp(4))
        }
        cell.addView(valueTv)
        return cell
    }

    // ===== 卡片：折线趋势 =====
    private fun buildLineChartCard(data: ListeningStatsData): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = glassBg()
            setPadding(dp(16), dp(16), dp(16), dp(16))
            val lp = LinearLayout.LayoutParams(-1, -2)
            lp.topMargin = dp(12)
            layoutParams = lp
        }
        val title = TextView(this).apply {
            text = "每日听歌时长"
            textSize = 14f
            setTextColor(getColor(R.color.mf_text_primary))
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, dp(8))
        }
        card.addView(title)
        if (data.dailyStats.isEmpty()) {
            card.addView(TextView(this).apply {
                text = "暂无数据"
                textSize = 12f
                setTextColor(getColor(R.color.mf_text_tertiary))
            })
            return card
        }
        // 简化柱状图（避免手写 SVG path）
        val chart = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
            setPadding(0, dp(8), 0, dp(8))
            minimumHeight = dp(100)
        }
        val maxHours = data.dailyHours.maxOrNull() ?: 1f
        data.dailyHours.forEachIndexed { idx, hours ->
            val bar = View(this).apply {
                background = GradientDrawable().apply {
                    cornerRadius = dp(3).toFloat()
                    colors = intArrayOf(getColor(R.color.mf_primary), getColor(R.color.chart_pink))
                    orientation = GradientDrawable.Orientation.TOP_BOTTOM
                }
                layoutParams = LinearLayout.LayoutParams(0, ((hours / maxHours) * dp(80)).toInt().coerceAtLeast(dp(2)), 1f).apply {
                    marginEnd = dp(2)
                }
            }
            chart.addView(bar)
        }
        card.addView(chart)
        val insight = TextView(this).apply {
            val avg = String.format("%.1f", data.dailyAvgHours)
            val peak = String.format("%.1f", data.dailyPeakHours)
            text = "日均 $avg h · 峰值 $peak h"
            textSize = 11f
            setTextColor(getColor(R.color.mf_text_tertiary))
            setPadding(0, dp(8), 0, 0)
        }
        card.addView(insight)
        return card
    }

    // ===== 卡片：Top 歌曲 =====
    private fun buildTopSongsCard(data: ListeningStatsData): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = glassBg()
            setPadding(dp(16), dp(16), dp(16), dp(16))
            val lp = LinearLayout.LayoutParams(-1, -2)
            lp.topMargin = dp(12)
            layoutParams = lp
        }
        val title = TextView(this).apply {
            text = "歌曲排行"
            textSize = 14f
            setTextColor(getColor(R.color.mf_text_primary))
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, dp(8))
        }
        card.addView(title)
        if (data.topSongs.isEmpty()) {
            card.addView(TextView(this).apply {
                text = "暂无数据"
                textSize = 12f
                setTextColor(getColor(R.color.mf_text_tertiary))
            })
            return card
        }
        data.topSongs.take(10).forEachIndexed { idx, song ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(8), 0, dp(8))
            }
            val rank = TextView(this).apply {
                text = "${idx + 1}"
                textSize = 14f
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                setTextColor(if (idx < 3) getColor(R.color.chart_pink) else getColor(R.color.mf_text_tertiary))
                layoutParams = LinearLayout.LayoutParams(dp(28), -2)
            }
            row.addView(rank)
            val info = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            }
            info.addView(TextView(this).apply {
                text = song.songName
                textSize = 13f
                setTextColor(getColor(R.color.mf_text_primary))
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            })
            info.addView(TextView(this).apply {
                text = song.artist
                textSize = 11f
                setTextColor(getColor(R.color.mf_text_tertiary))
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            })
            row.addView(info)
            row.addView(TextView(this).apply {
                text = "${song.playCount}次"
                textSize = 11f
                setTextColor(getColor(R.color.mf_primary))
                typeface = android.graphics.Typeface.DEFAULT_BOLD
            })
            card.addView(row)
            if (idx < 9 && idx < data.topSongs.size - 1) {
                card.addView(View(this).apply {
                    setBackgroundColor(getColor(R.color.mf_outline_variant))
                    layoutParams = LinearLayout.LayoutParams(-1, 1)
                })
            }
        }
        return card
    }

    // ===== 卡片：24 小时分布 =====
    private fun buildHourlyCard(data: ListeningStatsData): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = glassBg()
            setPadding(dp(16), dp(16), dp(16), dp(16))
            val lp = LinearLayout.LayoutParams(-1, -2)
            lp.topMargin = dp(12)
            layoutParams = lp
        }
        val title = TextView(this).apply {
            text = "24 小时分布"
            textSize = 14f
            setTextColor(getColor(R.color.mf_text_primary))
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, dp(8))
        }
        card.addView(title)
        val chart = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
            setPadding(0, dp(8), 0, dp(8))
            minimumHeight = dp(80)
        }
        val maxCount = data.hourlyDistribution.maxOfOrNull { it.playCount } ?: 0
        data.hourlyDistribution.forEach { h ->
            val bar = View(this).apply {
                background = GradientDrawable().apply {
                    cornerRadius = dp(2).toFloat()
                    setColor(if (h.hour == data.peakHour) getColor(R.color.chart_pink) else getColor(R.color.mf_primary))
                }
                layoutParams = LinearLayout.LayoutParams(0, ((h.playCount.toFloat() / maxCount.coerceAtLeast(1)) * dp(60)).toInt().coerceAtLeast(dp(2)), 1f)
            }
            chart.addView(bar)
        }
        card.addView(chart)
        val insight = TextView(this).apply {
            // ponytail: totalPlays=0 时不显示误导性的"夜猫子型"，改为暂无数据提示
            if (data.totalPlays == 0) {
                text = "暂无听歌数据，完整听完一首歌后查看"
            } else {
                val peakLabel = String.format("%02d:00", data.peakHour)
                val mood = if (data.isNightOwl) "夜猫子型" else "白日型"
                text = "高峰时段 $peakLabel · $mood"
            }
            textSize = 11f
            setTextColor(getColor(R.color.mf_text_tertiary))
            setPadding(0, dp(8), 0, 0)
        }
        card.addView(insight)
        return card
    }

    // ===== 工具 =====
    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    private fun glassBg(): GradientDrawable = GradientDrawable().apply {
        cornerRadius = dp(20).toFloat()
        setColor(Color.argb(220, 255, 255, 255))
        setStroke(1, Color.argb(25, 103, 80, 164))
    }
}
