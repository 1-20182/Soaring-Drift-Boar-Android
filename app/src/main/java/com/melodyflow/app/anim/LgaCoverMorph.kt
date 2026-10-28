package com.melodyflow.app.anim

import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.graphics.Outline
import android.graphics.Rect
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.ImageView
import androidx.appcompat.widget.AppCompatImageView
import com.bumptech.glide.Glide
import com.melodyflow.app.R
import com.melodyflow.app.anim.MfMotion.D_REVEAL
import com.melodyflow.app.ui.view.lga.LgaMotion

private const val TAG = "LgaCoverMorph"

/**
 * LgaCoverMorph —— 封面「共享元素 / 形态变换」的唯一引擎（orca-transition-skill: 共享元素 / 形态变换）。
 *
 * 把 PlayerActivity 原 `runCoverMorph` 抽成单一可复用入口，让
 * 「迷你条 / 列表行 / 详情封面 → 播放页 / 详情页」全部走同一条补间，
 * 消除 `MfPageTransitions.sceneOptions()`（makeSceneTransitionAnimation）与
 * `res/transition/shared_cover.xml` 这两条平行死路（audit 红线 #1）。
 *
 * 行为：一张封面 ImageView 从 [startRect] 飞到 [endRect]（均为**屏幕坐标**），
 * 缩放以「覆盖」目标（min 取法 → 短边贴合、长边溢出被裁切吃掉），
 * 圆角从 [startRadius] 插值到 [endRadius]（形态变换：正圆 → 圆角矩形 也算同一种连续运动）。
 *
 * 曲线 / 时长沿用全 App 统一令牌：
 *  - 时长 = [D_REVEAL]（400ms，MD「全屏转场 ≤500ms」上沿，与播放页签名一致，**不可改短**）；
 *  - 曲线 = [LgaMotion.decelerate]（= res/interpolator/lga_ease_decelerate）。
 */
object LgaCoverMorph {

    /**
     * 播放一次封面补间。
     *
     * @param root       承载飞入封面的 ViewGroup（取 activity 内容根，需覆盖全屏）。
     * @param url        起始封面网络地址（与 [bmp] 二选一；退出回程优先用 [bmp] 避免重新联网）。
     * @param bmp        起始封面位图（已在屏的那张，回程用）。
     * @param startRect  起点矩形（屏幕坐标）。
     * @param endRect    终点矩形（屏幕坐标）。
     * @param startRadius 起点圆角 px（0 = 正圆 / 椭圆）。
     * @param endRadius   终点圆角 px（如详情页封面 24dp）。
     * @param onEnd      补间结束回调（恢复真实封面 / 收尾导航）；
     *                    取消时同样触发，调用方无需区分正常结束与取消。
     */
    fun morph(
        root: ViewGroup,
        url: String?,
        bmp: Bitmap?,
        startRect: Rect,
        endRect: Rect,
        startRadius: Float = 0f,
        endRadius: Float = 0f,
        onEnd: (() -> Unit)? = null
    ) {
        Log.d(
            TAG,
            "morph START url=${url?.take(28)} from=(${startRect.left},${startRect.top}," +
                "${startRect.width()}x${startRect.height()}) to=(${endRect.left},${endRect.top}," +
                "${endRect.width()}x${endRect.height()}) r=${startRadius.toInt()}->${endRadius.toInt()}"
        )
        val bw = maxOf(startRect.width(), endRect.width()).coerceAtLeast(1)
        val bh = maxOf(startRect.height(), endRect.height()).coerceAtLeast(1)
        val rootLoc = IntArray(2)
        root.getLocationOnScreen(rootLoc)

        val iv = AppCompatImageView(root.context)
        iv.scaleType = ImageView.ScaleType.CENTER_CROP
        iv.clipToOutline = true
        // 圆角随补间插值；用可变 radius + invalidateOutline 让形态变换（圆→圆角矩形）逐帧可见。
        var radius = startRadius
        iv.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                if (radius <= 0.5f) outline.setOval(0, 0, view.width, view.height)
                else outline.setRoundRect(0, 0, view.width, view.height, radius)
            }
        }
        // ViewGroup.LayoutParams（无 margin）：位置完全由 pivot + translation 决定。
        root.addView(iv, ViewGroup.LayoutParams(bw, bh))

        if (bmp != null) {
            iv.setImageBitmap(bmp)
        } else if (!url.isNullOrBlank()) {
            Glide.with(root.context)
                .load(url)
                .placeholder(R.drawable.ic_music_note)
                .error(R.drawable.ic_music_note)
                .centerCrop()
                .into(iv)
        }

        val pivotX = bw / 2f
        val pivotY = bh / 2f
        iv.pivotX = pivotX
        iv.pivotY = pivotY

        fun scaleOf(r: Rect) = (r.width().toFloat() / bw).coerceAtMost(r.height().toFloat() / bh)
        fun transX(r: Rect) = ((r.left - rootLoc[0]) + r.width() / 2f) - pivotX
        fun transY(r: Rect) = ((r.top - rootLoc[1]) + r.height() / 2f) - pivotY

        val s0 = scaleOf(startRect)
        val s1 = scaleOf(endRect)
        val x0 = transX(startRect)
        val x1 = transX(endRect)
        val y0 = transY(startRect)
        val y1 = transY(endRect)
        iv.scaleX = s0
        iv.scaleY = s0
        iv.translationX = x0
        iv.translationY = y0

        val anim = ValueAnimator.ofFloat(0f, 1f)
        anim.duration = D_REVEAL.toLong()
        anim.interpolator = LgaMotion.decelerate(root.context)
        anim.addUpdateListener { a ->
            val p = a.animatedValue as Float
            val sc = lerp(s0, s1, p)
            iv.scaleX = sc
            iv.scaleY = sc
            iv.translationX = lerp(x0, x1, p)
            iv.translationY = lerp(y0, y1, p)
            radius = lerp(startRadius, endRadius, p)
            iv.invalidateOutline()
        }
        anim.addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: android.animation.Animator) {
                Log.d(TAG, "morph END")
                root.removeView(iv)
                onEnd?.invoke()
            }

            override fun onAnimationCancel(animation: android.animation.Animator) {
                Log.d(TAG, "morph CANCEL")
                root.removeView(iv)
                onEnd?.invoke()
            }
        })
        anim.start()
    }

    private fun lerp(a: Float, b: Float, p: Float) = a + (b - a) * p
}
