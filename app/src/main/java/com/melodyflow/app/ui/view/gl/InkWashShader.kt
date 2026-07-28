package com.melodyflow.app.ui.view.gl

/**
 * ponytail: 水墨山水场景 GLSL（GLES2 ES 1.00）— 还原中国传统水墨山水画(山水画)意境：
 * 宣纸底(米黄纤维纹 + 暖边晕染)上，5 层远→近山峦(ridgeFbm 尖峰 + 浓淡墨洗 alpha wash)层叠纵深，
 * 远山淡墨轻柔可越月轮下缘(月被远山半遮)、近山浓墨近黑压底；山间 fbm 云雾带横向缓漂 veil 山脚分层层级；
 * 山下大片留白水面(几笔涟漪 + 近岸水波 + 近山倒影微弱反转)；孤舟一叶缓漂、远飞鸟三两掠月。
 *
 * 纵深（单帧静态可读，不依赖运动）：
 *  - 远淡近浓 + 大气透视：远山淡墨(alpha 0.14)高而虚、近山浓墨(alpha 0.92)大而压底 → 一眼读出远近。
 *  - 浓淡墨洗(alpha wash)：每层山从峰(全墨不透明)到脚(smoothstep 衰减至 0，渐透出纸) → 笔锋浓淡变化(浓淡变化)。
 *  - 云雾 veil：fbm 雾带在山脚处 veil 远中景，近山画于雾前 → 层级分离(传统留云法)。
 *  - 月被远山半遮：月先画、远山后画盖其下缘 → 月在山后的深度线索。
 *  - 视差极弱(0.03~0.44)：远山几乎不动、近山略移；镜头 camX=sin(t*0.05)*0.03 极缓(画作非 3D 场景，无缩放/垂直运动)。
 *
 * 美学：以墨(黑灰白)为主，封面色仅极弱染色(山 +(uPrimary-0.4)*0.08、雾混 uSecondary、月/纸 uHighlight)，
 * 留白(负空间)是关键 — 水面大片空纸。整体静谧、空灵、意境(serene / contemplative / spacious)。
 * 节拍极克制：uBeat 仅极弱加快雾漂移 + 月轮光晕微脉；冥想场景，非律动场景。
 *
 * 性能：每像素约 19 次 noise(纸纹 2 + 雾 fbm 5 + 5 山 ridgeFbm×2=10 + 近山倒影 ridgeFbm 2)，
 * 轻于 HorizonShader 的 28；早返保证非山区/水面像素更省。弱 GPU 由 CosmicBackgroundView 探针降半分辨率 FBO；
 * 升级路径：山层数 5→3 或 ridgeFbm 迭代 2→1。
 *
 * 复用：hash21/noise/fbm/ridgeFbm 与 HorizonShader 同模式；顶点着色器共用 ShaderLibrary.SHARED_VERTEX_SHADER；
 * uniform 约定(uResolution/uTime/uPrimary/uSecondary/uHighlight/uBeat/uPlaying)与其余场景一致。
 * GLSL ES 1.00 合规：循环界常量、无位运算、无 switch、precision highp float 顶置、所有噪声函数自包含于串内。
 */
object InkWashShader {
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
float fbm(vec2 p){ float v=0.0,a=0.5; for(int i=0;i<5;i++){ v+=a*noise(p); p*=2.0; a*=0.5; } return v; }
// 脊状噪声：1-|n| 后平方，生成尖锐山脊(层层叠叠山峰的关键 —— 水墨画尖峰，非圆峰)
float ridgeFbm(vec2 p){
  float n1 = noise(p);
  float n2 = noise(p*2.0);
  n1 = 1.0 - abs(n1*2.0-1.0);
  n2 = 1.0 - abs(n2*2.0-1.0);
  return n1*n1*0.65 + n2*n2*0.35;
}

const float WATER_LINE = -0.15;           // 水面线(近山基座 / 留白水面起点)
const vec2 MOON_POS = vec2(0.25, 0.45);   // 月轮位置(略偏右上)
const float MOON_R = 0.12;                // 月轮半径

// 单层山峦：ridgeFbm 生成尖峰轮廓，p.y<top 为山体。
// 浓淡墨洗(alpha wash)：峰处 alpha=alpha(全墨不透明)，向脚 smoothstep 衰减至 0(渐透出纸) → 笔锋浓淡变化。
// 顶部 amp*0.16 软边模拟干笔飞白；封面色极弱染色 (uPrimary-0.4)*0.08。
// parallax：远层小(几乎不动)近层大(略移)，配合极缓 camX 营造"画作微呼吸"纵深。
vec4 mountainLayer(vec2 p, float baseY, float amp, float freq, float seed, vec3 inkCol, float alpha, float parallax, float camX){
  float px = p.x + parallax * camX;
  float n = ridgeFbm(vec2(px * freq, seed));
  float top = baseY + n * amp;
  if(p.y > top) return vec4(0.0);
  float h = top - p.y;                                // 0 在峰, 向脚增大
  float wash = 1.0 - smoothstep(0.0, amp, h);         // 浓淡: 峰全墨 -> 脚透明
  float edge = smoothstep(0.0, amp*0.16, h);          // 干笔软峰边(飞白)
  float a = alpha * wash * edge;
  vec3 col = inkCol + (uPrimary - vec3(0.40)) * 0.08; // 极弱封面色染色
  return vec4(col, a);
}

// 云雾：两条横向雾带(传统留云法，分层山脚)，fbm 有机形态 + 极缓横向漂移(t*0.02)。
// uBeat 极弱加快漂移；返回雾密度 0..1，main 内 mix 向雾色 veil 远中景。
float mist(vec2 p, float t, float camX){
  float d1 = (p.y - 0.02) * 4.5;
  float d2 = (p.y + 0.08) * 5.5;
  float band = exp(-d1*d1) + exp(-d2*d2);
  float m = fbm((p - vec2(camX*0.30, 0.0)) * 1.8 + vec2(t*0.02 + uBeat*0.01, 0.0));
  return smoothstep(0.40, 0.85, m) * band;
}

// 远飞鸟：两翼驼峰(峰在 ±0.5、中心微凹)的细笔触，flap 调翼高(缓扇动)。
float bird(vec2 q, float flap){
  float ax = abs(q.x);
  if(ax > 1.0) return 0.0;
  float wing = max(0.0, 1.0 - abs(ax - 0.5) * 2.0);  // 1 在 ±0.5, 0 在 0 与 ±1
  float y = wing * flap - 0.04;
  return smoothstep(0.10, 0.0, abs(q.y - y));
}

// 孤舟：侧视月牙形笔触(两端翘起、中底)的浓墨小舟。
float boatShape(vec2 q){
  float ax = abs(q.x);
  if(ax > 1.0) return 0.0;
  float top = ax*ax*0.40;                             // 上缘微笑曲线(两端高)
  return step(q.y, top) * step(-0.05, q.y) * step(ax, 0.9);
}

void main(){
  vec2 p = (gl_FragCoord.xy - 0.5*uResolution) / uResolution.y;
  float t = uTime * (0.4 + 0.6*uPlaying);             // 暂停时减速但不冻(冥想场景仍有微动)
  float camX = sin(t * 0.05) * 0.03;                  // 极缓横向漂移(画作非 3D)
  vec3 col = vec3(0.0);

  // ---- 1. 宣纸底 ----
  vec3 paper = vec3(0.92, 0.88, 0.80);                // 陈年宣纸米黄
  paper = mix(paper, vec3(0.86, 0.81, 0.72), smoothstep(0.30, -0.60, p.y) * 0.45);  // 上亮下陈
  float fiber = noise(p*8.0 + vec2(t*0.003, 0.0))*0.6 + noise(p*24.0)*0.4;          // 纸纤维纹
  paper += (fiber - 0.5) * 0.035;
  paper += (uHighlight - vec3(0.50)) * 0.025;                                         // 封面高光极弱暖染
  col = paper;

  // ---- 月轮 + 光晕(先于远山绘制, 使远山半遮月下缘) ----
  vec3 moonCol = mix(vec3(0.95, 0.92, 0.85), uHighlight, 0.35);
  vec2 mp = p - MOON_POS;
  float md = length(mp);
  float halo = exp(-max(0.0, md - MOON_R) * 4.5) * step(MOON_R, md);
  col += moonCol * halo * (0.25 + uBeat*0.12);        // 光晕随节拍微脉
  float moonDisk = smoothstep(MOON_R, MOON_R - 0.004, md);
  col = mix(col, moonCol, moonDisk);

  // ---- 远飞鸟(天空中, 月前, 缓扇翼) ----
  float flap = 0.30 + sin(t*1.5)*0.12;
  vec3 birdInk = vec3(0.18, 0.17, 0.16);
  col += birdInk * bird((p - vec2(0.08 + t*0.010, 0.52)) / 0.045, flap);
  col += birdInk * bird((p - vec2(0.14 + t*0.012, 0.50)) / 0.038, flap);
  col += birdInk * bird((p - vec2(0.04 + t*0.008, 0.54)) / 0.050, flap);

  // ---- 2. 远→近 5 层山峦(淡→浓, 远虚近实压底) ----
  vec4 mtn;
  mtn = mountainLayer(p,  0.05, 0.30, 2.0, 1.0, vec3(0.80,0.78,0.75), 0.14, 0.03, camX); col = mix(col, mtn.rgb, mtn.a);
  mtn = mountainLayer(p, -0.02, 0.16, 3.0, 2.0, vec3(0.64,0.62,0.59), 0.22, 0.07, camX); col = mix(col, mtn.rgb, mtn.a);
  mtn = mountainLayer(p, -0.07, 0.13, 4.5, 3.0, vec3(0.44,0.42,0.39), 0.38, 0.14, camX); col = mix(col, mtn.rgb, mtn.a);
  // 云雾 veil(分层山脚, 在中近山之前画, 使近山居雾前)
  float mistD = mist(p, t, camX);
  col = mix(col, mix(vec3(0.90,0.88,0.84), uSecondary, 0.25), mistD * 0.60);
  mtn = mountainLayer(p, -0.11, 0.15, 6.0, 4.0, vec3(0.26,0.24,0.22), 0.62, 0.26, camX); col = mix(col, mtn.rgb, mtn.a);
  mtn = mountainLayer(p, -0.15, 0.24, 8.5, 5.0, vec3(0.13,0.12,0.11), 0.92, 0.44, camX); col = mix(col, mtn.rgb, mtn.a);

  // ---- 3. 水面(留白, 水面线以下) ----
  if(p.y < WATER_LINE){
    float depth = WATER_LINE - p.y;
    // 近山倒影(反转, 极弱, 水波轻扰) — 留白美学, 倒影极淡
    vec2 rp = vec2(p.x + sin(t*0.3 + p.x*5.0)*0.005*depth, 2.0*WATER_LINE - p.y);
    vec4 refl = mountainLayer(rp, -0.15, 0.24, 8.5, 5.0, vec3(0.13,0.12,0.11), 0.92, 0.44, camX);
    col = mix(col, refl.rgb, refl.a * 0.20 * exp(-depth*1.5));
    // 极弱水平涟漪(留白水面几笔)
    float rip = sin(p.x*50.0 + t*0.6)*0.5 + 0.5;
    col = mix(col, col*0.93, exp(-depth*5.0) * rip * 0.40);
    // 近岸几笔细涟漪(墨笔触)
    float s1 = smoothstep(0.0025, 0.0, abs(p.y - (WATER_LINE - 0.03)));
    float s2 = smoothstep(0.0025, 0.0, abs(p.y - (WATER_LINE - 0.07)));
    col = mix(col, vec3(0.50,0.48,0.45), (s1+s2) * 0.18 * exp(-depth*3.0));
  }

  // ---- 4. 孤舟(水面, 极缓漂, 喻孤舟) ----
  vec2 boatPos = vec2(-0.15 + sin(t*0.05)*0.02, -0.35);
  col = mix(col, vec3(0.16,0.15,0.14), boatShape((p - boatPos) / 0.025));

  // ---- 5. 暖边晕染(墨渍边框, 非暗角 — 暖而非暗) ----
  float vig = smoothstep(0.35, 0.95, length(p * vec2(1.3, 1.0)));
  col = mix(col, vec3(0.75, 0.70, 0.62), vig * 0.50);

  gl_FragColor = vec4(col, 1.0);
}
"""
}
