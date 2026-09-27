package com.melodyflow.app.ui

import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.melodyflow.app.R
import com.melodyflow.app.data.NeteaseAuthManager
import com.melodyflow.app.data.QqAuthManager
import com.melodyflow.app.databinding.ActivitySoundTrailBinding
import com.melodyflow.app.db.HourPlayCount
import com.melodyflow.app.db.MusicDatabase
import com.melodyflow.app.ui.soundtrail.SoundTrailAdapter
import com.melodyflow.app.ui.soundtrail.SoundTrailData
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Calendar

/**
 * SoundTrail — Spotify-Wrapped-style listening stats report.
 *
 * Renders 11 stat cards as a vertical waterfall (RecyclerView + LinearLayoutManager)
 * for a long, scrollable experience. Full-screen immersive: transparent status bar,
 * edge-to-edge layout, with the floating top bar (back + period selector) padded
 * below the status bar. The period selector (week / month / year) is always visible
 * and re-queries Room on tap.
 */
class SoundTrailActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySoundTrailBinding
    private lateinit var adapter: SoundTrailAdapter
    private var currentPeriod = SoundTrailData.PERIOD_YEAR
    private val db by lazy { MusicDatabase.getInstance(applicationContext) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Full-screen immersive: draw content under the status bar.
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT

        binding = ActivitySoundTrailBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupWindowInsets()
        setupRecyclerView()
        setupPeriodSelector()
        binding.btnBack.setOnClickListener { finish() }
        binding.btnHeatmap.setOnClickListener {
            startActivity(Intent(this, HeatmapActivity::class.java))
        }
        loadData(currentPeriod)
    }

    /** Pads the floating top bar down by the status bar height so it clears the cutout. */
    private fun setupWindowInsets() {
        // ponytail: the top bar LinearLayout has no ID in the layout, so reach it via
        // btnBack.parent. Ceiling: if the layout restructures btnBack out of the top bar,
        // this no-ops (null guard) instead of crashing. Upgrade path: give the top bar an ID.
        val topBar = binding.btnBack.parent as? View ?: return
        val baseTop = topBar.paddingTop
        val padLeft = topBar.paddingLeft
        val padRight = topBar.paddingRight
        val padBottom = topBar.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            topBar.setPadding(padLeft, baseTop + bars.top, padRight, padBottom)
            insets
        }
    }

    private fun setupRecyclerView() {
        // ponytail: adapter takes the report data at construction (spec contract); real data
        // arrives async via updateData below. Empty seed keeps the 11 cards bound safely
        // (all views guard empty lists) until loadData() refreshes them.
        adapter = SoundTrailAdapter(seedData())
        binding.recyclerView.layoutManager = LinearLayoutManager(this)
        binding.recyclerView.addItemDecoration(CardSpacingDecoration())
        binding.recyclerView.adapter = adapter
    }

    private fun seedData() = SoundTrailData(
        totalDurationMs = 0L, totalSongs = 0, totalPlays = 0, totalArtists = 0,
        topArtist = null, top5Artists = emptyList(), top5Songs = emptyList(),
        hourlyDistribution = emptyList(), dailyStats = emptyList(),
        sourceDistribution = emptyList(), peakHour = 0, periodLabel = "",
        periodIndex = currentPeriod, userName = resolveUserName()
    )

    private fun setupPeriodSelector() {
        binding.btnPeriodWeek.setOnClickListener {
            if (currentPeriod != SoundTrailData.PERIOD_WEEK) loadData(SoundTrailData.PERIOD_WEEK)
        }
        binding.btnPeriodMonth.setOnClickListener {
            if (currentPeriod != SoundTrailData.PERIOD_MONTH) loadData(SoundTrailData.PERIOD_MONTH)
        }
        binding.btnPeriodYear.setOnClickListener {
            if (currentPeriod != SoundTrailData.PERIOD_YEAR) loadData(SoundTrailData.PERIOD_YEAR)
        }
    }

    /** Active = accent fill + dark text; inactive = transparent + muted text. */
    private fun updatePeriodButtons(period: Int) {
        val accent = getColor(R.color.mf_st_cyan)
        val activeText = getColor(R.color.mf_bg_dark)
        val inactiveText = getColor(R.color.overlay_text_soft)
        val radius = 16 * resources.displayMetrics.density

        fun apply(view: View, isActive: Boolean) {
            view.background = if (isActive) {
                GradientDrawable().apply { cornerRadius = radius; setColor(accent) }
            } else null
            (view as? android.widget.TextView)?.setTextColor(if (isActive) activeText else inactiveText)
        }

        apply(binding.btnPeriodWeek, period == SoundTrailData.PERIOD_WEEK)
        apply(binding.btnPeriodMonth, period == SoundTrailData.PERIOD_MONTH)
        apply(binding.btnPeriodYear, period == SoundTrailData.PERIOD_YEAR)
    }

    /**
     * Queries Room for the selected [period] and pushes the assembled [SoundTrailData]
     * to the adapter.
     *
     * ponytail: reuses the dedicated V4 report queries already on ListeningLogDao
     * (getTotalDuration / getTopArtistsByLog / getDailyStats / getHourlyDistribution /
     * getTopSongDetails / counts) instead of pulling every log row and aggregating in
     * Kotlin — SQL does the grouping, less code, less memory.
     *
     * ponytail: source distribution comes from play_history, not listening_logs —
     * the listening_logs schema has no source column. Ceiling: the two tables are
     * populated independently, so source counts may not line up 1:1 with log counts;
     * upgrade path is a source column on listening_logs.
     */
    private fun loadData(period: Int) {
        currentPeriod = period
        updatePeriodButtons(period)
        lifecycleScope.launch {
            val data = withContext(Dispatchers.IO) {
                val cal = Calendar.getInstance()
                val endTime = cal.timeInMillis
                cal.add(Calendar.DAY_OF_YEAR, when (period) {
                    SoundTrailData.PERIOD_WEEK -> -7
                    SoundTrailData.PERIOD_MONTH -> -30
                    else -> -365
                })
                val startTime = cal.timeInMillis

                val logDao = db.listeningLogDao()
                val playDao = db.playHistoryDao()

                val totalDurationMs = logDao.getTotalDuration(startTime)
                val totalSongs = logDao.getUniqueSongCount(startTime)
                val totalPlays = logDao.getTotalPlayCount(startTime)
                val totalArtists = logDao.getUniqueArtistCount(startTime)
                val topArtists = logDao.getTopArtistsByLog(startTime, 5)
                val dailyStats = logDao.getDailyStats(startTime, endTime)
                val hourRaw = logDao.getHourlyDistribution(startTime)
                val topSongs = logDao.getTopSongDetails(startTime, 5)
                val sourceDistribution = playDao.getSourceDistribution(startTime)

                // Expand sparse per-hour rows into a full 24-entry list; peak = busiest hour.
                val hourMap = hourRaw.associate { it.hour to it.playCount }
                val hourlyDistribution = (0..23).map { h -> HourPlayCount(h, hourMap[h] ?: 0) }
                val peakHour = hourlyDistribution.maxByOrNull { it.playCount }?.hour ?: 0

                // ponytail: year label is hardcoded "2026"; won't roll over on Jan 1 2027.
                // Ceiling: stale year string next year. Upgrade path: Calendar.get(Calendar.YEAR).
                val periodLabel = when (period) {
                    SoundTrailData.PERIOD_WEEK -> "本周"
                    SoundTrailData.PERIOD_MONTH -> "本月"
                    else -> "2026"
                }

                SoundTrailData(
                    totalDurationMs = totalDurationMs,
                    totalSongs = totalSongs,
                    totalPlays = totalPlays,
                    totalArtists = totalArtists,
                    topArtist = topArtists.firstOrNull(),
                    top5Artists = topArtists,
                    top5Songs = topSongs,
                    hourlyDistribution = hourlyDistribution,
                    dailyStats = dailyStats,
                    sourceDistribution = sourceDistribution,
                    peakHour = peakHour,
                    periodLabel = periodLabel,
                    periodIndex = period,
                    userName = resolveUserName()
                )
            }
            // lifecycleScope.launch defaults to Main — safe to touch the adapter here.
            adapter.updateData(data)
        }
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

    /** Resolves the display name from whichever music service is logged in. */
    private fun resolveUserName(): String {
        return if (NeteaseAuthManager.isLoggedIn()) {
            NeteaseAuthManager.getNickname().ifBlank { "网易云用户" }
        } else if (QqAuthManager.isLoggedIn()) {
            QqAuthManager.getNickname()
                .takeIf { it.isNotBlank() && it != "QQ音乐用户" } ?: "QQ音乐用户"
        } else {
            "游客"
        }
    }

    /** 16dp horizontal margins + 12dp vertical gap between adjacent cards. */
    private inner class CardSpacingDecoration : RecyclerView.ItemDecoration() {
        private val hMargin = (16 * resources.displayMetrics.density).toInt()
        private val vSpacing = (12 * resources.displayMetrics.density).toInt()

        override fun getItemOffsets(
            outRect: Rect,
            view: View,
            parent: RecyclerView,
            state: RecyclerView.State
        ) {
            outRect.left = hMargin
            outRect.right = hMargin
            // Gap only *between* cards: skip the top of the first item (paddingTop already
            // reserves headroom) and never add trailing space (paddingBottom handles the tail).
            outRect.top = if (parent.getChildAdapterPosition(view) == 0) 0 else vSpacing
            outRect.bottom = 0
        }
    }
}
