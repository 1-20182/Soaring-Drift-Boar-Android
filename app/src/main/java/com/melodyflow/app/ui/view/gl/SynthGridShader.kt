package com.melodyflow.app.ui.view.gl

/**
 * ponytail: Synthwave 复古未来网格场景 GLSL（GLES2 ES 1.00）— 还原 80s 合成波美学：
 * 深紫天空渐变(顶深紫→地平线暖粉橙) + 坐于地平线的霓虹半圆落日(下半扫描线间隙由窄渐宽) +
 * 透视无限网格(横线向观察者滚动/纵线收敛于消失点) + 地平线霓虹辉光带 + 星云/星空/胶片颗粒/扫描线。
 *
 * 立体纵深（单帧静态可读，不依赖运动）：
 *  - 透视网格：worldZ = 1/g（g=距地平线深度），近地平线→线密集收敛于消失点(0,HORIZON)，
 *    近相机→线疏而粗 → 网格读作「向地平线后退的地板」（最强纵深线索，纯解析距离无 noise）。
 *  - 纵线 worldX = (p.x-camX)/g：向消失点收敛，近相机处张开到屏幕边 → 一点透视。
 *  - 落日底部贴地平线、下半被网格/雾遮挡 → 读作「坐在远方地平线上」。
 *  - 地平线霓虹带跨天空/地板，把上/下两半缝合成统一灭线，强化「灭点在远方」。
 *  - 地板近地平线处叠天空/落日微反射 → 读作「湿润反光地板向远方延伸」。
 *
 * 色彩行为（与三色 uniform 约定一致）：
 *  - uPrimary 驱动：网格线色 + 地平线辉光（品红/粉基调）。
 *  - uSecondary 驱动：天空渐变基色（深紫）。
 *  - uHighlight 驱动：落日核心 + 星色（暖白）。
 *  - 封面色染色：coverTint = (uPrimary - 0.4)*0.15 叠加到网格与天空 → 不同专辑封面→网格/天空色调温和偏移。
 *
 * 节拍：网格强度 + 落日辉光 + 地平线带均随 uBeat 脉动；网格滚动常速 + 节拍加速；暂停(uPlaying=0)滚动减速到 40%。
 * 镜头：camX = sin(t*0.15)*0.08 慢横向漂移（周期~42s），纵线随之细微滑动。
 *
 * 复用：hash21/noise/fbm 与 HorizonShader 同源模式；顶点着色器共用 ShaderLibrary.SHARED_VERTEX_SHADER；
 * uniform 约定与其它 5 场景一致（注册进 SCENE_FRAGMENT_SHADERS 由收尾阶段执行，sceneId="synthgrid"）。
 *
 * 天花板：天空区 domain-warp 星云 3×fbm4(每像素 12 noise) + 胶片颗粒 1 noise = 13 noise/像素（约 0.46×HorizonShader 的 28）；
 * 网格/落日全解析距离无 noise；hash21 不计入 noise 预算。弱 GPU 由 CosmicBackgroundView 探针自动降半分辨率 FBO；
 * 升级路径：fbm4 octaves 4→3（-3 noise）或星云单层去 domain-warp（12→4 noise）。
 */
object SynthGridShader {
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

// hash / noise / fbm —— 与 HorizonShader 同源模式（self-contained，ES 1.00 无位运算/无动态循环边界）
float hash21(vec2 p){ p = fract(p*vec2(123.34,456.21)); p += dot(p,p+45.32); return fract(p.x*p.y); }
float noise(vec2 p){
  vec2 i=floor(p), f=fract(p);
  f=f*f*(3.0-2.0*f);
  float a=hash21(i), b=hash21(i+vec2(1.0,0.0)), c=hash21(i+vec2(0.0,1.0)), d=hash21(i+vec2(1.0,1.0));
  return mix(mix(a,b,f.x), mix(c,d,f.x), f.y);
}
// 4 octaves —— 比 HorizonShader 的 5 octaves 轻，控制每像素 noise 调用数
float fbm4(vec2 p){ float v=0.0,a=0.5; for(int i=0;i<4;i++){ v+=a*noise(p); p*=2.0; a*=0.5; } return v; }

// 稀疏星空：hash 网格点亮（与 HorizonShader.starfield 同模式），hash 不计入 noise 预算
vec3 stars(vec2 p, float t){
  vec3 col = vec3(0.0);
  vec2 g = floor(p*90.0);
  float h = hash21(g);
  if(h > 0.992){
    vec2 sp = vec2(hash21(g+1.7), hash21(g+3.3));
    vec2 f = fract(p*90.0);
    float sd = length(f - sp);
    float star = smoothstep(0.05, 0.0, sd);
    col += uHighlight * star * (0.5 + 0.5*sin(t*3.0 + h*50.0));
  }
  return col;
}

const float HORIZON = -0.15;
const float GRID_DENSITY = 4.0;

void main(){
  vec2 p = (gl_FragCoord.xy - 0.5*uResolution) / uResolution.y;
  float t = uTime;
  float beat = uBeat;
  // 慢横向漂移（周期 ~42s，2s 内肉眼可见的细微网格滑动）
  float camX = sin(t * 0.15) * 0.08;
  vec2 pc = p - vec2(camX, 0.0);
  // 封面色染色（减 0.4 基线 → 仅在封面偏离中性时生效，温和）
  vec3 coverTint = (uPrimary - vec3(0.40)) * 0.15;

  // 天空渐变色（顶：深紫；地平线：暖粉橙）+ 落日色 —— 两分支共用，故提前计算
  vec3 skyTop  = uSecondary * 0.22 + vec3(0.015, 0.005, 0.040);
  vec3 skyHorz = mix(uSecondary, uPrimary, 0.55) * 0.45 + vec3(0.100, 0.035, 0.020);
  vec3 sunCore = mix(vec3(1.0, 0.52, 0.12), uHighlight, 0.40);  // 暖橙 ↔ 高光暖白

  vec3 col = vec3(0.0);

  if(p.y > HORIZON){
    // ===== 天空 =====
    float skyMix = smoothstep(HORIZON, 0.55, p.y);
    col = mix(skyHorz, skyTop, skyMix);
    col += coverTint * 0.5;   // 封面对天空的温和染色

    // 星云：domain-warp fbm（3×fbm4 = 12 noise），低不透明度紫粉
    vec2 qn = vec2(fbm4(pc*1.5 + vec2(t*0.02, 0.0)),
                   fbm4(pc*1.5 + vec2(5.2, 1.3) + vec2(t*0.02, 0.0)));
    float neb = fbm4(pc*1.5 + qn*1.6 + vec2(t*0.03, -t*0.01));
    float nebMask = smoothstep(0.45, 0.95, neb);
    vec3 nebCol = mix(uSecondary*0.35, uPrimary*0.50, neb);
    col += nebCol * nebMask * 0.35 * smoothstep(HORIZON, HORIZON+0.5, p.y);  // 上空可见，近地平线淡出

    // 星空（稀疏，上空，近地平线淡出）
    col += stars(pc, t) * smoothstep(HORIZON+0.05, HORIZON+0.40, p.y);

    // 霓虹太阳：坐于地平线上的半圆 + 下半扫描线间隙（经典 synthwave 落日）
    float sunR = 0.18;
    vec2 sdv = p - vec2(0.0, HORIZON);
    float sunDist = length(sdv);
    float disk = 1.0 - smoothstep(sunR - 0.004, sunR, sunDist);   // 抗锯齿圆盘（半圆由本分支 p.y>HORIZON 自然裁出）
    // 扫描线间隙：自顶部向下逐渐出现并加宽
    float yFromTop = sunR - sdv.y;                                // 0=顶, sunR=地平线(底)
    float gapAmt = smoothstep(sunR*0.40, sunR*0.95, yFromTop);    // 0 上半, →1 下半
    float band = fract(yFromTop * 60.0);
    float sunMask = step(gapAmt * 0.5, band);                     // 阈值随深度增长 → 间隙越往下越宽
    disk *= sunMask;
    col = mix(col, sunCore, disk);
    // 外辉光 + 内辉光（随节拍脉冲）
    float outerGlow = exp(-max(0.0, sunDist - sunR) * 7.0) * step(sunR, sunDist);
    col += sunCore * outerGlow * (0.45 + beat*0.25);
    float innerBloom = exp(-sunDist * 4.5) * (1.0 - disk);
    col += uHighlight * innerBloom * 0.15 * (1.0 + beat*0.30);
  } else {
    // ===== 网格地板 =====
    col = uSecondary * 0.05 + vec3(0.010, 0.0, 0.020);   // 深色反射底面

    float g = max(HORIZON - p.y, 0.001);   // 距地平线深度（>0），clamp 防 1/0
    float worldZ = 1.0 / g;                // 世界距离：近地平线→∞，近相机→小（透视核心）
    // 滚动：常速 + 节拍加速；暂停(uPlaying=0)减速到 40%
    float scroll = t * (0.30 + beat*0.40) * mix(0.40, 1.00, uPlaying);
    float zh = worldZ + scroll;            // +scroll → 线向观察者（屏向下）移动
    float lineH = fract(zh * GRID_DENSITY);
    float dh = min(lineH, 1.0 - lineH);    // 到最近横线的三角波距离
    // 纵线：向消失点 (0,HORIZON) 收敛；camX 使纵线随镜头横向滑动
    float worldX = (p.x - camX) / g;
    float lineV = fract(worldX * GRID_DENSITY);
    float dv = min(lineV, 1.0 - lineV);
    // 霓虹线：亮核 + 软辉光（解析距离，无 noise）；reversed smoothstep 为本仓库惯用 idiom
    float core = max(smoothstep(0.030, 0.0, dh), smoothstep(0.030, 0.0, dv));
    float glow = max(smoothstep(0.100, 0.0, dh), smoothstep(0.100, 0.0, dv));
    float gridI = core + glow * 0.40;
    // 近地平线淡入（从大气雾中浮现），底部保持
    float gridFade = smoothstep(0.0, 0.06, g);
    vec3 gridCol = uPrimary + coverTint;   // 网格色 = 主色 + 封面染色
    col += gridCol * gridI * gridFade * (0.90 + beat*0.50);

    // 落日在地板的纵向倒影条（随节拍微脉）
    float sunRefl = exp(-abs(p.x) * 6.0) * exp(-g * 3.5);
    col += sunCore * sunRefl * 0.25 * (1.0 + beat*0.30);
    // 地板对天空的微弱反射（近地平线处）→ 读作「湿润反光地板向远方延伸」
    col += skyHorz * 0.06 * smoothstep(0.35, 0.0, g);
  }

  // ===== 地平线霓虹带（全局，跨天空/地板缝合灭线）=====
  float hg = exp(-abs(p.y - HORIZON) * 45.0);
  col += mix(uPrimary, uHighlight, 0.30) * hg * (1.0 + beat*0.40);

  // ===== 大气 / 后期 =====
  col *= smoothstep(1.6, 0.3, length(p));                          // 暗角
  col *= 0.97 + 0.03 * sin(gl_FragCoord.y * 1.0);                  // 细微扫描线（每数像素）
  col += (noise(p * 600.0 + vec2(t*0.7, 0.0)) - 0.5) * 0.025;      // 胶片颗粒（1 noise）

  gl_FragColor = vec4(col, 1.0);
}
"""
}
