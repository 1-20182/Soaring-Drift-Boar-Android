package com.melodyflow.app.ui.view.gl

/**
 * ponytail: 爵士烟雾蓝调场景 GLSL（GLES2 ES 1.00）— 还原 F6 爵士蓝调(Jazz)美学：
 * 深蓝紫爵士俱乐部背景 + 顶部居中聚光锥(舞台灯) + 向上漂移的烟雾缕(fbm·体积感·被聚光点亮) +
 * 光源核心辉光 + 舞台地面光池。烟雾在聚光内可见(体积光)，整体幽暗、私密、烟雾缭绕的爵士夜。
 *
 * 立体纵深（单帧静态可读，不依赖运动）：
 *  - 聚光锥自上而下沿轴衰减(exp) → 光从顶部射入(光源在上·纵深方向)。
 *  - 烟雾缕在聚光内被点亮(体积光) → 「透过烟雾看光束」的空气纵深。
 *  - 聚光锥随距离张宽 → 透视收敛(上窄下宽)。
 *  - 地面光池(底部) → 舞台地面在下方(垂直纵深)。
 *
 * 色彩行为（冷暖对比）：
 *  - uSecondary 驱动：深蓝紫俱乐部背景(冷)。
 *  - uPrimary 驱动：聚光暖色偏移 + 烟雾暖色。
 *  - uHighlight 驱动：光源核心 + 烟雾高光 + 地面光池(暖白)。
 *  - 冷(背景)暖(聚光)对比 = 爵士俱乐部冷暖光影。
 *
 * 节拍：聚光亮度 + 烟雾亮度随 uBeat 微脉；uPlaying=0 时 play=0.4(减速)。
 *
 * 复用：hash21/noise/fbm 与同源(4 octaves)；顶点着色器共用 SHARED_VERTEX_SHADER；
 * uniform 约定一致。注册 sceneId="jazzmood"。
 *
 * 天花板：fbm 2 次(8 noise) + 解析聚光；极轻。弱 GPU 无压力；
 * 升级路径：烟雾 fbm octaves 4→3 或加第二聚光。
 */
object JazzMoodShader {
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
  float t = uTime;
  float beat = uBeat;
  float play = mix(0.4,1.0,uPlaying);
  vec3 col = vec3(0.0);

  // 深蓝紫俱乐部背景(冷暖对比的冷侧)
  col = mix(uSecondary*0.10+vec3(0.010,0.010,0.030), vec3(0.005,0.006,0.015), smoothstep(-0.6,0.9,p.y));

  // 聚光锥：顶部居中光源，向下张宽(上窄下宽·透视收敛)
  vec2 spotSrc = vec2(0.0, 0.8);
  vec2 toP = p - spotSrc;
  float dist = length(toP);
  float ang = atan(toP.x, -toP.y);                       // 偏离向下轴的角度
  float cone = smoothstep(0.38, 0.0, abs(ang)) * step(p.y, spotSrc.y);   // 锥内 + 仅光源下方
  float coneFade = exp(-max(0.0, spotSrc.y-p.y)*1.2);    // 沿轴衰减(上强下弱)

  // 烟雾缕(fbm·向上漂移)：聚光内可见 = 体积光(空气纵深)
  float smoke = fbm((p + vec2(0.0, t*0.04*play))*2.0 + vec2(t*0.02*play, 0.0));
  float smokeMask = smoothstep(0.40, 0.80, smoke);
  col += mix(uHighlight, uPrimary, 0.30) * smokeMask * cone * coneFade * (0.50+beat*0.30) * 0.60;
  // 环境烟雾(微弱·低空) —— 非聚光区也有薄烟
  col += mix(uSecondary, uPrimary, 0.20) * smokeMask * smoothstep(0.30,-0.60,p.y) * 0.08;

  // 光源核心辉光
  col += uHighlight * exp(-dist*5.0) * 0.15 * (1.0+beat*0.30);
  // 聚光锥软边缘
  col += mix(uHighlight, uPrimary, 0.40) * cone * coneFade * 0.05;

  // 舞台地面光池(底部·聚光投射)
  col += uHighlight * cone * 0.04 * (1.0+beat*0.30) * step(p.y, -0.35);

  col *= smoothstep(1.5, 0.4, length(p));
  gl_FragColor = vec4(col, 1.0);
}
"""
}
