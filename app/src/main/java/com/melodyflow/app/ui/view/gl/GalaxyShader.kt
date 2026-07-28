package com.melodyflow.app.ui.view.gl

/**
 * ponytail: 银河场景 GLSL（从原型移植，GLES2 ES 1.00）。
 * 对数螺旋盘 + fbm 尘埃带 + 中心高斯核球。
 * 修正：核球 bulge 乘数下调（原型过曝白核 → 现柔和暖核），防中心 saturate 到纯白。
 * 天花板：2 条螺旋臂固定；升级路径：按 tier 增至 4 臂 + 更高 fbm octaves。
 */
object GalaxyShader {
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

float hash21(vec2 p){ p = fract(p * vec2(123.34,456.21)); p += dot(p,p+45.32); return fract(p.x*p.y); }
float noise(vec2 p){
  vec2 i = floor(p); vec2 f = fract(p);
  f = f * f * (3.0 - 2.0 * f);
  float a = hash21(i), b = hash21(i + vec2(1.0,0.0));
  float c = hash21(i + vec2(0.0,1.0)), d = hash21(i + vec2(1.0,1.0));
  return mix(mix(a,b,f.x), mix(c,d,f.x), f.y);
}
float fbm(vec2 p){ float v=0.0,a=0.5; for(int i=0;i<4;i++){ v+=a*noise(p); p*=2.0; a*=0.5; } return v; }

void main(){
  vec2 uv = vUv;
  vec2 p = (gl_FragCoord.xy - 0.5 * uResolution) / uResolution.y;
  float r = length(p);
  float theta = atan(p.y, p.x);
  float t = uTime * 0.05;
  // 对数螺旋臂: 2 条臂, 缠绕随半径增长
  float spiral = sin(theta * 2.0 - log(max(r, 0.02)) * 7.5 + t * 3.0);
  float arm = smoothstep(-0.2, 1.0, spiral);
  // 盘状衰减
  float disc = exp(-r * r * 2.2);
  // 尘埃带噪声调制: 梵高笔触流, 臂上尘埃随时间旋转流动
  float n = fbm(vec2(theta * 3.0 + t * 0.5, r * 5.0) + t);
  float dust = arm * disc * (0.55 + 0.9 * n);
  // 中心核球(高斯)
  float bulge = exp(-r * r * 22.0);
  vec3 col = vec3(0.0);
  // 主色臂 + 副色尘埃
  col += uPrimary * dust * 0.6;
  col += uSecondary * dust * 0.4 * n;
  // 核球高光(节拍脉冲) — bulge 乘数下调防过曝
  col += uHighlight * bulge * (0.55 + uBeat * 0.4);
  // 臂上散星(径向衰减, 非整格点亮)
  vec2 gc = floor(p * 90.0);
  vec2 gf = fract(p * 90.0);
  float sh = hash21(gc + floor(theta * 12.0));
  if(sh > 0.984 && disc > 0.08){
    vec2 sp = vec2(hash21(gc + 1.7), hash21(gc + 3.3));
    float sd = length(gf - sp);
    float star = smoothstep(0.12, 0.0, sd) + smoothstep(0.4, 0.0, sd) * 0.2;
    col += uHighlight * star * (0.5 + 0.5 * sin(t * 28.0 + sh * 50.0));
  }
  // 底色 + 渐晕
  col += vec3(0.004, 0.005, 0.011);
  col *= smoothstep(1.7, 0.45, r);
  gl_FragColor = vec4(col, 1.0);
}
"""
}
