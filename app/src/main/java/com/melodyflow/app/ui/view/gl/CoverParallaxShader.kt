package com.melodyflow.app.ui.view.gl

/**
 * ponytail: 封面景深视差场景 GLSL（GLES2 ES 1.00）— 参照 Wallpaper Engine 的"图片壁纸+景深视差"模式。
 *
 * 输入纹理：
 *  - uCoverTex  原始封面图
 *  - uDepthTex  伪深度图（CPU 算法生成，128x128 灰度，R 通道 = 深度 0=远 1=近）
 *
 * 视差原理：相机虚拟摆动时，近处像素位移大、远处像素位移小。对每个像素：
 *   d = texture(uDepthTex, uv).r
 *   offset = (d - 0.5) * amount * viewOffset  // 中心化深度，近处正向偏移、远处反向
 *   color = texture(uCoverTex, uv + offset)
 *
 * 自动摆动：viewOffset = sin(time * 0.4) * 0.04（横向 ±0.04 UV）
 * 触摸增强：viewOffset 叠加外部传入的 uTouchX/uTouchY（拖动方向反向，模拟看进画框）
 *
 * 边缘处理：偏移后 uv 越界用 clamp_to_edge 采样，并叠加暗角掩盖边缘拉伸。
 *
 * 天花板：伪深度图非真实几何深度，对纯抽象封面图效果较弱；升级路径：TFLite MiDaS 真深度（+20MB）。
 * 升级路径2：加粒子层（雨/光斑/星尘）叠加在视差背景上，增强氛围。
 */
object CoverParallaxShader {
    const val FRAGMENT_SHADER = """
precision highp float;
varying vec2 vUv;
uniform vec2 uResolution;
uniform float uTime;
uniform vec3 uPrimary;
uniform vec3 uSecondary;
uniform vec3 uHighlight;
uniform float uBeat;
uniform float uPlaying;
uniform sampler2D uCoverTex;
uniform sampler2D uDepthTex;
uniform float uHasCover;
uniform vec2 uTouchOffset;  // 触摸驱动的视差偏移（归一化 -0.1..0.1）

// 简易 hash 用于背景兜底（无封面时）
float hash21(vec2 p){ p = fract(p*vec2(123.34,456.21)); p += dot(p,p+45.32); return fract(p.x*p.y); }

void main(){
  // 无封面 fallback：深色调渐变 + 封面色染色
  if(uHasCover < 0.5){
    vec2 p = vUv;
    float v = hash21(floor(p*200.0));
    vec3 base = mix(uSecondary*0.15, uPrimary*0.25, vUv.y);
    base += (v-0.5)*0.02;
    gl_FragColor = vec4(base, 1.0);
    return;
  }

  // 自动横向摆动（播放时活跃，暂停时静止收敛到 0）
  float autoSwingX = sin(uTime * 0.4) * 0.035 * uPlaying;
  float autoSwingY = cos(uTime * 0.33) * 0.020 * uPlaying;
  // beat 微脉冲：节拍时近物前推一点点（~1% 位移）
  float beatPulse = uBeat * 0.008;

  vec2 viewOffset = vec2(autoSwingX, autoSwingY) + uTouchOffset + vec2(beatPulse, 0.0);

  // 单 pass 视差：每像素按自身深度偏移采样
  float d = texture2D(uDepthTex, vUv).r;  // 0=远 1=近
  // 中心化深度：近处（d>0.5）正向偏移跟随相机，远处反向（视差反向）
  float depthCentered = d - 0.5;
  vec2 offset = depthCentered * 0.12 * viewOffset;

  vec2 sampleUv = vUv + offset;

  // 边缘羽化：偏移后越界的像素向中心拉，避免黑边
  vec2 edge = smoothstep(vec2(0.0), vec2(0.08), sampleUv) * (vec2(1.0) - smoothstep(vec2(0.92), vec2(1.0), sampleUv));
  sampleUv = mix(vec2(0.5), sampleUv, edge.x * edge.y);

  vec4 col = texture2D(uCoverTex, sampleUv);

  // 暗角（掩盖边缘拉伸 + 聚焦中心）
  vec2 vig = vUv * (1.0 - vUv);
  float vignette = vig.x * vig.y * 15.0;
  vignette = pow(clamp(vignette, 0.0, 1.0), 0.4);
  col.rgb *= mix(0.55, 1.0, vignette);

  // 节拍呼吸：亮度微脉冲（近处更明显）
  col.rgb += uBeat * 0.05 * d;

  // 远处轻微雾化（增加纵深层次）
  float farMist = (1.0 - d) * 0.15;
  col.rgb = mix(col.rgb, uSecondary * 0.4 + vec3(0.05), farMist);

  gl_FragColor = vec4(clamp(col.rgb, 0.0, 1.0), 1.0);
}
"""
}
