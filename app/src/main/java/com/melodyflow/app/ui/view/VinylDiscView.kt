package com.melodyflow.app.ui.view

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator

/**
 * ponytail: 黑胶唱片 View — Canvas 绘制圆形黑胶 + 专辑封面 + 中心轴孔，播放时 40s/圈旋转。
 *
 * 还原设计稿 .vinyl-disc 视觉：深黑径向渐变盘 + 同心圆纹槽 + 圆形封面 + 中心轴孔 + 主色辉光。
 * 由 PlayerActivity 布局定位（竖屏中下 / 横屏左侧），替代旧 GL CoverDiscRenderer 轨道小星球封面。
 *
 * 复用 HomeDiscView 的 ValueAnimator 旋转模式；去 sleeve/wave/conic（黑胶只需纹槽+封面）。
 * 天花板：单封面纹理；升级路径：双纹理(模糊氛围+清晰封面)已由背景 HorizonShader 承担氛围层。
 */
class VinylDiscView @JvmOverloads constructor(
    ctx: Context,
    attrs: AttributeSet? = null,
    defStyle: Int = 0
) : View(ctx, attrs, defStyle) {

    private companion object {
        private const val ROTATION_PERIOD_MS = 40_000L   // 设计稿 spin 40s
        // 黑胶材质色（物理材质色，作为唯一例外直接写死，非主题色）
        private const val DISC_CENTER = 0xFF0A0A12.toInt()
        private const val DISC_EDGE = 0xFF050508.toInt()
        private const val SPINDLE_COLOR = 0xFF050508.toInt()
    }

    private var coverBitmap: Bitmap? = null
    private var coverShader: BitmapShader? = null
    private var primaryColor: Int = 0xFF5B8CFF.toInt()

    private var discRotation = 0f
    private var rotationAnimator: ValueAnimator? = null
    private var isPlaying = false

    private val discPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val groovePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val coverPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val spindlePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val spindleBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val coverBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private val coverMatrix = Matrix()
    private var discCx = 0f
    private var discCy = 0f
    private var discR = 0f
    private var coverR = 0f

    init {
        groovePaint.color = 0x08FFFFFF.toInt()     // 纹槽极淡白
        groovePaint.style = Paint.Style.STROKE
        groovePaint.strokeWidth = 1f
        spindlePaint.color = SPINDLE_COLOR
        spindlePaint.style = Paint.Style.FILL
        spindleBorderPaint.color = 0x33FFFFFF.toInt()
        spindleBorderPaint.style = Paint.Style.STROKE
        spindleBorderPaint.strokeWidth = 1f
        coverBorderPaint.style = Paint.Style.STROKE
        // ponytail: 软件层加速 radial gradient + bitmapshader 圆形裁剪质量
        setLayerType(LAYER_TYPE_HARDWARE, null)
    }

    /** 设置专辑封面 Bitmap（null 清除，显示占位） */
    fun setCoverBitmap(bm: Bitmap?) {
        coverBitmap = bm
        coverShader = bm?.let { BitmapShader(it, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) }
        invalidate()
    }

    /** 设置主色（辉光 + 封面描边），由 CoverPalette 提取 */
    fun setTint(primary: Int) {
        primaryColor = primary
        invalidate()
    }

    /** 播放状态：true 启动旋转，false 暂停（保留当前角度） */
    fun setPlaying(playing: Boolean) {
        if (playing == isPlaying) return
        isPlaying = playing
        if (playing) startRotation() else pauseRotation()
    }

    private fun startRotation() {
        if (rotationAnimator?.isRunning == true) return
        // 已暂停的 animator 直接 resume；否则新建从当前角度继续
        rotationAnimator?.let { if (it.isPaused) { it.resume(); return } }
        val anim = ValueAnimator.ofFloat(discRotation, discRotation + 360f)
        anim.duration = ROTATION_PERIOD_MS
        anim.interpolator = LinearInterpolator()
        anim.repeatCount = ValueAnimator.INFINITE
        anim.addUpdateListener {
            discRotation = it.animatedValue as Float
            invalidate()
        }
        rotationAnimator = anim
        anim.start()
    }

    private fun pauseRotation() {
        rotationAnimator?.let {
            if (it.isRunning) it.pause()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val dp = resources.displayMetrics.density
        // 默认 220dp 方形，布局可覆盖；取宽高约束的较小值保证方形黑胶不变形
        val defaultSize = (220 * dp).toInt()
        val w = resolveSize(defaultSize, widthMeasureSpec)
        val h = resolveSize(defaultSize, heightMeasureSpec)
        val side = minOf(w, h)
        setMeasuredDimension(side, side)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val dp = resources.displayMetrics.density
        discCx = w / 2f
        discCy = h / 2f
        discR = (minOf(w, h) / 2f) - 2 * dp     // 留 2dp 边距给辉光
        coverR = discR - 6 * dp                  // 封面比盘小 6dp（设计 190 vs 180 ≈ 5%）
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val dp = resources.displayMetrics.density
        drawGlow(canvas)
        // 旋转层：盘 + 纹槽 + 封面 + 中心轴孔 一起旋转
        canvas.save()
        canvas.rotate(discRotation, discCx, discCy)
        drawDisc(canvas)
        drawGrooves(canvas, dp)
        drawCover(canvas)
        drawSpindle(canvas, dp)
        canvas.restore()
        drawCoverBorder(canvas, dp)
    }

    /** 主色辉光：盘后方径向渐变光晕（模拟设计 box-shadow） */
    private fun drawGlow(canvas: Canvas) {
        val glowR = discR * 1.15f
        glowPaint.shader = RadialGradient(
            discCx, discCy, glowR,
            intArrayOf(
                (primaryColor and 0x00FFFFFF) or 0x59FFFFFF.toInt(),  // 35% 主色
                (primaryColor and 0x00FFFFFF) or 0x14FFFFFF.toInt(),  // 8% 主色
                Color.TRANSPARENT
            ),
            floatArrayOf(0.55f, 0.78f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(discCx, discCy, glowR, glowPaint)
    }

    /** 黑胶盘体：深黑径向渐变 */
    private fun drawDisc(canvas: Canvas) {
        discPaint.shader = RadialGradient(
            discCx, discCy, discR,
            DISC_CENTER, DISC_EDGE,
            Shader.TileMode.CLAMP
        )
        discPaint.style = Paint.Style.FILL
        canvas.drawCircle(discCx, discCy, discR, discPaint)
    }

    /** 同心圆纹槽：从封面外缘到盘缘均匀分布 */
    private fun drawGrooves(canvas: Canvas, dp: Float) {
        val step = 2.4f * dp
        var r = coverR + 4 * dp
        val maxR = discR - 1
        while (r < maxR) {
            canvas.drawCircle(discCx, discCy, r, groovePaint)
            r += step
        }
    }

    /** 圆形封面：BitmapShader 填充圆 */
    private fun drawCover(canvas: Canvas) {
        val bm = coverBitmap ?: return
        val shader = coverShader ?: return
        val sz = coverR * 2
        coverMatrix.reset()
        val scale = sz / bm.width.coerceAtLeast(1)
        coverMatrix.setScale(scale, scale)
        coverMatrix.postTranslate(discCx - coverR, discCy - coverR)
        shader.setLocalMatrix(coverMatrix)
        coverPaint.shader = shader
        coverPaint.style = Paint.Style.FILL
        canvas.drawCircle(discCx, discCy, coverR, coverPaint)
        coverPaint.shader = null
    }

    /** 中心轴孔：小黑点 + 边框（设计 14px ≈ 4.5dp） */
    private fun drawSpindle(canvas: Canvas, dp: Float) {
        val spindleR = 4.5f * dp
        canvas.drawCircle(discCx, discCy, spindleR, spindlePaint)
        canvas.drawCircle(discCx, discCy, spindleR, spindleBorderPaint)
    }

    /** 封面外圈描边：主色半透明，强化封面与黑胶的分界 */
    private fun drawCoverBorder(canvas: Canvas, dp: Float) {
        coverBorderPaint.color = (primaryColor and 0x00FFFFFF) or 0x66FFFFFF.toInt()
        coverBorderPaint.strokeWidth = 1 * dp
        canvas.drawCircle(discCx, discCy, coverR, coverBorderPaint)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (isPlaying) startRotation()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        rotationAnimator?.cancel()
        rotationAnimator = null
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == VISIBLE && isPlaying) startRotation() else pauseRotation()
    }
}
