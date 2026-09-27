package com.melodyflow.app.ui.soundtrail

import android.animation.ValueAnimator
import android.view.View
import com.melodyflow.app.ui.view.lga.LgaMotion
import java.util.Locale

/**
 * 瀑布流卡片入场动画辅助 — 翻开动效 + 数字计数 + staggered reveal。
 *
 * B 动效重建（消除第 5 套平行动效源）：本文件**只统一曲线来源** ——
 * 裸 `OvershootInterpolator(0.8f)` / `AccelerateDecelerateInterpolator()` 全部改取
 * [LgaMotion.springBouncy] / [LgaMotion.standard]（= DESIGN.md §6 的 lga_ease_* 资源）。
 *
 * 时长：**入场**（flipIn / staggerReveal）已并入 [LgaMotion.DUR_SLOW] 档位；
 * 而 **数据动画**（countUp 计数、progressBar 回填，默认 800~1200ms）刻意保留字面量 ——
 * 它们表达"数值推进"而非"交互反馈"，套 240/400 档令牌反而会让计数看起来像动画卡住。
 */
object CardFlipAnimator {

    fun flipIn(view: View, delay: Long = 0) {
        val d = view.resources.displayMetrics.density
        view.cameraDistance = 14000f
        view.pivotX = view.width / 2f
        view.pivotY = view.height / 2f

        view.rotationX = 12f
        view.scaleX = 0.92f
        view.scaleY = 0.92f
        view.alpha = 0f
        view.translationY = 20f * d

        view.animate()
            .rotationX(0f)
            .scaleX(1f)
            .scaleY(1f)
            .alpha(1f)
            .translationY(0f)
            .setDuration(LgaMotion.DUR_SLOW)
            .setStartDelay(delay)
            .setInterpolator(LgaMotion.springBouncy(view.context))
            .start()
    }

    fun staggerReveal(views: List<View>, baseDelay: Long = 100, stepDelay: Long = 60) {
        val d = views.firstOrNull()?.resources?.displayMetrics?.density ?: 1f
        views.forEachIndexed { i, v ->
            v.alpha = 0f
            v.translationY = 20f * d
            v.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(LgaMotion.DUR_SLOW)
                .setStartDelay(baseDelay + i * stepDelay)
                .setInterpolator(LgaMotion.standard(v.context))
                .start()
        }
    }

    fun countUp(textView: android.widget.TextView, target: Int, duration: Long = 1000, delay: Long = 300) {
        val animator = ValueAnimator.ofInt(0, target)
        animator.duration = duration
        animator.startDelay = delay
        animator.interpolator = LgaMotion.standard(textView.context)
        animator.addUpdateListener { anim ->
            textView.text = anim.animatedValue.toString()
        }
        animator.start()
    }

    fun countUpFloat(textView: android.widget.TextView, target: Float, duration: Long = 1000, delay: Long = 300) {
        val animator = ValueAnimator.ofFloat(0f, target)
        animator.duration = duration
        animator.startDelay = delay
        animator.interpolator = LgaMotion.standard(textView.context)
        animator.addUpdateListener { anim ->
            textView.text = String.format(Locale.getDefault(), "%.1f", anim.animatedValue)
        }
        animator.start()
    }

    fun animateProgress(
        progressBar: android.widget.ProgressBar, target: Int, max: Int,
        duration: Long = 800, delay: Long = 400
    ) {
        progressBar.max = max
        val animator = ValueAnimator.ofInt(0, target)
        animator.duration = duration
        animator.startDelay = delay
        animator.interpolator = LgaMotion.standard(progressBar.context)
        animator.addUpdateListener { anim ->
            progressBar.progress = anim.animatedValue as Int
        }
        animator.start()
    }
}
