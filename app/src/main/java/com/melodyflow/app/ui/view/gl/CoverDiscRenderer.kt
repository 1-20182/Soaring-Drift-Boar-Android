package com.melodyflow.app.ui.view.gl

import android.graphics.Bitmap
import android.opengl.GLES20
import android.opengl.GLUtils
import com.melodyflow.app.util.Logger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/**
 * ponytail: 小星球封面 GL 渲染器 — 仅绘制小星球（清晰封面 + 进度环 + 公转轨道虚线）。
 *
 * 由 CosmicBackgroundView 在宇宙场景（SolarShader 大星球背景）之后调用，叠加于默认 framebuffer。
 * 大星球背景已由 SolarShader 提供，故本渲染器只负责前景"卫星"小星球：
 * - 小星球: radius=H*0.10, 椭圆轨道公转(中心对齐 SolarShader PC), 清晰封面 + 进度环外圈
 * - 公转: 播放时 orbitSpeed=0.314 rad/s + beat 加成, 暂停时静止
 *
 * 位置约定（与 SolarShader 对齐，均以画面高度 H 归一化）：
 *   轨道中心 = (W*0.5, H*(0.5+PC.y)) = (W*0.5, H*0.20)；orbitRx=H*0.22, orbitRy=H*0.11。
 * 天花板：单纹理（清晰封面）；升级路径：上传 blur+clear 两张纹理用于大/小星球分工（已由 SolarShader 取代大星球封面）。
 */
class CoverDiscRenderer {
    private companion object {
        const val TAG = "CoverDiscRenderer"

        val QUAD: FloatBuffer = ByteBuffer.allocateDirect(8 * 4).order(ByteOrder.nativeOrder())
            .asFloatBuffer().apply {
                put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
                position(0)
            }

        // 小星球 shader — 全屏 quad，shader 内计算轨道虚线 + 小星球封面 + 进度环
        const val VERT = """
attribute vec2 aPos;
varying vec2 vUv;
void main(){
  vUv = aPos * 0.5 + 0.5;
  gl_Position = vec4(aPos, 0.0, 1.0);
}
"""
        const val FRAG = """
precision highp float;
varying vec2 vUv;
uniform vec2 uScreenSize;    // px
uniform float uSmallPlanetR; // px, 小星球半径
uniform vec2 uSmallPlanetPos;// px, 小星球中心
uniform float uOrbitRx;      // px, 椭圆轨道半长轴
uniform float uOrbitRy;      // px, 椭圆轨道半短轴（Y 压缩）
uniform vec2 uOrbitCenter;   // px, 轨道中心（=大星球中心，对齐 SolarShader PC）
uniform float uProgress;     // 0..1, 播放进度
uniform vec3 uPrimary;       // 归一化主色
uniform vec3 uSecondary;     // 归一化副色
uniform sampler2D uCoverTex; // 清晰封面纹理
uniform float uHasCover;

void main(){
  vec2 p = vUv * uScreenSize;
  vec4 outCol = vec4(0.0);

  // ---- 小星球轨道虚线 ----
  vec2 op = p - uOrbitCenter;
  vec2 opScaled = vec2(op.x, op.y * (uOrbitRx / max(uOrbitRy, 1.0)));
  float orbitDist = length(opScaled);
  float orbitBand = smoothstep(uOrbitRx + 2.0, uOrbitRx - 0.5, orbitDist) * smoothstep(uOrbitRx - 2.5, uOrbitRx - 0.5, orbitDist);
  if(orbitBand > 0.001){
    outCol = vec4(uPrimary * 0.4, max(outCol.a, orbitBand * 0.10));
  }

  // ---- 小星球（清晰封面 + 进度环）----
  float smallD = length(p - uSmallPlanetPos);
  float ringOutR = uSmallPlanetR + 4.0;
  float ringBand2 = smoothstep(uSmallPlanetR + 2.0, uSmallPlanetR + 4.0, smallD) * smoothstep(ringOutR + 2.0, ringOutR - 0.5, smallD);
  // 进度环
  if(ringBand2 > 0.001 && uProgress > 0.001){
    vec2 sp = p - uSmallPlanetPos;
    float a = atan(sp.x, sp.y);
    float na = fract((a + 6.2831853) / 6.2831853);
    float arc = smoothstep(uProgress + 0.004, uProgress - 0.004, na);
    vec3 ringCol = mix(uPrimary * 0.15, uPrimary, arc);
    vec3 base = uPrimary * 0.08;
    outCol = vec4(mix(outCol.rgb, mix(base, ringCol, arc), ringBand2), max(outCol.a, ringBand2));
  }

  // 小星球封面
  if(smallD < uSmallPlanetR + 1.0 && uHasCover > 0.5){
    vec2 uv = (p - uSmallPlanetPos) / (uSmallPlanetR * 2.0) + 0.5;
    vec4 cover2 = texture2D(uCoverTex, uv);
    float edge2 = smoothstep(uSmallPlanetR + 1.0, uSmallPlanetR - 0.5, smallD);
    outCol = vec4(mix(outCol.rgb, cover2.rgb, edge2 * 0.95), max(outCol.a, edge2 * 0.95));
    // 边缘光环
    float smallEdge = smoothstep(uSmallPlanetR, uSmallPlanetR - 1.0, smallD) * smoothstep(uSmallPlanetR - 2.0, uSmallPlanetR, smallD);
    outCol.rgb += vec3(1.0) * smallEdge * 0.4;
  }

  // 小星球阴影投影
  vec2 shadowOff = vec2(3.0, 3.0);
  float shadowD2 = length(p - uSmallPlanetPos - shadowOff);
  if(shadowD2 < uSmallPlanetR && smallD > uSmallPlanetR + 1.0){
    float shadow2 = smoothstep(uSmallPlanetR, uSmallPlanetR * 0.5, shadowD2) * 0.2;
    outCol.rgb *= (1.0 - shadow2);
  }

  if(outCol.a < 0.003) discard;
  gl_FragColor = outCol;
}
"""
    }

    private var program = 0
    private var coverTex = 0
    private var hasCover = false
    private var aPos = 0
    private var uScreenSize = 0
    private var uSmallPlanetR = 0
    private var uSmallPlanetPos = 0
    private var uOrbitRx = 0
    private var uOrbitRy = 0
    private var uOrbitCenter = 0
    private var uProgress = 0
    private var uPrimary = 0
    private var uSecondary = 0
    private var uCoverTex = 0
    private var uHasCover = 0

    fun onSurfaceCreated() {
        val vs = ShaderLibrary.compileShader(GLES20.GL_VERTEX_SHADER, VERT)
        val fs = ShaderLibrary.compileShader(GLES20.GL_FRAGMENT_SHADER, FRAG)
        program = if (vs != 0 && fs != 0) ShaderLibrary.linkProgram(vs, fs) else 0
        GLES20.glDeleteShader(vs)
        GLES20.glDeleteShader(fs)
        if (program == 0) {
            Logger.e(TAG, "disc program build failed")
            return
        }
        aPos = GLES20.glGetAttribLocation(program, "aPos")
        uScreenSize = GLES20.glGetUniformLocation(program, "uScreenSize")
        uSmallPlanetR = GLES20.glGetUniformLocation(program, "uSmallPlanetR")
        uSmallPlanetPos = GLES20.glGetUniformLocation(program, "uSmallPlanetPos")
        uOrbitRx = GLES20.glGetUniformLocation(program, "uOrbitRx")
        uOrbitRy = GLES20.glGetUniformLocation(program, "uOrbitRy")
        uOrbitCenter = GLES20.glGetUniformLocation(program, "uOrbitCenter")
        uProgress = GLES20.glGetUniformLocation(program, "uProgress")
        uPrimary = GLES20.glGetUniformLocation(program, "uPrimary")
        uSecondary = GLES20.glGetUniformLocation(program, "uSecondary")
        uCoverTex = GLES20.glGetUniformLocation(program, "uCoverTex")
        uHasCover = GLES20.glGetUniformLocation(program, "uHasCover")
        val tex = IntArray(1)
        GLES20.glGenTextures(1, tex, 0)
        coverTex = tex[0]
    }

    fun uploadCover(bmp: Bitmap?) {
        if (program == 0) return
        if (bmp == null) {
            hasCover = false
            return
        }
        if (coverTex == 0) return
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, coverTex)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        hasCover = true
    }

    /**
     * 绘制小星球（清晰封面 + 进度环 + 轨道虚线），叠加于当前 framebuffer（SolarShader 大星球背景之上）。
     * @param width/height  视口像素
     * @param discScale     兼容参数（PlayerBackground 接口），不影响小星球大小
     * @param rotation      小星球公转角度弧度
     * @param progress      0..1 播放进度
     * @param primary/secondary  封面色（归一化 0..1）
     * @param isPlaying     是否播放（保留接口，公转速度由 rotation 累积控制）
     */
    @Suppress("LongParameterList", "UNUSED_PARAMETER")
    fun draw(width: Int, height: Int, discScale: Float, rotation: Float,
             progress: Float, primary: FloatArray, secondary: FloatArray,
             isPlaying: Boolean = false) {
        if (program == 0) return

        // 位置对齐 SolarShader：以画面高度 H 归一化
        val h = height.toFloat()
        val orbitCx = width * 0.5f                // 轨道中心 X = SolarShader PC.x = 0
        val orbitCy = h * 0.20f                   // 轨道中心 Y = H*(0.5+PC.y) = H*0.20（PC.y=-0.30）
        val smallPlanetR = h * 0.10f
        val orbitRx = h * 0.22f
        val orbitRy = h * 0.11f                   // Y 压缩模拟透视
        val smallPlanetCx = orbitCx + kotlin.math.cos(rotation.toDouble()) * orbitRx
        val smallPlanetCy = orbitCy + kotlin.math.sin(rotation.toDouble()) * orbitRy

        GLES20.glUseProgram(program)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)

        GLES20.glUniform2f(uScreenSize, width.toFloat(), height.toFloat())
        GLES20.glUniform1f(uSmallPlanetR, smallPlanetR)
        GLES20.glUniform2f(uSmallPlanetPos, smallPlanetCx.toFloat(), smallPlanetCy.toFloat())
        GLES20.glUniform1f(uOrbitRx, orbitRx)
        GLES20.glUniform1f(uOrbitRy, orbitRy)
        GLES20.glUniform2f(uOrbitCenter, orbitCx, orbitCy)
        GLES20.glUniform1f(uProgress, progress)
        GLES20.glUniform3fv(uPrimary, 1, primary, 0)
        GLES20.glUniform3fv(uSecondary, 1, secondary, 0)
        GLES20.glUniform1i(uCoverTex, 0)
        GLES20.glUniform1f(uHasCover, if (hasCover) 1f else 0f)

        if (hasCover) {
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, coverTex)
        }

        GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 0, QUAD)
        GLES20.glEnableVertexAttribArray(aPos)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(aPos)
        GLES20.glDisable(GLES20.GL_BLEND)
    }
}
