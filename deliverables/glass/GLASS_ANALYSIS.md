# GLASS_ANALYSIS — 液态玻璃视觉系统现状审计

> 生成：2026-09-21 · 目标：全项目 **液态玻璃（Liquid Glass）** 视觉系统重构前的现状基线。
> 结论先行：当前实现是**「分层磨砂玻璃 + 预算闸门」**，已具备 Haze 真背景模糊与设备三级分级，但**缺少 Apple Liquid Glass 的五个核心要素：真实折射、跟手动态高光、液态形变、音乐呼吸、背景取色融合**。本文逐项给出差距与改造点。

---

## 1. 当前实现方式（组件地图）

玻璃相关组件分布在 **View 体系** 与 **Compose 体系** 两套并行实现：

### Compose 体系（主壳 GlassHomeActivity，当前主力）
| 组件 | 文件:行 | 作用 | 实现方式 |
|------|---------|------|----------|
| `GlassBackdrop` | `glass/GlassBackdrop.kt` | 生成背景三件套（清晰 / 6px / 40px） | 纯 Kotlin Canvas 绘制渐变光斑 + 锐利细节层，3 次 box-blur |
| `rememberGlassBackdrop` / `LocalGlassBackdrop` | `glass/GlassTheme.kt:25,102` | 缓存并注入背景位图 | CompositionLocal |
| `KTGlassSurface` | `glass/liquid/KTGlassSurface.kt:126` | **统一浮层玻璃组件（顶栏/迷你条/底栏/汉堡/悬浮键）** | Haze `hazeChild` 真模糊，或低端纯色回退 |
| `LiquidGlassTokens` | `glass/liquid/LiquidGlassTokens.kt` | 浮层令牌（blur/sat/tint/highlight/elevation/border/noise） | data class 两变体 Regular/Clear |
| `GlassBudget` | `KTGlassSurface.kt:40` | 同屏玻璃数量闸门（5 个上限） | AtomicInteger |
| `DeviceCapability` / `GlassTier` | `glass/liquid/DeviceCapability.kt` | 设备三级分级 FULL/FROSTED/FLAT | RAM+API+无障碍检测 |
| `GlassCard/GlassFloat/GlassSurface` | `glass/GlassSurface.kt:84,119,148,183` | 内容卡/列表行玻璃 | Canvas 取样背景位图 + 折射环带/柔光晕/内壁阴影/rim/流光 |
| 卡片级流光 | `GlassTokens` | 边缘虹彩 + 镜面扫光（5.2s 周期） | Canvas 每帧 |

### View 体系（旧皮肤，部分仍在使用）
| 组件 | 文件:行 | 作用 |
|------|---------|------|
| `LgaGlassContainer` | `ui/view/lga/LgaGlassContainer.kt:25` | v13 玻璃卡 FrameLayout 容器，半透明白底 + 双层 hairline |
| `LgaAuroraBackgroundView` | `ui/view/lga/` | 极光自绘背景 |
| GL Shader 背景视图 | `ui/view/gl/*.kt`（20+ 个 Shader） | 视频/Canvas 动态背景 |

---

## 2. Blur 实现方式

- **主路径（API 31+）**：`dev.chrisbanes.haze:haze-android:0.6.2`。
  - 背景 Image 在 `GlassHomeActivity.kt:396` 用 `.ktGlassSource(liquidGlass)` 标记为采样源；
  - 浮层 `KTGlassSurface` 用 `hazeChild(state, shape, style)` 对该源做 **RenderEffect 真背景模糊**（GPU）。
  - 采样源只有 **1 个**（整屏背景位图），所有玻璃浮层共享，这正是预算闸门成立的物理前提。
- **降级路径（< API31 / 低端）**：`GlassTier.FLAT` 走 `background(tint)` + 边缘 `border`，零离屏、零捕获。
- **背景位图自身**：`GlassBackdrop.blur()` 用纯 Kotlin box-blur（降采样→模糊→放大），生成 6px/40px 两档供内容卡/浮层取样。

### 关于 AGSL RuntimeShader
- 当前**完全没有**使用 AGSL（`android.graphics.RuntimeShader`，API 33+）。
- 当前所有"折射/流光/高光"效果都在 **Canvas（CPU→GPU）** 逐帧绘制，非像素着色器。

---

## 3. 性能问题

| 代号 | 问题 | 根因 | 现状 |
|------|------|------|------|
| P1 | 内容卡每帧 Canvas 重绘 | 折射环带/柔光晕/rim/流光逐卡逐帧 drawImage 背景 | 已靠 **V27/V28 滚动简化路径**（滚动期降级为半透明白片）压帧率，是**牺牲观感换性能** |
| P2 | 多层 Blur 叠加风险 | `GlassBackdrop` 已有 3 份模糊 + Haze 又对同一背景再模糊 | 已用 `GlassBudget(5)` 限制并发玻璃数 |
| P3 | 实时 Bitmap 处理 | `GlassBackdrop.build()` 全尺寸位图 + 3 次 box-blur 在 IO 线程 | 靠 `GlassBackdropCache` 预热 + 32MB 位图 LRU 缓解 |
| P4 | 卡片级软阴影重栅格化 | `shadow(elevation)` 随卡片滚动每帧重算 | V28c 滚动期去掉玻璃卡软阴影 |
| P5 | AGSL/Shader 预算 | 无 AGSL，Shader 负载=N/A | 引入 AGSL 后须显式预算（见重构方案） |

**关键结论**：项目的性能焦虑集中在**内容卡（GlassHomeScreen/GlassSurface 主滚动物）**，滚动物上绝不能新增每帧昂贵路径；**浮层（顶栏/迷你条/底栏）** 数量极少（≤5）且多为静态/半静态，是承载「液态玻璃高渲染成本」的**安全区**。

---

## 4. 视觉问题（相对 Apple Liquid Glass）

Apple Liquid Glass / visionOS / iOS Control Center / Dynamic Island 的核心视觉特征与现状对照：

| Apple 特征 | 直觉描述 | 现状 | 差距 |
|-----------|---------|------|------|
| **真实折射** | 背景穿过玻璃时边缘朝透镜方向弯曲，像水滴 | 只有模糊 + 平铺 tint，无像素位移 | ❌ 无 |
| **液面边缘聚光** | 边缘比中心亮，一圈「水帘/内缩弧线」，有表面张力感 | 用 `border` 硬描边或内容卡 rim 带 | ⚠️ 部分（内容是硬码多边形，非圆角 SDF 聚光） |
| **跟手动态高光** | 手指移动、玻璃随视角倾斜，高光点跟随 | 只有固定 5.2s 扫光 | ❌ 无跟手 |
| **液态形变** | 拖动/展开时圆角与表面像液体一样拉长变形，非生硬缩放 | `PressScale` 缩放 + `graphicsLayer` 位移 | ❌ 无形变 |
| **音乐呼吸** | 播放时玻璃有 <1% 的呼吸感 | 内容卡 Canvas 是固定的 | ❌ 无 |
| **背景取色融合** | 玻璃色调来自被它盖住的封面/背景主色 | 固定冷白 TintColor | ❌ 无（Palette 依赖已装未用） |
| **深度/分层** | 模糊层/色相层/折射层/高光层/焕光层/边缘光/噪点层 垂直堆叠 | Haze 单次模糊 + 一次 tint + 一次边界 | ❌ 无 7 层 |
| **噪点（高级屏幕材质）** | visionOS 细颗粒，消除塑料感 | Haze noiseFactor 仅 0.08–0.12 | ⚠️ 极弱，且真机几乎不可见 |
| **渐变高光（非白描边）** | 顶部左上亮→右下暗，非纯白线 | `border` 硬白边（已多次柔化） | ⚠️ 部分 |

### 系统性差距
1. **没有统一的 Glass System**：每页/每组件各自实现（现有 `KTGlassSurface`、`GlassSurface`、`LgaGlassContainer` 三套并存），无 GlassLevel1/2/3 分级、无统一 7 层渲染管线。
2. **没有渲染优先级纪律**：「玻璃是调料不是主菜」已写在 LiquidGlassTokens 注释里，但内容卡仍套重玻璃，与浮层抢预算。
3. **没有背景实时采样通道**：玻璃只能采样「静态背景位图」，无法反映滚动中的内容（内容卡之间不互相折射）。
4. **无 Shader 预算管理**：一旦引入 AGSL，缺少「每设备/每帧允许的 shader 数」。

---

## 5. 与 Apple Liquid Glass 的具体差距 & 改造方向

| # | 建议方向 | 落脚层 | 风险 |
|---|---------|--------|------|
| 1 | 内容卡**退出玻璃竞争**，回归轻量平面 | GlassSurface/GlassHomeScreen | 中（影响大但结果更高级） |
| 2 | **统一浮层走 7 层管线**：Haze 模糊 + tint + 折射 + 跟手高光 + 内辉光 + 边缘聚光 + 噪点 | KTGlassSurface | 低（浮层<5，是安全区） |
| 3 | **AGSL 像素着色器**（API33+，FULL 档）承担折射/边缘光/镜面高光/噪点，GPU 化 | 新 gs 包 | 中（需防 shader 编译失败 + 帧驱动） |
| 4 | **背景呼吸/流动**：背景位图加慢速位移+缩放+色温漂移 | GlassHomeActivity 背景 Image | 低 |
| 5 | **跟手高光**：pointerInput 捕获 → 阻尼跟随 specular 位置 | 新 gs 包 | 低 |
| 6 | **音乐呼吸**：接 MusicVisualizerEngine.energy，做 ±1% scale/glow 调制 | 新 gs 包 `ProvideGlassClock` | 低 |
| 7 | **封面融合**：Player/迷你条用 Palette 主色染玻璃 tint + 辉光 | 新 gs 包 fusionColor | 中（需异步取色） |
| 8 | **GPU 预算扩展**：新增 AGSL shader 预算（区别于 Haze 预算） | gs 包 | 低 |

> 注：内容卡（P1）是既有性能主战场（V27/V28 已做大量滚动简化），本轮**不触碰**，聚焦浮层 + 背景这「安全区」，把液态玻璃做到位。

---

*配套重构实现见后续交付：`glass/liquid/gs/` 新包（GlassLevel / LayeredGlass / GlassShaders / GlassPulse / 组件库），以及 `KTGlassSurface` 增强与 `GlassHomeActivity` 接线。*