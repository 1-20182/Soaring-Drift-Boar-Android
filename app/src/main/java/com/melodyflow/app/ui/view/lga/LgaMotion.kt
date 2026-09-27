package com.melodyflow.app.ui.view.lga

import android.animation.Animator
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.content.Context
import android.provider.Settings
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.AnimationUtils
import android.view.animation.Interpolator
import android.view.animation.LinearInterpolator
import com.melodyflow.app.R
import com.melodyflow.app.anim.MfMotion
import com.melodyflow.app.anim.MfSpring
import com.melodyflow.app.anim.MfSpringFloat
import java.util.WeakHashMap

/**
 * DESIGN.md §6 动效令牌的 Android 实现层（LGA 动效调度中枢，不新建 MotionTokens.kt）。
 *
 * 统一收口（避免「同屏 3 种以上缓动曲线」，DESIGN.md §7 禁止项）：
 *   1. L1 反馈层：按压 scale（卡片 .97 / 图标 .90）走 [MfSpringFloat] 物理弹簧（可中断）；
 *      一次性脉冲走 [punch]（同一弹道的链式弹簧）
 *   2. L1 内容层：进入 fade + translateY(12→0) + scale(.98→1)，240ms decelerate
 *   3. 错峰：min(i * step, cap)，cap = 320ms 硬上限
 *   4. 无障碍：系统「动画时长缩放 = 0」时降级，并关闭 L0/L4 循环层
 *   5. 全量循环/转场命名动画（halo / pulseGlow / pulseRing / heartBeat / burst / waveMove /
 *      ringFill / shimmer / gradPan / orbitFloat / sweep / caret / spinConic / tabPop / tabIcon）
 *
 * 所有脚本动画统一内置 reduced-motion 闸门（§8 共享约定）：L0/L4 直接不播，L1–L3 走 reduceEnter。
 */
object LgaMotion {

    const val DUR_INSTANT = 80L
    const val DUR_FAST = 160L
    const val DUR_MEDIUM = 240L
    const val DUR_SLOW = 400L
    const val DUR_XSLOW = 400L

    // 循环周期（对齐 tokens_aurora_dimens.xml 同名 integer）
    const val DUR_LOOP_BREATH = 1600L
    const val DUR_LOOP_HERO = 8000L
    const val DUR_LOOP_SHEEN = 12000L
    const val DUR_LOOP_FLOAT = 3000L
    const val DUR_LOOP_VINYL = 12000L
    const val DUR_LOOP_AURORA = 20000L

    /** 常驻「上下轻浮」往返单程时长（引导页 Logo / 空态插图）。L4 节拍，不是交互时长 */
    const val DUR_LOOP_BOB = 1200L

    const val STAGGER_STEP = 40L
    const val STAGGER_STEP_CARD = 60L
    const val STAGGER_CAP = 320L
    const val DELAY_FOCUS = 120L

    const val PRESS_SCALE_CARD = 0.97f
    const val PRESS_SCALE_ICON = 0.90f

    // ---------- 缓动曲线（精确 cubic-bezier 资源，对齐 DESIGN.md §6）----------
    fun standard(ctx: Context): Interpolator =
        AnimationUtils.loadInterpolator(ctx, R.interpolator.lga_ease_standard)

    fun decelerate(ctx: Context): Interpolator =
        AnimationUtils.loadInterpolator(ctx, R.interpolator.lga_ease_decelerate)

    fun accelerate(ctx: Context): Interpolator =
        AnimationUtils.loadInterpolator(ctx, R.interpolator.lga_ease_accelerate)

    fun emphasized(ctx: Context): Interpolator =
        AnimationUtils.loadInterpolator(ctx, R.interpolator.lga_ease_emphasized)

    fun springSoft(ctx: Context): Interpolator =
        AnimationUtils.loadInterpolator(ctx, R.interpolator.lga_ease_spring_soft)

    fun springBouncy(ctx: Context): Interpolator =
        AnimationUtils.loadInterpolator(ctx, R.interpolator.lga_ease_spring_bouncy)

    fun linear(ctx: Context): Interpolator = LinearInterpolator()

    /** 线性插值器单例（极光漂移等无限循环用，免每次加载） */
    val LINEAR = LinearInterpolator()

    /** App 内「减少动效」开关写入（设置页调用；与 [reducedMotion] 同一 prefs/键） */
    fun setReduceMotion(ctx: Context, on: Boolean) {
        try {
            ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
                .edit().putBoolean("pref_reduced_motion", on).apply()
        } catch (_: Exception) { }
    }

    // ---------- 无障碍：prefers-reduced-motion ----------
    /**
     * ⑥ 低动效硬闸门（仅 App 内判断）：只响应「我的」页「减少动效」显式开关 pref_reduced_motion。
     *
     * 设计决策（用户拍板 · 混合模式）：**不再**绑定系统「动画时长缩放 ANIMATOR_DURATION_SCALE」。
     * 根因：该值常被开发者选项 / 省电 / 无障碍「移除动画」置 0，一旦为 0 会让整个 App 的
     * 转场 / 入场 / 按压反馈（L1/L2/L3）被本闸门一并闸死，表现成「整体不灵动」。
     * 解耦后：
     *   - L1/L2/L3（转场 / 入场 / 按压）只认 App 内开关，系统置 0 也照常尝试播放；
     *   - L0/L4 无限循环（光球 / 呼吸 / shimmer 等）改用 [loopMotionOff]，仍会在系统「移除动画」时停。
     * 不写系统 ANIMATOR_DURATION_SCALE（避免影响全局 / 需 WRITE_SETTINGS 权限）。
     *
     * 注意：Android 框架本身会按 ANIMATOR_DURATION_SCALE 把标准动画时长缩放到 0（瞬时），
     * 因此系统「移除动画」时即便 [reducedMotion] 放行，转场/入场在框架层仍是瞬时、无可见动画——
     * 这是系统行为，App 无法绕过；可见灵动的最终开关是设备动画缩放（保持为 1）或 App 内开关。
     */
    fun reducedMotion(ctx: Context): Boolean {
        return try {
            ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
                .getBoolean("pref_reduced_motion", false)
        } catch (_: Exception) {
            false
        }
    }

    /**
     * 系统层「动画时长缩放 = 0」（开发者选项 / 省电 / 无障碍「移除动画」）。
     * App 读它仅用于循环层省电 + 尊重系统偏好，不再用来闸死转场/入场（那是 [reducedMotion] 的职责，已解耦）。
     */
    fun systemMotionOff(ctx: Context): Boolean {
        return try {
            Settings.Global.getFloat(
                ctx.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            ) == 0f
        } catch (_: Exception) {
            false
        }
    }

    /**
     * 循环层（L0/L4：光球 / 呼吸 / shimmer / gradPan / orbitFloat 等无限动画）专用闸门：
     * App 内「减少动效」开关 或 系统「移除动画」任一为真 → 不启动循环（省电 + 不过度）。
     * 转场/入场（L1/L2/L3）不应调用本方法，它们走 [reducedMotion]，系统置 0 时也尝试播放。
     */
    fun loopMotionOff(ctx: Context): Boolean = reducedMotion(ctx) || systemMotionOff(ctx)

    /** [reducedMotion] 的语义别名（§8 共享约定 isLowMotion 统一接入点） */
    fun isLowMotion(ctx: Context): Boolean = reducedMotion(ctx)

    private fun density(ctx: Context): Float = ctx.resources.displayMetrics.density

    /** 错峰延迟：min(index * step, cap) */
    fun stagger(index: Int, step: Long = STAGGER_STEP, cap: Long = STAGGER_CAP): Long =
        minOf(index * step, cap)

    // ===================== L2 反馈层 =====================

    /**
     * 已挂按压弹簧的 View 表（弱引用，View 回收后自动出表）。
     *
     * 为什么需要：`attachPress` 会在 View 上 `addOnAttachStateChangeListener` + `setOnTouchListener`。
     * RecyclerView 的 `onBindViewHolder` 每次复用都会重新调用一次 → 监听器无限累积（真泄漏 + 触发放大）。
     * 用 View 身份做幂等闸门：同一个 View 只挂一次。
     */
    private val pressSprings = WeakHashMap<View, MfSpringFloat>()

    /** 一次性「脉冲」弹簧表（见 [punch]）。 */
    private val punchSprings = WeakHashMap<View, MfSpringFloat>()

    private fun attachDetachCancel(view: View, spring: MfSpringFloat) {
        view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewDetachedFromWindow(v: View) = spring.cancel()
            override fun onViewAttachedToWindow(v: View) {}
        })
    }

    /**
     * L1/L2：给任意 View 挂按压**物理弹簧**（不吞事件，点击仍走 setOnClickListener）。
     *
     * B 动效重建（唯一弹道）：不再用 `view.animate()+插值器` 这种一次性 tween——
     * 改为 [MfSpringFloat]（dynamicanimation）驱动 `scaleX/Y`（**绘制相位属性，不触发 measure/layout**）。
     * 好处：
     *  - **可中断**：按下→抬起→再按下，[MfSpringFloat.animateTo] 从当前值无缝接管，无跳变、无排队；
     *  - **物理化**：刚度/阻尼直接取 [MfSpring]，与 Compose 侧 `MfSprings.Press` 同一条弹道；
     *  - 全 App 只剩「卡片档 0.97」「图标档 0.90」两个缩放值。
     *
     * **幂等**：同一 View 重复调用只挂一次（RecyclerView `onBindViewHolder` 反复调用安全）。
     * 回收安全：挂 `OnAttachStateChangeListener`，detach 时 cancel 弹簧。
     */
    @JvmStatic
    @JvmOverloads
    fun attachPress(view: View, scale: Float = PRESS_SCALE_CARD, stiffness: Float = MfSpring.STIFF_PRESS,
                    dampingRatio: Float = MfMotion.SPRING_DAMP_PRESS) {
        if (reducedMotion(view.context)) return
        if (pressSprings.containsKey(view)) return
        val spring = MfSpringFloat(stiffness, dampingRatio) { s ->
            view.scaleX = s
            view.scaleY = s
        }
        // 起始值钉在 1.0；[snapTo] 不回调，避免首次按下时从 0 弹到目标（跳变）
        spring.snapTo(1f)
        pressSprings[view] = spring
        attachDetachCancel(view, spring)
        view.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> spring.animateTo(scale)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> spring.animateTo(1f)
            }
            false
        }
    }

    fun attachPressIcon(vararg views: View?) =
        views.filterNotNull().forEach {
            attachPress(it, PRESS_SCALE_ICON, MfSpring.STIFF_PRESS_ICON, MfMotion.SPRING_DAMP_PRESS_ICON)
        }

    fun attachPressCard(vararg views: View?) =
        views.filterNotNull().forEach { attachPress(it, PRESS_SCALE_CARD) }

    /**
     * L1：物理化「点一下」脉冲 —— 动作已发生的即时反馈（收藏加/减、播放/暂停、按钮确认）。
     *
     * 与 [attachPress] 的分工：
     *  - [attachPress] 是**按住态**：DOWN 收缩 / UP 复原，手势驱动，可一直按住；
     *  - [punch] 是**一次性脉冲**：点击瞬间冲向 [peak]，到点后自动弹回 1.0。
     *
     * 实现：同一个 [MfSpringFloat] 先向 [peak] 收敛，**自然到达后**链式回到 1.0。
     * 相比旧写法（`AnimatorSet(ObjectAnimator + OvershootInterpolator)`，固定曲线 + 固定时长）：
     *  - **连点不打架**：第二次调用从当前值接管、并覆盖未消费的到点回调，不会出现两套 Animator 同时改 scale；
     *  - **物理化**：过冲/回弹由刚度 + 阻尼比决定，不是机械的 overshoot 曲线；
     *  - 落点永远精确回到 1.0（旧写法靠 `startDelay` 拼接，掉帧时会错位）。
     *
     * @param peak 脉冲峰值（收藏加 1.3 / 取消 0.8 / 按钮 0.95）
     */
    @JvmStatic
    @JvmOverloads
    fun punch(view: View, peak: Float = 1.18f,
              stiffness: Float = MfSpring.STIFF_BOUNCY,
              dampingRatio: Float = MfMotion.SPRING_DAMP_BOUNCY) {
        if (reducedMotion(view.context)) return
        val spring = punchSprings.getOrPut(view) {
            MfSpringFloat(stiffness, dampingRatio) { s ->
                view.scaleX = s
                view.scaleY = s
            }.also {
                it.snapTo(1f)
                attachDetachCancel(view, it)
            }
        }
        spring.animateTo(peak) { spring.animateTo(1f) }
    }

    /** L2 涟漪（名字化 rippleOut）：scale→2.6 + opacity→0，620ms decelerate forwards */
    @JvmStatic
    fun rippleOut(view: View) {
        if (reducedMotion(view.context)) return
        view.animate().scaleX(2.6f).scaleY(2.6f).alpha(0f)
            .setDuration(620).setInterpolator(decelerate(view.context)).start()
    }

    // ===================== L1 内容层进入 =====================

    /**
     * L1：fade(0→1) + translateY(12→0) + scale(.98→1)，240ms decelerate，stagger 封顶 320ms。
     * @param index 用于错峰，传 -1 表示不错峰
     */
    @JvmStatic
    @JvmOverloads
    fun enter(view: View, index: Int = -1, step: Long = STAGGER_STEP) {
        val ctx = view.context
        val delay = if (index >= 0) stagger(index, step) else 0L
        if (reducedMotion(ctx)) {
            view.alpha = 0f
            view.animate().alpha(1f).setDuration(120L).setStartDelay(delay).start()
            return
        }
        val dy = 12f * density(ctx)
        view.alpha = 0f
        view.translationY = dy
        view.scaleX = 0.98f
        view.scaleY = 0.98f
        view.animate()
            .alpha(1f).translationY(0f).scaleX(1f).scaleY(1f)
            .setDuration(DUR_MEDIUM)
            .setStartDelay(delay)
            .setInterpolator(decelerate(ctx))
            .start()
    }

    /** popIn：scale(.84→1) + alpha(0→1)，240ms spring-bouncy，stagger 40ms（原型 .popIn） */
    @JvmStatic
    @JvmOverloads
    fun popIn(view: View, index: Int = -1, step: Long = STAGGER_STEP) {
        val ctx = view.context
        if (reducedMotion(ctx)) { enter(view, index, step); return }
        val delay = if (index >= 0) stagger(index, step) else 0L
        view.alpha = 0f
        view.scaleX = 0.84f
        view.scaleY = 0.84f
        view.animate().alpha(1f).scaleX(1f).scaleY(1f)
            .setDuration(DUR_MEDIUM).setStartDelay(delay)
            .setInterpolator(springBouncy(ctx)).start()
    }

    /** dropIn：translateY(-16→0) + alpha(0→1)，240ms decelerate（原型 .dropIn） */
    @JvmStatic
    fun dropIn(view: View) {
        val ctx = view.context
        if (reducedMotion(ctx)) { reduceEnter(view); return }
        val dy = 16f * density(ctx)
        view.alpha = 0f
        view.translationY = -dy
        view.animate().alpha(1f).translationY(0f)
            .setDuration(DUR_MEDIUM).setInterpolator(decelerate(ctx)).start()
    }

    /** slideIn：translateX(-16→0) + alpha(0→1)，240ms decelerate，stagger（原型 .slideIn） */
    @JvmStatic
    @JvmOverloads
    fun slideIn(view: View, index: Int = -1, step: Long = STAGGER_STEP) {
        val ctx = view.context
        if (reducedMotion(ctx)) { enter(view, index, step); return }
        val dx = 16f * density(ctx)
        val delay = if (index >= 0) stagger(index, step) else 0L
        view.alpha = 0f
        view.translationX = -dx
        view.animate().alpha(1f).translationX(0f)
            .setDuration(DUR_MEDIUM).setStartDelay(delay)
            .setInterpolator(decelerate(ctx)).start()
    }

    /** 容器直接子 View 依次错峰进入 */
    fun enterChildren(parent: ViewGroup, step: Long = STAGGER_STEP) {
        for (i in 0 until parent.childCount) enter(parent.getChildAt(i), i, step)
    }

    /** 跨容器按顺序错峰进入 */
    fun enterSequence(vararg views: View?, step: Long = STAGGER_STEP_CARD) {
        views.filterNotNull().forEachIndexed { i, v -> enter(v, i, step) }
    }

    /** 弱化进入（reduced-motion 闸门出口）：120ms 纯 fade */
    @JvmStatic
    fun reduceEnter(view: View) {
        view.alpha = 0f
        view.animate().alpha(1f).setDuration(120L).start()
    }

    // ===================== L4 循环层（返回 Animator 供暂停 cancel） =====================

    /** 呼吸辉光（替代旧 breath）：alpha 1→.72 循环，800ms */
    fun breath(view: View, minAlpha: Float = 0.72f): ValueAnimator? {
        if (loopMotionOff(view.context)) return null
        return ValueAnimator.ofFloat(1f, minAlpha).apply {
            duration = 800L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = standard(view.context)
            addUpdateListener { view.alpha = it.animatedValue as Float }
            start()
        }
    }

    /** halo：scale 1→1.07 + alpha .42↔.62，1600ms（原型 .halo，封面外光晕呼吸） */
    @JvmStatic
    fun halo(view: View): ValueAnimator? {
        if (loopMotionOff(view.context)) return null
        return ValueAnimator.ofFloat(0f, 1f).apply {
            duration = DUR_LOOP_BREATH
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = standard(view.context)
            addUpdateListener {
                val t = it.animatedValue as Float
                view.scaleX = 1f + 0.07f * t
                view.scaleY = 1f + 0.07f * t
                view.alpha = 0.42f + 0.20f * t
            }
            start()
        }
    }

    /** pulseGlow：播放键脉冲发光，scale 1→1.04 + alpha，1600ms（原型 --glow-primary 呼吸） */
    @JvmStatic
    fun pulseGlow(view: View): ValueAnimator? {
        if (loopMotionOff(view.context)) return null
        return ValueAnimator.ofFloat(0f, 1f).apply {
            duration = DUR_LOOP_BREATH
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = standard(view.context)
            addUpdateListener {
                val t = it.animatedValue as Float
                view.scaleX = 1f + 0.04f * t
                view.scaleY = 1f + 0.04f * t
                view.alpha = 0.85f + 0.15f * t
            }
            start()
        }
    }

    /** pulseRing：外环脉冲，scale 1→1.42 + alpha→0，2000ms decelerate infinite（原型 .pulseRing） */
    @JvmStatic
    fun pulseRing(view: View): ValueAnimator? {
        if (loopMotionOff(view.context)) return null
        return ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 2000L
            repeatCount = ValueAnimator.INFINITE
            interpolator = decelerate(view.context)
            addUpdateListener {
                val t = it.animatedValue as Float
                view.scaleX = 1f + 0.42f * t
                view.scaleY = 1f + 0.42f * t
                view.alpha = 1f - t
            }
            start()
        }
    }

    /** heartBeat：已喜欢常驻心跳，1500ms 双段 scale（1→1.22@14% →1@28%，其余保持） */
    @JvmStatic
    fun heartBeat(view: View): ValueAnimator? {
        if (loopMotionOff(view.context)) return null
        return ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1500L
            repeatCount = ValueAnimator.INFINITE
            interpolator = standard(view.context)
            addUpdateListener {
                val f = it.animatedValue as Float
                val s = when {
                    f < 0.14f -> 1f + (1.22f - 1f) * (f / 0.14f)
                    f < 0.28f -> 1.22f + (1f - 1.22f) * ((f - 0.14f) / 0.14f)
                    else -> 1f
                }
                view.scaleX = s
                view.scaleY = s
            }
            start()
        }
    }

    /** burst：喜欢粒子爆散（名字化），scale 1→.3 + alpha→0 + 微旋，620ms decelerate forwards */
    @JvmStatic
    fun burst(view: View) {
        if (reducedMotion(view.context)) return
        val ctx = view.context
        view.animate().scaleX(0.3f).scaleY(0.3f).alpha(0f).rotation(30f)
            .setDuration(620).setInterpolator(decelerate(ctx))
            .withEndAction {
                view.scaleX = 1f; view.scaleY = 1f; view.alpha = 1f; view.rotation = 0f
            }.start()
    }

    /** waveMove：进度波纹，translateX 0→-20px，1100ms linear infinite（原型 .waveMove） */
    @JvmStatic
    fun waveMove(view: View): ValueAnimator? {
        if (loopMotionOff(view.context)) return null
        val dx = 20f * density(view.context)
        return ValueAnimator.ofFloat(0f, -dx).apply {
            duration = 1100L
            repeatCount = ValueAnimator.INFINITE
            interpolator = linear(view.context)
            addUpdateListener { view.translationX = it.animatedValue as Float }
            start()
        }
    }

    /** ringFill：下载进度环 / conic 高光旋转填充，360°/3400ms linear infinite（原型 .ringFill） */
    @JvmStatic
    fun ringFill(view: View): ValueAnimator? {
        if (loopMotionOff(view.context)) return null
        return ValueAnimator.ofFloat(0f, 360f).apply {
            duration = 3400L
            repeatCount = ValueAnimator.INFINITE
            interpolator = linear(view.context)
            addUpdateListener { view.rotation = it.animatedValue as Float }
            start()
        }
    }

    /** shimmer：骨架屏流光，translateX -100%→200%，1500ms linear infinite（原型 .shimmer） */
    @JvmStatic
    fun shimmer(view: View): ValueAnimator? {
        if (loopMotionOff(view.context)) return null
        return ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1500L
            repeatCount = ValueAnimator.INFINITE
            interpolator = linear(view.context)
            addUpdateListener {
                val w = view.width.toFloat().coerceAtLeast(1f)
                view.translationX = -w + (it.animatedValue as Float) * 2f * w
            }
            start()
        }
    }

    /** gradPan：CTA 渐变位移，translateX ±12px，6000ms linear alternate（原型 .gradPan） */
    @JvmStatic
    fun gradPan(view: View): ValueAnimator? {
        if (loopMotionOff(view.context)) return null
        val dx = 12f * density(view.context)
        return ValueAnimator.ofFloat(-dx, dx).apply {
            duration = 6000L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = linear(view.context)
            addUpdateListener { view.translationX = it.animatedValue as Float }
            start()
        }
    }

    /** orbitFloat：求宣传光球上下漂浮，translateY 0→-6px，3000ms alternate（原型 .orbFloat） */
    @JvmStatic
    fun orbitFloat(view: View): ValueAnimator? {
        if (loopMotionOff(view.context)) return null
        val dy = 6f * density(view.context)
        return ValueAnimator.ofFloat(0f, -dy).apply {
            duration = DUR_LOOP_FLOAT
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = standard(view.context)
            addUpdateListener { view.translationY = it.animatedValue as Float }
            start()
        }
    }

    /** sweep：玻璃层扫光横移（Hero / 顶栏），translateX -100%→100%，12000ms linear infinite（原型 .sweep） */
    @JvmStatic
    fun sweep(view: View): ValueAnimator? {
        if (loopMotionOff(view.context)) return null
        return ValueAnimator.ofFloat(0f, 1f).apply {
            duration = DUR_LOOP_SHEEN
            repeatCount = ValueAnimator.INFINITE
            interpolator = linear(view.context)
            addUpdateListener {
                val w = view.width.toFloat().coerceAtLeast(1f)
                view.translationX = -w + (it.animatedValue as Float) * 2f * w
            }
            start()
        }
    }

    /** caret：输入框光标闪烁，1.06s step-end infinite（原型 .caret） */
    @JvmStatic
    fun caret(view: View): ValueAnimator? {
        if (loopMotionOff(view.context)) return null
        return ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1060L
            repeatCount = ValueAnimator.INFINITE
            interpolator = linear(view.context)
            addUpdateListener { view.alpha = if ((it.animatedValue as Float) < 0.5f) 1f else 0f }
            start()
        }
    }

    /** spinConic：分类图标 conic 高光常转，360°/6s linear infinite（原型 .spin / .cwrap） */
    @JvmStatic
    fun spinConic(view: View): ValueAnimator? {
        if (loopMotionOff(view.context)) return null
        return ValueAnimator.ofFloat(0f, 360f).apply {
            duration = 6000L
            repeatCount = ValueAnimator.INFINITE
            interpolator = linear(view.context)
            addUpdateListener { view.rotation = it.animatedValue as Float }
            start()
        }
    }

    /** tabPop：TabBar 背景弹入，scale .84→1，400ms spring-bouncy（原型 .tabPop） */
    @JvmStatic
    fun tabPop(view: View) {
        if (reducedMotion(view.context)) { reduceEnter(view); return }
        view.alpha = 0f
        view.scaleX = 0.84f
        view.scaleY = 0.84f
        view.animate().alpha(1f).scaleX(1f).scaleY(1f)
            .setDuration(DUR_SLOW).setInterpolator(springBouncy(view.context)).start()
    }

    /** tabIcon：Tab 图标弹跳，scale 1→1.15→1，fast spring-bouncy（原型 .tabIcon） */
    @JvmStatic
    fun tabIcon(view: View) {
        if (reducedMotion(view.context)) return
        val ctx = view.context
        view.animate().scaleX(1.15f).scaleY(1.15f)
            .setDuration(DUR_FAST).setInterpolator(springBouncy(ctx))
            .withEndAction {
                view.animate().scaleX(1f).scaleY(1f)
                    .setDuration(DUR_FAST).setInterpolator(springBouncy(ctx)).start()
            }.start()
    }

    /**
     * 物理弹簧（手势驱动旋钮等）。零新依赖：用语义等效的 spring-bouncy/spring-soft
     * cubic-bezier 插值器近似 Compose [spring()]，返回配置好的 Animator（调用方 start）。
     *
     * @param stiffness  概念映射 Compose spring stiffness（仅影响收敛时长）
     * @param dampingRatio  <0.7 用 bouncy（有过冲），否则 spring-soft
     */
    @JvmStatic
    @JvmOverloads
    fun springPhysics(view: View, stiffness: Float = 300f, dampingRatio: Float = 0.8f): Animator {
        val dur = (400f / (stiffness / 300f)).toLong().coerceIn(180L, 600L)
        return ObjectAnimator.ofPropertyValuesHolder(
            view,
            PropertyValuesHolder.ofFloat(View.SCALE_X, 1f),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f)
        ).apply {
            duration = dur
            interpolator = if (dampingRatio < 0.7f) springBouncy(view.context) else springSoft(view.context)
        }
    }

    // ===================== 设置屏 s6 / 播放屏 s5 补充原语 =====================

    /**
     * pulseSoft：柔和脉冲（PRD 6.4 PRO 徽章 2.4s）。scale 1→1.06 + alpha .82↔1，
     * REVERSE infinite。比 pulseGlow 更轻，用于常驻徽章不抢注意力。
     */
    @JvmStatic
    @JvmOverloads
    fun pulseSoft(view: View, durationMs: Long = 2400L): ValueAnimator? {
        if (loopMotionOff(view.context)) return null
        return ValueAnimator.ofFloat(0f, 1f).apply {
            duration = durationMs
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = standard(view.context)
            addUpdateListener {
                val t = it.animatedValue as Float
                view.scaleX = 1f + 0.06f * t
                view.scaleY = 1f + 0.06f * t
                view.alpha = 0.82f + 0.18f * t
            }
            start()
        }
    }

    /**
     * breathe：缩放呼吸（PRD 6.2 头像 2.6s）。与 [breath]（alpha 呼吸）区分——
     * 本方法只动 scale，不改 alpha，避免与外层 halo 的 alpha 叠加互相打架。
     */
    @JvmStatic
    @JvmOverloads
    fun breathe(view: View, durationMs: Long = 2600L, maxScale: Float = 1.04f): ValueAnimator? {
        if (loopMotionOff(view.context)) return null
        return ValueAnimator.ofFloat(1f, maxScale).apply {
            duration = durationMs
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = standard(view.context)
            addUpdateListener {
                val s = it.animatedValue as Float
                view.scaleX = s
                view.scaleY = s
            }
            start()
        }
    }

    /** sweep 变长版：可指定周期的玻璃扫光（PRD 6.3 资料卡 6.5s / 5.x Hero）。 */
    @JvmStatic
    fun sweep(view: View, durationMs: Long): ValueAnimator? {
        if (loopMotionOff(view.context)) return null
        return ValueAnimator.ofFloat(0f, 1f).apply {
            duration = durationMs
            repeatCount = ValueAnimator.INFINITE
            interpolator = linear(view.context)
            addUpdateListener {
                val w = view.width.toFloat().coerceAtLeast(1f)
                view.translationX = -w + (it.animatedValue as Float) * 2f * w
            }
            start()
        }
    }

    /**
     * ringBreath：环形描边呼吸（播放页封面外环）。alpha .35↔.75 + scale 1→1.02，
     * 2200ms REVERSE infinite。比 pulseRing 更含蓄，可常驻不干扰歌词阅读。
     */
    @JvmStatic
    fun ringBreath(view: View): ValueAnimator? {
        if (loopMotionOff(view.context)) return null
        return ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 2200L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = standard(view.context)
            addUpdateListener {
                val t = it.animatedValue as Float
                view.alpha = 0.35f + 0.40f * t
                view.scaleX = 1f + 0.02f * t
                view.scaleY = 1f + 0.02f * t
            }
            start()
        }
    }

    /**
     * segIndicator：分段控件指示块滑动（PRD 6.7）。指示块与分段按钮须同父，
     * 且指示块布局 left 对齐父容器左边（translationX=0 ⇔ 贴父左）。
     *
     * 业务零改：调用方只在既有 checked 回调里加一行本方法，不动选中态数据流。
     */
    @JvmStatic
    @JvmOverloads
    fun segIndicator(indicator: View, target: View, animate: Boolean = true) {
        indicator.post {
            val targetW = target.width
            val targetX = target.left.toFloat()
            if (targetW <= 0) return@post
            val lp = indicator.layoutParams
            if (lp != null && lp.width != targetW) {
                lp.width = targetW
                indicator.layoutParams = lp
            }
            if (indicator.visibility != View.VISIBLE) indicator.visibility = View.VISIBLE
            if (!animate || reducedMotion(indicator.context)) {
                indicator.translationX = targetX
                return@post
            }
            indicator.animate()
                .translationX(targetX)
                .setDuration(DUR_MEDIUM)
                .setInterpolator(springSoft(indicator.context))
                .start()
        }
    }

    /**
     * scaleXTo：横向填充条动画（PRD 6.8 滑杆填充 / 5.x 进度条）。
     * 需调用方在 XML 上设 android:transformPivotX="0dp"，否则从中心缩放。
     */
    @JvmStatic
    @JvmOverloads
    fun scaleXTo(view: View, target: Float, durationMs: Long = DUR_MEDIUM) {
        val clamped = target.coerceIn(0f, 1f)
        view.pivotX = 0f
        if (reducedMotion(view.context)) {
            view.scaleX = clamped
            return
        }
        view.animate()
            .scaleX(clamped)
            .setDuration(durationMs)
            .setInterpolator(standard(view.context))
            .start()
    }

    /**
     * chevronShift：列表右侧箭头右移提示（PRD 3.6 / 6.10，右移 4dp 后弹回）。
     * 用于「按下即位移」的即时反馈，与 rippleOut 叠加使用。
     */
    @JvmStatic
    @JvmOverloads
    fun chevronShift(view: View, dp: Float = 4f) {
        if (reducedMotion(view.context)) return
        val dx = dp * view.resources.displayMetrics.density
        view.animate().translationX(dx)
            .setDuration(DUR_FAST).setInterpolator(decelerate(view.context))
            .withEndAction {
                view.animate().translationX(0f)
                    .setDuration(DUR_MEDIUM).setInterpolator(springSoft(view.context)).start()
            }.start()
    }

    /**
     * grabHint：可拖拽控件的「可抓握」提示（播放页进度条把手）。
     * scale 1→1.18 + alpha .70↔1，1400ms REVERSE infinite。
     */
    @JvmStatic
    fun grabHint(view: View): ValueAnimator? {
        if (loopMotionOff(view.context)) return null
        return ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1400L
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = standard(view.context)
            addUpdateListener {
                val t = it.animatedValue as Float
                view.scaleX = 1f + 0.18f * t
                view.scaleY = 1f + 0.18f * t
                view.alpha = 0.70f + 0.30f * t
            }
            start()
        }
    }

    /**
     * floatHint：轻微上下浮动提示（播放页下拉把手 / 空态插图）。
     * translationY 0↔-6dp，3000ms REVERSE infinite。
     */
    @JvmStatic
    @JvmOverloads
    fun floatHint(view: View, dp: Float = 6f): ValueAnimator? {
        if (loopMotionOff(view.context)) return null
        val dy = dp * view.resources.displayMetrics.density
        return ValueAnimator.ofFloat(0f, -dy).apply {
            duration = DUR_LOOP_FLOAT
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = standard(view.context)
            addUpdateListener { view.translationY = it.animatedValue as Float }
            start()
        }
    }

    /**
     * heroBlur：Hero 背景渐进虚化（播放页视频背景在控制面板展开时加深模糊）。
     * 仅 API31+ 生效；低版本静默忽略（由调用方另备静态模糊位图兜底）。
     *
     * @param radiusDp 目标模糊半径 dp，0 表示清除
     */
    @JvmStatic
    fun heroBlur(view: View, radiusDp: Float) {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.S) return
        if (radiusDp <= 0.5f) {
            view.setRenderEffect(null)
            return
        }
        val r = radiusDp * view.resources.displayMetrics.density
        view.setRenderEffect(
            android.graphics.RenderEffect.createBlurEffect(
                r, r, android.graphics.Shader.TileMode.CLAMP
            )
        )
    }

    /**
     * PRD 1.2 Hero 模糊底呼吸 `heroBlur`：scale 1.40 → 1.44，`--dur-loop-hero 8000ms`,
     * `ease-standard infinite alternate`，动效层级 **L0**（常驻背景层）。
     *
     * 基准放大 1.40 是设计稿要求：模糊底图需超出视口，避免呼吸时露出边缘空白。
     * reducedMotion 时不返回动画，但仍把 scale 钉在基准值 [baseScale]，
     * 否则模糊底会缩回 1.0 露边（L0 层降级为静态，而非消失）。
     *
     * @param baseScale 基准缩放，默认 1.40
     * @param maxScale  峰值缩放，默认 1.44
     */
    @JvmStatic
    @JvmOverloads
    fun heroBlurBreath(
        view: View,
        durationMs: Long = 8000L,
        baseScale: Float = 1.40f,
        maxScale: Float = 1.44f
    ): ValueAnimator? {
        // L0 降级：静态保持基准放大，防止露出模糊底边缘
        view.scaleX = baseScale
        view.scaleY = baseScale
        if (loopMotionOff(view.context)) return null
        return ValueAnimator.ofFloat(baseScale, maxScale).apply {
            duration = durationMs
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = standard(view.context)
            addUpdateListener {
                val s = it.animatedValue as Float
                view.scaleX = s
                view.scaleY = s
            }
            start()
        }
    }
}
