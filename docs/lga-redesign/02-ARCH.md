# MelodyFlow · Liquid Glass Aurora 重设计 架构设计 + 任务分解

> **文档版本** v1.1（最终版） ｜ **作者** 高见远（架构师）｜ **阶段** 阶段 2（架构设计与任务分解）
> **上游依据** `docs/lga-redesign/01-PRD.md`（许清楚，增量 PRD）、`design/DESIGN.md`（Token v1，唯一色彩准绳）、`design/melodyflow-redesign-plan.md`（仅 §3 Circular Reveal Kotlin 可复用）
> **下游交付** 软件工程师（阶段 3 实现）、QA（阶段 4 真机验收）

---

## 0. 设计约束基线（不可变更，落到方案每一处）

| 约束 | 内容 | 方案落点 |
|---|---|---|
| 用户决策 #1 | **转场时长 = 640ms**（DESIGN.md `--dur-xslow`，plan.md 400ms 视为过期） | Circular Reveal 进入 = `DUR_XSLOW`(640ms)；共享元素 = `DUR_SLOW`(400ms) 对齐 DESIGN.md L3 |
| 用户决策 #2 | **播放页背景 = 始终视频**（无条件常驻 `bg_scenery_1.mp4` 全屏视频，最炫，不降级极光） | `VideoBackgroundView` 常驻；仅「解码失败」才兜底极光（健壮性，非降档） |
| C1 | 16 处 emoji 撒娇文案**一字不动**（HomeFragmentV3.kt） | 只改排版字号/入场动效；可同语气追加 |
| C6 | 目录零冲突：`ui/` 扁平；新增只落 `ui/view/lga/`、`ui/anim/`、`res/anim/`（`lga_` 前缀） | 禁止 `ui/home/`、`ui/player/` 等平级子包 |
| 色彩 | DESIGN.md 为唯一准绳；plan.md §2.1–2.5 iOS 灰过期 | plan.md 仅 §3 复用 |
| 技术栈 | **Android View 体系 + Kotlin，禁止引入 Compose** | 全部用 framework / AndroidX |
| 既有权重 | `LgaMotion/LgaHeroArtView/LgaEqBarsView/LgaTrendBarsView/LgaAvatarStackView` 写好未充分用 | **优先复用扩展，不新建重复类** |
| 用户决策 #3 | **退出转场 = 640ms**（与进入对称） | reverse reveal 退出 = `DUR_XSLOW`(640ms)；共享元素 400ms 不变（对齐 DESIGN.md L3） |
| 深色模式 | **仅做浅色，不回退既有深色** | 若 App 当前已有深色模式，沿用既有、不重做（设计稿无 Dark 令牌）；令牌工作仅 Light |

---

## 1. 实现方案 + 框架选型

### 1.1 重点难点一：DESIGN.md Motion Token 含 Compose `spring()`，但 App 是 View 体系

DESIGN.md §6 的 `--spring-soft = spring(dampingRatio=.80, stiffness=300)`、`--spring-bouncy = spring(dampingRatio=.55, stiffness=400)` 是 Compose `spring()` 语义。**绝不引入 Compose 依赖**，映射为两套 Android 等效方案：

| DESIGN.md Token | Compose 原义 | **脚本动画（入场/循环，1:1 还原首选）** | **物理弹簧（手势驱动，如 Toggle/Sheet 拖拽）** |
|---|---|---|---|
| `--spring-soft` | spring(.80, 300) | `R.interpolator.lga_ease_spring_soft`（`cubic-bezier(.22,.9,.3,1.02)`，已存在） | `SpringAnimation` `stiffness=300f`, `dampingRatio=.80f` |
| `--spring-bouncy` | spring(.55, 400) | `R.interpolator.lga_ease_spring_bouncy`（`cubic-bezier(.18,1.1,.32,1.28)`，已存在） | `SpringAnimation` `stiffness=400f`, `dampingRatio=.55f` |
| `--ease-standard` | `cubic-bezier(.2,0,0,1)` | `R.interpolator.lga_ease_standard`（精确 bezier；概念等价 `FastOutSlowInInterpolator` 但**用精确 bezier 资源**） | — |
| `--ease-decelerate` | `cubic-bezier(.05,.7,.1,1)` | `R.interpolator.lga_ease_decelerate` | — |
| `--ease-accelerate` | `cubic-bezier(.3,0,1,1)` | `R.interpolator.lga_ease_accelerate` | — |
| `--ease-emphasized` | `cubic-bezier(.2,0,0,1)`@400–500 | `R.interpolator.lga_ease_emphasized` | — |
| `--ease-linear` | linear | `LinearInterpolator` | — |

**等效结论**：
- **入场/循环/转场等脚本动画**（占 82 条动效的 95%）：直接用 `lga_ease_spring_*` 等 cubic-bezier 插值器，与原型 CSS spring **像素级一致**，无需 `SpringAnimation`，零新依赖。
- **手势驱动物理弹簧**（仅 `LgaToggleView` 旋钮、`控制中心 Sheet` 拖拽等极少数）：用 `androidx.dynamicanimation:animation` 的 `SpringAnimation`，按上表 `stiffness/dampingRatio` 字面映射 Compose `spring()`。**这是 AndroidX 官方库，非 Compose、非第三方**。

### 1.2 重点难点二：动效时长/缓动常量集中管理

**决策：扩展 `LgaMotion.kt`，不新建 `MotionTokens.kt`。**

理由：`LgaMotion` 已是被广泛引用的中枢（`DUR_*` 常量、`standard/decelerate/springBouncy` 插值器、`reducedMotion` 降级、`attachPress/enter/breath` 调度）。再建 `MotionTokens` 会造成双源真值、类膨胀，违反 C6「扁平、少类」精神。方案：
- `LgaMotion.kt` 增方法：`rippleOut / popIn / dropIn / slideIn / halo / pulseGlow / pulseRing / heartBeat / burst / waveMove / ringFill / shimmer / gradPan / orbitFloat / sweep / caret / spinConic / tabPop / tabIcon` + `springPhysics(...)`（返回 `SpringAnimation` 配置）+ **统一降级闸门** `reduceEnter(view)`（L1–L3 降为 120ms 纯 fade）、`isLowMotion(ctx)`。
- XML 中已有的 `lga_dur_*`(integers)、`lga_ease_*`(interpolators)、`lga_radius_*`(dimens)、`lga_press_scale_*`(dimens) 保持不变，作为「资源侧真值」；`LgaMotion` 的 Kotlin `const` 与 XML integer **必须逐一对齐**（见 §8 共享知识）。

### 1.3 框架选型总表

| 能力 | 选型 | 最低 API | 新依赖？ |
|---|---|---|---|
| 圆形扩散转场 | `ViewAnimationUtils.createCircularReveal` | 21 | 否（framework） |
| 共享元素 | `ActivityOptionsCompat.makeSceneTransitionAnimation` + `transitionName="coverTransition"` | 21 | 否（AndroidX） |
| 真实背景模糊 | `RenderEffect.createBlurEffect`（仅对「玻璃背后有内容」的容器，如顶栏/Sheet） | **31** | 否 |
| 低版本/低配模糊降级 | 预模糊极光 bitmap（init 生成一次）+ 既有 faux-glass 白透层 | 21 | 否 |
| 物理弹簧 | `androidx.dynamicanimation:animation` `SpringAnimation` | 16 | **仅手势弹簧需加**（AndroidX 官方） |
| 缓动曲线 | `PathInterpolator` 加载 `lga_ease_*` 资源 | 21 | 否 |
| 画质分级 | 复用 `BackgroundQualityManager`（HIGH/HALF_RES/FALLBACK_CANVAS） | 21 | 否 |
| 视频背景 | 复用 `VideoBackgroundView`（TextureView+MediaPlayer） | 21 | 否 |

**结论：默认零新第三方库。** BlurView 等第三方**不引入**——用 `RenderEffect`(API31) + 静态模糊 bitmap 降级（API<31）覆盖全机型，且满足 G3 低配自动降级。仅当手势物理弹簧需要时加 `androidx.dynamicanimation:animation`（AndroidX 官方，非 Compose 非第三方）。

---

## 2. 玻璃层实现方案（重点）

### 2.1 方案选型：实时 blur 三档策略（复用 `BackgroundQualityManager` 决策）

| 档位（由 `BackgroundQualityManager.resolveInitialTier` 决策） | 实时模糊实现 | 视觉保真 | 机型 |
|---|---|---|---|
| **TIER_REAL**（API≥31 且 tier=HIGH） | `View.setRenderEffect(RenderEffect.createBlurEffect(r, r, CLAMP))` 对玻璃容器自身，模糊其背后内容（顶栏/Sheet 下滚动列表真的被虚化） | ★★★★★ 真·液态玻璃 | 高配 Android 12+ |
| **TIER_FROST**（API<31 且非 lowRam） | 不实时模糊任意内容；改为「faux-glass 白透层 + 背景为极光时叠预模糊极光 bitmap（init 模糊一次）」 | ★★★★ 视觉近似（背景是柔和渐变时几乎无差） | 中配 |
| **TIER_FLAT**（lowRam / GPU 黑名单 / FALLBACK） | 退化为 `--surface-1`/`--surface-glass` 实色 + 内高光边（DESIGN.md §7「玻璃层背后无可见内容则退化实色」） | ★★★ 高级感保留，无模糊 | 低端 |

**为什么不选第三方 BlurView**：BlurView 需在 Window 下挂一个 `BlurView` 捕获根内容，与既有 `MainActivity`/`PlayerActivity` 的复杂 View 树耦合风险高；且我们背景以「极光渐变 + 专辑封面」为主，静态模糊 bitmap + 白透层已足够 1:1，零耦合、零依赖、全 API 通用。

### 2.2 玻璃内高光边（`inset 0 1px 0 rgba(255,255,255,.70)`，质感关键）

**三层叠加，全 API 档位都生效**：
1. **周长描边**：复用既有 `lga_glass_card.xml` 等 layer-list 的 `<stroke width=1dp color=lga_border_glass>`（全周长 1dp 白透边）。
2. **顶部内高光**（对应 `--elev-glass-inset`）：`LgaGlassContainer` 在 `onDraw()` 中，先 `clipPath` 圆角矩形，再用 `Paint(white, alpha=.70, strokeWidth=1px)` 沿**顶部内边缘**画 1px 高光线 —— 保证无论模糊档位如何，顶部那道「玻璃透光感」始终在。
3. **投影**：容器 `elevation` 取 `--elev-glass` 等效 dp（由 `BackgroundQualityManager` 在低端关闭投影以省 GPU）。

> 注：现 `lga_glass_card/lga_glass_bar/lga_glass_icon_btn/lga_hero_glass` 等 drawable 已是 faux-glass 实现，作为 `LgaGlassContainer` 的**基础底**（border + tint）；`LgaGlassContainer` 在其上叠加 blur 档位与内高光，避免重复造轮子。

### 2.3 `LgaGlassContainer` 对外 API（设计级签名，非实现）

```kotlin
class LgaGlassContainer @JvmOverloads constructor(ctx, attrs, def) : FrameLayout {
    fun setBlurRadiusDp(dp: Float)                 // 设 --blur-*(xs8/sm12/md24/lg40/xl64/strong48)
    fun applyQualityTier(tier: QualityTier)        // HIGH→REAL / HALF_RES→FROST / FALLBACK→FLAT
    fun setHighlightEnabled(on: Boolean = true)   // 顶部内高光边开关（默认开）
}
```
默认在 `init` 中读取 `BackgroundQualityManager.resolveInitialTier(context)` 自动选型。

---

## 3. 文件清单（相对路径 · 标注 新增/修改）+ 依赖图

### 3.1 新增文件

```
app/src/main/java/com/melodyflow/app/ui/view/lga/
  ├─ LgaGlassContainer.kt            [新增] 玻璃容器基类（blur 三档 + 内高光边）
  ├─ LgaAuroraBackgroundView.kt       [新增] L0 极光背景（3 层光球 + 噪点，P0-3）
  ├─ LgaToggleView.kt                 [新增] iOS 风 Toggle（旋钮弹簧 + scaleX1.18，P0-22/N6）
  └─ (LgaMotion / LgaEqBarsView 等见「修改」)

app/src/main/java/com/melodyflow/app/ui/anim/
  ├─ LgaEnterObserver.kt              [新增] 进视口进场（RecyclerView.OnScrollListener + 可见性，P0-4）
  └─ LgaTransitionController.kt       [新增] Circular Reveal 进入/退出 + 共享元素圆心协调（P0-7/8）

app/src/main/res/anim/                [新增一批 lga_ 前缀资源，覆盖 P1/P2 循环动效]
  ├─ lga_ripple_out.xml   lga_pop_in.xml     lga_drop_in.xml    lga_slide_in.xml
  ├─ lga_halo.xml         lga_pulse_glow.xml lga_pulse_ring.xml lga_heart_beat.xml
  ├─ lga_burst.xml        lga_wave_move.xml  lga_ring_fill.xml  lga_shimmer.xml
  ├─ lga_grad_pan.xml     lga_orbit_float.xml lga_sweep.xml     lga_caret.xml
  └─ lga_spin_conic.xml   lga_tab_pop.xml    lga_tab_icon.xml

app/src/main/res/raw/
  └─ bg_scenery_1.mp4                [新增·拷贝] design/bg_scenery_1.mp4（用户决策 #2 常驻视频）

app/src/main/res/drawable/
  └─ lga_aurora_fallback.xml         [新增] 视频解码失败兜底极光渐变（N10/5.2）
```

### 3.2 修改文件

```
app/src/main/java/com/melodyflow/app/ui/view/lga/
  ├─ LgaMotion.kt                    [修改] 扩展 rippleOut/popIn/dropIn/slideIn/halo/pulseGlow/
  │                                  pulseRing/heartBeat/burst/waveMove/ringFill/shimmer/gradPan/
  │                                  orbitFloat/sweep/caret/spinConic/tabPop/tabIcon + springPhysics
  │                                  + 统一降级闸门 reduceEnter/isLowMotion（P0-2）
  └─ LgaEqBarsView.kt                [修改] 增 setBarCount(n) 支持 40 条播放页频谱（P0-13/N4）

app/src/main/java/com/melodyflow/app/ui/view/
  ├─ VideoBackgroundView.kt          [修改] onError→极光兜底；确保常驻播放（决策 #2 / N10）
  └─ PlayerColorBinder.kt            [修改] 增 halo/scrim 取色注入（P0-16/5.22）

app/src/main/java/com/melodyflow/app/ui/
  ├─ HomeFragmentV3.kt               [修改] 3 处启动 PlayerActivity 加共享元素+圆心 extra；
  │                                  ★16 处 emoji 文案「一字不动」；接入 LgaHeroArtView/
  │                                  LgaTrendBarsView/LgaAvatarStackView；LgaMotion.enter 区块进场；
  │                                  反馈横幅改为可配置开关（C3，默认关）
  ├─ SearchFragment.kt               [修改] line313 加共享元素；LgaGlassContainer；播放中行 eqBar；
  │                                  进视口进场；shimmer 骨架（P0-18 等）
  ├─ LibraryFragment.kt              [修改] LgaGlassContainer 分组卡；LgaEnterObserver；eqBar；
  │                                  分类图标 conic；下载进度环；极光背景（P0-19 等）
  ├─ PlaylistActivity.kt             [修改] Header 折叠视差(rAF)；顶栏 blur 渐变；播放全部 pill
  │                                  gradPan；行进场；播放中行 eqBar；封面/播放全部→播放页共享元素+圆心
  ├─ SettingsActivity.kt             [修改] Material Switch→LgaToggleView（API 对齐，业务逻辑不动）；
  │                                  分组 stagger；conic tile；avatar breathe（P0-22 等）
  ├─ MainActivity.kt                 [修改] 既有 3 处 mini→player 共享元素补「圆心 extra」
  └─ util/MiniPlayerHelper.kt        [修改] 既有共享元素补「圆心 extra」

app/src/main/java/com/melodyflow/app/ui/PlayerActivity.kt   [修改] Circular Reveal 进入/退出；
  glass-dock 容器；40 条频谱；视频常驻+兜底；halo/pulseGlow/pulseRing；歌词 mask/取色；
  scaleX 进度；喜欢心跳/爆散；取色注入（最高风险 2258 行）

app/src/main/res/
  ├─ transition/shared_cover.xml     [修改] duration 350→400（对齐 DUR_SLOW / DESIGN.md L3）
  ├─ values/tokens_aurora.xml        [修改] 补缺失令牌（lga_elev_glass_inset 颜色、lga_surface_glass_bar/
  │                                  soft、lga_blur_xs/strong 等；DESIGN.md 为唯一准绳）
  ├─ values/tokens_aurora_dimens.xml [修改] 补 lga_radius_screen、lga_dur_loop_breath 别名等
  ├─ anim/feedback_banner_pulse.xml  [保留不动]（C3：资源不删，仅业务开关化）
  ├─ layout/activity_player.xml + layout-land/   [修改] 包 glass-dock；确认 transitionName=coverTransition
  ├─ layout/fragment_home_v3.xml     [修改] 接入 LGA 组件；源封面加 transitionName（动态）
  ├─ layout/fragment_search.xml + fragment_search_result_list.xml  [修改] 玻璃卡；源封面 transitionName
  ├─ layout/fragment_library.xml     [修改] 分组玻璃卡；源封面 transitionName
  ├─ layout/activity_playlist.xml + item_playlist_song.xml         [修改] Header 折叠；行玻璃卡；eqBar
  ├─ layout/activity_settings.xml    [修改] section 玻璃卡；LgaToggleView 替换 Switch
  └─ layout/layout_mini_player.xml   [保留] transitionName=coverTransition 已就位
```

### 3.3 依赖图（mermaid）

```mermaid
graph TD
  T1[T1 动效基础设施·阻塞全部] --> T2[T2 歌单详情]
  T1 --> T3[T3 搜索+资料库]
  T1 --> T4[T4 首页]
  T1 --> T5[T5 设置]
  T1 --> T6[T6 播放页]
  T2 --> T6
  T3 --> T6
  T4 --> T6
  T5 --> T7[T7 P2打磨+60fps真机验证]
  T6 --> T7
  T2 --> T7
  T3 --> T7
  T4 --> T7
```

---

## 4. 数据结构与接口（类图）

```mermaid
classDiagram
  direction TB

  class LgaMotion {
    <<object>>
    +DUR_INSTANT / FAST / MEDIUM / SLOW / XSLOW : Long
    +STAGGER_STEP / STAGGER_CAP : Long
    +PRESS_SCALE_CARD / ICON : Float
    +standard(ctx) Interpolator
    +decelerate(ctx) Interpolator
    +springSoft(ctx) Interpolator
    +springBouncy(ctx) Interpolator
    +reducedMotion(ctx) Boolean
    +enter(view, index) void
    +attachPress(view, scale) void
    +breath(view) ValueAnimator
    +rippleOut(view) void   «新增»
    +popIn(view, index) void   «新增»
    +dropIn(view) void   «新增»
    +slideIn(view, index) void   «新增»
    +halo(view) ValueAnimator   «新增»
    +pulseGlow(view) ValueAnimator   «新增»
    +pulseRing(view) ValueAnimator   «新增»
    +heartBeat(view) ValueAnimator   «新增»
    +burst(view) ValueAnimator   «新增»
    +waveMove(view) ValueAnimator   «新增»
    +ringFill(view) ValueAnimator   «新增»
    +shimmer(view) ValueAnimator   «新增»
    +gradPan(view) ValueAnimator   «新增»
    +orbitFloat(view) ValueAnimator   «新增»
    +sweep(view) ValueAnimator   «新增»
    +springPhysics(view, stiffness, ratio) SpringAnimation   «新增»
    +reduceEnter(view) void   «新增 统一降级闸门»
  }

  class LgaGlassContainer {
    <<FrameLayout 新增>>
    +setBlurRadiusDp(dp) void
    +applyQualityTier(tier) void
    +setHighlightEnabled(on) void
    -drawInsetHighlight(canvas) void
  }

  class LgaAuroraBackgroundView {
    <<View 新增>>
    -orbA / orbB / orbC : ValueAnimator
    +start() / stop() void
  }

  class LgaEnterObserver {
    <<RecyclerView.OnScrollListener 新增>>
    +attach(recyclerView, blockStaggerStep) void
    +onScrolled(...) void
    -fireEnterIfVisible(holder) void
  }

  class LgaTransitionController {
    <<object 新增>>
    +launch(activity, coverView, intent) void   «共享元素+圆心 extra»
    +playEnterReveal(activity, rootView, centerView) void   «640ms»
    +playExitReveal(activity, rootView, centerView) void   «640ms»
    -centerFromExtras(intent) Point?  «读 KEY_REVEAL_CX/CY»
  }

  class LgaToggleView {
    <<View 新增>>
    -isChecked : Boolean
    -knob : View
    +setChecked(b, anim) void
    +setOnCheckedChangeListener(l) void
    +onTouchEvent(e) Boolean   «scaleX1.18 挤压 + spring»
  }

  class LgaEqBarsView {
    <<View 已存在·扩展>>
    -barCount : Int = 4
    +setBarCount(n) void   «新增：40 条播放页频谱»
    +isPlaying : Boolean
  }

  class VideoBackgroundView {
    <<TextureView 已存在·扩展>>
    +onError→aurora fallback   «新增 N10»
    +ensureAlwaysPlaying() void   «决策 #2»
  }

  class PlayerColorBinder {
    <<已存在·扩展>>
    +injectHaloTint(color) void   «新增 P0-16»
    +injectScrimTint(color) void   «新增»
  }

  class BackgroundQualityManager {
    <<object 复用>>
    +resolveInitialTier(ctx) QualityTier
  }

  LgaGlassContainer ..> BackgroundQualityManager : 选型
  LgaEnterObserver ..> LgaMotion : enter/popIn
  LgaTransitionController ..> LgaMotion : 640ms 时长
  LgaEqBarsView --|> View
  PlayerActivity ..> LgaTransitionController : 进入/退出 reveal
  PlayerActivity ..> LgaEqBarsView : 40 条频谱
  PlayerActivity ..> VideoBackgroundView : 常驻视频
  PlayerActivity ..> PlayerColorBinder : 取色注入
  HomeFragmentV3 ..> LgaMotion : enter/attachPress
  HomeFragmentV3 ..> LgaHeroArtView : 接入(已写未用)
  HomeFragmentV3 ..> LgaTrendBarsView : 接入
  HomeFragmentV3 ..> LgaAvatarStackView : 接入
  SearchFragment ..> LgaGlassContainer
  LibraryFragment ..> LgaEnterObserver
  SettingsActivity ..> LgaToggleView
  PlaylistActivity ..> LgaTransitionController : 封面→播放页
```

> 说明：`LgaHeroArtView`/`LgaTrendBarsView`/`LgaAvatarStackView` 已写好但几乎未被引用，本轮**直接接入复用**（首页 Hero 黑胶、听歌统计、头像栈），不新建类。`LgaEqBarsView` 仅扩展 `setBarCount` 支持播放页 40 条频谱。

---

## 5. 程序调用流程（时序图）

### 5.1 四条入口 → 播放页（Circular Reveal + Shared Element，640ms）

```mermaid
sequenceDiagram
  participant Src as 入口(Home/Search/Library/Playlist/MiniPlayer)
  participant LgaT as LgaTransitionController
  participant PA as PlayerActivity
  participant Root as rootLayout(ivAlbumBg)
  participant SE as 系统 SharedElement

  Src->>LgaT: launch(activity, coverView, intent)
  LgaT->>LgaT: 算 coverView 全局圆心 (cx,cy)
  LgaT->>Src: 写入 intent extra KEY_REVEAL_CX/CY
  LgaT->>PA: startActivity(intent, makeSceneTransitionAnimation(coverView,"coverTransition"))

  PA->>SE: windowSharedElementEnterTransition = @transition/shared_cover (400ms)
  SE->>Root: ivAlbumBg 从源封面 FLIP 到大图位置
  PA->>PA: onCreate → setEnterSharedElementCallback
  PA->>PA: onPreDraw 监听
  PA->>LgaT: playEnterReveal(activity, rootView, ivAlbumBg)
  LgaT->>LgaT: 圆心 = extra(cx,cy) ?: ivAlbumBg.center
  LgaT->>Root: ViewAnimationUtils.createCircularReveal(0→maxR, 640ms, emphasized)
  LgaT->>Root: setLayerType(HARDWARE) 起 / NONE 收
  Note over Root: 共享元素 FLIP(400ms) 与 圆形扩散(640ms) 叠加，
  视觉从点击封面中心「破屏」展开到全屏
```

### 5.2 退出：反向收缩

```mermaid
sequenceDiagram
  participant PA as PlayerActivity
  participant LgaT as LgaTransitionController
  participant Root as rootLayout

  PA->>PA: onBackPressed / 下滑关闭
  PA->>LgaT: playExitReveal(activity, rootView, ivAlbumBg)
  LgaT->>Root: createCircularReveal(maxR→0, 640ms, accelerate)
  LgaT->>Root: setLayerType(HARDWARE)
  LgaT->>PA: onAnimationEnd → finishAfterTransition()
```

### 5.3 圆心取法约定（已拍板）

- **已拍板（四入口统一）**：入口在 `LgaTransitionController.launch()` 时计算**源封面实际 on-screen 全局圆心**（MiniPlayer 取其真实封面 `miniCoverContainer` 的屏幕坐标），写入 Intent extra `KEY_REVEAL_CX/CY`；`PlayerActivity` 优先用 extra 值作为 reveal 圆心 → MiniPlayer 从底部封面、首页卡从卡片封面「破屏」，连续性最强（PRD Q3）。
- **兜底**：若 extra 缺失（兼容旧调用），回退到播放页 `ivAlbumBg` 中心。
- **transitionName 固定为 `coverTransition`**（既有，不重命名为 `shared_cover`）。RecyclerView 列表项因同名冲突，采用「点击时动态设 `view.transitionName="coverTransition"`，返回后清除」的标准模式。

---

## 6. 有序任务列表（按依赖/风险排序 · 覆盖全 P0/P1/P2）

> 排序依据 PRD §7：T1 基础设施阻塞全部；之后按屏改造风险 低→高：歌单→搜索/资料库→首页→设置→播放页；末位 P2 打磨 + 真机 60fps 验证。每任务含「源文件 + 加什么 + 引哪个 Token/动效」，工程师可直接照做。

### T1 · 动效基础设施（P0-A，阻塞 T2–T6）🔒

- **依赖**：无 ｜ **优先级**：P0
- **源文件**：`LgaMotion.kt`(改)、`LgaGlassContainer.kt`(新)、`LgaAuroraBackgroundView.kt`(新)、`LgaEnterObserver.kt`(新)、`LgaTransitionController.kt`(新)、`res/transition/shared_cover.xml`(改 350→400)、`tokens_aurora.xml`/`tokens_aurora_dimens.xml`(补令牌)
- **子任务**：
  1. `LgaMotion` 扩展：增 `rippleOut/popIn/dropIn/slideIn/halo/pulseGlow/pulseRing/heartBeat/burst/waveMove/ringFill/shimmer/gradPan/orbitFloat/sweep/caret/spinConic/tabPop/tabIcon` + `springPhysics(stiffness,ratio)` + 统一降级闸门 `reduceEnter(view)`（L1–L3→120ms 纯 fade）、`isLowMotion(ctx)`。引 `--ease-*`/`--dur-*`/`--spring-*`（§1.1 映射表）。
  2. `LgaGlassContainer`：blur 三档（`RenderEffect` API31 / 静态模糊 bitmap / 实色），全档位画顶部内高光边（§2）。
  3. `LgaAuroraBackgroundView`：3 层光球 `auroraA/B/C`（20s/26s/22s，负 delay 错峰）+ 噪点 `lga_noise_opacity .035`。引 1.1/2.10/3.10/6.12。
  4. `LgaEnterObserver`：`RecyclerView.OnScrollListener` + 可见性判定，进视口触发 `LgaMotion.enter/popIn/dropIn`（stagger 40ms 封顶 320ms）。引 1.5/1.6/2.5/3.1/3.2/4.6/6.1。
  5. `LgaTransitionController`：`launch()`（共享元素+圆心 extra）、`playEnterReveal/playExitReveal`（640ms emphasized/accelerate，HARDWARE layer）。引 1.16/4.10（P0-7/8）。
  6. `shared_cover.xml` duration 350→400（对齐 `DUR_SLOW`）。补缺失令牌（`lga_elev_glass_inset`/`lga_surface_glass_bar`/`lga_blur_xs`/`lga_radius_screen` 等）；**令牌仅做 Light（强制浅色），若 App 已有深色模式则沿用既有、不回退不重做（已拍板）**。

### T2 · 歌单详情（最低风险，203 行）🟢

- **依赖**：T1 ｜ **优先级**：P0
- **源文件**：`PlaylistActivity.kt`(改)、`activity_playlist.xml`(改)、`item_playlist_song.xml`(改)、`LgaEqBarsView.kt`(改 setBarCount 供播放中行)、`LgaTransitionController`(接入)
- **子任务**：
  1. Header 折叠视差：滚动驱动 `scale 1→.88 + translateY + opacity`，rAF 节流（4.1/N8，P0-20）。
  2. 顶栏玻璃：`backdrop blur 0→40px` 渐变 + 标题上浮吸顶（4.2，P0-10）。
  3. 播放全部 pill：`gradPan 6s` + glow + hover 弹簧抬升（4.5，P0-21）。
  4. 歌曲列表 `riseIn` stagger 40ms（4.6）；当前播放行序号位 `eqBar` 替换（4.7/P1）。
  5. 封面 halo 双通道呼吸（4.3/P1）；行按压涟漪+scale（4.9/P1）。
  6. **封面/播放全部 → 播放页**：源封面动态设 `transitionName="coverTransition"` + `LgaTransitionController.launch()`（4.10/P0-8）。

### T3 · 搜索 + 资料库（中风险，545/551 行）🟡

- **依赖**：T1 ｜ **优先级**：P0
- **源文件**：`SearchFragment.kt`(改)、`fragment_search.xml`+`fragment_search_result_list.xml`(改)、`LibraryFragment.kt`(改)、`fragment_library.xml`(改)、`LgaGlassContainer`(用)、`LgaEnterObserver`(用)、`LgaEqBarsView`(用)、`LgaToggleView`(资料库暂无，设置用)
- **子任务（搜索）**：
  1. 输入框激活态：紫描边+4px 光环+28px 外发光+scale1.015（2.1，P0-18）。
  2. 结果列表 `riseIn` stagger + 行 hover 右移 4px+阴影升级（2.5/2.6）；播放中行 `eqBar` 4 条+染色底（2.7/P1）。
  3. 骨架屏 `shimmer 1.5s`（2.8/P1）；按压涟漪（2.9/P1）；极光背景+TabBar 延续（2.10/P0）。
  4. 源封面 `transitionName` + `launch()`（2.5 路径）。
- **子任务（资料库）**：
  1. Large Title `dropIn` +「+」`popIn`（3.1，P0-19）；分组卡 `riseIn` stagger（3.2，P0-19）。
  2. 渐变分类图标 `spin` conic 6s（3.3/P1）；行 hover 图标 scale1.12+rotate−5°（3.4/P1）。
  3. 下载进度环 `ringFill`（3.5/P1）；chevron 右移染色（3.6/P2）；播放中行 `eqBar`（3.7/P1）；行按压 scale.975+涟漪+触觉（3.8/P1）。
  4. 迷你播放器呼吸+进度 scaleX（3.9/P1）；极光 3 层（3.10/P0）。

### T4 · 首页（已部分落地，1245 行，严控回归）🟠

- **依赖**：T1 ｜ **优先级**：P0
- **源文件**：`HomeFragmentV3.kt`(改·**16 文案一字不动**)、`fragment_home_v3.xml`(改)、`LgaMotion`(enter 区块)、`LgaHeroArtView`/`LgaTrendBarsView`/`LgaAvatarStackView`(接入)、`LgaGlassContainer`(用)
- **子任务**：
  1. 极光背景接入 `LgaAuroraBackgroundView`（1.1）；Hero 模糊底 `heroBlur 8s`+扫光 `sweep 12s`（1.2/1.3，P0-9）。
  2. 顶栏滚动玻璃 + **8px 进/4px 出 迟滞**（1.4，P0-10）；Hero 入场 `riseIn`（1.5/P1）。
  3. 折叠线以下区块 `LgaEnterObserver` 进场（1.6，P0）；快捷 chips stagger+`chipPop`（1.7/P1）。
  4. 旋转黑胶 `LgaHeroArtView` 自转(暂停保留角度)（1.8，P0-11）；4 根频谱 `LgaEqBarsView`（1.9/P1）；听歌统计 `LgaTrendBarsView` 辉光（1.10/P2）。
  5. 卡片按压 `attachPress`（1.11，P0）；IconButtonGlass 涟漪 620ms（1.12/P1）；反馈 Sheet（1.13/P1·**C3 开关化**）；求宣传模态 800ms 自动弹（1.14/P1/N2）；光球 `orbFloat`（1.15/P2）。
  6. 迷你播放器呼吸+等化条（1.17/P1）；TabBar `tabPop/tabIcon`（1.18/P1）。
  7. **3 处启动 PlayerActivity 加 `LgaTransitionController.launch()`**（1.16，P0-7/8）。**C1：文案零改动，仅排版/动效。**

### T5 · 设置（1477 行，只换皮不动逻辑）🔵

- **依赖**：T1 ｜ **优先级**：P0
- **源文件**：`SettingsActivity.kt`(改)、`activity_settings.xml`(改)、`LgaToggleView.kt`(新·用)、`LgaGlassContainer`(用)
- **子任务**：
  1. 标题+分组 `dropIn` stagger（6.1/P1）。
  2. **`LgaToggleView` 替换 Material Switch**：旋钮 `springBouncy` + 轨道变色 + 开启发光 + **按压 scaleX1.18 挤压**（6.5/6.6，P0-22/N6）。`isChecked`/`setOnCheckedChangeListener` 与原 Switch API 对齐，**Activity 业务逻辑零改**。
  3. 头像 breathe 2.6s+halo（6.2/P2）；资料卡 sweep 6.5s（6.3/P2）；PRO 徽标 pulseSoft（6.4/P2）。
  4. 分段控件（6.7/P1）；滑杆 scaleX 填充（6.8/P1）；行涟漪+触觉（6.9/P1）；chevron 右移（6.10/P2）；图标 tile conic（6.11/P2）；极光背景（6.12/P1）。

### T6 · 播放页（2258 行，最高风险，组件多）🔴

- **依赖**：T1, T2, T3, T4 ｜ **优先级**：P0
- **源文件**：`PlayerActivity.kt`(改)、`activity_player.xml`(+land，改)、`LgaTransitionController`(改·reveal)、`LgaEqBarsView`(改·40 条)、`VideoBackgroundView`(改·常驻+兜底)、`PlayerColorBinder`(改·取色注入)、`LgaGlassContainer`(glass-dock)
- **子任务**：
  1. **Circular Reveal 进入/退出**（640ms）激活于 `onCreate`/`onBackPressed`（5.x 转场，P0-7）。
  2. 全屏视频背景 `VideoBackgroundView` 常驻 + scrim（5.1，决策 #2）；解码失败兜底极光 `lga_aurora_fallback`（5.2/N10）。
  3. 黑胶 `VinylDiscView` 自转(暂停保留角度)（5.3，P0-11）；盘面定向高光不随转（5.4/P1）；halo 呼吸（5.5，P0-12）；外环脉冲 `ringBreath`（5.6/P1）。
  4. 歌词 mask 边缘淡出 + 当前行取色渐变 + 350ms Overshoot 切换 + 400ms 居中滚动（5.7–5.11，P0-15）。
  5. 进度条 **scaleX 推进**（5.12，P0-14）；进度波纹 `waveMove`（5.13/P1）；发光滑块跟随（5.14/P1）。
  6. 播放键 `pulseGlow` 1600ms + 扩散环 `pulseRing` 2000ms（5.15/5.16，P0-12）；喜欢心跳 `heartBeat`（5.17/P1）+ 粒子爆散 `burst`（5.18/P1）。
  7. **40 条实时频谱** `LgaEqBarsView.setBarCount(40)`（5.19，P0-13/N4）。
  8. 上滑手柄 `grabHint`（5.20/P2）；控制中心 Sheet（5.21/P1）；**glass-dock 容器基座**（附加/P0）。
  9. 封面取色注入（5.22，`PlayerColorBinder`，P0-16）：**仅注入 halo（封面外发光）+ 顶/底 scrim + 控件染色（播放键 glow / 波形 glow），不染视频本身**（已拍板）。

### T7 · P2 打磨 + 60fps 真机验收 ✅

- **依赖**：T2, T3, T4, T5, T6 ｜ **优先级**：P2
- **源文件**：跨屏 + `BackgroundQualityManager`(验证降级)、真机 `120332d0`
- **子任务**：
  1. 收尾 P2 余项（1.10/1.15/2.2/2.3/3.6/4.4/4.8/5.20/6.2–6.4/6.10–6.11/N3 等）。
  2. `BackgroundQualityManager` 三档在真机验证：高配 `RenderEffect` 真模糊 / 中配 faux-glass / 低配实色，确认无持续掉帧（G3）。
  3. Profile GPU Rendering 条形图全绿；L0/L4 在 `reducedMotion` 下关闭、L1–L3 降 120ms fade（G1）。
  4. 零回归：12 入口功能可用、撒娇文案 0 删除、目录零冲突（G4）。

> **任务条数说明**：共 **7 个依赖有序主任务**（T1 阻塞 T2–T6，T7 末位），每主任务含文件级子任务覆盖 PRD 全 24 P0 / 26 P1 / 14 P2。为兼顾「粒度够工程师直接照做」与「按依赖/风险排序」，刻意超过通用模板的 5 任务上限 —— 这是本阶段按屏改造风险拆解的必需粒度（团队铅 briefing 明确要求）。

---

## 7. 依赖包列表

| 包 | 是否新增 | 版本/来源 | 用途 | 权衡 |
|---|---|---|---|---|
| （framework）`ViewAnimationUtils` / `RenderEffect` / `PathInterpolator` / `ActivityOptionsCompat` | 否 | Android SDK / AndroidX | 转场、blur、缓动 | 零依赖，首选 |
| `androidx.dynamicanimation:dynamicanimation` | **可能新增** | `1.0.0`（AndroidX 官方） | 仅手势物理弹簧（`LgaToggleView`/Sheet 拖拽） | 非 Compose、非第三方；若判定脚本 bezier 已够则用不到 |
| 第三方 BlurView（e.g. Dimezis/BlurView） | **不引入** | — | — | 与复杂 View 树耦合风险高；用 `RenderEffect`+静态模糊 bitmap 替代 |
| `RenderScript` | 不引入 | 已废弃 | — | 静态模糊 bitmap 用简单 StackBlur 或预烘焙 drawable |

**最低版本**：`minSdk=21`（已确认）。`RenderEffect` 仅 API31+ 生效，低版本走降级档（§2.1），功能不缺失。

---

## 8. 共享知识（跨文件约定）

- **常量唯一源**：Kotlin 侧动画常量/调度全在 `LgaMotion.kt`；资源侧令牌在 `tokens_aurora.xml`(色) / `tokens_aurora_dimens.xml`(距/时长/圆角/按压) / `interpolator/lga_ease_*`(曲线)。`LgaMotion` 的 `DUR_*` const 与 XML `lga_dur_*` integer **必须逐值对齐**，新增时长先加 XML 再在 `LgaMotion` 镜像 const。
- **命名规范**：所有新增动画资源 `lga_` 前缀（`lga_ripple_out` 等）；新增 Kotlin 类 `Lga` 前缀；新增 drawable `lga_`；新增 color `lga_`（既有）。禁止 `ui/home/`、`ui/player/`、`ui/library/` 平级子包（C6）。
- **prefers-reduced-motion 统一接入**：所有脚本动画入口先查 `LgaMotion.reducedMotion(ctx)`（读 `ANIMATOR_DURATION_SCALE==0`）。L0/L4 直接不播；L1–L3 走 `LgaMotion.reduceEnter(view)`（120ms 纯 fade）。新增 `rippleOut/popIn/...` 首批统一内置该闸门，禁止各自判断。
- **触觉反馈**：L2 行按压 / Toggle 切换统一 `performHapticFeedback(LONG_PRESS)`（PRD 3.8/6.9/6.5）。
- **零硬编码**：新增代码禁止裸写色值/时长/圆角，一律引用 `lga_*` 资源（G2）。
- **共享元素 transitionName**：固定 `coverTransition`；列表项点击时动态赋值、返回清除。
- **玻璃降级**：任何玻璃容器用 `LgaGlassContainer`，由 `BackgroundQualityManager` 自动选档，业务代码不手判机型。

---

## 9. 不冲突策略（改什么 / 绝对不动什么）

**绝对不动（一票否决项）**：
- `HomeFragmentV3.kt` 中 **16 处 emoji 撒娇文案字符串**（C1）—— 可改排版字号、入场动效、可同语气追加，**绝不删改原字符串**。
- `res/anim/feedback_banner_pulse.xml` —— **保留不删**（C3）；横幅改为可配置开关，默认关，文案如需迁移原样迁入新 Sheet（不削弱）。
- `transitionName` 值 `coverTransition` —— 不重命名为 `shared_cover`（既有的 `shared_cover.xml` 是 Transition *资源*，非 transitionName）。
- `ui/` 扁平结构 —— 不新建 `ui/home/`、`ui/player/`、`ui/library/` 等子包；新增只落 `ui/view/lga/`、`ui/anim/`、`res/anim/`。
- `CosmicBackgroundView` / `VideoBackgroundView` —— 不删；播放背景经 `PlayerBackground` 接口三档共存（C4）。
- **不引入 Compose 依赖**；色彩以 DESIGN.md 为唯一准绳（plan.md §2.1–2.5 iOS 灰过期）。

**可改（在既有文件内扩展，不新建重复类）**：
- `LgaMotion` / `LgaEqBarsView` / `VideoBackgroundView` / `PlayerColorBinder` —— 方法扩展。
- `LgaHeroArtView` / `LgaTrendBarsView` / `LgaAvatarStackView` —— 直接接入首页，不复写。
- 各 Fragment/Activity 仅新增 LGA 组件引用与转场调用，既有业务逻辑（尤其 Settings 1477 行）保持不动。

---

## 10. 决策记录（原待明确 4 条，均已拍板 · 全选推荐项）

1. **深色模式（Q2/C8）** → **仅做浅色**。若 App 当前已有深色模式，不回退、沿用既有深色；本轮不重做深色（设计稿无 Dark 令牌）。令牌工作仅 Light。
2. **播放页取色注入落点（5.22）** → **halo（封面外发光）+ 顶/底 scrim + 控件染色（播放键 glow / 波形 glow），不染视频本身**。
3. **退出转场时长** → **640ms**，与进入 Circular Reveal 对称（进入 reveal 640 / 退出 reveal 640 / 共享元素 400 对齐 DESIGN.md L3）。
4. **MiniPlayer→播放页圆心** → **捕获 MiniPlayer 实际封面 on-screen 坐标，经 Intent extra 传入 PlayerActivity** 作为 reveal 圆心（四入口统一传 extra，§5.3）。

> 上述 4 条决策已并入 §0 / §5.3 / §6（T1 / T6），本文档即为**最终版**。

---

> **交付物**：本文档 `docs/lga-redesign/02-ARCH.md`（架构+任务分解）；配套类图 `02-class-diagram.mermaid`、时序图 `02-sequence-diagram.mermaid` 同目录，供工程师渲染。
> **约束遵守自检**：C1✓ C6✓ 色彩 DESIGN.md✓ 无 Compose✓ transitionName=coverTransition✓ feedback_banner_pulse 保留✓ 优先复用 LGA 五件套✓ 转场 640ms(进/出)✓ 播放页始终视频✓ 深色不回退✓ 取色不染视频✓。
