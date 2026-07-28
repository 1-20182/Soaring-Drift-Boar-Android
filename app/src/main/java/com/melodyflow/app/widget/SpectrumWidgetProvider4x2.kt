package com.melodyflow.app.widget

import android.content.Context
import android.graphics.Bitmap
import com.bumptech.glide.load.Transformation
import com.bumptech.glide.load.resource.bitmap.RoundedCorners
import com.melodyflow.app.R

/**
 * 4x2 完整频谱小组件：圆角封面 + 标题 + 来源标签 + 频谱 + 进度条 + 上一曲/播放/下一曲。
 * 空子类——仅声明 layoutRes/频谱条数/封面圆角裁剪/完整布局，由基类统一渲染。
 */
class SpectrumWidgetProvider4x2 : SpectrumWidgetProvider() {

    override fun layoutRes(): Int = R.layout.widget_spectrum_4x2

    override fun spectrumBars(): Int = 32

    override fun coverTransform(context: Context): Transformation<Bitmap> =
        RoundedCorners((14f * context.resources.displayMetrics.density).toInt())

    override fun isFullLayout(): Boolean = true
}
