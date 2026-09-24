package com.melodyflow.app.adapter

import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.net.Uri
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.AnimationUtils
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.melodyflow.app.R
import com.melodyflow.app.model.Song
import com.melodyflow.app.model.UnplayableSongsHolder
import androidx.core.content.ContextCompat

class SongAdapter(
    private val onItemClick: (Song, Int) -> Unit,
    private val onItemViewClick: ((Song, Int, View?) -> Unit)? = null,
    private val onFavoriteClick: ((Song, Boolean) -> Unit)? = null,
    private val onCacheClick: ((Song) -> Unit)? = null,
    private val showCacheIndicator: Boolean = false
) : ListAdapter<Song, SongAdapter.SongViewHolder>(SongDiffCallback()) {

    private val favoriteIds = mutableSetOf<String>()
    private val cachedIds = mutableSetOf<String>()
    private val downloadingIds = mutableSetOf<String>()
    private val selectedIds = mutableSetOf<String>()
    private var onItemLongClick: ((Song) -> Unit)? = null
    private val unplayableListener = { refreshUnplayable() }

    fun setOnLongClickListener(listener: (Song) -> Unit) {
        onItemLongClick = listener
    }

    fun setSelectedIds(ids: Set<String>) {
        selectedIds.clear()
        selectedIds.addAll(ids)
        // ponytail: 用 payload 局部刷新替代全量 notifyDataSetChanged，避免 DiffUtil 失效
        notifyItemRangeChanged(0, itemCount, "state_update")
    }

    fun setFavorites(ids: Set<String>) {
        val oldIds = favoriteIds.toSet()
        favoriteIds.clear()
        favoriteIds.addAll(ids)
        if (oldIds != ids) {
            notifyItemRangeChanged(0, itemCount, "state_update")
        }
    }

    fun setCached(ids: Set<String>) {
        val oldIds = cachedIds.toSet()
        cachedIds.clear()
        cachedIds.addAll(ids)
        if (oldIds != ids) {
            notifyItemRangeChanged(0, itemCount, "state_update")
        }
    }

    fun setDownloading(ids: Set<String>) {
        val oldIds = downloadingIds.toSet()
        downloadingIds.clear()
        downloadingIds.addAll(ids)
        if (oldIds != ids) {
            notifyItemRangeChanged(0, itemCount, "state_update")
        }
    }

    fun refreshUnplayable() {
        notifyItemRangeChanged(0, itemCount, "state_update")
    }

    /** ponytail: 拖拽排序——把当前列表按新顺序提交（DiffUtil 自动做位移动画） */
    fun moveItem(from: Int, to: Int) {
        val list = currentList.toMutableList()
        if (from < 0 || from >= list.size || to < 0 || to >= list.size || from == to) return
        val item = list.removeAt(from)
        list.add(to, item)
        submitList(list)
    }

    /** ponytail: 拖拽结束回调——列表已由 moveItem 落定，持久化由调用方（Activity）负责 */
    fun commitMove() {
        // no-op：持久化在 clearView 里由仓库落库，这里仅保持 API 契约
    }

    override fun onAttachedToRecyclerView(recyclerView: RecyclerView) {
        super.onAttachedToRecyclerView(recyclerView)
        UnplayableSongsHolder.addListener(unplayableListener)
    }

    override fun onDetachedFromRecyclerView(recyclerView: RecyclerView) {
        super.onDetachedFromRecyclerView(recyclerView)
        UnplayableSongsHolder.removeListener(unplayableListener)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SongViewHolder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_song, parent, false)
        return SongViewHolder(view)
    }

    override fun onBindViewHolder(holder: SongViewHolder, position: Int) {
        holder.bind(getItem(position), position)
        holder.itemView.animation = AnimationUtils.loadAnimation(holder.itemView.context, R.anim.fade_in_up)
    }

    override fun onBindViewHolder(holder: SongViewHolder, position: Int, payloads: MutableList<Any>) {
        // ponytail: payload 局部刷新——只更新状态相关 UI，不重跑完整 bind（含 Glide/动画），
        // 避免连续调用 setFavorites/setCached/setSelectedIds 触发 4 次全量重绑
        if (payloads.contains("favorite_update") || payloads.contains("state_update")) {
            holder.updateStateOnly(getItem(position))
        } else {
            super.onBindViewHolder(holder, position, payloads)
        }
    }

    inner class SongViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val ivCover: ImageView = itemView.findViewById(R.id.ivCover)
        private val tvTitle: TextView = itemView.findViewById(R.id.tvTitle)
        private val tvArtist: TextView = itemView.findViewById(R.id.tvArtist)
        private val btnFavorite: ImageButton = itemView.findViewById(R.id.btnFavorite)
        private val ivCached: ImageView = itemView.findViewById(R.id.ivCached)
        private val ivCacheStatus: ImageView? = itemView.findViewById(R.id.ivCacheStatus)
        private val btnCache: ImageButton = itemView.findViewById(R.id.btnCache)
        private val tvSource: TextView? = itemView.findViewById(R.id.tvSource)

        fun bind(song: Song, position: Int) {
            tvTitle.text = song.name
            tvArtist.text = song.artist

            // ponytail: 来源平台标签——9sp 圆角色块，源品牌色背景白字
            tvSource?.let { applySourceLabel(it, song.source) }

            val isCached = cachedIds.contains(song.id)
            val isDownloading = downloadingIds.contains(song.id)
            val isUnplayable = !isCached && UnplayableSongsHolder.contains(song.id)

            // Apply grayscale filter for unplayable songs
            if (isUnplayable) {
                tvTitle.alpha = 0.4f
                tvArtist.alpha = 0.4f
                ivCover.alpha = 0.5f
                ivCover.colorFilter = android.graphics.ColorMatrixColorFilter(
                    android.graphics.ColorMatrix().apply { setSaturation(0f) }
                )
            } else {
                tvTitle.alpha = 1.0f
                tvArtist.alpha = 1.0f
                ivCover.alpha = 1.0f
                ivCover.clearColorFilter()
            }

            if (showCacheIndicator) {
                ivCached.visibility = View.VISIBLE
                ivCached.setImageResource(if (isCached) R.drawable.ic_cache else R.drawable.ic_music_note)
                ivCached.setColorFilter(
                    if (isCached) itemView.context.getColor(R.color.primary)
                    else itemView.context.getColor(R.color.text_disabled)
                )
            } else {
                ivCached.visibility = View.GONE
            }

            // Update cache status indicator (small icon next to title)
            ivCacheStatus?.let { indicator ->
                if (isCached) {
                    indicator.visibility = View.VISIBLE
                    indicator.setImageResource(R.drawable.ic_cache)
                    indicator.setColorFilter(itemView.context.getColor(R.color.primary))
                } else {
                    indicator.visibility = View.GONE
                }
            }

            // Update cache button state
            when {
                isCached -> {
                    btnCache.setImageResource(R.drawable.ic_cache)
                    btnCache.setColorFilter(itemView.context.getColor(R.color.primary))
                    btnCache.isEnabled = false
                    btnCache.alpha = 0.6f
                }
                isDownloading -> {
                    btnCache.setImageResource(R.drawable.ic_downloading)
                    btnCache.setColorFilter(itemView.context.getColor(R.color.primary))
                    btnCache.isEnabled = false
                    btnCache.alpha = 1.0f
                    // Add rotation animation
                    val rotateAnimation = android.view.animation.AnimationUtils.loadAnimation(itemView.context, R.anim.rotate_playing)
                    btnCache.startAnimation(rotateAnimation)
                }
                else -> {
                    btnCache.setImageResource(R.drawable.ic_download)
                    btnCache.setColorFilter(itemView.context.getColor(R.color.text_secondary))
                    btnCache.isEnabled = true
                    btnCache.alpha = 1.0f
                    btnCache.clearAnimation()
                }
            }

            Glide.with(itemView.context)
                .load(song.getCoverUrl())
                .placeholder(R.drawable.ic_music_note)
                .error(R.drawable.ic_music_note)
                .centerCrop()
                .into(ivCover)

            val isFav = favoriteIds.contains(song.id)
            updateFavoriteState(isFav, animate = false)

            itemView.setOnClickListener {
                if (!UnplayableSongsHolder.contains(song.id) || isCached) {
                    animateButtonPress(itemView)
                    onItemClick(song, position)
                }
            }
            // ponytail: 封面点击→播放页圆形扩散转场（共享元素源 View）
            ivCover.setOnClickListener {
                if (!UnplayableSongsHolder.contains(song.id) || isCached) {
                    animateButtonPress(ivCover)
                    onItemViewClick?.invoke(song, position, ivCover)
                }
            }
            itemView.setOnLongClickListener {
                onItemLongClick?.invoke(song)
                true
            }

            // Show selected state
            val isSelected = selectedIds.contains(song.id)
            if (isSelected) {
                itemView.alpha = 0.7f
                itemView.setBackgroundColor(itemView.context.getColor(R.color.surface_variant))
            } else {
                itemView.alpha = 1.0f
                itemView.setBackgroundColor(android.graphics.Color.TRANSPARENT)
            }

            btnFavorite.setOnClickListener {
                animateButtonPress(btnFavorite)
                onFavoriteClick?.invoke(song, !isFav)
            }
            btnCache.setOnClickListener {
                if (!isCached && !isDownloading) {
                    animateButtonPress(btnCache)
                    onCacheClick?.invoke(song)
                }
            }
        }

        fun updateFavoriteState(isFav: Boolean, animate: Boolean = true) {
            if (animate) {
                if (isFav) {
                    animateFavoriteAdd()
                } else {
                    animateFavoriteRemove()
                }
            }
            btnFavorite.setImageResource(
                if (isFav) R.drawable.ic_favorite else R.drawable.ic_favorite_border
            )
            btnFavorite.setColorFilter(
                if (isFav) itemView.context.getColor(R.color.primary)
                else itemView.context.getColor(R.color.text_secondary)
            )
        }

        /**
         * ponytail: payload 局部刷新——只更新状态相关 UI（收藏/选中/缓存/不可播放），
         * 不重跑 Glide 加载和入场动画。bind() 的轻量版。
         */
        fun updateStateOnly(song: Song) {
            val isFav = favoriteIds.contains(song.id)
            updateFavoriteState(isFav, animate = false)

            val isSelected = selectedIds.contains(song.id)
            if (isSelected) {
                itemView.alpha = 0.7f
                itemView.setBackgroundColor(itemView.context.getColor(R.color.surface_variant))
            } else {
                itemView.alpha = 1.0f
                itemView.setBackgroundColor(android.graphics.Color.TRANSPARENT)
            }

            val isCached = cachedIds.contains(song.id)
            val isDownloading = downloadingIds.contains(song.id)
            val isUnplayable = !isCached && UnplayableSongsHolder.contains(song.id)
            if (isUnplayable) {
                tvTitle.alpha = 0.4f
                tvArtist.alpha = 0.4f
                ivCover.alpha = 0.5f
                ivCover.colorFilter = android.graphics.ColorMatrixColorFilter(
                    android.graphics.ColorMatrix().apply { setSaturation(0f) }
                )
            } else {
                tvTitle.alpha = 1.0f
                tvArtist.alpha = 1.0f
                ivCover.alpha = 1.0f
                ivCover.clearColorFilter()
            }
        }

        private fun animateButtonPress(view: View) {
            val scaleDownX = ObjectAnimator.ofFloat(view, "scaleX", 1f, 0.95f).apply {
                duration = 100
                interpolator = DecelerateInterpolator()
            }
            val scaleDownY = ObjectAnimator.ofFloat(view, "scaleY", 1f, 0.95f).apply {
                duration = 100
                interpolator = DecelerateInterpolator()
            }
            val scaleUpX = ObjectAnimator.ofFloat(view, "scaleX", 0.95f, 1f).apply {
                duration = 150
                interpolator = OvershootInterpolator(1.3f)
                startDelay = 100
            }
            val scaleUpY = ObjectAnimator.ofFloat(view, "scaleY", 0.95f, 1f).apply {
                duration = 150
                interpolator = OvershootInterpolator(1.3f)
                startDelay = 100
            }
            AnimatorSet().apply {
                playTogether(scaleDownX, scaleDownY)
                playTogether(scaleUpX, scaleUpY)
                start()
            }
        }

        private fun animateFavoriteAdd() {
            val scaleUpX = ObjectAnimator.ofFloat(btnFavorite, "scaleX", 1f, 1.3f).apply {
                duration = 150
                interpolator = DecelerateInterpolator()
            }
            val scaleUpY = ObjectAnimator.ofFloat(btnFavorite, "scaleY", 1f, 1.3f).apply {
                duration = 150
                interpolator = DecelerateInterpolator()
            }
            val scaleDownX = ObjectAnimator.ofFloat(btnFavorite, "scaleX", 1.3f, 1f).apply {
                duration = 200
                interpolator = OvershootInterpolator(1.1f)
                startDelay = 150
            }
            val scaleDownY = ObjectAnimator.ofFloat(btnFavorite, "scaleY", 1.3f, 1f).apply {
                duration = 200
                interpolator = OvershootInterpolator(1.1f)
                startDelay = 150
            }
            AnimatorSet().apply {
                playTogether(scaleUpX, scaleUpY)
                playTogether(scaleDownX, scaleDownY)
                start()
            }
        }

        private fun animateFavoriteRemove() {
            val scaleDownX = ObjectAnimator.ofFloat(btnFavorite, "scaleX", 1f, 0.8f).apply {
                duration = 100
                interpolator = AccelerateDecelerateInterpolator()
            }
            val scaleDownY = ObjectAnimator.ofFloat(btnFavorite, "scaleY", 1f, 0.8f).apply {
                duration = 100
                interpolator = AccelerateDecelerateInterpolator()
            }
            val scaleUpX = ObjectAnimator.ofFloat(btnFavorite, "scaleX", 0.8f, 1f).apply {
                duration = 150
                interpolator = DecelerateInterpolator()
                startDelay = 100
            }
            val scaleUpY = ObjectAnimator.ofFloat(btnFavorite, "scaleY", 0.8f, 1f).apply {
                duration = 150
                interpolator = DecelerateInterpolator()
                startDelay = 100
            }
            AnimatorSet().apply {
                playTogether(scaleDownX, scaleDownY)
                playTogether(scaleUpX, scaleUpY)
                start()
            }
        }
    }

    class SongDiffCallback : DiffUtil.ItemCallback<Song>() {
        override fun areItemsTheSame(oldItem: Song, newItem: Song): Boolean =
            oldItem.id == newItem.id

        override fun areContentsTheSame(oldItem: Song, newItem: Song): Boolean =
            oldItem == newItem
    }

    companion object {
        // ponytail: 源标签映射——(显示文本, 品牌色)。
        // 汽水色从 #FF9500 改为 #C2410C 深橙，白字对比度从 2.2:1 提升到 5.4:1（达 WCAG AA）
        private fun sourceMeta(ctx: android.content.Context, source: String): Pair<String, Int>? = when (source) {
            "netease" -> "网易" to ContextCompat.getColor(ctx, R.color.mf_platform_netease)
            "tencent" -> "QQ" to ContextCompat.getColor(ctx, R.color.mf_platform_qq)
            "kugou" -> "酷狗" to ContextCompat.getColor(ctx, R.color.mf_platform_kugou)
            "qishui" -> "汽水" to ContextCompat.getColor(ctx, R.color.mf_platform_soda)
            else -> null
        }

        private fun applySourceLabel(tv: TextView, source: String) {
            val meta = sourceMeta(tv.context, source)
            if (meta == null) {
                tv.visibility = View.GONE
                return
            }
            tv.text = meta.first
            tv.visibility = View.VISIBLE
            val radius = tv.resources.displayMetrics.density * 3f
            tv.background = android.graphics.drawable.GradientDrawable().apply {
                setColor(meta.second)
                cornerRadius = radius
            }
        }
    }
}