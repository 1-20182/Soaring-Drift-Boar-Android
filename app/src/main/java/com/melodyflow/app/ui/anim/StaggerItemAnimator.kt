package com.melodyflow.app.ui.anim

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ObjectAnimator
import android.view.View
import android.view.animation.DecelerateInterpolator
import androidx.recyclerview.widget.DefaultItemAnimator
import androidx.recyclerview.widget.RecyclerView

/**
 * V22→V23: RecyclerView stagger 入场动画 — 逐项 slideFromBottom + fadeIn。
 * 每项延迟 30ms（最多 300ms），时长 280ms，DecelerateInterpolator(1.5f)。
 * ponytail: 不继承 DefaultItemAnimator.animateAdd — 它会二次设置 alpha=0 导致冲突。
 * 直接自己管 add 动画，保留 change/move/remove 默认动画。
 */
class StaggerItemAnimator : DefaultItemAnimator() {

    override fun animateAdd(holder: RecyclerView.ViewHolder): Boolean {
        // ponytail: 不调 super.animateAdd — DefaultItemAnimator 会设 alpha=0 并创建自己的 fadeIn，
        // 与我们的 ObjectAnimator 冲突（双重动画 = 卡顿/闪烁）
        val view = holder.itemView
        view.translationY = 40f
        view.alpha = 0f
        val delay = (holder.bindingAdapterPosition * 30L).coerceAtMost(300L)

        val slideUp = ObjectAnimator.ofFloat(view, View.TRANSLATION_Y, 40f, 0f).apply {
            duration = 280
            startDelay = delay
            interpolator = DecelerateInterpolator(1.5f)
        }
        val fadeIn = ObjectAnimator.ofFloat(view, View.ALPHA, 0f, 1f).apply {
            duration = 280
            startDelay = delay
            interpolator = DecelerateInterpolator(1.5f)
        }

        // 动画结束后通知 ItemAnimator 回调（必须，否则 RecyclerView 认为动画还在跑）
        fadeIn.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                dispatchAddFinished(holder)
                // 清理：确保最终状态正确
                view.translationY = 0f
                view.alpha = 1f
            }
        })

        slideUp.start()
        fadeIn.start()
        return true  // ponytail: 不调 super，自己管
    }

    override fun animateMove(holder: RecyclerView.ViewHolder, fromX: Int, fromY: Int, toX: Int, toY: Int): Boolean {
        // 重置 translationY/alpha 避免 stagger 残留
        holder.itemView.translationY = 0f
        holder.itemView.alpha = 1f
        return super.animateMove(holder, fromX, fromY, toX, toY)
    }

    override fun endAnimation(holder: RecyclerView.ViewHolder) {
        // 清理：取消可能还在跑的 stagger 动画
        holder.itemView.animate().cancel()
        holder.itemView.translationY = 0f
        holder.itemView.alpha = 1f
        super.endAnimation(holder)
    }
}
