package com.melodyflow.app.ui.view.gl

/**
 * ponytail: 极简光景场景 GLSL（GLES2 ES 1.00）— F8 古典器乐 Modern Classical 视觉：
 * 单一柔光圆(极缓高斯径向衰减)为唯一焦点，偏三分点缓慢漂移 + 极缓呼吸缩放；70%+ 屏幕为深暗负空间；
 * 一丝极淡水平光带提供结构暗示；7 颗极淡粒子近光处极慢漂浮。克制、优雅、宁静 —— 负空间本身即美学。
 *
 * 立体纵深（单帧静态可读，不依赖运动）：
 *  - 柔光高斯衰减 exp(-r²·k) 由亮核(uHighlight)向外极缓没入深暗 → 光源读作「近」、暗部读作「远/虚空」。
 *  - 大量负空间(70%+ 深暗)本身即纵深的「虚空」感；无强几何，纵深线索极克制(仅光衰减)。
 *  - 极淡水平光带暗示一条远方地平/结构线，给虚空一丝尺度参照。
 *
 * 色彩行为（与三色 uniform 约定一致）：
 *  - uPrimary 驱动柔光主色(辉光体)。
 *  - uSecondary 仅作底色极微染 + 背景纹理起伏(克制，不抢焦)。
 *  - uHighlight 仅用于最亮核(高光)。
 *  - 封面色染色：coverTint = (uPrimary - 0.4)*0.10(比其它场景更克制 0.10，古典器乐追求中性优雅)。
 *
 * 节拍：极克制 —— 仅光亮度 *= (1 + beat*0.08)，无强脉动(古典器乐 refined 非节奏驱动)。
 * 暂停(uPlaying=0)：motion≈0.05，漂移/呼吸近冻结(保留极微生气，不死板)。
 * 运动：光源沿三分点 vec2(sin(t*0.05), cos(t*0.04))*0.03 极慢漂移(周期 ~125s)；呼吸 breath = 1+0.05·sin(t*0.30)(±5%, 周期 ~21s)。
 *
 * ponytail 简化（已知天花板 + 升级路径，均用 ponytail: 标注）：
 *  - 柔光为单一高斯衰减(非物理点光源照明/多散射)。天花板：无体积散射、无软阴影。升级路径：YAGNI —— 极简场景刻意的留白，
 *    加散射/阴影违背「负空间即美学」的设计意图。
 *  - 粒子为固定 7 颗 hash 定位(非物理尘埃场)。天花板：粒子数量固定不随场景密度变化。升级路径：YAGNI —— 7 颗已是克制上限。
 *
 * 性能：背景 fbm4(4 noise) + 光体 noise 调制(1 noise) + 胶片颗粒(1 noise) = 6 noise/像素 —— 全场景最轻
 * (约 0.21×HorizonShader 的 28，约 0.46×PrismBeamShader 的 13)；粒子纯 hash 不计入 noise 预算。
 * 弱 GPU 由 CosmicBackgroundView 探针自动降半分辨率 FBO；本场景已极轻，一般无需降级。
 *
 * 设计纪律：本场景刻意稀疏 —— 勿添加繁忙元素(多光源/网格/复杂粒子)。克制即要点。
 *
 * 复用：hash21/noise/fbm4 与 SynthGridShader 同源模式；顶点着色器共用 ShaderLibrary.SHARED_VERTEX_SHADER；
 * uniform 约定与其它场景一致(uResolution/uTime/uPrimary/uSecondary/uHighlight/uBeat/uPlaying)；
 * 注册进 ShaderLibrary.SCENE_FRAGMENT_SHADERS 见 AGENTS.md 收尾待办（sceneId="minimallight"）。
 */
object MinimalLightShader {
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

// hash / noise / fbm —— 与 SynthGridShader 同源模式（self-contained，ES 1.00 无位运算/无动态循环边界）
float hash21(vec2 p){ p = fract(p*vec2(123.34,456.21)); p += dot(p,p+45.32); return fract(p.x*p.y); }
float noise(vec2 p){
  vec2 i=floor(p), f=fract(p);
  f=f*f*(3.0-2.0*f);
  float a=hash21(i), b=hash21(i+vec2(1.0,0.0)), c=hash21(i+vec2(0.0,1.0)), d=hash21(i+vec2(1.0,1.0));
  return mix(mix(a,b,f.x), mix(c,d,f.x), f.y);
}
// 4 octaves
float fbm4(vec2 p){ float v=0.0,a=0.5; for(int i=0;i<4;i++){ v+=a*noise(p); p*=2.0; a*=0.5; } return v; }

void main(){
  vec2 p = (gl_FragCoord.xy - 0.5*uResolution) / uResolution.y;  // p.y∈[-0.5,0.5], p.x 按宽高比
  float halfW = 0.5*uResolution.x/uResolution.y;                 // 屏宽一半(按宽高比)
  float t = uTime;
  float motion = mix(0.05, 1.0, uPlaying);                       // 暂停近冻结(保留极微生气)
  float beat = uBeat;
  // 封面色染色（更克制 0.10，古典器乐追求中性优雅）
  vec3 coverTint = (uPrimary - vec3(0.40)) * 0.10;

  // 光源：偏左上三分点 + 极慢漂移(周期 ~125s)
  vec2 lightCenter = vec2(-0.13, 0.10) + vec2(sin(t*0.05*motion), cos(t*0.04*motion))*0.030;

  // 深暗底色(近黑 + uSecondary 极微染 + 封面色微染) —— 70%+ 负空间
  vec3 col = vec3(0.008, 0.008, 0.010) + uSecondary*0.03 + coverTint*0.3;
  // 极弱背景纹理(fbm4=4 noise)，仅微妙色调起伏，不抢焦
  col += (fbm4(p*1.5 + vec2(t*0.02*motion, 0.0)) - 0.5) * uSecondary * 0.04;

  // ===== 单一柔光（唯一焦点）：极缓高斯径向衰减 + 极缓呼吸 =====
  float r = length(p - lightCenter);
  // 呼吸：尺度极缓脉动(±5%, 周期 ~21s)；节拍仅微提亮度(古典器乐克制，不强脉动)
  float breath = 1.0 + 0.05*sin(t*0.30*motion);
  float k = 11.0 / breath;                                       // 呼吸改变衰减尺度
  float glow = exp(-r*r * k);                                    // 极缓高斯衰减 → 大量暗部负空间
  float core = exp(-r * 9.0);                                    // 亮核(uHighlight)
  // 光色：uPrimary 驱动辉光 + 封面色；极微 noise 抖动避免死板(1 noise)
  float nmod = noise(p*4.0 + vec2(t*0.05*motion, 0.0));
  vec3 lightCol = uPrimary * (0.9 + 0.2*nmod) + coverTint;
  col += lightCol * glow * (1.0 + beat*0.08) * 0.55;
  col += uHighlight * core * (1.0 + beat*0.08) * 0.30;

  // ===== 极淡水平光带（一丝结构，极克制；中央亮两端渐隐，宽高比感知）=====
  float bandY = -0.16;
  float band = exp(-abs(p.y - bandY)*70.0) * smoothstep(halfW, 0.0, abs(p.x));
  col += uPrimary * band * 0.035;

  // ===== 极淡粒子（7 颗，近光处，极慢极弱）=====
  // 纯 hash，不计 noise 预算
  const int NP = 7;
  for(int i=0; i<NP; i++){
    float fi = float(i);
    vec2 base = lightCenter + (vec2(hash21(vec2(fi*1.7, fi*2.3)), hash21(vec2(fi*3.1, fi*1.9))) - 0.5)*0.32;
    vec2 drift = vec2(sin(t*0.10*motion + fi*2.0), cos(t*0.08*motion + fi*1.5))*0.010;
    float d = length(p - base - drift);
    float pt = smoothstep(0.012, 0.0, d);
    col += uHighlight * pt * 0.10;
  }

  // ===== 后期 =====
  col *= smoothstep(1.4, 0.5, length(p));                        // 暗角(强化暗部负空间)
  col += (noise(p*600.0 + vec2(t*0.5,0.0)) - 0.5)*0.015;         // 极弱胶片颗粒(1 noise)

  gl_FragColor = vec4(col, 1.0);
}
"""
}
