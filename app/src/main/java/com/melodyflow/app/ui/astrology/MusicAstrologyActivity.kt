package com.melodyflow.app.ui.astrology

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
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
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Calendar
import androidx.core.content.ContextCompat
import com.melodyflow.app.R

/**
 * 音乐星座命盘 — 把听歌数据映射到占星体系。
 *
 * ponytail: 单 Activity 程序化构建，避免多 Fragment 复杂度。
 * 深空宇宙背景 + 金色星线 + 玻璃感卡片。
 */
class MusicAstrologyActivity : AppCompatActivity() {

    private val db by lazy { MusicDatabase.getInstance(applicationContext) }
    private var topBarId: Int = 0
    private lateinit var scrollContainer: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT

        val root = buildRootLayout()
        setContentView(root)
        setupWindowInsets()
        loadData()
    }

    override fun onResume() {
        super.onResume()
        BackgroundManager.applyIfPending(this)
    }

    private fun setupWindowInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(android.R.id.content)) { _, insets ->
            val sysBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val topBar = findViewById<View>(topBarId)
            topBar?.setPadding(topBar.paddingLeft, sysBars.top + dp(8), topBar.paddingRight, dp(12))
            insets
        }
    }

    private fun loadData() {
        lifecycleScope.launch {
            val data = withContext(Dispatchers.IO) { queryData() }
            renderData(data)
        }
    }

    private suspend fun queryData(): MusicAstrologyData {
        val cal = Calendar.getInstance()
        val endTime = cal.timeInMillis
        cal.add(Calendar.DAY_OF_YEAR, -30)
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

        return MusicAstrologyData(
            totalDurationMs = totalDurationMs,
            totalPlays = totalPlays,
            uniqueSongs = uniqueSongs,
            uniqueArtists = uniqueArtists,
            topArtists = topArtists,
            dailyStats = dailyStats,
            hourlyDistribution = hourlyDistribution,
            topSongs = topSongs,
            peakHour = peakHour
        )
    }

    // ===== UI 构建 =====

    private fun buildRootLayout(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.TRANSPARENT)
        }
        root.addView(buildTopBar())
        scrollContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(48))
        }
        val scrollView = ScrollView(this).apply { addView(scrollContainer) }
        root.addView(scrollView, LinearLayout.LayoutParams(-1, 0, 1f))
        return root
    }

    private fun buildTopBar(): View {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(ContextCompat.getColor(this@MusicAstrologyActivity, R.color.overlay_surface_dim))
            setPadding(dp(20), dp(8), dp(20), dp(12))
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
            setTextColor(getColor(R.color.champagne))
            setPadding(dp(8), dp(4), dp(16), dp(4))
            setOnClickListener { finish() }
        }
        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        titleCol.addView(TextView(this).apply {
            text = "MUSICAL ASTROLOGY"
            textSize = 9f
            setTextColor(getColor(R.color.champagne))
            letterSpacing = 0.3f
            typeface = Typeface.MONOSPACE
        })
        titleCol.addView(TextView(this).apply {
            text = "音乐星座命盘"
            textSize = 20f
            setTextColor(getColor(R.color.astro_gold_bright))
            typeface = Typeface.DEFAULT_BOLD
        })
        titleRow.addView(back)
        titleRow.addView(titleCol)
        bar.addView(titleRow)
        return bar
    }

    private fun renderData(data: MusicAstrologyData) {
        scrollContainer.removeAllViews()
        // ponytail: totalPlays=0 时所有宫位都是 0，三大星座会全部落到默认的处女座/天秤座——
        // 这不是真实的命盘，而是空数据派生出的误导性结果。改为显示空状态。
        if (data.totalPlays == 0) {
            scrollContainer.addView(buildEmptyStateCard())
            return
        }
        scrollContainer.addView(buildChartCard(data))
        scrollContainer.addView(buildTrinityCard(data))
        scrollContainer.addView(buildFortuneCard(data))
        scrollContainer.addView(buildHousesCard(data))
    }

    private fun buildEmptyStateCard(): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = glassCardBg()
            setPadding(dp(24), dp(48), dp(24), dp(48))
            gravity = Gravity.CENTER
        }
        card.addView(TextView(this).apply {
            text = "✦"
            textSize = 52f
            setTextColor(getColor(R.color.champagne))
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(20))
        })
        card.addView(TextView(this).apply {
            text = "星盘尚未点亮"
            textSize = 18f
            setTextColor(getColor(R.color.astro_gold_bright))
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(10))
        })
        card.addView(TextView(this).apply {
            text = "完整听完一首歌后，这里会生成你的音乐星座命盘——\n三大星座、12 宫位与今日运势"
            textSize = 12.5f
            setTextColor(getColor(R.color.astro_text_dim))
            gravity = Gravity.CENTER
            setLineSpacing(dp(3).toFloat(), 1f)
        })
        return card
    }

    // ===== 星盘卡 =====
    private fun buildChartCard(data: MusicAstrologyData): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = glassCardBg()
            setPadding(dp(20), dp(20), dp(20), dp(20))
        }
        val chartView = AstrologyChartView(this).apply {
            setData(data)
            layoutParams = LinearLayout.LayoutParams(-1, dp(320))
        }
        card.addView(chartView)

        // 上升星座信息条
        val ascBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(14))
            background = GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                setColor(Color.argb(15, 212, 168, 83))
                setStroke(1, Color.argb(80, 212, 168, 83))
            }
            val lp = LinearLayout.LayoutParams(-1, -2)
            lp.topMargin = dp(16)
            layoutParams = lp
        }
        // 星座符号圆
        val glyph = TextView(this).apply {
            text = data.ascendantZodiac.symbol
            textSize = 24f
            textAlignment = View.TEXT_ALIGNMENT_CENTER
            setTextColor(getColor(R.color.astro_bg_deep))
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                colors = intArrayOf(getColor(R.color.astro_gold_bright), getColor(R.color.champagne))
            }
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
        }
        ascBar.addView(glyph)
        val infoCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        infoCol.addView(TextView(this).apply {
            text = "ASCENDANT · 上升星座"
            textSize = 9f
            setTextColor(getColor(R.color.champagne))
            letterSpacing = 0.15f
            typeface = Typeface.MONOSPACE
        })
        infoCol.addView(TextView(this).apply {
            text = "${data.ascendantZodiac.displayName} · ${data.ascendantZodiac.trait}"
            textSize = 15f
            setTextColor(getColor(R.color.lga_text_primary))
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(2), 0, 0)
        })
        infoCol.addView(TextView(this).apply {
            text = "你的外在音乐表现倾向"
            textSize = 11f
            setTextColor(getColor(R.color.astro_text_dim))
            setPadding(0, dp(2), 0, 0)
        })
        ascBar.addView(infoCol)
        card.addView(ascBar)

        return card
    }

    // ===== 三大星座卡 =====
    private fun buildTrinityCard(data: MusicAstrologyData): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = glassCardBg()
            setPadding(dp(16), dp(20), dp(16), dp(20))
            val lp = LinearLayout.LayoutParams(-1, -2)
            lp.topMargin = dp(16)
            layoutParams = lp
        }
        card.addView(TextView(this).apply {
            text = "★ 三大星座 · The Trinity ★"
            textSize = 14f
            setTextColor(getColor(R.color.astro_gold_bright))
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            letterSpacing = 0.1f
        })
        card.addView(TextView(this).apply {
            text = "Sun 核心自我 · Moon 情绪本能 · Ascendant 外在表现"
            textSize = 10f
            setTextColor(getColor(R.color.astro_text_dim))
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, dp(16))
        })
        val grid = android.widget.GridLayout(this).apply {
            columnCount = 3
            rowCount = 1
            useDefaultMargins = true
        }
        // ponytail: Sun 推断基于探索+新声双维度，dataTag 显示这两个驱动维度
        grid.addView(buildTrinityCell("SUN · 太阳", data.sunZodiac, "探索 ${data.house1Exploration}% · 新声 ${data.house2Novelty}%", getColor(R.color.astro_gold_bright)))
        grid.addView(buildTrinityCell("MOON · 月亮", data.moonZodiac, "夜行 ${data.house3Vesperal}%", getColor(R.color.astro_purple)))
        grid.addView(buildTrinityCell("ASC · 上升", data.ascendantZodiac, "探索 ${data.house1Exploration}%", getColor(R.color.astro_cyan)))
        card.addView(grid)
        return card
    }

    private fun buildTrinityCell(role: String, zodiac: MusicAstrologyData.Zodiac, dataTag: String, color: Int): View {
        val cell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(14), dp(8), dp(14))
            background = GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                setColor(Color.argb(20, Color.red(color), Color.green(color), Color.blue(color)))
                setStroke(1, Color.argb(100, Color.red(color), Color.green(color), Color.blue(color)))
            }
        }
        cell.addView(TextView(this).apply {
            text = role
            textSize = 8.5f
            setTextColor(color)
            letterSpacing = 0.15f
            typeface = Typeface.MONOSPACE
        })
        cell.addView(TextView(this).apply {
            text = zodiac.symbol
            textSize = 30f
            setTextColor(color)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(6), 0, dp(4))
        })
        cell.addView(TextView(this).apply {
            text = zodiac.displayName
            textSize = 13f
            setTextColor(getColor(R.color.lga_text_primary))
            typeface = Typeface.DEFAULT_BOLD
        })
        cell.addView(TextView(this).apply {
            text = zodiac.trait
            textSize = 9.5f
            setTextColor(getColor(R.color.astro_text_dim))
            gravity = Gravity.CENTER
            setPadding(0, dp(2), 0, dp(6))
        })
        cell.addView(TextView(this).apply {
            text = dataTag
            textSize = 8f
            setTextColor(color)
            typeface = Typeface.MONOSPACE
            background = GradientDrawable().apply {
                cornerRadius = dp(100).toFloat()
                setColor(Color.argb(30, Color.red(color), Color.green(color), Color.blue(color)))
            }
            setPadding(dp(8), dp(2), dp(8), dp(2))
        })
        return cell
    }

    // ===== 每日运势卡 =====
    private fun buildFortuneCard(data: MusicAstrologyData): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = glassCardBg()
            setPadding(dp(20), dp(20), dp(20), dp(20))
            val lp = LinearLayout.LayoutParams(-1, -2)
            lp.topMargin = dp(16)
            layoutParams = lp
        }
        val epochDay = LocalDate.now().toEpochDay()
        val fortune = data.dailyFortune(epochDay)

        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(TextView(this).apply {
            text = "今日音乐运势"
            textSize = 16f
            setTextColor(getColor(R.color.astro_gold_bright))
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        })
        head.addView(TextView(this).apply {
            text = LocalDate.now().toString()
            textSize = 10f
            setTextColor(getColor(R.color.astro_text_dim))
            typeface = Typeface.MONOSPACE
        })
        card.addView(head)

        // 星星
        val starRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, dp(10))
        }
        val stars = "★".repeat(fortune.stars) + "☆".repeat(5 - fortune.stars)
        starRow.addView(TextView(this).apply {
            text = stars
            textSize = 16f
            setTextColor(getColor(R.color.champagne))
        })
        starRow.addView(TextView(this).apply {
            text = "  ${fortune.score}分"
            textSize = 11f
            setTextColor(getColor(R.color.champagne))
            typeface = Typeface.MONOSPACE
        })
        card.addView(starRow)

        card.addView(TextView(this).apply {
            text = fortune.text
            textSize = 13f
            setTextColor(getColor(R.color.astro_text_body))
            setLineSpacing(dp(3).toFloat(), 1f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.ITALIC)
        })

        // 标签流
        val tagRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(12), 0, 0)
        }
        val tagFlow = com.google.android.material.chip.ChipGroup(this).apply {
            isSingleLine = false
        }
        fortune.tags.forEach { tagText ->
            tagFlow.addView(TextView(this).apply {
                text = tagText
                textSize = 10.5f
                setTextColor(if (tagText.startsWith("幸运")) getColor(R.color.astro_gold_bright) else getColor(R.color.astro_purple))
                typeface = Typeface.DEFAULT_BOLD
                background = GradientDrawable().apply {
                    cornerRadius = dp(100).toFloat()
                    setColor(Color.argb(20, 167, 139, 250))
                    setStroke(1, Color.argb(60, 167, 139, 250))
                }
                setPadding(dp(11), dp(5), dp(11), dp(5))
                val lp = LinearLayout.LayoutParams(-2, -2)
                lp.setMargins(0, 0, dp(8), dp(8))
                layoutParams = lp
            })
        }
        tagRow.addView(tagFlow)
        card.addView(tagRow)

        return card
    }

    // ===== 12 宫详解卡 =====
    private fun buildHousesCard(data: MusicAstrologyData): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = glassCardBg()
            setPadding(dp(20), dp(20), dp(20), dp(20))
            val lp = LinearLayout.LayoutParams(-1, -2)
            lp.topMargin = dp(16)
            layoutParams = lp
        }
        card.addView(TextView(this).apply {
            text = "十二宫位 · 星座详解"
            textSize = 16f
            setTextColor(getColor(R.color.astro_gold_bright))
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, dp(16))
        })

        for (house in data.houses) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(12), 0, dp(12))
            }
            // 星座符号
            row.addView(TextView(this).apply {
                text = house.symbol
                textSize = 16f
                setTextColor(getColor(R.color.champagne))
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setStroke(1, Color.argb(80, 212, 168, 83))
                }
                layoutParams = LinearLayout.LayoutParams(dp(32), dp(32))
            })
            val content = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), 0, 0, 0)
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            }
            val headRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            headRow.addView(TextView(this).apply {
                text = "第${house.index}宫 · ${house.zodiacName} · ${house.houseName}"
                textSize = 12.5f
                setTextColor(getColor(R.color.lga_text_primary))
                typeface = Typeface.DEFAULT_BOLD
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            })
            headRow.addView(TextView(this).apply {
                text = "${house.percentage}%"
                textSize = 10f
                setTextColor(getColor(R.color.champagne))
                typeface = Typeface.MONOSPACE
            })
            content.addView(headRow)
            content.addView(TextView(this).apply {
                text = house.dataSource
                textSize = 10.5f
                setTextColor(getColor(R.color.astro_text_dim))
                setPadding(0, dp(2), 0, dp(6))
            })
            // 进度条
            val track = View(this).apply {
                background = GradientDrawable().apply {
                    cornerRadius = dp(2).toFloat()
                    setColor(Color.argb(30, 212, 168, 83))
                }
                layoutParams = LinearLayout.LayoutParams(-1, dp(3))
            }
            val fill = View(this).apply {
                background = GradientDrawable().apply {
                    cornerRadius = dp(2).toFloat()
                    colors = intArrayOf(getColor(R.color.champagne), getColor(R.color.astro_purple))
                    orientation = GradientDrawable.Orientation.LEFT_RIGHT
                }
            }
            val trackContainer = android.widget.FrameLayout(this).apply {
                addView(track, android.widget.FrameLayout.LayoutParams(-1, dp(3)))
                addView(fill, android.widget.FrameLayout.LayoutParams((resources.displayMetrics.widthPixels * house.percentage / 130).coerceAtLeast(dp(2)), dp(3)))
            }
            content.addView(trackContainer)

            row.addView(content)
            card.addView(row)
            if (house.index < 12) {
                card.addView(View(this).apply {
                    setBackgroundColor(Color.argb(20, 212, 168, 83))
                    layoutParams = LinearLayout.LayoutParams(-1, 1)
                })
            }
        }
        return card
    }

    // ===== 工具 =====
    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    private fun glassCardBg(): GradientDrawable = GradientDrawable().apply {
        cornerRadius = dp(20).toFloat()
        setColor(Color.argb(15, 255, 255, 255))
        setStroke(1, Color.argb(25, 212, 168, 83))
    }
}
