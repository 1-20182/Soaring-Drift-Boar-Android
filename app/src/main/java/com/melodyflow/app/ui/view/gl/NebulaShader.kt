package com.melodyflow.app.ui.view.gl

/**
 * ponytail: 星云场景 GLSL（从原型移植，GLES2 ES 1.00）。
 * fbm 体积噪声 + 域形变(domain warping) → Hubble 式有机云团；封面三色随密度过渡；节拍脉冲核心。
 * 天花板：fbm 4 octaves（低端预算上限）；升级路径：高端 tier 提到 6 octaves。
 */
object NebulaShader {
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
  float a = hash21(i);
  float b = hash21(i + vec2(1.0,0.0));
  float c = hash21(i + vec2(0.0,1.0));
  float d = hash21(i + vec2(1.0,1.0));
  return mix(mix(a,b,f.x), mix(c,d,f.x), f.y);
}
// fbm, 4 octaves (低端预算上限)
float fbm(vec2 p){
  float v = 0.0; float a = 0.5;
  for(int i = 0; i < 4; i++){
    v += a * noise(p);
    p *= 2.0; a *= 0.5;
  }
  return v;
}

void main(){
  vec2 p = (gl_FragCoord.xy - 0.5 * uResolution) / uResolution.y;
  float t = uTime * 0.04;
  // 域形变(domain warping): Hubble 式有机形态
  vec2 q = vec2(fbm(p * 1.6 + t), fbm(p * 1.6 + vec2(5.2,1.3) + t));
  // 梵高笔触: 增强 warp 振幅 + 旋涡时间分量, 云团如笔触流动
  float vgSwirl = sin(length(p) * 2.5 - t * 0.3) * 0.3;
  vec2 r = vec2(fbm(p * 1.6 + q * 3.0 + vec2(1.7,9.2) + t + vgSwirl),
                fbm(p * 1.6 + q * 3.0 + vec2(8.3,2.8) + t + vgSwirl));
  float f = fbm(p * 1.6 + r * 2.0 + t * 0.5);
  // 密度整形
  float dens = smoothstep(0.25, 0.95, f);
  // 暗尘埃带: 脊线
  float dust = smoothstep(0.42, 0.50, f) - smoothstep(0.50, 0.58, f);
  vec3 col = vec3(0.0);
  // 副色→主色 随密度过渡
  col = mix(uSecondary * 0.18, uPrimary * 0.55, dens);
  // 高密度处叠加高光
  col = mix(col, uHighlight, pow(dens, 3.0) * 0.8);
  // 暗尘埃带扣减
  col -= dust * 0.35 * uSecondary;
  // 加法发光核心, 随节拍脉冲
  float core = smoothstep(0.82, 1.0, f);
  col += uHighlight * core * (1.0 + uBeat * 0.7);
  // 节拍整体膨胀
  col += uPrimary * dens * uBeat * 0.25;
  // 远景星点(径向衰减, 非整格点亮)
  vec2 sc = floor(p * 110.0);
  vec2 sf = fract(p * 110.0);
  float s = hash21(sc);
  if(s > 0.991){
    vec2 sp = vec2(hash21(sc + 1.7), hash21(sc + 3.3));
    float sd = length(sf - sp);
    float star = smoothstep(0.12, 0.0, sd) + smoothstep(0.4, 0.0, sd) * 0.2;
    col += vec3(1.0) * star * (0.5 + 0.5 * sin(t * 22.0 + s * 100.0)) * 0.7;
  }
  // 渐晕 + 底色
  col *= smoothstep(1.5, 0.35, length(p));
  col += vec3(0.005, 0.006, 0.013);
  gl_FragColor = vec4(col, 1.0);
}
"""
}
