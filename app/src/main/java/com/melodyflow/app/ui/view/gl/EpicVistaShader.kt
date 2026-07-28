package com.melodyflow.app.ui.view.gl

/**
 * ponytail: 史诗山岳地平线辉光场景 GLSL（GLES2 ES 1.00）— 还原效果图：
 * 6 层山脊剪影近暗远雾后退到地平线(ridgeFbm 山峰) + 中央谷口漏出节拍脉动的地平线熔金辉光(焦点的「熔火」或「黎明日」) +
 * 自地平线辉光向上发散的体积光柱(god-rays，几何光带×fbm 尘埃×exp 距离衰减) + ~25 颗自辉光升腾的余烬/尘埃微粒(随高度淡出) +
 * 大气雾带(fbm)轻纱般遮蔽远山与地平线 + 深空渐变(上)/暗地(下)。
 *
 * 一景两 mood（sceneId="epicvista"）：同一场景同时服务 F4 摇滚金属(炽红/橙 uPrimary→「熔火」) 与
 * F8 古典器乐史诗(金/暖 uPrimary→「黎明」)——mood 完全由三色 uniform 驱动，shader 本身无金属/黎明之分。
 *
 * 立体纵深（单帧静态可读，不依赖运动）：
 *  - 大气透视色阶：远山浅(haze-veiled，farCol) → 近山近黑 crisp(nearCol)，远融进雾近清晰 → 「近暗远亮」梯度可读。
 *  - 遮挡纵深：地平线辉光在远山之后绘制(远山剪影压在辉光前)，近山又压远山 → 油画家算法层叠 → 辉光从山后透出。
 *  - 中央谷口：valley=exp(-x²) 降低各层山脊高度(近层降幅更大)，使辉光从中央透出且被两侧山体「框住」→ 强化焦点的灭点感。
 *  - god-rays 自 (0,HORIZON) 向上发散并随距离衰减 → 全部光束汇聚于地平线灭点(最强纵深线索)。
 *  - 余烬自辉光上升 → 给出地平线高度的尺度参照(人眼由粒子尺度判距离)。
 *  - 山是静态地质体(无滑动/无 camX 视差)：纵深纯靠遮挡 + 大气雾 + 大小梯度，不依赖运动。
 *
 * 色彩行为（与三色 uniform 约定一致）：
 *  - uPrimary 驱动：地平线辉光色 + god-rays 色 + 余烬暖色（红/橙→熔火；金→黎明）。一色定 mood。
 *  - uSecondary 驱动：天空渐变基色（深，冷暖随封面）。
 *  - uHighlight 驱动：辉光热核 + 最亮余烬 + god-rays 暖白混合（暖白 (1.0,0.94,0.72)）。
 *  - 封面色染色：coverTint = (uPrimary - 0.40)*0.15 叠加到天空/辉光/god-rays/余烬 → 不同专辑封面→整体色调温和偏移。
 *
 * 节拍/暂停：辉光强度(1.2+beat*0.6) + god-rays 强度(1+beat*0.5) + 余烬亮度(0.4+beat*0.5) 随 uBeat 脉动；
 * 山体静态不响应节拍(地质体)。暂停(uPlaying=0)→时间减速到 35%(余烬升速/god-ray 尘埃漂移/雾漂移全减速)，强度不变。
 *
 * 横纵比自适应：halfW=0.5*res.x/res.y；余烬 x 按 halfW 铺满屏宽，竖屏(半宽~0.22)与横屏(半宽~1.1)下余烬都铺满。
 * god-rays 与辉光用 p.x 绝对坐标(灭点在屏中心 x=0)，各向同向。
 *
 * 复用：hash21/noise/fbm4 与 SynthGridShader 同源模式；ridgeFbm 为本场景轻量山脊(2 octaves 的平方 ridge，比 HorizonShader 5 octaves 轻)；
 * 顶点着色器共用 ShaderLibrary.SHARED_VERTEX_SHADER；uniform 约定与其它场景一致
 * （注册进 SCENE_FRAGMENT_SHADERS 由收尾阶段执行，sceneId="epicvista"）。
 *
 * 天花板：下区(地平线下) 山体 ridgeFbm 6 层×3 octaves=18 noise + 大气雾 fbm4=4 noise = 22 noise/像素(最坏)；
 * 上区(地平线上) god-ray 尘埃 fbm4=4 noise(余烬用 hash 网格·纯算术无 noise)。hash21 不计入 noise 预算。
 * 弱 GPU 由 CosmicBackgroundView 探针自动降半分辨率 FBO；
 * 升级路径：山层数 6→4(-6 noise) 或 ridgeFbm octaves 3→2(-6 noise)。
 */
object EpicVistaShader {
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
// 4 octaves —— 大气雾 / god-ray 尘埃共用（每区只算一次）
float fbm4(vec2 p){ float v=0.0,a=0.5; for(int i=0;i<4;i++){ v+=a*noise(p); p*=2.0; a*=0.5; } return v; }

// 3-octave ridge fbm —— 山脊(山峰)。1-|2n-1| 平方后叠加得尖锐山脊线，比 HorizonShader 5 octaves 轻。
float ridgeFbm(vec2 p){
  float h=0.0, a=0.5;
  for(int i=0;i<3;i++){
    float n = noise(p);
    float r = 1.0 - abs(2.0*n - 1.0);
    h += a * r*r;
    p *= 2.0; a *= 0.5;
  }
  return h;   // 0..~0.875
}

const float HORIZON = -0.05;

// god-ray 单光带：自地平线灭点 (0,HORIZON) 沿 angle 方向向上发散；soft 带(step 只画源点上方)+ 垂直距离 smoothstep。
float beam(vec2 p, float angle, float width){
  vec2 d = vec2(sin(angle), cos(angle));        // 向上方向(cos>0)
  vec2 r = p - vec2(0.0, HORIZON);
  float perp = abs(dot(r, vec2(-d.y, d.x)));     // 到光带中线的垂直距离
  float along = dot(r, d);                       // 沿光带距离(>0=在源点上方)
  return smoothstep(width, 0.0, perp) * step(0.0, along);
}

// 5 道发散 god-rays（汇聚于地平线灭点）。fbm 尘埃体积感 + exp 距离衰减 + 节拍呼吸在 main 应用。
float godrays(vec2 p){
  float s = 0.0;
  s += beam(p, -0.25, 0.045);
  s += beam(p, -0.12, 0.040);
  s += beam(p,  0.00, 0.050);
  s += beam(p,  0.12, 0.040);
  s += beam(p,  0.25, 0.045);
  return s;
}

// 升腾余烬/尘埃：5x5=25 hash 网格微粒(纯算术无 noise)，自辉光附近上升、随高度淡出、节拍微亮。
// px 按 halfW 铺满屏宽；离屏粒子 if 跳过(条件逐粒子一致→无线程发散)。
vec3 embers(vec2 p, float t, float beat, float halfW){
  vec3 col = vec3(0.0);
  vec3 emberCol = mix(uPrimary, uHighlight, 0.40);   // 熔火橙 ↔ 暖白
  emberCol += (uPrimary - vec3(0.40)) * 0.10;       // 封面色染色
  for(int i=0;i<5;i++){
    for(int j=0;j<5;j++){
      vec2 cell = vec2(float(i), float(j));
      float h1 = hash21(cell + 0.13);
      float h2 = hash21(cell + 2.71);
      float h3 = hash21(cell + 5.37);
      float h4 = hash21(cell + 8.19);
      float riseSpeed = 0.05 + h2*0.07;
      float py = HORIZON + mod(t*riseSpeed + h4*4.0, 0.42);   // 自辉光上升
      if(py > HORIZON && py < HORIZON + 0.42){
        float px = (h1-0.5)*2.0*halfW + sin(t*(0.4+h2) + h4*6.28)*0.03;
        vec2 pos = vec2(px, py);
        float r = 0.002 + h3*0.003;
        float d = smoothstep(r, 0.0, length(p - pos));
        float fade = 1.0 - smoothstep(0.0, 0.42, py - HORIZON);   // 随高度淡出
        float lit = 0.4 + beat*0.5;
        col += emberCol * d * fade * (0.4 + h2*0.4) * lit;
      }
    }
  }
  return col;
}

void main(){
  vec2 p = (gl_FragCoord.xy - 0.5*uResolution) / uResolution.y;
  float t = uTime * mix(0.35, 1.0, uPlaying);   // 暂停:时间减速到 35%(余烬/god-ray 尘埃/雾漂移全减速)
  float beat = uBeat;
  float halfW = 0.5*uResolution.x/uResolution.y;
  vec3 coverTint = (uPrimary - vec3(0.40)) * 0.15;

  vec3 col = vec3(0.0);
  float valley = exp(-p.x*p.x * 5.0);   // 中央谷口(框住辉光、透出灭点)

  if(p.y > HORIZON){
    // ===== 天空(上)：深色渐变，uSecondary 驱动；近地平线暖化 =====
    float skyMix = smoothstep(HORIZON, 0.5, p.y);
    vec3 skyTop  = uSecondary * 0.25 + vec3(0.015, 0.010, 0.025);
    vec3 skyHorz = mix(uSecondary, uPrimary, 0.5) * 0.40 + vec3(0.040, 0.020, 0.010);
    col = mix(skyHorz, skyTop, skyMix);
    col += coverTint * 0.5;

    // god-rays：几何光带 × fbm 尘埃体积感 × exp 距离衰减 × 节拍呼吸
    float geom = godrays(p);
    float dust = fbm4(p*4.0 + vec2(t*0.05, -t*0.02));
    float distFade = exp(-max(0.0, p.y - HORIZON) * 2.2);
    float rayI = geom * (0.4 + 0.6*dust) * distFade * (1.0 + beat*0.5);
    vec3 rayCol = mix(uHighlight, uPrimary, 0.45) + coverTint;
    col += rayCol * rayI * 0.85;

    // 升腾余烬
    col += embers(p, t, beat, halfW);
  } else {
    // ===== 地面(下)：暗底 =====
    col = uSecondary * 0.04 + vec3(0.008, 0.005, 0.004);
    float dust = fbm4(p*3.5 + vec2(t*0.04, 0.0));   // 大气雾场(复用于雾带)

    // 6 层山脊 远→近(画家算法：远先画、近覆盖)。远浅近暗、近高远低、谷口降幅近层更大。
    vec3 farCol  = mix(uSecondary, uPrimary, 0.30)*0.30 + vec3(0.050, 0.035, 0.030);
    vec3 midCol  = mix(uSecondary, uPrimary, 0.20)*0.18 + vec3(0.025, 0.015, 0.012);
    vec3 nearCol = vec3(0.010, 0.006, 0.005);

    // L0 远·浅·雾纱
    float top = (HORIZON - 0.02) + ridgeFbm(vec2(p.x*2.2 + 1.0, 1.0))*0.05*(1.0 - valley*0.40);
    col = mix(col, farCol, smoothstep(0.006, -0.006, p.y - top));
    // L1
    top = (HORIZON - 0.06) + ridgeFbm(vec2(p.x*2.6 + 2.0, 2.0))*0.06*(1.0 - valley*0.45);
    col = mix(col, farCol*0.85, smoothstep(0.006, -0.006, p.y - top));
    // L2 中
    top = (HORIZON - 0.12) + ridgeFbm(vec2(p.x*3.0 + 3.0, 3.0))*0.07*(1.0 - valley*0.50);
    col = mix(col, midCol, smoothstep(0.006, -0.006, p.y - top));
    // L3
    top = (HORIZON - 0.18) + ridgeFbm(vec2(p.x*3.4 + 4.0, 4.0))*0.08*(1.0 - valley*0.55);
    col = mix(col, midCol*0.8, smoothstep(0.006, -0.006, p.y - top));
    // L4 近中
    top = (HORIZON - 0.25) + ridgeFbm(vec2(p.x*3.8 + 5.0, 5.0))*0.09*(1.0 - valley*0.60);
    col = mix(col, nearCol*1.6, smoothstep(0.006, -0.006, p.y - top));
    // L5 最近·近黑·不透明·锚定前景
    top = (HORIZON - 0.33) + ridgeFbm(vec2(p.x*4.4 + 6.0, 6.0))*0.11*(1.0 - valley*0.65);
    col = mix(col, nearCol, smoothstep(0.006, -0.006, p.y - top));

    // fbm 大气雾带：遮蔽远山与地平线(纵深)，复用 dust 不额外计 noise
    float fogBand = exp(-abs(p.y - HORIZON) * 7.0);
    vec3 fogCol = mix(uHighlight, uPrimary, 0.40)*0.12 + coverTint;
    col += fogCol * dust * fogBand;
  }

  // ===== 地平线辉光(焦点·全局)：熔火/黎明，节拍脉动，中央最亮 =====
  float glowBand = exp(-abs(p.y - HORIZON) * 30.0);
  float glowH = exp(-p.x*p.x * 3.0);              // 中央最亮(谷口透出)，两侧渐弱
  vec3 glowCol = mix(uPrimary, uHighlight, 0.35) + coverTint;
  col += glowCol * glowBand * glowH * (1.2 + beat*0.6);
  col += uHighlight * glowBand * glowH * 0.5 * (0.5 + beat*0.5);   // 热核

  // 暗角
  col *= smoothstep(1.5, 0.35, length(p));
  gl_FragColor = vec4(col, 1.0);
}
"""
}
