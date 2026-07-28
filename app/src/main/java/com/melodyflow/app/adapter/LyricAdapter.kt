package com.melodyflow.app.adapter

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.melodyflow.app.R
import com.melodyflow.app.model.LyricLine
import com.melodyflow.app.util.CoverPalette

/**
 * ponytail: 歌词全屏 Adapter — 颜色跟随封面色彩渗透（CoverColorScheme），
 * 动画器下沉到 ViewHolder 级别修复共享闪烁，滚动用减速插值。
 */
class LyricAdapter : RecyclerView.Adapter<LyricAdapter.LyricViewHolder>() {

    private val lyrics = mutableListOf<LyricLine>()
    private var currentIndex = -1

    // V3.6: 歌词情绪高亮 — beat/FFT 驱动
    private var beatLevel = 0f
    private var fftBands: FloatArray? = null
    private var currentLyricView: TextView? = null

    // V3.6: 封面色彩渗透 — null 时回退白色
    private var colorScheme: CoverPalette.CoverColorScheme? = null

    companion object {
        const val SIZE_ACTIVE = 18f
        const val SIZE_INACTIVE = 14f
        const val ALPHA_PAST = 0.5f
        const val ALPHA_FUTURE = 0.35f
        const val ANIM_DURATION = 350L
        val COLOR_INTERPOLATOR = AccelerateDecelerateInterpolator()
        val SIZE_INTERPOLATOR = OvershootInterpolator(0.8f)

        // ponytail: 高潮检测 — FFT 后 1/3 频段平均能量 > 0.45 判为高潮。天花板：固定阈值，不随歌曲动态调整。
        private const val CLIMAX_THRESHOLD = 0.45f

        // ponytail: 纯函数 — 计算高频段平均能量。自检用。
        fun computeHighFreqEnergy(bands: FloatArray): Float {
            val highStart = (bands.size * 2 / 3)
            if (highStart >= bands.size) return 0f
            var sum = 0f
            for (i in highStart until bands.size) sum += bands[i]
            return sum / (bands.size - highStart)
        }
    }

    private fun withAlpha(color: Int, alpha: Float): Int =
        (color and 0x00FFFFFF) or ((alpha * 255).toInt().coerceIn(0, 255) shl 24)

    // ponytail: 颜色跟随封面色彩渗透，null 时回退白色保证可读性
    private fun getActiveColor(): Int = colorScheme?.textPrimary ?: 0xFFFFFFFF.toInt()
    private fun getPastColor(): Int = withAlpha(colorScheme?.textSecondary ?: 0xFFFFFFFF.toInt(), ALPHA_PAST)
    private fun getFutureColor(): Int = withAlpha(colorScheme?.textPrimary ?: 0xFFFFFFFF.toInt(), ALPHA_FUTURE)
    private fun getActiveBgColor(): Int = withAlpha(colorScheme?.primary ?: 0xFFFFFFFF.toInt(), 0.12f)

    /** ponytail: 封面色变化时调用，全量刷新让所有行更新颜色 */
    fun setColorScheme(scheme: CoverPalette.CoverColorScheme) {
        colorScheme = scheme
        notifyDataSetChanged()
    }

    fun setLyrics(newLyrics: List<LyricLine>) {
        lyrics.clear()
        lyrics.addAll(newLyrics)
        currentIndex = -1
        notifyDataSetChanged()
    }

    fun setCurrentIndex(index: Int) {
        if (currentIndex != index) {
            val oldIndex = currentIndex
            currentIndex = index
            if (oldIndex >= 0) notifyItemChanged(oldIndex, "update")
            if (index >= 0) notifyItemChanged(index, "update")
        }
    }

    fun getCurrentIndex(): Int = currentIndex

    // V3.6: beat/FFT 驱动 — 直接更新当前行 TextView，避免 RecyclerView 重绑开销
    fun setBeatLevel(level: Float) {
        beatLevel = level
        currentLyricView?.let { tv ->
            val pulseSize = SIZE_ACTIVE + level * 4f
            tv.textSize = pulseSize
            applyClimaxEffect(tv)
        }
    }

    fun setFftBands(bands: FloatArray) {
        fftBands = bands
        currentLyricView?.let { tv ->
            applyClimaxEffect(tv)
        }
    }

    private fun applyClimaxEffect(tv: TextView) {
        val bands = fftBands
        val isClimax = bands != null && computeHighFreqEnergy(bands) > CLIMAX_THRESHOLD
        val glowColor = colorScheme?.primary ?: Color.WHITE
        if (isClimax) {
            tv.setShadowLayer(12f, 0f, 0f, withAlpha(glowColor, 0.7f))
            tv.setTypeface(null, Typeface.BOLD)
        } else {
            tv.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
        }
    }

    fun updatePosition(position: Long) {
        val index = lyrics.indexOfLast { it.time <= position }
        if (index != currentIndex) {
            setCurrentIndex(index)
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): LyricViewHolder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_lyric, parent, false)
        return LyricViewHolder(view)
    }

    override fun onBindViewHolder(holder: LyricViewHolder, position: Int) {
        holder.bind(lyrics[position], position == currentIndex)
    }

    override fun onBindViewHolder(holder: LyricViewHolder, position: Int, payloads: MutableList<Any>) {
        if (payloads.isEmpty()) {
            super.onBindViewHolder(holder, position, payloads)
        } else {
            val isCurrent = position == currentIndex
            holder.animateToState(position, isCurrent)
        }
    }

    override fun getItemCount(): Int = lyrics.size

    private fun createRoundedBackground(): GradientDrawable {
        val dp = 8f
        return GradientDrawable().apply {
            setColor(getActiveBgColor())
            cornerRadius = TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, dp,
                android.content.res.Resources.getSystem().displayMetrics
            )
        }
    }

    inner class LyricViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val tvLyric: TextView = itemView.findViewById(R.id.tvLyric)

        // ponytail: 动画器下沉到 ViewHolder — 修复旧行动画被新行取消的闪烁 bug
        private var colorAnim: ValueAnimator? = null
        private var sizeAnim: ValueAnimator? = null
        private var alphaAnim: ValueAnimator? = null
        private var scaleAnim: ValueAnimator? = null

        fun bind(lyric: LyricLine, isCurrent: Boolean) {
            tvLyric.text = lyric.text
            // ponytail: bind 是全量重建，直接设最终态不走动画
            cancelAnimations()
            tvLyric.elevation = 0f
            tvLyric.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)

            if (isCurrent) {
                currentLyricView = tvLyric
                tvLyric.setTextColor(getActiveColor())
                tvLyric.textSize = SIZE_ACTIVE + beatLevel * 4f
                tvLyric.setTypeface(null, Typeface.BOLD)
                tvLyric.alpha = 1f
                tvLyric.scaleX = 1f
                tvLyric.scaleY = 1f
                tvLyric.background = createRoundedBackground()
                tvLyric.setPadding(
                    dpToPx(8f).toInt(), dpToPx(4f).toInt(),
                    dpToPx(8f).toInt(), dpToPx(4f).toInt()
                )
                applyClimaxEffect(tvLyric)
            } else {
                tvLyric.setTypeface(null, Typeface.NORMAL)
                tvLyric.background = null
                tvLyric.setPadding(0, 0, 0, 0)
                tvLyric.scaleX = 1f
                tvLyric.scaleY = 1f
                val pos = adapterPosition
                if (pos >= 0 && pos < this@LyricAdapter.currentIndex) {
                    tvLyric.setTextColor(getPastColor())
                    tvLyric.textSize = SIZE_INACTIVE
                    tvLyric.alpha = ALPHA_PAST
                } else {
                    tvLyric.setTextColor(getFutureColor())
                    tvLyric.textSize = SIZE_INACTIVE
                    tvLyric.alpha = ALPHA_FUTURE
                }
            }
        }

        /** ponytail: 增量更新（payload），走平滑动画 — 颜色/大小/透明度/缩放 */
        fun animateToState(position: Int, isCurrent: Boolean) {
            cancelAnimations()

            val targetColor: Int
            val targetSize: Float
            val targetAlpha: Float

            if (isCurrent) {
                targetColor = getActiveColor()
                targetSize = SIZE_ACTIVE
                targetAlpha = 1f
                currentLyricView = tvLyric
            } else if (position < currentIndex) {
                targetColor = getPastColor()
                targetSize = SIZE_INACTIVE
                targetAlpha = ALPHA_PAST
            } else {
                targetColor = getFutureColor()
                targetSize = SIZE_INACTIVE
                targetAlpha = ALPHA_FUTURE
            }

            // 颜色动画 — ArgbEvaluator 平滑过渡
            colorAnim = ValueAnimator.ofObject(ArgbEvaluator(), tvLyric.currentTextColor, targetColor).apply {
                duration = ANIM_DURATION
                interpolator = COLOR_INTERPOLATOR
                addUpdateListener { tvLyric.setTextColor(it.animatedValue as Int) }
                start()
            }

            // 大小动画 — OvershootInterpolator 轻微回弹，参考 Apple Music 效果
            val currentSize = tvLyric.textSize / tvLyric.resources.displayMetrics.scaledDensity
            sizeAnim = ValueAnimator.ofFloat(currentSize, targetSize).apply {
                duration = ANIM_DURATION
                interpolator = SIZE_INTERPOLATOR
                addUpdateListener { tvLyric.textSize = it.animatedValue as Float }
                start()
            }

            // 透明度动画
            alphaAnim = ValueAnimator.ofFloat(tvLyric.alpha, targetAlpha).apply {
                duration = ANIM_DURATION
                interpolator = COLOR_INTERPOLATOR
                addUpdateListener { tvLyric.alpha = it.animatedValue as Float }
                start()
            }

            // 缩放动画 — 当前行 0.92→1.0 弹出，非当前行 1.0→0.95 收缩
            val targetScale = if (isCurrent) 1f else 0.95f
            scaleAnim = ValueAnimator.ofFloat(tvLyric.scaleX, targetScale).apply {
                duration = ANIM_DURATION
                interpolator = SIZE_INTERPOLATOR
                addUpdateListener {
                    val v = it.animatedValue as Float
                    tvLyric.scaleX = v
                    tvLyric.scaleY = v
                }
                start()
            }

            // 字体/背景立即切换（动画开销不值得）
            if (isCurrent) {
                tvLyric.setTypeface(null, Typeface.BOLD)
                tvLyric.background = createRoundedBackground()
                tvLyric.setPadding(
                    dpToPx(8f).toInt(), dpToPx(4f).toInt(),
                    dpToPx(8f).toInt(), dpToPx(4f).toInt()
                )
                applyClimaxEffect(tvLyric)
            } else {
                tvLyric.setTypeface(null, Typeface.NORMAL)
                tvLyric.background = null
                tvLyric.setPadding(0, 0, 0, 0)
                tvLyric.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
            }
        }

        private fun cancelAnimations() {
            colorAnim?.cancel()
            sizeAnim?.cancel()
            alphaAnim?.cancel()
            scaleAnim?.cancel()
        }

        private fun dpToPx(dp: Float): Float {
            return TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, dp, tvLyric.resources.displayMetrics
            )
        }
    }
}
