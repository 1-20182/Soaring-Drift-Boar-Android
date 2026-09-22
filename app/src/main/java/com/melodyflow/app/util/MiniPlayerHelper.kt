package com.melodyflow.app.util

import androidx.appcompat.app.AppCompatActivity

/**
 * 空白壳占位（SCAFFOLD PLACEHOLDER）。
 *
 * 原 MiniPlayerHelper 依赖已删除的 layout_mini_player 布局与 PlayerActivity，
 * 无法在空白壳阶段编译。v13 前端重建时由专人重写真正的 Mini 播放器工具类。
 * 当前无任何调用方（旧 Activity 已全部删除），保留可编译空壳仅为占位。
 */
object MiniPlayerHelper {
    /** 重建后恢复：绑定 mini 播放器并自管生命周期。当前 no-op。 */
    fun attach(activity: AppCompatActivity) {}
}
