package com.melodyflow.app.ui.view

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.content.Context
import android.graphics.Color
import android.graphics.Outline
import android.text.TextUtils
import android.util.AttributeSet
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.LinearSnapHelper
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.melodyflow.app.R
import com.melodyflow.app.model.Song
import com.melodyflow.app.ui.view.lga.LgaMotion
import kotlin.math.abs
import androidx.core.content.ContextCompat

/**
 * ponytail: V14 cover-flow 播放队列 overlay — rootLayout 的兄弟节点（挂在 android.R.id.content）。
 *
 * 布局（用户反馈"边缘显示封面 + 中间显示详细信息"）：
 * - 左侧/中间：大封面（220dp）+ 歌名 + 歌手 — 跟随 snap 滚动实时更新
 * - 右侧边缘：90dp 方形封面列表（cover-flow 3D 堆叠，中间大正面、两侧斜侧变小）
 *
 * 转场：overlay 从右半屏滑入 + 淡入。不旋转 rootLayout — 银河粒子和底部按钮保持全屏/独立
 * （用户反馈"旋转导致整个页面单一化，粒子动画和按钮不应跟着转"）。
 *
 * scrim 仅 5% dim — 让 rootLayout 的粒子动画透过。
 *
 * 天花板（YAGNI）：无拖拽排序/滑动删除 → ItemTouchHelper；无实时毛玻璃 → RenderEffect API31+
 */
class CoverQueueOverlay @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : FrameLayout(context, attrs) {

    // V22: 外部关闭回调 — 让 PlayerActivity 在 overlay dismiss 时恢复 UI 状态
    var onDismiss: (() -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val rv: RecyclerView
    private val snapHelper = LinearSnapHelper()
    private val adapter = QueueAdapter { index -> onPickCallback?.invoke(index) }
    private var onPickCallback: ((Int) -> Unit)? = null

    private val ivDetailCover: ImageView
    private val tvDetailName: TextView
    private val tvDetailArtist: TextView

    @Volatile private var isShowing = false
    private var currentAnimator: AnimatorSet? = null
    private var screenWidth = 0
    private var lastDetailPos = -1   // V15: 翻牌动画 — 跟踪 snap 位置变化

    init {
        isClickable = true
        // ponytail: 5% dim — 让 rootLayout 银河粒子透过（30% 太暗 + root alpha 0.85 → "完全没有特效"）
        setBackgroundColor(ContextCompat.getColor(context, R.color.overlay_scrim_soft))

        // ===== 中间详情区（大封面 + 歌名 + 歌手）=====
        val detailContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            layoutParams = LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = Gravity.CENTER
                marginStart = (20 * density).toInt()
                marginEnd = (160 * density).toInt()  // 避开右侧 rv（140dp + 20dp 间距）
            }
        }
        ivDetailCover = ImageView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                (200 * density).toInt(), (200 * density).toInt()
            )
            scaleType = ImageView.ScaleType.CENTER_CROP
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, 16f * density)
                }
            }
            clipToOutline = true
            setImageResource(R.drawable.ic_music_note)
            // V15: 点击中间专辑 → 切换播放（非退出）；点击空白处才退出
            setOnClickListener {
                if (isShowing && lastDetailPos >= 0) {
                    onPickCallback?.invoke(lastDetailPos)
                }
            }
        }
        tvDetailName = TextView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = (16 * density).toInt() }
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            textSize = 18f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        tvDetailArtist = TextView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = (4 * density).toInt() }
            gravity = Gravity.CENTER
            setTextColor(ContextCompat.getColor(context, R.color.overlay_text_secondary))
            textSize = 14f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        detailContainer.addView(ivDetailCover)
        detailContainer.addView(tvDetailName)
        detailContainer.addView(tvDetailArtist)
        addView(detailContainer)

        // ===== 右侧边缘封面列表（cover-flow）=====
        rv = RecyclerView(context).apply {
            layoutParams = LayoutParams((140 * density).toInt(), ViewGroup.LayoutParams.MATCH_PARENT).apply {
                gravity = Gravity.END or Gravity.CENTER_VERTICAL
            }
            setHasFixedSize(true)
            itemAnimator = null
            overScrollMode = View.OVER_SCROLL_NEVER
            layoutManager = CoverFlowLayoutManager(context)
            clipToPadding = false
            setPadding(0, (60 * density).toInt(), 0, (60 * density).toInt())
        }
        snapHelper.attachToRecyclerView(rv)
        rv.adapter = adapter
        addView(rv)

        rv.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                if (newState == RecyclerView.SCROLL_STATE_IDLE) {
                    updateDetailFromSnap()
                }
            }
        })

        setOnClickListener { if (isShowing) { hide(); onDismiss?.invoke() } }
    }

    private fun updateDetailFromSnap() {
        val lm = rv.layoutManager as? LinearLayoutManager ?: return
        val snapView = snapHelper.findSnapView(lm) ?: return
        val pos = lm.getPosition(snapView)
        if (pos == lastDetailPos) return
        lastDetailPos = pos
        // V15: 翻牌动画 — rotationY 0→90（换内容）→0，给"切换"以动画感
        ivDetailCover.animate().cancel()
        ivDetailCover.animate()
            .rotationY(90f)
            .setDuration(LgaMotion.DUR_FAST)
            .withEndAction {
                adapter.bindDetail(pos, ivDetailCover, tvDetailName, tvDetailArtist)
                ivDetailCover.animate().rotationY(0f).setDuration(LgaMotion.DUR_FAST).start()
            }
            .start()
    }

    fun submit(songs: List<Song>, currentId: String?) {
        adapter.submit(songs, currentId)
        lastDetailPos = -1  // 重置，强制下次 updateDetailFromSnap 触发
        post {
            // ponytail: 列表已旋转使当前歌在 index 0，滚动到 0 即可
            val lm = rv.layoutManager as? LinearLayoutManager ?: return@post
            val itemHeight = (130 * density).toInt()
            val offset = ((rv.height - itemHeight) / 2).coerceAtLeast(0)
            lm.scrollToPositionWithOffset(0, offset)
            updateDetailFromSnap()
            // ponytail: 热更新 — overlay 已显示时切歌，立即更新详情区（消除断层感）
            if (isShowing) {
                adapter.bindDetail(0, ivDetailCover, tvDetailName, tvDetailArtist)
            }
        }
    }

    /**
     * 进入转场：overlay 从右半屏滑入 + 淡入。不旋转 rootLayout — 银河粒子和底部按钮保持全屏/独立。
     */
    fun show(root: View, onPick: (Int) -> Unit) {
        onPickCallback = onPick
        screenWidth = root.width
        visibility = VISIBLE
        alpha = 0f
        translationX = screenWidth * 0.5f

        currentAnimator?.cancel()
        val enter = AnimatorSet().apply {
            playTogether(
                ObjectAnimator.ofFloat(this@CoverQueueOverlay, "translationX", screenWidth * 0.5f, 0f),
                ObjectAnimator.ofFloat(this@CoverQueueOverlay, "alpha", 0f, 1f)
            )
            // 面板进入统一令牌：DUR_SLOW + ease-decelerate（原 450ms + AccelerateDecelerate）
            duration = LgaMotion.DUR_SLOW
            interpolator = LgaMotion.decelerate(context)
        }
        isShowing = true
        currentAnimator = enter
        enter.start()
        post { updateDetailFromSnap() }
    }

    /** 退出转场：反向滑出 + 淡出，结束 visibility=GONE。 */
    fun hide() {
        if (!isShowing) return
        currentAnimator?.cancel()
        val exit = AnimatorSet().apply {
            playTogether(
                ObjectAnimator.ofFloat(this@CoverQueueOverlay, "translationX", 0f, screenWidth * 0.5f),
                ObjectAnimator.ofFloat(this@CoverQueueOverlay, "alpha", 1f, 0f)
            )
            duration = LgaMotion.DUR_MEDIUM
            interpolator = LgaMotion.accelerate(context)
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    visibility = GONE
                    isShowing = false
                }
            })
        }
        currentAnimator = exit
        exit.start()
    }

    fun isQueueShowing(): Boolean = isShowing

    fun attach(parent: ViewGroup) {
        if (parent !== this.parent) {
            (this.parent as? ViewGroup)?.removeView(this)
            parent.addView(this, ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            ))
        }
        visibility = GONE
        alpha = 0f
    }

    fun detach() {
        currentAnimator?.cancel()
        (parent as? ViewGroup)?.removeView(this)
        isShowing = false
    }

    /**
     * ponytail: cover-flow 变换 — 提取为纯函数便于单测。
     * 入参 distanceRatio: 卡片中点相对 rv 中心的偏移 / 卡片高度，钳到 [-1,1]。
     * 返回 (rotationY, scale, alpha)。中心 0°/1/1，两侧 ±35° 对称扇形。
     */
    inner class CoverFlowLayoutManager(context: Context) :
        LinearLayoutManager(context, VERTICAL, false) {

        override fun scrollVerticallyBy(dy: Int, recycler: RecyclerView.Recycler?, state: RecyclerView.State?): Int {
            val consumed = super.scrollVerticallyBy(dy, recycler, state)
            applyCoverFlow()
            return consumed
        }

        override fun onLayoutCompleted(state: RecyclerView.State?) {
            super.onLayoutCompleted(state)
            applyCoverFlow()
        }

        private fun applyCoverFlow() {
            val center = height / 2f
            val camDist = density * 1500
            for (i in 0 until childCount) {
                val v = getChildAt(i) ?: continue
                val mid = (v.top + v.bottom) / 2f
                val d = if (v.height > 0) ((mid - center) / v.height) else 0f
                val (rot, scale, alpha) = coverFlowTransform(d)
                v.cameraDistance = camDist
                v.rotationY = rot
                v.scaleX = scale
                v.scaleY = scale
                v.alpha = alpha
                v.translationZ = (1f - abs(d).coerceAtMost(1f)) * 8f * density
            }
        }
    }

    private inner class QueueAdapter(private val onClick: (Int) -> Unit) :
        RecyclerView.Adapter<QueueAdapter.VH>() {

        private val items = mutableListOf<Song>()
        private var currentId: String? = null
        // ponytail: 旋转偏移——adapter position → 原始 playlist index 的映射
        private var rotationOffset = 0

        fun submit(songs: List<Song>, currentId: String?) {
            items.clear()
            this.currentId = currentId
            val pos = songs.indexOfFirst { it.id == currentId }
            rotationOffset = pos.coerceAtLeast(0)
            if (pos > 0) {
                items.addAll(songs.subList(pos, songs.size))
                items.addAll(songs.subList(0, pos))
            } else {
                items.addAll(songs)
            }
            notifyDataSetChanged()
        }

        /** 绑定中间详情区（大封面 + 歌名 + 歌手）— 由 snap 滚动停止后触发。 */
        fun bindDetail(pos: Int, iv: ImageView, tvName: TextView, tvArtist: TextView) {
            if (pos !in items.indices) return
            val song = items[pos]
            tvName.text = song.name
            tvArtist.text = song.artist
            loadCover(iv, song)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val view = LayoutInflater.from(parent.context).inflate(R.layout.item_cover_card, parent, false)
            return VH(view)
        }

        override fun onBindViewHolder(holder: VH, position: Int) {
            val song = items[position]
            val isNow = song.id == currentId
            holder.bind(song, isNow)
            // ponytail: 映射回原始 playlist index（旋转后 adapter[0] = original[rotationOffset]）
            val originalIndex = if (items.size > 0) (position + rotationOffset) % items.size else position
            holder.itemView.setOnClickListener { onClick(originalIndex) }
        }

        override fun getItemCount() = items.size

        private fun loadCover(iv: ImageView, song: Song) {
            val url = song.getCoverUrl()
            if (url.isNotBlank()) {
                Glide.with(iv).load(url).centerCrop()
                    .placeholder(R.drawable.ic_music_note)
                    .error(R.drawable.ic_music_note)
                    .into(iv)
            } else {
                iv.setImageResource(R.drawable.ic_music_note)
            }
        }

        inner class VH(view: View) : RecyclerView.ViewHolder(view) {
            private val ivCover: ImageView = view.findViewById(R.id.ivCover)

            fun bind(song: Song, isNow: Boolean) {
                loadCover(ivCover, song)
                itemView.setBackgroundResource(if (isNow) R.drawable.bg_queue_item_now else 0)
            }
        }
    }

    // B 动效重建：本地 ENTER_DURATION(450) / EXIT_DURATION(300) 常量已删除 ——
    // 统一取 LgaMotion.DUR_SLOW（进入）/ LgaMotion.DUR_MEDIUM（退出），
    // 与全 App 面板/覆盖层同一套时长档位与缓动来源。
}

/** cover-flow 变换纯函数（顶层，便于单测，无 View 依赖）。 */
internal fun coverFlowTransform(distanceRatio: Float): Triple<Float, Float, Float> {
    val d = distanceRatio.coerceIn(-1f, 1f)
    val ad = abs(d)
    return Triple(d * 35f, 1f - ad * 0.25f, 1f - ad * 0.3f)
}
