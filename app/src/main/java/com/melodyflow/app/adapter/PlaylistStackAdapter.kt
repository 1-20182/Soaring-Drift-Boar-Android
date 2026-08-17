package com.melodyflow.app.adapter

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.google.android.material.imageview.ShapeableImageView
import com.google.android.material.textview.MaterialTextView
import com.melodyflow.app.R
import com.melodyflow.app.model.Chart
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * 资料库 · 平台歌单（网易云 / QQ 音乐）堆叠封面卡适配器。
 *
 * 与「我的收藏」「最近播放」视觉一致：每个歌单渲染为 [R.layout.item_library_playlist_card]
 * —— 3 张 48dp 重叠封面 + 标题 + 副标题 + chevron。
 *
 * 封面策略：
 *  1) 绑定即刻用 `chart.getCoverUrl()`（歌单封面，可能为空→占位 `ic_music_note`）载入 ivCover1 作即时占位；
 *  2) 随后通过构造时传入的 `coverLoader: suspend (Chart) -> List<String>` 异步取该歌单
 *     前 3 首歌曲封面 URL，填充 ivCover1/2/3（取不到的留 `ic_music_note`）。
 *
 * ViewHolder 复用时通过 `loadJob` 取消上一次未完成的封面加载，避免错位。
 *
 * @param onItemClick 整卡点击（跳歌单详情），不再保留行内 ▶ 播放（与我的收藏/最近播放交互一致）。
 * @param coverLoader 异步取该歌单前 N 首歌曲封面 URL（需登录，由 Fragment 注入 repository 调用）。
 * @param scope 用于 onBind 内启动封面加载协程的生命周期作用域（建议传入 viewLifecycleOwner.lifecycleScope）。
 */
class PlaylistStackAdapter(
    private val onItemClick: (Chart) -> Unit,
    private val coverLoader: suspend (Chart) -> List<String>,
    private val scope: CoroutineScope
) : ListAdapter<Chart, PlaylistStackAdapter.StackViewHolder>(StackDiffCallback()) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): StackViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_library_playlist_card, parent, false)
        return StackViewHolder(view)
    }

    override fun onBindViewHolder(holder: StackViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    override fun onViewRecycled(holder: StackViewHolder) {
        super.onViewRecycled(holder)
        holder.cancelLoad()
    }

    inner class StackViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val ivCover1: ShapeableImageView = itemView.findViewById(R.id.ivCover1)
        private val ivCover2: ShapeableImageView = itemView.findViewById(R.id.ivCover2)
        private val ivCover3: ShapeableImageView = itemView.findViewById(R.id.ivCover3)
        private val tvTitle: MaterialTextView = itemView.findViewById(R.id.tvTitle)
        private val tvSubtitle: MaterialTextView = itemView.findViewById(R.id.tvSubtitle)
        @Suppress("unused")
        private val ivChevron: ImageView = itemView.findViewById(R.id.ivChevron)

        /** 当前封面加载任务，复用时取消。 */
        private var loadJob: Job? = null

        fun bind(chart: Chart) {
            // 取消上一次可能仍在进行的加载，防止复用错位
            loadJob?.cancel()

            tvTitle.text = chart.name
            // 拿不到歌曲数时兜底显示「歌单」
            tvSubtitle.text = "歌单"

            val covers = listOf(ivCover1, ivCover2, ivCover3)
            // 先全部重置为占位
            covers.forEach { it.setImageResource(R.drawable.ic_music_note) }

            // 1) 即时占位：歌单封面（可能为空，加载失败/空串时 Glide 走 error 占位）
            val playlistCover = chart.getCoverUrl()
            if (playlistCover.isNotBlank()) {
                Glide.with(itemView.context)
                    .load(playlistCover)
                    .placeholder(R.drawable.ic_music_note)
                    .error(R.drawable.ic_music_note)
                    .centerCrop()
                    .into(ivCover1)
            }

            itemView.setOnClickListener { onItemClick(chart) }

            // 2) 异步取前 3 首歌曲封面填充堆叠
            loadJob = scope.launch {
                try {
                    val urls = coverLoader(chart).take(3)
                    if (urls.isEmpty()) return@launch
                    urls.forEachIndexed { index, url ->
                        if (index < covers.size && url.isNotBlank()) {
                            Glide.with(itemView.context)
                                .load(url)
                                .placeholder(R.drawable.ic_music_note)
                                .error(R.drawable.ic_music_note)
                                .centerCrop()
                                .into(covers[index])
                        }
                    }
                } catch (_: Exception) {
                    // 失败则保留占位，不崩溃
                }
            }
        }

        fun cancelLoad() {
            loadJob?.cancel()
            loadJob = null
        }
    }

    private class StackDiffCallback : DiffUtil.ItemCallback<Chart>() {
        override fun areItemsTheSame(oldItem: Chart, newItem: Chart): Boolean =
            oldItem.id == newItem.id

        override fun areContentsTheSame(oldItem: Chart, newItem: Chart): Boolean =
            oldItem == newItem
    }
}
