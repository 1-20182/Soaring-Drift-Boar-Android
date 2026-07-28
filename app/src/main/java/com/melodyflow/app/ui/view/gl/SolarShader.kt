package com.melodyflow.app.ui.view.gl

/**
 * ponytail: 太阳系场景 GLSL（GLES2 ES 1.00）— 宏大背景星球。
 *
 * 设计：单个巨型气态行星从画面下方升起，占据画面主体，顶部弧线悬于上部，
 * 营造巨行星压迫感与宇宙纵深。CoverDiscRenderer 的小星球（封面）在其前方公转，
 * 构成"行星 + 卫星"构图。中心/半径以画面高度归一化，与 CoverDiscRenderer 轨道中心对齐。
 *
 * 层次：远景星云薄雾 → 密集星场 → 倾斜光环（fbm 间隙 + 粒子闪烁）→ 行星球体
 *      （多层气态条纹 + fbm 扰动 + 漫反射光照 + 星环投影）→ 大气辉光 → 暗角。
 * 天花板：单光源固定、条纹/光照参数硬编码；升级路径：多光源 + 软阴影 + 大气散射近似。
 */
object SolarShader {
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
float fbm(vec2 p){ float v=0.0,a=0.5; for(int i=0;i<5;i++){ v+=a*noise(p); p*=2.0; a*=0.5; } return v; }

// 大星球中心（与 CoverDiscRenderer 小星球轨道中心对齐：画面中心偏下，以高度归一化）
const vec2 PC = vec2(0.0, -0.30);
const float PR = 0.62;            // 大星球半径（占画面主体，左右/下部超出画面被裁，宏伟）
const float RING_INNER = 0.68;
const float RING_OUTER = 0.88;

void main(){
  vec2 p = (gl_FragCoord.xy - 0.5 * uResolution) / uResolution.y;
  float t = uTime;
  vec3 col = vec3(0.0);

  // ---- 远景星云薄雾（大尺度 fbm，增宏伟深邃）----
  float neb = fbm(p * 1.5 + vec2(t * 0.01, -t * 0.008));
  float neb2 = fbm(p * 3.0 - vec2(t * 0.012, t * 0.006));
  col += mix(uSecondary * 0.16, uPrimary * 0.20, neb2) * smoothstep(0.40, 0.95, neb) * 0.55;
  col += vec3(0.006, 0.008, 0.016);

  // ---- 远景星场（多层级闪烁，径向衰减）----
  vec2 bgc = floor(p * 110.0);
  vec2 bgf = fract(p * 110.0);
  float sbg = hash21(bgc);
  if(sbg > 0.992){
    vec2 sp = vec2(hash21(bgc + 1.7), hash21(bgc + 3.3));
    float sd = length(bgf - sp);
    float star = smoothstep(0.10, 0.0, sd) + smoothstep(0.38, 0.0, sd) * 0.18;
    col += vec3(0.72, 0.80, 0.88) * star * (0.5 + 0.5 * sin(t * 3.2 + sbg * 50.0));
  }

  vec2 dp = p - PC;
  float dl = length(dp);

  // ---- 光环（倾斜椭圆: y 压缩 + fbm 间隙 + 粒子闪烁）: 先画后半（被行星遮挡侧）----
  vec2 rp = dp; rp.y *= 3.6;
  float rd = length(rp);
  float ang = atan(rp.y, rp.x);
  float ringRot = t * 0.05;
  float gaps = fbm(vec2(ang * 5.0 + ringRot, rd * 11.0) + t * 0.07);
  float shimmer = hash21(floor(vec2(ang * 60.0 + ringRot, rd * 80.0)) + floor(t * 10.0));
  float ringMask = smoothstep(RING_INNER, RING_INNER + 0.006, rd)
                 * smoothstep(RING_OUTER, RING_OUTER - 0.006, rd)
                 * smoothstep(0.28, 0.5, gaps)
                 * (0.6 + 0.4 * shimmer);
  col += mix(uPrimary, uHighlight, gaps) * ringMask * 0.50 * step(0.0, dp.y);

  // ---- 大星球球体 ----
  if(dl < PR){
    vec2 np = dp / PR;
    float nz = sqrt(max(0.0, 1.0 - dot(np, np)));
    vec3 nrm = vec3(np, nz);
    // 表面: 多层气态条纹(纬度) + fbm 扰动, 缓慢自转
    float lat = asin(clamp(nrm.y, -1.0, 1.0));
    float rot = t * 0.05;
    float turb = fbm(vec2(lat * 5.0 + rot, 1.7));
    float stripes = sin(lat * 11.0 + turb * 4.2) * 0.5 + 0.5;
    float stripes2 = sin(lat * 23.0 - turb * 2.0) * 0.5 + 0.5;
    vec3 surf = mix(uSecondary, uPrimary, stripes);
    surf = mix(surf, uHighlight * 0.7, stripes2 * 0.22);
    // 光照
    vec3 ld = normalize(vec3(0.6, 0.35, 0.7));
    float diff = max(dot(nrm, ld), 0.0);
    vec3 planetCol = surf * (0.12 + diff * 0.95);
    planetCol += uHighlight * pow(diff, 8.0) * 0.35;
    // 星环在行星表面的投影阴影(赤道暗带)
    float ringShadow = smoothstep(0.05, 0.0, abs(np.y)) * 0.30;
    planetCol *= (1.0 - ringShadow);
    col = planetCol;
    // 内侧大气边缘
    float rim = pow(1.0 - nz, 3.0);
    col += uSecondary * rim * 0.70;
  } else {
    // 外侧大气辉光（延伸远，增强宏伟）
    float atmo = exp(-(dl - PR) * 7.0) * step(PR, dl);
    col += uSecondary * atmo * (1.4 + uBeat * 0.5);
    // 前半环（遮挡行星一侧）
    col += mix(uPrimary, uHighlight, gaps) * ringMask * 0.70 * step(dp.y, 0.0);
  }

  // 节拍: 行星整体微微脉动辉光(外侧)
  col += uHighlight * exp(-(dl - PR) * 3.5) * uBeat * 0.14 * step(PR, dl);

  // 暗角: 聚焦星球, 深邃感
  col *= smoothstep(1.7, 0.35, length(p));
  gl_FragColor = vec4(col, 1.0);
}
"""
}
