package com.melodyflow.app.ui.soundtrail

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.melodyflow.app.R
import com.melodyflow.app.databinding.ItemSoundTrailCardBinding
import com.melodyflow.app.ui.soundtrail.SoundTrailData.Companion.CARD_DAILY_LISTENING
import com.melodyflow.app.ui.soundtrail.SoundTrailData.Companion.CARD_ENDING
import com.melodyflow.app.ui.soundtrail.SoundTrailData.Companion.CARD_GENRE_MAP
import com.melodyflow.app.ui.soundtrail.SoundTrailData.Companion.CARD_HEATMAP
import com.melodyflow.app.ui.soundtrail.SoundTrailData.Companion.CARD_HERO
import com.melodyflow.app.ui.soundtrail.SoundTrailData.Companion.CARD_NIGHT_OWL
import com.melodyflow.app.ui.soundtrail.SoundTrailData.Companion.CARD_PERSONALITY
import com.melodyflow.app.ui.soundtrail.SoundTrailData.Companion.CARD_TOP5_ARTISTS
import com.melodyflow.app.ui.soundtrail.SoundTrailData.Companion.CARD_TOP_ARTIST
import com.melodyflow.app.ui.soundtrail.SoundTrailData.Companion.CARD_TOTAL_TIME
import com.melodyflow.app.ui.soundtrail.SoundTrailData.Companion.CARD_TRACKS_PLAYED
import java.util.Locale

/**
 * RecyclerView adapter for the 11-card SoundTrail "wrapped" report, laid out as a vertical
 * waterfall (scrolling) list. Each card's content is built programmatically inside
 * [ItemSoundTrailCardBinding.cardContent].
 */
@Suppress("TooManyFunctions") // 11 card bind methods + helpers — inherent to the design
class SoundTrailAdapter(
    private var data: SoundTrailData
) : RecyclerView.Adapter<SoundTrailAdapter.CardHolder>() {

    /** Optional hook fired by the ENDING card share button. */
    var onShareClick: (() -> Unit)? = null

    class CardHolder(val binding: ItemSoundTrailCardBinding) :
        RecyclerView.ViewHolder(binding.root)

    // ponytail: transient context bound per onBindViewHolder (main-thread only, synchronous).
    // Lets the spec's context-free helpers (makeKicker/dp/...) stay signature-pure.
    private lateinit var ctx: Context

    private val match = ViewGroup.LayoutParams.MATCH_PARENT
    private val wrap = ViewGroup.LayoutParams.WRAP_CONTENT

    private val champagne get() = ContextCompat.getColor(ctx, R.color.mf_st_champagne)
    private val muted get() = ContextCompat.getColor(ctx, R.color.mf_st_text_secondary)
    private val dim get() = ContextCompat.getColor(ctx, R.color.overlay_text_dim)
    private val white get() = ContextCompat.getColor(ctx, R.color.mf_st_text_primary)
    private val boldMono = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)

    override fun getItemCount() = SoundTrailData.CARD_COUNT

    override fun getItemViewType(position: Int) = position

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): CardHolder {
        val binding = ItemSoundTrailCardBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return CardHolder(binding)
    }

    override fun onBindViewHolder(holder: CardHolder, position: Int) {
        ctx = holder.itemView.context
        val accent = SoundTrailData.cardAccent(position)
        holder.binding.cardGlow.accentColor = accent
        holder.binding.cardGlow.startAnim()
        // Glass card: dark surface gradient + subtle accent tint at top + accent border
        val radius = dp(24f)
        val darkGlass = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(
                ContextCompat.getColor(ctx, R.color.overlay_hairline_bright),
                ContextCompat.getColor(ctx, R.color.overlay_surface_veil)
            )
        ).apply { this.cornerRadius = radius }
        val accentTint = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf((accent and 0x00FFFFFF) or 0x1A000000, Color.TRANSPARENT)
        ).apply { this.cornerRadius = radius }
        val border = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            this.cornerRadius = radius
            setStroke(dp(1f).toInt(), ContextCompat.getColor(ctx, R.color.mf_st_card_border_alt))
        }
        holder.binding.cardRoot.background = LayerDrawable(arrayOf(darkGlass, accentTint, border))
        holder.binding.cardRoot.elevation = dp(12f)
        when (position) {
            CARD_HERO -> bindHero(accent, holder.binding)
            CARD_TOTAL_TIME -> bindTotalTime(accent, holder.binding)
            CARD_TRACKS_PLAYED -> bindTracksPlayed(accent, holder.binding)
            CARD_TOP_ARTIST -> bindTopArtist(accent, holder.binding)
            CARD_TOP5_ARTISTS -> bindTop5Artists(accent, holder.binding)
            CARD_GENRE_MAP -> bindGenreMap(accent, holder.binding)
            CARD_HEATMAP -> bindHeatmap(accent, holder.binding)
            CARD_DAILY_LISTENING -> bindDailyListening(accent, holder.binding)
            CARD_NIGHT_OWL -> bindNightOwl(accent, holder.binding)
            CARD_PERSONALITY -> bindPersonality(accent, holder.binding)
            CARD_ENDING -> bindEnding(accent, holder.binding)
        }
    }

    fun updateData(newData: SoundTrailData) {
        data = newData
        notifyDataSetChanged()
    }

    // ===== helpers =====

    private fun dp(value: Float): Float = ctx.resources.displayMetrics.density * value

    /** Vertical, centered content root dropped into the card's FrameLayout. */
    private fun contentRoot(): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        layoutParams = FrameLayout.LayoutParams(match, wrap)
    }

    /** Append a child, optionally with a bottom margin (dp). */
    private fun LinearLayout.append(v: View, bottomDp: Float = 0f) {
        val lp = v.layoutParams as? LinearLayout.LayoutParams ?: LinearLayout.LayoutParams(match, wrap)
        if (bottomDp > 0f) lp.bottomMargin = dp(bottomDp).toInt()
        v.layoutParams = lp
        addView(v)
    }

    @Suppress("UnusedParameter") // accentColor kept for API parity with makeGiantNumber/makeAvatar
    private fun makeKicker(text: String, accentColor: Int): TextView = TextView(ctx).apply {
        this.text = text.uppercase()
        setTextColor(champagne) // kickers stay gold across all cards by design
        textSize = 10f
        typeface = Typeface.DEFAULT_BOLD
        letterSpacing = 0.16f
        gravity = Gravity.CENTER
        layoutParams = LinearLayout.LayoutParams(match, wrap)
    }

    private fun makeGiantNumber(text: String, accentColor: Int): TextView = TextView(ctx).apply {
        this.text = text
        setTextColor(accentColor)
        textSize = 68f
        typeface = boldMono
        gravity = Gravity.CENTER
        // Glow effect matching HTML text-shadow: 0 0 40px accent-glow
        setShadowLayer(dp(24f), 0f, 0f, (accentColor and 0x00FFFFFF) or 0x33000000)
        layoutParams = LinearLayout.LayoutParams(match, wrap)
    }

    private fun makeUnitText(text: String): TextView = TextView(ctx).apply {
        this.text = text
        setTextColor(muted)
        textSize = 14f
        gravity = Gravity.CENTER
        layoutParams = LinearLayout.LayoutParams(match, wrap)
    }

    private fun makeLabel(text: String, size: Int, color: Int): TextView = TextView(ctx).apply {
        this.text = text
        setTextColor(color)
        textSize = size.toFloat()
        gravity = Gravity.CENTER
        layoutParams = LinearLayout.LayoutParams(match, wrap)
    }

    /** Circular first-letter placeholder (no artist art URLs available). */
    private fun makeAvatar(
        name: String, sizeDp: Int, color: Int, layoutGravity: Int = Gravity.CENTER_HORIZONTAL
    ): TextView = TextView(ctx).apply {
        text = name.firstOrNull()?.toString() ?: "?"
        setTextColor(white)
        textSize = if (sizeDp >= 100) 48f else 13f
        gravity = Gravity.CENTER
        typeface = Typeface.DEFAULT_BOLD
        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color) }
        val s = dp(sizeDp.toFloat()).toInt()
        layoutParams = LinearLayout.LayoutParams(s, s).apply { gravity = layoutGravity }
    }

    /** Staggered entrance for the card's direct children. */
    private fun reveal(content: LinearLayout) {
        val views = (0 until content.childCount).map { content.getChildAt(it) }
        CardFlipAnimator.staggerReveal(views)
    }

    /** Clear the card content and return a fresh vertical root already attached. */
    private fun prepare(b: ItemSoundTrailCardBinding): LinearLayout {
        b.cardContent.removeAllViews()
        val root = contentRoot()
        b.cardContent.addView(root)
        return root
    }

    // ===== card 0 — HERO =====

    private fun bindHero(accent: Int, b: ItemSoundTrailCardBinding) {
        val root = prepare(b)
        root.append(makeKicker("MELODYFLOW · ${data.periodLabel}", accent), 24f)
        root.append(makeLabel(data.userName, 36, white).apply { typeface = Typeface.DEFAULT_BOLD }, 12f)
        val h = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        val greeting = when (h) {
            in 5..11 -> "早安"; in 12..17 -> "午安"; in 18..22 -> "晚安"; else -> "夜深了"
        }
        root.append(makeLabel("$greeting，这是你的音迹报告", 16, muted), 20f)
        root.append(makeLabel(data.periodLabel, 12, dim).apply { typeface = Typeface.MONOSPACE })
        reveal(root)
    }

    // ===== card 1 — TOTAL TIME =====

    private fun bindTotalTime(accent: Int, b: ItemSoundTrailCardBinding) {
        val root = prepare(b)
        root.append(makeKicker("TOTAL TIME · ${data.periodLabel}", accent), 20f)
        root.append(makeGiantNumber(data.totalHours.toString(), accent), 8f)
        root.append(makeUnitText("小时"), 24f)
        val spark = SparklineView(ctx).apply {
            data = this@SoundTrailAdapter.data.hourlyDistribution.map { it.playCount.toFloat() }
            lineColor = accent
            layoutParams = LinearLayout.LayoutParams(match, dp(60f).toInt())
        }
        root.append(spark, 20f)
        root.append(makeLabel("相当于连续听了 ${data.totalDays} 天", 13, muted))
        spark.startAnim()
        reveal(root)
    }

    // ===== card 2 — TRACKS PLAYED =====

    private fun bindTracksPlayed(accent: Int, b: ItemSoundTrailCardBinding) {
        val root = prepare(b)
        root.append(makeKicker("TRACKS PLAYED · ${data.periodLabel}", accent), 20f)
        root.append(makeGiantNumber(data.totalSongs.toString(), accent), 8f)
        root.append(makeUnitText("首"), 24f)
        root.append(makeLabel("每一首都是一次心跳", 14, muted))
        reveal(root)
    }

    // ===== card 3 — TOP ARTIST =====

    private fun bindTopArtist(accent: Int, b: ItemSoundTrailCardBinding) {
        val root = prepare(b)
        val ta = data.topArtist
        root.append(makeKicker("YOUR TOP ARTIST · ${data.periodLabel}", accent), 16f)
        root.append(makeLabel("#1", 20, dim).apply { typeface = Typeface.MONOSPACE }, 16f)
        root.append(makeAvatar(ta?.artist ?: "—", 140, accent), 16f)
        root.append(
            makeLabel(ta?.artist ?: "未知艺人", 28, white).apply { typeface = Typeface.DEFAULT_BOLD },
            8f
        )
        root.append(makeLabel("${ta?.playCount ?: 0} 次播放", 13, muted))
        reveal(root)
    }

    // ===== card 4 — TOP 5 ARTISTS =====

    private fun bindTop5Artists(accent: Int, b: ItemSoundTrailCardBinding) {
        val root = prepare(b)
        root.append(makeKicker("TOP 5 ARTISTS · ${data.periodLabel}", accent), 16f)
        val maxPlays = (data.top5Artists.maxOfOrNull { it.playCount } ?: 1).coerceAtLeast(1)
        data.top5Artists.take(5).forEachIndexed { i, a ->
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(match, wrap).apply {
                    bottomMargin = dp(12f).toInt()
                }
            }
            val rank = TextView(ctx).apply {
                text = String.format(Locale.getDefault(), "%02d", i + 1)
                setTextColor(dim); textSize = 16f; typeface = Typeface.MONOSPACE
                layoutParams = LinearLayout.LayoutParams(dp(28f).toInt(), wrap)
            }
            val col = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(10f).toInt(), 0, dp(10f).toInt(), 0)
                layoutParams = LinearLayout.LayoutParams(0, wrap, 1f)
            }
            col.addView(TextView(ctx).apply {
                text = a.artist; setTextColor(white); textSize = 13f
                maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(match, wrap)
            })
            col.addView(TextView(ctx).apply {
                text = "${a.playCount} 次"; setTextColor(muted); textSize = 11f; typeface = Typeface.MONOSPACE
                layoutParams = LinearLayout.LayoutParams(match, wrap)
            })
            val bar = ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = maxPlays; progress = 0
                layoutParams = LinearLayout.LayoutParams(0, dp(6f).toInt(), 1.2f)
            }
            row.addView(rank)
            row.addView(makeAvatar(a.artist, 36, accent, Gravity.CENTER_VERTICAL))
            row.addView(col)
            row.addView(bar)
            root.addView(row)
            CardFlipAnimator.animateProgress(bar, a.playCount, maxPlays)
        }
        reveal(root)
    }

    // ===== card 5 — GENRE / SOURCE MAP =====

    private fun bindGenreMap(accent: Int, b: ItemSoundTrailCardBinding) {
        val root = prepare(b)
        root.append(makeKicker("YOUR SOUND · ${data.periodLabel}", accent), 20f)
        val donut = DonutView(ctx).apply {
            segments = data.sourceDistribution.map { DonutView.Segment(it.source, it.cnt, accent) }
            val s = dp(160f).toInt()
            layoutParams = LinearLayout.LayoutParams(s, s).apply { gravity = Gravity.CENTER_HORIZONTAL }
        }
        root.append(donut, 16f)
        data.sourceDistribution.take(4).forEach { src ->
            root.append(makeLabel("${src.source}  ${src.cnt}", 12, muted))
        }
        donut.startAnim()
        reveal(root)
    }

    // ===== card 6 — HEATMAP =====

    private fun bindHeatmap(accent: Int, b: ItemSoundTrailCardBinding) {
        val root = prepare(b)
        root.append(makeKicker("RHYTHM OF YOUR WEEK", accent), 16f)
        val hourly = data.hourlyDistribution.map { it.playCount }
        val heat = HeatmapView(ctx).apply {
            // ponytail: only 24 hourly values exist; tiled across 7 day rows (no per-day breakdown).
            hourlyData = (0 until 168).map { hourly.getOrElse(it % 24) { 0 } }
            this.accentColor = accent
            layoutParams = LinearLayout.LayoutParams(match, dp(120f).toInt())
        }
        root.append(heat, 16f)
        val endHour = (data.peakHour + 3) % 24
        root.append(makeLabel("黄金时段 ${data.peakHour}:00 - ${endHour}:00", 13, muted))
        heat.startAnim()
        reveal(root)
    }

    // ===== card 7 — DAILY LISTENING =====

    private fun bindDailyListening(accent: Int, b: ItemSoundTrailCardBinding) {
        val root = prepare(b)
        root.append(makeKicker("DAILY LISTENING · ${data.periodLabel}", accent), 16f)
        val chart = DailyChartView(ctx).apply {
            values = data.dailyHours
            peakIdx = data.dailyPeakIdx
            this.accentColor = accent
            layoutParams = LinearLayout.LayoutParams(match, dp(200f).toInt())
        }
        root.append(chart, 20f)
        val stats = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(match, wrap)
        }
        stats.addView(statBlock(data.dailyPeakLabel, "最沉浸"))
        stats.addView(statBlock("${String.format(Locale.getDefault(), "%.1f", data.dailyAvgHours)}h", "日均"))
        root.append(stats, 16f)
        root.append(makeLabel(data.dailyInsight, 12, muted))
        chart.startAnim()
        reveal(root)
    }

    private fun statBlock(value: String, label: String): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        setPadding(dp(24f).toInt(), 0, dp(24f).toInt(), 0)
        layoutParams = LinearLayout.LayoutParams(wrap, wrap)
        addView(TextView(ctx).apply {
            text = value; setTextColor(white); textSize = 20f; typeface = boldMono
            gravity = Gravity.CENTER
        })
        addView(TextView(ctx).apply {
            text = label; setTextColor(muted); textSize = 11f; gravity = Gravity.CENTER
        })
    }

    // ===== card 8 — NIGHT OWL =====

    private fun bindNightOwl(accent: Int, b: ItemSoundTrailCardBinding) {
        val root = prepare(b)
        root.append(makeKicker("NIGHT OWL · ${data.periodLabel}", accent), 16f)
        val circle = HourCircleView(ctx).apply {
            peakHour = data.peakHour
            peakMinute = 24
            this.accentColor = accent
            val s = dp(180f).toInt()
            layoutParams = LinearLayout.LayoutParams(s, s).apply { gravity = Gravity.CENTER_HORIZONTAL }
        }
        root.append(circle, 16f)
        val desc = if (data.isNightOwl)
            "夜深人静时，音乐是你最忠实的伴侣。"
        else
            "白昼与黑夜之间，你找到了属于自己的节奏。"
        root.append(makeLabel(desc, 13, muted).apply { maxWidth = dp(280f).toInt() }, 12f)
        val time = String.format(Locale.getDefault(), "%02d:%02d", data.peakHour, 24)
        root.append(makeLabel("$time 是你最常听歌的时刻", 12, dim))
        circle.startAnim()
        reveal(root)
    }

    // ===== card 9 — PERSONALITY =====

    private fun bindPersonality(accent: Int, b: ItemSoundTrailCardBinding) {
        val root = prepare(b)
        root.append(makeKicker("MUSIC PERSONALITY · ${data.periodLabel}", accent), 16f)
        root.append(makeLabel(data.personalityCode, 40, accent).apply {
            typeface = boldMono
            setShadowLayer(dp(18f), 0f, 0f, (accent and 0x00FFFFFF) or 0x33000000)
        }, 8f)
        root.append(makeLabel(data.personalityTitle, 22, white), 20f)
        // RadarView paints cyan internally; no accent setter exposed.
        val radar = RadarView(ctx).apply {
            values = radarValues()
            val s = dp(200f).toInt()
            layoutParams = LinearLayout.LayoutParams(s, s).apply { gravity = Gravity.CENTER_HORIZONTAL }
        }
        root.append(radar, 16f)
        val pct = (data.newSongRatio * 100).toInt()
        root.append(makeLabel("新发行单曲占比 $pct%", 12, muted))
        radar.startAnim()
        reveal(root)
    }

    /** 6 normalized [0,1] radar dimensions derived from the report data. */
    private fun radarValues(): List<Float> {
        val hourly = data.hourlyDistribution
        val total = hourly.sumOf { it.playCount }.coerceAtLeast(1)
        val day = hourly.filter { it.hour in 6..18 }.sumOf { it.playCount }
        val night = total - day
        val peak = (hourly.maxOfOrNull { it.playCount } ?: 0).coerceAtLeast(1)
        val avg = total.toFloat() / 24f
        return listOf(
            (day.toFloat() / total).coerceIn(0f, 1f),        // 沉稳 daytime steadiness
            (peak.toFloat() / (avg * 3f)).coerceIn(0f, 1f),  // 活力 peak vitality
            (data.sourceDiversity / 5f).coerceIn(0f, 1f),    // 治愈 diversity
            data.top5Ratio.coerceIn(0f, 1f),                 // 激昂 concentration
            data.newSongRatio.coerceIn(0f, 1f),              // 浪漫 novelty
            (night.toFloat() / total).coerceIn(0f, 1f)       // 忧伤 night melancholy
        )
    }

    // ===== card 10 — ENDING =====

    private fun bindEnding(accent: Int, b: ItemSoundTrailCardBinding) {
        val root = prepare(b)
        root.append(makeKicker("UNTIL NEXT TIME", accent), 20f)
        root.append(
            makeLabel("感谢${data.periodLabel}的陪伴", 24, white).apply { typeface = Typeface.DEFAULT_BOLD },
            28f
        )
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(match, wrap)
        }
        row.addView(endingStat("${data.totalHours}", "小时", accent))
        row.addView(endingStat("${data.totalSongs}", "首", accent))
        row.addView(endingStat("${data.totalArtists}", "位艺人", accent))
        root.append(row, 28f)
        val share = TextView(ctx).apply {
            text = "分享我的音迹"
            setTextColor(white); textSize = 14f; typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(28f).toInt(), dp(12f).toInt(), dp(28f).toInt(), dp(12f).toInt())
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(24f)
                setColor(accent)
            }
            isClickable = true
            layoutParams = LinearLayout.LayoutParams(wrap, wrap).apply {
                gravity = Gravity.CENTER_HORIZONTAL
            }
        }
        share.setOnClickListener { onShareClick?.invoke() }
        root.append(share)
        reveal(root)
    }

    private fun endingStat(value: String, unit: String, color: Int): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        setPadding(dp(16f).toInt(), 0, dp(16f).toInt(), 0)
        layoutParams = LinearLayout.LayoutParams(wrap, wrap)
        addView(TextView(ctx).apply {
            text = value; setTextColor(color); textSize = 22f; typeface = boldMono
            gravity = Gravity.CENTER
        })
        addView(TextView(ctx).apply {
            text = unit; setTextColor(muted); textSize = 11f; gravity = Gravity.CENTER
        })
    }
}
