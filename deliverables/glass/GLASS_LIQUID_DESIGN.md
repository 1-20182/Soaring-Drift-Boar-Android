# 液态玻璃视觉系统 · 架构设计与性能报告

> 配套：`GLASS_ANALYSIS.md`（重构前基线）。
> 本文件记录重构后统一 Liquid Glass 系统的架构、Shader、Compose 装配、统一组件库与性能预算。
> 状态标记：`✔` = 已合入 & Kotlin 编译通过；`⚡` = 需真机验证（设备 A）。

---

## 1. 统一 Glass Design System（第二步）

**纪律：全项目唯一玻璃令牌来源 = `GlassSystem`（`glass/liquid/gs/GlassLevel.kt`）。禁止任何页面单独定义玻璃参数。**

三级阶梯，一级一个"载体 + 可读性"意图：

| 级别 | 载体 | blur | tintα | 折射 | 内辉光 | 边缘聚光 | 噪声 |
|------|------|:---:|:---:|:---:|:---:|:---:|:---:|
| `LEVEL_1` 装饰态 | 顶栏 / Tab 栏 / 悬浮键 | 18dp | 0.16 | 0.45 | 0.20 | 0.60 | 0.20 |
| `LEVEL_2` 内容态 | MiniPlayer / 底部 Bar / 浮层面板 | 22dp | 0.34 | 0.55 | 0.30 | 0.75 | 0.28 |
| `LEVEL_3` 模态态 | Dialog / 抽屉 / 大面板 | 30dp | 0.62 | 0.35 | 0.18 | 0.55 | 0.20 |

预算（统一在此收紧，业务不写 if）：
- `MAX_CONCURRENT_GLASS = 6` —— 同屏真模糊玻璃上限（沿用 Haze 预算）。
- `MAX_CONCURRENT_SHADERS = 3` —— 同屏 AGSL 像素着色器上限；满额后新玻璃自动退回 Canvas 兜底。
- `PulseScaleAmplitude = 0.006`（呼吸 scale，±0.6%，可感知不干扰）；`IdleBreathMs = 5200`。

## 2. 七层渲染管线（第四步）

每个玻璃面由 `gsLiquid`（`glass/liquid/gs/LayeredGlass.kt`）统一合成，七层一次 draw：

1. **Blur 层** —— Haze（`KTGlassSurface.kt` 内 hazeChild），真背景模糊；FLAT 档归零。
2. **Tint 层** —— 冷白渐变体色（`tintAlpha`）。
3. **Refraction 层** —— AGSL 边缘透镜位移（见 §3）。
4. **Specular 层** —— 跟手 + 呼吸驱动动态高光。
5. **Inner Glow 层** —— 中央辉光，色可传封面融合色。
6. **Edge Light 层** —— 边缘聚光（水滴"水帘"，比中心亮，左上光源渐落，**非纯白描边**）。
7. **Noise 层** —— visionOS 级屏幕材质噪点，去塑料感。

层 3–7 在 AGSL（GPU）内完成；AGSL 不可用时，`LayeredGlass` 以 Canvas 兜底层 4/5/6（边缘渐变 + 高光 + 辉光），层 7 噪声降级丢失（可接受）。

## 3. Shader：AGSL 液态着色器（第六/七/十一/十二步）

`glass/liquid/gs/GlassShaders.kt` ⇒ `android.graphics.RuntimeShader`（API 33+，GPU 片段着色器）。

- **真实采样**：`setInputShader("image", BitmapShader(backdrop))` 把 `LocalGlassBackdrop.blurSmall` 喂进 shader，折射直接采样背景位图（水滴/玻璃球/液态胶体的"证据"，非固定半透明色）。
- **折射**：`edgeWt = 1 - smoothstep(0,90,edgeProx)` 边缘权重 × `refrAmt*0.045`，把采样点朝透镜中心弯折 —— 克制。
- **边缘聚光**：`mix(c.rgb, 1.0, light*edgeAmt*0.55)`，越靠边越亮。
- **动态高光**：`exp(-dist²/σ²)` 椭圆高斯，`specPos` 跟随手指（`detectTapGestures`/`detectDragGestures`）。
- **噪声**：`hash21` 白噪 `× noiseAmt`。
- **呼吸**：`c.rgb *= 1.0 + pulse`，pulse 来自 `GlassClock`。
- **降级**：API<33 / 无背景 / 编译失败 → `create()` 返回 null → Canvas 兜底，不影响已有浮层。

**封面玻璃融合（第十步）**：`gsLiquid(fusionColor=…)` 已支持把封面主色注入 `glowColor` uniform。⚡ 接线：由 MiniPlayer / Player 提取 `Palette` 主色传参（当前默认用样式 `glowColorBase`，融合为可选增强）。

## 4. 音乐驱动玻璃（第九步）

`glass/liquid/gs/GlassPulse.kt` ⇒ 全局 `GlassClock`（`pulse`/`now` 双 snapshot 状态）。

- 根节点 `ProvideLiquidGlass { … }` 包壳（`GlassHomeActivity` 已接入），内部 `withFrameNanos` 驱动。
- `FeedGlassMusic(energy)` 订阅 `MusicVisualizerEngine.energy`：有音乐 ↔ 随能量起伏；无音乐 `≈ -1` → 自动回落 5.2s 慢正弦呼吸。
- 幅度集中在 `GlassSystem.PulseScaleAmplitude = 0.6%`，`breathing` 仅在真模糊档（FULL/FROSTED）开启，FLAT 不逐帧动 —— 省电省 GPU。

## 5. 统一组件库（第十四步）

**唯一入口 = `KTGlassSurface`（`glass/liquid/kt/KTGlassSurface.kt`）**，已整合 Haze 模糊 + `gsLiquid` 液态层。

| 需求组件 | 对应 | 状态 |
|------|------|------|
| GlassCard / GlassFloat / GlassPanel | 既有 `GlassSurface.kt`（内容卡，shimmer 卡）| ✔ 保留（重型折射留给浮层，不铺到每张内容卡）|
| GlassBottomBar / MiniPlayer / 顶栏 / FAB | `KTGlassSurface` 浮层族 | ✔ 已走液态管线 |
| GlassDialog / 抽屉 / 大面板 | `KTGlassSurface(level=LEVEL_3)` | ✔ 通道就绪 |
| GlassButton / GlassCapsule | `KTGlassCapsule` | ✔ |

统一纪律：浮层一律 `KTGlassSurface` + `GlassSystem` 取档；内容卡保留轻量 shimmer；同屏 AGSL 着色器由 `ShaderBudget`（3 席）闸门控制。

## 6. 性能预算（第十三步）

目标 60FPS 稳定 / 高端 120FPS。预算与对策：

- **Overdraw**：玻璃折射/高光/辉光/噪声全在单次 AGSL `drawRect`，非多层叠加；Canvas 兜底也仅一次 `drawRoundRect`/`drawCircle`。
- **GPU Load**：背景位图先 `downsampleForShader(720)` 压采样带宽；每个 shader 复用缓存 `Paint`（`paintFor` 已改 lazy 复用，杜绝每帧 new）。
- **Shader 成本**：单 fragment shader ~8 项轻运算（SDF + 三次 exp + 一次 hash）；`ShaderBudget` 同屏 ≤3。
- **重组**：玻璃只读 `GlassClock` snapshot / 局部触摸 state → 仅重绘 `drawBehind` 绘制层，不重排子树；滚动时 `LocalGlassShimmerFrozen` 冻结动画。
- **Idle**：不播放不滚动时 `pulse=0`、`time=0`，只读 snapshot → 该层静止不重绘；FLAT 档完全不逐帧。

**已知折中**（诚实记录）：
- AGSL 仅 API 33+；更低设备走 Canvas 兜底（无折射/噪声，仅边缘+高光+辉光）。
- `ProvideGlassClock` 常驻单帧循环：真模糊设备上呼吸玻璃会保持逐帧重绘，换取"活着"的生命感 —— `MAX_CONCURRENT_SHADERS=3` 是主刹车。
- 封面融合仅管线就绪，未在 Player 接线（减少改动面；按需接入）。

## 7. 验收对照

- 【漂浮玻璃 / 空间深度】✔ 折射 + 边缘聚光 + 双层阴影 + 跟手高光。
- 【苹果级但保留音乐特色】✔ 冷白玻璃体 + 封面辉光（接线后）+ 音乐呼吸。
- 【会呼吸、会反光、会跟手】✔ GlassClock 呼吸 + 触摸跟手高光。

⚡ 全部视觉效果须在设备 A 实测确认（合成上屏问题在 MIUI 自绘 View 上反复出现，着色器路径需真机验证）。