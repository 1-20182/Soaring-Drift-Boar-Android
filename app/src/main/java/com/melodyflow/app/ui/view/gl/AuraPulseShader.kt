package com.melodyflow.app.ui.view.gl

/**
 * ponytail: 俱乐部光晕脉冲场景 GLSL（GLES2 ES 1.00）— 还原 F2 俱乐部舞曲(Techno/House/Trance/Dubstep)美学：
 * 深色舞池底 + 中央随节拍呼吸的能量核心(aura) + 5 圈向外扩张的同心脉冲环(低频声压波) +
 * 6 道旋转体积光束(俱乐部 moving head 扫光) + 25 颗尘埃微粒(光束内更亮)。
 *
 * 立体纵深（单帧静态可读，不依赖运动）：
 *  - 中央核心(近·最亮·不透明) → 扩张环(中·向外淡出) → 体积光束(径向·fbm 尘埃调制) → 尘埃微粒(大气·光束内亮)。
 *  - 同心环向外扩张 + 淡出 = 空间感(声压波从中心向外辐射)。
 *  - 光束径向收敛于核心 = 消失点在中心(径向纵深)。
 *  - 尘埃微粒在光束内更亮 = 体积光(大气纵深)。
 *
 * 色彩行为（与三色 uniform 约定一致）：
 *  - uPrimary 驱动：脉冲环色 + 核心外晕 + 光束基色。
 *  - uSecondary 驱动：舞池背景环境色 + 雾气。
 *  - uHighlight 驱动：核心本体(最亮) + 光束高光 + 尘埃亮色。
 *  - 封面色染色：(uPrimary-0.4)*0.03 叠加到背景。
 *
 * 节拍：核心半径 + 光环强度 + 光束亮度均随 uBeat 脉动；uPlaying=0 时 motion=0.35(减速但不冻)。
 * 镜头：核心位置 sin(t*0.12)/cos(t*0.09) 极缓漂移(周期~50s)。
 *
 * 复用：hash21/noise/fbm 与 HorizonShader 同源；顶点着色器共用 ShaderLibrary.SHARED_VERTEX_SHADER；
 * uniform 约定与其它场景一致。注册 sceneId="aurapulse"。
 *
 * 天花板：fbm 3 次(4 octaves=12 noise) + 25 hash 微粒；弱 GPU 由 CosmicBackgroundView 探针自动降半分辨率 FBO；
 * 升级路径：fbm octaves 4→3(-3 noise) 或微粒 5x5→4x4。
 */
object AuraPulseShader {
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
float fbm(vec2 p){ float v=0.0,a=0.5; for(int i=0;i<4;i++){ v+=a*noise(p); p*=2.0; a*=0.5; } return v; }

void main(){
  vec2 p = (gl_FragCoord.xy - 0.5*uResolution)/uResolution.y;
  float t = uTime;
  float beat = uBeat;
  float play = mix(0.35, 1.0, uPlaying);
  // 核心极缓漂移(周期~50s)，环/光束基于此辐射
  vec2 pc = p - vec2(sin(t*0.12)*0.04, cos(t*0.09)*0.03);
  float r = length(pc);
  float ang = atan(pc.y, pc.x);
  vec3 col = vec3(0.0);

  // 深色舞池背景：垂直渐变 + uSecondary 环境 + fbm 雾气
  col = mix(uSecondary*0.05+vec3(0.015,0.010,0.030), vec3(0.005,0.006,0.012), smoothstep(-0.8,0.8,p.y));
  col += (uPrimary-vec3(0.40))*0.03;
  float haze = fbm(p*1.5+vec2(t*0.02*play,0.0));
  col += uSecondary*0.04*smoothstep(0.40,0.90,haze);

  // 中央能量核心(随节拍呼吸)：不透明圆盘 + 内外辉光
  float coreR = 0.07 + beat*0.035;
  float core = smoothstep(coreR, coreR-0.008, r);
  col = mix(col, uHighlight, core);
  col += uHighlight * exp(-r*9.0) * (0.40+beat*0.60)*0.35;
  col += uPrimary * exp(-r*3.5) * (0.20+beat*0.30)*0.25;

  // 5 圈扩张同心脉冲环(低频声压波)：随时间向外扩张 + 距离淡出 + 节拍增速
  for(int k=0;k<5;k++){
    float fk = float(k);
    float rr = mod(t*0.22*play + fk*0.20 + beat*0.05, 1.0) * 1.45;
    float ring = smoothstep(0.012, 0.0, abs(r-rr));
    float fade = (1.0 - rr/1.45);
    col += mix(uPrimary, uHighlight, 0.20) * ring * fade * (0.35+beat*0.45);
  }

  // 6 道旋转体积光束(俱乐部 moving head 扫光)：径向 sin 6 瓣 + fbm 尘埃体积调制
  float ba = ang + t*0.18*play;
  float beam = pow(max(0.0, 0.5+0.5*sin(ba*6.0)), 10.0);
  float beamFade = smoothstep(1.35, 0.18, r) * smoothstep(0.06, 0.16, r);   // 不在核心处、边缘淡出
  float dust = fbm(p*3.0+vec2(t*0.05*play, -t*0.03*play));
  col += mix(uPrimary, uHighlight, 0.35) * beam * beamFade * (0.30+beat*0.50) * (0.50+0.50*dust);

  // 尘埃微粒场(hash 5x5=25)：缓降 + 横摆，光束内更亮(大气纵深)
  vec3 dustCol = mix(uHighlight, uPrimary, 0.30);
  for(int i=0;i<5;i++){
    for(int j=0;j<5;j++){
      vec2 cell = vec2(float(i),float(j));
      float h1=hash21(cell+0.13), h2=hash21(cell+2.71), h3=hash21(cell+5.37);
      float py = (0.70+h3*0.50) - mod(t*(0.03+h2*0.05)*play+h1*5.0, 2.4);
      if(py>-0.70 && py<0.70){
        float px = (h1-0.50)*2.2 + sin(t*(0.40+h2)+h3*6.28)*0.03;
        float d = smoothstep(0.004, 0.0, length(p-vec2(px,py)));
        float lit = beam * beamFade;
        col += dustCol * d * (0.20+lit*1.50+beat*0.20);
      }
    }
  }

  col *= smoothstep(1.45, 0.25, length(p));
  gl_FragColor = vec4(col, 1.0);
}
"""
}
