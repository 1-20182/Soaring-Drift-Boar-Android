package com.melodyflow.app.ui.view.gl

/**
 * ponytail: 雾境高地场景 GLSL（GLES2 ES 1.00）— 还原效果图（F7 民谣原声 Celtic folk，雾蒙苏格兰/爱尔兰高地）：
 * 5 层圆滚丘陵(fbm 非 ridge，柔和非尖)近暗远雾后退 + 层间低雾带(fbm 缓慢横向漂移)分隔纵深 +
 * 阴天漫射光(无硬太阳，上方均匀柔光、上空稍亮) + 前景 3 块凯尔特立石(menhir)圆角剪影锚定近景 + 静谧雾蒙阴郁 muted 氛围。
 *
 * 立体纵深（单帧静态可读，不依赖运动）：
 *  - 大气透视色阶：近丘深绿 crisp(nearHill) → 远丘浅雾纱(farHill)，远融进雾近清晰 → 「近暗远亮」梯度可读。
 *  - 层间雾带：两条 fbm 雾带(不同高度)在丘陵层间漂移 → 遮蔽远丘、分隔各层 → 强化「层叠后退」的纵深。
 *  - 立石前景锚：3 块立石近·高·暗(左) / 中·矮·稍亮(右) / 远·小·雾纱(中左低)，近大远小、近暗远亮 → 人眼由立石尺度判距离。
 *  - 立石跨地平线绘制(后于天空/丘陵画) → 剪影压在雾蒙天空前 → 读作「前景物体」。
 *  - 阴天无硬影：柔光无方向性阴影 → 无反差纵深，纯靠大气透视 + 层间雾 + 立石尺度分级(非光影分级)。
 *  - 丘陵柔和圆滚(fbm 非 ridge)：比 EpicVista 山脊低矮平缓，符合「高地 rolling hills」非「山脉 peaks」。
 *
 * 色彩行为（与三色 uniform 约定一致，muted greens/grays 调色板）：
 *  - uPrimary 驱动：丘陵绿调(farHill/midHill/nearHill 均以 uPrimary 为绿基)。
 *  - uSecondary 驱动：阴天冷灰蓝天空/漫射光(skyLow/skyHigh)。
 *  - uHighlight 驱动：柔光/雾高光(fogCol/sky 高光/层间雾带暖白)——暖白 (1.0,0.94,0.72) 用于最亮雾高光。
 *  - 封面色染色：coverTint = (uPrimary - 0.40)*0.15 叠加到天空/丘陵 → 不同专辑封面→绿调温和偏移。
 *
 * 节拍/暂停：极轻响应——仅雾漂移速度 *= (1+beat*0.1) 微增(民谣 gentle 不脉动，无强度脉冲)；丘陵静态不响应节拍。
 * 暂停(uPlaying=0)→时间减速到 40%(雾漂移减速)，强度不变。
 *
 * 横纵比自适应：立石用固定 p.x(屏中心附近，各向同向保可见)；丘陵/god 光用 p.x 绝对坐标。
 *
 * 复用：hash21/noise/fbm 与 ForestWarmShader/SynthGridShader 同源模式；丘陵用 fbm3(3 octaves，比山脊更柔)、雾用 fbm4(4 octaves)；
 * 立石用圆角盒 SDF(标准 2D SDF，无 noise、无位运算)。顶点着色器共用 ShaderLibrary.SHARED_VERTEX_SHADER；
 * uniform 约定与其它场景一致（注册进 SCENE_FRAGMENT_SHADERS 由收尾阶段执行，sceneId="mistyhighland"）。
 *
 * 天花板：下区(地平线下) 丘陵 fbm3 5 层×3 octaves=15 noise + 层间雾 fbm4=4 noise = 19 noise/像素(最坏)；
 * 上区(地平线上) 阴天云 fbm4=4 noise。立石用 SDF·纯算术无 noise。hash21 不计入 noise 预算。
 * 弱 GPU 由 CosmicBackgroundView 探针自动降半分辨率 FBO；
 * 升级路径：丘陵层数 5→4(-3 noise) 或 fbm3 octaves 3→2(-5 noise) 或层间雾带 2→1。
 */
object MistyHighlandShader {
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

// hash / noise / fbm —— 与 ForestWarmShader 同源模式（self-contained，ES 1.00 无位运算/无动态循环边界）
float hash21(vec2 p){ p = fract(p*vec2(123.34,456.21)); p += dot(p,p+45.32); return fract(p.x*p.y); }
float noise(vec2 p){
  vec2 i=floor(p), f=fract(p);
  f=f*f*(3.0-2.0*f);
  float a=hash21(i), b=hash21(i+vec2(1.0,0.0)), c=hash21(i+vec2(0.0,1.0)), d=hash21(i+vec2(1.0,1.0));
  return mix(mix(a,b,f.x), mix(c,d,f.x), f.y);
}
// 3 octaves —— 丘陵(柔和圆滚，比 ridge 更柔)。雾用 fbm4 单独算。
float fbm3(vec2 p){ float v=0.0,a=0.5; for(int i=0;i<3;i++){ v+=a*noise(p); p*=2.0; a*=0.5; } return v; }
// 4 octaves —— 阴天云 / 层间雾场(各区分支只算一次)
float fbm4(vec2 p){ float v=0.0,a=0.5; for(int i=0;i<4;i++){ v+=a*noise(p); p*=2.0; a*=0.5; } return v; }

const float HORIZON = -0.05;

// 圆角盒 SDF —— 凯尔特立石(menhir)剪影。中心 c、半宽 w、半高 hh、角半径 r(须 r<=min(w,hh))。
// 标准 2D 圆角盒 SDF：length(max(q,0)) + min(max(q.x,q.y),0) - r；无 noise、无位运算，ES 1.00 合法。
float stoneMask(vec2 p, vec2 c, float w, float hh, float r){
  vec2 q = abs(p - c) - vec2(w, hh) + vec2(r);
  float d = length(max(q, vec2(0.0))) + min(max(q.x, q.y), 0.0) - r;
  return smoothstep(0.006, -0.006, d);   // 1 内(剪影)/0 外，aa 边
}

// 3 块立石(前景锚)：左近高暗 / 右中矮稍亮 / 中左远小雾纱。后于天空/丘陵画→压在雾蒙天空前。
// 立石跨地平线(全局绘制，非仅地面分支)以呈「剪影衬天空」。x 固定(屏中心附近)，保各横纵比可见。
vec3 stones(vec3 col, vec2 p){
  vec3 stoneNear = vec3(0.022, 0.025, 0.028) + (uSecondary - vec3(0.40))*0.04;   // 冷暗灰，uSecondary 微染
  vec3 stoneFar  = stoneNear * 1.6;                                                 // 雾纱提亮
  float m;
  // A 近·左·高(锚定前景)
  m = stoneMask(p, vec2(-0.18, -0.12), 0.024, 0.38, 0.014);
  col = mix(col, stoneNear, m);
  // B 中·右·矮(稍远)
  m = stoneMask(p, vec2(0.15, -0.16), 0.020, 0.32, 0.012);
  col = mix(col, stoneNear*1.15, m*0.95);
  // C 远·中左·小·雾纱(最低不透明，大气透视)
  m = stoneMask(p, vec2(-0.06, -0.22), 0.014, 0.22, 0.009);
  col = mix(col, stoneFar, m*0.80);
  return col;
}

void main(){
  vec2 p = (gl_FragCoord.xy - 0.5*uResolution) / uResolution.y;
  // 暂停:时间减速到 40%(雾/云漂移减速)。节拍极轻响应:雾漂移速度 *= (1+beat*0.1)(无强度脉冲)。
  float t = uTime * mix(0.40, 1.0, uPlaying);
  float fogDrift = 1.0 + uBeat * 0.10;
  vec3 coverTint = (uPrimary - vec3(0.40)) * 0.15;

  vec3 col = vec3(0.0);
  float valley = exp(-p.x*p.x * 3.5);   // 中央开阔(透出阴天低地平线)

  if(p.y > HORIZON){
    // ===== 阴天天空(上)：冷灰蓝渐变，uSecondary 驱动；上空稍亮(漫射光)。无硬太阳。 =====
    float skyMix = smoothstep(HORIZON, 0.5, p.y);
    vec3 skyLow  = uSecondary * 0.30 + vec3(0.020, 0.025, 0.020);
    vec3 skyHigh = mix(uSecondary, uHighlight, 0.15) * 0.35 + vec3(0.030, 0.035, 0.040);
    col = mix(skyLow, skyHigh, skyMix);
    col += coverTint * 0.4;

    // 阴天云：fbm 漫射柔块(慢漂)，uHighlight 微亮高光(最亮雾高光)，低不透明
    float cloud = fbm4(p*2.5 + vec2(t*0.02*fogDrift, 0.0));
    col += mix(uHighlight, uSecondary, 0.50) * 0.10 * smoothstep(0.50, 0.85, cloud);
  } else {
    // ===== 地面(下)：暗底 =====
    col = uSecondary * 0.05 + vec3(0.012, 0.018, 0.010);
    // 层间雾场(缓慢横向漂移)——复用于丘陵雾纱 + 层间雾带，只算一次
    float fog = fbm4(p*2.0 + vec2(t*0.03*fogDrift, 0.0));

    // 5 层圆滚丘陵 远→近(画家算法：远先画、近覆盖)。远浅近暗、柔和圆滚(非尖脊)。
    vec3 farHill  = mix(uSecondary*0.35, uPrimary, 0.35) + vec3(0.050, 0.060, 0.040);
    vec3 midHill  = uPrimary * 0.22 + vec3(0.020, 0.035, 0.015);
    vec3 nearHill = uPrimary * 0.10 + vec3(0.008, 0.016, 0.006);

    // L0 远·浅·雾纱
    float top = (HORIZON - 0.02) + fbm3(vec2(p.x*1.8 + 1.0, 1.0))*0.045*(1.0 - valley*0.50);
    col = mix(col, farHill, smoothstep(0.005, -0.005, p.y - top));
    // L1
    top = (HORIZON - 0.07) + fbm3(vec2(p.x*2.2 + 2.0, 2.0))*0.055*(1.0 - valley*0.50);
    col = mix(col, farHill*0.85, smoothstep(0.005, -0.005, p.y - top));
    // L2 中
    top = (HORIZON - 0.13) + fbm3(vec2(p.x*2.6 + 3.0, 3.0))*0.065*(1.0 - valley*0.55);
    col = mix(col, midHill, smoothstep(0.005, -0.005, p.y - top));
    // L3
    top = (HORIZON - 0.20) + fbm3(vec2(p.x*3.0 + 4.0, 4.0))*0.075*(1.0 - valley*0.60);
    col = mix(col, midHill*0.8, smoothstep(0.005, -0.005, p.y - top));
    // L4 近·深绿·crisp
    top = (HORIZON - 0.28) + fbm3(vec2(p.x*3.5 + 5.0, 5.0))*0.085*(1.0 - valley*0.65);
    col = mix(col, nearHill, smoothstep(0.005, -0.005, p.y - top));

    // 层间雾带(两条不同高度)：分隔丘陵层、遮蔽远丘(纵深)。复用 fog 不额外计 noise。
    vec3 fogCol = mix(uHighlight, uSecondary, 0.55) * 0.20;
    float fogBand1 = exp(-abs(p.y - (HORIZON - 0.05)) * 9.0) * fog;
    float fogBand2 = exp(-abs(p.y - (HORIZON - 0.15)) * 8.0) * fog;
    col += fogCol * (fogBand1 + fogBand2) * 0.8;
  }

  // 阴天雾蒙地平线软晕(纵深，无硬辉光)
  float haze = exp(-abs(p.y - HORIZON) * 5.0) * 0.4;
  col += mix(uHighlight, uSecondary, 0.50) * 0.10 * haze;

  // 立石(前景锚·跨地平线全局绘制)
  col = stones(col, p);

  // 暗角
  col *= smoothstep(1.5, 0.40, length(p));
  gl_FragColor = vec4(col, 1.0);
}
"""
}
