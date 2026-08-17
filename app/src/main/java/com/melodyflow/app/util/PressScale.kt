package com.melodyflow.app.util

import android.view.MotionEvent
import android.view.View
import android.view.animation.OvershootInterpolator

/**
 * 按压回弹反馈：按下时轻微缩小，松开时带 Overshoot 回弹到原尺寸。
 * 不消费触摸事件（返回 false），既有的 OnClickListener 与 Material ripple 照常工作。
 * 用于播放器 / mini-player 的图标按钮，提供「活力」触感。
 */
fun View.pressScale(pressedScale: Float = 0.88f, downDuration: Long = 90, upDuration: Long = 220) {
    setOnTouchListener { v, event ->
        if (!v.isEnabled) return@setOnTouchListener false
        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                v.animate().cancel()
                v.animate().scaleX(pressedScale).scaleY(pressedScale)
                    .setDuration(downDuration).start()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_OUTSIDE -> {
                v.animate().cancel()
                v.animate().scaleX(1f).scaleY(1f)
                    .setDuration(upDuration)
                    .setInterpolator(OvershootInterpolator(3f))
                    .start()
            }
        }
        false
    }
}
