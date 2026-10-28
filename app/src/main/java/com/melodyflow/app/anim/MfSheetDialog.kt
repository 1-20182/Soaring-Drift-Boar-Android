package com.melodyflow.app.anim

import android.content.Context
import android.view.View
import androidx.annotation.LayoutRes
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.melodyflow.app.ui.view.lga.LgaMotion

/**
 * MfSheetDialog —— View 体系底部面板（Sheet）的唯一入口。
 *
 * 动效策略（《悠音流.md》§4.3 BottomSheet / §4.4 Reduce Motion）：
 *  1. 进/出场**直接复用 Material 现成的窗口动画**（`Animation.Design.BottomSheetDialog`：
 *     150ms · 自身高度 20% 位移 · 位移与淡入淡出同步）。符合 §4.2「禁止魔法数字」——
 *     不新增曲线/时长/位移参数，全 App 不会出现第二套 sheet 动效；
 *  2. App 内「减少动效」开启时把窗口动画置 0，面板直接落到终态（§4.4 硬性要求）。
 *     系统「移除动画」由框架自身把窗口动画缩到 0，无需额外处理。
 *
 * 为什么不是 Material3 `ModalBottomSheet`：播放页等宿主是 View 体系，无法嵌入 Compose 组件；
 * 这里用 Material 官方 `BottomSheetDialog` 承载同一套动画语义（同位移 + 同步淡变），
 * 不自行实现滑入，避免出现「自研动画参数」这一越界。
 */
open class MfSheetDialog @JvmOverloads constructor(
    context: Context,
    theme: Int = 0
) : BottomSheetDialog(context, theme) {

    init {
        if (LgaMotion.reducedMotion(context)) window?.setWindowAnimations(0)
    }

    /**
     * 统一注入布局并返回根视图（等价 inflate + setContentView 两行，但只有一处写法）。
     */
    fun setSheetContent(@LayoutRes layoutRes: Int): View {
        val view = layoutInflater.inflate(layoutRes, null)
        setContentView(view)
        return view
    }
}
