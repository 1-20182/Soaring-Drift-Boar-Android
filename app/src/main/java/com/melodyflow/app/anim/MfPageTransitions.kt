package com.melodyflow.app.anim

import android.app.Activity
import android.os.Build
import android.view.View
import androidx.core.app.ActivityOptionsCompat
import androidx.core.util.Pair
import com.melodyflow.app.R
import com.melodyflow.app.ui.view.lga.LgaMotion

/**
 * MfPageTransitions —— **全 App 唯一的页面（Activity）转场入口**。
 *
 * 为什么需要它：
 *  - 改造前 `overridePendingTransition` 散落在 4 个 Activity，参数是
 *    `android.R.anim.fade_in/fade_out`（系统通用曲线）与 `R.anim.slide_down_fade_out`（自定义），
 *    互不相同 → 同一个 App 出现「有的页横推、有的页纯淡、有的页下滑」三种导航手感；
 *  - `res/anim/activity_*.xml` 曾是 `duration="0"` 的空占位（注释写着 SCAFFOLD PLACEHOLDER），
 *    意味着主题里配的 `windowAnimationStyle` 实际上是**死代码**，一切看起来都是硬切。
 *
 * 现在：所有窗口转场都在这里收口，且只引用 4 + 2 个资源文件，曲线全部来自
 * `res/interpolator/lga_ease_*`（= DESIGN.md §6，与 Compose 侧 [MfEase] 同源）：
 *
 * | 方法 | enter | exit | 语义 |
 * |---|---|---|---|
 * | [open]    | activity_enter     | activity_exit     | 压栈：进新页（淡入 + 右侧 4% 推入） |
 * | [close]   | activity_pop_enter | activity_pop_exit | 出栈：返回（可逆镜像） |
 * | [fade]    | activity_fade_in   | activity_fade_out | 同位换壳（开屏→引导/主壳） |
 * | [dismissDown] | 0（不推动下层） | slide_down_fade_out | 全屏覆盖层下滑解散（播放页） |
 *
 * 主题默认值见 `values/themes.xml` 的 `Animation.MelodyFlow.Activity`：不显式调用本类的
 * Activity 走的就是 open/close 这一对，因此「调了」与「没调」结果一致。
 *
 * 无障碍：App 内「减少动效」开关打开时传 `(0, 0)` → 系统瞬时切换，不留动画。
 *
 * 注：`overridePendingTransition` 在 API 34 被标记 deprecated（官方建议改用
 * `ActivityOptions` / predictive back），但它在 minSdk 21 ~ 34+ 全版本可用且行为稳定，
 * 是当前唯一能覆盖「所有 Activity 的窗口动画」的一致入口，故保留并集中管理。
 */
@Suppress("DEPRECATION")
object MfPageTransitions {

    /** 压栈：进入新页。`startActivity` / `finish` 之后立即调用。 */
    @JvmStatic
    fun open(activity: Activity) = apply(activity, R.anim.activity_enter, R.anim.activity_exit)

    /** 出栈：返回上一页。 */
    @JvmStatic
    fun close(activity: Activity) = apply(activity, R.anim.activity_pop_enter, R.anim.activity_pop_exit)

    /** 同位换壳：结构完全不同的两屏之间（开屏 → 引导 / 开屏 → 主壳），只淡不位移。 */
    @JvmStatic
    fun fade(activity: Activity) = apply(activity, R.anim.activity_fade_in, R.anim.activity_fade_out)

    /**
     * 全屏覆盖层下滑解散（播放页 swipe-down dismiss）。
     * enter 传 0 —— 下层主页**不应**被再一次推动（播放页本身就是「盖上去」的）。
     */
    @JvmStatic
    fun dismissDown(activity: Activity) = apply(activity, 0, R.anim.slide_down_fade_out)

    private fun apply(activity: Activity, enterRes: Int, exitRes: Int) {
        if (LgaMotion.reducedMotion(activity)) {
            activity.overridePendingTransition(0, 0)
            return
        }
        activity.overridePendingTransition(enterRes, exitRes)
    }

    // ===================== L2 共享元素（mini 封面 → 全屏封面） =====================

    /**
     * 单元素共享转场 options：把 [sharedView] 以 [transitionName] 交给目标 Activity 里同名的 View。
     *
     * 前置条件（缺一不可）：
     *  1. 两个 Activity 的 theme 里 `android:windowActivityTransitions` 为 true（本项目已设）；
     *  2. 两端 View 的 `transitionName` 完全一致（用 [TRANSITION_NAME_COVER]）；
     *  3. 目标 Activity 调 `Window.setSharedElementEnterTransition(...)`（`res/transition/shared_cover.xml`）。
     *
     * 低版本兜底：AndroidX 内部已做 API 降级，调用方不需要再分叉；真·共享元素仅在
     * API 21+ 生效，更早的机器会退化成普通 [open] 转场（不会崩）。
     */
    @JvmStatic
    fun sceneOptions(activity: Activity, sharedView: View, transitionName: String): ActivityOptionsCompat =
        ActivityOptionsCompat.makeSceneTransitionAnimation(activity, sharedView, transitionName)

    /** 多元素共享（封面 + 标题等同时 morph），参数为 `Pair<View, transitionName>`。 */
    @JvmStatic
    fun sceneOptions(activity: Activity, vararg sharedElements: Pair<View, String>): ActivityOptionsCompat =
        ActivityOptionsCompat.makeSceneTransitionAnimation(activity, *sharedElements)

    /**
     * 共享元素名 —— mini player 封面 / 全屏播放页封面 两端必须一致。
     * 与 `res/transition/shared_cover.xml` 配对使用。
     */
    const val TRANSITION_NAME_COVER = "mf_cover_transition"

    /**
     * 启动播放页时携带的标记：表明本次是通过共享元素进入（封面连续 morph），
     * 播放页据此跳过圆形扩散入场（否则封面会被"先缩放再 morph"双重动画打架）。
     */
    const val EXTRA_SHARED_ENTER = "shared_enter"

    /** 真·共享元素转场仅在 API 21+ 可用（本项目 minSdk 21，等价于恒 true；保留作显式语义）。 */
    @JvmStatic
    val sharedElementSupported: Boolean
        get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP
}
