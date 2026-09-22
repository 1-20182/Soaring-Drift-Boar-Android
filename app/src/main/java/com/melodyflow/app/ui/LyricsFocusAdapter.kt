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

    class LyricViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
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
                    tvLyricLine.textSize = ACTIVE_SIZE
                    // ponytail: 跟随封面色，null 时回退主题色
                    tvLyricLine.setTextColor(scheme?.textPrimary ?: ContextCompat.getColor(itemView.context, R.color.text_primary))
                }
                position == currentIndex + 1 -> {
                    tvLyricLine.alpha = INACTIVE_ALPHA + 0.1f
                    tvLyricLine.textSize = NEXT_SIZE
                    tvLyricLine.setTextColor(scheme?.textSecondary ?: ContextCompat.getColor(itemView.context, R.color.text_secondary))
                }
                else -> {
                    tvLyricLine.alpha = INACTIVE_ALPHA
                    tvLyricLine.textSize = INACTIVE_SIZE
                    tvLyricLine.setTextColor(scheme?.textSecondary ?: ContextCompat.getColor(itemView.context, R.color.text_tertiary))
                }
            }
        }
    }
}