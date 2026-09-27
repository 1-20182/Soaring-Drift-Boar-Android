package com.melodyflow.app.anim

import androidx.dynamicanimation.animation.FloatValueHolder
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce

/**
 * MfSpring —— View 侧统一物理弹簧（Phase 5 / Phase 9）。
 *
 * 为什么需要它：
 *  - Compose 侧已有 [MfSprings]（SpringSpec）；
 *  - 但 `PlayerActivity` / `LyricAdapter` 等 XML View 世界无法直接用 Compose 弹簧，
 *    历史上退化为 `ValueAnimator + OvershootInterpolator` 这类**机械插值**——
 *    Overshoot 是"先冲过头再拉回"的固定曲线，与真实弹簧（刚度 + 阻尼比）手感不同，
 *    且同一 App 内两套手感会暴露割裂感。
 *
 * 本文件用 `androidx.dynamicanimation`（Android 官方物理动画库）把两界统一：
 * 刚度与阻尼比**全部来自 [MfMotion]**，与 Compose 侧 [MfSprings] 数值一一对应，
 * 因此同一交互在 Compose 屏与 View 屏上手感一致。
 *
 * 与 `LgaMotion` 的关系：LgaMotion 走 XML 插值器资源（无状态、一次性 View 动画）；
 * 本类提供**可复用、可打断、可查询当前值**的弹簧通道，用于需要"跟手 + 回弹 + 状态切换"的场景。
 */
object MfSpring {
    /** 按压弹道（卡片 / 列表行 / 可点击面），对齐 [com.melodyflow.app.anim.MfSprings.Press] */
    const val STIFF_PRESS = MfMotion.SPRING_STIFF_PRESS            // 700
    /** 图标按钮按压弹道，对齐 [com.melodyflow.app.anim.MfSprings.PressIcon] */
    const val STIFF_PRESS_ICON = MfMotion.SPRING_STIFF_PRESS_ICON  // 1050
    /** 快速贴合（指示器 / 轻量位移），与 [STIFF_PRESS] 同值（保留旧名兼容） */
    const val STIFF_SNAP = MfMotion.SPRING_STIFF_SNAP      // 700
    /** 通用状态切换（默认首选），对齐 MfSprings.Gentle */
    const val STIFF_GENTLE = MfMotion.SPRING_STIFF_MED     // 400
    /** 轻弹性（播放键 / 歌词当前行弹出），对齐 MfSprings.Bouncy */
    const val STIFF_BOUNCY = MfMotion.SPRING_STIFF_HIGH    // 1500
    /** 大件慢动作（面板 / 抽屉），对齐 MfSprings.Lumber */
    const val STIFF_LUMBER = MfMotion.SPRING_STIFF_LOW     // 200
}

/**
 * 单通道浮点弹簧。持有自己的 [FloatValueHolder]，因此可以：
 *  - [animateTo]：向目标弹性收敛（在途动画会被自动接管，无跳变）；
 *  - [snapTo]：立刻落到某值且**不回调**（用于 `bind()` 直接设最终态，避免无谓动画）；
 *  - [cancel]：终止在途动画（RecyclerView 复用回收时必须调用，防泄漏）。
 *
 * 线程契约：必须在主线程创建与调用（SpringAnimation 依赖 Choreographer）。
 *
 * @param stiffness 刚度，取 [MfSpring] 常量
 * @param dampingRatio 阻尼比，取 [MfMotion] 的 SPRING_DAMP_*
 * @param onUpdate 每次弹簧推进时回调（主线程）。**不要在回调里做重量级布局**——
 *                 典型用途是设 `alpha` / `scaleX-Y` / `translationY` 这类**绘制相位属性**，
 *                 它们不会触发 measure/layout。
 */
class MfSpringFloat(
    @JvmField val stiffness: Float,
    @JvmField val dampingRatio: Float,
    private val onUpdate: (Float) -> Unit
) {
    private val holder = FloatValueHolder(0f)

    /** 一次性到点回调槽（链式弹簧用）。见 [animateTo]。 */
    private var endCallback: (() -> Unit)? = null

    private val animation: SpringAnimation = SpringAnimation(holder).apply {
        spring = SpringForce(0f).apply {
            this.stiffness = this@MfSpringFloat.stiffness
            this.dampingRatio = this@MfSpringFloat.dampingRatio
        }
        addUpdateListener { _, value, _ -> onUpdate(value) }
        // 只认「自然到达」的结束，[cancel] / 被 [snapTo] 打断不算（否则链式弹簧会被误触发）。
        // 注意：dynamicanimation 1.0.0 的 OnAnimationEndListener 是**四参**回调
        // onAnimationEnd(animation, canceled, value, velocity)，别按常见文档写两参。
        addEndListener { _, canceled, _, _ ->
            val cb = endCallback
            endCallback = null
            if (!canceled) cb?.invoke()
        }
    }

    /** 当前值（动画在途时为瞬时值，静止时为终值） */
    val value: Float get() = holder.value

    val isRunning: Boolean get() = animation.isRunning

    /** 立即落到 [v] 并终止在途弹簧。**不触发回调**，由调用方自行设置视图最终态。 */
    fun snapTo(v: Float) {
        animation.cancel()
        holder.setValue(v)
    }

    /**
     * 向 [target] 弹性收敛。若已有在途动画则从当前值无缝接管（不跳变）。
     *
     * @param onEnd 自然到达 [target] 时的一次性回调（被打断 / 取消不回调）。
     *              用于**链式弹簧**："先冲到峰值、到了再回到原位"（[com.melodyflow.app.ui.view.lga.LgaMotion.punch]）。
     *              每次调用会覆盖上一个未消费的回调，因此**连点不会叠加排队**。
     */
    @JvmOverloads
    fun animateTo(target: Float, onEnd: (() -> Unit)? = null) {
        endCallback = onEnd
        animation.animateToFinalPosition(target)
    }

    fun cancel() {
        endCallback = null
        animation.cancel()
    }
}
