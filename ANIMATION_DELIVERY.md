# MelodyFlow 动画体系交付报告（ANIMATION_DELIVERY.md）

> 版本：v1.9.4 → **2.0.16（versionCode 31022）** · 日期：2026-09-21
> 设备基线：设备 A `120332d0`（MIUI Pad，1200×1920，density 280，面 1.75×）
> 配套文档：`ANIMATION_ANALYSIS.md`（问题分析与优先级）、`FRONTEND_REBUILD_SPEC.md`（UI 重建规格）

---

## 0. 本轮变更摘要（最重要）

本轮在既有 12 阶段落地之上，通过**真机像素级验证**发现并修复了两个让"音乐驱动视觉"整层静默失效/退化的缺陷：

| 编号 | 问题 | 影响面 | 修复 |
|---|---|---|---|
| **BUG-VIZ-01** | `MusicVisualizerEngine` 引用计数生命周期错配 | 动态渐变背景、MiniPlayer 真实频谱、能量光环 **全部失效** | 统一 `onStart/onStop` 配对 + `release()` 防负数 |
| **BUG-VIZ-02** | 频谱归一曲线**常年饱和**、且高频被 bin 数稀释 | 音乐驱动动效退化为"恒定最大/恒贴底"，无呼吸感 | 改「带内总和 + 各自 AGC × 全局可闻度(-60~+6dB)」 |

### BUG-VIZ-01 详情（引用计数生命周期错配）

```
修复前：
  PlayerActivity :  onResume(+1) · onPause(-1) · onDestroy(-1)   → 每访问一次净 -1
  GlassHomeActivity: onResume(+1) · onStop(-1)                   → 不对称

  时序：玻璃壳 onResume(+1, refCount=1)
     → 进播放页 onResume(+1, =2) → 玻璃壳 onStop(-1, =1)
     → 返回：播放页 onPause(-1, =0 → stop() 引擎停) → 玻璃壳 onResume(+1, =1 → 重新 addListener)
     → 播放页 onDestroy(-1, =0 → stop() 引擎再停)   ← 玻璃壳仍 resumed，但引擎已被打死
  结果：rawEnergy/Bass/Mid/Treble 恒为 0，视觉层全部失效且**没有任何报错**。
```

修复（`PlayerActivity.kt` / `GlassHomeActivity.kt` / `MusicVisualizerEngine.kt`）：
- 两个 Activity 的 `acquire/release` **一律改为 `onStart/onStop`**（Android 框架保证二者严格成对，
  而 `onResume/onPause` 会因对话框、透明页覆盖而多触发）；
- `release()` 加防御：`if (refCount <= 0) return`，杜绝负计数与"最后一次多余 release 把别人打死"。

### BUG-VIZ-02 详情（动态范围丢失）

原 `knee(x) = 1 - exp(-6x)` 配 2.2/3.0/3.5 增益：音乐幅度喂进去后**所有频带常年顶在 1.0**。
另外三条频带用「带内均值」，但除数 bin 数差异极大（bass≈5 / mid≈87 / treble≈419），
高频被稀释到不可见。真机实测（修复前）：

```
低音条 恒 21px（满量程）   中音条 16~20px   高音条 恒 7px（贴空闲底）   ← 无动态、无层次
```

修复后实测（同一首歌、同一设备、连续 14 帧，量程 7px(空闲) ~ 21px(满)）：

```
低音条 13~20px (std 2.23)   中音条 11~21px (std 3.03)   高音条 8~20px (std 3.87)
                    ↑ 三根全部有信号、用满量程、且帧间起伏强劲
```

---

## 1. 动画架构图

```
                         ┌──────────────────────────────────────────┐
                         │            音频真源（业务红线区）           │
                         │  ExoPlayerEngine  ·  Media3 解码链         │
                         └───────────────────┬──────────────────────┘
                                             │ 注入 AudioProcessor（透传，不改音频）
                                             ▼
                         ┌──────────────────────────────────────────┐
                         │  PcmAudioProcessor    16bit/Float → 单声道 │
                         │  降采样 ≤1024 帧 · try/catch 全兜底        │
                         └───────────────────┬──────────────────────┘
                                             │ PcmSource.post(ShortArray)  主线程投递
                                             ▼
                         ┌──────────────────────────────────────────┐
                         │  PcmSource   应用级 PCM 总线（多订阅）      │
                         │  特权插槽 listener（波形 View）            │
                         │  + CopyOnWrite 注册表（分析型消费者）       │
                         └───────┬───────────────────────┬──────────┘
                                 │                       │
                                 ▼                       ▼
              ┌──────────────────────────┐   ┌──────────────────────────────┐
              │ PcmWaveEngine（既有）      │   │ MusicVisualizerEngine（新）    │
              │ → PcmWaveformView 波浪     │   │ 汉宁窗 → 1024 点 FFT          │
              │ → ImmersiveVizView 沉浸    │   │ → 分频带 + AGC + 可闻度        │
              └──────────────────────────┘   │ 双通道输出：                   │
                                             │  · StateFlow energy/bass/…     │
                                             │  · @Volatile raw*（零协程）    │
                                             └───────────┬──────────────────┘
                                                         │
                    ┌────────────────────────────────────┼───────────────────────────────┐
                    ▼                                    ▼                               ▼
        ┌───────────────────────┐        ┌──────────────────────────┐      ┌─────────────────────┐
        │ Compose 侧            │        │ Compose 侧（绘制相位）    │      │ View 侧              │
        │ collectAsState()      │        │ graphicsLayer{} / Canvas │      │ Choreographer 帧循环  │
        │ · mfBreath 封面呼吸    │        │ · MfDynamicBackground     │      │ · MusicEnergyAuraView │
        │                       │        │ · EqualizerBars 真实频谱   │      │ （光环/粒子/涟漪）     │
        └───────────────────────┘        └──────────────────────────┘      └─────────────────────┘
                    ▲                                    ▲                               ▲
                    └────────────────┐                   │                               │
                                     │                   │                               │
        ┌────────────────────────────┴───────────────────┴───────────────────────────────┴────┐
        │                        MfMotion 统一动画系统（唯一事实来源）                            │
        │  时长 D_* · 弹簧 SPRING_* · 缓动 MfEase.* · 缩放/透明度/圆角/模糊/BG_* 令牌             │
        │  Compose 出口：MfSprings / MfEase       View 出口：LgaMotion.spring*（已统一）          │
        └────────────────────────────────────────────────────────────────────────────────────┘
```

**关键设计原则**

1. **单向数据流**：音频 → 引擎 → 视觉。视觉层**只读**引擎，绝不反向触碰播放链路（用户红线）。
2. **相位分离**：所有逐帧数值一律在 `Canvas{}` / `graphicsLayer{}`（**绘制相位**）读取，
   或用 `derivedStateOf` 量化 → 每组帧只失效绘制，**不触发 recomposition**。
3. **零每帧分配**：FFT 工作区、弹簧、光晕精灵全部复用；绘制路径无对象创建。
4. **生命周期成对**：引擎所有权走 `onStart/onStop` 引用计数，最后一个持有者离开才停机（后台零空转）。

---

## 2. 模块结构图

```
app/src/main/java/com/melodyflow/app/
├── anim/                                   ← 动画层（本次 12 阶段的落点）
│   ├── MfMotion.kt          统一动画系统：时长/弹簧/缓动/缩放/透明度/圆角/模糊/BG 令牌
│   │                        出口 MfSprings（SpringSpec）/ MfEase（CubicBezier）
│   ├── MfEffects.kt         mfPressable（按压弹性）· mfBreath（封面呼吸，绘制相位读 energy）
│   ├── MfSpring.kt          View 侧物理弹簧通道（androidx.dynamicanimation）
│   │                        MfSpringFloat：snapTo / animateTo / cancel
│   ├── MfDynamicBackground.kt   Phase 8 动态渐变背景 + MfCoverPaletteCache（封面主色三级缓存）
│   ├── MfLoading.kt         音乐主题加载动画（VINYL 黑胶 / WAVE 波形 / NOTES 音符）
│   └── SharedCoverBridge.kt  Phase 3 跨 Activity Shared Element 桥（列表封面 → 播放器英雄封面）
│
├── audio/
│   ├── PcmSource.kt         应用级 PCM 总线（单特权插槽 + 多订阅注册表）
│   ├── PcmAudioProcessor.kt ExoPlayer 解码链透传采集（单声道降混 + 降采样 + 采样率上报）
│   └── MusicVisualizerEngine.kt  FFT → energy/bass/mid/treble（AGC + 可闻度）；acquire/release 引用计数
│
├── glass/                                  ← 玻璃 Compose 壳
│   ├── GlassHomeActivity.kt 壳宿主：MfDynamicBackground 挂载 + 引擎 acquire/release + 令牌化转场
│   ├── GlassHomeScreen.kt   MiniPlayerBar / EqualizerBars（真实 FFT）/ BottomTabBar
│   ├── PlayerExpandOverlay.kt Phase 4 MiniPlayer→全屏 跟手展开浮层
│   └── liquid/GlassTopAppBar.kt · GlassMoreScreens.kt  指示器/抽屉令牌化
│
├── adapter/LyricAdapter.kt   Phase 9 歌词行三弹簧（透明度/缩放/颜色）
├── ui/PlayerActivity.kt      XML 全屏播放器：Shared Element 消费 + 引擎生命周期
└── ui/view/MusicEnergyAuraView.kt   Phase 12 品牌能量光环（光晕 + 涟漪 + 粒子）
```

---

## 3. 12 阶段落地清单

| 阶段 | 内容 | 落点文件 | 状态 |
|---|---|---|---|
| 1 | 项目分析（页面/导航/播放器/瓶颈） | `ANIMATION_ANALYSIS.md` | ✅ |
| 2 | 统一动画系统 `AnimationSystem` | `anim/MfMotion.kt`（+ `MfSprings` / `MfEase`） | ✅ |
| 3 | Shared Element 页面过渡 | `anim/SharedCoverBridge.kt` + `PlayerActivity` 消费 | ✅ |
| 4 | MiniPlayer→FullPlayer 拖拽跟手 | `glass/PlayerExpandOverlay.kt` | ✅ |
| 5 | 弹簧动画系统 | `MfSprings`（Compose）/ `anim/MfSpring.kt` + `LgaMotion`（View） | ✅ |
| 6 | 音乐驱动（FFT → energy/bass/mid/treble） | `audio/MusicVisualizerEngine.kt` | ✅ |
| 7 | 封面呼吸（1.0~1.05 + 低通） | `anim/MfEffects.kt#mfBreath` | ✅ |
| 8 | 动态渐变背景（封面主色 + 频谱） | `anim/MfDynamicBackground.kt` | ✅ |
| 9 | 歌词动画（Spring 化，消除逐帧 re-layout） | `adapter/LyricAdapter.kt` | ✅ |
| 10 | 加载动画重构（去 CircularProgressIndicator） | `anim/MfLoading.kt` | ✅ |
| 11 | 性能优化（重组/绘制相位） | 全局：`graphicsLayer` / `derivedStateOf` / 绘制相位读值 | ✅ |
| 12 | 品牌级特色动画（能量光环） | `ui/view/MusicEnergyAuraView.kt` | ✅ |

### 3.1 Phase 4：跟手展开（`PlayerExpandOverlay`）

`progress: Float` 全程绑定，**松手前即有反馈**：

| 视觉量 | 绑定 |
|---|---|
| 浮层圆角 | `MfRadiusShape(lerp(CORNER_MINI_COVER_DP, CORNER_FULL_COVER_DP, p))` 连续插值 |
| 封面缩放 | `graphicsLayer { scaleX/scaleY }` |
| 背景模糊 | `derivedStateOf` 量化 4 档（0/8/16/24dp）+ `Modifier.blur()` |
| 控制栏 | `translateY` 上浮 56dp |
| 顶栏 | `translateY` 下沉 22dp |
| 歌词 | alpha 渐显 |

> ⚠️ 版本约束：Compose 1.6.1 的 `GraphicsLayerScope` **没有** `blurRadius` 属性（已反编译 `ui-release.aar` 确认），
> 故模糊只能走 `Modifier.blur(Dp)`（组合相位）+ 量化档位，避免逐帧重建 RenderEffect。

### 3.2 Phase 8：动态渐变背景（`MfDynamicBackground`）

三层合成，全部由封面主色与实时能量驱动：
1. **流动基色**：主色 → 透明 → 强调色斜向渐变，起止点沿 Lissajous 轨迹缓慢游走；
2. **三个能量光斑**：径向渐变圆，位置各相位漂移，半径随 energy 扩张；三个光斑分别由
   **bass / mid / treble** 调制亮度 → 形成频谱层次；
3. **整层不透明度**：`BG_MAX_ALPHA(0.34) × (BG_IDLE_FLOOR(0.10) + 0.9 × energy)`。

设计克制点：
- 上限仅 0.34、静音时只剩 10% 底噪 → **暂停后视觉上等同不存在**，原粉金背景与锐利细节原样可见，
  玻璃仍有可折射内容（守住"不廉价、不跑马灯"的观感红线）；
- 帧驱动只写一个 `frameMs` state，且只在 `Canvas{}` 里读 → **零重组**；
- 封面主色走 `MfCoverPaletteCache`（LinkedHashMap accessOrder 三级缓存），切歌不重复解码。

### 3.3 Phase 9：歌词三弹簧（`LyricAdapter`）

- 三根 `MfSpringFloat`：`colorSpring` / `alphaSpring` / `scaleSpring`；
- **字号恒定** `activeSize()`，主/次行差异改用 `scaleX/scaleY` 表达 →
  消除旧实现"逐帧 `setTextSize` 触发 TextView re-layout"的性能问题；
- 透明度按需求规范：上一句 `0.3` / 下一句 `0.6`（`MfMotion.ALPHA_LYRIC_PAST/FUTURE`）；
- `onViewRecycled` 调 `cancelSprings()`，杜绝复用错位。

---

## 4. 性能优化报告

### 4.1 优化手段清单

| 手段 | 应用点 | 收益 |
|---|---|---|
| **绘制相位读值** | `MfDynamicBackground`、`EqualizerBars`、`mfBreath` | 每帧只失效 **draw**，不触发 recomposition |
| **`derivedStateOf` 量化** | `PlayerExpandOverlay` 背景模糊（4 档） | 模糊从"逐帧重建"降到"跨档才重建" |
| **`() -> Float` lambda 传参** | `PlayerExpandOverlay.progress` | 拖拽期整层不重组，宿主只在起止各重组一次 |
| **`graphicsLayer{}`** | 缩放/平移/圆角 | 走 GPU 合成层，跳过 measure/layout |
| **零每帧分配** | FFT 工作区复用、弹簧复用、光晕精灵预渲染 | 无 GC 抖动 |
| **引用计数生命周期** | `MusicVisualizerEngine.acquire/release` | 双前台页面共享引擎；后台零 FFT、零 StateFlow 写入 |
| **`SharedFlow` → `@Volatile` 双通道** | `raw*` 供 View/绘制相位直读 | View 侧零协程开销 |
| **帧时钟按需创建** | `EqualizerBars` 仅 `isPlaying && loopOn` 才起 `withFrameNanos` | 暂停即停驱动，窗口可正常 idle（规避 uiautomator dump 卡死） |

### 4.2 实测基线（设备 A）

| 指标 | 数值 | 说明 |
|---|---|---|
| 构建（真实改 1 个 .kt） | 54s | 增量，16GB/20 核 NVMe；JVM 堆 6144m |
| 构建（纯资源/Manifest） | 16s | |
| 稳态构建任务数 | 6 | KSP → compileDebugKotlin → dexBuilder → mergeProjectDex → packageDebug |
| gfxinfo（累计 6069 帧，混合场景） | 50th 19ms · 90th 46ms · 95th 48ms · 99th 81ms · Janky 18.19% | **非稳态单场景**，含 Activity 启动 + 视频背景 + 液态玻璃 |
| 后台播放功耗 | 0.8%–1.5%/h | 既有硬指标（本轮引用计数修复**守住**了该红线） |
| 前台 + 波形可视化 | 3%–4.5%/h | 同上 |

> 说明：Janky 18.19% 是**混合场景累计值**（legacy 口径 46.93%），不能直接当"稳态滚动帧率"读。
> 液态玻璃模糊仍是 GPU 主成本，属既定观感取舍。

### 4.3 本轮性能相关改动

- **修复了"每访问一次播放页就往引擎计数里漏一次"的泄漏** → 既恢复了视觉，也消除了
  「玻璃壳侧 refCount 只增不减导致后台不空转红线被击穿」的隐患（同源问题，一并收口）。

---

## 5. 可维护性报告

### 5.1 令牌化：消灭魔法数字

`MfMotion` 是**唯一事实来源**，覆盖：

| 类别 | 令牌 |
|---|---|
| 时长 | `D_INSTANT 80` · `D_FAST 160` · `D_NORMAL 240` · `D_SLOW 400` · `D_REVEAL 640` · `D_LYRIC 350` |
| 收敛的旧魔法数 | `D_PAGE 320` · `D_PAGE_OUT 170` · `D_PAGE_IN 220` · `D_DRAWER 300` · `D_INDICATOR 160` · `D_CROSSFADE 180` |
| 弹簧 | `SPRING_DAMP_*`（0.85/0.95/0.75，全部 ≥0.75 克制取向）· `SPRING_STIFF_*` |
| 缓动 | `MfEase.Standard / EmphasizedIn / EmphasizedOut` |
| 缩放/透明度 | `SCALE_PRESS 0.97` · `SCALE_PRESS_ICON 0.90` · `SCALE_LYRIC_IDLE 0.95` · `ALPHA_PRESS 0.88` · `ALPHA_LYRIC_PAST 0.3` · `ALPHA_LYRIC_FUTURE 0.6` |
| 圆角 | `CORNER_MINI_COVER_DP 21` · `CORNER_FULL_COVER_DP 26` |
| 音乐驱动 | `BREATH_MAX_SCALE 0.05` · `BREATH_ATTACK/RELEASE` · `ENERGY_GATE 0.04` |
| 频谱条 | `EQ_BAR_IDLE_DP 4` · `EQ_BAR_MAX_DP 12` · `EQ_BAR_GAIN 1.8` |
| 动态背景 | `BG_FLOW_SPEED` · `BG_BREATH` · `BG_MAX_ALPHA` · `BG_BLOB_ALPHA` · `BG_IDLE_FLOOR` · `BG_BLUR_MAX_DP` · `BG_BLUR_STEPS` |

**规范**：新增动画先加令牌再消费；与 `LgaMotion`（View 侧）数值严格对齐，保证跨 View/Compose 观感一致。

### 5.2 消费面（`MfMotion.` 引用点）

`LyricAdapter` · `MfEffects` · `MfLoading` · `MfSpring` · `MfDynamicBackground` ·
`GlassHomeScreen` · `GlassHomeActivity` · `GlassMoreScreens` · `GlassTopAppBar` ·
`PlayerExpandOverlay` · `PlayerActivity` —— 共 **11 个文件**。

### 5.3 代码可读性

- 每个动画模块顶部都有**长篇设计说明**：为什么这么做、为什么不用另一种做法、性能代价在哪；
- 关键"踩坑"以 `ponytail(ceiling)` / 明确注释固化成文档（如 media3 自引用崩溃、
  Compose 1.6 无 `blurRadius`、LyricViewX 重复追加歌词等）；
- 缺陷修复点上写了 **BUG 编号**（`BUG-VIZ-01/02`），便于回溯。

### 5.4 已知欠债（建议后续处理）

1. `MfMotion` 与 `LgaMotion` 存在**语义重复**（时长/弹簧两套常量靠人工对齐）；
   建议后续让 `LgaMotion` 的时长常量直接引用 `MfMotion`（需先在 pure-Kotlin 层解耦依赖）。
2. `PcmSource` 同时存在 `listener`（单特权插槽）与 `extraListeners`（注册表）两套 API，
   语义可用但不够优雅；建议统一收敛为一套带优先级的订阅表。

---

## 6. 真机验证证据（设备 A `120332d0`）

> 验证方法：设备端 `screencap` 落盘 raw（1200×1920 RGBA8888, 16B 头）→ `adb pull` → 逐像素分析。
> `adb exec-out screencap` 在本机会被管道截断（9.2MB 只到 0.99MB），**必须走落盘再 pull**。

### 6.1 引用计数（BUG-VIZ-01）

| 场景 | 修复前 | 修复后 |
|---|---|---|
| 从播放页返回玻璃壳后，频谱条高度 | **7px = 空闲基线**（引擎已被 stop） | **21px / 满量程**，二次进出稳定复现 |
| 暂停后 | 条转灰（`off` 色），高度 7px | 同左（配色切换正确，证明 `live` 标志正确） |

### 6.2 动态范围（BUG-VIZ-02）

同一首曲、同一设备、连续 14 帧（间隔 0.30s）：

| 版本 | 低音条 | 中音条 | 高音条 | 判定 |
|---|---|---|---|---|
| 修复前（固定软膝） | **恒 21（顶格）** | 16–20 | **恒 7（贴底）** | FAIL 无动态 |
| dB 固定窗口（31019） | 14–19 | 9–18 | **恒 7（仍贴底）** | PARTIAL 高频被埋 |
| AGC × 可闻度（31021） | 10–14 (std 1.26) | 9–14 (std 1.86) | 8–13 (std 1.54) | PASS 三根均活 |
| **+ 增益 1.8（31022，最终）** | **13–20 (std 2.23)** | **11–21 (std 3.03)** | **8–20 (std 3.87)** | **PASS 用满量程且有起伏** |

### 6.3 其余确认项

- 冷启动进 `GlassHomeActivity` **零崩溃**；返回玻璃壳正常；连续截图无异常。
- 播放链正常：`dumpsys media_session` 显示 `state=PLAYING`，position 递增。
- 播放中 `uiautomator dump` 报 `could not get idle state` —— 这正是**帧循环在跑**的正面信号；
  暂停后恢复可 dump。
- 动态背景层可见性：播放态 vs 暂停态的帧间差分图在背景区呈现清晰的流动带（放大 ×60 可见），
  暂停态转为静态。

### 6.4 验证过程中发现的"环境坑"（供后续复用）

1. `versionCode` 变更会触发两处门禁：**新手引导**（`onboarding_version != VERSION_NAME`）与
   **渲染能力检测弹窗**。自动化测试可用 `run-as` 预置以下三份 XML 静默跳过：
   - `shared_prefs/MelodyFlow.xml` → `onboarding_version` 置为当前 `versionName`
   - `shared_prefs/mf_glass_capability.xml` → `detected_version` 置为当前 `versionCode`
   - `shared_prefs/splash_version.xml` → `last_version_code` 置为当前 `versionCode`
   （注意 SharedPreferences XML 的属性**必须是双引号**，单引号会导致解析失败并静默回落默认值。）
2. 引导页有持续动画 → `uiautomator dump` 必然失败，不能靠 dump 判断是否翻页成功。
3. 本机 Bash 环境缺少 coreutils（`grep`/`head`/`ls` 均不可用），shell 相关操作请走 PowerShell 或 Python。

---

## 7. 风险说明

| 风险 | 等级 | 说明与缓解 |
|---|---|---|
| **AGC 会把弱频段"抬"起来** | 中 | 已用「全局可闻度」相乘做闸门：真无声时归 0，弱频段不会被放大成满格。但仍属**自适应**算法，不同母带（动态压缩强/弱）观感会有差异。若需绝对一致性，可改为固定 dB 窗口 + 手工标定（代价：换设备/换曲需重标）。 |
| `PK_DECAY=0.999` 是经验值 | 低 | 半衰约数秒。若某首歌长时间极安静后再爆音，条高可能短暂贴顶，属可接受；如需更稳可下调到 0.998。 |
| 引用计数依赖"调用方成对" | 中 | 已加 `refCount<=0 → return` 防御，但**新增前台页面时必须记得 `onStart/onStop` 成对 acquire/release**。已在两处写清注释并标注 BUG 编号。 |
| 动态背景在深色/视频模式下未适配 | 低 | 当前仅在玻璃壳（浅色粉金背景）挂载。视频播放模式（`VideoBackgroundView`）下若叠加会与视频争视觉，暂不挂。 |
| 模糊走量化档位 | 低 | 拖拽时模糊是 4 档跳变而非连续。原因：Compose 1.6.1 无 `blurRadius`。观感影响轻微（档差 8dp）。 |
| Compose 1.6.x 版本锁定 | 中 | `SharedTransitionLayout`、`blurRadius` 等新 API 不可用，后续 Compose 升级需重新评估 `PlayerExpandOverlay` 与 `GlassHomeActivity` 的转场实现。 |
| 真机验证依赖设备 A | 低 | 设备 A 为 MIUI Pad（density 280 / 1.75×）。密度不同会影响 dp→px 的实测换算，**换机复测需重算基线像素值**（空闲 4dp、满量程 12dp）。 |

---

## 8. 后续扩展建议

**优先（收益高、风险低）**

1. **把 `energy` 也接入 PlayerActivity 的封面呼吸曲线可视化**：目前呼吸幅度固定 5%，
   可考虑"能量越高呼吸越明显"（上限 7%），进一步强化音乐感。
2. **`MfMotion` ← `LgaMotion` 单向依赖收敛**：让 View 侧时长常量引用 Compose 侧令牌，消灭人工对齐。
3. **动态背景扩展到播放页**：播放页目前是视频/模糊背景，可叠加一层极低 alpha（≤0.12）的
   封面主色能量光斑，让"同一首歌的视觉语言"跨页面连续。

**中期（需要设计参与）**

4. **Shared Element 升级**：Compose 1.7 后可用 `SharedTransitionLayout` 替换自研 `SharedCoverBridge`，
   但需评估升级 Kotlin 工具链的连带代价（当前 1.9.22 ⇄ Compose Compiler 1.5.15 强绑定）。
5. **能量光环（Aura）多场景化**：把 `MusicEnergyAuraView` 的"光晕/涟漪/粒子"拆成可组合的三层，
   供锁屏小部件、桌面小组件、一起听场景复用。
6. **频谱条升级为完整图形 EQ**：现有 3 根条只用了 bass/mid/treble。
   引擎已具备 511 bin 幅度谱，可扩展输出 16/32 根条（需注意绘制相位与数量权衡）。

**长期（架构级）**

7. **动画性能可观测化**：在 debug 包内埋一个"帧预算探测器"（参考 `Choreographer` 回调耗时 +
   `gfxinfo` 采样），把"绘制相位 vs 重组相位"的耗时差异变成可视化指标，防止后续改动悄悄引入重组。
8. **动效规格文档化**：把 `MfMotion` 的令牌表格同步到设计侧（Figma tokens），
   形成"设计给令牌 → 开发只消费令牌"的闭环。

---

## 附：本轮改动文件清单

```
app/src/main/java/com/melodyflow/app/
├── audio/MusicVisualizerEngine.kt      ★ BUG-VIZ-01 release() 防御 + BUG-VIZ-02 AGC/可闻度归一
├── glass/GlassHomeActivity.kt          ★ acquire/release 改 onStart/onStop
├── glass/PlayerExpandOverlay.kt          Phase 4 跟手（progress 下沉绘制相位 + 模糊量化）
├── glass/GlassHomeScreen.kt              EqualizerBars 真实 FFT
├── adapter/LyricAdapter.kt               Phase 9 三弹簧
├── ui/PlayerActivity.kt                ★ 移除 onPause/onDestroy 的多余 release
├── anim/MfMotion.kt                    ★ EQ_BAR_GAIN 1.35→1.0→1.8
├── anim/MfDynamicBackground.kt           Phase 8 动态渐变背景
├── anim/MfSpring.kt                      View 侧弹簧通道
└── ui/view/MusicEnergyAuraView.kt        Phase 12 能量光环

app/build.gradle.kts                    versionCode 31016 → 31022（versionName 2.0.11 → 2.0.16）
```
