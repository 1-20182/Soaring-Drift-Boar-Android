package com.melodyflow.app.ui.anim

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ObjectAnimator
import android.view.View
import com.melodyflow.app.ui.view.lga.LgaMotion
import androidx.recyclerview.widget.DefaultItemAnimator
import androidx.recyclerview.widget.RecyclerView

/**
 * V22→V23: RecyclerView stagger 入场动画 — 逐项 slideFromBottom + fadeIn。
 *
 * B 动效重建（消除第 5 套平行动效源）：时长 / 错峰 / 曲线全部改从 [LgaMotion] 取——
 *  - 时长 280ms → [LgaMotion.DUR_MEDIUM]（240）
 *  - 错峰 30ms / 上限 300ms → [LgaMotion.STAGGER_STEP]（40）/ [LgaMotion.STAGGER_CAP]（320）
 *  - 曲线 `DecelerateInterpolator(1.5f)`（Android 内置）→ [LgaMotion.decelerate]（DESIGN.md §6 ease-decelerate）
 * 位移动量（40px）保持原样：这是列表入场的"起势高度"，属内容量而非曲线量。
 *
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
        val delay = LgaMotion.stagger(holder.bindingAdapterPosition)
        val interp = LgaMotion.decelerate(view.context)

        val slideUp = ObjectAnimator.ofFloat(view, View.TRANSLATION_Y, 40f, 0f).apply {
            duration = LgaMotion.DUR_MEDIUM
            startDelay = delay
            interpolator = interp
        }
        val fadeIn = ObjectAnimator.ofFloat(view, View.ALPHA, 0f, 1f).apply {
            duration = LgaMotion.DUR_MEDIUM
            startDelay = delay
            interpolator = interp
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
