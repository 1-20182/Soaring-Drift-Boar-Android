package com.melodyflow.app.ui.view

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.View
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import com.google.android.material.floatingactionbutton.FloatingActionButton
import com.melodyflow.app.R
import com.melodyflow.app.util.CoverPalette

/**
 * ponytail: 封面色彩渗透 — 将 CoverColorScheme 分发到播放界面的所有 UI 元素。
 * PlayerActivity 只需一行调用。切歌时 500ms ArgbEvaluator 交叉淡入。
 * 天花板：GradientDrawable 替换 scrim drawable，非羽化边缘。升级路径：RadialGradient vignette。
 */
object PlayerColorBinder {

    private var currentScheme: CoverPalette.CoverColorScheme? = null
    private var transitionAnimator: ValueAnimator? = null

    fun apply(rootView: View, scheme: CoverPalette.CoverColorScheme) {
        val previous = currentScheme
        currentScheme = scheme

        if (previous == null) {
            applyImmediate(rootView, scheme)
        } else {
            applyWithTransition(rootView, previous, scheme)
        }
    }

    private fun applyImmediate(rootView: View, scheme: CoverPalette.CoverColorScheme) {
        // 1. 模糊背景层：primary 色 SRC_ATOP 叠加（保留封面纹理 + 色调偏移）
        rootView.findViewById<ImageView>(R.id.ivAlbumBg)?.setColorFilter(
            scheme.primary, PorterDuff.Mode.SRC_ATOP
        )
        rootView.findViewById<ImageView>(R.id.ivAlbumBgPrev)?.setColorFilter(
            scheme.primary, PorterDuff.Mode.SRC_ATOP
        )

        // 2. scrim 渐变：background 色替换硬编码 #66000000
        updateScrim(rootView, scheme.background)

        // 3. tvArtist：副文字色
        rootView.findViewById<TextView>(R.id.tvArtist)?.setTextColor(scheme.textSecondary)

        // 4. 按钮 tint：accent 色
        rootView.findViewById<ImageButton>(R.id.btnPrevious)?.imageTintList =
            android.content.res.ColorStateList.valueOf(scheme.accent)
        rootView.findViewById<ImageButton>(R.id.btnNext)?.imageTintList =
            android.content.res.ColorStateList.valueOf(scheme.accent)
        rootView.findViewById<ImageButton>(R.id.btnPlayMode)?.imageTintList =
            android.content.res.ColorStateList.valueOf(scheme.accent)
        rootView.findViewById<ImageButton>(R.id.btnPlaylist)?.imageTintList =
            android.content.res.ColorStateList.valueOf(scheme.accent)

        // 5. FAB 播放按钮
        rootView.findViewById<FloatingActionButton>(R.id.btnPlayPause)?.imageTintList =
            android.content.res.ColorStateList.valueOf(scheme.accent)

        // 6. 状态栏背景
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            (rootView.context as? android.app.Activity)?.window?.statusBarColor =
                darken(scheme.background, 0.3f)
        }
    }

    private fun applyWithTransition(
        rootView: View,
        from: CoverPalette.CoverColorScheme,
        to: CoverPalette.CoverColorScheme
    ) {
        transitionAnimator?.cancel()
        val evaluator = ArgbEvaluator()
        transitionAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 500
            addUpdateListener { anim ->
                val fraction = anim.animatedValue as Float
                val curPrimary = evaluator.evaluate(fraction, from.primary, to.primary) as Int
                val curSecondary = evaluator.evaluate(fraction, from.secondary, to.secondary) as Int
                val curBackground = evaluator.evaluate(fraction, from.background, to.background) as Int
                val curAccent = evaluator.evaluate(fraction, from.accent, to.accent) as Int

                rootView.findViewById<ImageView>(R.id.ivAlbumBg)?.setColorFilter(
                    curPrimary, PorterDuff.Mode.SRC_ATOP
                )
                rootView.findViewById<ImageView>(R.id.ivAlbumBgPrev)?.setColorFilter(
                    curPrimary, PorterDuff.Mode.SRC_ATOP
                )
                updateScrim(rootView, curBackground)
                rootView.findViewById<TextView>(R.id.tvArtist)?.setTextColor(curSecondary)
                rootView.findViewById<ImageButton>(R.id.btnPrevious)?.imageTintList =
                    android.content.res.ColorStateList.valueOf(curAccent)
                rootView.findViewById<ImageButton>(R.id.btnNext)?.imageTintList =
                    android.content.res.ColorStateList.valueOf(curAccent)
                rootView.findViewById<ImageButton>(R.id.btnPlayMode)?.imageTintList =
                    android.content.res.ColorStateList.valueOf(curAccent)
                rootView.findViewById<ImageButton>(R.id.btnPlaylist)?.imageTintList =
                    android.content.res.ColorStateList.valueOf(curAccent)
                rootView.findViewById<FloatingActionButton>(R.id.btnPlayPause)?.imageTintList =
                    android.content.res.ColorStateList.valueOf(curAccent)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                    (rootView.context as? android.app.Activity)?.window?.statusBarColor =
                        darken(curBackground, 0.3f)
                }
            }
        }
        transitionAnimator?.start()
    }

    private fun updateScrim(rootView: View, bgColor: Int) {
        val scrim = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(
                Color.argb(0x66, Color.red(bgColor), Color.green(bgColor), Color.blue(bgColor)),
                Color.argb(0x00, Color.red(bgColor), Color.green(bgColor), Color.blue(bgColor)),
                Color.argb(0x66, Color.red(bgColor), Color.green(bgColor), Color.blue(bgColor))
            )
        )
        rootView.findViewById<View>(R.id.scrimOverlay)?.background = scrim
    }

    private fun darken(color: Int, factor: Float): Int {
        val hsv = FloatArray(3)
        Color.colorToHSV(color, hsv)
        hsv[2] = hsv[2] * factor
        return Color.HSVToColor(hsv)
    }
}
