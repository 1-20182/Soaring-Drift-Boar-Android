package com.melodyflow.app.widget

import android.content.Context
import com.bumptech.glide.load.Transformation
import com.bumptech.glide.load.resource.bitmap.CircleCrop
import com.melodyflow.app.R

/**
 * 4x1 紧凑频谱小组件：圆封面 + 标题/歌手 + 频谱 + 播放/下一曲。
 * 空子类——仅声明 layoutRes/频谱条数/封面圆形裁剪/非完整布局，由基类统一渲染。
 */
class SpectrumWidgetProvider4x1 : SpectrumWidgetProvider() {

    override fun layoutRes(): Int = R.layout.widget_spectrum_4x1

    override fun spectrumBars(): Int = 24

    override fun coverTransform(context: Context): Transformation<android.graphics.Bitmap> = CircleCrop()

    override fun isFullLayout(): Boolean = false
}
