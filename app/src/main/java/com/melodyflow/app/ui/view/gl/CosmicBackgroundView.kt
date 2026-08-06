package com.melodyflow.app.ui.view.gl

import android.content.Context
import android.graphics.Bitmap
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import com.melodyflow.app.ui.view.PlayerBackground
import com.melodyflow.app.ui.view.VisualPreset
import com.melodyflow.app.util.Logger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/**
 * ponytail: 宇宙动态背景 GL 视图 —— PlayerBackground 的 GL 实现，drop-in 替换 GalaxySurfaceView。
 *
 * 渲染管线（D1/D2/D3）：
 * 1. 宇宙场景 fullscreen shader（17 场景，见 ShaderLibrary），预编译交错编译（D4）
 * 2. HALF_RES tier → 半分辨率 FBO 渲染 + 全屏纹理 blit 上采样（GLES2 无 glBlitFramebuffer，用 quad 采样）
 * 3. 封面唱片 + 进度环（CoverDiscRenderer）叠加于全分辨率 framebuffer
 * 4. runtime 探针：前 60 帧测 median 帧时间 → >50ms 回退 Canvas / >33ms 降半分辨率（D8）
 * 5. 编译失败 / 探针过慢 → fallbackListener.onFallback() 通知 PlayerActivity 切回 GalaxySurfaceView
 *
 * 接口对齐（D5）：8 方法转 GL 线程 queueEvent 执行。setCoverBitmap(blurred)=no-op（宇宙场景即背景）。
 * 天花板：FBO 上采样为最近邻/双线性，无锐化；升级路径：Lanczos 近似 shader。
 */
class CosmicBackgroundView(context: Context) : GLSurfaceView(context), PlayerBackground {

    companion object {
        private const val TAG = "CosmicRenderer"
        private const val HIGHLIGHT_R = 1f
        private const val HIGHLIGHT_G = 0.94f
        private const val HIGHLIGHT_B = 0.72f
        private const val ROT_SPEED = 0.314159f // rad/s ≈ Canvas 60fps 下 0.30°/帧
        private val QUAD: FloatBuffer = ByteBuffer.allocateDirect(8 * 4).order(ByteOrder.nativeOrder())
            .asFloatBuffer().apply {
                put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)); position(0)
            }
        private const val BLIT_FRAG = """
precision mediump float;
varying vec2 vUv;
uniform sampler2D uTex;
void main(){ gl_FragColor = texture2D(uTex, vUv); }
"""
    }

    /** GL 编译失败 / 探针过慢时回调，PlayerActivity 据此切回 GalaxySurfaceView */
    interface FallbackListener {
        fun onFallback()
    }

    /**
     * ponytail: 封面盘可见性开关。默认 true（兼容旧双星球视觉）；
     * 设为 false 时 CoverDiscRenderer 不绘制——用于黑胶 VinylDiscView 接管封面的新方案，
     * 避免地平线背景星球与轨道小星球封面同时出现造成双星球冲突。
     */
    @Volatile
    var coverDiscVisible: Boolean = true

    private val renderer = CosmicRenderer(context)
    var fallbackListener: FallbackListener? = null

    init {
        setEGLContextClientVersion(2)
        // ponytail: 8/8/8/8 RGBA，无深度/模板（纯 2D）；半透明需 alpha
        setEGLConfigChooser(8, 8, 8, 8, 0, 0)
        setRenderer(renderer)
        renderMode = RENDERMODE_CONTINUOUSLY
    }

    // ---- PlayerBackground 8 方法（转 GL 线程）----
    override fun setPlaying(playing: Boolean) {
        queueEvent { renderer.playing = if (playing) 1f else 0f }
    }

    override fun setBeatLevel(level: Float) {
        queueEvent { renderer.beat = (level * renderer.beatIntensity).coerceIn(0f, 1f) }
    }

    override fun setProgress(ratio: Float) {
        queueEvent { renderer.progress = ratio.coerceIn(0f, 1f) }
    }

    override fun setTint(primary: Int, secondary: Int) {
        val p = intToRgb(primary)
        val s = intToRgb(secondary)
        queueEvent {
            renderer.primary = p
            renderer.secondary = s
        }
    }

    override fun setCoverBitmap(bmp: Bitmap?) {
        // ponytail: coverparallax 场景下上传封面+伪深度图做视差背景；其他场景保持 no-op
        if (bmp == null) {
            queueEvent { renderer.hasParallaxCover = false }
            return
        }
        // 异步生成深度图（128x128 CPU 算法，~5ms），完成后 queueEvent 上传 GL 线程
        Thread {
            val depthBmp = generateDepthMap(bmp)
            queueEvent { renderer.uploadParallaxCover(bmp, depthBmp) }
        }.start()
    }

    /**
     * ponytail: 伪深度图生成——纯 CPU 算法，无 ML 模型。
     * depth = 0.4*luminance + 0.4*centerWeight(高斯) + 0.2*lum*centerWeight
     * 假设：专辑封面主体居中明亮→近，边缘暗淡→远。对艺术化封面效果稳定。
     * 天花板：非真实几何深度；升级路径：TFLite MiDaS。
     */
    private fun generateDepthMap(src: Bitmap): Bitmap {
        val size = 128
        val scaled = Bitmap.createScaledBitmap(src, size, size, true)
        val depth = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val px = IntArray(size * size)
        scaled.getPixels(px, 0, size, 0, 0, size, size)
        val out = IntArray(size * size)
        val cx = (size - 1) * 0.5f
        val cy = (size - 1) * 0.5f
        val maxDist = Math.sqrt((cx * cx + cy * cy).toDouble()).toFloat()
        val sigma2 = 4.0f // 高斯衰减系数（越小中心越突出）
        for (y in 0 until size) {
            val dy = y - cy
            for (x in 0 until size) {
                val p = px[y * size + x]
                val r = ((p shr 16) and 0xFF) / 255f
                val g = ((p shr 8) and 0xFF) / 255f
                val b = (p and 0xFF) / 255f
                val lum = 0.299f * r + 0.587f * g + 0.114f * b
                val dx = x - cx
                val dist = Math.sqrt((dx * dx + dy * dy).toDouble()).toFloat() / maxDist
                val centerWeight = Math.exp(-(dist * dist * sigma2).toDouble()).toFloat()
                val d = (0.4f * lum + 0.4f * centerWeight + 0.2f * lum * centerWeight).coerceIn(0f, 1f)
                val di = (d * 255).toInt()
                out[y * size + x] = (0xFF shl 24) or (di shl 16) or (di shl 8) or di
            }
        }
        depth.setPixels(out, 0, size, 0, 0, size, size)
        return depth
    }

    /** 触摸驱动视差偏移（归一化 -0.1..0.1，PlayerActivity onTouch 时调用） */
    fun setTouchOffset(x: Float, y: Float) {
        queueEvent {
            renderer.touchOffsetX = x
            renderer.touchOffsetY = y
        }
    }

    override fun setCoverBitmapClear(bmp: Bitmap?) {
        queueEvent { renderer.disc.uploadCover(bmp) }
    }

    override fun setDiscScale(scale: Float) {
        queueEvent { renderer.discScale = scale }
    }

    override fun applyPreset(preset: VisualPreset) {
        val scene = preset.sceneId
        // ponytail: 曲风预设注入三色 + 节拍系数；primaryColor=0 时保留封面色驱动（旧预设兼容）
        val p = if (preset.primaryColor != 0) intToRgb(preset.primaryColor) else null
        val s = if (preset.secondaryColor != 0) intToRgb(preset.secondaryColor) else null
        val bi = preset.beatIntensity
        queueEvent {
            renderer.targetScene(sceneId = scene)
            if (p != null) renderer.primary = p
            if (s != null) renderer.secondary = s
            renderer.beatIntensity = bi
        }
    }

    /** 外部（场景 ChipGroup）切换场景 */
    fun setScene(sceneId: String) {
        queueEvent { renderer.targetScene(sceneId) }
    }

    private fun intToRgb(color: Int): FloatArray =
        floatArrayOf(((color shr 16) and 0xFF) / 255f, ((color shr 8) and 0xFF) / 255f, (color and 0xFF) / 255f)

    inner class CosmicRenderer(private val ctx: Context) : Renderer {

        // ---- 状态（GL 线程单线程访问，无需同步）----
        var playing = 0f
        var beat = 0f
        var progress = 0f
        var primary = floatArrayOf(0.4f, 0.5f, 0.9f)
        var secondary = floatArrayOf(0.6f, 0.3f, 0.7f)
        var discScale = 0.21f
        var beatIntensity = 1f    // 预设节拍系数（applyPreset 注入；setBeatLevel 乘以此值）
        private var time = 0f
        private var coverRotation = 0f
        private var lastNanos = 0L

        private var currentScene = "horizon"
        private val compileQueue = linkedSetOf<String>()
        private val uniformLocs = HashMap<Int, UniformLocs>()

        // ---- GL 资源 ----
        internal val disc = CoverDiscRenderer()
        private var blitProgram = 0
        private var blitUTex = 0
        private var blitAPos = 0
        private var fbo = 0
        private var fboTex = 0
        private var surfaceW = 0
        private var surfaceH = 0
        private var useFbo = false

        // ---- 封面视差资源 ----
        internal var parallaxCoverTex = 0
        internal var parallaxDepthTex = 0
        internal var hasParallaxCover = false
        @Volatile internal var touchOffsetX = 0f
        @Volatile internal var touchOffsetY = 0f

        // ---- 探针（D8）----
        private var probeCount = 0
        private val frameTimes = FloatArray(60)
        private var probed = false

        fun targetScene(sceneId: String) {
            if (sceneId !in ShaderLibrary.SCENE_IDS) return
            currentScene = sceneId
            if (!ShaderLibrary.isReady(sceneId)) compileQueue.add(sceneId)
        }

        override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
            ShaderLibrary.clearCache()
            // 同步编译 horizon（地平线星球场景，首帧即时可见）
            if (ShaderLibrary.compileScene("horizon") == 0) {
                Logger.e(TAG, "horizon compile failed → fallback")
                fallbackListener?.onFallback()
                return
            }
            // 其余场景已隐藏，不再交错预编译（YAGNI）
            compileQueue.clear()
            // blit program（FBO 上采样）
            val bvs = ShaderLibrary.compileShader(GLES20.GL_VERTEX_SHADER, ShaderLibrary.SHARED_VERTEX_SHADER)
            val bfs = ShaderLibrary.compileShader(GLES20.GL_FRAGMENT_SHADER, BLIT_FRAG)
            blitProgram = if (bvs != 0 && bfs != 0) ShaderLibrary.linkProgram(bvs, bfs) else 0
            GLES20.glDeleteShader(bvs); GLES20.glDeleteShader(bfs)
            if (blitProgram != 0) {
                blitAPos = GLES20.glGetAttribLocation(blitProgram, "aPos")
                blitUTex = GLES20.glGetUniformLocation(blitProgram, "uTex")
            }
            disc.onSurfaceCreated()
            // ponytail: 视差场景纹理（封面 + 深度图）
            val texs = IntArray(2)
            GLES20.glGenTextures(2, texs, 0)
            parallaxCoverTex = texs[0]
            parallaxDepthTex = texs[1]
            for (t in texs) {
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, t)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            }
            useFbo = false
            probed = false
            probeCount = 0
            lastNanos = 0L
            GLES20.glClearColor(0.008f, 0.010f, 0.020f, 1f)
            Logger.d(TAG, "onSurfaceCreated done")
        }

        override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
            surfaceW = width
            surfaceH = height
            GLES20.glViewport(0, 0, width, height)
            if (fbo != 0) disposeFbo()
        }

        override fun onDrawFrame(gl: GL10?) {
            val now = System.nanoTime()
            val dt = if (lastNanos == 0L) 0.016f else (now - lastNanos) / 1e9f
            lastNanos = now
            if (playing > 0.5f) {
                time += dt
                coverRotation = (coverRotation + dt * ROT_SPEED) % 6.2831853f
            }
            // 探针：前 60 帧测 median 帧时间（D8）
            if (!probed) {
                frameTimes[probeCount] = dt * 1000f
                probeCount++
                if (probeCount >= 60) {
                    analyzeProbe()
                    probed = true
                }
            }
            // 交错预编译（每帧一个）
            compileQueue.firstOrNull()?.let { next ->
                compileQueue.remove(next)
                ShaderLibrary.compileScene(next)
            }
            // 确保当前场景就绪（solar 已同步编译；未就绪返回 0 由 renderCosmic 兜底）
            val program = ShaderLibrary.getProgram(currentScene)
            // 渲染宇宙场景
            if (useFbo && fbo != 0) {
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo)
                GLES20.glViewport(0, 0, surfaceW / 2, surfaceH / 2)
                renderCosmic(program, surfaceW / 2, surfaceH / 2)
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
                GLES20.glViewport(0, 0, surfaceW, surfaceH)
                blitFbo()
            } else {
                GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
                GLES20.glViewport(0, 0, surfaceW, surfaceH)
                GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
                renderCosmic(program, surfaceW, surfaceH)
            }
            // V23: 双星球（大星球 + Saturn 环 + 小星球公转 + 进度环）
            // ponytail: 黑胶 VinylDiscView 接管封面时关闭 GL 封面盘，避免双星球冲突
            if (coverDiscVisible) {
                disc.draw(surfaceW, surfaceH, discScale, coverRotation, progress, primary, secondary, playing > 0.5f)
            }
        }

        private fun renderCosmic(program: Int, w: Int, h: Int) {
            if (program == 0) return
            val locs = uniformLocs.getOrPut(program) {
                if (currentScene == "coverparallax") ParallaxUniformLocs(program) else UniformLocs(program)
            }
            GLES20.glUseProgram(program)
            GLES20.glUniform2f(locs.uResolution, w.toFloat(), h.toFloat())
            GLES20.glUniform1f(locs.uTime, time)
            GLES20.glUniform3fv(locs.uPrimary, 1, primary, 0)
            GLES20.glUniform3fv(locs.uSecondary, 1, secondary, 0)
            GLES20.glUniform3f(locs.uHighlight, HIGHLIGHT_R, HIGHLIGHT_G, HIGHLIGHT_B)
            GLES20.glUniform1f(locs.uBeat, beat)
            GLES20.glUniform1f(locs.uPlaying, playing)
            // ponytail: coverparallax 场景额外绑定封面+深度图纹理、触摸偏移
            if (currentScene == "coverparallax" && locs is ParallaxUniformLocs) {
                GLES20.glUniform1i(locs.uCoverTex, 0)
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, parallaxCoverTex)
                GLES20.glUniform1i(locs.uDepthTex, 1)
                GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, parallaxDepthTex)
                GLES20.glUniform1f(locs.uHasCover, if (hasParallaxCover) 1f else 0f)
                GLES20.glUniform2f(locs.uTouchOffset, touchOffsetX, touchOffsetY)
            }
            GLES20.glVertexAttribPointer(locs.aPos, 2, GLES20.GL_FLOAT, false, 0, QUAD)
            GLES20.glEnableVertexAttribArray(locs.aPos)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GLES20.glDisableVertexAttribArray(locs.aPos)
        }

        /** 上传封面+深度图到视差纹理（GL 线程内调用） */
        internal fun uploadParallaxCover(coverBmp: Bitmap, depthBmp: Bitmap) {
            if (parallaxCoverTex == 0 || parallaxDepthTex == 0) return
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, parallaxCoverTex)
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, coverBmp, 0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, parallaxDepthTex)
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, depthBmp, 0)
            hasParallaxCover = true
            Logger.d(TAG, "Parallax cover uploaded: ${coverBmp.width}x${coverBmp.height}")
        }

        private fun blitFbo() {
            if (blitProgram == 0 || fboTex == 0) return
            GLES20.glUseProgram(blitProgram)
            GLES20.glUniform1i(blitUTex, 0)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, fboTex)
            GLES20.glVertexAttribPointer(blitAPos, 2, GLES20.GL_FLOAT, false, 0, QUAD)
            GLES20.glEnableVertexAttribArray(blitAPos)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GLES20.glDisableVertexAttribArray(blitAPos)
        }

        private fun buildFbo(w: Int, h: Int) {
            disposeFbo()
            val fb = IntArray(1); GLES20.glGenFramebuffers(1, fb, 0); fbo = fb[0]
            val tx = IntArray(1); GLES20.glGenTextures(1, tx, 0); fboTex = tx[0]
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, fboTex)
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, w, h, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo)
            GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, fboTex, 0)
            val status = GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            if (status != GLES20.GL_FRAMEBUFFER_COMPLETE) {
                Logger.e(TAG, "FBO incomplete 0x${status.toString(16)} → fallback")
                disposeFbo()
                fallbackListener?.onFallback()
            }
        }

        private fun disposeFbo() {
            if (fbo != 0) { GLES20.glDeleteFramebuffers(1, intArrayOf(fbo), 0); fbo = 0 }
            if (fboTex != 0) { GLES20.glDeleteTextures(1, intArrayOf(fboTex), 0); fboTex = 0 }
        }

        private fun analyzeProbe() {
            val sorted = frameTimes.sortedArray()
            val median = sorted[30]
            Logger.d(TAG, "probe median=${median.toInt()}ms")
            when {
                median > 50f -> {
                    BackgroundQualityManager.cacheTier(ctx, QualityTier.FALLBACK_CANVAS)
                    fallbackListener?.onFallback()
                }
                median > 33f -> {
                    useFbo = true
                    buildFbo(surfaceW / 2, surfaceH / 2)
                    BackgroundQualityManager.cacheTier(ctx, QualityTier.HALF_RES)
                }
                else -> BackgroundQualityManager.cacheTier(ctx, QualityTier.HIGH)
            }
        }

        /** 单场景 program 的 uniform location 缓存 */
        private open inner class UniformLocs(program: Int) {
            val aPos = GLES20.glGetAttribLocation(program, "aPos")
            val uResolution = GLES20.glGetUniformLocation(program, "uResolution")
            val uTime = GLES20.glGetUniformLocation(program, "uTime")
            val uPrimary = GLES20.glGetUniformLocation(program, "uPrimary")
            val uSecondary = GLES20.glGetUniformLocation(program, "uSecondary")
            val uHighlight = GLES20.glGetUniformLocation(program, "uHighlight")
            val uBeat = GLES20.glGetUniformLocation(program, "uBeat")
            val uPlaying = GLES20.glGetUniformLocation(program, "uPlaying")
        }

        /** coverparallax 场景扩展 uniform（封面纹理 + 深度图 + 触摸偏移） */
        private inner class ParallaxUniformLocs(program: Int) : UniformLocs(program) {
            val uCoverTex = GLES20.glGetUniformLocation(program, "uCoverTex")
            val uDepthTex = GLES20.glGetUniformLocation(program, "uDepthTex")
            val uHasCover = GLES20.glGetUniformLocation(program, "uHasCover")
            val uTouchOffset = GLES20.glGetUniformLocation(program, "uTouchOffset")
        }
    }
}
