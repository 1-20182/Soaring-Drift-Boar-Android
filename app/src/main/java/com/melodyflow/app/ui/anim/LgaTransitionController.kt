package com.melodyflow.app.ui.anim

import android.app.Activity
import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.util.Log
import android.view.Choreographer
import android.view.View
import android.view.ViewGroup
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

    /** 转场缩放起点/终点偏移：0.92→1 的容器变换手感（旧值 0.001 整页拉伸已废弃，观感别扭） */
    private const val BASE_SCALE = 0.92f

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
     * ⑥ 关键修复：实时圆形扩散转场（替代 ViewAnimationUtils.createCircularReveal）。
     * 用 Choreographer 按真实墙钟时间驱动裁剪半径，完全不受系统 ANIMATOR_DURATION_SCALE 影响——
     * 即便系统「移除动画」(scale=0) 也能正常播放，彻底解决「动画无法显示」。
     * reverse=true 为反向收敛（退出转场 A4）。
     *
     * ponytail(2026-08-29 转场手感修复)：旧实现整页从 scale 0.001 拉伸到 1（640ms），
     * 全部内容从一个点「长」出来，观感廉价且拖沓——这是用户反馈「转场别扭」的主因。
     * 改为容器变换手感：0.92→1 + 淡入 400ms（圆心仍锚定点击处），退出 1→0.92 + 淡出。
     * 机制保持 Choreographer 墙钟驱动红线不变。
     */
    private fun startReveal(
        view: View,
        cx: Int,
        cy: Int,
        fromR: Float,
        toR: Float,
        durationMs: Long,
        reverse: Boolean,
        onStart: (() -> Unit)? = null,
        onEnd: (() -> Unit)? = null
    ) {
        if (durationMs <= 0 || (toR <= 0f && fromR <= 0f)) { onEnd?.invoke(); return }
        // ⑥ 关键修复：用「圆心缩放 + 透明度」从点击处展开/收敛（替代 Outline 圆形裁剪，规避部分平台
        // View.setOutline 不可用问题），完全由 Choreographer 实时驱动，不受系统 ANIMATOR_DURATION_SCALE 影响。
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
                // 进入用 emphasized 近似（1-(1-t)^3），退出用 accelerate（t^2）；统一 Float
                val e: Float = if (reverse) (raw * raw).toFloat() else (1.0 - Math.pow(1.0 - raw, 3.0)).toFloat()
                // 进入 scale 0.92→1 / 退出 1→0.92；alpha 与 easing 同步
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
                    Log.d("LgaReveal", "startReveal completed reverse=$reverse duration=$durationMs")
                    onEnd?.invoke()
                }
            }
        }
        Choreographer.getInstance().postFrameCallback(cb)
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
        Log.d("LgaReveal", "playEnterReveal called; cxExtra=$cxExtra cyExtra=$cyExtra")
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
        // ⑥ 关键修复：圆形扩散改 Choreographer 实时驱动，不受系统 scale=0 影响
        // ⑥ 代码审计修正：必须显式 named arg onStart，否则 trailing lambda 会绑定到最后一个参数 onEnd，
        // 导致 A1 涟漪在 reveal 结束后才启动，与设计稿「扩散同时有水波纹」不符。
        startReveal(
            rootView, cx, cy, 0f, maxR,
            durationMs = LgaMotion.DUR_SLOW,
            reverse = false,
            onStart = { spawnRipple(activity, rootView, cx, cy, maxR) }
        )
    }

    /**
     * A3（Fragment 版）：圆形扩散 reveal 640ms emphasized，圆心由全局屏幕坐标 (globalCx, globalCy) 给定。
     * 供 SecondaryFragment 在单 Activity + Fragment 架构下复用与 Activity 版一致的扩散 + A1 涟漪。
     */
    @JvmStatic
    fun playEnterRevealFrom(activity: Activity, rootView: View, globalCx: Int, globalCy: Int) {
        val (cx, cy) = centerInRoot(rootView, globalCx, globalCy)
        if (LgaMotion.reducedMotion(activity)) {
            rootView.alpha = 1f
            return
        }
        rootView.alpha = 1f
        val maxR = maxRadius(rootView, cx, cy)
        if (maxR <= 0f) return
        // ⑥ 关键修复：圆形扩散改 Choreographer 实时驱动，不受系统 scale=0 影响
        // ⑥ 代码审计修正：显式 named arg onStart，确保 A1 涟漪与 reveal 同步启动。
        startReveal(
            rootView, cx, cy, 0f, maxR,
            durationMs = LgaMotion.DUR_SLOW,
            reverse = false,
            onStart = { spawnRipple(activity, rootView, cx, cy, maxR) }
        )
    }

    /**
     * A4（Fragment 版）：反向收敛 reveal 640ms accelerate，圆心由全局屏幕坐标给定，
     * 结束后回调 onFinished（供 SecondaryFragment 移除自身）。
     */
    @JvmStatic
    @JvmOverloads
    fun playExitRevealFrom(
        activity: Activity,
        rootView: View,
        globalCx: Int,
        globalCy: Int,
        onFinished: () -> Unit = {}
    ) {
        val (cx, cy) = centerInRoot(rootView, globalCx, globalCy)
        if (LgaMotion.reducedMotion(activity)) {
            onFinished()
            return
        }
        val maxR = maxRadius(rootView, cx, cy)
        if (maxR <= 0f) {
            onFinished()
            return
        }
        startReveal(rootView, cx, cy, maxR, 0f, LgaMotion.DUR_SLOW, reverse = true, onEnd = onFinished)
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
        Log.d("LgaReveal", "playExitReveal called; cxExtra=$cxExtra cyExtra=$cyExtra")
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
        startReveal(rootView, cx, cy, maxR, 0f, LgaMotion.DUR_SLOW, reverse = true, onEnd = onFinished)
    }

    /**
     * A1: 水波纹涟漪叠加层。
     * 在圆形扩散转场的同时，从封面圆心向外扩散 2 圈半透明白色同心环（错相 150ms），
     * 营造「水滴落面、涟漪荡开」的观感。环挂到 rootView 的父容器（窗口内容层），
     * 不受 reveal 的圆形裁剪影响；转场结束自动移除，零残留。
     */
    private fun spawnRipple(activity: Activity, rootView: View, cx: Int, cy: Int, maxR: Float) {
        Log.d("LgaReveal", "spawnRipple cx=$cx cy=$cy maxR=$maxR")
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
            // ponytail: 用 LAYER_TYPE_NONE 而非 HARDWARE。ring 基座直径 side≈对角线×2（数千 px），
            // setLayerType(HARDWARE) 会为此创建 ~58MB GPU 纹理，Android 对超大图层降级为软件渲染，
            // 每帧缩放都重光栅整片画布 → 反而卡顿（上轮所谓「硬件加速修复」正是掉帧源）。
            // 保持 NONE：硬件加速下 dispatchDraw 只按描边像素走矩阵变换，成本极低。
            ring.pivotX = side / 2f
            ring.pivotY = side / 2f
            ring.scaleX = 0.25f
            ring.scaleY = 0.25f
            // ⑥ 关键修复：涟漪也改 Choreographer 实时驱动，不受系统 scale=0 影响
            val durationMs = 760L
            val startTime = System.nanoTime() + idx * 150L * 1_000_000L
            val durNs = durationMs * 1_000_000L
            val cb = object : Choreographer.FrameCallback {
                override fun doFrame(frameTimeNanos: Long) {
                    val raw = ((frameTimeNanos - startTime).toDouble() / durNs).coerceIn(0.0, 1.0)
                    val e = 1.0 - Math.pow(1.0 - raw, 3.0) // emphasized 近似
                    val s = 0.25f + 0.95f * e.toFloat()
                    ring.scaleX = s
                    ring.scaleY = s
                    ring.alpha = (0.7f * (1f - e.toFloat())).coerceAtLeast(0f)
                    if (raw < 1.0) {
                        Choreographer.getInstance().postFrameCallback(this)
                    } else {
                        parent.removeView(ring)
                    }
                }
            }
            Choreographer.getInstance().postFrameCallback(cb)
        }
    }
}
