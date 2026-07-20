package com.melodyflow.app.ui.anim

import android.animation.ObjectAnimator
import android.view.View
import android.view.animation.DecelerateInterpolator
import androidx.recyclerview.widget.DefaultItemAnimator
import androidx.recyclerview.widget.RecyclerView

/**
 * V22: RecyclerView stagger 入场动画 — 逐项 slideFromBottom + fadeIn。
 * 每项延迟 30ms（最多 300ms），时长 280ms，DecelerateInterpolator(1.5f)。
 * ponytail: 继承 DefaultItemAnimator 保留 change/move/remove 默认动画，只覆盖 add。
 */
class StaggerItemAnimator : DefaultItemAnimator() {

    override fun animateAdd(holder: RecyclerView.ViewHolder): Boolean {
        val view = holder.itemView
        // 初始状态：从底部偏移 + 透明
        view.translationY = 40f
        view.alpha = 0f
        // stagger delay：最多 300ms
        val delay = (holder.adapterPosition * 30L).coerceAtMost(300L)
        ObjectAnimator.ofFloat(view, View.TRANSLATION_Y, 40f, 0f).apply {
            duration = 280
            startDelay = delay
            interpolator = DecelerateInterpolator(1.5f)
            start()
        }
        ObjectAnimator.ofFloat(view, View.ALPHA, 0f, 1f).apply {
            duration = 280
            startDelay = delay
            interpolator = DecelerateInterpolator(1.5f)
            start()
        }
        return super.animateAdd(holder)
    }

    override fun animateMove(holder: RecyclerView.ViewHolder, fromX: Int, fromY: Int, toX: Int, toY: Int): Boolean {
        // 重置 translationY 避免 stagger 残留
        holder.itemView.translationY = 0f
        holder.itemView.alpha = 1f
        return super.animateMove(holder, fromX, fromY, toX, toY)
    }
}
