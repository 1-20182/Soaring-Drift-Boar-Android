# MelodyFlow · Liquid Glass Aurora 重设计 增量 PRD

> **文档版本** v1.0 ｜ **作者** 许清楚（产品经理）｜ **阶段** 需求定义（Phase 0 → Phase 1 交接）
> **上游依据** `design/DESIGN.md`（Design Token v1）、`design/melodyflow-redesign-final.html`（3380 行高保真原型）、`design/melodyflow-redesign-plan.md`、`design/REVIEW-GUIDE.md`
> **下游交付** 软件架构师（阶段 2 架构设计与任务分解）

---

## 0. 项目信息

| 项 | 值 |
|---|---|
| Language | 中文（简体） |
| 技术栈 | Android **View 体系** + Kotlin（**非 Compose**，沿用既有 185 个 .kt / 65 个 layout） |
| 包根 | `com.melodyflow.app` |
| Project Name | `lga_redesign` |
| 文档定位 | **增量 PRD** —— 只描述「设计稿要求 vs 现有实现」的差量，不重述已实现功能 |

### 原始需求复述

> 根据 `D:\melodyflow-android\design` 目录的设计原型完善应用。要求完美实现设计稿中的所有元素；不要与软件中既定的目录做冲突；设计稿有而软件没有的功能可以新增；**重中之重是实现与设计稿相同的动画演示、动画表现，凸显软件的高级感**。

三条硬诉求按权重排序：

1. **动画表现 1:1 还原（最高权重）**
2. 完美实现设计稿中的所有元素
3. 设计稿有、软件没有的功能 → 允许新增

约束：不得与既有目录结构 / 既有功能冲突。

---

## 1. 产品目标

**一句话目标：** 把 Liquid Glass Aurora 设计语言从「首页局部落地」推进到「6 屏全量落地」，以 **85 个动效点的 1:1 还原** 为核心验收物，让 MelodyFlow 在保持二次元活力人设的前提下获得 Apple 级的高级质感。

| # | 目标 | 可验收标准 |
|---|---|---|
| G1 | **动效 1:1 还原（核心）** | 原型标注的 85 个动效点，在真机 `120332d0` 上逐条可见、时长/缓动/层级与 Design Token §6 一致；抽检 20 条误差 ≤ 10% |
| G2 | **Design Token 100% 引用** | 六类令牌（色彩/排版/圆角/阴影/间距/动效）全部落为 `res/values/*.xml` 资源，新增代码 **零硬编码裸值** |
| G3 | **60fps 流畅度** | 循环动效仅动 `transform/opacity/filter`；Profile GPU Rendering 无持续越线；低端机经 `BackgroundQualityManager` 自动降级 |
| G4 | **零回归、零目录冲突** | 既有 12 个屏幕入口功能全部可用；**撒娇/活力文案 0 删除**；不新建与既有平级的重复目录 |
| G5 | **转场高级感** | Circular Reveal + Shared Element 转场覆盖「首页卡片 / 搜索结果 / 歌单 / MiniPlayer → 播放页」四条路径 |

---

## 2. 逐屏元素与动效清单（主体）

### 2.0 数据来源与覆盖度说明（如实标注）

| 项 | 数值 | 说明 |
|---|---|---|
| 原型 `@keyframes` 定义总数 | **48** | Grep 全量提取自 `melodyflow-redesign-final.html` |
| 其中「原型外壳专用」 | **10** | `orbDriftA/B` `blink` `gradPan`(页面标题) `seDemo` `crDemo` `stgDemo` `screenIn` `dashFlow` `nodeGlow` —— 属网页演示外框与图例，**不需移植到 App** |
| 需 Android 实现的 keyframes | **38** | 下表逐条映射 |
| REVIEW-GUIDE 声称动效数 | **85** | 首页 18 · 搜索 11 · 资料库 11 · 歌单 11 · 播放页 22 · 设置 12 |
| **备注面板实际列出条目** | **82** | 首页 18 · 搜索 **10** · 资料库 **10** · 歌单 **10** · 播放页 22 · 设置 12 |
| **差额** | **3** | s2 / s3 / s4 各声明 11 条但实际只列 10 条。**本 PRD 覆盖全部 82 条实列条目**，缺失 3 条已列入「待确认问题 Q1」 |

**层级图例（Design Token §6）**：L0 背景层 · L1 内容进入层 · L2 交互反馈层 · L3 转场层 · L4 循环层

**现状图例**：`已实现` · `部分` · `未实现` · `冲突`

**全局缓动令牌速查**：
`--ease-standard` = `cubic-bezier(.2,0,0,1)` · `--ease-decelerate` = `cubic-bezier(.05,.7,.1,1)` · `--ease-accelerate` = `cubic-bezier(.3,0,1,1)` · `--ease-emphasized` = `cubic-bezier(.2,0,0,1)`@400-500ms · `--ease-spring-soft` = `cubic-bezier(.22,.9,.3,1.02)` · `--ease-spring-bouncy` = `cubic-bezier(.18,1.1,.32,1.28)`

---

### 2.1 屏① 首页 / 发现（`#s1`）— 18 个动效

**承载页**：`ui/MainActivity.kt` + `ui/HomeFragmentV3.kt`（1245 行）/ `layout/fragment_home_v3.xml`
**现状总评**：**部分落地**。已引用 `LgaMotion`、`LgaTrendBarsView`、`lga_dur_loop_sheen`；但 `LgaHeroArtView` / `LgaEqBarsView` / `LgaAvatarStackView` 三个已写好的组件**尚未接入**。

| # | 元素名 | 视觉规格（Token） | 挂载动效（名·触发·时长·缓动·层级） | 现状 | 优先级 |
|---|---|---|---|---|---|
| 1.1 | 极光背景 `.aur .a1/.a2/.a3` | `--grad-aurora-bg`、`--noise-opacity .035` | `auroraA/B/C`·常驻·20s / 26s(×1.3) / 22s(×1.1)·`linear infinite alternate`·**L0**；3 层用 negative delay 打散 | 部分 | **P0** |
| 1.2 | Hero 模糊底 `.hero-blurbg` | 封面取色源 + `--blur-lg 40px` | `heroBlur`·常驻·`--dur-loop-hero 8000ms`·`ease-standard infinite alternate`·**L0**；scale 1.40→1.44 | 未实现 | **P0** |
| 1.3 | Hero 扫光 `.hero-sheen` | `--border-glass`、`--elev-glass-inset` | `sweep`·常驻·`--dur-loop-sheen 12000ms`·`ease-standard infinite`·**L0**；translateX + skewX(-18deg) | 部分 | **P0** |
| 1.4 | 顶栏 `.topbar` 滚动态 | `--surface-glass-bar .72`+`--blur-lg`；`--elev-bar` → `--elev-bar-scrolled` | 滚动 >8px 加 `.is-scrolled`·`--dur-medium 240ms`·`ease-standard`·**L2**；**迟滞 8px 进 / 4px 出** | 未实现 | **P0** |
| 1.5 | Hero 入场 `.hero-in` | `--radius-xl 24` | `riseIn`·首帧·`--dur-medium 240ms`·`ease-decelerate`·**L1**；opacity 0→1 + translateY 12→0 + scale .98→1 | 部分 | P1 |
| 1.6 | 折叠线以下区块 `.anim` | — | `riseIn`/`slideIn`/`popIn`·**IntersectionObserver 进视口加 `.is-in`**·240ms·`decelerate`·**L1**；stagger 40ms，**封顶 `--stagger-cap 320ms`** | 未实现 | **P0** |
| 1.7 | 快捷 chips `.chiprow .chip` | `--radius-full`、`--surface-3` | 横向 stagger 滑入 (`slideIn`) + 点击 `.on-soft` 回弹 (`chipPop` 240ms `spring-bouncy`)·**L1/L2** | 部分 | P1 |
| 1.8 | 旋转黑胶 `.disc` | `--radius-full` | `spin`·播放中·`--dur-loop-vinyl 12000ms`·`linear infinite`·**L4**；**暂停时 `paused` 保留角度**（不可归零） | 部分 | **P0** |
| 1.9 | 4 根频谱条 `.disc-eq` | `--brand-accent-cyan`、`--glow-wave` | `eqBar`·播放中·900ms·`ease-standard infinite alternate`·**L4**；4 根独立周期 + 负 delay 错相 | 部分 | P1 |
| 1.10 | 听歌统计 `.tr-bars` | `--grad-aurora` | `pulseGlow`·常驻·`--dur-loop-breath 1600ms`·`ease-standard infinite`·**L4**；filter drop-shadow 呼吸 | 部分 | P2 |
| 1.11 | 卡片按压 `.gcard/.rcard/.mgcard` | `--press-scale-card 0.96`、`--state-pressed` | scale(.96) 回弹·按下·`--dur-fast 160ms`·`ease-spring-bouncy`·**L2** | 部分 | **P0** |
| 1.12 | IconButtonGlass `.iconbtn` | `--surface-glass-soft .50`+`--blur-xs 8px`；热区 `--touch-min 44px` | `rippleOut`·点击·**620ms**·`ease-decelerate forwards`·**L2**；scale→2.6 + opacity→0 | 未实现 | P1 |
| 1.13 | 反馈 Sheet `.sheet` | `--surface-glass-strong .78`+`--blur-glass-strong 48px`、`--radius-sheet 28` | translateY 上滑·点顶栏反馈图标·`--dur-slow 400ms`·`ease-emphasized`·**L3** | 冲突 | P1 |
| 1.14 | 求宣传模态 `.promo-card` | `--modal-w 313px`、`--scrim`+`--blur-md`、`--elev-4` | scrim 淡入 + 卡片弹性入场·**进入 800ms 自动弹一次**·`ease-spring-soft`·**L3**；**延迟 240ms 接手焦点** | 未实现 | P1 |
| 1.15 | 求宣传光球 `.promo-orb` | `--orb-size 72px`、`--grad-orb`（作用域 `#s1`） | `orbFloat`·常驻·`--dur-loop-float 3000ms`·`alternate` + `halo` 呼吸 1600ms·**L4** | 未实现 | P2 |
| 1.16 | 圆形扩散转场 | `--dur-xslow 640ms` | `circReveal`·点歌 → 播放页·640ms·`ease-emphasized forwards`·**L3**；共享元素 FLIP | **未实现** | **P0** |
| 1.17 | 迷你播放器 `.mini-player` | `--surface-glass .62`、`--radius-xl`、`--elev-3`、高 60 贴导航上方间隙 8 | `breathe` 封面呼吸 1600ms + `eqBar` 等化条 + 进度 **scaleX** 实时推进·**L4** | 部分 | P1 |
| 1.18 | TabBar `.tabbar` | `--surface-glass`、`--radius-full`、导航 64+安全区 24 | `tabPop` 背景弹入 + `tabIcon` 图标弹跳·切 Tab·`--dur-slow 400ms`·`ease-spring-bouncy both`·**L4/L1**；`.tb-dot` 发光指示点 | 部分 | P1 |

---

### 2.2 屏② 搜索（`#s2`）— 声明 11 / 实列 10

**承载页**：`ui/SearchFragment.kt`（545 行）/ `layout/fragment_search.xml` + `fragment_search_result_list.xml`
**现状总评**：**弱落地**。仅引用了 `lga_*` 色彩令牌与 `StaggerItemAnimator`，动效体系未建立。

| # | 元素名 | 视觉规格（Token） | 挂载动效（名·触发·时长·缓动·层级） | 现状 | 优先级 |
|---|---|---|---|---|---|
| 2.1 | 输入框激活态 `.sfield.focused` | `--brand-primary` 描边、`--focus-ring 4px`、`--radius-full` | 紫描边 + 4px 光环 + **28px 外发光** + `scale 1.015`·聚焦·`--dur-fast 160ms`·`ease-standard`·**L2** | 未实现 | **P0** |
| 2.2 | 光标 `.caret` | `--brand-primary` | `caret`·聚焦常驻·**1.06s**·`step-end infinite`·**L4** | 未实现 | P2 |
| 2.3 | 清空键 `.clear-btn` | `--surface-3`、`--radius-full` | hover/按压 **rotate 90° + scale 1.15**·160ms·`ease-spring-bouncy`·**L2** | 未实现 | P2 |
| 2.4 | 历史 chips `.chip` | `--radius-full`、`--surface-3` | `popIn`·进入·240ms·**stagger 40ms 逐个弹出**·`ease-spring-bouncy`·**L1** | 部分 | P1 |
| 2.5 | 结果列表 `.res-card` | 每行独立玻璃卡 `--surface-glass`、`--radius-md 12`、`--elev-1` | `riseIn` 逐项 stagger·结果返回·240ms·`decelerate`·**L1**（封顶 320ms） | 部分 | **P0** |
| 2.6 | 结果行 hover/按压 | `--state-hover`、`--elev-1`→`--elev-2` | **右移 4px + 阴影升级**·160ms·`ease-standard`·**L2** | 未实现 | P1 |
| 2.7 | 播放中行 `.is-playing` | `--state-selected .10`、`--grad-aurora` 染色底 | `eqBar` **4 条等化条** + 品牌染色渐变底·播放中·900ms·`infinite alternate`·**L4** | 未实现 | P1 |
| 2.8 | 骨架屏 `.skel` | `--surface-3`、`--radius-md` | `shimmer`·加载态·**1.5s**·`ease-standard infinite`·**L4**；translateX -100%→200% | 未实现 | P1 |
| 2.9 | 按压涟漪 | `--state-ripple .22` | `rippleOut`·按下·`--dur-fast 160ms`·`decelerate forwards`·**L2**；scale 0→2.6 + opacity 衰减 | 未实现 | P1 |
| 2.10 | 极光背景 + TabBar 延续 | 同 1.1 / 1.18 | `auroraA/B/C` **L0** + TabBar 活跃态 **L4**（跨屏一致性） | 部分 | **P0** |

---

### 2.3 屏③ 资料库（`#s3`）— 声明 11 / 实列 10

**承载页**：`ui/LibraryFragment.kt`（551 行）/ `layout/fragment_library.xml`
**现状总评**：**基本未落地**。仅 `StaggerItemAnimator`，零 LGA 组件引用。**内部日志已明确列为「完整 LGA 视觉重做」剩余待办 → 本轮重点。**

| # | 元素名 | 视觉规格（Token） | 挂载动效（名·触发·时长·缓动·层级） | 现状 | 优先级 |
|---|---|---|---|---|---|
| 3.1 | Large Title `.t-display` + 右上「+」 | Display 34/700/40/-0.6 | `dropIn`（translateY -16→0）+ 「+」`popIn`（scale .84→1）·进入·240ms·`decelerate`·**L1** | 未实现 | **P0** |
| 3.2 | 分组卡 `.grp` | `--surface-1`、`--radius-lg 16`、`--elev-1`、`--sp-4` | `riseIn` stagger 进入·进入·240ms·**iOS grouped section 节奏**·**L1**（封顶 320ms） | 部分 | **P0** |
| 3.3 | 渐变分类图标 `.lib-tile` | 各类专属渐变（`.tl-like/.tl-local/.tl-dl/.tl-recent/.tl-artist/.tl-set`）、`--radius-md` | `spin` **内部 conic 高光常转**·常驻·**6s**·`linear infinite`·**L4** | 未实现 | P1 |
| 3.4 | 行 hover `.row` | `--state-hover`、专属品牌光晕 | 图标 **scale 1.12 + rotate −5°** + 专属光晕·hover/按压·160ms·`ease-spring-bouncy`·**L2** | 未实现 | P1 |
| 3.5 | 下载进度环 `.ring` | `--brand-primary`、SVG stroke | `ringFill`·下载中·**3.4s**·`ease-standard infinite`·**L4**；`stroke-dashoffset 64→6` | 未实现 | P1 |
| 3.6 | chevron `.chev` | `--text-tertiary-aa` → `--brand-primary` | hover **右移 4px 并染品牌色**·160ms·`ease-standard`·**L2** | 未实现 | P2 |
| 3.7 | 歌单行播放中 | `--state-selected`、`--brand-accent-cyan` | `eqBar` 等化条替换缩略图角标·播放中·900ms·`infinite alternate`·**L4** | 未实现 | P1 |
| 3.8 | 行按压 | `--press-scale` **0.975**、`--state-ripple` | scale .975 + 涟漪·按下·160ms·`ease-spring-bouncy`·**L2**；**配 `performHapticFeedback` 触觉** | 未实现 | P1 |
| 3.9 | 迷你播放器 `.mini-player` | 同 1.17 | `breathe` 呼吸 + 进度 scaleX 推进·**L4** | 部分 | P1 |
| 3.10 | 极光背景 3 层 | 同 1.1 | `auroraA/B/C`·常驻·20s/26s/22s·`linear infinite alternate`·**L0** | 未实现 | **P0** |

---

### 2.4 屏④ 歌单详情（`#s4`）— 声明 11 / 实列 10

**承载页**：`ui/PlaylistActivity.kt`（**仅 203 行**）/ `layout/activity_playlist.xml` + `item_playlist_song.xml`
**现状总评**：**基本未落地**，且宿主 Activity 体量最小，改造空间最大、风险最低。

| # | 元素名 | 视觉规格（Token） | 挂载动效（名·触发·时长·缓动·层级） | 现状 | 优先级 |
|---|---|---|---|---|---|
| 4.1 | Header 折叠 `.pl-hero` | 封面 `--radius-xl 24` | **滚动驱动** scale 1→.88 + translateY + opacity·滚动·**rAF 节流**·`ease-standard`·**L2/L3** | 未实现 | **P0** |
| 4.2 | 顶栏玻璃 `.pl-topbar` | `--surface-glass-bar`、`--blur-lg` | `backdrop-filter` **blur 0→40px 渐变** + 标题 translateY(8→0) 上浮吸顶·滚动·240ms·`ease-standard`·**L2** | 未实现 | **P0** |
| 4.3 | 封面光晕 `.pl-halo` | `--glow-halo 0 0 56px` | `halo`·常驻·`--dur-breath 1600ms`·`ease-standard infinite`·**L4**；**scale + opacity 双通道**（1→1.07 / .42→.62） | 未实现 | P1 |
| 4.4 | 封面 conic 折射 `.cwrap` | conic-gradient 高光 | `spin`·常驻·**6-8s**·`linear infinite`·**L4** | 未实现 | P2 |
| 4.5 | 「播放全部」`.pill` | `--grad-cta-aa`、`--radius-full`、`--glow-primary` | `gradPan` **渐变位移 6s** + 发光 + hover **弹簧抬升**·常驻/hover·`linear alternate` + `spring-soft`·**L4/L2** | 未实现 | **P0** |
| 4.6 | 歌曲列表 `.row` | `--radius-md`、去 divider 改独立卡 | `riseIn` **stagger 40ms 逐行进入**·进入·240ms·`decelerate`·**L1**（封顶 320ms） | 部分 | **P0** |
| 4.7 | 当前播放行 `.playing` | `--state-selected`、`--brand-accent-cyan` | **序号位 `.songnum` 被 `eqBar` 等化条替换**·播放中·900ms·`infinite alternate`·**L4** | 未实现 | P1 |
| 4.8 | 滚动提示 `.scroll-hint` | `--text-tertiary-aa` | `floatHint` 上下浮动·常驻·**2.2s**·`ease-standard infinite`·**L4** | 未实现 | P2 |
| 4.9 | 行按压 | `--press-scale-card .96`、`--state-ripple` | 涟漪 + scale·按下·160ms·`ease-spring-bouncy`·**L2** | 未实现 | P1 |
| 4.10 | 点击封面 / 播放全部 → 播放页 | `--dur-xslow 640ms` | `circReveal` **共享元素 + 圆形扩散转场**·点击·640ms·`ease-emphasized forwards`·**L3** | **未实现** | **P0** |

---

### 2.5 屏⑤ 播放页（`#s5`）— 22 个动效 ★ 动效密度最高

**承载页**：`ui/PlayerActivity.kt`（**2258 行**）/ `layout/activity_player.xml`（+ `layout-land/`）
**现状总评**：**组件基础最好、集成度最低**。已引用 `VideoBackgroundView` `VinylDiscView` `LyricStageView` `ParticleProgressView` `PlayerColorBinder` `CosmicBackgroundView` 六大组件，但**未按 LGA 规范编排**，且 Circular Reveal 完全缺失。**内部日志列为「完整 LGA 视觉重做」剩余待办 → 本轮重点。**

| # | 元素名 | 视觉规格（Token） | 挂载动效（名·触发·时长·缓动·层级） | 现状 | 优先级 |
|---|---|---|---|---|---|
| 5.1 | 全屏视频背景 `.p-videobg` | 素材 `design/bg_scenery_1.mp4`、`--scrim rgba(22,19,31,.32)` | 静音循环播放 + 暗色 scrim·常驻·**L0**；对齐既有 `VideoBackgroundView` | 部分 | **P0** |
| 5.2 | 视频兜底 `.pv-fallback` | `--grad-aurora-bg` | **加载失败自动回落 CSS 动态极光渐变**·异常·20s`linear infinite`·**L0** | 未实现 | P1 |
| 5.3 | 黑胶唱片 `.vinyl` | `--radius-full`、`.vinyl-label`/`.vinyl-hole` | `spin`·播放中·**8s**·`linear infinite`·**L4**；**播放转 / 暂停停**（对齐 `VinylDiscView`） | 部分 | **P0** |
| 5.4 | 盘面定向高光 `.vinyl-gloss` | 线性高光叠层 | **不随唱片旋转**（固定光源反射，反向补偿旋转）·常驻·**L4** | 未实现 | P1 |
| 5.5 | 光晕 halo `.p-halo` | `--glow-halo` | `halo`·播放中·`--dur-breath 1600ms`·`infinite`·**L4**；scale→1.07 + opacity .42↔.62 | 部分 | **P0** |
| 5.6 | 外环脉冲 `.p-ring` | `--brand-primary-bright` | `ringBreath`·播放中·**2400ms**·`ease-standard infinite`·**L4**；scale + opacity **反向** | 未实现 | P1 |
| 5.7 | 歌词容器 `.lyricbox` | 上下 mask 线性渐变 | **容器上下边缘 mask 淡出**·常驻·**L0/L1** | 部分 | **P0** |
| 5.8 | 当前歌词行 `.ly.cur` | 歌词专用 20/600/30；封面取色渐变（白→`#6750A4`） | **取色渐变文字 + 圆角半透明底 + 溢光**·行切换·**L4** | 部分 | **P0** |
| 5.9 | 已唱/未唱行 | 17/500/28；alpha **.5 / .35** | 静态透明度分层·常驻·**L1** | 部分 | P1 |
| 5.10 | 歌词行切换 | — | **350ms 平滑淡变** color/alpha/scale·行切换·`Overshoot`·**L4** | 部分 | **P0** |
| 5.11 | 歌词容器滚动 | — | **400ms `decelerate` 平滑滚动使当前行居中**·行切换·**L1** | 部分 | **P0** |
| 5.12 | 进度条 `.p-prog .fill` | `--brand-primary`、`--radius-full` | **scaleX 实时推进（绝不动 width）**·播放中·`linear`·**L4** | 部分 | **P0** |
| 5.13 | 进度波纹 `.wave` | `--glow-wave 0 0 12px` | `waveMove`·播放中·**1.1s**·`linear infinite`·**L4**；translateX 0→-20px | 未实现 | P1 |
| 5.14 | 发光滑块 `.knob` | `--glow-primary`、白色 14dp + 阴影 | **translateX 跟随** + glow·播放中·`linear`·**L4** | 部分 | P1 |
| 5.15 | 播放键脉冲发光 `.playbtn` | `--glow-primary 0 0 24px` | `pulseGlow`·播放中·`--dur-loop-breath 1600ms`·`infinite`·**L4**；box-shadow 呼吸 | 部分 | **P0** |
| 5.16 | 播放键扩散环 | `--brand-primary-bright` | `pulseRing`·播放中·**2000ms**·`ease-decelerate infinite`·**L4**；scale 1→1.42 / opacity→0 | 未实现 | **P0** |
| 5.17 | 喜欢按钮心跳 `.like-btn` | `--like #FA2E4E`、`--glow-like` | `heartBeat`·已喜欢常驻·**1500ms**·**双段 scale**（14% →1.22, 28% →1）·**L4** | 未实现 | P1 |
| 5.18 | 喜欢粒子爆散 `.like-burst` | `--glow-like` | `burst`·点击喜欢·**620ms**·`ease-decelerate forwards`·**L2**；**6 向 translate + scale 衰减** | 未实现 | P1 |
| 5.19 | 实时频谱 `.spectrum` | `--brand-accent-cyan`、`--glow-wave` | `eqBar`·播放中·**1s**·`infinite alternate`·**L4**；**40 条独立周期 scaleY** | 未实现 | **P0** |
| 5.20 | 上滑手柄 `.p-grab` | `--radius-full`、`--text-tertiary` | `grabHint`·常驻·**2.4s**·`ease-standard infinite`·**L4**；translateY -4px + opacity .7↔1 | 未实现 | P2 |
| 5.21 | 控制中心 Sheet `.sheet` | `--surface-glass-strong`+`--blur-glass-strong 48px`、`--radius-sheet 28`、`--elev-4` | translateY 升起 + **遮罩模糊**·上滑·`--dur-slow 400ms`·`ease-emphasized`·**L3** | 部分 | P1 |
| 5.22 | 封面取色注入 | `--surface-tint`、`--grad-aurora-bg` | **切歌时 halo / 极光背景随专辑主色渐变**·切歌·400ms·`ease-standard`·**L0/L4**；对齐既有 `PlayerColorBinder` | 部分 | **P0** |

> **附加（跨屏 P0）**：`.glass-dock` 玻璃控制坞（`--surface-glass` + `--blur-lg` + `--elev-glass` 内高光）为播放页容器基座，是 5.12–5.19 的挂载父层，需先于子动效实现。

---

### 2.6 屏⑥ 设置（`#s6`）— 12 个动效

**承载页**：`ui/SettingsActivity.kt`（**1477 行**）/ `layout/activity_settings.xml`
**现状总评**：**零 LGA 引用**。但体量大、既有功能密集，改造需**只换皮不动逻辑**，风险控制优先。

| # | 元素名 | 视觉规格（Token） | 挂载动效（名·触发·时长·缓动·层级） | 现状 | 优先级 |
|---|---|---|---|---|---|
| 6.1 | 标题 + 分组 | Display 34/700；`--radius-lg`、`--elev-1` | `dropIn` 标题 + **各分组 stagger 进入**·进入·240ms·`decelerate`·**L1**（封顶 320ms） | 未实现 | P1 |
| 6.2 | 头像 `.set-av` | `--radius-full`、`--glow-halo` | `breathe` **呼吸缩放 2.6s** + `halo` 光晕·常驻·`ease-standard infinite`·**L4** | 未实现 | P2 |
| 6.3 | 资料卡 `.set-profile` | `--surface-glass`、`--radius-xl` | `sweep` **扫光 6.5s 划过**·常驻·`ease-standard infinite`·**L4** | 未实现 | P2 |
| 6.4 | PRO 徽标 `.badge-pro` | `--grad-aurora`、`--radius-full`、Micro 11/600 | `pulseSoft` **脉冲 2.4s**·常驻·`ease-standard infinite`·**L4**；opacity 1↔.82 + scale 1↔1.05 | 未实现 | P2 |
| 6.5 | 绿色 Toggle `.toggle` | `--success #23A26B`、`--radius-full` | **旋钮 translateX 弹簧 + 轨道变色 + 开启发光**·切换·240ms·`ease-spring-bouncy`·**L2** | 未实现 | **P0** |
| 6.6 | Toggle 按压形变 | — | **scaleX 1.18 挤压形变（拟物手感）**·按下·`--dur-fast 160ms`·`ease-spring-bouncy`·**L2** | 未实现 | **P0** |
| 6.7 | 分段控件 `.seg` | `--surface-3`、`--radius-full`、`--state-selected` | 指示块滑动切换 + **按压 scale .9**·切换·240ms·`ease-spring-soft`·**L2** | 未实现 | P1 |
| 6.8 | 滑杆 `.slider` `.sk` | `--brand-primary`、`--glow-primary` | **实时 scaleX 填充 + 发光滑块跟随**·拖动·`linear`·**L2/L4** | 未实现 | P1 |
| 6.9 | 行按压涟漪 `.row` | `--state-ripple .22` | `rippleOut`·按下·160ms·`decelerate forwards`·**L2**；**配触觉反馈** | 未实现 | P1 |
| 6.10 | chevron `.chev` | `--text-tertiary-aa` | hover **右移 4px**·160ms·`ease-standard`·**L2** | 未实现 | P2 |
| 6.11 | 图标 tile `.lib-tile` | 分类渐变、`--radius-md` | `spin` **conic 高光常转**·常驻·**6s**·`linear infinite`·**L4** | 未实现 | P2 |
| 6.12 | 极光背景 3 层 | 同 1.1 | `auroraA/B/C`·常驻·**L0** | 未实现 | P1 |

---

### 2.7 动效覆盖度汇总

| 屏 | 声明 | 实列 | 本 PRD 覆盖 | 已实现 | 部分 | 未实现 | 冲突 |
|---|---|---|---|---|---|---|---|
| ① 首页 | 18 | 18 | **18** | 0 | 10 | 7 | 1 |
| ② 搜索 | 11 | 10 | **10** | 0 | 3 | 7 | 0 |
| ③ 资料库 | 11 | 10 | **10** | 0 | 2 | 8 | 0 |
| ④ 歌单 | 11 | 10 | **10** | 0 | 1 | 9 | 0 |
| ⑤ 播放页 | 22 | 22 | **22** | 0 | 13 | 9 | 0 |
| ⑥ 设置 | 12 | 12 | **12** | 0 | 0 | 12 | 0 |
| **合计** | **85** | **82** | **82（96.5%）** | **0** | **29** | **52** | **1** |

> **结论**：无任何动效达到「完整实现」标准；29 条部分落地（多为组件已存在但未按 Token 规范编排）；**52 条完全空白**。工作量重心在 ③④⑥ 三屏（30 条中 29 条未实现）。

---

## 3. 新功能识别（设计稿有 · 软件没有）

| # | 功能 | 设计稿依据 | 软件现状 | 建议 | 理由 |
|---|---|---|---|---|---|
| N1 | **Circular Reveal 圆形扩散转场** | s1/s4/s5，`circReveal` 640ms + `revealOut` 400ms；plan.md §3 附完整 Kotlin 示例 | `createCircularReveal` **全库 0 引用**；`transition/shared_cover.xml` 与 `transitionName` 已就位但未生效 | **新增（P0）** | 用户「重中之重」诉求的最强代表；plan.md 已给出可直接落地的实现路径，且 Shared Element 基建已存在 |
| N2 | **PromoteModalGlass 求宣传玻璃模态** | s1，`.promo-card`；进入 800ms 自动弹一次、可重播、频率 daily/never | 无对应实现 | **新增（P1）** | 替代已撤除的全宽横幅，形态更克制；需配 SharedPreferences 频率控制 |
| N3 | **FooterLink 页脚链接（下划线自左展开）** | s1，`.footer-link` / `.s1-footer` | 无 | **新增（P2）** | 承接被撤横幅的入口职责，成本极低 |
| N4 | **40 条实时频谱（播放页）** | s5.19，`.spectrum` 40 条独立周期 scaleY | 既有 `LgaEqBarsView` 仅 4 条且未接入播放页 | **新增（P0）** | 播放页视觉冲击核心；建议扩展 `LgaEqBarsView` 支持条数参数，不新建类 |
| N5 | **喜欢粒子爆散** | s5.18，`burst` 6 向 translate + scale 衰减 | 无 | **新增（P1）** | 高感知度微交互，契合二次元活力调性 |
| N6 | **iOS 风格自定义 Toggle（挤压形变）** | s6.5/6.6，scaleX 1.18 拟物挤压 | 使用 Material Switch | **新增（P0）** | 设计稿明确要求；建议新建 `LgaToggleView` 而非改 Material Switch，避免影响既有逻辑 |
| N7 | **下载进度环 `ringFill`** | s3.5，stroke-dashoffset 64→6 | 有 `CacheProgressActivity` 但资料库行内无进度环 | **新增（P1）** | 与既有下载模块数据打通即可，无新数据源 |
| N8 | **歌单 Header 滚动折叠视差** | s4.1/4.2，scale 1→.88 + 顶栏 blur 0→40px | `PlaylistActivity` 仅 203 行，无折叠 | **新增（P0）** | 歌单屏最大视觉短板 |
| N9 | **搜索骨架屏 `shimmer`** | s2.8，1.5s 循环 | 有 `mf_skeleton_pulse.xml` 但为 pulse 非 shimmer | **新增（P1）** | 复用既有资源改造，成本低 |
| N10 | **视频背景加载失败兜底极光** | s5.2 | `VideoBackgroundView` 无 fallback 分支 | **新增（P1）** | 健壮性必需，且 `PlayerBackground` 接口天然支持切换 |
| N11 | **盘面定向高光（不随唱片转）** | s5.4 | `VinylDiscView` 无独立高光层 | **新增（P2）** | 质感细节，需反向补偿旋转，实现有一定复杂度 |
| N12 | **顶栏滚动迟滞（8px 进 / 4px 出）** | s1.4 | 无 | **新增（P1）** | 防抖必需，否则临界点抖动 |
| N13 | **IntersectionObserver 式进视口触发** | s1.6，`.is-in` | `StaggerItemAnimator` 仅列表内，无视口感知 | **新增（P0）** | 对应 Android `RecyclerView.OnScrollListener` + 可见性判定，是 L1 进场层的基础设施 |
| N14 | 色彩个性化（蓝/绿/橙 accent 可选） | plan.md §6-4 待确认项 | 无 | **暂缓** | 设计稿未出对应视觉；与「品牌紫 ≤15%」令牌体系冲突，需先定方案 |
| N15 | 长按弹出快捷操作菜单 | plan.md §4.3「长按 context menu spring popup」 | 部分屏有长按 | **暂缓** | 原型 6 屏备注面板中**未列入 85 动效**，属 plan.md 遗留想法，非本轮验收项 |

---

## 4. 冲突风险清单

| # | 冲突点 | 设计稿要求 | 软件现状 | 严重度 | 处理建议 |
|---|---|---|---|---|---|
| **C1** | **撒娇/活力文案** | s1 `.hero-greet` 为通用问候（如「早上好」Large Title 28sp） | `HomeFragmentV3.kt` 硬编码 16 处 emoji 活力文案：`"早上好呀主人～☀️"`、`"今天的歌单已经准备好啦，人家超用心的！✨"`、`"晚上好～让人家陪你放松一下吧！✨"` 等 | **极高** | **只改排版不改文案。** Hero 问候语套用 Display 34/700 字号与 `riseIn` 入场动效，**文案字符串一字不动**。项目铁律：现有撒娇文案是刻意设计，**绝对禁止删除或削弱**，只允许追加同语气文案 |
| **C2** | **两套色彩规范打架** | `DESIGN.md` v1：`--bg-base #F7F6FB`、`--text-primary #16131F`（紫调）、投影禁用纯黑 | `plan.md` §2.1 另给一套：`#F2F2F7`、`#1C1C1E`、`#8E8E93`（iOS 中性灰） | 高 | **以 `DESIGN.md` Design Token v1 为唯一准绳**（原型 `:root` 与其 1:1 一致，REVIEW-GUIDE 亦以其为令牌覆盖率基准）。`plan.md` §2.1–2.5 视为**过期草案**，仅保留其 §3 Circular Reveal 实现方案 |
| **C3** | **反馈横幅形态变更** | s1 明确「原顶部全宽反馈横幅**已撤**」，改为顶栏反馈图标 + 页脚 FooterLink + 反馈 Sheet | `res/anim/feedback_banner_pulse.xml` 存在，说明既有全宽横幅且带脉冲动效 | 中 | **不删除既有横幅代码，改为可配置开关**，默认切到新形态。保留 `feedback_banner_pulse.xml` 资源文件避免引用断裂；若横幅承载了活力文案，文案需迁移到新 Sheet（依 C1 铁律） |
| **C4** | **播放页背景双实现** | s5.1 要求全屏视频背景（`bg_scenery_1.mp4`）+ 兜底极光 | 既有 `gl/CosmicBackgroundView`（17 个片元着色器，plan.md 自评「GPU 持续满载，低端机降至 30fps」）与 `VideoBackgroundView` 并存 | 高 | **不做二选一删除**，改为 `PlayerBackground` 接口下的**三档策略**：高配=视频背景 / 中配=CSS 式极光渐变 / 低配=静态取色渐变，由既有 `BackgroundQualityManager` 决策。Cosmic 保留为用户可选视觉预设（既有 `VisualPreset` 已有此机制），不作默认 |
| **C5** | **资料库多彩 accent vs 品牌紫占比** | `plan.md` §4.3：喜欢=红/本地=绿/下载=蓝/最近=橙；s3.3 亦有 `.tl-*` 分类渐变 | — | 中 | `DESIGN.md` §7 规定「大面积高饱和紫填充禁止，品牌紫占屏 ≤15%」。分类图标为 **44×44 小面积渐变 tile**，不违反占比约束，**可保留多彩**；但行 hover 光晕须用各自品牌色而非统一紫，与 s3.4 一致 |
| **C6** | **目录结构** | — | `ui/` 为**扁平结构**：`HomeFragmentV3.kt`、`LibraryFragment.kt`、`SearchFragment.kt`、`PlayerActivity.kt` 等直接置于 `ui/` 根，**不存在** `ui/home/`、`ui/library/` 子包 | 中 | **禁止新建 `ui/home/`、`ui/player/` 等与既有扁平文件平级的子包**（会造成同名类歧义）。新增 LGA 组件一律落入**既有** `ui/view/lga/`；新增动画资源落入既有 `res/anim/`（沿用 `lga_` 前缀）；新增插值器/工具落入既有 `ui/anim/` |
| **C7** | **Material Switch 替换风险** | s6.5/6.6 要求自定义 Toggle | `SettingsActivity.kt` **1477 行**，Material Switch 与业务逻辑深度耦合 | 中 | **新建 `LgaToggleView` 与 Material Switch API 对齐**（`isChecked` / `setOnCheckedChangeListener`），逐项替换布局节点，**不改 Activity 业务逻辑**。分批替换，每批验证 |
| **C8** | **强制浅色 vs 深色模式** | `DESIGN.md` 开篇标注「**强制浅色**」，全部令牌仅定义 Light Semantic | 应用是否已支持深色模式待核（`values-night/` 需确认） | 中 | 若既有深色模式已上线，**不可因重设计而移除**（属功能回退）。建议：LGA 令牌先补齐 Light，深色沿用既有配色，暗色下玻璃层降级为 `--surface-1` 实色（依 `DESIGN.md` §7「玻璃层背后必须有可见内容」原则）。列入 **Q2 待确认** |
| **C9** | **`VinylDiscView` 暂停语义** | s1.8 明确「暂停时 `paused` **保留角度**」 | 既有 `vinyl_spin.xml` / `rotate_playing.xml` 为 `RotateAnimation`，暂停易归零 | 低 | 改用 `ObjectAnimator` + `pause()/resume()`（API 19+），或记录 `currentPlayTime`。**不可用 `clearAnimation()`** |

---

## 5. 需求池（P0 / P1 / P2）

> 排序原则：用户「**动画表现 1:1 还原是重中之重**」→ 动效基础设施与高感知动效优先；「不冲突」为一票否决项，故 C1/C6 前置为 P0 铁律。

### P0 · Must have（本轮必须交付 · 共 24 项）

**P0-A 基础设施（阻塞其余全部动效，须最先完成）**

| ID | 需求 | 覆盖动效 |
|---|---|---|
| P0-1 | **Design Token 落地为 XML 资源**：六类令牌全量转 `colors.xml`/`dimens.xml`/`styles.xml`，含 `--ease-*` 对应 `Interpolator` 常量、`--dur-*` 对应 `integer` | 全局 G2 |
| P0-2 | **`LgaMotion` 扩展为统一动效调度中枢**：封装 6 条缓动曲线、8 档时长、stagger 封顶 320ms、`prefers-reduced-motion` 降级（L0/L4 关闭，L1–L3 降为 120ms 纯 fade） | 全局 G1/G3 |
| P0-3 | **L0 极光背景组件 `LgaAuroraBackgroundView`**：3 层光球 `auroraA/B/C`（20s/26s/22s，negative delay 错峰）+ 噪点叠加 | 1.1 · 2.10 · 3.10 · 6.12 |
| P0-4 | **L1 进视口进场基础设施**：`RecyclerView.OnScrollListener` + 可见性判定驱动 `riseIn`/`slideIn`/`popIn`/`dropIn`，stagger 40ms 封顶 320ms | 1.5 · 1.6 · 2.5 · 3.1 · 3.2 · 4.6 · 6.1 |
| P0-5 | **L2 通用按压反馈**：`--press-scale-card .96` / `--press-scale-icon .92` / 行 `.975` + `rippleOut` 涟漪 + 触觉反馈 | 1.11 · 2.9 · 3.8 · 4.9 · 6.9 |
| P0-6 | **玻璃层统一组件 `LgaGlassContainer`**：`--surface-glass` + blur 四档 + **内高光边**（`--elev-glass-inset`，质感关键）+ 低配降级实色 | 1.4 · 1.13 · 4.2 · 5.21 · 播放页 glass-dock |

**P0-B 转场层（用户诉求最强项）**

| ID | 需求 | 覆盖动效 |
|---|---|---|
| P0-7 | **Circular Reveal 转场**：`createCircularReveal` 640ms `emphasized` 进入 + 400ms `accelerate` 退出，硬件层加速 | 1.16 · 4.10 |
| P0-8 | **Shared Element 封面 FLIP**：激活既有 `shared_cover.xml`，覆盖首页卡片 / 搜索结果 / 歌单 / MiniPlayer 四条入口 | 1.16 · 4.10 · N1 |

**P0-C 高感知循环动效**

| ID | 需求 | 覆盖动效 |
|---|---|---|
| P0-9 | Hero 模糊底呼吸 `heroBlur` 8s + Hero 扫光 `sweep` 12s | 1.2 · 1.3 |
| P0-10 | 顶栏滚动态玻璃切换 + **8px 进 / 4px 出迟滞** | 1.4 · 4.2 |
| P0-11 | 黑胶自转 `spin`（首页 12s / 播放页 8s），**暂停保留角度** | 1.8 · 5.3 |
| P0-12 | 播放页 halo 呼吸 + 播放键 `pulseGlow` 1600ms + 扩散环 `pulseRing` 2000ms | 5.5 · 5.15 · 5.16 |
| P0-13 | **40 条实时频谱**（扩展 `LgaEqBarsView` 支持条数参数） | 5.19 · N4 |
| P0-14 | 进度条 **scaleX 推进**（严禁动 width） | 5.12 |
| P0-15 | 歌词渐变列表：mask 边缘淡出 + 当前行取色渐变 + 350ms Overshoot 切换 + 400ms decelerate 居中滚动 | 5.7 · 5.8 · 5.10 · 5.11 |
| P0-16 | 封面取色注入（halo / 极光随专辑主色渐变，对齐 `PlayerColorBinder`） | 5.22 |
| P0-17 | 全屏视频背景接入 + scrim | 5.1 |
| P0-18 | 搜索输入框激活态（紫描边 + 4px 光环 + 28px 外发光 + scale 1.015） | 2.1 |
| P0-19 | 资料库 Large Title `dropIn` + 分组卡 stagger | 3.1 · 3.2 |
| P0-20 | 歌单 Header 滚动折叠视差（rAF 节流） | 4.1 · N8 |
| P0-21 | 「播放全部」渐变位移 6s + 发光 + 弹簧抬升 | 4.5 |
| P0-22 | **`LgaToggleView`**：旋钮弹簧 + 轨道变色 + 开启发光 + **scaleX 1.18 挤压** | 6.5 · 6.6 · N6 |

**P0-D 铁律（一票否决）**

| ID | 需求 |
|---|---|
| P0-23 | **撒娇/活力文案零删除零削弱**（C1）：仅允许改排版字号与动效，字符串不动；如需新增只可同语气追加 |
| P0-24 | **目录零冲突**（C6）：新增代码只落既有 `ui/view/lga/`、`ui/anim/`、`res/anim/`（`lga_` 前缀），禁建 `ui/home/` 等平级子包 |

### P1 · Should have（共 26 项）

1.7 快捷 chips stagger + `chipPop` · 1.9 4 根频谱条错相 · 1.12 IconButtonGlass 涟漪 620ms · 1.13 反馈 Sheet（含 C3 开关化） · 1.14 求宣传模态（800ms 自动弹 + daily/never 频率） · 1.17 迷你播放器呼吸 + 等化条 · 1.18 TabBar `tabPop`/`tabIcon` 弹跳 · 2.4 历史 chips `popIn` stagger · 2.6 结果行右移 4px + 阴影升级 · 2.7 播放中行等化条 + 染色底 · 2.8 骨架屏 `shimmer` 1.5s · 3.3 分类图标 conic 常转 6s · 3.4 行 hover 图标 scale 1.12 + rotate −5° · 3.5 下载进度环 `ringFill` · 3.7 歌单行等化条 · 3.9 迷你播放器 · 4.3 封面 halo 双通道呼吸 · 4.7 序号位等化条替换 · 5.2 视频兜底极光 · 5.4 盘面定向高光 · 5.6 外环脉冲 `ringBreath` · 5.9 已唱/未唱 alpha 分层 · 5.13 进度波纹 `waveMove` · 5.14 发光滑块跟随 · 5.17 心跳 + 5.18 粒子爆散 · 5.21 控制中心 Sheet · 6.1 设置分组 stagger · 6.7 分段控件 · 6.8 滑杆 scaleX · 6.9 行涟漪 · 6.12 极光背景

### P2 · Nice to have（共 14 项）

1.10 听歌统计辉光 · 1.15 求宣传光球 `orbFloat` + halo · 2.2 光标闪烁 1.06s · 2.3 清空键 rotate 90° · 3.6 chevron 右移染色 · 4.4 封面 conic 折射 · 4.8 滚动提示浮动 · 5.20 上滑手柄 `grabHint` · 6.2 头像呼吸 2.6s · 6.3 资料卡扫光 6.5s · 6.4 PRO 徽标 `pulseSoft` · 6.10 chevron 右移 · 6.11 图标 tile conic 常转 · N3 FooterLink 下划线自左展开

---

## 6. 待确认问题（6 条）

| # | 问题 | 影响 | 我的倾向 |
|---|---|---|---|
| **Q1** | **缺失的 3 条动效**：REVIEW-GUIDE 声称 85 条，但原型备注面板 s2/s3/s4 各只列 10 条（实际 82 条）。是原型标注遗漏，还是 85 为约数？ | 验收 KPI 口径 | 建议**以实列 82 条为验收基线**，另在 s2/s3/s4 各补 1 条（搜索：Tab chips 切换动效；资料库：长按快捷菜单 spring popup；歌单：封面点击预览）凑满 85，需你确认是否采纳 |
| **Q2** | **深色模式是否在编？** `DESIGN.md` 标注「强制浅色」，仅定义 Light 令牌。若应用已上线深色模式，本次重设计是否需同步产出 Dark 令牌？ | 影响 P0-1 工作量约 30%、C8 处理方式 | 倾向**本轮只做 Light**，深色沿用既有配色不回退；Dark 令牌列入后续迭代 |
| **Q3** | **Circular Reveal 覆盖范围**（plan.md §6-1 遗留）：四条入口（首页卡片 / 搜索结果 / 歌单 / MiniPlayer）是否全覆盖？MiniPlayer → 全屏播放页这条路径的扩散圆心如何取（MiniPlayer 封面中心 vs 屏幕底部中心）？ | P0-7/P0-8 范围 | 倾向**四条全覆盖**（plan.md §1.6 将「MiniPlayer ←→ 全屏过渡僵硬」列为**高**严重度）；MiniPlayer 路径取其封面中心，视觉连续性最好 |
| **Q4** | **转场时长口径**：plan.md §3 示例写 400ms reveal + 300ms spring；但 `DESIGN.md` 动效令牌 `--dur-xslow` = **640ms**，原型 `circReveal` 用的是 640ms。以哪个为准？ | 直接决定「1:1 还原」判定标准 | 倾向**以 640ms（Design Token / 原型实测值）为准**，plan.md 的 400ms 属早期草案。但 640ms 在高频路径可能偏慢，建议真机 A/B 后定稿 |
| **Q5** | **播放页背景默认档**：C4 三档策略中，中高配机型默认用「视频背景」还是「极光渐变」？视频常驻播放对功耗有影响。 | 5.1 / 5.2 / C4 | 倾向**默认视频背景**（设计稿 s5.1 为第一条动效，是播放页高级感核心），但**电量 <20% 或省电模式自动降级**到极光渐变 |
| **Q6** | **求宣传模态（N2）与既有反馈横幅（C3）的关系**：两者是否为同一业务入口的新旧形态？既有横幅上的活力文案需要迁移到哪里？ | C1 铁律执行、C3 处理 | 需产品/业务侧确认。若同源，建议横幅文案**原样迁入** PromoteModalGlass 卡片正文，确保撒娇文案零丢失 |

---

## 7. 交接说明（给架构师）

**建议实施顺序**（依赖关系严格）：

```
P0-A 基础设施（P0-1 ~ P0-6）
   ↓  阻塞全部后续动效，必须先完成
P0-C 循环动效（P0-9 ~ P0-22）  ∥  P0-B 转场（P0-7 / P0-8）
   ↓
P1（26 项，按屏聚合以减少回归面）
   ↓
P2（14 项打磨）+ 60fps Profile 验证
```

**屏改造风险排序（低 → 高）**：④ 歌单（203 行，空间大风险低）→ ③ 资料库（551 行）→ ② 搜索（545 行）→ ① 首页（1245 行，已部分落地需小心回归）→ ⑥ 设置（1477 行，逻辑密集，只换皮）→ ⑤ 播放页（2258 行，组件多、集成复杂度最高）

**可直接复用的既有资产（勿重复造轮子）**：
- 组件：`ui/view/lga/` 五件套（`LgaMotion` / `LgaHeroArtView` / `LgaEqBarsView` / `LgaTrendBarsView` / `LgaAvatarStackView`，共 721 行，**后四者目前几乎未被引用，是最大的存量红利**）
- 播放页：`VideoBackgroundView` / `VinylDiscView` / `LyricStageView` / `LyricCardView` / `ParticleProgressView` / `PlayerColorBinder` / `PlayerBackground`(接口) / `gl/BackgroundQualityManager`
- 动画资源：`res/anim/` 已有 `lga_breath` / `lga_float` / `lga_hero_breath` / `lga_item_enter` / `lga_layout_stagger` / `lga_sheet_enter` / `lga_sheet_exit` / `lga_vinyl_spin` / `mf_eq_bar` / `mf_skeleton_pulse` / `press_scale`
- 转场：`res/transition/shared_cover.xml` + `themes.xml` 已声明 + `activity_player.xml` / `layout_mini_player.xml` 已带 `transitionName`（**只差 Kotlin 侧激活**）
- 列表动效：`ui/anim/StaggerItemAnimator.kt`

**真机验收设备**：`120332d0`（包名 `com.melodyflow.app`）

---

> **文档状态**：待架构师评审。Q1–Q6 建议在阶段 2 架构设计启动前由交付总监拍板。
