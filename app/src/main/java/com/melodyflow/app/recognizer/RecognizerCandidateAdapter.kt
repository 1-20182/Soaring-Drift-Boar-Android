package com.melodyflow.app.recognizer

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.textview.MaterialTextView
import com.melodyflow.app.R

/**
 * 识别候选列表 Adapter。
 *
 * 每个候选展示序号、歌曲名/歌手名、匹配准确度；当前播放/正在解析的候选高亮。
 * 点击某一行即按该候选（对应版本）播放。
 */
class RecognizerCandidateAdapter(
    private val onClick: (RecognizerResult) -> Unit
) : RecyclerView.Adapter<RecognizerCandidateAdapter.VH>() {

    private val items = mutableListOf<RecognizerResult>()

    /** 正在播放的候选 id */
    var playingId: String? = null
        set(value) {
            if (field != value) {
                field = value
                notifyDataSetChanged()
            }
        }

    /** 正在跨源解析播放版本的候选 id */
    var searchingId: String? = null
        set(value) {
            if (field != value) {
                field = value
                notifyDataSetChanged()
            }
        }

    fun submit(list: List<RecognizerResult>) {
        items.clear()
        items.addAll(list)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_recognizer_candidate, parent, false)
        // 与全局一致：卡片按压缩放反馈（尊重「减弱动效」）
        com.melodyflow.app.ui.view.lga.LgaMotion.attachPress(view)
        return VH(view)
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        holder.bind(items[position], position)
    }

    inner class VH(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val tvIndex: MaterialTextView = itemView.findViewById(R.id.tvIndex)
        private val tvTitle: MaterialTextView = itemView.findViewById(R.id.tvCandidateTitle)
        private val tvConfidence: MaterialTextView = itemView.findViewById(R.id.tvCandidateConfidence)

        init {
            itemView.setOnClickListener {
                val item = items.getOrNull(bindingAdapterPosition) ?: return@setOnClickListener
                onClick(item)
            }
        }

        fun bind(item: RecognizerResult, position: Int) {
            tvIndex.text = (position + 1).toString()
            val sourceTag = item.source.takeIf { it.isNotBlank() }
            tvTitle.text =
                if (sourceTag == null) "${item.title} · ${item.artist}"
                else "${item.title} · ${item.artist}（$sourceTag）"
            // 跨源版本无匹配准确度，展示来源标签；ACRCloud 命中项展示准确度
            tvConfidence.text =
                if (sourceTag != null) sourceTag
                else "准确度 ${(item.confidence * 100).toInt()}%"

            val isPlaying = item.songId == playingId
            val isSearching = item.songId == searchingId
            val activeColor =
                if (isPlaying) COLOR_PLAYING
                else androidx.core.content.ContextCompat.getColor(itemView.context, R.color.mf_text_primary)
            itemView.alpha = if (isSearching) 0.5f else 1f
            tvTitle.setTextColor(activeColor)
        }
    }

    private companion object {
        const val COLOR_PLAYING = 0xFF1DB954.toInt() // 播放中高亮
    }
}