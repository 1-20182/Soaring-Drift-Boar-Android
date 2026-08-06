package com.melodyflow.app.ui.view

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.util.AttributeSet
import android.view.SurfaceHolder
import android.view.SurfaceView
import com.melodyflow.app.util.Logger
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin

/**
 * ponytail: Mineradio 银河壁纸的 Android Canvas 2D 1:1 移植（V9 完美复刻）。
 *
 * 关键参数对齐 Mineradio wallpaper.html（V9 修正 V8 的 rand 函数错误）：
 * - 确定性 rand: abs(sin(seed*3187.917)*43758.5453) % 1 — 原版实际公式（V8 误用 12.9898+fract）
 * - 粒子 1-based: i = idx + 1（原版 particles.length + 1）
 * - dpr 缩放: min(1.35, max(1, density)) + canvas.scale — 绘制用 CSS 像素
 * - 粒子数: min(760, max(420, round(cssW*cssH/4200))) 自适应
 * - 背景对角线性渐变: #050608 → rgba(primary,.12)@.52 → rgba(secondary,.10)
 * - 封面两层: 模糊(全屏铺底, alpha .25) + 清晰(圆形裁剪, alpha .92, 黑胶旋转 isPlaying 时 +0.15°/帧)
 * - 椭圆轨道: rx=cssW*0.40, ry=cssH*0.30
 * - 速度: 0.009 + rand(seed)*0.021；播放时 +0.010
 * - 时间驱动运动: a = x*2π + now*speed + sin(now*0.07+seed)*0.14
 * - ring: 0.18 + z*0.82
 * - wobble: sin(now*(0.22+rand*0.18)+seed)*12 像素 Y 偏移
 * - X 漂移: sin(now*0.11+seed)*24
 * - Y 畸变: sin(a*(1.0+rand*0.16))
 * - 闪烁: pow(0.5+0.5*sin(now*(0.50+rand*0.42)+seed), 4)
 * - 半径: max(0.7, size*(0.8+tw*1.2))
 * - 4 色系统: tw>0.74 → highlight(#fff0b8 暖)；else → secondaryColor(动态冷色)
 * - alpha: 0.045 + tw*0.18 + (playing?0.035:0)
 * - 加法混合: PorterDuff.Mode.ADD 复刻 'lighter' 发光
 * - 中心呼吸: cy += sin(now*0.28)*cssH*0.018
 * - aura 径向渐变: highlight@.12 @0, secondary@.08 @.34, transparent @1, globalAlpha=.9
 * - 绘制顺序: 背景渐变 → 封面 → 粒子(ADD) → aura(ADD)
 * - opacity 钳制: max(.35, min(1, opacity))
 *
 * 天花板：
 * - ponytail: rand 用 Double 但渲染转 Float — Float32 sin 与 Float64 视觉无差
 * - ponytail: BlurTransformation(28,3) 无 saturate(1.25) — Glide 无饱和度 transform，轻微色彩差异；升级路径：链 ColorMatrixTransformation
 * - ponytail: secondary 与 glow 同色，lane 字段保留但选色等价 — 忠实原版结构
 * - ponytail: beatLevel 接口保留未接入原版 — 原版无 beat，天花板：未来可让 beat 影响 speed/alpha
 * - ponytail: 封面模糊每帧 drawBitmap — 无 FBO 缓存，560 粒子 + 2 次 drawBitmap 60fps 够用；升级路径：预渲染到离屏 Bitmap
 */
class GalaxySurfaceView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyle: Int = 0
) : SurfaceView(context, attrs, defStyle), SurfaceHolder.Callback, Runnable, PlayerBackground {

    private data class Particle(
        val seed: Double,        // i * 11.37
        val x: Double,           // rand(i) — 基础角度偏移 ×2π
        val lane: Double,        // rand(i*5.9) — 色彩通道（忠实保留，secondary==glow 同色）
        val z: Double,           // rand(i*8.1) — ring 半径系数
        val size: Float,         // 0.6 + rand(i*4.2)*2.4
        val speedRand: Double,   // rand(seed) — 速度 .009+rand*.021
        val wobbleFreq: Double,  // .22 + rand(seed)*.18
        val yDistort: Double,    // rand(seed*2)*.16
        val twinkleFreq: Double  // .50 + rand(seed)*.42
    )

    private val particles = mutableListOf<Particle>()

    // V13: 远景 depth layers — 静态星点 + 星云预渲染到离屏 Bitmap，每帧 1 次 blit 替代 400 drawCircle+2 drawRect
    private data class BgStar(val x: Float, val y: Float, val size: Float, val phase: Double, val freq: Double)
    private val bgStars = mutableListOf<BgStar>()
    private var bgLayerBitmap: Bitmap? = null
    private val bgLayerRect = RectF()

    // V19: 流星层 — 每 8-15s 随机生成 1 颗，渐变拖尾，持续约 1.2s。不频繁以保证"浩瀚"而非"热闹"。
    // ponytail: 天花板 — 流星路径固定直线无重力弯曲；升级路径：贝塞尔曲线 + 视差远近视差。
    private data class Meteor(
        var x: Float, var y: Float,
        val vx: Float, val vy: Float,
        var life: Float,          // 1.0 → 0
        val len: Float            // 拖尾长度（像素）
    )
    private val meteors = mutableListOf<Meteor>()
    private var nextMeteorAt: Double = 0.0  // 单调时间戳（秒）；首次 8-15s 后生成

    // CSS 等效尺寸（= 物理像素 / dpr），所有绘制用这些值
    private var dpr = 1f
    private var cssW = 0f
    private var cssH = 0f
    private var cx = 0f
    private var cy = 0f
    private var rx = 0f
    private var ry = 0f
    private var particleCount = DEFAULT_PARTICLE_COUNT

    private var coverBitmap: Bitmap? = null        // 模糊封面（大星球氛围层）
    private var coverBitmapClear: Bitmap? = null   // 清晰封面（小星球封面圆盘）

    @Volatile private var running = false
    @Volatile private var isPlaying = false
    @Volatile private var beatLevel: Float = 0f
    @Volatile private var primaryColor: Int = COLOR_PRIMARY_DEFAULT
    @Volatile private var secondaryColor: Int = COLOR_SECONDARY_DEFAULT
    private val highlightColor: Int = COLOR_HIGHLIGHT
    @Volatile private var opacityValue: Float = 1f
    @Volatile private var coverRotation = 0.0      // V23: 小星球公转角度（弧度）
    // ponytail: discScale 保留接口兼容 PlayerBackground
    @Volatile private var discScale = 0.21f
    // V20: 呼吸镜头微晃偏移（sin/cos 慢速组合，2-4px，0.3-0.5Hz）
    private var breathOffsetX: Float = 0f
    private var breathOffsetY: Float = 0f

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val addXfer = PorterDuffXfermode(PorterDuff.Mode.ADD)
    private val coverBlurRect = RectF()
    private val coverClearRect = RectF()
    private val coverPath = Path()                 // 圆形裁剪路径（复用避免每帧 alloc）
    private val coverSrcRect = Rect()              // 封面源 bitmap 居中裁剪矩形
    // ponytail: shader 缓存 — 避免每帧 alloc LinearGradient/RadialGradient，surfaceChanged/setTint 时置 null 重建
    private var bgGradient: LinearGradient? = null
    private var auraGradient: RadialGradient? = null
    // V23: 环形进度（绕小星球外圈）
    @Volatile private var progressRatio: Float = 0f
    private var ringGradient: LinearGradient? = null
    private val ringRect = RectF()

    private var renderThread: Thread? = null

    init {
        holder.addCallback(this)
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        dpr = minOf(1.35f, maxOf(1f, resources.displayMetrics.density))
        cssW = width / dpr
        cssH = height / dpr
        cx = cssW / 2f
        cy = cssH / 2f
        rx = cssW * 0.40f
        ry = cssH * 0.30f
        // V13: 恢复原版粒子密度（760 上限/420 下限/÷4200）— V11 减半为 30fps 性能妥协，现 60fps+独立线程足够，
        // 粒子密度是浩瀚感的核心。天花板：弱核设备可能发热，升级路径：预渲染 star sprite blit 替代 drawCircle。
        val newCount = minOf(760, maxOf(420, (cssW * cssH / 4200).toInt()))
        if (newCount != particleCount) {
            particleCount = newCount
            initParticles()
        }
        initBgStars()
        rebuildBgLayer()
        // V19: 重置流星调度（surfaceChanged 时 now 还未取，首次 drawFrame 会初始化）
        meteors.clear()
        nextMeteorAt = 0.0
        // 尺寸变化，shader 失效
        bgGradient = null
        auraGradient = null
        ringGradient = null
    }

    // ponytail: initParticles 必须在 startRendering 之前完成，否则渲染线程 forEach 迭代
    // particles 时主线程仍在 add，触发 ConcurrentModificationException（V7-3 崩溃根因）
    override fun surfaceCreated(holder: SurfaceHolder) {
        if (particles.isEmpty()) {
            initParticles()
        }
        startRendering()
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        stopRendering()
    }

    private fun initParticles() {
        particles.clear()
        val n = particleCount
        repeat(n) { idx ->
            val i = idx + 1  // 原版 1-based: particles.length + 1
            val seed = i * 11.37
            particles.add(
                Particle(
                    seed = seed,
                    x = rand(i.toDouble()),
                    lane = rand(i * 5.9),
                    z = rand(i * 8.1),
                    size = (0.6f + rand(i * 4.2).toFloat() * 2.4f),
                    speedRand = rand(seed),
                    wobbleFreq = 0.22 + rand(seed) * 0.18,
                    yDistort = rand(seed * 2.0) * 0.16,
                    twinkleFreq = 0.50 + rand(seed) * 0.42
                )
            )
        }
    }

    // V13: 远景静态星点 — 400 颗固定位置微闪星，浩瀚感 depth layer（仿 Mineradio 远景 Points）。
    // ponytail: 天花板 — 无视差漂移（固定位置），升级路径：按 scroll/sensor 偏移做视差。
    private fun initBgStars() {
        bgStars.clear()
        if (cssW <= 0f || cssH <= 0f) return
        val n = 400
        repeat(n) { idx ->
            val i = idx + 1
            bgStars.add(
                BgStar(
                    x = rand(i * 1.7).toFloat() * cssW,
                    y = rand(i * 2.3).toFloat() * cssH,
                    size = 0.5f + rand(i * 3.1).toFloat() * 1.3f,
                    phase = rand(i * 7.7) * 6.28,
                    freq = 0.3 + rand(i * 9.1) * 0.5
                )
            )
        }
    }

    // V13: 星云 + 静态星点预渲染到离屏 Bitmap（CSS 尺寸）。每帧仅 1 次 blit 替代 400 drawCircle+2 drawRect。
    // ponytail: 天花板 — 预渲染后星点无独立闪烁，靠全局 alpha 脉冲兜底；升级路径：双缓冲 A/B 交替。
    private fun rebuildBgLayer() {
        if (cssW <= 0f || cssH <= 0f || bgStars.isEmpty()) return
        val w = cssW.toInt().coerceAtLeast(1)
        val h = cssH.toInt().coerceAtLeast(1)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.xfermode = addXfer
        // 星云径向渐变（primary/secondary 色调）
        val nr = maxOf(cssW, cssH) * 0.55f
        p.shader = RadialGradient(
            cssW * 0.22f, cssH * 0.28f, nr,
            intArrayOf((primaryColor and 0x00FFFFFF) or 0x1A000000, 0x00000000),
            floatArrayOf(0f, 1f), Shader.TileMode.CLAMP
        )
        c.drawRect(0f, 0f, cssW, cssH, p)
        p.shader = RadialGradient(
            cssW * 0.78f, cssH * 0.72f, nr,
            intArrayOf((secondaryColor and 0x00FFFFFF) or 0x15000000, 0x00000000),
            floatArrayOf(0f, 1f), Shader.TileMode.CLAMP
        )
        c.drawRect(0f, 0f, cssW, cssH, p)
        p.shader = null
        // 静态远景星点（固定中 alpha，冷色调与主粒子暖峰拉深度）
        for (s in bgStars) {
            p.color = 0x66EAF6FF
            c.drawCircle(s.x, s.y, s.size, p)
        }
        bgLayerBitmap = bmp
    }

    override fun setPlaying(playing: Boolean) {
        isPlaying = playing
    }

    override fun setBeatLevel(level: Float) {
        beatLevel = level.coerceIn(0f, 1f)
    }

    // V19: 生成一颗流星 — 起点在屏幕顶部或左/右上角，速度斜向下方
    // ponytail: 单 seed 派生多随机值，避免多次 nanoTime 相近导致 rand 输出相关。
    private fun spawnMeteor() {
        if (cssW <= 0f || cssH <= 0f) return
        val s = System.nanoTime().toDouble()
        val r1 = rand(s * 1.7).toFloat()
        val r2 = rand(s * 2.3).toFloat()
        val r3 = rand(s * 3.1).toFloat()
        val r4 = rand(s * 4.1).toFloat()
        val r5 = rand(s * 5.3).toFloat()
        val r6 = rand(s * 6.7).toFloat()
        val r7 = rand(s * 7.9).toFloat()
        val fromTop = r1 > 0.3f
        val startX = r2 * (cssW + 200f) - 100f
        val startY = if (fromTop) -20f else r3 * cssH * 0.3f
        val dirX = if (r4 > 0.5f) 1f else -1f
        val vx = (r5 * 4f + 6f) * dirX
        val vy = r6 * 4f + 5f
        val len = r7 * 80f + 60f
        meteors.add(Meteor(startX, startY, vx, vy, 1.0f, len))
    }

    // V23: 环形进度（绕小星球外圈）— display-only，无 tap-to-seek
    // ponytail: ceiling — 失去拖动 seek；upgrade：透明 overlay View 角度命中 → seekTo
    override fun setProgress(ratio: Float) {
        progressRatio = ratio.coerceIn(0f, 1f)
    }

    // V13: 封面双色影响粒子 + 星云 — primary/secondary 独立存储，粒子按 lane 选色
    override fun setTint(primary: Int, secondary: Int) {
        primaryColor = primary
        secondaryColor = secondary
        // 颜色变化，shader 失效（bgGradient 纯黑不依赖色，但仍 null 无害）
        auraGradient = null
        ringGradient = null
        bgLayerBitmap = null
        rebuildBgLayer()
    }

    override fun setCoverBitmap(bmp: Bitmap?) {
        coverBitmap = bmp?.let { com.melodyflow.app.util.BlurUtil.blurCover(it, sampleSize = 8, brightness = 0.18f, saturation = 1.5f) }
    }

    override fun setCoverBitmapClear(bmp: Bitmap?) {
        coverBitmapClear = bmp
    }

    /** ponytail: 设置封面圆盘半径系数（V23: 兼容接口，双星球模式下由 GalaxySurfaceView 自行计算大小） */
    override fun setDiscScale(scale: Float) { discScale = scale }

    // V20: 应用视觉预设 — 粒子速度/大小/亮度 + 呼吸 + 封面样式
    override fun applyPreset(preset: com.melodyflow.app.ui.view.VisualPreset) {
        // 呼吸参数在 drawFrame 中使用，这里暂存
        _breathAmpX = preset.breathAmplitudeX
        _breathAmpY = preset.breathAmplitudeY
        _breathFreqX = preset.breathFreqX
        _breathFreqY = preset.breathFreqY
        // 粒子预设加成
        _presetSpeedBoost = preset.particleSpeedBoost
        _presetSizeMultiplier = preset.particleSizeMultiplier
        _presetAlphaBoost = preset.particleAlphaBoost
        // 封面样式
        _coverIsVinyl = preset.coverStyle == com.melodyflow.app.ui.view.VisualPreset.CoverStyle.VINYL
        // 背景色调
        _bgTintAlpha = preset.bgTintAlpha
    }

    // V20: 预设驱动的呼吸参数
    @Volatile private var _breathAmpX: Float = 2f
    @Volatile private var _breathAmpY: Float = 2.5f
    @Volatile private var _breathFreqX: Double = 0.31
    @Volatile private var _breathFreqY: Double = 0.37
    // V22: 预设驱动的粒子参数
    @Volatile private var _presetSpeedBoost: Float = 0f
    @Volatile private var _presetSizeMultiplier: Float = 1f
    @Volatile private var _presetAlphaBoost: Float = 0f
    // V22: 预设驱动的封面样式 — true=黑胶唱片旋转, false=方形封面
    @Volatile private var _coverIsVinyl: Boolean = true
    // V22: 预设驱动的背景色调 alpha
    @Volatile private var _bgTintAlpha: Float = 0.12f

    private fun startRendering() {
        if (running) return
        running = true
        renderThread = Thread(this, "GalaxyRenderer").apply {
            isDaemon = true
            start()
        }
    }

    private fun stopRendering() {
        running = false
        renderThread?.join(100)
        renderThread = null
    }

    override fun run() {
        while (running) {
            val canvas = try {
                holder.lockCanvas() ?: continue
            } catch (e: Exception) {
                Logger.w(TAG, "lockCanvas failed: ${e.message}")
                continue
            }
            try {
                drawFrame(canvas)
            } finally {
                holder.unlockCanvasAndPost(canvas)
            }
            // V23: 小星球公转 — 播放时缓慢公转，暂停时静止
            // ponytail: coverRotation 现在是弧度，不再需要黑胶唱片旋转逻辑
            try {
                Thread.sleep(FRAME_INTERVAL_MS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                break
            }
        }
    }

    private fun drawFrame(canvas: Canvas) {
        canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        if (cssW <= 0f || cssH <= 0f) return

        canvas.save()
        canvas.scale(dpr, dpr)

        val now = SystemClock.elapsedRealtimeNanos() / 1e9

        // V20: 呼吸感镜头微晃 — 使用预设参数
        breathOffsetX = (sin(now * _breathFreqX) * _breathAmpX + sin(now * _breathFreqX * 1.5) * _breathAmpX * 0.6).toFloat()
        breathOffsetY = (cos(now * _breathFreqY) * _breathAmpY + cos(now * _breathFreqY * 1.4) * _breathAmpY * 0.5).toFloat()
        canvas.translate(breathOffsetX, breathOffsetY)

        val playBoost = if (isPlaying) 0.010 else 0.0
        val playBright = if (isPlaying) 0.035 else 0.0
        // V20: beat 脉冲加成 — beatLevel 驱动粒子大小/亮度/速度瞬时增强
        val beatBoost = beatLevel.toDouble() * 0.008  // 速度加成
        val beatBright = beatLevel.toDouble() * 0.06  // 亮度加成
        val beatScaleF = beatLevel * 0.4f              // 粒子大小加成
        // V22: 预设加成 — 粒子速度/亮度受 _presetSpeedBoost/_presetAlphaBoost 影响
        val presetSpeedBoost = _presetSpeedBoost.toDouble()
        val presetBrightBoost = _presetAlphaBoost.toDouble()
        val opacity = maxOf(0.35f, minOf(1f, opacityValue))
        val op255 = (opacity * 255).toInt().coerceIn(0, 255)
        val cxD = cx.toDouble()
        val cyBreath = (cy + sin(now * 0.28).toFloat() * cssH * 0.018f).toDouble()
        val rxD = rx.toDouble()
        val ryD = ry.toDouble()

        // 1. 背景固定浩瀚宇宙黑（不随封面色变）— 对角渐变 #020306→#000000→#020306
        if (bgGradient == null) {
            bgGradient = LinearGradient(
                0f, 0f, cssW, cssH,
                intArrayOf(0xFF020306.toInt(), 0xFF000000.toInt(), 0xFF020306.toInt()),
                floatArrayOf(0f, 0.52f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        paint.xfermode = null
        paint.shader = bgGradient
        paint.alpha = op255
        canvas.drawRect(0f, 0f, cssW, cssH, paint)
        paint.shader = null

        // V13: 预渲染远景层（星云+静态星点）单次 blit + 全局慢脉冲呼吸
        bgLayerBitmap?.let { bmp ->
            paint.xfermode = addXfer
            val pulse = (0.72f + 0.28f * sin(now * 0.5).toFloat())
            paint.alpha = (op255 * pulse).toInt().coerceIn(0, 255)
            bgLayerRect.set(0f, 0f, cssW, cssH)
            canvas.drawBitmap(bmp, null, bgLayerRect, paint)
            paint.xfermode = null
        }

        // 2. 大星球（气体巨行星风格，衬托）+ 小星球（封面，公转）
        // ponytail: V23 双星球效果 — 大星球用封面主色径向渐变，小星球显示封面圆盘
        // 大星球：中心偏下，半径约 min(W,H)*0.32，封面模糊铺底 + 径向渐变边缘光
        val bigPlanetRadius = minOf(cssW, cssH) * 0.32f
        val bigPlanetCx = cx
        val bigPlanetCy = cy + cssH * 0.04f  // 稍偏下，给小星球轨道留空

        // 大星球模糊封面氛围层（已有 coverBitmap 模糊，限制到大星球范围内）
        coverBitmap?.let { bmp ->
            paint.xfermode = null
            paint.isFilterBitmap = true
            paint.alpha = ((0.55f * opacity) * 255).toInt().coerceIn(0, 255)
            // 居中裁剪到正方形，缩放到大星球直径
            val srcW = bmp.width
            val srcH = bmp.height
            val srcSize = minOf(srcW, srcH)
            val srcOffX = (srcW - srcSize) * 0.5f
            val srcOffY = (srcH - srcSize) * 0.5f
            coverSrcRect.set(
                srcOffX.toInt(), srcOffY.toInt(),
                (srcOffX + srcSize).toInt(), (srcOffY + srcSize).toInt()
            )
            // 圆形裁剪大星球
            coverPath.reset()
            coverPath.addCircle(bigPlanetCx, bigPlanetCy, bigPlanetRadius, Path.Direction.CW)
            canvas.save()
            canvas.clipPath(coverPath)
            coverClearRect.set(
                bigPlanetCx - bigPlanetRadius, bigPlanetCy - bigPlanetRadius,
                bigPlanetCx + bigPlanetRadius, bigPlanetCy + bigPlanetRadius
            )
            canvas.drawBitmap(bmp, coverSrcRect, coverClearRect, paint)
            canvas.restore()
        }

        // 大星球边缘光晕（径向渐变 — 中心透明，边缘 primary 色薄环）
        val bigPlanetGlow = RadialGradient(
            bigPlanetCx, bigPlanetCy, bigPlanetRadius,
            intArrayOf(0x00000000, 0x00000000, (primaryColor and 0x00FFFFFF) or 0x33000000),
            floatArrayOf(0f, 0.75f, 1f),
            Shader.TileMode.CLAMP
        )
        paint.xfermode = null
        paint.shader = bigPlanetGlow
        paint.alpha = op255
        canvas.drawCircle(bigPlanetCx, bigPlanetCy, bigPlanetRadius, paint)
        paint.shader = null

        // 大星球暗面（右下角阴影模拟光照）
        val shadowGrad = RadialGradient(
            bigPlanetCx + bigPlanetRadius * 0.3f, bigPlanetCy + bigPlanetRadius * 0.3f,
            bigPlanetRadius * 1.1f,
            0x00000000, 0x99000000, Shader.TileMode.CLAMP
        )
        paint.shader = shadowGrad
        paint.alpha = op255
        canvas.drawCircle(bigPlanetCx, bigPlanetCy, bigPlanetRadius, paint)
        paint.shader = null

        // V23: 大星球大气层光环（类 Saturn 环，扁椭圆）— 增强行星感
        paint.xfermode = null
        paint.style = Paint.Style.STROKE
        val ringW = bigPlanetRadius * 1.6f
        val ringH = bigPlanetRadius * 0.18f  // 极扁，模拟视角倾斜
        val ringOuterStroke = 3f * dpr
        val ringInnerStroke = 1.5f * dpr
        // 外环（淡 primary 色）
        paint.strokeWidth = ringOuterStroke
        paint.color = (primaryColor and 0x00FFFFFF) or 0x2AFFFFFF.toInt()
        paint.pathEffect = null
        canvas.save()
        canvas.scale(1f, ringH / ringW, bigPlanetCx, bigPlanetCy)  // 压缩 Y 模拟透视
        canvas.drawCircle(bigPlanetCx, bigPlanetCy, ringW, paint)
        // 内环（更淡 secondary 色）
        paint.strokeWidth = ringInnerStroke
        paint.color = (secondaryColor and 0x00FFFFFF) or 0x18FFFFFF.toInt()
        canvas.drawCircle(bigPlanetCx, bigPlanetCy, ringW * 0.85f, paint)
        canvas.restore()
        paint.style = Paint.Style.FILL

        // 小星球（封面圆盘）— 围绕大星球公转
        coverBitmapClear?.let { bmp ->
            val smallPlanetRadius = minOf(cssW, cssH) * 0.11f
            // 公转角度：播放时旋转，暂停时静止（弧度/帧）
            val orbitSpeed = if (isPlaying) 0.012 + beatLevel.toDouble() * 0.004 else 0.0
            coverRotation += orbitSpeed
            // 椭圆轨道参数
            val orbitRx = bigPlanetRadius * 1.25f
            val orbitRy = bigPlanetRadius * 0.75f
            val smallPlanetCx = (bigPlanetCx + cos(coverRotation) * orbitRx).toFloat()
            val smallPlanetCy = (bigPlanetCy + sin(coverRotation) * orbitRy * 0.6f).toFloat()  // Y 压缩模拟透视

            // 绘制轨道虚线（极淡）
            paint.xfermode = null
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 0.8f
            paint.color = (primaryColor and 0x00FFFFFF) or 0x14FFFFFF.toInt()
            paint.pathEffect = android.graphics.DashPathEffect(floatArrayOf(3f, 6f), 0f)
            val orbitPath = Path().apply {
                // 椭圆轨道
                for (i in 0..360 step 3) {
                    val rad = Math.toRadians(i.toDouble())
                    val ox = (bigPlanetCx + cos(rad) * orbitRx).toFloat()
                    val oy = (bigPlanetCy + sin(rad) * orbitRy * 0.6f).toFloat()
                    if (i == 0) moveTo(ox, oy)
                    else lineTo(ox, oy)
                }
                close()
            }
            canvas.drawPath(orbitPath, paint)
            paint.pathEffect = null
            paint.style = Paint.Style.FILL

            // 小星球阴影（投影）
            paint.color = 0x33000000
            canvas.drawCircle(smallPlanetCx + 3f * dpr, smallPlanetCy + 3f * dpr, smallPlanetRadius, paint)

            // 小星球封面
            val srcW = bmp.width
            val srcH = bmp.height
            val srcSize = minOf(srcW, srcH)
            val srcOffX = (srcW - srcSize) * 0.5f
            val srcOffY = (srcH - srcSize) * 0.5f
            coverSrcRect.set(
                srcOffX.toInt(), srcOffY.toInt(),
                (srcOffX + srcSize).toInt(), (srcOffY + srcSize).toInt()
            )
            coverPath.reset()
            coverPath.addCircle(smallPlanetCx, smallPlanetCy, smallPlanetRadius, Path.Direction.CW)
            canvas.save()
            canvas.clipPath(coverPath)
            coverClearRect.set(
                smallPlanetCx - smallPlanetRadius, smallPlanetCy - smallPlanetRadius,
                smallPlanetCx + smallPlanetRadius, smallPlanetCy + smallPlanetRadius
            )
            paint.xfermode = null
            paint.alpha = ((0.95f * opacity) * 255).toInt().coerceIn(0, 255)
            canvas.drawBitmap(bmp, coverSrcRect, coverClearRect, paint)
            canvas.restore()

            // 小星球边缘光环
            paint.xfermode = null
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 1.5f
            paint.color = (primaryColor and 0x00FFFFFF) or 0x66FFFFFF.toInt()
            canvas.drawCircle(smallPlanetCx, smallPlanetCy, smallPlanetRadius, paint)

            // V23: 环形进度（小星球外圈）— 播放进度可视化
            if (progressRatio > 0f) {
                val ringStrokeW = 2.5f * dpr
                val ringRadius = smallPlanetRadius + 4f * dpr
                paint.strokeWidth = ringStrokeW
                paint.strokeCap = android.graphics.Paint.Cap.ROUND
                // 背景轨道
                paint.color = 0x1AFFFFFF
                ringRect.set(
                    smallPlanetCx - ringRadius, smallPlanetCy - ringRadius,
                    smallPlanetCx + ringRadius, smallPlanetCy + ringRadius
                )
                canvas.drawArc(ringRect, -90f, 360f, false, paint)
                // 进度弧
                paint.color = (primaryColor and 0x00FFFFFF) or 0xCC000000.toInt()
                canvas.drawArc(ringRect, -90f, progressRatio * 360f, false, paint)
                paint.strokeCap = android.graphics.Paint.Cap.BUTT
            }

            paint.style = Paint.Style.FILL
        }

        // 3. 粒子 + aura（加法混合 'lighter'）
        paint.xfermode = addXfer
        val twoPi = 2.0 * PI
        for (p in particles) {
            val speed = 0.009 + p.speedRand * 0.021 + playBoost + beatBoost + presetSpeedBoost
            var a = (p.x * twoPi + now * speed + sin(now * 0.07 + p.seed) * 0.14) % twoPi
            if (a < 0) a += twoPi
            val ring = 0.18 + p.z * 0.82
            val wobble = sin(now * p.wobbleFreq + p.seed) * 12.0
            val px = cxD + cos(a) * rxD * ring + sin(now * 0.11 + p.seed) * 24.0
            val py = cyBreath + sin(a * (1.0 + p.yDistort)) * ryD * ring + wobble
            val tw = (0.5 + 0.5 * sin(now * p.twinkleFreq + p.seed)).pow(4.0)
            // V20: beat 脉冲加成 — 粒子大小在 beat 时瞬时放大
            val r = maxOf(0.7f, p.size * _presetSizeMultiplier * (0.8f + tw.toFloat() * 1.2f + beatScaleF))
            // V13: 粒子按 lane 选 primary/secondary（封面双色影响粒子色），暖峰高亮保留
            val col = when {
                tw > 0.74 -> highlightColor
                p.lane > 0.5 -> primaryColor
                else -> secondaryColor
            }
            val alpha = ((0.045 + tw * 0.18 + playBright + beatBright + presetBrightBoost) * opacity).toFloat().coerceIn(0f, 1f)
            paint.color = ((alpha * 255).toInt().coerceIn(0, 255) shl 24) or (col and 0x00FFFFFF)
            canvas.drawCircle(px.toFloat(), py.toFloat(), r, paint)
        }

        // V19: 流星层（ADD 混合，加亮星空）— 调度生成 + 移动 + 绘制
        // ponytail: 调度用单调 now（秒），与粒子运动同源；生成间隔 8-15s 随机；寿命 ~1.2s。
        if (nextMeteorAt == 0.0) {
            nextMeteorAt = now + 8.0 + rand(now * 1.3) * 7.0
        }
        if (now >= nextMeteorAt) {
            spawnMeteor()
            nextMeteorAt = now + 8.0 + rand(now * 2.7 + 1.1) * 7.0
        }
        if (meteors.isNotEmpty()) {
            val dt = 0.016f  // ~60fps per frame
            for (i in meteors.indices.reversed()) {
                val m = meteors[i]
                m.x += m.vx * dt
                m.y += m.vy * dt
                m.life -= 0.014f  // ~1.2s 寿命
                if (m.life <= 0f || m.x < -200f || m.x > cssW + 200f || m.y > cssH + 200f) {
                    meteors.removeAt(i)
                    continue
                }
                // 拖尾终点 = 当前位置 - 速度方向 * len
                val tailX = m.x - m.vx * m.len * 0.08f
                val tailY = m.y - m.vy * m.len * 0.08f
                // 拖尾渐变：白头 → 蓝紫尾 → 透明
                val meteorGrad = LinearGradient(
                    m.x, m.y, tailX, tailY,
                    intArrayOf(
                        ((m.life * 255).toInt().coerceIn(0, 255) shl 24) or 0x00FFFFFF,           // 白头
                        ((m.life * 0.5f * 255).toInt().coerceIn(0, 255) shl 24) or (primaryColor and 0x00FFFFFF),  // 主色中段
                        0x00000000                                                                               // 透明尾
                    ),
                    floatArrayOf(0f, 0.4f, 1f),
                    Shader.TileMode.CLAMP
                )
                paint.shader = meteorGrad
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 2.2f
                paint.strokeCap = android.graphics.Paint.Cap.ROUND
                // life 衰减时 alpha 也衰减（通过 gradient 的 alpha 通道实现）
                canvas.drawLine(m.x, m.y, tailX, tailY, paint)
                // 头部光点（白心 + 主色光晕）
                paint.style = Paint.Style.FILL
                paint.shader = null
                paint.color = ((m.life * 255).toInt().coerceIn(0, 255) shl 24) or 0x00FFFFFF
                canvas.drawCircle(m.x, m.y, 2.0f, paint)
                // 头部光晕（主色，更大半径低 alpha）
                paint.color = ((m.life * 0.4f * 255).toInt().coerceIn(0, 255) shl 24) or (primaryColor and 0x00FFFFFF)
                canvas.drawCircle(m.x, m.y, 5.0f, paint)
            }
            // reset paint style for aura
            paint.style = Paint.Style.FILL
        }

        // 4. aura 径向渐变（仍在 ADD 混合下，globalAlpha=.9）— shader 缓存复用
        val auraRadius = maxOf(cssW, cssH) * 0.54f
        if (auraGradient == null) {
            auraGradient = RadialGradient(
                cx, cyBreath.toFloat(), auraRadius,
                intArrayOf(
                    (highlightColor and 0x00FFFFFF) or 0x1F000000,
                    (secondaryColor and 0x00FFFFFF) or 0x14000000,
                    0x00000000
                ),
                floatArrayOf(0f, 0.34f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        paint.shader = auraGradient
        paint.alpha = (0.9f * 255).toInt()
        canvas.drawRect(0f, 0f, cssW, cssH, paint)
        paint.shader = null
        paint.xfermode = null

        canvas.restore()
    }

    companion object {
        private const val TAG = "GalaxySurfaceView"
        private const val DEFAULT_PARTICLE_COUNT = 560
        // V13: 60fps（33→16ms）— 30fps 粒子运动肉眼可见卡顿；SurfaceView 独立线程不阻塞 UI，60fps 流畅。
        // ponytail: 降为 50fps（20ms）— 760 粒子 60fps 在中端机 GPU 瓶颈明显，50fps 视觉差异小但 GPU 降压 ~20%
        private const val FRAME_INTERVAL_MS = 20L
        private const val COLOR_PRIMARY_DEFAULT = 0xFFD6F8FF.toInt()
        private const val COLOR_SECONDARY_DEFAULT = 0xFF9CFFDF.toInt()
        private const val COLOR_HIGHLIGHT = 0xFFFFF0B8.toInt()

        /** ponytail: 原版 rand — abs(sin(seed*3187.917)*43758.5453) % 1，与 JS Float64 一致 */
        internal fun rand(seed: Double): Double {
            return abs(sin(seed * 3187.917) * 43758.5453) % 1.0
        }

        /** ponytail: 粒子选色纯函数 — tw>0.74 暖色峰，否则 secondaryColor 冷色基 */
        internal fun pickParticleColor(twinkle: Float, tint: Int): Int =
            if (twinkle > 0.74f) COLOR_HIGHLIGHT else tint

        /** ponytail: 粒子半径纯函数 — max(0.7, size*(0.8+tw*1.2)) */
        internal fun particleRadius(size: Float, twinkle: Float): Float =
            max(0.7f, size * (0.8f + twinkle * 1.2f))
    }
}
