# MelodyFlow · 8 项体验改进 增量架构设计 + 任务分解

> **文档版本** v1.0 ｜ **作者** 高见远（架构师）｜ **阶段** 增量架构设计（SOP 阶段 2）
> **上游依据** `docs/lga-redesign/03-PRD-improvements.md`（许清楚，增量 PRD v1.0）+ `02-ARCH.md` v1.1（既有 LGA 架构最终版）+ 用户拍板决策 Q1–Q5
> **下游交付** 软件工程师（阶段 3 实现）、QA（阶段 4 真机验收）
> **范围** 仅设计 + 任务分解，**不写生产代码**

---

## 0. 约束基线（不可变更，落点全程对齐）

| 约束 | 内容 | 本轮落点 |
|---|---|---|
| C1 | `HomeFragmentV3.kt` 16 处 emoji 撒娇文案一字不动 | 本轮所有首页改动（① 反馈、② 电台）**不触碰任何文案字符串**；唯一例外 = 用户点名删除的「Pro 用户」徽标/权益文案（PRD C2 例外，仅删 PRO 徽标与权益文案及其 pulseSoft 动效，其余文案不动） |
| C6 | 目录扁平：新增代码只落 `ui/view/lga/`、`ui/anim/`、`res/anim/`、`res/drawable/`（lga_ 前缀），不新建子包 | ⑦ 扩展既有 `LgaEqBarsView`/`BeatAnalyzer`，**不新建类**；⑧ 只改 `activity_player.xml` 与 `PlayerActivity.kt`；④ 歌单长条行新增 layout 落 `res/layout/`（布局非代码目录，允许） |
| 6 决策不变 | 转场 640ms 进/出对称 · 播放页始终视频 · 仅浅色 · 取色 halo+scrim+控件染色 · 退出 640ms · MiniPlayer 封面坐标 Intent | ③ 五入口统一沿用；其余不动 |
| 技术栈 | Android View + Kotlin，无 Compose、无第三方 blur（RenderEffect + 静态模糊 + BackgroundQualityManager） | ⑦ Visualizer 为 framework API，零新依赖 |
| 资源保留 | C3：`feedback_banner_pulse.xml`、`dialog_player_more.xml` 等既有资源**保留不删** | ⑧ `dialog_player_more.xml` 保留死资源，仅移除 inflate 与二级跳转调用 |

### 用户已拍板决策（Q1–Q5，来自 PRD §5 与总监确认）

1. **Q1 我的页形态** → 改造 `SettingsActivity` 为「我的」个人中心，复用既有 12 动效，不新建 MyFragment。
2. **Q2 资料库条目** → 5 类长条主体（①已收藏歌曲 ②网易云歌曲 ③QQ 歌曲 ④网易云歌单 ⑤QQ 歌单，按 `Song.source`/`FavoriteEntity.source` 过滤）；历史/本地/更多保留为后续条目；`cardProfile` 因 ⑤ 移入「我的」页、从资料库移除。
3. **Q3 个性化设置项** → 新增 3 项：频谱动效开关 / 转场动效开关 / 低动效模式（prefers-reduced-motion，对接 `LgaMotion.reducedMotion` 闸门）。
4. **Q4 电台换一批** → 双卡对称：QQ 卡补「换一批」按钮，刷新逻辑复用现有 `loadRadio()`。
5. **Q5 反馈入口** → 双入口都保留并强化：顶栏品牌色高亮图标（≥44dp 触控）+ 页脚玻璃胶囊卡。

---

## 1. 实现方案 + 框架选型（重点 4 个技术方案）

### 1.1 ⑦ 频谱实时律动（P0-6）：Visualizer FFT 数据通道 → `LgaEqBarsView`

**现状核对（已读源码）**：
- `BeatAnalyzer`（`util/BeatAnalyzer.kt`）已有完整 FFT 管线：`Visualizer(sessionId).setDataCaptureListener(onFftDataCapture)` → `processFft(fft)` → `computeBands(fft)`（对数频段映射 28 段 + EMA 平滑 + 自适应峰值快攻慢衰 + sqrt 压缩），输出 `onFftBands(bands: FloatArray)`（0..1）。已含 RECORD_AUDIO 权限 + output-mix 兜底 + 蓝牙重试。
- `PlayerActivity.initBeatAnalyzer`（L2050-2068）的 `onFftBands` 目前只喂 `lyricsFocusAdapter?.setFftBands(bands)` 与 `moodDataCollector?.sample(bands)`，**未喂 `eqSpectrum`**。
- `LgaEqBarsView`（`ui/view/lga/LgaEqBarsView.kt`）已有 `barCount=40`（setBarCount）、`isPlaying` 驱动 `start()/decay()`（暂停 400ms 衰减），但动画是 `ValueAnimator + System.currentTimeMillis()` 时间模拟正弦——**伪频谱**。

**方案（扩展既有类，零新类）**：

1. **`LgaEqBarsView` 新增 `setFftBands(levels: FloatArray)`**（数据通道，替代时间模拟）：
   - 入口守卫：`if (!isPlaying) return`（暂停后丢弃残留回调，避免覆盖衰减结果）。
   - **长度自适应**：若 `levels.size != barCount`，View 内做**线性插值**到 `barCount`（28→40）；若已 40 直接使用。插值逻辑内聚在 View，`BeatAnalyzer` 的 28 段输出保持原样 → `lyricsFocusAdapter`（期望 28 段）**零回归**。
   - **归一化**：`scales[i] = levels[i].coerceIn(0f, 1f)`（`computeBands` 已归一化；View 内防御性 clamp）。`onDraw` 已有 `coerceIn(0.12f, 1f)` 保底。
   - **驱动方式**：FFT 回调本身即帧驱动（`Visualizer.getMaxCaptureRate()` 速率 ≈20fps，≥15fps 验收），**无需 ValueAnimator ticker**；`setFftBands` 置 `useFft=true` 并 `invalidate()`。
2. **模式切换（真实 FFT ⇄ 时间模拟回落）**：新增私有 `useFft: Boolean`：
   - `start()`（isPlaying=true）：`useFft==true` 时不启动 ticker（等 FFT 数据驱动）；`useFft==false` 时维持既有时间模拟 ticker（回落保底，**不白屏**）。
   - `decay()`（isPlaying=false）：保留 400ms 衰减到 `idleScale`，结束后 `useFft=false`（下次播放重新按 Visualizer 可用性选择模式）。
   - `setFftBands` 首次有效数据到达时 `useFft=true` 并 cancel 掉时间模拟 ticker。
3. **Visualizer 失败回落接线（PlayerActivity 侧）**：
   - `PlayerActivity.onFftBands` 追加：`if (beatAnalyzer?.isRunning() == true) eqSpectrum?.setFftBands(bands)`。
   - 若 Visualizer 初始化失败（无权限/蓝牙路由失败/全局混音也失败），`isRunning()==false` → 不喂数据 → eqSpectrum 停留在时间模拟模式 → 频谱仍在动、不白屏（G4 验收）。
4. **生命周期**：播放/暂停已由 `musicService.isPlayingFlow`（L264-274）驱动 `eqSpectrum?.isPlaying = isPlaying`，**无需新增**；仅需确认 `onStop`/`onDestroy` 时 `beatAnalyzer?.stop()` 既有逻辑仍在（已在 L2040 区域）。
5. **⑥ 新增「频谱动效开关」联动**：开关关闭时 `eqSpectrum?.visibility = GONE`（或 `isPlaying=false` 冻结），不创建/不喂数据通道——实现上由 `PlayerActivity` 读 SharedPreferences 一次、开关变化时（onResume）重读。

**选型结论**：`android.media.audiofx.Visualizer` 是 **framework API，无新依赖**；全部复用既有 `BeatAnalyzer` 管线（含权限/兜底），仅加一条数据通道。**不新建类、不新建分析器**（C6）。

### 1.2 ⑧ 播放器「更多」一级玻璃悬浮（P0-7）：二级 BottomSheetDialog 并入 lgaControlSheet

**现状核对（已读源码/布局）**：
- `activity_player.xml` L591-681：`lgaControlSheet`（LgaGlassContainer，blur 48dp、radius sheet）内 LinearLayout vertical：grab handle + `tvSheetQueue`/`tvSheetMode`/`tvSheetLyrics`/`tvSheetMore` 四行（各 52dp）。
- `PlayerActivity` L781/787：`tvSheetMore?.setOnClickListener { hideLgaControlSheet(); showMoreDialog() }`；`showMoreDialog()`（L2193）inflate `dialog_player_more.xml` 为二级 BottomSheetDialog（睡眠定时/倍速/均衡器/分享/跨源匹配/跨源音质对比/邀请一起听/歌词卡/取消定时/关闭）。

**方案（单层可滚动玻璃 Sheet）**：

1. **`activity_player.xml` 改造 `lgaControlSheet` 内容**：
   - LinearLayout 改为 `NestedScrollView`（match_parent 高 + wrap_content，内部 LinearLayout vertical）→ 上滑拉取语义保留（grab handle 固定顶部）。
   - 保留 `tvSheetQueue`/`tvSheetMode`/`tvSheetLyrics`（行为不变，`lgaSheetScrim` 逻辑不变）。
   - **删除 `tvSheetMore` 节点**（去掉二级入口）。
   - 其下新增 8 个功能行（新 ID，避免与 dialog_player_more.xml 内 ID 冲突）：`tvSheetSleep`（睡眠定时）/`tvSheetSpeed`（倍速）/`tvSheetEq`（均衡器）/`tvSheetShare`（分享）/`tvSheetCrossSource`（跨源匹配）/`tvSheetQuality`（跨源音质对比）/`tvSheetTogether`（一起听）/`tvSheetLyricCard`（歌词卡）。图标 `drawableStartCompat` 从 `dialog_player_more.xml` 对应行复制。
   - Sheet 高度控制：`NestedScrollView` 内 `layout_height="wrap_content"` + 外部 `maxHeight`（如 70% 屏高）防溢出；玻璃模糊仍由 `LgaGlassContainer` 提供。
2. **`PlayerActivity` 逻辑迁移**：
   - 删除 L781/787 的 `tvSheetMore` findView 与点击；删除 `showMoreDialog()` 函数（L2193 区域）。
   - 新增 `bindMoreSheetItems()`：绑定 8 个新 ID 的 `setOnClickListener`，点击行为与现二级菜单逐一对应（睡眠定时弹预设选择、倍速滑杆、均衡器跳转、分享、跨源匹配、音质对比、一起听、歌词卡），**直接复用 `showMoreDialog()` 中被抽取的私有逻辑方法**（如 `showSleepTimerPicker()`、`showSpeedDialog()` 等——工程师在迁移时把 L2193-结束 的 switch/if 块原样抽成私有方法，不改业务行为）。
   - `bindMoreSheetItems()` 在 `initViews`（L773 区域）调用一次。
3. **兼容策略（C3）**：`dialog_player_more.xml` **保留不删**，但不再被 inflate，成为死资源；其内 ID（`btnSleepTimer` 等）的所有 `findViewById` 引用随 `showMoreDialog()` 删除而一并清理 → 无引用断裂。若工程师希望进一步保险，可在文件头加 `tools:ignore="UnusedResources"` 注释（可选）。
4. **动效**：Sheet 入场沿用 `showLgaControlSheet()` 既有（400ms emphasized 上滑 + scrim + blur），无新增动画资源。

**验收映射**：点击「更多」只弹一层 Sheet（≥12 项功能），可滚动，无「更多选项」字样；`dialog_player_more.xml` 文件仍在。

### 1.3 ③ 转场全局统一（P0-3）：`LibraryFragment.playSong` 补第 5 入口

**现状核对**：
- `LgaTransitionController.launch(activity, coverView, intent)` 已接 7 处（Home×2、Main×3、MiniPlayer、Playlist），规格 = 640ms reveal 进/出 + 400ms 共享元素 + 封面 on-screen 圆心 extra（02-ARCH §5.3）。
- `LibraryFragment.playSong`（L664-671）仍是裸 `startActivity`，无共享元素/圆心。
- `SongAdapter.onItemClick: (Song, Int) -> Unit` **无 view 参数**，且被 8 个文件使用（改签名回归风险高）；`ChartAdapter.onItemClick: (Chart) -> Unit` 仅 LibraryFragment 使用。

**方案（回调扩展，不改既有签名）**：

1. **`SongAdapter` 新增可选构造参数**：`private val onItemViewClick: ((Song, Int, View) -> Unit)? = null`。ViewHolder 点击处（L217 区域）在既有 `onItemClick(song, position)` 之后追加 `onItemViewClick?.invoke(song, position, ivCover)`（传封面 ImageView）。→ 8 个既有调用点零改动（默认 null）。
2. **`ChartAdapter` 同理**：`private val onItemViewClick: ((Chart, View) -> Unit)? = null`，点击处追加传行内封面 View。
3. **`LibraryFragment.playSong` 改为**：
   ```kotlin
   private fun playSong(song: Song, position: Int, playlist: List<Song>, coverView: View?) {
       repository.setPendingPlaylist(playlist)
       val intent = Intent(requireContext(), PlayerActivity::class.java).apply {
           putExtra("song", song); putExtra("clickIndex", position)
           addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
       }
       if (coverView != null) {
           coverView.transitionName = "coverTransition"   // 点击时动态设
           LgaTransitionController.launch(requireActivity(), coverView, intent)
       } else {
           LgaTransitionController.launch(requireActivity(), intent)  // 兜底
       }
   }
   ```
   favorites/history 两个 adapter 构造时传 `onItemViewClick = { song, pos, view -> playSong(song, pos, list, view) }`。
4. **transitionName 清除**：遵循 02-ARCH §5.3 标准模式「点击时动态设、返回后清除」——在 `LibraryFragment.onResume()` 对列表封面统一清空 transitionName（简单实现：`rvFavorites`/`rvHistory` 遍历可见 holder 置 `transitionName = null`；或依赖 PlayerActivity 返回后系统自动回收——推荐显式 onResume 清理，避免残留共享元素导致二次点击跳转异常）。
5. **④ 新条目覆盖**：歌单长条行（T04 新增）点击同样走 `LgaTransitionController.launch`（ChartAdapter 的 onItemViewClick 已就绪）。
6. **圆心规则**：launch 内部自动算封面屏幕圆心 → extra → PlayerActivity 优先用；退出由 `playExitReveal`（L485）覆盖 → **五入口统一**（首页卡/搜索/歌单/MiniPlayer/资料库）。

### 1.4 ④ 资料库长条重排 + ⑤⑥ 「我的」个人中心（P0-4/P0-5/P1-1）

**现状核对**：
- `fragment_library.xml` 顺序：cardProfile(54) → statsRow(140) → chipGroup(252) → layoutNeteasePlaylists(358, 2列网格) → layoutQqPlaylists(404, 2列网格) → layoutFavorites(450, 列表) → layoutHistory(514) → layoutLocalSongs(578) → layoutMore(654)。
- `LibraryState`（`viewmodel/LibraryViewModel.kt`）：`favorites: List<Song>`、`neteasePlaylists: List<Chart>`、`qqPlaylists: List<Chart>`、`recentHistory`、`localSongs`。
- `Song.source: String = "netease"`（`model/Song.kt` L69，"tencent"=QQ）→ **内存过滤即可，零 Dao 改动**（`FavoriteDao` 无 source 查询，不动）。
- `SettingsActivity` PRO：`activity_settings.xml` L129/138 `tvSetProBadge` + L149「无损音质 · 离线下载无限量 · 有效期至 2026-08」；`SettingsActivity.setupLgaProfileCard`（L305-330）L324-325 PRO 徽标 pulseSoft。
- `activity_settings.xml` 分组：存储(163) → 音乐平台同步(568) → 显示与动效(806) → 通用(910)。

**④ 方案（长条条目重排 + source 过滤）**：

1. `fragment_library.xml` 顺序重排为（Q2 拍板）：
   ```
   layoutFavorites  (① 已收藏歌曲 — 全部 source)
   layoutNeteaseSongs  (② 网易云收藏歌曲 — source=="netease")
   layoutQqSongs        (③ QQ音乐收藏歌曲 — source=="tencent")
   layoutNeteasePlaylists (④ 网易云收藏歌单)
   layoutQqPlaylists      (⑤ QQ音乐收藏歌单)
   layoutHistory       (⑥ 历史 — 次级保留)
   layoutLocalSongs    (⑦ 本地 — 次级保留)
   layoutMore          (⑧ 更多 — 次级保留)
   ```
   每个区块前加分类标题 TextView（`tvGroupTitleAll`/`tvGroupTitleNeteaseSongs`/`tvGroupTitleQqSongs`/`tvGroupTitleNeteasePlaylists`/`tvGroupTitleQqPlaylists`，样式 `LgaText.SectionTitle`）。
2. 新增 `layoutNeteaseSongs`/`layoutQqSongs` 两个区块（结构复制 `layoutFavorites`：标题 + RecyclerView `rvNeteaseSongs`/`rvQqSongs`，复用 `SongAdapter`）。
3. 数据接线（`LibraryFragment` L622 区域）：`state.favorites` 内存过滤：
   - ① 全部 = `state.favorites`（保留 `take(6)` 截断语义或按需调整）
   - ② = `state.favorites.filter { it.source == "netease" }`
   - ③ = `state.favorites.filter { it.source == "tencent" }`
   - ④⑤ 沿用 `neteasePlaylists`/`qqPlaylists`（ChartAdapter）。
4. 歌单长条化：新增 `item_chart_row.xml`（长条行：44-56dp 圆角封面 + 歌单名 + 数量 + chevron，玻璃卡承载），`ChartAdapter` 绑定新布局（构造参数 `@LayoutRes itemLayout: Int`，默认旧布局 → 零回归）。`item_chart.xml` 旧网格布局保留不删（C3）。
5. 移除 `cardProfile`（54）→ 用户信息以「我的」页为准（Q2）；`statsRow`/`chipGroup` 保留（非用户信息，维持现状）。
6. 每行点击进播放页走 ③ 统一转场（adapter 回调已在 T01 扩展）。
7. 入场动效：新增区块沿用 `LgaEnterObserver`/`StaggerItemAnimator`（已有），60fps。

**⑤⑥ 方案（SettingsActivity → 「我的」个人中心）**：

1. `activity_settings.xml` 分组重排（Q1 拍板，复用既有 12 动效）：
   ```
   cardSetProfile  (真实用户信息卡：头像/昵称/登录态/统计 — 数据源 NeteaseAuthManager/QqAuthManager)
   → 个性化（原「显示与动效」区块 + 新增 3 项开关）
   → 音乐（原「音乐平台同步」+ 音质/本地音乐）
   → 存储（缓存管理/数据备份）
   → 通用（反馈/关于/更新/下载线路/赞赏/新手引导/宣传提示频次）
   ```
   实现上为**调整既有区块的 XML 顺序**（把显示与动效区块上移、音乐平台同步区块下移），业务逻辑零改；分类标题文案沿用既有。
2. **去 PRO**（用户点名 C2 例外）：
   - `activity_settings.xml`：删 `tvSetProBadge` 节点（L129 区域）与「无损音质 · 离线下载无限量 · 有效期至 2026-08」文案（L149）。
   - `SettingsActivity.setupLgaProfileCard`（L305-330）：删 L324-325 PRO 徽标 pulseSoft 段与 `findViewById<View>(R.id.tvSetProBadge)` 引用。
   - 其余文案（头像昵称占位、通用分组）不动。
3. **新增 3 项个性化设置**（Q3 拍板）：
   - 频谱动效开关（Key `pref_eq_anim`，默认 true）→ `PlayerActivity` 读取，关闭则 eqSpectrum GONE。
   - 转场动效开关（Key `pref_transition_anim`，默认 true）→ `LgaTransitionController.launch` 读取，关闭则走普通 `startActivity`（不 reveal/共享元素）。
   - 低动效模式（Key `pref_reduced_motion`，默认 false）→ 对接 `LgaMotion.reducedMotion(ctx)` 既有闸门（App 内判断，**不写系统 `ANIMATOR_DURATION_SCALE`**，避免影响全局）。
   - 控件复用 `LgaToggleView`（既有），存储用 `SharedPreferences`（`getSharedPreferences("settings", MODE_PRIVATE)`），开关点击即生效（onResume 重读）。
4. **顶部用户信息卡**：改造 `setupLgaProfileCard` 为展示真实用户（头像/昵称/登录态：`NeteaseAuthManager`/`QqAuthManager` 读登录态，未登录显示「点击登录」入口，复用资料库原 `cardProfile` 的登录跳转逻辑迁移过来）。
5. **MainActivity 接线**（可选微调）：`nav_profile` 仍跳 `SettingsActivity`，可加 `Intent.FLAG_ACTIVITY_CLEAR_TOP` 或标题「我的」——行为不变，仅确认语义。

---

## 2. 文件清单（相对路径 · 标注 新增/修改）+ 依赖图

### 2.1 修改文件

```
app/src/main/java/com/melodyflow/app/
  ├─ ui/view/lga/LgaEqBarsView.kt        [修改] 新增 setFftBands(levels) + useFft 模式切换 + 28→40 插值（⑦）
  ├─ ui/PlayerActivity.kt                [修改] onFftBands 追加喂 eqSpectrum（⑦）；删除 tvSheetMore/showMoreDialog，
  │                                      新增 bindMoreSheetItems 绑定 8 功能项（⑧）
  ├─ adapter/SongAdapter.kt              [修改] 新增可选 onItemViewClick: ((Song, Int, View) -> Unit)?（③）
  ├─ adapter/ChartAdapter.kt             [修改] 新增可选 onItemViewClick: ((Chart, View) -> Unit)? + 可配 itemLayout（③④）
  ├─ ui/LibraryFragment.kt               [修改] playSong 补 LgaTransitionController.launch（③）；favorites 按 source
  │                                      过滤三组 + 新增 rvNeteaseSongs/rvQqSongs 接线 + 移除 cardProfile（④）
  ├─ ui/SettingsActivity.kt              [修改] 去 PRO 徽标动效（⑤）；setupLgaProfileCard 改真实用户信息卡；
  │                                      新增 3 项个性化开关读写（⑥）
  ├─ ui/HomeFragmentV3.kt                [修改] 反馈入口点击/样式逻辑（①）；电台双卡对称 + 平台文案 A/B→平台名（②）；
  │                                      ★ 16 处 emoji 文案一字不动
  ├─ util/FavoriteSyncManager.kt         [修改] 用户可见进度文案「音乐平台 A/B」→「网易云/QQ 音乐」（②）
  └─ ui/MainActivity.kt                  [修改·微调] nav_profile 跳「我的」语义确认（⑤，可选）

app/src/main/res/layout/
  ├─ fragment_home_v3.xml                [修改] btnTopFeedback 品牌色底 + ≥44dp；tvMarqueeFeedback 玻璃胶囊卡；
  │                                      cardQqRadio 补 btnQqRadioRefresh；radioNetease/radioQq 容器高 56→64dp（②①）
  ├─ activity_player.xml                 [修改] lgaControlSheet 改 NestedScrollView 可滚动；删 tvSheetMore；
  │                                      新增 tvSheetSleep/Speed/Eq/Share/CrossSource/Quality/Together/LyricCard（⑧）
  ├─ fragment_library.xml                [修改] 顺序重排 5 类长条 + 分类标题；新增 layoutNeteaseSongs/layoutQqSongs；
  │                                      移除 cardProfile（④）
  ├─ activity_settings.xml               [修改] 分组重排（个性化上移）；删 tvSetProBadge + 权益文案；
  │                                      新增 3 项 LgaToggleView 开关（⑤⑥）
  └─ item_chart_row.xml                  [新增] 歌单长条行（44-56dp 封面 + 歌单名 + 数量 + chevron，玻璃卡）（④）
```

### 2.2 新增文件

```
app/src/main/res/drawable/
  ├─ lga_pill_cta.xml                    [新增] 页脚反馈玻璃胶囊卡背景（Lga.GlassCard 风格 + 品牌色描边）（①）
  └─ lga_icon_feedback_brand.xml         [新增] 顶栏反馈按钮品牌色渐变底 + 描边（①）
```

> 无新增 Kotlin 类（C6：⑦ 扩展既有 LgaEqBarsView/BeatAnalyzer；③④ 仅扩展既有 adapter；⑧ 只改既有文件）。`item_chart_row.xml`/drawable 属资源目录，不受 C6「代码子包」限制。

### 2.3 依赖图

```mermaid
graph TD
  T01[T01 数据通道+回调基础设施] --> T02[T02 首页反馈+电台]
  T01 --> T03[T03 播放器频谱+更多Sheet]
  T01 --> T04[T04 资料库长条+统一转场]
  T01 --> T05[T05 我的页个人中心]
```

---

## 3. 数据结构与接口（类图）

```mermaid
classDiagram
  direction TB

  class LgaEqBarsView {
    <<View 已存在·扩展>>
    +barCount : Int = 4
    +isPlaying : Boolean
    +setBarCount(n: Int) void
    +setFftBands(levels: FloatArray) void  «新增 ⑦：FFT 数据通道»
    -useFft : Boolean = false  «新增：true=FFT驱动 / false=时间模拟回落»
    -resample(levels: FloatArray, n: Int) FloatArray  «新增：28→40 线性插值»
    -start() void  «useFft==true 时不启动 ticker»
    -decay() void  «400ms 衰减 + 重置 useFft=false»
  }

  class BeatAnalyzer {
    <<util 已存在·零改动>>
    +FFT_BAND_COUNT : Int = 28
    +setListener(l: BeatListener) void
    +start(audioSessionId: Int) Boolean
    +isRunning() Boolean
    +stop() void
    +onFftBands(bands: FloatArray)  «回调已存在，喂 lyrics/mood + 新增 eqSpectrum»
  }

  class SongAdapter {
    <<adapter 已存在·扩展>>
    +onItemClick: (Song, Int) -> Unit
    +onItemViewClick: ((Song, Int, View) -> Unit)? = null  «新增 ③：带封面 View 回调，默认 null 零回归»
  }

  class ChartAdapter {
    <<adapter 已存在·扩展>>
    +onItemClick: (Chart) -> Unit
    +onItemViewClick: ((Chart, View) -> Unit)? = null  «新增 ③④»
    +itemLayout: Int  «新增 ④：默认旧网格，传入 item_chart_row 长条»
  }

  class LgaTransitionController {
    <<object 已存在·零改动>>
    +launch(activity, coverView, intent) void  «③ LibraryFragment 接入第 5 入口»
    +launch(activity, intent) void  «兜底»
    +playEnterReveal(activity, rootView, centerView) void  «640ms»
    +playExitReveal(activity, rootView, centerView) void  «640ms»
  }

  class PlayerActivity {
    <<Activity 已存在·扩展>>
    -eqSpectrum : LgaEqBarsView?
    -lgaControlSheet : LgaGlassContainer?
    -bindMoreSheetItems() void  «新增 ⑧：绑定 8 功能项到一级 Sheet»
    -onFftBands(bands: FloatArray)  «修改 ⑦：追加 eqSpectrum?.setFftBands»
    -showMoreDialog() void  «删除 ⑧：二级跳转移除，逻辑抽入 bindMoreSheetItems»
  }

  class LibraryFragment {
    <<Fragment 已存在·扩展>>
    -playSong(song, position, playlist, coverView: View?) void  «修改 ③：LgaTransitionController.launch»
    -rvNeteaseSongs / rvQqSongs : RecyclerView  «新增 ④»
    +onResume() void  «修改：清空封面 transitionName»
  }

  class SettingsActivity {
    <<Activity 已存在·扩展>>
    -setupLgaProfileCard() void  «修改 ⑤：去 PRO 动效 + 真实用户信息»
    -setupPersonalizationSwitches() void  «新增 ⑥：3 项 LgaToggleView 开关 + SharedPreferences»
  }

  class HomeFragmentV3 {
    <<Fragment 已存在·扩展>>
    -renderStackedCovers(container, songs) void  «修改 ②：封面 72→48dp 不裁切»
    -updateRadioCards() void  «修改 ②：双卡对称 + 平台文案»
  }

  LgaEqBarsView ..> BeatAnalyzer : ⑦ setFftBands 数据通道(28→40 插值)
  PlayerActivity ..> LgaEqBarsView : ⑦ eqSpectrum
  PlayerActivity ..> LgaGlassContainer : ⑧ 一级 Sheet 承载
  SongAdapter ..> LibraryFragment : ③ onItemViewClick(封面 View)
  ChartAdapter ..> LibraryFragment : ③④ onItemViewClick + item_chart_row
  LibraryFragment ..> LgaTransitionController : ③ 统一转场
  SettingsActivity ..> LgaToggleView : ⑥ 个性化开关
  HomeFragmentV3 ..> LgaGlassContainer : ① 页脚反馈胶囊(lga_pill_cta)
```

> 设计原则：⑦ 扩展既有 View/分析器、③ 扩展既有 adapter（默认参数零回归）、⑧ 只改既有 Activity/布局、④⑤⑥ 只改既有页面。**全程无新 Kotlin 类、无新子包**（C6）。

---

## 4. 程序调用流程（时序图）

### 4.1 ⑦ 频谱实时律动：Visualizer FFT → eqSpectrum

```mermaid
sequenceDiagram
  participant VS as Visualizer(framework)
  participant BA as BeatAnalyzer
  participant PA as PlayerActivity
  participant EQ as LgaEqBarsView

  Note over VS,EQ: 播放中（isPlayingFlow=true）
  VS->>BA: onFftDataCapture(fft)
  BA->>BA: computeBands(28段, EMA+峰值归一化+sqrt)
  BA->>PA: onFftBands(bands 0..1)
  alt beatAnalyzer.isRunning() == true
    PA->>EQ: eqSpectrum?.setFftBands(bands)
    EQ->>EQ: if(!isPlaying) return; 28→40 插值; scales=clamp(bands); useFft=true; invalidate()
  else Visualizer 失败(无权限/蓝牙)
    Note over EQ: useFft=false → start() 时间模拟 ticker 继续 → 不白屏
  end
  Note over EQ: 暂停 → isPlayingFlow=false → decay() 400ms 衰减 + useFft=false
```

### 4.2 ③ 资料库点歌 → 播放页（五入口统一转场）

```mermaid
sequenceDiagram
  participant L as LibraryFragment
  participant SA as SongAdapter
  participant LTC as LgaTransitionController
  participant PA as PlayerActivity

  L->>SA: onItemViewClick = { song, pos, view -> playSong(..., view) }
  SA->>L: onItemViewClick(song, position, ivCover)
  L->>L: playSong: view.transitionName = "coverTransition"
  L->>LTC: launch(requireActivity(), ivCover, intent)
  LTC->>LTC: 算 ivCover 屏幕圆心 → extra KEY_REVEAL_CX/CY
  LTC->>PA: startActivity(intent, makeSceneTransitionAnimation(ivCover, "coverTransition"))
  PA->>PA: playEnterReveal(root, ivAlbumBg) — 640ms reveal(圆心=extra) + 400ms 封面 FLIP
  Note over PA: 退出 playExitReveal 640ms 反向，圆心与进入一致
```

### 4.3 ⑧ 更多一级玻璃 Sheet

```mermaid
sequenceDiagram
  participant U as 用户
  participant PA as PlayerActivity
  participant Sheet as lgaControlSheet(NestedScrollView)

  U->>PA: 点击 btnMore
  PA->>Sheet: showLgaControlSheet() — 400ms emphasized 上滑 + scrim + blur
  Sheet-->>U: 显示：队列/模式/歌词全屏 + 睡眠/倍速/均衡器/分享/跨源/音质/一起听/歌词卡(可滚动)
  U->>Sheet: 上滑拉取 → NestedScrollView 滚动调出全部功能
  U->>PA: 点击任一功能行(tvSheetSleep 等)
  PA->>PA: 直接执行功能（不再弹二级 Dialog）
```

---

## 5. 有序任务列表（按依赖/实现顺序 · 共 5 任务）

> 分组原则：按功能模块分 5 组，均只依赖 T01（基础设施），避免长线性链。每任务含「文件 + 加什么 + 验收点」，工程师可直接照做。

### T01 · 数据通道 + 回调基础设施（P0，阻塞 T02–T05）🔒

- **依赖**：无 ｜ **优先级**：P0
- **源文件**：`ui/view/lga/LgaEqBarsView.kt`(改)、`adapter/SongAdapter.kt`(改)、`adapter/ChartAdapter.kt`(改)、`res/drawable/lga_pill_cta.xml`(新)、`res/drawable/lga_icon_feedback_brand.xml`(新)
- **加什么**：
  1. `LgaEqBarsView.setFftBands(levels: FloatArray)` + `useFft` 模式（§1.1）：入口守卫 `if(!isPlaying) return`；长度不匹配线性插值到 `barCount`；clamp 0..1 写 scales；`start()` 在 `useFft==true` 时不启 ticker；`decay()` 结束重置 `useFft=false`。
  2. `SongAdapter` 新增 `onItemViewClick: ((Song, Int, View) -> Unit)? = null`，点击处传 `ivCover`（既有 `onItemClick` 保留，顺序先旧后新）。
  3. `ChartAdapter` 新增 `onItemViewClick: ((Chart, View) -> Unit)? = null` + 构造参数 `itemLayout: Int`（默认旧网格布局）。
  4. 反馈视觉 drawable：`lga_pill_cta.xml`（玻璃胶囊卡背景，品牌色描边+白透内高光）、`lga_icon_feedback_brand.xml`（顶栏品牌色渐变底图标）。
- **验收点**：`LgaEqBarsView` 编译通过；SongAdapter/ChartAdapter 8+1 处既有调用点零改动仍编译通过；新增 drawable 可被布局引用。

### T02 · 首页反馈入口强化 + 电台双卡对称（P0：① ②）

- **依赖**：T01 ｜ **优先级**：P0
- **源文件**：`ui/HomeFragmentV3.kt`(改)、`res/layout/fragment_home_v3.xml`(改)、`util/FavoriteSyncManager.kt`(改)
- **加什么**：
  1. ① 顶栏 `btnTopFeedback`：`Lga.IconGlass` 基础上换 `lga_icon_feedback_brand` 底 + tint `lga_text_on_brand`，`minWidth/minHeight/padding` 保证触控区 ≥44dp；页脚 `tvMarqueeFeedback` 换 `lga_pill_cta` 玻璃胶囊卡（保留 marquee 滚动 + `showFeedbackDialog()` 点击 + QQ 群号 1070171969 不动）。
  2. ② `cardQqRadio` 补 `btnQqRadioRefresh`（对称「换一批」，点击逻辑复用 `loadRadio()`，见 HomeFragmentV3 L758 对齐）；`renderStackedCovers` 封面 72→≤48dp、叠放偏移 8/4dp（保证 56→64dp 容器内完整，以真机无裁切为准）。
  3. ② 平台文案：HomeFragmentV3 L996/1010/1016/1020「音乐平台 A/B」→「网易云 / QQ 音乐」；`FavoriteSyncManager.kt` L43/151/189 用户可见进度文案同步改平台名。
- **验收点**：首屏（不滚动）可见 ≥1 个明确反馈入口（对比度 ≥3:1、触控 ≥44dp）；两卡高度差 ≤2dp、封面无裁切；`grep -rn "音乐平台 [AB]" app/src/main/java` 用户可见路径 0 命中；**16 处 emoji 文案 0 删除**。

### T03 · 播放器频谱实时律动 + 「更多」一级玻璃 Sheet（P0：⑦ ⑧）

- **依赖**：T01 ｜ **优先级**：P0
- **源文件**：`ui/PlayerActivity.kt`(改)、`res/layout/activity_player.xml`(改)、`res/layout/dialog_player_more.xml`(保留不删·清理引用)
- **加什么**：
  1. ⑦ `initBeatAnalyzer` 的 `onFftBands`（L2061-2066）追加 `if (beatAnalyzer?.isRunning() == true) eqSpectrum?.setFftBands(bands)`；确认暂停衰减链路（isPlayingFlow → `eqSpectrum.isPlaying`）不变；⑥ 频谱开关预留读取位（onResume 重读 `pref_eq_anim`，关则 GONE）。
  2. ⑧ `activity_player.xml`：`lgaControlSheet` 内 LinearLayout → NestedScrollView（内部仍 LinearLayout vertical），删 `tvSheetMore`，新增 8 行功能项（§1.2 ID 列表，图标自 dialog_player_more.xml 复制）。
  3. ⑧ `PlayerActivity`：删 `tvSheetMore` findView/点击（L781/787）；删 `showMoreDialog()`（L2193）；新增 `bindMoreSheetItems()` 把原二级菜单 8 项逻辑抽为私有方法逐项绑定；`dialog_player_more.xml` 保留不删，其 ID 的 findViewById 随 showMoreDialog 删除而清理。
- **验收点**：播放中频谱随音乐 FFT 实时律动（帧率 ≥15fps、鼓点可见跳变）；暂停 400ms 衰减、继续播放恢复真实数据；Visualizer 失败回落时间模拟不白屏；「更多」只弹一层可滚动玻璃 Sheet（≥12 项）、无「更多选项」字样；睡眠/倍速/均衡器/分享/跨源/一起听/歌词卡行为与现二级菜单一致；`dialog_player_more.xml` 文件仍在。

### T04 · 资料库长条重排 + 统一转场（P0：③ ④）

- **依赖**：T01 ｜ **优先级**：P0
- **源文件**：`ui/LibraryFragment.kt`(改)、`res/layout/fragment_library.xml`(改)、`res/layout/item_chart_row.xml`(新)
- **加什么**：
  1. ③ `playSong` 改 `LgaTransitionController.launch`（§1.3）；favorites/history adapter 传 `onItemViewClick` 带封面 View；`onResume` 清空列表项 transitionName。
  2. ④ `fragment_library.xml` 重排（§1.4 顺序 ①→⑧）；新增 `layoutNeteaseSongs`/`layoutQqSongs` 区块 + 分类标题；移除 `cardProfile`；`statsRow`/`chipGroup` 保留。
  3. ④ `LibraryFragment` 接线：`rvNeteaseSongs`/`rvQqSongs` 用 SongAdapter，数据 = `state.favorites.filter { it.source == "netease"/"tencent" }`；歌单 ChartAdapter 传 `item_chart_row` 长条布局 + `onItemViewClick` 转场。
  4. ④ 新增 `item_chart_row.xml`：长条行（44-56dp 圆角封面 + 歌单名 + 数量 + chevron，玻璃卡），入场沿用 `LgaEnterObserver`/`StaggerItemAnimator`。
- **验收点**：首屏自上而下 5 类长条顺序正确；② 内全部 netease、③ 内全部 tencent 零串台；歌单与歌曲平台归属独立；资料库点歌进播放页 = 640ms reveal + 400ms 封面 FLIP，返回 640ms 反向圆心一致；五入口转场规格一致；滚动 60fps。

### T05 · 「我的」页个人中心（P0：⑤ ⑥）

- **依赖**：T01 ｜ **优先级**：P0（⑤）/ P1（⑥）
- **源文件**：`ui/SettingsActivity.kt`(改)、`res/layout/activity_settings.xml`(改)、`ui/MainActivity.kt`(改·微调)
- **加什么**：
  1. ⑤ 去 PRO：`activity_settings.xml` 删 `tvSetProBadge` 与「无损音质 · 离线下载无限量 · 有效期至 2026-08」；`SettingsActivity.setupLgaProfileCard` 删 pulseSoft 段与 findViewById。
  2. ⑤ 用户信息卡：`setupLgaProfileCard` 改造为真实用户信息（头像/昵称/登录态，NeteaseAuthManager/QqAuthManager），未登录显示登录入口（复用资料库 cardProfile 迁移的登录跳转逻辑）。
  3. ⑥ 分组重排：`activity_settings.xml` 顺序调整为 用户信息卡 → 个性化(显示与动效+新增) → 音乐 → 存储 → 通用（业务逻辑零改）。
  4. ⑥ 新增 3 项个性化开关：频谱动效（`pref_eq_anim`）/转场动效（`pref_transition_anim`）/低动效模式（`pref_reduced_motion`，对接 `LgaMotion.reducedMotion`，App 内判断不写系统设置）；控件复用 `LgaToggleView`，SharedPreferences 持久化，onResume 重读。
  5. `MainActivity.nav_profile` 跳转确认（标题/flag 微调，行为不变）。
- **验收点**：「我的」tab 落地为个人中心，头像/昵称/登录态与已登录平台一致；`grep "PRO\|Pro用户\|有效期至"` 用户可见路径 0 命中；原设置全部条目按 ≥4 分类聚合零功能丢失；3 项开关默认值与现状一致、开关即生效（频谱关→播放页频谱隐藏；转场关→普通 startActivity；低动效→LgaMotion 降级）。

> 任务条数说明：5 个依赖有序主任务（T01 阻塞 T02–T05，其余相互独立可并行），覆盖全部 7 P0 + 1 P1。每任务 ≥3 文件、按功能模块分组，不按单文件拆分。

---

## 6. 依赖包列表

| 包 | 是否新增 | 来源 | 用途 | 权衡 |
|---|---|---|---|---|
| `android.media.audiofx.Visualizer` | **否** | framework（API 9+） | ⑦ FFT 实时频谱 | **确认无需新库**；既有 `BeatAnalyzer` 已封装权限/兜底/重试，仅加数据通道 |
| `ViewAnimationUtils` / `ActivityOptionsCompat` | 否 | framework / AndroidX | ③ 转场（已存在） | 零依赖 |
| `RenderEffect` / 静态模糊 | 否 | framework API31+ / 既有 | ⑧ 玻璃 Sheet（已存在） | 沿用 02-ARCH 三档策略 |
| `androidx.dynamicanimation` | **不新增** | — | — | 本轮无新手势弹簧需求；Sheet 入场沿用既有脚本动画 |
| 第三方 BlurView / Compose | **不引入** | — | — | 沿用既有决策 |

**结论：本轮零新增依赖包**（Visualizer 为 framework API 已确认；⑧ 玻璃化复用既有 `LgaGlassContainer`）。

---

## 7. 共享知识 / 不冲突策略

**跨文件约定**：
- **常量唯一源**：沿用 02-ARCH §8 —— Kotlin 侧 `LgaMotion.kt`，资源侧 `tokens_aurora.xml`/`tokens_aurora_dimens.xml`；新增时长/尺寸先加 XML 再镜像 const。本轮基本无新常量。
- **transitionName 固定 `coverTransition`**：列表项点击时动态设、`onResume` 返回后清除（标准模式，02-ARCH §5.3）。
- **转场规格**：五入口统一 640ms reveal 进/出 + 400ms 共享元素 + 封面 on-screen 圆心（Intent extra `KEY_REVEAL_CX/CY`）。
- **个性化开关持久化**：`SharedPreferences("settings")`，Key `pref_eq_anim`/`pref_transition_anim`/`pref_reduced_motion`；各消费方在 `onResume` 重读，避免注册全局监听。
- **资源保留（C3）**：`dialog_player_more.xml`、`feedback_banner_pulse.xml`、`item_chart.xml` 一律**不删**，只移除引用/调用；引用清理随相关函数删除一并完成。
- **平台称呼**：用户可见文案统一「网易云 / QQ 音乐」；注释可保留「音乐平台 A/B」或一并清理（验收以用户可见路径为准）。

**8 项间冲突点处理**：
| 冲突 | 处理 |
|---|---|
| ⑤ ↔ ④（cardProfile 迁移） | `cardProfile` 从 `fragment_library.xml` 移除，用户信息以「我的」页为准（Q2）；原登录跳转逻辑迁入 `SettingsActivity` 用户信息卡 |
| ③ ↔ ④（转场覆盖新条目） | T01 统一扩展 SongAdapter/ChartAdapter 的 `onItemViewClick`（默认 null 零回归），T04 新条目直接复用 |
| ⑦ ↔ 02-ARCH P0-13（setBarCount 40） | 只加 `setFftBands` 数据通道，不触碰既有 4 条首页频谱行为（首页 `LgaEqBarsView` 未接 FFT，保持时间模拟） |
| ⑦ ↔ lyricsFocusAdapter（28 段） | `BeatAnalyzer` 28 段输出**零改动**；28→40 插值在 `LgaEqBarsView.setFftBands` 内部完成，歌词高潮检测零回归 |
| ⑧ ↔ C3（dialog_player_more.xml） | 保留死资源不删，仅移除 inflate 与二级跳转；其 ID 引用随 `showMoreDialog()` 删除而清理 |
| ② ↔ C1（平台 A/B 文案） | 平台称呼非 C1 撒娇文案，可改；16 处 emoji 文案仍一字不动 |
| ① ↔ C3（feedback_banner_pulse.xml） | 历史横幅保留不删；默认形态切换到强视觉双入口（顶栏品牌图标 + 页脚胶囊） |
| ⑤ ↔ 02-ARCH T5（PRO 徽标 pulseSoft） | 02-ARCH T5.3 将 PRO 徽标 pulseSoft 列为 P2 新增动效——**本轮改为删除**（用户点名 C2 例外），属唯一覆盖既有 02-ARCH 的决策点 |
| ⑥ ↔ ⑦⑧（开关联动） | 频谱开关关 → eqSpectrum GONE；转场开关关 → `LgaTransitionController.launch` 走普通 startActivity（在 launch 内读 pref 降级）；低动效 → `LgaMotion.reducedMotion` 已有闸门 |

**绝对不动（一票否决）**：
- `HomeFragmentV3.kt` 16 处 emoji 撒娇文案字符串（C1；唯一例外 = 用户点名删除的 PRO 徽标/权益文案）。
- `dialog_player_more.xml` / `feedback_banner_pulse.xml` / `item_chart.xml`（C3 资源保留）。
- `transitionName` 值 `coverTransition`；`ui/` 扁平结构（不新建子包）；不引入 Compose / 第三方 blur。
- 既有 6 屏已完成动效不回退（除本次 8 项明确改动）。

---

## 8. 待明确事项（≤3 条）

1. **⑦ 28→40 插值位置**：已推荐在 `LgaEqBarsView.setFftBands` 内部做线性插值（`BeatAnalyzer` 输出 28 段零改动、歌词高潮检测零回归）。请确认工程师接受此内聚方案，而非在 `BeatAnalyzer` 增加可配置 bandCount（后者需额外回调、回归风险更高）。
2. **④ 歌单长条化方式**：已推荐新增 `item_chart_row.xml` + `ChartAdapter` 增加 `itemLayout` 参数（旧 `item_chart.xml` 保留不删，ChartAdapter 仅 LibraryFragment 使用、零外部回归）。请确认接受新增布局资源而非原地改 `item_chart.xml`。
3. **⑥ 低动效模式作用域**：已推荐仅 App 内判断（读 `pref_reduced_motion` 后覆写 `LgaMotion.reducedMotion` 行为），**不写系统 `Settings.Global.ANIMATOR_DURATION_SCALE`**（避免影响全局/需 WRITE_SETTINGS 权限）。请确认接受 App 内作用域。

---

> **交付物**：本文档 `docs/lga-redesign/04-ARCH-improvements.md`；配套类图 `04-class-diagram.mermaid`、时序图 `04-sequence-diagram.mermaid` 同目录，供工程师渲染。
> **约束遵守自检**：C1（仅删 PRO 例外）✓ C6（零新类/零新子包）✓ 6 决策不变 ✓ 无 Compose/无第三方 blur ✓ Visualizer framework API 零新依赖 ✓ 任务 ≤5 且 ≥3 文件/任务 ✓ dialog_player_more/feedback_banner_pulse 保留 ✓。
