package com.melodyflow.app.ui.view.gl

/**
 * ponytail: 氛围冥想光雾场景 GLSL（GLES2 ES 1.00）— 还原 F3 氛围冥想(Ambient/Drone/Sleep)美学：
 * 极柔的垂直光渐变(晨昏极光感·低饱和)上，3 层慢漂移体积雾(远慢淡→近快浓)层叠纵深，
 * 上方柔光晕(光源隐于雾后) + 16 颗极缓浮尘。整体静谧、空灵、冥想(serene/contemplative)。
 *
 * 立体纵深（单帧静态可读，不依赖运动）：
 *  - 3 层雾不同视差/速度/不透明度：远层(慢·淡·0.18) → 中层(0.28) → 近层(快·浓·0.35)，
 *    一眼读出远近层叠(大气透视)。
 *  - 上方柔光晕(exp 衰减)隐于雾后 → 光源在远方(深度线索)。
 *  - 浮尘在不同高度缓飘 → 空气感(大气纵深)。
 *
 * 色彩行为（低饱和·冥想）：
 *  - uPrimary 驱动：底层暖意 + 近层雾色 + 光晕暖色。
 *  - uSecondary 驱动：顶层冷色 + 中层雾色。
 *  - uHighlight 驱动：近层雾高光 + 浮尘。
 *  - 封面色：雾层混入 uPrimary/uSecondary，温和。
 *
 * 节拍极克制：uBeat 仅微增光晕亮度(1+beat*0.15)，无脉动 —— 冥想场景非律动场景。
 * 暂停：t *= (0.5+0.5*uPlaying)，减速但不冻(保留微弱生气)。
 *
 * 复用：hash21/noise/fbm 与 HorizonShader 同源(4 octaves)；顶点着色器共用 SHARED_VERTEX_SHADER；
 * uniform 约定一致。注册 sceneId="lightfog"。
 *
 * 天花板：3×fbm4(12 noise) + 16 hash 微粒；弱 GPU 探针自动降半分辨率；
 * 升级路径：雾层 3→2 或 fbm octaves 4→3。
 */
object LightFogShader {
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

float hash21(vec2 p){ p = fract(p*vec2(123.34,456.21)); p += dot(p,p+45.32); return fract(p.x*p.y); }
float noise(vec2 p){
  vec2 i=floor(p), f=fract(p);
  f=f*f*(3.0-2.0*f);
  float a=hash21(i), b=hash21(i+vec2(1.0,0.0)), c=hash21(i+vec2(0.0,1.0)), d=hash21(i+vec2(1.0,1.0));
  return mix(mix(a,b,f.x), mix(c,d,f.x), f.y);
}
float fbm(vec2 p){ float v=0.0,a=0.5; for(int i=0;i<4;i++){ v+=a*noise(p); p*=2.0; a*=0.5; } return v; }

void main(){
  vec2 p = (gl_FragCoord.xy - 0.5*uResolution)/uResolution.y;
  float t = uTime * (0.5 + 0.5*uPlaying);          // 暂停减速但不冻
  float beat = uBeat;
  vec3 col = vec3(0.0);

  // 柔和垂直光渐变(晨昏极光感·低饱和)
  vec3 top = uSecondary*0.08 + vec3(0.020,0.025,0.040);
  vec3 bot = uPrimary*0.10 + vec3(0.040,0.035,0.030);
  col = mix(bot, top, smoothstep(-0.6, 0.7, p.y));

  // 3 层漂移体积雾：远(慢·淡)→近(快·浓)，视差+不透明度梯度 → 纵深
  float f1 = fbm((p - vec2(t*0.015, 0.0))*1.2);
  col = mix(col, mix(vec3(0.50), uPrimary, 0.15), smoothstep(0.50,0.85,f1)*0.18);
  float f2 = fbm((p - vec2(t*0.030, 0.0))*2.0 + 5.0);
  col = mix(col, mix(vec3(0.60), uSecondary, 0.20), smoothstep(0.48,0.82,f2)*0.28);
  float f3 = fbm((p - vec2(t*0.050, 0.0))*3.2 + 11.0);
  col = mix(col, mix(vec3(0.70), uHighlight, 0.25), smoothstep(0.50,0.80,f3)*0.35);

  // 上方柔光晕(光源隐于雾后·深度线索)，节拍极弱增亮
  float glow = exp(-max(0.0, 0.5-p.y)*2.5);
  col += mix(uHighlight, uPrimary, 0.40) * glow * 0.08 * (1.0+beat*0.15);

  // 极缓浮尘(4x4=16·faint) —— 大气纵深
  vec3 dustCol = mix(uHighlight, uPrimary, 0.30);
  for(int i=0;i<4;i++){
    for(int j=0;j<4;j++){
      vec2 cell = vec2(float(i),float(j));
      float h1=hash21(cell+0.13), h2=hash21(cell+2.71), h3=hash21(cell+5.37);
      float py = (0.70+h3*0.50) - mod(t*(0.015+h2*0.020)+h1*5.0, 2.6);
      if(py>-0.70 && py<0.70){
        float px = (h1-0.50)*2.2 + sin(t*(0.20+h2)+h3*6.28)*0.04;
        float d = smoothstep(0.005, 0.0, length(p-vec2(px,py)));
        col += dustCol * d * 0.12;
      }
    }
  }

  col *= smoothstep(1.5, 0.5, length(p));
  gl_FragColor = vec4(col, 1.0);
}
"""
}
