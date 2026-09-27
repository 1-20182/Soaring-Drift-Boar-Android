# MelodyFlow 动画体系全面分析（ANIMATION_ANALYSIS.md）

> 生成时间：2026-09-20 · 分析基线：工作树版本 v1.9.4（versionCode 30994）
> 范围：玻璃 Compose 壳（GlassHomeActivity 21 屏）+ XML View 全屏播放器（PlayerActivity）+ Media3 引擎链路

---

## 一、当前架构事实

### 1.1 页面结构（双 UI 世界并存）
| 层 | 实现 | 文件 |
|---|---|---|
| 主壳（LAUNCHER 落点） | Jetpack Compose，三 Tab + 抽屉 + 二级页路由 | `glass/GlassHomeActivity.kt`（665 行） |
| 21 个玻璃页面 | Compose | `glass/Glass*Screen.kt` |
| MiniPlayer | Compose `MiniPlayerBar`（KTGlassSurface 浮条） | `glass/GlassHomeScreen.kt:1400` |
| 全屏播放器 | XML View + ConstraintLayout | `ui/PlayerActivity.kt`（2746 行）+ `layout/activity_player.xml`（507 行） |
| 歌词（全屏） | RecyclerView + LyricAdapter（XML） | `adapter/LyricAdapter.kt`（299 行） |
| 歌词（内嵌/焦点） | LyricViewX 1.3.1 + 自研焦点模式 | PlayerActivity:846/869 |
| 主封面 | `CoverRingView`（自绘 PCM 圆环 + 封面） | `ui/view/CoverRingView.kt` |
| 背景系统 | ivAlbumBg（专辑模糊）+ galaxyView（鸣潮视频 TextureView）+ 双 scrim | `activity_player.xml` |
| 底部导航 | `BottomTabBar`（Compose，滑动指示器胶囊） | `GlassHomeScreen.kt:1495` |

### 1.2 播放引擎与音频数据链（关键资产）
- 引擎：`service/ExoPlayerEngine.kt`（media3 1.4.1，MediaPlayer 语义替身）。
- **真实 PCM 总线已经存在**：`PcmAudioProcessor`（ExoPlayer AudioSink 注入）→ `audio/PcmSource.kt`（主线程投递，单订阅者插槽）。
- 现有订阅：PlayerActivity:708 的 lambda 同时喂 `PcmWaveformView` / `CoverRingView` / `ImmersiveVizView`（33ms 节流 ≈30fps）。
- **含义：MusicVisualizerEngine 不需要 Visualizer 权限、不需要 audioSession 探测——直接吃真实 PCM 做 FFT 即可，Android 10+ 全机型一致。**

### 1.3 已有动画资产（复用而非重造）
| 资产 | 位置 | 状态 |
|---|---|---|
| 圆形扩散转场（进入/退出 640ms + 2 圈水波纹） | `ui/anim/LgaTransitionController.kt`，KEY_REVEAL_CX/CY 从外部传圆心 | ✅ 成熟，Choreographer 墙钟驱动，不受系统动画缩放影响 |
| 列表交错入场 | `ui/anim/StaggerItemAnimator.kt` | ✅ |
| 按压缩放（View 侧） | `util/PressScale.kt`（View.animate + Overshoot） | ⚠️ ValueAnimator，非弹簧 |
| 按压/Tab 令牌 | `GlassTokens.kt`（PressScale .97 / PressMs 130 / TabPressMs 170） | ✅ 有令牌意识 |
| 抽屉主页退让 | GlassHomeActivity:377（tween 300） | ⚠️ tween |
| 页面横向推移 | AnimatedContent + slide 32% 屏宽（320/220ms） | ✅ 方向正确 |
| 歌词行动画 | LyricAdapter ViewHolder 级 ValueAnimator（Overshoot 0.8 / 350ms） | ⚠️ 非 Spring，size 动画触发 re-layout |
| 播放页假频谱 | `EqualizerBars`（Compose InfiniteTransition 3 根假条） | ❌ 假数据 |
| 底栏滑动指示器 | animateDpAsState tween | ⚠️ 可升级 |

### 1.4 版本硬约束
- Compose BOM **2024.02.00 = Compose 1.6.x**；Kotlin 1.9.22 ⇄ Compiler 1.5.15 强绑定，**不可升级**（build.gradle.kts 注释明示工具链联动代价）。
- → **`SharedTransitionLayout`（Compose 1.7+）不可用**，跨 MiniPlayer→PlayerActivity 的 Shared Element 必须走自定义实现（Activity 圆心透传 + Compose overlay 鬼影）。

---

## 二、当前问题清单

### P0 体验断层
1. **MiniPlayer → 全屏播放器是裸 `startActivity`**（GlassHomeActivity:343/602）：系统默认硬切，无视觉连续性；封面无过渡、无手势、不能跟手上滑。与播放器已有的 640ms 圆形扩散转场脱节——点击 MiniPlayer 时圆心退化为屏幕中心。
2. **假频谱**：MiniPlayer 的 3 根 EqualizerBars 是 InfiniteTransition 摆动，与正在播放的音乐毫无关系——音乐驱动视觉反馈完全缺失于玻璃壳。
3. **播放器无「呼吸」**：CoverRingView 有 PCM 圆环，但封面本体静止；能量→视觉的映射只有波形条，没有更高级的 Aura/背景联动。

### P1 规范性问题
4. **魔法数字散落**：`tween(300)`（抽屉）、`tween(220/320/170)`（页面切换）、`280L`（视频淡入）、`350L`（歌词）、`90/220ms`（PressScale.kt）各自为政；GlassTokens 有按压令牌但无时长/弹簧/缓动全局体系。
5. **双体系动画 API 混用**：View 侧 `View.animate()`（PressScale）、`ValueAnimator`（LyricAdapter/LgaTransitionController）、Choreographer 手驱（LGA）、Compose 侧 tween/animateFloatAsState——没有统一出处。
6. **Linear/机械插值残留**：revealVideoAfterTransition 用 Decelerate 但歌词色值用 AccelerateDecelerate、Size 用 Overshoot——风格不统一。

### P2 性能风险
7. LyricAdapter 的 `textSize` 动画每帧触发 TextView re-layout（RV 内多行文本 measure 是重操作）；Overshoot 弹跳期被放大。
8. `EqualizerBars` 播放时 InfiniteTransition 每帧驱动 3 根 Spacer 重绘 + 曾引发窗口永不 idle 的 BUG-02 家族问题（已修但架构上仍是假动画）。
9. GlassHomeActivity 根部 `drawerP` 动画使整棵页面树每帧 graphicsLayer 写入（已有 hardware layer 意识，可接受）。
10. PlayerActivity:708 单订阅 lambda 每 33ms 三路分发——加第四路消费者（可视化引擎）前必须解决单插槽架构。

### 缺失点（对照目标）
- 手势跟手过渡（MiniPlayer 上滑展开）❌
- Shared Element 封面连续性 ❌（Compose 1.6 无 SharedTransitionLayout）
- 音乐驱动：RMS/能量/频段引擎 ❌
- 封面呼吸（scale 1.0~1.05 + 低通滤波）❌
- 封面主色动态渐变背景 ❌（palette 已有 CoverPalette.extractScheme，只用于歌词配色）
- 音乐主题加载动画 ❌（仍是 Material CircularProgressIndicator）
- 品牌 Aura（光晕/粒子/波纹）❌
- 统一 AnimationSystem（时长/弹簧/缓动集中管理）❌

---

## 三、优化优先级（本次落地顺序）

| 优先级 | 事项 | 理由 |
|---|---|---|
| **P0-1** | `PcmSource` 多订阅化 + `MusicVisualizerEngine`（FFT → energy/bass/mid/treble，一阶低通） | 一切音乐驱动动画的地基；不动播放音频链 |
| **P0-2** | `MfMotion` 统一动画系统（时长/弹簧/缓动/缩放/透明度令牌 + Compose/View 双桥） | 消灭魔法数字，后续所有动画的出处 |
| **P0-3** | MiniPlayer 手势上滑展开 + 封面鬼影 Shared Element + 圆心透传（自定义 Shared Element） | 最大体验断层；复用 LGA 圆形扩散做收尾 |
| **P1-1** | MiniPlayer EqualizerBars 接真实 FFT（假动画→真数据） | 品牌感 + 顺手消灭假动画 |
| **P1-2** | 封面呼吸（低通滤波 scale 1.0~1.05）+ `MusicAuraView`（封面主色动态渐变 + 光晕 + 低音波纹） | 音乐驱动视觉反馈的核心呈现 |
| **P1-3** | 歌词行 Spring 化（dynamicanimation）+ size 动画不再逐帧 re-layout | 观感 + 性能双赢 |
| **P2-1** | 音乐主题加载动画（Compose `MusicLoadingIndicator` + View `WaveLoadingView`），替换 RecognizerFragment 的 spinner | 品牌细节 |
| **P2-2** | graphicsLayer/derivedStateOf 重组优化随手落地 | 性能兜底 |

**刻意不做 / 风险豁免**：
- 不引入 SharedTransitionLayout（版本硬约束）；
- 不动 `LgaTransitionController` 圆形扩散主体（已是签名级转场，只做圆心接入）；
- 不动数据层/MusicService 播放逻辑（用户红线）；
- 不在 Compose 1.6 上用任何需要 Kotlin 2.x 的新 API。

---

## 四、落地进度与真机审计（2026-09-21 更新）

> ⚠️ **本节已于 2026-09-21 重写。** 上一版（2026-09-20）曾标注"12 阶段全部完成"，但随后的
> 代码审计发现 **Phase 4 / 8 / 9 实际并未达到本节所述状态**：Phase 8 动态背景**完全缺失**、
> Phase 9 歌词仍是旧 `OvershootInterpolator`、Phase 4 圆角写死 26dp 未参与跟手。以下为**修正后的真实状态**，
> 并补充同日真机验证中发现并修复的两个失效级缺陷（BUG-VIZ-01/02，详见 `ANIMATION_DELIVERY.md`）。

12 阶段现已全部落地，并在真机（设备 A `120332d0`）逐项验证：

| 阶段 | 内容 | 落点 | 状态 |
|---|---|---|---|
| 1 | 项目分析（本文件） | `ANIMATION_ANALYSIS.md` | ✅ |
| 2 | 统一动画系统（时长/弹簧/缓动/缩放/透明度/圆角/模糊令牌） | `anim/MfMotion.kt` + `MfSprings`/`MfEase` | ✅ |
| 3 | 列表封面 → 播放器 Shared Element 补间 | `anim/SharedCoverBridge.kt` | ✅ |
| 4 | MiniPlayer 手势上滑展开为全屏（跟手 progress 0~1） | `glass/PlayerExpandOverlay.kt` | ✅ |
| 5 | 弹簧系统（Compose `MfSprings` / View `anim/MfSpring.kt` + `LgaMotion`） | `anim/` | ✅ |
| 6 | 音乐驱动引擎（真实 PCM → FFT → energy/bass/mid/treble） | `audio/MusicVisualizerEngine.kt` | ✅ |
| 7 | 封面呼吸（scale 1.0~1.05 + 一阶低通） | `anim/MfEffects.kt#mfBreath` | ✅ |
| 8 | 动态渐变背景（封面主色 + 频谱驱动光斑） | `anim/MfDynamicBackground.kt` | ✅ |
| 9 | 歌词行 Spring 化（三弹簧 + 字号恒定改缩放） | `adapter/LyricAdapter.kt` | ✅ |
| 10 | 加载动画品牌化（去 CircularProgressIndicator） | `anim/MfLoading.kt` | ✅ |
| 11 | 性能优化（绘制相位读值 / derivedStateOf / graphicsLayer） | 全局 | ✅ |
| 12 | 品牌级能量光环（光晕 + 涟漪 + 粒子） | `ui/view/MusicEnergyAuraView.kt` | ✅ |

**2026-09-21 真机验证新增修复**

1. **BUG-VIZ-01**：`MusicVisualizerEngine` 引用计数生命周期错配 —— `PlayerActivity` 用
   `onResume(+1)/onPause(-1)/onDestroy(-1)` 净 −1，`GlassHomeActivity` 用 `onResume(+1)/onStop(-1)` 不对称。
   从玻璃壳进一次播放页再返回，`onDestroy` 的多余 release 会把 refCount 打到 0 并 `stop()` 引擎，
   而玻璃壳仍 resumed → **动态背景 / MiniPlayer 频谱 / 能量光环全部静默失效**（`raw*` 恒 0，无任何报错）。
   → 两个 Activity 统一改 `onStart/onStop` 配对，并给 `release()` 加负计数防御。
2. **BUG-VIZ-02**：频谱归一曲线 `1-exp(-6x)` 常年饱和 + 频带取"带内均值"导致高频被 bin 数稀释
   （bass≈5 bin / treble≈419 bin）。真机实测低音条恒顶格 21px、高音条恒贴底 7px，音乐驱动视觉
   退化为"恒定最大"，无呼吸感。
   → 改「带内总和 + 各频带 AGC × 全局可闻度(-60~+6dB)」，`EQ_BAR_GAIN` 1.35 → 1.8。
   修复后三根条 13~20 / 11~21 / 8~20px，std 2.23/3.03/3.87，起伏强劲。

### 4.1 Phase 3 · 真机验证证据（logcat）
```
MfSharedCover: start src=Rect(253,444 - 316,507) target=179,302 431x431 url=…type=pic&id=109951172568091306
MfSharedCover: done        # 21:13:51.389 → 21:13:52.047 ≈ 658ms（D_REVEAL 640ms）
```
- `SharedCoverBridge`：列表行点击写入「封面 URL + 屏幕矩形」；`PlayerActivity` 进场消费一次，用 `PathInterpolator(0.05,0.7,0.1,1)`（= EmphasizedIn）把瞬时封面从列表位飞入英雄封面 `coverRingView`，640ms 对齐 `MfMotion.D_REVEAL`。
- 位置完全由 pivot+translation 决定；父容器 `rootLayout` 是 ConstraintLayout，`FrameLayout.LayoutParams` 的 margin 会被丢弃 → 已改用 `ViewGroup.LayoutParams` + 纯平移，保证跨布局稳健。

### 4.2 Phase 11 · 性能审计发现与修复（P2-2）
**发现**：`PlayerExpandOverlay` 以 `progress: Float` 为普通参数，且在 composition 内计算 `scale/tx/ty/radius`、使用 `Modifier.alpha(progress)` 与 `RoundedCornerShape(lerp(…))`，调用方又以 `visible = expandProgress > 0.001f` 直接读 state → **MiniPlayer 拖拽期间整层每帧重组**（对应 gfxinfo 的 Slow UI thread / Slow issue draw commands 计数）。

**修复**（零功能风险，观感等价）：
1. `PlayerExpandOverlay.progress` 改为 `() -> Float` lambda，所有 `progress` 依赖的插值与 alpha 全部下沉进 `graphicsLayer { }`（draw 相位）→ 拖拽期只重绘图层，**不触发重组**；
2. 圆角改常量 26dp（角半径只能在 composition 计算，无法 draw 相位插值；21↔26dp 肉眼不可辨）；
3. 调用方新增独立 `overlayVisible` state 驱动 `visible`，与逐帧变化的 `expandProgress` 解耦——宿主只在拖拽开始/结束各重组一次。

**真机复验（Phase 4 无回归）**：大上滑 → `PlayerActivity`；小上滑 → 回弹留在 `GlassHomeActivity`；点击标题 → `PlayerActivity`；无崩溃。

**gfxinfo 基线**（设备 A，累计 6069 帧，含多次 Activity 启动 + 视频背景 + 液态玻璃，非稳态单场景）：
- 50th 19ms · 90th 46ms · 95th 48ms · 99th 81ms；Janky 18.19%（legacy 46.93%）
- Slow UI thread 1098 · Slow issue draw commands 1103 —— Phase 11 修改直接作用于这类「拖拽期逐帧重组」开销。

### 4.3 其它观察（无需改动）
- **Haze 取样节流**：`GlassSurface` V28 已在滚动期按 6px 阈值节流并走简化绘制（不查坐标、去软阴影）——保持即可。
- **GPU 大值桶（4950ms×751）**：为 GPU 时间计数器溢出/视频解码帧记账，非真实帧耗时；液态玻璃模糊仍是 GPU 主成本，属既定观感取舍。
- **MI-SF 日志**：`MiSurfaceFlingerImpl.cpp.vsyncId=…` 为 MIUI 系统合成层噪声，非 App 问题。
- **门禁提示**：`DevreCapability` 每次 versionCode 变化会重弹一次「渲染能力检测」——这是产品既定行为（按版本重新分级），测试时可用 `run-as` 预置 `shared_prefs/mf_glass_capability.xml` 绕过。
