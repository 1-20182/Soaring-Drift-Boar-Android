package com.melodyflow.app.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.melodyflow.app.R
import com.melodyflow.app.model.LyricLine

class LyricsFocusAdapter : RecyclerView.Adapter<LyricsFocusAdapter.LyricViewHolder>() {
    private var lyrics = listOf<LyricLine>()
    private var currentIndex = -1
    // V3.6: 封面色彩渗透 — null 时回退主题色
    private var colorScheme: com.melodyflow.app.util.CoverPalette.CoverColorScheme? = null

    // 2026-09-27（修复"歌词字体回退"）：本 adapter 此前**完全没有**接用户歌词样式——
    // 字体族/字号/颜色三项全是硬编码系统默认值，于是横屏歌词预览面永远显示"原本的字体"。
    // 现在与 LyricAdapter 共用同一套真源（LyricStyleManager），四个歌词渲染面口径一致。
    private var lyricScale = com.melodyflow.app.util.LyricStyleManager.getScale()
    private var lyricTypeface = com.melodyflow.app.util.LyricStyleManager.getLyricTypeface()
    private var lyricStyledTypeface = com.melodyflow.app.util.LyricStyleManager.styledLyricTypeface()
    /** 用户强制歌词色；0 = 未指定 → 走封面色彩渗透（与原行为一致）。 */
    private var userLyricColor = com.melodyflow.app.util.LyricStyleManager.getLyricColor()

    /** 歌词字体/字号/颜色变化后调用（设置页改完、或从后台回到播放页时）。 */
    fun applyStyle() {
        lyricScale = com.melodyflow.app.util.LyricStyleManager.getScale()
        lyricTypeface = com.melodyflow.app.util.LyricStyleManager.getLyricTypeface()
        lyricStyledTypeface = com.melodyflow.app.util.LyricStyleManager.styledLyricTypeface()
        userLyricColor = com.melodyflow.app.util.LyricStyleManager.getLyricColor()
        notifyDataSetChanged()
    }

    companion object {
        private const val ACTIVE_SIZE = 20f
        private const val NEXT_SIZE = 15f
        private const val INACTIVE_SIZE = 13f

        /** 当前行目标对比度（播放页纯白底，WCAG AA 正文 4.5:1）。 */
        private const val MIN_RATIO_ACTIVE = 4.5

        /** 次行目标对比度。刻意低于当前行，保留「当前行最实、其余行退后」的层级。 */
        private const val MIN_RATIO_NEXT = 3.4

        /** 远行目标对比度：WCAG 次要信息下限，既保住层级又不会淡到看不清。 */
        private const val MIN_RATIO_INACTIVE = 3.0
    }

    fun setColorScheme(scheme: com.melodyflow.app.util.CoverPalette.CoverColorScheme) {
        colorScheme = scheme
        notifyDataSetChanged()
    }

    fun setLyrics(newLyrics: List<LyricLine>) {
        lyrics = newLyrics
        notifyDataSetChanged()
    }

    fun setCurrentIndex(index: Int) {
        val oldIndex = currentIndex
        currentIndex = index
        if (oldIndex >= 0 && oldIndex < lyrics.size) notifyItemChanged(oldIndex, "index_update")
        if (index >= 0 && index < lyrics.size) notifyItemChanged(index, "index_update")
        if (oldIndex >= 0 && oldIndex < lyrics.size) {
            if (oldIndex + 1 < lyrics.size) notifyItemChanged(oldIndex + 1, "index_update")
            if (oldIndex - 1 >= 0) notifyItemChanged(oldIndex - 1, "index_update")
        }
        if (index >= 0 && index < lyrics.size) {
            if (index + 1 < lyrics.size) notifyItemChanged(index + 1, "index_update")
            if (index - 1 >= 0) notifyItemChanged(index - 1, "index_update")
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): LyricViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_lyric_focus, parent, false)
        return LyricViewHolder(view)
    }

    override fun onBindViewHolder(holder: LyricViewHolder, position: Int, payloads: List<Any>) {
        if (payloads.isNotEmpty()) {
            holder.bind(lyrics[position], position, currentIndex, colorScheme)
        } else {
            super.onBindViewHolder(holder, position, payloads)
        }
    }

    override fun onBindViewHolder(holder: LyricViewHolder, position: Int) {
        holder.bind(lyrics[position], position, currentIndex, colorScheme)
    }

    override fun getItemCount() = lyrics.size

    /** inner：让 ViewHolder 能直接读 adapter 的歌词样式真源（字体族/字号/用户色）。 */
    inner class LyricViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val tvLyricLine: TextView = itemView.findViewById(R.id.tvLyricLine)

        fun bind(
            lyric: LyricLine,
            position: Int,
            currentIndex: Int,
            scheme: com.melodyflow.app.util.CoverPalette.CoverColorScheme?
        ) {
            tvLyricLine.text = lyric.text
            // 2026-09-30（用户诉求「保留封面取色，只加可读性兜底」）：
            // 播放页自 2026-09-29 起是**纯白底**，封面取色的亮色系落到近白玻璃面板上会被冲淡
            // （实测淡行仅 2.2:1、当前行 4.09:1）。本面改为「不透明色」口径：颜色本身已按目标
            // 对比度压暗，view alpha 恒为 1，层级改由 MIN_RATIO_* 三档（4.5 / 3.4 / 3.0）表达，
            // 避免「颜色按 alpha 钳制 + view alpha 再叠一次」的双重冲淡。
            // 用户显式指定的歌词色不干预（尊重用户选择）。
            val explicit = userLyricColor.takeIf { it != 0 }
            tvLyricLine.alpha = 1f

            when {
                position == currentIndex -> {
                    tvLyricLine.textSize = ACTIVE_SIZE * lyricScale
                    // 2026-09-27：当前行用「守卫后的用户字重字体」——与 LyricAdapter 口径一致
                    tvLyricLine.typeface = lyricStyledTypeface
                    tvLyricLine.setTextColor(
                        explicit ?: lightSafe(scheme?.textPrimary, R.color.text_primary, MIN_RATIO_ACTIVE)
                    )
                }
                position == currentIndex + 1 -> {
                    tvLyricLine.textSize = NEXT_SIZE * lyricScale
                    tvLyricLine.typeface = lyricTypeface
                    tvLyricLine.setTextColor(
                        explicit ?: lightSafe(scheme?.textSecondary, R.color.text_secondary, MIN_RATIO_NEXT)
                    )
                }
                else -> {
                    tvLyricLine.textSize = INACTIVE_SIZE * lyricScale
                    tvLyricLine.typeface = lyricTypeface
                    tvLyricLine.setTextColor(
                        explicit ?: lightSafe(scheme?.textSecondary, R.color.text_tertiary, MIN_RATIO_INACTIVE)
                    )
                }
            }
        }

        /**
         * 封面取色 → 浅底可读的**不透明**色；无封面色（scheme 未就绪）时回退主题令牌——
         * 主题令牌本身已是「浅底深字」，不再钳制。
         */
        private fun lightSafe(schemeColor: Int?, fallbackRes: Int, minRatio: Double): Int {
            if (schemeColor == null) return ContextCompat.getColor(itemView.context, fallbackRes)
            return com.melodyflow.app.util.CoverPalette.ensureReadableOnLight(
                schemeColor, alpha = 1f, minRatio = minRatio
            )
        }
    }
}