package com.melodyflow.app.ui.view.gl

/**
 * ponytail: 棱镜色散光束场景 GLSL（GLES2 ES 1.00）— F6 爵士蓝调 Fusion jazz 视觉：
 * 顶部明亮光源 → 中央深色玻璃棱镜(三角，边缘高光) → 色散为 6 束彩色光束向下扇形发散(色散 dispersion)
 * + 体积尘埃(沿光束明暗段) + 漂浮尘埃粒子(穿过光束处提亮) + 近黑考究底色。精致而富能量的爵士氛围。
 *
 * 立体纵深（单帧静态可读，不依赖运动）：
 *  - 顶部光源(topLight, 近/高位) → 棱镜(prismC, 中景焦点) → 色散光束扇(向远方退入并指数淡出) → 大气尘埃粒子。
 *  - 光束在棱镜出口处汇聚为亮白焦点(6 束在此合一)，向下发散并按 exp(-along*1.6) 淡出 → 读作「自焦点向远方发散退入」。
 *  - 入射光束(光源→棱镜)为单一暖白柔光带，建立「光从上方进入」的方向线索。
 *  - 体积尘埃沿光束方向产生明暗段(单一 fbm 尘埃场调制全部光束：p 沿光束变化即得明暗)，强化光束的体积纵深。
 *
 * 色彩行为（与三色 uniform 约定一致）：
 *  - 每束色散光束先用 hsv2rgb 生成频谱色(紫→红扫描)，再锚定到三色：中心束→uHighlight(暖白)，
 *    两边束→mix(uPrimary,uSecondary)；频谱与锚定色按 0.55 混合 → 既有色散彩虹又受封面色调影响。
 *  - uPrimary/uSecondary 驱动边缘束色相 + 底色微染；uHighlight 驱动入射束/棱镜边缘高光/光束汇聚焦点。
 *  - 封面色染色：coverTint = (uPrimary - 0.4)*0.15 叠加到底色/棱镜玻璃/光束 → 不同专辑封面→整体色调温和偏移。
 *
 * 节拍：光束强度 + 棱镜边缘高光随 uBeat 脉动；光束随节拍微加宽(width += beat*0.0018)；入射束随节拍增亮。
 * 暂停(uPlaying=0)：motion≈0.3，棱镜旋转/尘埃漂移/粒子漂移减速到 30%(保留精致生气，不死板)。
 * 镜头：棱镜 + 光束扇整体慢旋 rot = sin(t*0.08)*0.12(±7°，周期 ~78s)。
 *
 * ponytail 简化（已知天花板 + 升级路径，均用 ponytail: 标注）：
 *  - 单一尘埃场调制全部光束(非逐光束真体积散射)。天花板：光束间尘埃完全相关(物理上合理：大气尘埃穿过所有光束，
 *    故为可接受近似而非缺陷)。升级路径：逐光束沿轴 fbm(成本 +N×octave noise，N=光束数)。
 *  - 棱镜边界邻近用三边线段距离 min 近似(凸多边形精确)。天花板：无。segDist 对凸多边形边界精确。
 *  - 色散为视觉近似(固定 6 束固定张角)，非物理光程差计算。升级路径：按波长折射角真实分布(收益微小，YAGNI)。
 *
 * 性能：体积尘埃 domain-warp 3×fbm4 = 12 noise/像素 + 胶片颗粒 1 noise = 13 noise/像素
 * (约 0.46×HorizonShader 的 28)；棱镜/光束全解析距离(segDist/点积，无 noise)；hash21 粒子不计入 noise 预算。
 * 弱 GPU 由 CosmicBackgroundView 探针自动降半分辨率 FBO；升级路径：尘埃 domain-warp fbm4 octaves 4→3(-3 noise)
 * 或单层 fbm 去 domain-warp(12→4 noise)。
 *
 * 复用：hash21/noise/fbm4 与 SynthGridShader 同源模式；顶点着色器共用 ShaderLibrary.SHARED_VERTEX_SHADER；
 * uniform 约定与其它场景一致(uResolution/uTime/uPrimary/uSecondary/uHighlight/uBeat/uPlaying)；
 * 注册进 ShaderLibrary.SCENE_FRAGMENT_SHADERS 见 AGENTS.md 收尾待办（sceneId="prismbeam"）。
 */
object PrismBeamShader {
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
// 4 octaves —— 控制每像素 noise 调用数
float fbm4(vec2 p){ float v=0.0,a=0.5; for(int i=0;i<4;i++){ v+=a*noise(p); p*=2.0; a*=0.5; } return v; }

// hsv→rgb（ES 1.00 兼容，无位运算）：标准 hlsl→glsl 移植，用于色散频谱
vec3 hsv2rgb(vec3 c){
  vec4 K = vec4(1.0, 2.0/3.0, 1.0/3.0, 3.0);
  vec3 tp = abs(fract(c.xxx + K.xyz)*6.0 - K.www);
  return c.z * mix(K.xxx, clamp(tp - K.xxx, 0.0, 1.0), c.y);
}

// 点到线段距离（棱镜边界 / 入射光束中心线复用）
float segDist(vec2 p, vec2 a, vec2 b){
  vec2 pa = p-a, ba = b-a;
  float h = clamp(dot(pa,ba)/max(dot(ba,ba),0.0001), 0.0, 1.0);
  return length(pa - ba*h);
}

const int NBEAMS = 6;

void main(){
  vec2 p = (gl_FragCoord.xy - 0.5*uResolution) / uResolution.y;  // p.y∈[-0.5,0.5], p.x 按宽高比
  float t = uTime;
  float motion = mix(0.30, 1.0, uPlaying);                       // 暂停减速到 30%(精致生气)
  float beat = uBeat;
  // 封面色染色（减 0.4 基线 → 仅在封面偏离中性时生效，温和）
  vec3 coverTint = (uPrimary - vec3(0.40)) * 0.15;

  // 场景锚点
  vec2 topLight = vec2(0.0, 0.34);                               // 顶部光源(近/高位)
  vec2 prismC   = vec2(0.0, 0.06);                               // 棱镜中心(中景焦点)
  float rot = sin(t*0.08*motion) * 0.12;                         // 棱镜 + 光束扇慢旋(±7°, 周期 ~78s)
  float ca = cos(rot), sa = sin(rot);

  // 深色考究底色(近黑 + uSecondary 微染 + 封面染色)
  vec3 col = vec3(0.012, 0.011, 0.016) + uSecondary*0.05 + coverTint*0.4;
  // 顶部光源整体氛围辉光
  col += uHighlight * exp(-length(p - topLight)*4.5) * 0.06;

  // ===== 体积尘埃场（domain-warp fbm，3×fbm4 = 12 noise/px）=====
  // 单一尘埃场调制所有光束强度：沿光束方向 p 变化 → 自然产生明暗段(体积感)。
  // ponytail: 非逐光束真体积散射。天花板：光束间尘埃完全相关(物理合理：大气尘埃穿过所有光束)。
  //   升级路径：逐光束沿轴 fbm(成本 +N×octave noise)。
  vec2 qn = vec2(fbm4(p*2.0 + vec2(t*0.05*motion, 0.0)),
                 fbm4(p*2.0 + vec2(3.1, 1.7) + vec2(t*0.05*motion, 0.0)));
  float dust = fbm4(p*2.0 + qn*1.2 + vec2(t*0.08*motion, -t*0.04*motion));

  // ===== 入射光束（光源→棱镜，柔光带，uHighlight 暖白）=====
  vec2 inA = topLight;
  vec2 inB = prismC + vec2(0.0, 0.045);                          // 棱镜顶面入射点
  float inD = segDist(p, inA, inB);
  float inBeam = smoothstep(0.010 + beat*0.004, 0.0, inD);
  float inAlong = clamp(dot(p-inA, normalize(inB-inA)), 0.0, 1.0);
  inBeam *= exp(-inAlong*1.5) * (0.5 + 0.9*dust);                // 近光源亮 + 尘埃调制
  col += uHighlight * inBeam * (0.50 + beat*0.30) * motion;

  // ===== 棱镜（深色玻璃三角 + 边缘高光）=====
  vec2 pl = p - prismC;
  vec2 plr = vec2(ca*pl.x + sa*pl.y, -sa*pl.x + ca*pl.y);        // 旋转 -rot → 棱镜本地系
  vec2 A = vec2(0.0, 0.075);                                     // 顶
  vec2 B = vec2(-0.060, -0.040);                                 // 底左
  vec2 C = vec2(0.060, -0.040);                                  // 底右
  // 边函数(CCW 内>0)：e = cross(v_{i+1}-v_i, P-v_i)
  float eAB = (B.x-A.x)*(plr.y-A.y) - (B.y-A.y)*(plr.x-A.x);
  float eBC = (C.x-B.x)*(plr.y-B.y) - (C.y-B.y)*(plr.x-B.x);
  float eCA = (A.x-C.x)*(plr.y-C.y) - (A.y-C.y)*(plr.x-C.x);
  float triMask = step(0.0, min(min(eAB, eBC), eCA));            // 1=内
  // 三边线段距离 → 边界邻近(凸多边形精确)
  float bd = min(min(segDist(plr,A,B), segDist(plr,B,C)), segDist(plr,C,A));
  float edgeProx = smoothstep(0.010, 0.0, bd);
  // 玻璃填充：深色 + 顶光面渐变 + 封面色微染
  float topFace = smoothstep(-0.04, 0.075, plr.y);
  vec3 glass = vec3(0.025, 0.024, 0.030) + uSecondary*0.06 + coverTint*0.6 + uHighlight*0.05*topFace;
  col = mix(col, glass, triMask*0.85);
  // 棱镜边缘高光(节拍脉动)
  col += uHighlight * edgeProx * (0.60 + beat*0.40);

  // ===== 色散光束扇（6 束，自棱镜出口向下发散）=====
  vec2 exit = prismC + vec2(0.0, -0.050);                        // 棱镜下方出射点(焦点)
  vec3 beamField = vec3(0.0);
  float beamLum = 0.0;
  for(int i=0; i<NBEAMS; i++){
    float fi = float(i);
    float frac = fi/float(NBEAMS-1);                            // 0..1
    float ang = mix(-0.60, 0.60, frac) + rot;                   // 相对竖直的张角 + 整体旋转
    vec2 dir = vec2(sin(ang), -cos(ang));                       // 向下
    vec2 d = p - exit;
    float along = dot(d, dir);                                  // 沿光束距离(>0=前进方向)
    if(along > 0.0){
      vec2 perpv = vec2(dir.y, -dir.x);
      float perp = abs(dot(d, perpv));                          // 垂直光束距离
      float width = 0.0040 + beat*0.0018 + abs(ang-rot)*0.0020; // 节拍加宽 + 偏角略宽
      float beam = smoothstep(width, 0.0, perp);
      beam *= exp(-along*1.6);                                  // 距棱镜指数衰减 → 退入远方淡出
      beam *= (0.45 + 1.0*dust);                                // 体积尘埃明暗段
      // 频谱色(紫→红扫描)锚定到三色：中心→uHighlight，两边→mix(uPrimary,uSecondary)
      float hue = mix(0.62, 0.02, frac);                        // 0.62 紫 → 0.02 红
      vec3 spectrum = hsv2rgb(vec3(hue, 0.85, 1.0));
      float centerness = 1.0 - abs(frac-0.5)*2.0;               // 中心=1，边缘=0
      vec3 anchor = mix(uPrimary, uSecondary, frac);            // 一边主色、一边副色
      anchor = mix(anchor, uHighlight, centerness);             // 中心→暖白(汇聚焦点)
      vec3 beamCol = mix(spectrum, anchor, 0.55) + coverTint*0.5;
      float pulse = 0.70 + beat*0.65;
      beamField += beamCol * beam * pulse;
      beamLum += beam * pulse;
    }
  }
  col += beamField;

  // ===== 漂浮尘埃粒子（hash 网格，穿过光束处提亮）=====
  // 纯 hash，不计入 noise 预算
  {
    float gs = 16.0;
    vec2 g = floor(p*gs + 50.0);
    float h = hash21(g);
    if(h > 0.82){                                               // ~18% 格有粒子
      vec2 f = fract(p*gs + 50.0);
      vec2 off = vec2(hash21(g+1.3), hash21(g+2.7));
      vec2 drift = vec2(sin(t*0.20*motion + h*6.28), cos(t*0.15*motion + h*6.28))*0.030;
      float d = length(f - off - drift);
      float pt = smoothstep(0.045, 0.0, d);
      vec3 pc = mix(uHighlight, uPrimary, 0.3);
      col += pc * pt * (0.12 + beamLum*0.9);                    // 穿过光束处提亮
    }
  }

  // ===== 后期 =====
  col *= smoothstep(1.5, 0.35, length(p));                      // 暗角
  col += (noise(p*600.0 + vec2(t*0.7,0.0)) - 0.5)*0.022;        // 胶片颗粒(1 noise)

  gl_FragColor = vec4(col, 1.0);
}
"""
}
