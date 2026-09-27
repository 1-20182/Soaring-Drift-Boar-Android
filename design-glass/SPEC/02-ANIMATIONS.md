# 动画与转场规格（ANIMATIONS）· 给落地程序员

**唯一真源**：`design-glass/prototypes/prototype-v3.html`。每个动画给出：触发、圆心、机制、时长、缓动、反向、涟漪变体、真机映射、验收标准。

通用缓动（见 `03-TOKENS.md`）：
- `--ease` = `cubic-bezier(.2,.8,.2,1)`（普通过渡）
- `--ease-emph` = `cubic-bezier(.16,1,.3,1)`（强调/转场，用这档）

> **铁律（来自之前血泪教训）**：真机验证动画前必须 `adb shell settings put global animator_duration_scale 1`。设备默认 0 会让 `LgaMotion.reducedMotion()`=true，所有转场/循环/入场被跳过，看起来「没改进」。`LgaMotion.reducedMotion()` 已与系统 ANIMATOR_DURATION_SCALE 解耦，但 scale=0 仍会让动画不可见。

---

## A1 · 主屏圆形扩散进入（设置 Tab）
- **触发**：点底部「设置」Tab（`showTab('settings', tabEl)`）。
- **圆心**：该 Tab 图标中心（相对 `#phone` 坐标）。
- **机制**：目标屏先加 `.revealing`，`clip-path:circle(0 at cx,cy)` → 下一帧 `circle(maxR at cx,cy)`，`maxR=hypot(max(cx,W-cx),max(cy,H-cy))`。
- **时长**：620ms，**缓动**：`--ease-emph`。
- **涟漪**：`ripple(cx,cy,'icon')`（紫环变体）。
- **反向**：切走时该屏 `opacity→0 + scale 1.02`（非圆形收敛）。
- **真机映射**：`LgaTransitionController.playEnterReveal(iconView)`；圆心取自触发 View 中心。
- **验收**：从任意屏点设置，可见自 Tab 图标圆形扩散铺满；无白色闪屏。

## A2 · 主屏交叉淡入（非设置 Tab）
- **触发**：切 home/search/library。
- **机制**：目标屏 `.active`（opacity 0→1 + scale .98→1），旧屏 `.switching`（opacity→0 + scale 1.02），420ms 后移除。
- **时长**：420ms，**缓动**：`--ease`。无圆形扩散、无涟漪。
- **真机映射**：Fragment 转场 / Activity `overridePendingTransition`（淡入淡出）。

## A3 · 二级页圆形扩散进入（任意入口）
- **触发**：点 `data-page` 瓷砖 / `data-feat` / 设置子项。
- **圆心**：被点元素中心（`originEl.getBoundingClientRect()` 相对 `#phone`）。
- **机制**：`#subPage` `clip-path:circle(0 at cx,cy)` → `circle(maxR at cx,cy)`；同时 `subStack.push({cx,cy})`。
- **时长**：620ms，**缓动**：`--ease-emph`。
- **涟漪变体**：`ripple(cx,cy, cfg.variant||'card')` → `v-card`（紫 .5）/ `v-cover`（白）/ `v-icon`（紫 .45）/ `v-item`（紫 .4）。
- **真机映射**：`LgaTransitionController.playEnterReveal(originView)` + `spawnRipple`（2 圈半透明白环=水波纹，640ms emphasized）。
- **验收**：每个入口（含本地歌曲内部、关注艺人）都从该元素圆心扩散打开；背景为 `--app-bg` 渐变。

## A4 · 二级页反向收敛关闭
- **触发**：点返回 `#closeSub`。
- **机制**：`subStack.pop()` 取原圆心，`clip-path:circle(maxR)` → `circle(0 at cx,cy)`；620ms 后移除 `.show`。
- **真机映射**：`playExitReveal()` 回原点；多级按栈出。

## A5 · 播放器圆形扩散进入
- **触发**：点任意封面（`.cv/.hc/.mc/.fc`）或扇形中心卡。
- **圆心**：封面中心；存 `playerOrigin={cx,cy}`。
- **机制**：`#player` `clip-path:circle(0)` → `circle(maxR)`，620ms `--ease-emph`；`ripple(cx,cy,'cover')`（白环）。
- **背景**：视频（非渐变）。
- **真机映射**：`PlayerActivity.playEnterReveal(coverView)` + 视频层；`SongAdapter.onItemViewClick` 传 cover。

## A6 · 播放器反向收敛关闭
- **触发**：点播放器关闭。
- **机制**：回 `playerOrigin` 封面圆心 `circle(0)`；620ms 后移除 `.open`。
- **多层**：若从二级页点歌进入播放器，`playerOrigin`=该歌行封面，关闭后回到二级页（二级页未关，仅被覆盖）。

## A7 · 水波纹环（spawnRipple）
- **机制**：`@keyframes rip`：8×8px opacity .9 → 360×360px opacity 0，600ms `--ease`，`border:2px` 圆环，`translate(-50%,-50%)` 居中于 (cx,cy)，620ms 后移除。
- **4 变体**：`v-cover` 白(.9) / `v-card` 紫(.5) / `v-icon` 紫(.45) / `v-item` 紫(.4)。
- **真机映射**：`LgaTransitionController.spawnRipple(2 圈半透明白环)`，颜色按来源微调。

## A8 · 列表焦点放大（视差，用户点名「很美妙」）
- **触发**：滚动 `.scroll` 时 + 每次 `showTab`/`layoutAllStacks`。
- **机制**：`layoutStackList` 对 `.stack-item` 按距视口中心距离 `dist` 算：
  - `nd = clamp(dist/200, -1, 1)`
  - `scale = 1 - |nd|*0.22`（中心卡最大，越偏越小）
  - `rotX = nd*22deg`，`ty = -nd*22px`，`tz = -|dist|*0.08`
  - `opacity = 1 - |nd|*0.32`，`zIndex = 200 - |dist|/16`
- 父 `.stack-list` 需 `perspective:1100px`，子容器 `transform-style:flat`（**禁用 preserve-3d**，否则 hit-test 死角）。
- **真机映射**：RecyclerView `OnScrollListener` 计算每项距中线比例 → 设 `View.scaleX/scaleY` + `translationY` + `rotationX`；或用 MotionLayout。
- **验收**：上下滑动时，滑到视口中央的歌单/榜单行明显放大，两侧缩小淡出，丝滑无卡顿。

## A9 · 今日推荐扇形轮播
- **触发**：拖动 / 滚轮 / 点侧卡。
- **机制**：`layoutFan` 对每张卡 `d=i-active`：
  - `ang=d*9deg`，`sc=1-min(|d|,5)*0.08`，`tx=d*48px`，`ty=|d|*12px`，`tz=-|d|*42px`，`op=max(0,1-|d|*0.13)`，`zIndex=100-|d|`
  - 点中心卡 → 播放器；点侧卡 → 该卡移到中心。
  - `touch-action:pan-y`（防止挡纵向滚动手感）。
- **真机映射**：ViewPager2 + `PageTransformer`（旋转+缩放+位移），或直接自定义 Carousel。

## A10 · 歌单封层面板展开
- **触发**：点 `.pl-stack`。
- **机制**：toggle `.expanded`，三张封面层叠展开（`rc:nth-child` 左偏移 0/16/32px）。
- **真机映射**：状态切换 + 布局过渡动画。

## A11 · 音源开关
- **触发**：点 `.toggle`。
- **机制**：旋钮 `translateX(20px)` 250ms `--ease`；底色 紫↔灰(`rgba(27,24,34,.16)`) 250ms；即时改文案。
- **真机映射**：`Switch` 或自定义（Thumb 平移 + Track 变色），开关即时写入 `MusicSource.SEALED_SOURCES` 并广播。

## A12 · 频谱律动
- **机制**：`.eq` 4 根条 `@keyframes eq` 高度 5↔16px 循环（CSS 占位）。
- **真机映射**：`BeatAnalyzer` 绑当前 MediaPlayer `Visualizer(sessionId)`（无 RECORD_AUDIO）→ FFT 28 频段 → `LgaEqBarsView`（40 根条）实时起伏。

## A13 · 区块入场浮现
- **机制**：`.reveal` `@keyframes rise` opacity 0 + translateY 14px → 0，500ms `--ease-emph`。用于 `.feat-grid` 等首屏区块。
- **真机映射**：列表项 `RecyclerView` 入场 anim / `LayoutAnimation`。

## A14 · Splash Logo 漂浮
- **机制**：`@keyframes bob` translateY 0→-10 →0 + rotate -2→2→-2deg，3.4s `--ease` 循环。
- **真机映射**：`ObjectAnimator` / `Lottie` 装饰动画。

## A15 · 命盘旋转浮现（astrology）
- **触发**：星盘页进入（A3 之后）。
- **机制**：`.zodiac-grid` `rotate(-12deg)+scale(.9)+opacity0` → `0/1/1`，620ms `--ease-emph`，旋转带轻微回弹；中心 `.astro-pair` 随后 200ms 淡入。
- **真机映射**：自定义 `View`/`Canvas` 绘制命盘 + `ObjectAnimator` 旋转；或 `ViewPropertyAnimator`。

## A16 · 热力图 cell 悬浮放大（heatmap）
- **触发**：鼠标/手指悬浮某 `.hm-cell`。
- **机制**：`scale(1.35)` + 提升 `z-index` + 浅阴影，200ms `--ease`；离开复位。可配 tooltip（日期+次数）。
- **真机映射**：`HeatmapView` 的 `onTouch` 命中检测 + `View` 缩放；或 `RecyclerView` 项缩放。

## A17 · 歌词卡生成（lyriccard）
- **触发**：点「生成卡片」。
- **机制**：封面 + 选中歌词 `opacity0→1` + `translateY 8px→0`，随后整卡 `scale(.96→1)` 定稿 500ms `--ease-emph`。
- **真机映射**：`LyricCardView` 状态切换；`Bitmap` 导出经 `MediaStore`/`FileProvider` 分享。

## A18 · 日历月视图切换淡入（calendar）
- **触发**：点左右切月。
- **机制**：`.cal-grid7` `opacity+translateX(±12px)` 淡入 320ms `--ease`；事件色点随数据重绘。
- **真机映射**：`ViewPager2` + `RecyclerView` 月页转场，或自绘 `CalendarView` 过渡。

## A19 · 定时关闭倒计时环（sleep）
- **触发**：选中预设后开始计时。
- **机制**：SVG 圆环 `stroke-dashoffset` 随剩余时间线性递减，实时刷新（约 1s/帧）；归零触发 A9 音量渐弱提示。
- **真机映射**：`MusicService.scheduleSleep()` + `ValueAnimator` 驱动环；到点 `AudioManager.setStreamVolume` 渐弱。

## A20 · 跨源匹配并行进度（crossmatch）
- **触发**：页进入 / 点参考歌曲。
- **机制**：三平台 `.match-pill` 宽度/数字从 0 长到 `score`，错峰 80ms stagger，420ms `--ease-emph`。
- **真机映射**：`CrossSourceMatcher` 互搜结果回调，逐平台 `ValueAnimator` 进度。

## A21 · 导入解析（import）
- **触发**：点「解析」/粘贴后解析。
- **机制**：`.imp-box` 骨架 loading（shimmer）→ 解析成功列表 `reveal`（A13）淡入；失败显示错误态。
- **真机映射**：`PlaylistImportActivity` + `MusicRepository.parsePlaylistUrl()` 协程，进度回调驱动 UI。

## A22 · 播放器工具浮层钻取（playertools → 子页）
- **触发**：在 `playertools` 页点某工具行。
- **机制**：A3 再叠一层（圆心取自被点行），推入 `subStack`；关闭 A4 逐级出栈回 `playertools`，渐变背景始终在。
- **真机映射**：`PlayerActivity` 弹出 `BottomSheet`/二级页，4 入口 dispatch 到 `LyricCardActivity`/`CrossMatchActivity`/`SleepTimerActivity`/`SongDetailActivity`；多层返回栈复用 `LgaTransitionController`。

---

## 验收基线
所有动画以 `scripts/verify-all-pages.js` 为基准：26/26 `APP_PAGES` 页进入动画后背景=`linear-gradient`（吃 `--app-bg`）、标题正确、0 JS 报错；真实点击路由通过；多层钻取（播放器工具→歌词卡/跨源匹配/定时关闭/歌曲详情）渐变仍在；A8 焦点放大随滚动生效。**真机须先开 `animator_duration_scale 1` 再验收。**
