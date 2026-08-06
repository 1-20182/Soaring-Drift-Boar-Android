package com.melodyflow.app.ui.view.gl

import android.opengl.GLES20
import com.melodyflow.app.util.Logger

/**
 * ponytail: GLSL 编译 / 程序缓存 / 预编译 / selfCheck。
 *
 * 所有 GL 调用必须在 GL 线程（GLSurfaceView.Renderer 回调或 queueEvent）内执行。
 * programCache 按 sceneId 缓存 program handle；上下文丢失（onSurfaceCreated）须先 clearCache()，
 * 因旧 handle 在新 context 下无效。
 *
 * 天花板：无异步编译（compileScene 同步阻塞 GL 线程）—— 预编译靠 renderer 逐帧交错（D4）。
 * 升级路径：离屏 EGL context 后台编译，但复杂度高，YAGNI。
 */
object ShaderLibrary {
    private const val TAG = "ShaderLibrary"

    /** 4 场景共用顶点着色器：全屏四边形，aPos∈[-1,1] → vUv∈[0,1] */
    const val SHARED_VERTEX_SHADER = """
attribute vec2 aPos;
varying vec2 vUv;
void main(){
  vUv = aPos * 0.5 + 0.5;
  gl_Position = vec4(aPos, 0.0, 1.0);
}
"""

    /** sceneId → 片元着色器源码（与原型 D12 uniform 约定一致）
     *  5 原始宇宙场景 + 12 曲风场景（F1-F9），共 17 场景 */
    val SCENE_FRAGMENT_SHADERS: Map<String, String> = mapOf(
        // 原始宇宙场景
        "horizon" to HorizonShader.FRAGMENT_SHADER,
        "starfield" to StarfieldShader.FRAGMENT_SHADER,
        "nebula" to NebulaShader.FRAGMENT_SHADER,
        "galaxy" to GalaxyShader.FRAGMENT_SHADER,
        "solar" to SolarShader.FRAGMENT_SHADER,
        // F1-F9 曲风场景
        "synthgrid" to SynthGridShader.FRAGMENT_SHADER,
        "aurapulse" to AuraPulseShader.FRAGMENT_SHADER,
        "lightfog" to LightFogShader.FRAGMENT_SHADER,
        "epicvista" to EpicVistaShader.FRAGMENT_SHADER,
        "rain" to RainWindowShader.FRAGMENT_SHADER,
        "soundwave" to SoundWaveShader.FRAGMENT_SHADER,
        "jazzmood" to JazzMoodShader.FRAGMENT_SHADER,
        "prismbeam" to PrismBeamShader.FRAGMENT_SHADER,
        "forestwarm" to ForestWarmShader.FRAGMENT_SHADER,
        "mistyhighland" to MistyHighlandShader.FRAGMENT_SHADER,
        "inkwash" to InkWashShader.FRAGMENT_SHADER,
        "minimallight" to MinimalLightShader.FRAGMENT_SHADER,
        // 封面景深视差场景（基于当前歌曲封面图做动态视差）
        "coverparallax" to CoverParallaxShader.FRAGMENT_SHADER
    )

    val SCENE_IDS: List<String> = SCENE_FRAGMENT_SHADERS.keys.toList()

    // sceneId → program handle（0 表示未编译/失败）
    private val programCache = HashMap<String, Int>()

    fun getProgram(sceneId: String): Int = programCache[sceneId] ?: 0

    fun isReady(sceneId: String): Boolean = (programCache[sceneId] ?: 0) != 0

    /**
     * 编译 + 链结一个场景 program。成功入缓存返回 handle，失败返回 0。
     * 已缓存则直接返回（幂等）。
     */
    fun compileScene(sceneId: String): Int {
        programCache[sceneId]?.let { if (it != 0) return it }
        val frag = SCENE_FRAGMENT_SHADERS[sceneId] ?: run {
            Logger.w(TAG, "unknown sceneId: $sceneId")
            return 0
        }
        val vs = compileShader(GLES20.GL_VERTEX_SHADER, SHARED_VERTEX_SHADER)
        if (vs == 0) return 0
        val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, frag)
        if (fs == 0) {
            GLES20.glDeleteShader(vs)
            return 0
        }
        val prog = linkProgram(vs, fs)
        GLES20.glDeleteShader(vs)
        GLES20.glDeleteShader(fs)
        if (prog == 0) return 0
        programCache[sceneId] = prog
        Logger.d(TAG, "compiled scene '$sceneId' → program $prog")
        return prog
    }

    /** 上下文丢失时清缓存（onSurfaceCreated 首行调用） */
    fun clearCache() {
        programCache.clear()
    }

    /** 编译任意 GLSL 源为 shader handle，失败返回 0 */
    fun compileShader(type: Int, source: String): Int {
        val handle = GLES20.glCreateShader(type)
        if (handle == 0) return 0
        GLES20.glShaderSource(handle, source)
        GLES20.glCompileShader(handle)
        val status = IntArray(1)
        GLES20.glGetShaderiv(handle, GLES20.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            Logger.e(TAG, "compile failed: ${GLES20.glGetShaderInfoLog(handle)}")
            GLES20.glDeleteShader(handle)
            return 0
        }
        return handle
    }

    /** 链结 vs+fs 为 program，失败返回 0 */
    fun linkProgram(vs: Int, fs: Int): Int {
        val prog = GLES20.glCreateProgram()
        if (prog == 0) return 0
        GLES20.glAttachShader(prog, vs)
        GLES20.glAttachShader(prog, fs)
        GLES20.glLinkProgram(prog)
        val status = IntArray(1)
        GLES20.glGetProgramiv(prog, GLES20.GL_LINK_STATUS, status, 0)
        if (status[0] == 0) {
            Logger.e(TAG, "link failed: ${GLES20.glGetProgramInfoLog(prog)}")
            GLES20.glDeleteProgram(prog)
            return 0
        }
        return prog
    }

    /**
     * ponytail selfCheck：编译全部 17 场景 + 链结 + 检查 GL 错误。
     * 须在 GL 线程调用。返回 true 表示全部通过（ponytail 铁律：非平凡逻辑留可运行自检）。
     */
    fun selfCheck(): Boolean {
        GLES20.glGetError() // 清残留错误
        var ok = true
        for (id in SCENE_IDS) {
            if (compileScene(id) == 0) {
                ok = false
                Logger.e(TAG, "selfCheck FAIL: scene '$id'")
            }
        }
        val err = GLES20.glGetError()
        if (err != GLES20.GL_NO_ERROR) {
            ok = false
            Logger.e(TAG, "selfCheck FAIL: glGetError=0x${err.toString(16)}")
        }
        Logger.d(TAG, "selfCheck ${if (ok) "PASS" else "FAIL"}")
        return ok
    }
}
