package com.melodyflow.app.ui.anim

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Activity
import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup
import android.view.ViewAnimationUtils
import android.view.animation.DecelerateInterpolator
import com.melodyflow.app.ui.view.lga.LgaMotion

/**
 * Circular Reveal 转场中枢（P0-7 / P0-8 / 1.16 / 4.10，用户决策 #1 #3：进入/退出均 640ms）。
 *
 * 四入口统一：入口在 [launch] 时计算「源封面实际 on-screen 全局圆心」，写入 Intent extra
 * [KEY_REVEAL_CX]/[KEY_REVEAL_CY]；PlayerActivity 优先用 extra 作为 reveal 圆心
 * （MiniPlayer 从底部封面、首页卡从卡片封面「破屏」展开，连续性最强），
 * 缺失时回退到 ivAlbumBg 中心（§5.3 已拍板）。
 *
 * 共享元素 transitionName 固定为 "coverTransition"（不重命名为 shared_cover）。
 */
object LgaTransitionController {

    const val KEY_REVEAL_CX = "lga_reveal_cx"
    const val KEY_REVEAL_CY = "lga_reveal_cy"
    private const val TRANSITION_NAME = "coverTransition"

    /**
     * 带共享元素（封面 FLIP）+ 圆形扩散圆心 extra 启动播放页。
     * @param coverView 源封面（MiniPlayer 传 miniCoverContainer；首页/搜索/歌单传被点卡片封面）
     *
     * ⑥ 转场动效开关：pref_transition_anim=false 时降级为普通 startActivity（不 reveal/共享元素）。
     */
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
        // ⑤ 纯圆形扩散转场：移除共享元素 FLIP —— 方形封面（coverTransition）在场景变换中
        // 会以方块形态 morph，与圆形 reveal 叠加时产生「进入/退出出现方块」的突兀感。
        // 改为仅用圆形 reveal（圆心由 KEY_REVEAL_CX/CY 驱动，从被点封面中心破屏展开），
        // 转场全程保持纯圆形，杜绝方块。
        activity.startActivity(intent)
    }

    /** 无源封面的兜底启动（PlayerActivity 回退到 ivAlbumBg 中心） */
    @JvmStatic
    fun launch(activity: Activity, intent: Intent) {
        activity.startActivity(intent)
    }

    /** ⑥ 转场动效开关读取：false 时所有入口统一降级普通跳转 */
    @JvmStatic
    fun transitionAnimEnabled(activity: Activity): Boolean =
        activity.getSharedPreferences("settings", Context.MODE_PRIVATE)
            .getBoolean("pref_transition_anim", true)

    /** 供非 SharedElement 路径复用：仅注入圆心 extra（不触发场景转场） */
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

    /**
     * 进入：圆形扩散 reveal 640ms emphasized。
     *
     * 修复（kou）：移除手动 `setLayerType(LAYER_TYPE_HARDWARE, null)` —— `RevealAnimator.start()`
     * 内部会自己调一次 `setLayerType(HARDWARE, mLayerPaint)`，外层手动 set 会与之冲突，
     * 在某些机型/SDK 版本上把 rootView（ConstraintLayout）钉死在裁剪态，圆心 clip 半径不再增长，
     * 最终 rootView 黑底完全看不见，透出主题 `md_theme_surface=#FEF7FF` 的窗口白底，
     * 配合 `mf_st_text_*` 浅色控件 → 整屏纯白。改为 RevealAnimator 自己管 layer，并加 try/catch 兜底；
     * View 宽高 ≤ 0 也直接跳过（保留 alpha=1，避免任何不可见态残留）。
     */
    @JvmStatic
    @JvmOverloads
    fun playEnterReveal(activity: Activity, rootView: View, centerView: View? = null) {
        val cxExtra = activity.intent.getIntExtra(KEY_REVEAL_CX, -1)
        val cyExtra = activity.intent.getIntExtra(KEY_REVEAL_CY, -1)
        val (cx, cy) = if (cxExtra >= 0 && cyExtra >= 0) {
            centerInRoot(rootView, cxExtra, cyExtra)
        } else {
            fallbackCenter(rootView, centerView)
        }
        if (LgaMotion.reducedMotion(activity)) {
            rootView.alpha = 1f
            return
        }
        // 默认显示 —— 即使 reveal 失败，View 仍可见，杜绝白屏
        rootView.alpha = 1f
        val maxR = maxRadius(rootView, cx, cy)
        if (maxR <= 0f) {
            // View 未测量/布局完成（width/height=0），reveal 无意义，跳过
            return
        }
        try {
            val reveal = ViewAnimationUtils.createCircularReveal(rootView, cx, cy, 0f, maxR)
            reveal.duration = LgaMotion.DUR_XSLOW
            reveal.interpolator = LgaMotion.emphasized(activity)
            // 不再手动 setLayerType(LAYER_TYPE_HARDWARE) —— RevealAnimator 内部管理
            reveal.start()
            // A1: 水波纹涟漪叠加——以封面圆心向外扩散的同心环，呼应「水面涟漪」观感
            spawnRipple(activity, rootView, cx, cy, maxR)
        } catch (e: Exception) {
            com.melodyflow.app.util.Logger.e("LgaTransition", "createCircularReveal 失败: ${e.message}")
        }
    }

    /**
     * 退出：反向收缩 reveal 640ms accelerate，结束回调里 finishAfterTransition。
     *
     * 修复（kou）：同样移除手动 setLayerType(HARDWARE)，避免与 RevealAnimator 内部 layer 冲突。
     */
    @JvmStatic
    @JvmOverloads
    fun playExitReveal(
        activity: Activity,
        rootView: View,
        centerView: View? = null,
        onFinished: () -> Unit = {}
    ) {
        val cxExtra = activity.intent.getIntExtra(KEY_REVEAL_CX, -1)
        val cyExtra = activity.intent.getIntExtra(KEY_REVEAL_CY, -1)
        val (cx, cy) = if (cxExtra >= 0 && cyExtra >= 0) {
            centerInRoot(rootView, cxExtra, cyExtra)
        } else {
            fallbackCenter(rootView, centerView)
        }
        if (LgaMotion.reducedMotion(activity)) {
            onFinished()
            return
        }
        val maxR = maxRadius(rootView, cx, cy)
        if (maxR <= 0f) {
            onFinished()
            return
        }
        try {
            val reveal = ViewAnimationUtils.createCircularReveal(rootView, cx, cy, maxR, 0f)
            reveal.duration = LgaMotion.DUR_XSLOW
            reveal.interpolator = LgaMotion.accelerate(activity)
            reveal.addListener(object : Animator.AnimatorListener {
                override fun onAnimationEnd(animation: Animator) {
                    onFinished()
                }

                override fun onAnimationStart(animation: Animator) {}

                override fun onAnimationCancel(animation: Animator) {
                    onFinished()
                }

                override fun onAnimationRepeat(animation: Animator) {}
            })
            reveal.start()
        } catch (e: Exception) {
            com.melodyflow.app.util.Logger.e("LgaTransition", "createCircularReveal(exit) 失败: ${e.message}")
            onFinished()
        }
    }

    /**
     * A1: 水波纹涟漪叠加层。
     * 在圆形扩散转场的同时，从封面圆心向外扩散 2 圈半透明白色同心环（错相 150ms），
     * 营造「水滴落面、涟漪荡开」的观感。环挂到 rootView 的父容器（窗口内容层），
     * 不受 reveal 的圆形裁剪影响；转场结束自动移除，零残留。
     */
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
                setStroke(stroke, 0xCCFFFFFF.toInt())
                setColor(0x00000000)
            }
            ring.alpha = 0.7f
            val params = ViewGroup.MarginLayoutParams(side, side).apply {
                leftMargin = left
                topMargin = top
            }
            parent.addView(ring, params)
            ring.pivotX = side / 2f
            ring.pivotY = side / 2f
            ring.scaleX = 0.25f
            ring.scaleY = 0.25f
            val anim = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 760L
                startDelay = idx * 150L
                interpolator = DecelerateInterpolator()
                addUpdateListener {
                    val t = it.animatedValue as Float
                    val s = 0.25f + 0.95f * t
                    ring.scaleX = s
                    ring.scaleY = s
                    ring.alpha = (0.7f * (1f - t)).coerceAtLeast(0f)
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) { parent.removeView(ring) }
                    override fun onAnimationCancel(animation: Animator) { parent.removeView(ring) }
                })
            }
            anim.start()
        }
    }
}
