package com.melodyflow.app.ui.soundtrail

import android.animation.ValueAnimator
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.OvershootInterpolator
import java.util.Locale

/**
 * 瀑布流卡片入场动画辅助 — 翻开动效 + 数字计数 + staggered reveal。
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
            .setDuration(550)
            .setStartDelay(delay)
            .setInterpolator(OvershootInterpolator(0.8f))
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
                .setDuration(500)
                .setStartDelay(baseDelay + i * stepDelay)
                .setInterpolator(AccelerateDecelerateInterpolator())
                .start()
        }
    }

    fun countUp(textView: android.widget.TextView, target: Int, duration: Long = 1000, delay: Long = 300) {
        val animator = ValueAnimator.ofInt(0, target)
        animator.duration = duration
        animator.startDelay = delay
        animator.interpolator = AccelerateDecelerateInterpolator()
        animator.addUpdateListener { anim ->
            textView.text = anim.animatedValue.toString()
        }
        animator.start()
    }

    fun countUpFloat(textView: android.widget.TextView, target: Float, duration: Long = 1000, delay: Long = 300) {
        val animator = ValueAnimator.ofFloat(0f, target)
        animator.duration = duration
        animator.startDelay = delay
        animator.interpolator = AccelerateDecelerateInterpolator()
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
        animator.interpolator = AccelerateDecelerateInterpolator()
        animator.addUpdateListener { anim ->
            progressBar.progress = anim.animatedValue as Int
        }
        animator.start()
    }
}
