package com.melodyflow.app.ui.anim

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.util.Log
import android.view.Choreographer
import android.view.View
import android.view.ViewGroup
import com.melodyflow.app.ui.view.lga.LgaMotion
import com.melodyflow.app.R

/**
 * Circular Reveal 转场中枢（v13：进入/退出均 640ms，签名级）。
 * 移植自 archive（已验证），仅依赖本工程重建的 LgaMotion 时长/减少动效令牌。
 *
 * 用 Choreographer 按真实墙钟驱动，完全不受系统 ANIMATOR_DURATION_SCALE 影响——
 * 即便系统「移除动画」(scale=0) 也能正常播放。
 */
object LgaTransitionController {

    const val KEY_REVEAL_CX = "lga_reveal_cx"
    const val KEY_REVEAL_CY = "lga_reveal_cy"
    private const val TRANSITION_NAME = "coverTransition"

    /** 转场缩放起点/终点偏移：0.92→1 */
    private const val BASE_SCALE = 0.92f

    @JvmStatic
    fun launch(activity: Activity, coverView: View, intent: Intent) {
        if (!transitionAnimEnabled(activity)) {
            activity.startActivity(intent)
            return
        }
        val loc = IntArray(2)
        coverView.getLocationOnScreen(loc)
        val cx = loc[0] + coverView.width / 2
        val cy = loc[1] + coverView.height / 2
        intent.putExtra(KEY_REVEAL_CX, cx)
        intent.putExtra(KEY_REVEAL_CY, cy)
        activity.startActivity(intent)
    }

    @JvmStatic
    fun launch(activity: Activity, intent: Intent) {
        activity.startActivity(intent)
    }

    @JvmStatic
    fun transitionAnimEnabled(activity: Activity): Boolean =
        activity.getSharedPreferences("settings", Context.MODE_PRIVATE)
            .getBoolean("pref_transition_anim", true)

    @JvmStatic
    fun putRevealCenter(intent: Intent, cx: Int, cy: Int) {
        intent.putExtra(KEY_REVEAL_CX, cx)
        intent.putExtra(KEY_REVEAL_CY, cy)
    }

    private fun centerInRoot(root: View, globalCx: Int, globalCy: Int): Pair<Int, Int> {
        val rl = IntArray(2)
        root.getLocationOnScreen(rl)
        return (globalCx - rl[0]) to (globalCy - rl[1])
    }

    private fun fallbackCenter(root: View, centerView: View?): Pair<Int, Int> {
        if (centerView == null) return (root.width / 2) to (root.height / 2)
        val rl = IntArray(2); root.getLocationOnScreen(rl)
        val cl = IntArray(2); centerView.getLocationOnScreen(cl)
        return (cl[0] + centerView.width / 2 - rl[0]) to (cl[1] + centerView.height / 2 - rl[1])
    }

    private fun maxRadius(root: View, cx: Int, cy: Int): Float {
        val w = root.width.toFloat()
        val h = root.height.toFloat()
        return listOf(0f to 0f, w to 0f, 0f to h, w to h).maxOf {
            kotlin.math.hypot((it.first - cx).toDouble(), (it.second - cy).toDouble())
        }.toFloat()
    }

    private fun startReveal(
        view: View, cx: Int, cy: Int, fromR: Float, toR: Float,
        durationMs: Long, reverse: Boolean,
        onStart: (() -> Unit)? = null, onEnd: (() -> Unit)? = null
    ) {
        if (durationMs <= 0 || (toR <= 0f && fromR <= 0f)) { onEnd?.invoke(); return }
        view.pivotX = cx.toFloat()
        view.pivotY = cy.toFloat()
        val durationNs = durationMs * 1_000_000L
        val startTime = System.nanoTime()
        view.scaleX = BASE_SCALE
        view.scaleY = BASE_SCALE
        view.alpha = if (reverse) 1f else 0f
        onStart?.invoke()
        val cb = object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                val raw = ((frameTimeNanos - startTime).toDouble() / durationNs).coerceIn(0.0, 1.0)
                val e: Float = if (reverse) (raw * raw).toFloat() else (1.0 - Math.pow(1.0 - raw, 3.0)).toFloat()
                val s = if (reverse) (1f - (1f - BASE_SCALE) * e) else (BASE_SCALE + (1f - BASE_SCALE) * e)
                view.scaleX = s
                view.scaleY = s
                view.alpha = if (reverse) (1f - e).coerceAtLeast(0f) else e
                if (raw < 1.0) {
                    Choreographer.getInstance().postFrameCallback(this)
                } else {
                    view.scaleX = if (reverse) BASE_SCALE else 1f
                    view.scaleY = view.scaleX
                    view.alpha = if (reverse) 0f else 1f
                    onEnd?.invoke()
                }
            }
        }
        Choreographer.getInstance().postFrameCallback(cb)
    }

    @JvmStatic
    @JvmOverloads
    fun playEnterReveal(activity: Activity, rootView: View, centerView: View? = null, onComplete: (() -> Unit)? = null) {
        val cxExtra = activity.intent.getIntExtra(KEY_REVEAL_CX, -1)
        val cyExtra = activity.intent.getIntExtra(KEY_REVEAL_CY, -1)
        val (cx, cy) = if (cxExtra >= 0 && cyExtra >= 0) centerInRoot(rootView, cxExtra, cyExtra)
        else fallbackCenter(rootView, centerView)
        if (LgaMotion.reducedMotion(activity)) { rootView.alpha = 1f; return }
        rootView.alpha = 1f
        val maxR = maxRadius(rootView, cx, cy)
        if (maxR <= 0f) return
        startReveal(rootView, cx, cy, 0f, maxR, durationMs = LgaMotion.DUR_XSLOW, reverse = false,
            onStart = { spawnRipple(activity, rootView, cx, cy, maxR) }, onEnd = onComplete)
    }

    @JvmStatic
    fun playEnterRevealFrom(activity: Activity, rootView: View, globalCx: Int, globalCy: Int) {
        val (cx, cy) = centerInRoot(rootView, globalCx, globalCy)
        if (LgaMotion.reducedMotion(activity)) { rootView.alpha = 1f; return }
        rootView.alpha = 1f
        val maxR = maxRadius(rootView, cx, cy)
        if (maxR <= 0f) return
        startReveal(rootView, cx, cy, 0f, maxR, durationMs = LgaMotion.DUR_XSLOW, reverse = false,
            onStart = { spawnRipple(activity, rootView, cx, cy, maxR) })
    }

    @JvmStatic
    @JvmOverloads
    fun playExitReveal(activity: Activity, rootView: View, centerView: View? = null, onFinished: () -> Unit = {}) {
        val cxExtra = activity.intent.getIntExtra(KEY_REVEAL_CX, -1)
        val cyExtra = activity.intent.getIntExtra(KEY_REVEAL_CY, -1)
        val (cx, cy) = if (cxExtra >= 0 && cyExtra >= 0) centerInRoot(rootView, cxExtra, cyExtra)
        else fallbackCenter(rootView, centerView)
        if (LgaMotion.reducedMotion(activity)) { onFinished(); return }
        val maxR = maxRadius(rootView, cx, cy)
        if (maxR <= 0f) { onFinished(); return }
        startReveal(rootView, cx, cy, maxR, 0f, LgaMotion.DUR_XSLOW, reverse = true, onEnd = onFinished)
    }

    /** A1 水波纹涟漪：从圆心向外扩散 2 圈半透明白色同心环（错相 150ms） */
    private fun spawnRipple(activity: Activity, rootView: View, cx: Int, cy: Int, maxR: Float) {
        val parent = rootView.parent as? ViewGroup ?: return
        val density = activity.resources.displayMetrics.density
        val stroke = (3f * density).toInt().coerceAtLeast(1)
        val side = (maxR * 2f).toInt().coerceAtLeast(1)
        val left = (cx - maxR).toInt()
        val top = (cy - maxR).toInt()
        repeat(2) { idx ->
            val ring = View(activity)
            ring.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setStroke(stroke, activity.getColor(R.color.overlay_hairline_bright))
                setColor(android.graphics.Color.TRANSPARENT)
            }
            ring.alpha = 0.7f
            val params = ViewGroup.MarginLayoutParams(side, side).apply {
                leftMargin = left; topMargin = top
            }
            parent.addView(ring, params)
            ring.pivotX = side / 2f
            ring.pivotY = side / 2f
            ring.scaleX = 0.25f
            ring.scaleY = 0.25f
            val durationMs = 760L
            val startTime = System.nanoTime() + idx * 150L * 1_000_000L
            val durNs = durationMs * 1_000_000L
            val cb = object : Choreographer.FrameCallback {
                override fun doFrame(frameTimeNanos: Long) {
                    val raw = ((frameTimeNanos - startTime).toDouble() / durNs).coerceIn(0.0, 1.0)
                    val e = 1.0 - Math.pow(1.0 - raw, 3.0)
                    val s = 0.25f + 0.95f * e.toFloat()
                    ring.scaleX = s; ring.scaleY = s
                    ring.alpha = (0.7f * (1f - e.toFloat())).coerceAtLeast(0f)
                    if (raw < 1.0) Choreographer.getInstance().postFrameCallback(this)
                    else parent.removeView(ring)
                }
            }
            Choreographer.getInstance().postFrameCallback(cb)
        }
    }
}
