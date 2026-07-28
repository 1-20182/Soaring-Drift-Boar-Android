package com.melodyflow.app.ui.view.gl

/**
 * ponytail: 秋林暖金光场景 GLSL（GLES2 ES 1.00）— 还原效果图：秋日黄金时刻走入森林，
 * 上方树冠缝隙漏下暖金光柱(丁达尔效应)，4 层树干剪影近大远小纵深(近黑框景/远灰褐居中)，
 * 40 颗尘埃花粉微粒缓降+横向轻摆(光柱内更亮)，底部林地落叶+斑驳金斑，整体暖琥珀蜂蜜怀旧氛围。
 *
 * 立体纵深（单帧静态可读，不依赖运动）：
 *  - 树干 4 层视差 0.02→0.28(14 倍差距)：远干细·灰褐·低透明(0.30)居中；近干粗·近黑·不透明贴两侧框景。
 *  - 树干分级 topY 0.20→0.45：远干矮(只到屏中)、近干高(达树冠)，"近大远小"高度梯度可读。
 *  - 大气透视色阶：远干灰褐(0.12,0.10,0.08)→近干近黑(0.02,0.015,0.01)，远融进暖雾近清晰。
 *  - 光柱自上而下沿轴衰减(exp distFade)：上端强(树冠光源处)→底部弱，读作「光从树冠上方射入」。
 *  - 树干遮光柱(光柱先画、树干后画覆盖)：树挡光→光柱被剪影切断，强化「光穿过树间」的纵深。
 *  - 近干贴边框景：左右两根粗近黑树干锚定近端，中央留空露远景。
 *
 * 横纵比自适应：uResolution 为原始像素，p=p.x∈±halfW(halfW=0.5*res.x/res.y)。
 * 树干源 x / 光柱源 x / 微粒 x 均按 halfW 缩放 → 竖屏(半宽~0.22)与横屏(半宽~1.1)下框景树干都贴边、
 * 光柱都铺满屏宽。避免 HorizonShader 那样让框景元素在竖屏溢出屏外(竖屏无框景)的问题。
 *
 * 光柱技术(丁达尔效应)：
 *  - 4 道光柱，固定~30°下倾方向(sin/cos 预计算常量，无 per-pixel sin)，源点 y=GAP_Y(树冠缝隙)，源 x 按 halfW 铺开。
 *  - 每柱 = 中心线垂直距离 smoothstep 软带 × 沿轴 step(只画源点下方)。
 *  - 体积感：fbm 尘埃调制光柱(0.5+0.5*haze)，光柱内 fbm 高低频尘埃飘动→「有体积的光」。
 *  - 距离衰减：exp(-max(0,GAP_Y-p.y)*1.3)，上强下弱( shafts fade with distance from source)。
 *  - 缓慢摇摆：sin(t*0.3) 平移源 x(小角度等价摆动，避免每柱每像素 sin)。
 *  - 节拍呼吸：uBeat 放大光柱强度(1+beat*0.35*play)。
 *
 * 性能(轻于 HorizonShader 的 ~28 次/像素)：
 *  - 噪声预算 ~16-17 次/像素：树冠 fbm(5,仅上半)+光柱 fbm(5,全屏)+林地 fbm(5,仅底部)+林地落叶 noise(1)+树干 noise(6)。
 *  - 分区计算：树冠 fbm 仅 p.y>0、林地 fbm 仅 p.y<FLOOR_TOP，中区仅光柱+树干。
 *  - 微粒用 hash 网格(6x6=36+4 叶)，纯算术无 noise；离屏粒子 if 跳过(条件逐粒子一致→无线程发散)。
 *  - 光柱方向预计算常量(无 per-pixel sin)，摇摆靠源 x 平移；粒子光柱检测复用 shaftField(无 exp)。
 *  - 天花板：弱 GPU 由 CosmicBackgroundView 探针自动降半分辨率 FBO；升级路径：光柱数 4→3 或 fbm 迭代 5→3。
 *
 * 复用：hash21/noise/fbm 与 HorizonShader 同源；顶点着色器共用 ShaderLibrary.SHARED_VERTEX_SHADER；
 * uniform 约定与其它场景一致(uResolution/uTime/uPrimary/uSecondary/uHighlight/uBeat/uPlaying)。
 */
object ForestWarmShader {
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

const float FLOOR_TOP = -0.35;   // 林地顶(屏底约 15%)
const float CANOPY_TOP = 0.5;    // 屏顶(树冠)
const float GAP_Y = 0.42;        // 树冠缝隙/光源高度

// 4 道光柱几何带(固定~30°下倾方向，无 per-pixel sin)。sway 平移源 x 等价小幅摆动，halfW 横纵比自适应铺开。
// 返回 0..~4 的带强度(无 exp 衰减、无 fbm，纯算术)→ 渲染主路径与微粒光柱检测共用，省一份实现。
float shaftField(vec2 pos, float sway, float halfW){
  float s = 0.0;
  vec2 d0 = vec2(0.500, -0.866);   // 30.0°
  vec2 r0 = pos - vec2(-0.55*halfW + sway*0.5, GAP_Y);
  s += smoothstep(0.085, 0.0, abs(dot(r0, vec2(-d0.y, d0.x)))) * step(0.0, dot(r0, d0));
  vec2 d1 = vec2(0.444, -0.896);   // 26.4°
  vec2 r1 = pos - vec2(0.12*halfW + sway*0.6, GAP_Y);
  s += smoothstep(0.075, 0.0, abs(dot(r1, vec2(-d1.y, d1.x)))) * step(0.0, dot(r1, d1));
  vec2 d2 = vec2(0.559, -0.829);   // 34.0°
  vec2 r2 = pos - vec2(0.55*halfW + sway*0.4, GAP_Y);
  s += smoothstep(0.095, 0.0, abs(dot(r2, vec2(-d2.y, d2.x)))) * step(0.0, dot(r2, d2));
  vec2 d3 = vec2(0.479, -0.878);   // 28.6°
  vec2 r3 = pos - vec2(-0.18*halfW + sway*0.7, GAP_Y);
  s += smoothstep(0.075, 0.0, abs(dot(r3, vec2(-d3.y, d3.x)))) * step(0.0, dot(r3, d3));
  return s;
}

// 单根树干掩码：垂直带底宽顶窄(mix wBase→wTop)，单 noise 做不规则树皮边缘(省算)，topFade 在 topY 处渐隐入树冠。
// topY 控制树高：远干矮(topY 0.20)、近干高(topY 0.45)→「近大远小」高度纵深梯度。
float trunkMask(vec2 p, float cx, float wBase, float wTop, float seed, float topY){
  float hf = clamp((p.y - FLOOR_TOP) / (topY - FLOOR_TOP), 0.0, 1.0);
  float halfW = mix(wBase, wTop, hf);
  float edgeN = noise(vec2(p.y * 6.0 + seed * 3.7, seed * 5.1)) - 0.5;
  float dist = abs(p.x - cx) - halfW - edgeN * halfW * 0.5;
  float topFade = smoothstep(topY, topY - 0.08, p.y);
  return smoothstep(0.008, -0.008, dist) * topFade;
}

// 6 根树干 4 层纵深(远→近)，逐层 mix 覆盖。近干贴边框景·不透明，远干居中·低透明。
// 视差：远 0.02→近 0.28，近干随 camX 偏移更大。树是静态体，仅镜头视差微移。框景树干 x 按 halfW 贴边。
vec3 trunks(vec3 col, vec2 p, float camX, float halfW){
  float m;
  // 层1 远·灰褐·透明0.30·居中·矮
  m = trunkMask(p, -0.08 + camX*0.02, 0.018, 0.010, 1.0, 0.20);
  col = mix(col, vec3(0.12, 0.10, 0.08), m * 0.30);
  m = trunkMask(p, 0.12 + camX*0.02, 0.016, 0.009, 2.0, 0.22);
  col = mix(col, vec3(0.12, 0.10, 0.08), m * 0.30);
  // 层2 中·深褐·透明0.55
  m = trunkMask(p, -0.45*halfW + camX*0.09, 0.030, 0.016, 3.0, 0.30);
  col = mix(col, vec3(0.07, 0.055, 0.04), m * 0.55);
  // 层3 近中·暗·透明0.80
  m = trunkMask(p, 0.45*halfW + camX*0.18, 0.042, 0.022, 4.0, 0.38);
  col = mix(col, vec3(0.035, 0.028, 0.020), m * 0.80);
  // 层4 近·近黑·不透明·贴边框景
  m = trunkMask(p, -(halfW - 0.05) + camX*0.28, 0.072, 0.038, 5.0, 0.45);
  col = mix(col, vec3(0.02, 0.015, 0.01), m);
  m = trunkMask(p, (halfW - 0.05) + camX*0.28, 0.066, 0.036, 6.0, 0.45);
  col = mix(col, vec3(0.02, 0.015, 0.01), m);
  return col;
}

// 漂浮微粒：6x6=36 尘埃(hash 网格·纯算术无 noise) + 4 片落叶(拉长·暖橙)。缓降+横向轻摆，
// 光柱内更亮(shaftField 检测)。离屏粒子 if 跳过(条件逐粒子一致→无线程发散)。px 按 halfW 铺满屏宽。
vec3 particles(vec2 p, float t, float beat, float sway, float halfW){
  vec3 col = vec3(0.0);
  vec3 dustCol = mix(uHighlight, vec3(1.0, 0.9, 0.7), 0.3);
  dustCol += (uPrimary - vec3(0.4)) * 0.10;   // 封面色染色微粒暖度
  for(int i=0; i<6; i++){
    for(int j=0; j<6; j++){
      vec2 cell = vec2(float(i), float(j));
      float h1 = hash21(cell + 0.13);
      float h2 = hash21(cell + 2.71);
      float h3 = hash21(cell + 5.37);
      float h4 = hash21(cell + 8.19);
      float fallSpeed = 0.04 + h2 * 0.06;
      float py = (0.6 + h3 * 0.4) - mod(t * fallSpeed + h4 * 5.0, 3.0);
      if(py > -0.55 && py < 0.65){
        float px = (h1 - 0.5) * 2.0 * halfW + sin(t * (0.5 + h2 * 1.5) + h4 * 6.28) * (0.02 + h3 * 0.04);
        vec2 pos = vec2(px, py);
        float r = 0.002 + h3 * 0.003;                 // 半径 0.002-0.005
        float dot1 = smoothstep(r, 0.0, length(p - pos));
        float opacity = 0.3 + h2 * 0.4;               // 0.3-0.7
        float lit = shaftField(pos, sway, halfW);     // 光柱内更亮
        float bright = 1.0 + lit * 1.5 + beat * 0.3;  // 节拍微增亮
        col += dustCol * dot1 * opacity * bright;
      }
    }
  }
  // 4 片落叶：更大·拉长·暖橙
  for(int k=0; k<4; k++){
    float fk = float(k);
    float h1 = hash21(vec2(fk + 11.1, 3.3));
    float h2 = hash21(vec2(fk + 22.2, 4.4));
    float h3 = hash21(vec2(fk + 33.3, 5.5));
    float fallSpeed = 0.02 + h2 * 0.03;
    float py = 0.7 - mod(t * fallSpeed + h3 * 6.0, 3.5);
    if(py > -0.55 && py < 0.7){
      float px = (h1 - 0.5) * 2.0 * halfW + sin(t * (0.4 + h2) + h3 * 6.28) * 0.05;
      vec2 pos = vec2(px, py);
      float leaf = smoothstep(1.0, 0.0, length((p - pos) / vec2(0.014, 0.008)));
      vec3 leafCol = mix(vec3(0.80, 0.40, 0.12), vec3(0.90, 0.55, 0.20), h1);
      col += leafCol * leaf * 0.45;
    }
  }
  return col;
}

// 林地(屏底 15%)：暗底 + fbm 金斑(透冠暖光) + noise 落叶暗斑。fbm 仅底部计算省算。
vec3 forestFloor(vec3 col, vec2 p, float t){
  if(p.y > FLOOR_TOP) return col;
  vec3 floorCol = vec3(0.04, 0.03, 0.02);
  float dapple = fbm(p * 4.0 + vec2(t * 0.03, t * 0.01));
  floorCol += uHighlight * 0.3 * smoothstep(0.55, 0.80, dapple);
  float leafSpots = smoothstep(0.70, 0.85, noise(p * 8.0 + 1.7));
  floorCol = mix(floorCol, vec3(0.02, 0.015, 0.008), leafSpots * 0.5);
  float edge = smoothstep(FLOOR_TOP, FLOOR_TOP - 0.05, p.y);   // 顶缘渐入
  return mix(col, floorCol, edge);
}

void main(){
  vec2 p = (gl_FragCoord.xy - 0.5*uResolution) / uResolution.y;
  float t = uTime;
  float play = mix(0.4, 1.0, uPlaying);   // 暂停时压低动态(时间已停，仅降强度)
  float halfW = 0.5 * uResolution.x / uResolution.y;   // 屏半宽(p.x 单位)，横纵比自适应
  vec3 col = vec3(0.0);

  // 镜头：极慢横向漂移(周期~42s)，无垂直。近干视差更大。
  float camX = sin(t * 0.15) * 0.04;
  float sway = sin(t * 0.3) * play;

  // 1. 天空/树冠背景渐变(深琥珀棕顶→暖金)，uPrimary 微染、uSecondary 驱动天色 tint
  col = mix(vec3(0.08, 0.05, 0.03), vec3(0.25, 0.18, 0.08), smoothstep(-1.0, 0.5, p.y));
  col += uPrimary * 0.03;
  col += (uSecondary - vec3(0.4)) * 0.05 * smoothstep(-1.0, 0.5, p.y);

  // 2. 树冠暗枝 + 缝隙金光(复用同一 fbm 省算，仅上半屏)
  if(p.y > 0.0){
    float canopyN = fbm(p * 3.0 + vec2(t * 0.02, 0.0));
    float branchMask = smoothstep(0.45, 0.75, canopyN) * smoothstep(0.0, 0.5, p.y);
    col = mix(col, vec3(0.03, 0.02, 0.01), branchMask * 0.75);
    float gapBand = smoothstep(0.15, 0.0, abs(p.y - GAP_Y));
    float gapPatch = smoothstep(0.40, 0.72, canopyN);
    col += mix(uHighlight, vec3(1.0, 0.85, 0.55), 0.5) * gapBand * gapPatch * 0.5;
  }

  // 3. 光柱(丁达尔)：几何带 × fbm 尘埃体积感 × exp 距离衰减 × 节拍呼吸。树干后画→树遮光。
  float geom = shaftField(p, sway, halfW);
  float haze = fbm(p * 4.0 + vec2(t * 0.05, -t * 0.03));
  float distFade = exp(-max(0.0, GAP_Y - p.y) * 1.3);
  float shaftI = geom * (0.5 + 0.5 * haze) * distFade * (1.0 + uBeat * 0.35 * play);
  vec3 shaftCol = mix(uHighlight, vec3(1.0, 0.85, 0.55), 0.5);
  shaftCol += (uPrimary - vec3(0.4)) * 0.10;   // 封面色染色光柱
  col += shaftCol * shaftI * 0.9;

  // 4. 林地(底)
  col = forestFloor(col, p, t);

  // 5. 树干(遮光柱·框景)
  col = trunks(col, p, camX, halfW);

  // 6. 漂浮微粒(最前)
  col += particles(p, t, uBeat * play, sway, halfW);

  // 暗角
  col *= smoothstep(1.5, 0.35, length(p));
  gl_FragColor = vec4(col, 1.0);
}
"""
}
