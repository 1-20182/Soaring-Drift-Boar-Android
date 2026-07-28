package com.melodyflow.app.ui.view.gl

/**
 * ponytail: 地平线星球场景 GLSL（GLES2 ES 1.00）— 还原效果图：星球坐于地平线上方，
 * 倾斜星环绕球转动(前半遮球下缘/后半隐于球后)，双侧各 3 颗小流星(小头引领+拖尾)划过星球背后，
 * 地平线两侧 7 层 ridgeFbm 脊状山峦近大远小纵深(前景剪影近黑/远山贴地平线蓝灰雾)，水面镜像星球、星空与山峦倒影 + 动态水波扭曲。
 *
 * 立体纵深（单帧静态可读，不依赖运动）：
 *  - 近遮远 occlusion：山峦 valley 逼近中央(0.10→0.55)，中近层山脊越过星球下缘 → 星球读作「在山后远方」(最强纵深线索)。
 *  - 贴地晨雾 groundMist：独立中视差(0.5)+缓慢漂移的体积雾，在星球后山峦前 veil 星球下缘 → 「透过空气看远方」。
 *  - 地平线大气雾带(FOG_COL) veil 远处物体：星球下缘/远山/远星/远流星融进灰雾，近景(近山/前景)后画不被 veil。
 *  - 星球不透明(mix 替换圆盘)：真实遮挡其后的流星/星空/星云 —— occlusion 深度线索。
 *  - 星球下缘渐隐入大气雾，读作「远距浸入地平线」。
 *  - 7 层山峦视差 0.10→2.20(22 倍差距)，第7层为前景剪影(近黑·不透明·最大视差)锚定近端。
 *  - 山峦静态(地质体)：去 camX 横向视差(避免"玄幻"滑动) + 去 camZ 呼吸(山不生长)；纵深改由 occlusion/雾/大气透视承担。
 *  - 分级 valley：远层(1-3)全宽连续低脊(无截断)；近层(6-7)两侧高、中央留谷露星球；valley→0 山高平滑归零(无"啪截断")。
 *  - 水面强透视收敛(persp 0.18+depth*1.8)+横向亮带压缩 → 水面读作「向消失点后退的地板」。
 *  - 星空两层：远星暗小视差(0.04)、近星亮大视差(0.11)，网格偏移避免重叠。
 *  - 镜头 camX(周期~20s，2s 内肉眼可见) + camZ(星球~4% 呼吸 + 近山高度变化)，近物变化快、远物几乎不动。
 *
 * 纹理取向：现实/半现实。星球用多频云层(带状流+涡旋+絮状)模仿木星/土星真实大气，大地色基底(米黄/灰褐/青灰)，
 * 封面色仅作 12% 染色；星环倾斜椭圆带(卡西尼缝+转动条纹+粒子)；大气辉光冷蓝灰；星空稀疏偏白；山峦大气透视(远雾蓝灰→近黑)。
 *
 * 构图：画面以 y=HORIZON 分界。上方为夜空（星云 + 星场两层 + 流星[球后] + 星环后半 + 星球[不透明] + 星环前半 + 大气辉光 +
 * 地平线雾带 veil + 山峦前景），下方为水面（镜像坐标 rp 经水波扭曲后重绘星球/星空，按深度衰减 + 倒影雾 veil，叠加波纹高光与地平线亮带）。
 * 星球底部 PC.y - PR == HORIZON，正好坐于水面，不浸水。
 *
 * 复用：星球光照取自 SolarShader，流星取自 StarfieldShader.oneMeteor，统一为单 shader。
 * 顶点着色器共用 ShaderLibrary.SHARED_VERTEX_SHADER；uniform 约定与其它 4 场景一致。
 * 天花板：山峦 7 层 ridgeFbm(每层 2 次 noise)+倒影再调一次，水面区每像素约 28 次 noise 调用(约 2.3x solar)，
 * 弱 GPU 由 CosmicBackgroundView 探针自动降半分辨率 FBO；升级路径：山峦层数 7→5 或 ridgeFbm 迭代 2→1。
 */
object HorizonShader {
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
// 脊状噪声：1-|n| 后平方，生成尖锐山脊（层层叠叠山峰的关键）
float ridgeFbm(vec2 p){
  float n1 = noise(p);
  float n2 = noise(p*2.0);
  n1 = 1.0 - abs(n1*2.0-1.0);
  n2 = 1.0 - abs(n2*2.0-1.0);
  return n1*n1*0.65 + n2*n2*0.35;
}

const float HORIZON = -0.12;
// ponytail: 星球缩至屏高约 1/2 稍弱(PR 0.40→0.225)，看清全貌又不失存在感；星环/流星同比例
const vec2 PC = vec2(0.0, 0.30);
// FOG_COL: 地平线大气雾色(冷灰，略亮于天空)。纵深核心 —— 远处物体被它 veil，
// 近处物体(近山/前景)后画不被 veil，单帧即可读出「远融进雾、近清晰」的立体纵深。
const vec3 FOG_COL = vec3(0.11, 0.13, 0.17);
float PR = 0.225;   // 可变：main 内随 camZ 微变（镜头 Z 轴呼吸→星球忽大忽小），ring 亦基于此联动

vec3 planetBody(vec2 p, float t){
  vec2 dp = p - PC;
  float dl = length(dp);
  if(dl >= PR) return vec3(0.0);
  vec2 np = dp / PR;
  float nz = sqrt(max(0.0, 1.0 - dot(np,np)));
  vec3 nrm = vec3(np, nz);
  float lat = asin(clamp(nrm.y,-1.0,1.0));
  float rot = t * 0.025;
  // 多频云层：大尺度带状流 + 中尺度涡旋 + 小尺度絮状（模仿木星/土星真实大气）
  float flow  = fbm(vec2(lat*3.5 + rot, 2.3));
  float swirl = fbm(vec2(lat*7.0 - rot*1.2, flow*1.8 + 4.1));
  float wisps = noise(vec2(lat*22.0 + rot*0.5, swirl*4.0));
  // 不规则条纹：sin 受 flow/swirl 扰动，避免科幻式规则条纹
  float stripe = sin(lat*8.0 + flow*3.0 + swirl*1.5)*0.5+0.5;
  // 现实气态巨行星色调：米黄/灰褐/青灰 基底（大地色，非魔幻蓝紫）
  vec3 base = mix(vec3(0.50,0.44,0.36), vec3(0.34,0.33,0.34), stripe);
  base = mix(base, vec3(0.66,0.56,0.44), swirl*0.32);   // 暖亮带
  base = mix(base, vec3(0.20,0.22,0.26), wisps*0.28);   // 暗云絮
  // 封面色强染色：不同专辑封面 → 星球色调明显不同，自动随封面变换
  base += (uPrimary - vec3(0.40)) * 0.38;
  // 漫反射光照
  vec3 ld = normalize(vec3(0.5, 0.4, 0.7));
  float diff = max(dot(nrm, ld), 0.0);
  vec3 c = base * (0.20 + diff*0.85);
  c += vec3(1.0,0.95,0.85) * pow(diff, 8.0) * 0.22;     // 高光暖白
  float rim = pow(1.0 - nz, 3.0);
  c += vec3(0.28,0.32,0.42) * rim * 0.38;               // 大气边缘冷蓝灰（非艳紫）
  // 星球下缘渐隐入大气雾：底部浸入地平线雾霾，读作「远距星球在空气后方」—— 静态纵深线索
  float baseFog = smoothstep(HORIZON + 0.10, HORIZON - 0.01, p.y);
  c = mix(c, FOG_COL, baseFog * 0.45);
  return c;
}

vec3 starfield(vec2 p, float t){
  vec3 col = vec3(0.0);
  vec2 g = floor(p*95.0);
  float h = hash21(g);
  if(h > 0.995){   // 稀疏，避免魔幻密集星海
    vec2 sp = vec2(hash21(g+1.7), hash21(g+3.3));
    vec2 f = fract(p*95.0);
    float sd = length(f - sp);
    // ponytail: 繁星点点 — 去大光晕，仅留小核心点，更细碎
    float star = smoothstep(0.045, 0.0, sd);
    col += vec3(0.85,0.86,0.90) * star * (0.5+0.5*sin(t*3.0+h*50.0));   // 偏白
  }
  return col;
}

// zDepth: 流星深度 0.35(远·小暗短) ~ 1.0(近·大亮长)，模拟流星分布在不同纵深
// 近流星 head 大、拖尾宽长、整体亮；远流星小暗短 + 被大气雾 veil —— 流星也有纵深
vec3 oneMeteor(vec2 p, float t, vec2 start, vec2 dir, float period, float offset, float zDepth){
  vec3 col = vec3(0.0);
  vec2 perpDir = vec2(-dir.y, dir.x);
  float phase = mod(t + offset, period) / period;
  if(phase < 0.42){
    float life = phase / 0.42;
    vec2 mPos = start + dir * (life * 2.0);
    vec2 rel = p - mPos;
    float along = dot(rel, dir);
    float perp = abs(dot(rel, perpDir));
    float head = smoothstep(0.008*zDepth, 0.0, length(rel));
    float trailLen = life * 0.28 * zDepth;
    float trail = smoothstep(-trailLen, 0.0, along) * step(along, 0.0) * smoothstep(0.011*zDepth, 0.0, perp);
    float fade = smoothstep(0.0, 0.12, life) * smoothstep(1.0, 0.55, life);
    col += uHighlight * head * 4.0 * zDepth * fade;
    col += mix(uHighlight, uPrimary, 0.3) * trail * 1.3 * zDepth * fade;
    // 远流星(zDepth 小)被大气雾 veil —— 流星纵深分层
    col = mix(col, FOG_COL, (1.0 - zDepth) * 0.55);
  }
  return col;
}

// 山峦：7 层脊状山体。山是地质体——静态：不横向滑动(去 camX 视差，避免"玄幻"移动)、
// 不呼吸生长(去 camZ)。纵深改由 occlusion(远脊 veil 星球下缘) + 体积晨雾 + 大气透视(远小近大·远雾近黑) 承担。
// 分级 valley：远层(1-3)全宽连续低脊(地平线远方不断·无截断)；中层(4-5)缓起；近层(6-7)两侧高、中央留谷露星球。
// 每层高度 = HORIZON + valley*(基座+噪声*振幅)，valley→0 时山高平滑归零(smoothstep) —— 无任何硬截断，修复"啪一下截断"。
vec4 mountains(vec2 p, float t, float camX, float camZ){
  if(p.y <= HORIZON) return vec4(0.0);
  float edge = abs(p.x);
  float vFar  = 1.0;                              // 远层全宽：远方山脊沿地平线连续不断
  float vMid  = smoothstep(0.00, 0.50, edge);     // 中层：中央低、两侧缓起
  float vNear = smoothstep(0.22, 0.85, edge);     // 近层：中央留谷、两侧高
  float vFore = smoothstep(0.32, 1.10, edge);     // 前景：谷更宽，框住星球
  // 静态脊线种子(各层错开避免重叠)，无 camX 视差 —— 山不滑动
  float px1 = p.x + 0.0;
  float px2 = p.x + 1.7;
  float px3 = p.x + 3.1;
  float px4 = p.x + 4.9;
  float px5 = p.x + 6.3;
  float px6 = p.x + 8.1;
  float px7 = p.x + 9.7;
  // 远小近大高度梯度(静态)；远层可见性提高让"越来越小"的纵深梯度可读
  float h1 = 0.045;
  float h2 = 0.07;
  float h3 = 0.085;
  float h4 = 0.13;
  float h5 = 0.18;
  float h6 = 0.24;
  float h7 = 0.36;
  float n1 = ridgeFbm(vec2(px1*1.6, 1.0));
  float n2 = ridgeFbm(vec2(px2*2.4, 2.0));
  float n3 = ridgeFbm(vec2(px3*3.4, 3.0));
  float n4 = ridgeFbm(vec2(px4*4.8, 4.0));
  float n5 = ridgeFbm(vec2(px5*6.5, 5.0));
  float n6 = ridgeFbm(vec2(px6*8.8, 6.0));
  float n7 = ridgeFbm(vec2(px7*10.0, 7.0));
  float top1 = HORIZON + vFar  * (0.04 + n1 * h1);
  float top2 = HORIZON + vFar  * (0.07 + n2 * h2);
  float top3 = HORIZON + vFar  * (0.10 + n3 * h3);
  float top4 = HORIZON + vMid  * (0.16 + n4 * h4);
  float top5 = HORIZON + vMid  * (0.24 + n5 * h5);
  float top6 = HORIZON + vNear * (0.36 + n6 * h6);
  float top7 = HORIZON + vFore * (0.52 + n7 * h7);   // 前景：最高、两侧越过星球下缘
  // 强大气透视色阶：远层趋近雾色(蓝灰亮)，近层深黑，前景近黑剪影
  vec3 c1 = vec3(0.095,0.105,0.135);
  vec3 c2 = vec3(0.062,0.070,0.096);
  vec3 c3 = vec3(0.038,0.044,0.066);
  vec3 c4 = vec3(0.020,0.024,0.042);
  vec3 c5 = vec3(0.010,0.013,0.025);
  vec3 c6 = vec3(0.004,0.005,0.011);
  vec3 c7 = vec3(0.002,0.002,0.005);   // 前景剪影近黑
  // 远层 alpha 略提(0.18/0.30/0.48)让"远小近大"梯度可读；近层→1.0 不透明
  float a1 = 0.18, a2 = 0.30, a3 = 0.48, a4 = 0.72, a5 = 0.92, a6 = 1.0;
  vec3 mcol = c1; float mask = 0.0; float malpha = 0.0; bool isFore = false;
  if(p.y < top1){ mcol = c1; mask = 1.0; malpha = a1; }
  if(p.y < top2){ mcol = c2; mask = 1.0; malpha = a2; }
  if(p.y < top3){ mcol = c3; mask = 1.0; malpha = a3; }
  if(p.y < top4){ mcol = c4; mask = 1.0; malpha = a4; }
  if(p.y < top5){ mcol = c5; mask = 1.0; malpha = a5; }
  if(p.y < top6){ mcol = c6; mask = 1.0; malpha = a6; }
  if(p.y < top7){ mcol = c7; mask = 1.0; malpha = 1.0; isFore = true; }   // 前景不透明
  if(mask < 0.5) return vec4(0.0);
  // 体积光照：仅最近层(第6层)算坡向侧光 + 山脊高光；前景剪影保持纯黑(近=暗对比远=雾，纵深更强)
  if(malpha > 0.98 && !isFore){
    float dx = 0.012;
    float nL = ridgeFbm(vec2((px6 - dx)*8.8, 6.0));
    float nR = ridgeFbm(vec2((px6 + dx)*8.8, 6.0));
    float slope = (nR - nL) * 8.0;   // >0 右坡受光, <0 左坡背光
    float shade = clamp(slope + 0.45, 0.0, 1.0);
    mcol *= (0.55 + shade * 0.85);
    float ridgeHi = smoothstep(0.82, 1.0, n6);
    mcol += vec3(0.18,0.15,0.11) * ridgeHi * 0.6;   // 山脊棱线高光
  }
  return vec4(mcol, malpha);
}

// 星环：倾斜椭圆带(顶向后倾→扁椭圆)，halfSide<0 只画后半(星球后)，>0 只画前半(星球前)
// 径向卡西尼缝 + 转 θ 条纹 + 粒子颗粒；前半亮、后半雾暗(大气透视)
vec3 ring(vec2 p, float t, float halfSide){
  vec2 rp = p - PC;
  float tilt = 1.15;
  float ct = cos(tilt);
  if(abs(ct) < 0.05) return vec3(0.0);
  // 反推环平面极坐标：屏幕 (rp.x, rp.y) = (r cosθ, r sinθ*ct) → r,θ
  float uy = rp.y / ct;
  float r = sqrt(rp.x*rp.x + uy*uy);
  float theta = atan(uy, rp.x);
  float rIn = PR + 0.03, rOut = PR + 0.13;   // ponytail: 星环宽度随球径同步(原 0.02/0.09→0.03/0.13)，保持相对比例
  if(r < rIn || r > rOut) return vec3(0.0);
  float s = sin(theta);
  if(halfSide < 0.0 && s < 0.0) return vec3(0.0);   // 后半(上半屏, local 顶向后)
  if(halfSide > 0.0 && s > 0.0) return vec3(0.0);   // 前半(下半屏, local 底向前)
  float rot = t * 0.06;
  float radial = smoothstep(rIn, rIn+0.015, r) * smoothstep(rOut, rOut-0.018, r);
  // ponytail: 卡西尼缝改相对球缘位置(原绝对 0.50 适配大球，小球改为 rIn+0.03)
  float cassiniR = rIn + 0.03;
  float cassini = smoothstep(cassiniR-0.004, cassiniR, r) * smoothstep(cassiniR+0.004, cassiniR, r);
  radial *= 1.0 - cassini*0.65;
  float stripe = 0.65 + 0.35*sin(theta*3.0 + rot*2.0);
  float grain = noise(vec2(r*42.0, theta*8.0 + rot));
  float bright = radial * stripe * (0.55 + grain*0.55);
  vec3 rc = mix(vec3(0.50,0.46,0.42), vec3(0.74,0.70,0.65), stripe);
  // 星环：封面色染色同步加强(原 0.16→0.30)，与星球染色联动
  rc += (uPrimary - vec3(0.40)) * 0.30;
  float depthDim = (halfSide < 0.0) ? 0.55 : 1.0;   // 后半雾暗
  return rc * bright * 0.5 * depthDim;
}

// 贴地晨雾：地平线上方低空带，fbm 驱动 + 独立中视差(0.5) + 缓慢横向漂移。
// 纵深核心2 —— 它在星球后、山峦前绘制，且与静态 fogBand、山峦视差都不同步，
// 单帧读不出、一动就"有体积"：眼睛看到雾气在星球与近山之间独立漂移 → "透过空气看远方"的立体纵深。
// 返回雾密度 0..1，main 内 mix 向 FOG_COL veil 星球下缘/远山 + 微弱天光照亮。
float groundMist(vec2 p, float t, float camX){
  if(p.y <= HORIZON || p.y > HORIZON + 0.50) return 0.0;
  float band = smoothstep(HORIZON + 0.50, HORIZON + 0.02, p.y);   // 越靠地平线越浓
  float m = fbm((p - vec2(camX*0.50, 0.0))*2.2 + vec2(t*0.04, t*0.01));
  return smoothstep(0.42, 0.85, m) * band;
}

void main(){
  vec2 p = (gl_FragCoord.xy - 0.5*uResolution) / uResolution.y;
  float t = uTime;
  vec3 col = vec3(0.0);

  // 深空背景渐变（全屏底色）
  col += mix(vec3(0.004,0.006,0.014), vec3(0.013,0.011,0.026), smoothstep(-1.0, 1.0, p.y));
  col += uPrimary * 0.02;

  // 镜头系统：camX 周期~20s(2s 内肉眼可见漂移) + camZ 更强(星球~4% 呼吸 + 近山高度变化)
  // 两者错相避免同步；共同解算"近物变化快、远物几乎不动"的强烈纵深 —— 立体感核心
  float camX = sin(t * 0.32) * 0.34;
  float camZ = sin(t * 0.15 + 1.3) * 0.15;
  PR = 0.225 * (1.0 + camZ * 0.28);   // 镜头推进→星球变大，Z 轴深度线索

  if(p.y > HORIZON){
    // 星云薄雾：中性冷灰(非艳彩)，仅天空，中视差(0.08)
    float neb = fbm((p - vec2(camX*0.08, 0.0))*1.5 + vec2(t*0.01, -t*0.008));
    col += mix(vec3(0.04,0.05,0.07), vec3(0.07,0.08,0.11), neb) * smoothstep(0.4, 0.95, neb) * 0.4;
    // 星空两层：远星(暗·小视差0.04) + 近星(亮·视差0.11，网格偏移避免重叠) —— 星空也有纵深
    col += starfield(p - vec2(camX*0.04, 0.0), t) * 0.45;
    col += starfield(p - vec2(camX*0.11, 0.0) + vec2(5.3, 1.7), t) * 0.95;
    // 双侧流星(各 6 颗错相·深度分层 zDepth 1.0/0.75/0.55/0.4/0.3/0.22)：在星球后划过，星球不透明盖住其后流星
    col += oneMeteor(p, t, vec2(-1.25 - camX*0.5, 0.95), normalize(vec2(0.85,-0.5)), 4.5, 0.0, 1.0);
    col += oneMeteor(p, t, vec2(-1.35 - camX*0.3, 0.72), normalize(vec2(0.85,-0.5)), 5.6, 1.9, 0.75);
    col += oneMeteor(p, t, vec2(-1.12 - camX*0.15, 1.06), normalize(vec2(0.85,-0.5)), 6.7, 3.7, 0.55);
    col += oneMeteor(p, t, vec2(-1.48 - camX*0.4, 0.84), normalize(vec2(0.85,-0.5)), 7.8, 2.6, 0.4);
    col += oneMeteor(p, t, vec2(-1.20 - camX*0.2, 0.58), normalize(vec2(0.85,-0.5)), 8.9, 5.1, 0.3);
    col += oneMeteor(p, t, vec2(-1.40 - camX*0.35, 1.18), normalize(vec2(0.85,-0.5)), 9.5, 0.8, 0.22);
    col += oneMeteor(p, t, vec2( 1.25 + camX*0.5, 0.95), normalize(vec2(-0.85,-0.5)), 5.0, 2.5, 1.0);
    col += oneMeteor(p, t, vec2( 1.35 + camX*0.3, 0.72), normalize(vec2(-0.85,-0.5)), 6.1, 4.3, 0.75);
    col += oneMeteor(p, t, vec2( 1.12 + camX*0.15, 1.06), normalize(vec2(-0.85,-0.5)), 4.8, 0.9, 0.55);
    col += oneMeteor(p, t, vec2( 1.48 + camX*0.4, 0.84), normalize(vec2(-0.85,-0.5)), 7.2, 3.4, 0.4);
    col += oneMeteor(p, t, vec2( 1.20 + camX*0.2, 0.58), normalize(vec2(-0.85,-0.5)), 8.4, 6.0, 0.3);
    col += oneMeteor(p, t, vec2( 1.40 + camX*0.35, 1.18), normalize(vec2(-0.85,-0.5)), 9.1, 1.5, 0.22);
    // 星环后半（星球后）
    col += ring(p, t, -1.0);
    // 星球本体（不透明：mix 替换圆盘内背景 → 真实遮挡其后的流星/星空/星云，occlusion 深度线索）
    vec3 pl = planetBody(p, t);
    float plMask = step(length(p - PC), PR);
    col = mix(col, pl, plMask);
    // 星环前半（星球前，盖住星球下缘）
    col += ring(p, t, 1.0);
    // 大气辉光：冷蓝灰(非艳紫)，降饱和降强度
    vec2 dp = p - PC;
    float dl = length(dp);
    float atmo = exp(-(dl - PR) * 6.0) * step(PR, dl);
    col += vec3(0.30,0.34,0.42) * atmo * (0.8 + uBeat*0.3);
    col += vec3(1.0,0.95,0.85) * exp(-(dl-PR)*3.0) * uBeat * 0.08 * step(PR, dl);
    // 地平线大气雾带：veil 远处物体(星球下缘/远山/远星/远流星)，近景(近山/前景)后画不被 veil
    // 这是单帧静态纵深的核心 —— 远处真的融进灰雾，近处清晰，纵深一眼可读
    float fogBand = exp(-max(0.0, p.y - HORIZON) * 3.2) * 0.72;
    col = mix(col, FOG_COL, fogBand);
    // 地平线上方辉光（雾后的天光，亮带）
    float hg = smoothstep(0.12, 0.0, p.y - HORIZON);
    col += uHighlight * hg * 0.16;
    // 贴地晨雾（volumetric）：独立漂移的中视差雾，veil 星球下缘与远山 → "透过空气看远方"纵深
    float mistD = groundMist(p, t, camX);
    col = mix(col, FOG_COL, mistD * 0.55);
    col += uHighlight * mistD * 0.06;   // 雾被天光微照，读作有体积的空气
    // 山峦（最前景，带大幅视差 + Z轴呼吸 + 体积光照 + 强大气透视；前景层不透明 crisp）
    vec4 mtn = mountains(p, t, camX, camZ);
    col = mix(col, mtn.rgb, mtn.a);
  } else {
    // 水面倒影
    float depth = HORIZON - p.y;
    // 水波扭曲：噪声 + 正弦漂移，越深扭曲越大
    float distort = (noise(vec2(p.x*6.0 + t*0.4, depth*4.0)) - 0.5) * 0.05 * smoothstep(0.0, 0.7, depth);
    float wave = sin(p.x*8.0 + t*1.5) * 0.01 + sin(p.x*17.0 - t*2.3) * 0.006;
    vec2 rp = vec2(p.x + distort + wave*depth, 2.0*HORIZON - p.y);
    // 镜像渲染星球 + 星空 + 山峦倒影（倒影复用天空同源 camX/camZ，水天纵深一致）
    vec3 refl = planetBody(rp, t);
    refl += starfield(rp - vec2(camX*0.06, 0.0), t) * 0.7;
    vec4 mtn = mountains(rp, t, camX, camZ);
    refl = mix(refl, mtn.rgb, mtn.a);
    // 倒影也受地平线雾 veil（远处倒影融进雾，水面纵深一致）— ponytail: 减弱雾(0.5→0.28)让倒影更明显
    float reflFog = exp(-max(0.0, rp.y - HORIZON) * 3.2) * 0.28;
    refl = mix(refl, FOG_COL, reflFog);
    float fade = exp(-depth * 2.0) * 0.90;   // ponytail: 倒影整体亮度(0.55→0.90)更明显
    col += refl * fade;
    // 水面整体压暗偏蓝 — ponytail: 压暗减弱(0.45→0.65)保住倒影亮度
    col *= mix(1.0, 0.65, smoothstep(0.0, 0.5, depth));
    col += uPrimary * 0.02 * smoothstep(0.0, 0.6, depth);
    // 水面波纹高光（月光粼粼）—— 透视压缩：越靠地平线(depth 小)涟漪越密
    float persp = 0.18 + depth * 1.8;   // 强收敛：近处涟漪疏，地平线处极密 → 水面读作"后退的地板"
    float ripple = sin(p.x*32.0/persp + t*2.0 + depth*9.0) * sin(depth*18.0 - t*1.4);
    col += uHighlight * smoothstep(0.86, 1.0, ripple) * 0.12 * smoothstep(0.0, 0.25, depth) * smoothstep(0.8, 0.0, depth);
    // 透视压缩横向亮带：越靠地平线越密，强化"地板向消失点后退"的纵深
    float lightBand = sin(depth*34.0/persp - t*1.2);
    lightBand = smoothstep(0.78, 1.0, lightBand) * smoothstep(0.0, 0.08, depth) * smoothstep(0.55, 0.0, depth);
    col += uHighlight * lightBand * 0.10;
    // 地平线亮带
    float hg = smoothstep(0.0, 0.05, depth) * smoothstep(0.18, 0.0, depth);
    col += uHighlight * hg * 0.28;
  }

  // 暗角
  col *= smoothstep(1.6, 0.3, length(p));
  gl_FragColor = vec4(col, 1.0);
}
"""
}
