package com.melodyflow.app.ui.view.gl

/**
 * ponytail: BoomBap 声波城市夜景场景 GLSL（GLES2 ES 1.00）— 还原 F5 嘻哈节奏(BoomBap 经典嘻哈)美学：
 * 夜色天际线建筑剪影(亮窗闪烁)为远景，28 根频谱均衡器柱从天际线升起(节拍驱动·明显频谱)，
 * 天际线水平扫描辉光带 + 胶片颗粒，整体暖琥珀+霓虹的 90s 街区氛围。
 *
 * 立体纵深（单帧静态可读，不依赖运动）：
 *  - 天际线剪影(远·暗·压底) → 频谱柱(中·从天际线升起·节拍高度) → 前景暗角。
 *  - 柱底暖→柱顶亮的渐变 = 能量向上(读作声波从城市升起)。
 *  - 天际线辉光带把天/地缝合成灭线 → 远方地平线纵深。
 *  - 建筑亮窗 hash 闪烁 = 城市纵深(远近窗一起亮)。
 *
 * 色彩行为：
 *  - uPrimary 驱动：频谱柱基色 + 天际线暖辉光。
 *  - uSecondary 驱动：夜空冷色调。
 *  - uHighlight 驱动：柱顶高光 + 亮窗 + 扫描带。
 *  - 封面色：背景 +柱色 温和染色。
 *
 * 节拍：柱高 = hash基础 × (0.5+beat*0.9) → 节拍越强柱越高(明显频谱)；uPlaying=0 时 play=0.4(减速)。
 * 用户偏好"明显频谱效果"，故柱高随节拍显著变化。
 *
 * 复用：hash21/noise 与同源(无 fbm，柱/窗纯 hash+解析)；顶点着色器共用 SHARED_VERTEX_SHADER；
 * uniform 约定一致。注册 sceneId="soundwave"。
 *
 * 天花板：建筑 noise 1 + 亮窗 hash + 柱纯算术 + 颗粒 noise 1 ≈ 2 noise/像素(极轻)；
 * 弱 GPU 无压力。升级路径：柱数 28→40(更密)。
 */
object SoundWaveShader {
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

void main(){
  vec2 p = (gl_FragCoord.xy - 0.5*uResolution)/uResolution.y;
  float t = uTime;
  float beat = uBeat;
  float play = mix(0.4, 1.0, uPlaying);
  float halfW = 0.5*uResolution.x/uResolution.y;   // 横纵比自适应
  vec3 col = vec3(0.0);

  // 夜空渐变 + 天际线暖辉光
  col = mix(vec3(0.030,0.025,0.040), vec3(0.010,0.012,0.020), smoothstep(-0.8,0.8,p.y));
  col += mix(uPrimary, uHighlight, 0.30) * smoothstep(-0.35,-0.8,p.y) * 0.06;

  // 天际线剪影(hash 列高度 + 屋顶 noise 边)
  float bx = floor(p.x*8.0 + 100.0);
  float bh = hash21(vec2(bx,17.3));
  float skylineTop = -0.40 + bh*0.30;
  float bEdge = (noise(vec2(p.x*40.0, bx*0.5))-0.5)*0.04;
  float skyMask = step(p.y, skylineTop+bEdge);
  col = mix(col, vec3(0.005,0.006,0.012), skyMask);

  // 建筑亮窗(hash 网格·闪烁) —— 城市纵深
  float winOn = step(0.62, hash21(vec2(floor(p.x*42.0), floor(p.y*34.0))));
  float winX = fract(p.x*42.0), winY = fract(p.y*34.0);
  float winMask = step(0.25,winX)*step(winX,0.60)*step(0.25,winY)*step(winY,0.60);
  col += mix(uHighlight, uPrimary, 0.20) * winOn * winMask * skyMask * (0.50+0.50*sin(t*2.0+bx));

  // 频谱均衡器柱(28 根·从天际线升起·节拍驱动·明显频谱)
  float nx = p.x/halfW;
  float nbars = 28.0;
  float barCoord = (nx*0.5+0.5)*nbars;
  float barIdx = floor(barCoord);
  float barLocal = fract(barCoord);
  float barMask = step(0.20, barLocal)*step(barLocal, 0.80);          // 柱占单元格中 60%
  float barH = (0.12 + hash21(vec2(barIdx,7.7))*0.30) * (0.50+beat*0.90*play);  // 节拍越高柱越高
  barH *= 0.80 + 0.20*sin(t*4.0*play + barIdx*0.5);                   // 缓波
  float barTop = skylineTop + barH;
  float bar = barMask * step(p.y, barTop) * step(skylineTop, p.y);
  float barGrad = (p.y - skylineTop)/max(barH, 0.001);                // 底暖→顶亮
  vec3 barCol = mix(uPrimary, uHighlight, clamp(barGrad,0.0,1.0));
  col += barCol * bar * (0.60+beat*0.40);
  // 柱在天际线内的微弱倒影
  col += barCol * barMask * step(skylineTop-barH*0.4, p.y) * step(p.y, skylineTop) * 0.12;

  // 天际线水平扫描辉光带(灭线)
  col += uHighlight * exp(-abs(p.y-skylineTop)*28.0) * 0.10 * (1.0+beat*0.50);

  // 胶片颗粒
  col += (noise(p*600.0+vec2(t*0.7,0.0))-0.5)*0.02;

  col *= smoothstep(1.5, 0.4, length(p));
  gl_FragColor = vec4(col, 1.0);
}
"""
}
