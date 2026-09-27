package com.melodyflow.app.ui

import android.content.Context
import android.graphics.Typeface
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.slider.Slider
import com.melodyflow.app.R
import com.melodyflow.app.util.LyricStyleManager

/**
 * ponytail: 歌词样式弹窗 — 字号 Slider + 字体 chips（每枚 chip 以其自身字体渲染标签）+ 实时预览。
 * 改动即时写入 LyricStyleManager 并通过 onStyleChanged 回调刷新播放页歌词。
 */
class LyricFontDialog(
    private val ctx: Context,
    private val onStyleChanged: () -> Unit
) : BottomSheetDialog(ctx) {

    override fun show() {
        val view = LayoutInflater.from(ctx).inflate(R.layout.dialog_lyric_font, null)
        setContentView(view)

        val preview = view.findViewById<TextView>(R.id.tvFontPreview)
        val slider = view.findViewById<Slider>(R.id.sliderFontSize)
        val sizeVal = view.findViewById<TextView>(R.id.tvFontSizeVal)
        val chipContainer = view.findViewById<LinearLayout>(R.id.fontChipContainer)

        val dp = { v: Float ->
            TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, ctx.resources.displayMetrics)
        }

        fun refreshPreview() {
            preview.textSize = 18f * LyricStyleManager.getScale()
            preview.typeface = LyricStyleManager.getActiveTypeface()
        }
        refreshPreview()

        // 字号滑块
        slider.valueFrom = LyricStyleManager.MIN_SCALE
        slider.valueTo = LyricStyleManager.MAX_SCALE
        slider.stepSize = 0.1f
        slider.value = LyricStyleManager.getScale()
        sizeVal.text = "${(slider.value * 100).toInt()}%"
        slider.addOnChangeListener { _, value, _ ->
            sizeVal.text = "${(value * 100).toInt()}%"
            LyricStyleManager.setScale(value)
            refreshPreview()
            onStyleChanged()
        }

        // 字体 chips
        val selectedKey = LyricStyleManager.getFamily()
        LyricStyleManager.FONTS.forEach { font ->
            val chip = TextView(ctx).apply {
                text = font.label
                textSize = 14f
                gravity = Gravity.CENTER
                setPadding(dp(14f).toInt(), dp(8f).toInt(), dp(14f).toInt(), dp(8f).toInt())
                typeface = font.loader()
                tag = font.key
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(8f).toInt() }
                setOnClickListener {
                    // 2026-09-26 拆分后：播放页这个快捷入口只改**歌词**字体，不动全局字体
                    LyricStyleManager.setLyricFamily(font.key)
                    refreshPreview()
                    onStyleChanged()
                    updateSelection(chipContainer, font.key)
                }
            }
            chipContainer.addView(chip)
        }
        updateSelection(chipContainer, selectedKey)

        // V26 全局字体：BottomSheetDialog 用独立 inflater，Activity 工厂不覆盖——
        // show 后对自身视图树补一遍全局字体（标题/预览外的静态文本也跟随设置）。
        window?.decorView?.post {
            com.melodyflow.app.util.FontManager.applyToView(window!!.decorView)
        }

        super.show()
    }

    private fun updateSelection(container: LinearLayout, selectedKey: String) {
        val accent = ContextCompat.getColor(ctx, R.color.mf_accent)
        val stroke = ContextCompat.getColor(ctx, R.color.text_secondary)
        val textPrimary = ContextCompat.getColor(ctx, R.color.text_primary)
        for (i in 0 until container.childCount) {
            val chip = container.getChildAt(i) as TextView
            val key = chip.tag as? String ?: ""
            if (key == selectedKey) {
                chip.background = roundedDrawable(accent, 18f)
                chip.setTextColor(ContextCompat.getColor(ctx, R.color.mf_on_primary))
            } else {
                chip.background = roundedDrawableStroke(stroke, 18f)
                chip.setTextColor(textPrimary)
            }
        }
    }

    private fun roundedDrawable(fill: Int, radiusDp: Float): android.graphics.drawable.GradientDrawable =
        android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.RECTANGLE
            cornerRadius = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, radiusDp, ctx.resources.displayMetrics)
            setColor(fill)
        }

    private fun roundedDrawableStroke(stroke: Int, radiusDp: Float): android.graphics.drawable.GradientDrawable =
        android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.RECTANGLE
            cornerRadius = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, radiusDp, ctx.resources.displayMetrics)
            setStroke(2, stroke)
        }
}
