package com.melodyflow.app.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ObjectAnimator
import android.content.Intent
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.os.Bundle
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.DecelerateInterpolator
import androidx.appcompat.app.AppCompatActivity

/**
 * Mineradio 式启动页：深色背景 + 渐变文字 + 信号线动画。
 * 2.5s 后淡出跳转 MainActivity。
 * 原生 Canvas 动画，零外部依赖。
 */
class SplashActivity : AppCompatActivity() {

    private var launched = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // ponytail: 如果 Task 中已有 MainActivity（用户从桌面图标恢复后台应用），
        // 直接 finish 自己让系统恢复已有 Task 栈，不重走启动流程
        if (!isTaskRoot) {
            val intent = intent
            if (intent?.action == Intent.ACTION_MAIN || intent?.hasCategory(Intent.CATEGORY_LAUNCHER) == true) {
                finish()
                return
            }
        }

        // 深色 window 背景：在系统 Activity 切换动画期间也显示深色，避免白屏闪烁
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(0xFF06060E.toInt()))
        // ponytail: 确保窗口绘制优先级高于 MIUI 系统 Activity 切换动画
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
        window.statusBarColor = 0xFF06060E.toInt()
        window.navigationBarColor = 0xFF06060E.toInt()

        val splashView = SplashView(this)
        setContentView(splashView)

        splashView.startAnimation {
            launchMain()
        }
    }

    private fun launchMain() {
        if (launched) return
        launched = true
        startActivity(Intent(this, MainActivity::class.java))
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
        finish()
    }

    override fun onBackPressed() {}

    /**
     * Mineradio 启动动画 View — Canvas 自绘：
     * 1. 深色背景 #06060e
     * 2. 居中 App 名称渐变文字（青→紫）
     * 3. 三条信号竖线依次亮起
     * 4. 整体淡出
     */
    private class SplashView(context: SplashActivity) : View(context) {
        private val bgColor = 0xFF06060E.toInt()

        // Text
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 52f * resources.displayMetrics.density
            typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD)
            textAlign = Paint.Align.CENTER
            letterSpacing = 0.08f
        }
        private val appName = "MelodyFlow"

        // Signal bars
        private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        private val barDimColor = 0x1AFFFFFF  // 10% white
        private val barBrightColor = 0xFF00F5D4.toInt()  // Mineradio 青
        private val barWidth = 3f * resources.displayMetrics.density
        private val barGap = 10f * resources.displayMetrics.density
        private val barHeight = 24f * resources.displayMetrics.density

        // Animation state
        private var textAlpha = 0f
        private var barAlphas = floatArrayOf(0f, 0f, 0f)
        private var globalAlpha = 1f
        private var gradientShader: LinearGradient? = null

        // Colors for gradient
        private val gradientStart = 0xFF00F5D4.toInt()  // 青
        private val gradientEnd = 0xFFCDB6E8.toInt()    // 紫

        private var onComplete: (() -> Unit)? = null

        fun startAnimation(onComplete: () -> Unit) {
            this.onComplete = onComplete
            val density = resources.displayMetrics.density

            // Phase 1: Text fade in (0-800ms)
            val textAnim = ObjectAnimator.ofFloat(this, "textAlpha", 0f, 1f).apply {
                duration = 800
                interpolator = DecelerateInterpolator()
            }

            // Phase 2: Signal bars light up sequentially (600-1800ms)
            val bar1 = ObjectAnimator.ofFloat(this, "barAlpha0", 0f, 1f).apply {
                startDelay = 600; duration = 300; interpolator = AccelerateDecelerateInterpolator()
            }
            val bar2 = ObjectAnimator.ofFloat(this, "barAlpha1", 0f, 1f).apply {
                startDelay = 1100; duration = 300; interpolator = AccelerateDecelerateInterpolator()
            }
            val bar3 = ObjectAnimator.ofFloat(this, "barAlpha2", 0f, 1f).apply {
                startDelay = 1600; duration = 300; interpolator = AccelerateDecelerateInterpolator()
            }

            // Phase 3: Global fade out (2000-3000ms)
            val fadeOut = ObjectAnimator.ofFloat(this, "globalAlpha", 1f, 0f).apply {
                startDelay = 2000; duration = 1000; interpolator = AccelerateDecelerateInterpolator()
            }

            fadeOut.addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    onComplete()
                }
            })

            textAnim.start()
            bar1.start()
            bar2.start()
            bar3.start()
            fadeOut.start()
        }

        // Property setters for ObjectAnimator
        fun setTextAlpha(v: Float) { textAlpha = v; invalidate() }
        fun setBarAlpha0(v: Float) { barAlphas[0] = v; invalidate() }
        fun setBarAlpha1(v: Float) { barAlphas[1] = v; invalidate() }
        fun setBarAlpha2(v: Float) { barAlphas[2] = v; invalidate() }
        fun setGlobalAlpha(v: Float) { globalAlpha = v; invalidate() }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            val gAlpha = (globalAlpha * 255).toInt().coerceIn(0, 255)

            // Background
            canvas.drawColor(bgColor)

            // Gradient text
            if (gradientShader == null && w > 0) {
                val cx = w / 2f
                val textWidth = textPaint.measureText(appName)
                gradientShader = LinearGradient(
                    cx - textWidth / 2f, 0f, cx + textWidth / 2f, 0f,
                    gradientStart, gradientEnd,
                    Shader.TileMode.CLAMP
                )
                textPaint.shader = gradientShader
            }
            textPaint.alpha = (textAlpha * gAlpha).toInt().coerceIn(0, 255)
            canvas.drawText(appName, w / 2f, h * 0.46f, textPaint)

            // Signal bars below text
            val barY = h * 0.46f + 40f * resources.displayMetrics.density
            val totalBarsWidth = barWidth * 3 + barGap * 2
            val barStartX = w / 2f - totalBarsWidth / 2f

            for (i in 0..2) {
                val x = barStartX + i * (barWidth + barGap)
                val alpha = barAlphas[i]
                barPaint.color = if (alpha > 0.5f) barBrightColor else barDimColor
                barPaint.alpha = ((if (alpha > 0.5f) alpha else 0.2f) * gAlpha).toInt().coerceIn(0, 255)
                canvas.drawRoundRect(x, barY, x + barWidth, barY + barHeight, barWidth / 2f, barWidth / 2f, barPaint)
            }
        }
    }
}
