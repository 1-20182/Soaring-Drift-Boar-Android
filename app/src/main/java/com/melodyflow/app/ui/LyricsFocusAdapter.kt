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
        private const val ACTIVE_ALPHA = 0.85f
        private const val INACTIVE_ALPHA = 0.35f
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

            when {
                position == currentIndex -> {
                    tvLyricLine.alpha = ACTIVE_ALPHA
                    tvLyricLine.textSize = ACTIVE_SIZE * lyricScale
                    // 2026-09-27：当前行用「守卫后的用户字重字体」——与 LyricAdapter 口径一致
                    tvLyricLine.typeface = lyricStyledTypeface
                    // ponytail: 跟随封面色，null 时回退主题色；用户显式指定歌词色时优先用户色
                    tvLyricLine.setTextColor(
                        userLyricColor.takeIf { it != 0 }
                            ?: scheme?.textPrimary
                            ?: ContextCompat.getColor(itemView.context, R.color.text_primary)
                    )
                }
                position == currentIndex + 1 -> {
                    tvLyricLine.alpha = INACTIVE_ALPHA + 0.1f
                    tvLyricLine.textSize = NEXT_SIZE * lyricScale
                    tvLyricLine.typeface = lyricTypeface
                    tvLyricLine.setTextColor(
                        userLyricColor.takeIf { it != 0 }
                            ?: scheme?.textSecondary
                            ?: ContextCompat.getColor(itemView.context, R.color.text_secondary)
                    )
                }
                else -> {
                    tvLyricLine.alpha = INACTIVE_ALPHA
                    tvLyricLine.textSize = INACTIVE_SIZE * lyricScale
                    tvLyricLine.typeface = lyricTypeface
                    tvLyricLine.setTextColor(
                        userLyricColor.takeIf { it != 0 }
                            ?: scheme?.textSecondary
                            ?: ContextCompat.getColor(itemView.context, R.color.text_tertiary)
                    )
                }
            }
        }
    }
}