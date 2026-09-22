package com.melodyflow.app.ui.view

import android.graphics.Bitmap

/**
 * ponytail: 播放器动态背景统一接口 —— Canvas (GalaxySurfaceView) 与 GL (CosmicBackgroundView) 共同实现。
 *
 * 8 方法与 GalaxySurfaceView 现有公开方法一一对应，GalaxySurfaceView 加 override 零逻辑改动。
 * PlayerActivity 持有 PlayerBackground? 字段，运行时按场景在两种实现间切换（接口多态）。
 * 依赖方向：ui/view/gl/ 实现 ui/view/ 的接口，不反向依赖。
 */
interface PlayerBackground {
    fun setPlaying(playing: Boolean)
    fun setProgress(ratio: Float)
    fun setTint(primary: Int, secondary: Int)
    fun setCoverBitmap(bmp: Bitmap?)
    fun setCoverBitmapClear(bmp: Bitmap?)
    fun setDiscScale(scale: Float)
    fun applyPreset(preset: VisualPreset)

    /** 节拍强度（FFT 驱动，可选能力——默认空实现，兼容 HEAD 侧背景实现） */
    fun setBeatLevel(level: Float) {}
}
