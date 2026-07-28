package com.melodyflow.app.ui.view.gl

/**
 * ponytail: 星辰大海场景 GLSL（延时摄影星空版，GLES2 ES 1.00）。
 * 6 层星场：2 层星轨弧线(天极旋转) + 2 层闪烁星(梵高旋涡) + 2 层远景密集星(繁星点点) + 流星。
 * 顶点着色器共用 ShaderLibrary.SHARED_VERTEX_SHADER。
 * 天花板：6 层 × 2x2 邻域 = 24 次迭代 + 流星 3 次；升级路径：按 tier 降层数。
 */
object StarfieldShader {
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

float hash21(vec2 p){
  p = fract(p * vec2(123.34, 456.21));
  p += dot(p, p + 45.32);
  return fract(p.x * p.y);
}

// 单层视差星场: scale=网格密度, speed=漂移速度, density=有星概率
vec3 starLayer(vec2 p, float scale, float speed, float density, float t, float beat){
  vec2 g = p * scale;
  g += vec2(t * speed, t * speed * 0.6);
  vec2 cell = floor(g);
  vec2 f = fract(g);
  vec3 col = vec3(0.0);
  for(int dx = 0; dx < 2; dx++){
    for(int dy = 0; dy < 2; dy++){
      vec2 off = vec2(float(dx), float(dy));
      vec2 c = cell + off;
      float h = hash21(c);
      if(h < density){
        vec2 starPos = vec2(hash21(c + 1.7), hash21(c + 3.3));
        vec2 d = (f - off) - starPos;
        float bright = hash21(c + 5.1);
        float tw = 0.5 + 0.5 * sin(t * (1.4 + bright * 2.2) + h * 6.2831);
        tw = pow(tw, 3.0);
        float r = 0.085 / scale * (0.6 + bright);
        float dist = length(d);
        float core = smoothstep(r, 0.0, dist);
        float glow = smoothstep(r * 10.0, 0.0, dist) * 0.45;
        float intensity = (core + glow) * (0.4 + tw * 0.9) * (1.0 + beat * 0.6) * (0.45 + bright * 0.85);
        vec3 sc = mix(uSecondary, uHighlight, bright);
        sc = mix(sc, uPrimary, hash21(c + 9.1));
        col += sc * intensity;
      }
    }
  }
  return col;
}

// 延时摄影星轨层: 星点沿天极旋转切线方向拉伸成弧形拖尾
// scale=网格密度, density=有星概率, trailLen=拖尾长度, rotSpeed=天极旋转角速度
vec3 trailLayer(vec2 p, float scale, float density, float trailLen, float rotSpeed, float t, float beat){
  float r = length(p);
  float a = atan(p.y, p.x);
  a += t * rotSpeed;
  vec2 rp = vec2(cos(a), sin(a)) * r;
  // 切线方向(旋转拖尾方向) 与 法线方向
  vec2 tangent = vec2(-rp.y, rp.x) / max(r, 0.15);
  vec2 normal = vec2(-tangent.y, tangent.x);
  vec2 g = rp * scale;
  vec2 cell = floor(g);
  vec2 f = fract(g);
  vec3 col = vec3(0.0);
  for(int dx = 0; dx < 2; dx++){
    for(int dy = 0; dy < 2; dy++){
      vec2 off = vec2(float(dx), float(dy));
      vec2 c = cell + off;
      float h = hash21(c);
      if(h < density){
        vec2 starPos = vec2(hash21(c + 1.7), hash21(c + 3.3));
        vec2 d = (f - off) - starPos;
        float along = dot(d, tangent);
        float perp = dot(d, normal);
        float bright = hash21(c + 5.1);
        float tw = 0.6 + 0.4 * sin(t * (0.8 + bright * 1.5) + h * 6.2831);
        float trail = trailLen * (0.4 + bright * 0.9) / scale;
        // 椭圆拖尾: 法线方向紧凑, 切线方向拉伸(前亮后淡)
        float core = smoothstep(0.05, 0.0, perp) * smoothstep(trail, -trail * 0.15, along);
        float glow = smoothstep(0.2, 0.0, perp) * smoothstep(trail * 1.6, -trail * 0.15, along) * 0.3;
        float intensity = (core + glow) * tw * (1.0 + beat * 0.35) * (0.4 + bright * 0.95);
        vec3 sc = mix(uSecondary, uHighlight, bright);
        sc = mix(sc, uPrimary, hash21(c + 9.1));
        col += sc * intensity;
      }
    }
  }
  return col;
}

// 梵高式旋涡流场: 坐标随半径+时间做旋转扰动, 营造《星夜》般流动的天空
vec2 vanGoghSwirl(vec2 p, float t){
  float r = length(p);
  float a = atan(p.y, p.x);
  float swirl = sin(r * 2.2 - t * 0.35) * 0.18 + cos(a * 2.0 + t * 0.12) * 0.09;
  a += swirl;
  return vec2(cos(a), sin(a)) * r;
}

// 流星系统: 3 颗错相流星, 亮头 + 拖尾, 沿对角线划过
vec3 meteors(vec2 p, float t){
  vec3 col = vec3(0.0);
  vec2 dir = normalize(vec2(1.0, -0.45));
  vec2 perpDir = vec2(-dir.y, dir.x);
  for(int i = 0; i < 3; i++){
    float fi = float(i);
    float period = 4.5 + fi * 1.8;
    float phase = mod(t + fi * 1.3, period) / period;
    if(phase < 0.5){
      float life = phase / 0.5;
      vec2 startPos = vec2(-1.3 - fi * 0.4, 0.75 + fi * 0.22);
      vec2 mPos = startPos + dir * (life * 2.8);
      vec2 rel = p - mPos;
      float along = dot(rel, dir);
      float perp = abs(dot(rel, perpDir));
      float head = smoothstep(0.03, 0.0, length(rel));
      float trail = smoothstep(-0.75, 0.0, along) * smoothstep(0.03, 0.0, perp);
      float fade = smoothstep(0.0, 0.12, life) * smoothstep(1.0, 0.65, life);
      col += uHighlight * head * 2.2 * fade;
      col += mix(uHighlight, uPrimary, 0.35) * trail * 0.8 * fade;
    }
  }
  return col;
}

void main(){
  vec2 uv = vUv;
  vec2 p = (gl_FragCoord.xy - 0.5 * uResolution) / uResolution.y;
  float t = uTime;
  vec2 sp = vanGoghSwirl(p, t);
  vec3 col = vec3(0.0);
  // 深空底色: 多层渐变 + 封面色微染, 营造浩瀚深空
  col += mix(vec3(0.003, 0.004, 0.009), vec3(0.008, 0.006, 0.016), uv.y) * 0.7;
  col += mix(vec3(0.001, 0.002, 0.006), vec3(0.005, 0.003, 0.012), 1.0 - uv.y) * 0.4;
  col += uPrimary * 0.018;
  // 2 层星轨弧线(延时摄影核心: 天极旋转 + 弧形拖尾)
  col += trailLayer(p, 10.0, 0.14, 0.8, 0.025, t, uBeat);
  col += trailLayer(p, 20.0, 0.09, 0.5, 0.018, t, uBeat);
  // 2 层闪烁星(近景, 梵高旋涡流场)
  col += starLayer(sp, 7.0,  0.012, 0.18, t, uBeat);
  col += starLayer(sp, 14.0, 0.024, 0.12, t, uBeat);
  // 2 层远景密集星(繁星点点)
  col += starLayer(sp, 32.0, 0.040, 0.075, t, uBeat);
  col += starLayer(sp, 60.0, 0.065, 0.04, t, uBeat);
  // 流星
  col += meteors(p, t);
  // 极淡星云雾(单层噪声), 染副色
  float n = hash21(floor(p * 60.0 + t * 0.2));
  col += uSecondary * 0.018 * step(0.97, n);
  // 渐晕
  col *= smoothstep(1.3, 0.25, length(p));
  gl_FragColor = vec4(col, 1.0);
}
"""
}
