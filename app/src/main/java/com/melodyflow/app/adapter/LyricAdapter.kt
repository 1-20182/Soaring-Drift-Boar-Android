package com.melodyflow.app.adapter

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.melodyflow.app.R
import com.melodyflow.app.model.LyricLine

class LyricAdapter : RecyclerView.Adapter<LyricAdapter.LyricViewHolder>() {

    private val lyrics = mutableListOf<LyricLine>()
    private var currentIndex = -1

    // Reusable animator set to avoid excessive object creation
    private var colorAnimator: ValueAnimator? = null
    private var sizeAnimator: ValueAnimator? = null
    private var alphaAnimator: ValueAnimator? = null

    companion object {
        const val SIZE_ACTIVE = 18f
        const val SIZE_INACTIVE = 14f
        const val ALPHA_PAST = 0.6f
        const val ALPHA_FUTURE = 0.4f
        const val ANIM_DURATION = 300L
        val INTERPOLATOR = AccelerateDecelerateInterpolator()
    }

    /**
     * ponytail: 歌词 overlay 背景是模糊封面（恒深色），文字强制白色系保证可读性。
     * - 当前行：纯白
     * - 已唱/未唱行：白 + alpha（0.6 / 0.4）
     * - 当前行背景：白 10% alpha
     */
    private fun withAlpha(color: Int, alpha: Float): Int =
        (color and 0x00FFFFFF) or ((alpha * 255).toInt().coerceIn(0, 255) shl 24)

    // ponytail: 歌词 overlay 背景是模糊封面（恒深色），文字强制白色系保证可读性，不跟随主题
    private fun getActiveColor(context: Context): Int = 0xFFFFFFFF.toInt()
    private fun getPastColor(context: Context): Int = withAlpha(0xFFFFFFFF.toInt(), ALPHA_PAST)
    private fun getFutureColor(context: Context): Int = withAlpha(0xFFFFFFFF.toInt(), ALPHA_FUTURE)
    private fun getActiveBgColor(context: Context): Int = withAlpha(0xFFFFFFFF.toInt(), 0.1f)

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
            animateLyricChange(holder.tvLyric, position, isCurrent)
        }
    }

    override fun getItemCount(): Int = lyrics.size

    private fun animateLyricChange(tvLyric: TextView, position: Int, isCurrent: Boolean) {
        val context = tvLyric.context

        colorAnimator?.cancel()
        sizeAnimator?.cancel()
        alphaAnimator?.cancel()

        val targetColor: Int
        val targetSize: Float
        val targetAlpha: Float

        if (isCurrent) {
            targetColor = getActiveColor(context)
            targetSize = SIZE_ACTIVE
            targetAlpha = 1f
        } else if (position < currentIndex) {
            targetColor = getPastColor(context)
            targetSize = SIZE_INACTIVE
            targetAlpha = ALPHA_PAST
        } else {
            targetColor = getFutureColor(context)
            targetSize = SIZE_INACTIVE
            targetAlpha = ALPHA_FUTURE
        }

        colorAnimator = ValueAnimator.ofObject(ArgbEvaluator(), tvLyric.currentTextColor, targetColor).apply {
            duration = ANIM_DURATION
            interpolator = INTERPOLATOR
            addUpdateListener { animator ->
                tvLyric.setTextColor(animator.animatedValue as Int)
            }
            start()
        }

        val currentSize = tvLyric.textSize / context.resources.displayMetrics.scaledDensity
        sizeAnimator = ValueAnimator.ofFloat(currentSize, targetSize).apply {
            duration = ANIM_DURATION
            interpolator = INTERPOLATOR
            addUpdateListener { animator ->
                tvLyric.textSize = animator.animatedValue as Float
            }
            start()
        }

        alphaAnimator = ValueAnimator.ofFloat(tvLyric.alpha, targetAlpha).apply {
            duration = ANIM_DURATION
            interpolator = INTERPOLATOR
            addUpdateListener { animator ->
                tvLyric.alpha = animator.animatedValue as Float
            }
            start()
        }

        if (isCurrent) {
            tvLyric.setTypeface(null, Typeface.BOLD)
            tvLyric.background = createRoundedBackground(context)
            tvLyric.setPadding(
                dpToPx(8f, context).toInt(),
                dpToPx(4f, context).toInt(),
                dpToPx(8f, context).toInt(),
                dpToPx(4f, context).toInt()
            )
        } else {
            tvLyric.setTypeface(null, Typeface.NORMAL)
            tvLyric.background = null
            tvLyric.setPadding(0, 0, 0, 0)
        }
    }

    private fun createRoundedBackground(context: Context): GradientDrawable {
        val radiusPx = dpToPx(8f, context)
        return GradientDrawable().apply {
            setColor(getActiveBgColor(context))
            cornerRadius = radiusPx
        }
    }

    private fun dpToPx(dp: Float, context: Context): Float {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, dp, context.resources.displayMetrics
        )
    }

    inner class LyricViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        val tvLyric: TextView = itemView.findViewById(R.id.tvLyric)

        fun bind(lyric: LyricLine, isCurrent: Boolean) {
            val context = itemView.context
            tvLyric.text = lyric.text
            tvLyric.elevation = 0f
            tvLyric.setTypeface(null, Typeface.NORMAL)
            tvLyric.background = null
            tvLyric.setPadding(0, 0, 0, 0)

            if (isCurrent) {
                tvLyric.setTextColor(getActiveColor(context))
                tvLyric.textSize = SIZE_ACTIVE
                tvLyric.setTypeface(null, Typeface.BOLD)
                tvLyric.alpha = 1f
                tvLyric.background = createRoundedBackground(context)
                tvLyric.setPadding(
                    dpToPx(8f, context).toInt(),
                    dpToPx(4f, context).toInt(),
                    dpToPx(8f, context).toInt(),
                    dpToPx(4f, context).toInt()
                )
            } else {
                val pos = adapterPosition
                if (pos >= 0 && pos < this@LyricAdapter.currentIndex) {
                    tvLyric.setTextColor(getPastColor(context))
                    tvLyric.textSize = SIZE_INACTIVE
                    tvLyric.alpha = ALPHA_PAST
                } else {
                    tvLyric.setTextColor(getFutureColor(context))
                    tvLyric.textSize = SIZE_INACTIVE
                    tvLyric.alpha = ALPHA_FUTURE
                }
            }
        }
    }
}
