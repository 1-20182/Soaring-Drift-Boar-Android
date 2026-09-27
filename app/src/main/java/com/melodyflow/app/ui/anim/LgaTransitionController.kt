package com.melodyflow.app.ui.anim

import android.app.Activity
import android.content.Context

/**
 * 转场动画总开关（v14 精简）。
 *
 * MD 合规后，原圆形扩散 / 水波纹涟漪（属被 MD 禁止的"第 4 类转场 + 粒子装饰"）已移除；
 * 播放页入场/退场改用 Fade + Scale（见 PlayerActivity），共享元素封面 morph 由系统负责。
 * 本对象仅保留"转场开关"判定：关闭或减少动效时，调用方应直接 startActivity / finish。
 */
object LgaTransitionController {

    @JvmStatic
    fun transitionAnimEnabled(activity: Activity): Boolean =
        activity.getSharedPreferences("settings", Context.MODE_PRIVATE)
            .getBoolean("pref_transition_anim", true)
}
