package com.melodyflow.app.ui.view.gl

/**
 * ponytail: Lo-fi 雨夜窗景 GLSL（GLES2 ES 1.00）— 还原效果图：透过被雨水淋湿的玻璃窗望向模糊城市灯火。
 * 暖琥珀散景(失焦光斑) + 深色建筑剪影(亮窗) 为后景，前景为玻璃上的下落雨滴(细条纹+水珠头)与静态水珠，
 * 叠加玻璃雾化与(近似)折光，营造 lo-fi hip-hop 暖色雨夜氛围(琥珀台灯+雨窗，非冷蓝雨)。
 *
 * 分层与纵深（单帧静态可读，不依赖运动）：
 *  - 后景(玻璃后)：夜色垂直渐变(顶暗底暖) → 建筑剪影(列 hash 高度 + 屋顶 noise 边) → 18 个散景光斑(暖白/琥珀/少量蓝紫)加性叠加。
 *    散景 smoothstep 软衰减 = 天然失焦；fbm 全局颤动偏移模拟大气微抖(非逐光斑多采样真散焦)。
 *    建筑先压暗再叠散景 → 读作「暗楼上的亮窗」。
 *  - 玻璃：低透灰白雾化(0.03~0.05) + fbm 雾纹变化，整体蒙一层水汽。
 *  - 前景雨滴：两层列网格 rainLayer(细快层 + 粗慢大滴层)，每列 hash 决定有无滴 / x抖 / 速度 / 相位；
 *    滴头随时间下落并按 period 回绕，尾迹在滴头上方渐隐。另有 staticDrops 网格静态水珠(尺寸脉动)。
 *
 * 色彩约定（暖调优先）：
 *  - uPrimary → 散景暖色(琥珀/橙)、底色暖意、雨滴折射暖白偏琥珀。
 *  - uSecondary → 夜空顶色(蓝/紫)微染(仅弱染，保住整体暖意，不滑向冷蓝雨)。
 *  - uHighlight → 雨滴亮度、散景高光、玻璃边缘高光。
 *
 * 节拍响应：uBeat 提升散景亮度(城市灯脉动) + 提升雨滴速度(雨随节拍加密)。
 * 暂停：uPlaying=0 时 motion≈0.05，雨/漂移近静止(保留微弱生气，不死板)。
 *
 * ponytail 简化（已知天花板 + 升级路径，均用 ponytail: 标注）：
 *  - 折光为「伪折光」：仅在雨滴处提亮 + 轻微偏色，非真重采样后景。天花板：强折光下不够真实。
 *    升级路径：在雨滴处用滴场梯度 offset 重采样 bokehField(成本 +18 hash + 5 noise/像素)。
 *  - 静态水珠仅尺寸脉动，未做「积聚→滑落」完整模拟。升级路径：active 相位内 rad 增大并转为 rainLayer 下落。
 *  - 散景失焦靠软衰减 + 全局 fbm 颤动，非多采样 DOF。升级路径：多 offset 采样平均(成本 ×采样数)。
 *
 * 性能：后景约 11 次 noise/像素(城市 1 + 散景 fbm 颤动 5 + 雾 fbm 5)，雨滴/静珠纯 hash；
 * 整体显著轻于 HorizonShader(约 28 noise/像素)。弱 GPU 由 CosmicBackgroundView 探针自动降半分辨率 FBO。
 *
 * 复用：hash21/noise/fbm 与 HorizonShader 同源；顶点着色器共用 ShaderLibrary.SHARED_VERTEX_SHADER；
 * uniform 约定与其它场景一致(uResolution/uTime/uPrimary/uSecondary/uHighlight/uBeat/uPlaying)。
 * 注册进 ShaderLibrary.SCENE_FRAGMENT_SHADERS 见 AGENTS.md 收尾待办（sceneId 候选 "rain"）。
 */
object RainWindowShader {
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

// --- 与 HorizonShader 同源的自包含噪声 ---
float hash21(vec2 p){ p = fract(p*vec2(123.34,456.21)); p += dot(p,p+45.32); return fract(p.x*p.y); }
float noise(vec2 p){
  vec2 i=floor(p), f=fract(p);
  f=f*f*(3.0-2.0*f);
  float a=hash21(i), b=hash21(i+vec2(1.0,0.0)), c=hash21(i+vec2(0.0,1.0)), d=hash21(i+vec2(1.0,1.0));
  return mix(mix(a,b,f.x), mix(c,d,f.x), f.y);
}
float fbm(vec2 p){ float v=0.0,a=0.5; for(int i=0;i<5;i++){ v+=a*noise(p); p*=2.0; a*=0.5; } return v; }

// 玻璃后的散景城市灯光：18 个 hash 定位的模糊光斑(暖白/琥珀/少量蓝紫)，缓慢漂移 + fbm 全局颤动。
// 软圆 smoothstep 衰减 = 天然失焦模糊；fbm 全局偏移模拟大气微抖(非逐光斑多采样真散焦)。
// ponytail: 真散焦(DOF 多采样)成本 ×采样数，YAGNI；软衰减 + 颤动已足够 lo-fi 氛围。升级路径见文件头。
vec3 bokehField(vec2 p, float t, float motion){
  float sh = fbm(p*1.5 + vec2(t*0.03*motion, -t*0.02*motion));   // 全局颤动场
  vec2 shim = (vec2(sh, sh*0.6 + 0.2) - 0.5) * 0.04;             // 由标量 fbm 派生 vec2 偏移，省一次 fbm
  vec3 col = vec3(0.0);
  const int N = 18;
  for(int i=0; i<N; i++){
    float fi = float(i);
    vec2 base = vec2(hash21(vec2(fi*1.37, fi*2.93)), hash21(vec2(fi*3.17+5.0, fi*1.89+2.0)));
    vec2 drift = vec2(sin(t*0.15*motion + fi*1.7), cos(t*0.12*motion + fi*2.3)) * 0.03;
    vec2 pos = base*2.4 - 1.2 + drift + shim;                     // 覆盖 [-1.2,1.2]，部分出屏无妨
    float r = 0.02 + hash21(vec2(fi*5.51, fi*4.43)) * 0.06;       // 半径 0.02~0.08
    float d = length(p - pos);
    float c = smoothstep(r, 0.0, d);
    c = pow(c, 1.4);                                              // 软核心，模拟光斑亮心
    float cv = hash21(vec2(fi*7.73, fi*6.69));
    vec3 bc = mix(uHighlight, uPrimary, smoothstep(0.30, 0.55, cv));   // 暖白 → 琥珀(主体)
    bc = mix(bc, uSecondary, smoothstep(0.72, 0.90, cv));              // 少量蓝紫点缀(远处冷光)
    col += bc * c * 0.55;
  }
  return col;
}

// 远处建筑剪影：按列 hash 高度 + 屋顶 noise 边缘，深色矩形压在底部；散景在其上加性叠加 → 读作亮窗。
// 返回 0/1 蒙版(0=天空, 1=楼)。底部天际线 jagged，不挡全屏。
float cityMask(vec2 p){
  float scale = 7.0;
  float bx = floor(p.x * scale + 100.0);
  float h = hash21(vec2(bx, 17.3));
  float topY = -0.50 + h * 0.44;                                 // 楼顶 -0.50 ~ -0.06
  float edge = (noise(vec2(p.x*30.0, bx*0.5)) - 0.5) * 0.05;     // 屋顶 noise 起伏
  return step(p.y, topY + edge);
}

// 一层下落雨滴：按列(column)分布，每列 hash 决定有无滴 / x抖 / 速度 / 相位。
// 滴头 headY 随时间下落(减小)并按 period 回绕；尾迹(trail)在滴头上方(dy>0)渐隐。
// 返回 vec4(rgb=滴的折射亮色, a=滴覆盖蒙版，用于玻璃伪折光 / 边缘高光)。纯 hash，无 noise。
// cw=列宽 speedBase=基础速度 width=条纹宽 headR=滴头半径 trailLen=尾迹长 period=回绕周期 density=列有滴概率
vec4 rainLayer(vec2 p, float t, float motion, float beat,
               float cw, float speedBase, float width, float headR, float trailLen, float period, float density){
  float c = floor(p.x / cw);
  float h0 = hash21(vec2(c*1.3, c*2.1));
  if(h0 < (1.0 - density)) return vec4(0.0);                     // 该列无滴
  float xoff = hash21(vec2(c*3.7, c*5.1));
  float dropX = (c + 0.5)*cw + (xoff - 0.5)*cw*0.7;              // 滴在列内 x 抖动
  float dx = abs(p.x - dropX);
  float spd = speedBase * (0.6 + hash21(vec2(c*7.3, c*8.1))*0.8) * (1.0 + beat*0.5) * motion;  // 节拍加速 + 暂停减速
  float phase = hash21(vec2(c*9.2, c*1.7)) * period;
  float phaseShift = mod(t*spd + phase, period);
  float headBase = 0.75 - phaseShift;                            // 从顶部 0.75 处下落
  float n = floor((p.y - headBase)/period + 0.5);                // 离像素最近的一滴
  float headY = headBase + n*period;
  float dy = p.y - headY;                                        // >0 滴头上方(尾迹区), <0 下方
  float head = smoothstep(headR, 0.0, length(vec2(dx, dy)));     // 滴头圆斑(含下方少许延伸=水珠体)
  float trailMask = step(0.0, dy) * step(dy, trailLen);          // 仅 dy∈[0,trailLen] 有尾迹
  float trailFade = 1.0 - dy/trailLen;                           // dy=0→1(近滴头亮), dy=trailLen→0(淡出)
  float trail = trailMask * smoothstep(width, 0.0, dx) * trailFade;
  vec3 dc = mix(uHighlight, uPrimary, 0.2);                      // 水折射背景光：暖白偏琥珀
  float intensity = head*0.8 + trail*0.9;
  float mask = clamp(head*0.8 + trail*0.6, 0.0, 1.0);
  return vec4(dc * intensity * 0.45, mask);
}

// 玻璃上静态水珠：网格 hash 散布(~14% 格有珠)，缓慢尺寸脉动(表面张力释放的近似)。
// ponytail: 真「积聚→滑落」未做(active 相位内 rad 增大并转 rainLayer 下落是升级路径)；脉动已够 lo-fi 静态质感。
vec4 staticDrops(vec2 p, float t, float motion){
  float gs = 26.0;
  vec2 g = floor(p * gs + 50.0);
  float h = hash21(g);
  if(h < 0.86) return vec4(0.0);                                 // ~14% 格有静珠
  vec2 f = fract(p * gs + 50.0);
  vec2 off = vec2(hash21(g+1.1), hash21(g+2.3));
  float d = length(f - off);
  float pulse = 0.5 + 0.5*sin(t*0.6*motion + hash21(g+5.0)*6.28);
  float rad = 0.010 + pulse*0.012;
  float drop = smoothstep(rad, 0.0, d);
  vec3 dc = mix(uHighlight, uPrimary, 0.2);
  return vec4(dc * drop * 0.28, drop*0.5);
}

void main(){
  vec2 p = (gl_FragCoord.xy - 0.5*uResolution) / uResolution.y;  // p.y∈[-0.5,0.5], p.x 按宽高比
  float t = uTime;
  float motion = mix(0.05, 1.0, uPlaying);                       // 暂停时近静止(保留微弱生气)
  float beat = uBeat;
  vec3 col = vec3(0.0);

  // --- 后景：夜色垂直渐变(顶暗底暖) ---
  float grad = smoothstep(-0.6, 0.6, p.y);                       // 0 底 → 1 顶
  vec3 darkTop = vec3(0.02, 0.025, 0.04) + uSecondary*0.05;      // 顶：深蓝棕 + uSecondary 微染
  vec3 warmBot = vec3(0.05, 0.035, 0.03) + uPrimary*0.04;        // 底：稍暖 + uPrimary 暖意
  col = mix(warmBot, darkTop, grad);

  // 建筑剪影(深色，压在底色上)
  col = mix(col, vec3(0.008, 0.010, 0.018), cityMask(p));

  // 散景城市灯光(加性叠加 = 暗楼上的亮窗)，节拍脉动
  col += bokehField(p, t, motion) * (1.0 + beat*0.4);

  // --- 玻璃：雾化/水汽 ---
  col += vec3(0.035, 0.035, 0.04);                               // 低透灰白雾(0.03~0.05)
  col += vec3(0.012) * fbm(p*3.0 + vec2(t*0.02*motion, -t*0.015*motion));  // 雾纹变化

  // --- 前景：雨滴(两层) + 静态水珠 ---
  vec4 dA = rainLayer(p, t, motion, beat, 0.045, 0.18, 0.0025, 0.006, 0.10, 0.50, 0.65);  // 细快层
  vec4 dB = rainLayer(p, t, motion, beat, 0.085, 0.10, 0.0040, 0.010, 0.16, 0.60, 0.50);  // 粗慢大滴层
  vec4 dS = staticDrops(p, t, motion);
  float dropMask = clamp(dA.a + dB.a + dS.a, 0.0, 1.0);

  // ponytail: 伪折光 —— 雨滴处提亮 + 轻微偏色(模拟水折射背景光)，非真重采样后景。
  // 天花板：强折光不真实；升级路径：用滴场梯度 offset 重采样 bokehField。见文件头。
  col = mix(col, col*1.25 + uHighlight*0.04, dropMask*0.5);

  // 雨滴折射亮色(水折射背景光的本体)
  col += dA.rgb + dB.rgb + dS.rgb;

  // 玻璃边缘高光：滴蒙版过渡带(mask≈0.5)处加一圈微亮，模拟水珠边缘折光
  float edge = dropMask * (1.0 - dropMask) * 4.0;
  col += uHighlight * edge * 0.06;

  // --- 氛围 ---
  col *= smoothstep(1.5, 0.4, length(p));                        // 暗角

  gl_FragColor = vec4(col, 1.0);
}
"""
}
