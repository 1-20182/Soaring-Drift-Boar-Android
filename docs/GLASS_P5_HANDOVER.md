# Glass Music 2.0 · P5 交接文档

> 状态（2026-10-27 收尾）：**P5 已完成、P6 已完成**。收尾与验证细节见 `docs/GLASS_P6_REPORT.md`。
> 本文保留为历史交接记录，§3~§4 的"待办"已全部执行完毕，仅 §4.3 播放页按建议保留 XML 视觉改造（未 Compose 化）。

> 生成时间：2026-10-27
> 用途：上下文超限后由**新会话**接续执行剩余改造。本文是唯一交接真源，读完即可开工。
> 规范真源：`AGENTS.md`（最高效力）+ `docs/GlassMusic2_Rebuild_Spec.md`（V2.0）
> 设计唯一真源：`prototype-minimal-glass/`（已验收，**禁止再改原型**）

---

## 0. 一句话现状

> **2026-10-27 收尾后**：P1~P6 全部完成；`GlassMoreScreens.kt` 已按职责拆为
> `GlassMoreScreens` / `GlassCloudScreens` / `GlassSettingsScreens` / `GlassDialogs` / `GlassAboutScreens`；
> 旧件 grep 归零；`assembleDebug` exit 0。详见 `docs/GLASS_P6_REPORT.md`。

- P1 设计令牌、P2 玻璃表面、P3 壳层、P4 四个一级页：**已完成**。
- P5 二级/三级页：**进行中**。已完成 `SubTopBar`、`BatchSelectBar`/`SelectionTick`、歌单详情、歌曲列表、歌曲详情。
- 剩余：`GlassMoreScreens.kt` 内 15 个二级页 + 十余个对话框/浮层、`GlassRadioDetailScreen`、`GlassPlaylistsScreen`、`GlassPerformanceScreen`、**播放页（`PlayerActivity`，传统 View 体系）**。
- P6 资源与全局残留：**未开始**。
- 最近一次构建：`.\gradlew.bat assembleDebug --console=plain -q` → **exit 0**（P5 上述改动全部编译通过）。

---

## 1. 三条长期铁律（违反即返工）

1. **双色铁律**：黑白只约束「主界面背景基底」——背景、导航、文本、按钮、卡片、描边。**歌曲封面及其派生的彩色不受限**（`COVER_PALETTE`、`ChartCover`、`GradientCover` 保留）。
   - 禁止：`Brush.horizontalGradient(Brand, Brand2)` 之类品牌渐变按钮/进度条（P5 已删除两处）。
   - 允许：封面占位渐变、封面取色。
2. **玻璃态必须真实**：必须是真液态玻璃（`KTGlassSurface` 折射），不接受「白卡 + 阴影」。
3. **能用现成就不自研**：动画/转场/手势/模糊/取色一律优先现成方案；自研前必须举证。

附加工程红线：**数据层（MusicRepository/DB/MediaService/播放链路）不动，只换视觉壳**。

---

## 2. 设计真源速查

目录：`d:\melodyflow-android\prototype-minimal-glass\`

| 文件 | 关键内容 |
|---|---|
| `index.html` L120-155 | `aside.rail`（4 导航 + rail-foot）、`header.topbar`（汉堡 / 居中 serif 标题 / 右上「听歌识曲」） |
| `index.html` L160-246 | `#view-recommend`：todayLabel、h-recommend、page-lede、vinylSection（唱片 + 「播放歌单」）、quick-grid、sec-head +「播放全部」、recommendBody |
| `index.html` L249-258 | `#view-favorites`：eyebrow「本地数据 · 立即生效」/ h1 + count-badge / lede |
| `index.html` L261-273 | `#view-recents`：eyebrow「按最近播放排序」/ h1 + badge / sec-head +「清空」 |
| `index.html` L276-289 | `#view-search`：search-field + `#searchInput` placeholder「搜歌名、歌手或专辑…」 |
| `index.html` L296-340 | `nav.tabbar` 4 Tab、`div.dock`（迷你播放器 + 进度线 + prev/play/next） |
| `index.html` L343-425 | 播放页：页面内模态卡 `#playerCard.glass.glass--strong`（grip / 三列 top / sheet 左右分栏 / progress / controls / extras / queue） |
| `styles/tokens.css` | 颜色/字号/圆角/间距真源 |
| `styles/components.css` | `.pill` `.chip` `.row` `.empty` `.cover` 等组件形态 |
| `scripts/app.js` | `rowHTML` L196-218、`listHTML` L220-224、`fmt` L44-49、`renderFavorites` L376-390、`renderRecents` L392-416、`renderSearch` L861-899、清空两步确认 L1222-1234（2.6s 窗口） |

**注意**：原型**没有**「歌单详情 / 歌曲列表 / 歌曲详情」页面。这三个是 Android 独有二级页，只需沿用同一套中性玻璃语言（`PageScaffold` + `PageHead` + `ProtoSongRow`），不追求 1:1。

---

## 3. 进度看板

| 阶段 | 内容 | 状态 |
|---|---|---|
| P1 | `GlassTokens.kt` 中性黑白体系（保留全部符号名） | ✅ |
| P2 | `GlassSurface.kt` 填充/毛玻璃/阴影中性化 | ✅ |
| P3 | `GlassChrome.kt` 新建 + `GlassHomeActivity` 四 Tab 壳（rail/topbar/dock/tabbar/toast） | ✅ |
| P4 | 一级页：推荐 / 搜索 / 我喜欢 / 播放历史 | ✅ |
| P5 | 二级三级页（本文件 §4、§6） | 🚧 |
| P6 | `colors.xml` / Manifest / 全局残留 / 删除 `PillButton` / 编译验证 | ⬜ |

### P5 已完成（全部已编译通过）

1. **`GlassHomeScreen.kt` · `SubTopBar`（L889）** —— 全站二级页顶栏，改为三列：
   - `KTGlassSurface(radius = LiquidGlassTokens.TopBarRadius)`
   - 左：40dp 槽 + 36dp 返回圆键（`Glyph.BACK` 18dp / stroke 2.2f）
   - 中：`GlassTokens.Type.SerifTitle`（17sp serif W600），居中、单行省略
   - 右：40dp 槽，**仅当 `onSearch != null`** 才渲染 34dp `KTGlassSurface(radius = 17.dp, highlightStyle = GlassHighlightRound)` + `Glyph.SEARCH` 17dp
   - 修掉的旧 bug：标题曾左对齐 Title1/W800；`onSearch == null` 时仍画不可点搜索圆钮；图标用 `Brand` 色。
2. **`GlassHomeScreen.kt` · 共享 `SongRow`（L1280）** —— 文本中性化：标题 14sp/W600/`InkSub`，副标题 12sp/`Ink4`，时长 12sp/`Ink4`。
3. **`GlassPageScaffold.kt` · `BatchSelectBar`（L1171）/ `SelectionTick`（L1213）** —— 去 `GlassCard` + `PillButton`，改 `Frost2 + 1dp LineMid` 卡 + `ProtoPill`；勾选态实心 `Solid` + `SolidInk` 勾。
4. **`GlassPlaylistDetailScreen.kt`（歌单详情）** —— 全页重写：
   - `HeadCard` 去 `GlassCard`，壁纸上直接排布（74dp 封面 + serif 标题 + 数量 + 「播放歌单」`ProtoPill(primary=true)`）
   - 删除品牌渐变 `PlayAllPill`、`MfAnimatedNumber`
   - `ToolsBar`：搜索框 `Frost2 + LineMid`；排序 `ProtoChip`；「去重/导出/离线下载」`ProtoPill(compact=true)`
   - `SongCard`：`ProtoSkeletonList` / `ProtoEmpty` / 私有 `SongRow`（58dp min，无分隔线、无品牌 PLAY 图标）
   - `DownloadProgressCard` / `dlBlocked` / `ExportPlaylistDialog` / `ExportOption` 全部中性化
   - 功能全保留：三种排序落库、去重、长按多选、`BatchSelectBar`、导出、离线下载权限闸门、`reportCoverMorphStart`
5. **`GlassSongListScreen.kt`（榜单/平台歌单歌曲列表）** —— `HeaderCard` 去卡改壁纸直排（92dp 封面 + serif 标题 + 「播放全部」/「整单加入」）；删除 `PlayAllPill` / `PlusGhostPill` / 私有 `fmtDuration`（改用 `homeDuration`）；空态/加载改 `ProtoSkeletonList` / `ProtoEmpty`。
6. **`GlassMoreScreens.kt` · `GlassSongDetailScreen`（L3574）** —— serif 标题 + `ProtoPill` 三联（播放/收藏/更多）+ 中性渐变封面块 + 5 行 `ListRow` 卡。

---

## 4. 剩余待办清单（按文件）

### 4.1 `GlassMoreScreens.kt`（旧件 116 处，最大战场）

函数行号索引（用于把 grep 行号映射到页面）：

| 行 | 函数 | 说明 |
|---|---|---|
| 113 | `GlassHistoryScreen` | **已完成**（P4 新实现，仅作参考样板） |
| 235 | `GlassImportScreen` | 导入歌单 |
| 415 | `GlassLocalSongsScreen` | 本地歌曲（辅助：`doLocalScan` 608 / `formatMs` 641 / `LocalSongRow` 659） |
| 730 | `GlassCachedScreen` | 已缓存（`fmtSize` 788 / `CachedSongRow` 798） |
| 845 | `GlassDownloadsScreen` | 下载管理（`DownloadRow` 902 / `DoneRow` 917） |
| 980 | `GlassCloudDriveScreen` | 网盘（`BackupViewerDialog` 1274） |
| 1382 | `GlassStorageScreen` | 存储（`LegendDot` 1508） |
| 1524 | `GlassSourcesScreen` | 音源管理 |
| 1602 | `GlassConnectivityScreen` | 音源连通性 |
| 1726 | `GlassBgScreen` | 外观/背景 |
| 1934 | `GlassSettingsScreen` | 设置（`LyricOverlaySwitchRow` 2365 / `SupportDevDialog` 2417） |
| 2455 | `GlassInfoDialog` | 通用信息对话框 |
| 2498 | `SleepTimerDialog` | 定时关闭 |
| 2565 | `MemorialDialog` | 纪念日 |
| 2635 | `ScanDirDialog` | 扫描目录 |
| 2727 | `LyricOffsetDialog` | 歌词偏移 |
| 2771 | `DownloadRouteDialog` | 下载路径 |
| 2803 | `PromoFreqDialog` | 推广频率 |
| 2822 | `FontChip` | 字体 chip（**可整体改 `ProtoChip`**） |
| 2850 | `OptionChip` | 选项 chip（同上） |
| 2882 | `FontFamilyPicker` | 字体选择 |
| 2901 | `GlobalFontDialog` | 全局字体 |
| 2955 | `LyricsFontDialog` | 歌词字体 |
| 3062 | `SourceCountDialog` | 音源计数 |
| 3109 | `IconPickerDialog` | 图标选择 |
| 3158 | `ChangelogDialog` | 更新日志 |
| 3186 | `PrivacyPolicyDialog` | 隐私政策 |
| 3217 | `UserAgreementDialog` | 用户协议 |
| 3246 | `GlassAboutScreen` | 关于 |
| 3308 | `GlassFeedbackScreen` | 反馈加群 |
| 3380 | `GlassLansyncScreen` | 多端同步 |
| 3537 | `GlassCreditsScreen` | 鸣谢 |
| 3574 | `GlassSongDetailScreen` | **已完成** |
| 3615 | `Divider` | 私有分隔线 |
| 3629 | `WebDavCard` | 网盘卡片（含 `GlassCard` + `GlyphIcon(Brand)`） |

> 旧件 = `PillButton(` / `MfEmptyState(` / `MfLoading(` / `MfAnimatedNumber(` / `GlassCard(`。
> 先跑一次带行号的 grep，再按上表定位是哪个页面，逐页改造。

### 4.2 独立文件

| 文件 | 旧件数 | 具体位置 |
|---|---|---|
| `GlassPerformanceScreen.kt` | 7 | `GlassCard` 202 / 266 / 298；`PillButton` 232 / 245 / 246 / 306 |
| `GlassRadioDetailScreen.kt` | 4 | `GlassCard` 116 / 198 / 228；`MfEmptyState` 201 |
| `GlassPlaylistsScreen.kt` | 4 | `GlassCard` 103 / 168 / 219；`MfEmptyState` 159 |
| `GlassHomeScreen.kt` | 1 | `GlassCard` 1019（彩蛋/提示卡，待查后决定替换或保留） |
| `GlassActivityRoot.kt` | 1 | 注释中的 `GlassCard` 字样（**不是代码，无需改**） |
| `GlassSurface.kt` | 1 | `GlassCard` 定义本体（P6 决定是否删除） |
| `GlassPageScaffold.kt` | 9 | `PillButton` 等旧件定义（P6 删除） |

### 4.3 播放页（最大不确定项）

- **现状**：`app/src/main/java/com/melodyflow/app/ui/PlayerActivity.kt` 是**传统 View/XML 体系**。
  - `setContentView(R.layout.activity_player)` @ L755
  - 下拉返回手势：`rootLayout.translationY` @ L1928-2001 + `swipeDismissSpring`
  - 队列浮层：`CoverQueueOverlay`（L132 / 1467 / 1483）
  - 布局文件：`res/layout/activity_player.xml`（含横屏变体）
- **`PlayerExpandOverlay.kt` 不是播放页**：它是 MiniPlayer→FullPlayer 的跟手预览层（`progress: () -> Float` 驱动封面缩放/位移/圆角 + 背景 blur），唯一控制回调是 `onTogglePlay`。
- **任务**：按原型 `index.html` L343-425 对齐「卡片化悬浮 + 边缘拖拽」：
  - 卡片圆角悬浮、上方露出背景与 grip
  - 顶部三列（关闭 / 「正在播放」eyebrow / 队列）
  - sheet 左右分栏（封面 | 标题 + 进度 + 三键 + extras）
  - 背景 `#playerScrim` + `#playerBloom`
- **实施建议（重要）**：不要重写播放链路。优先在 XML 内做视觉改造（根布局透明 + 内层卡片 + 圆角/阴影/背景 scrim），保留 `PlayerActivity` 现有所有回调、Glide 链、`CoverQueueOverlay`、下拉手势。若必须 Compose 化，单独开一批并先在真机验证手势/转场。
- 必须遵守 `AGENTS.md`「关键红线」：不得破坏 Glide 加载链；任何可见元素不得直角；数据层不动。

### 4.4 P6 残留与资源

- `res/values/colors.xml`、`AndroidManifest.xml` 的主题/背景色核对（是否仍有品牌紫/粉金）。
- 全局 grep：`PillButton` / `MfEmptyState` / `MfLoading` / `MfAnimatedNumber` / `GlassCard` 旧用法 → 归零后删除 `PillButton` 定义（`GlassPageScaffold.kt` L493）。
- 规范要求的残留词：`Old` / `Legacy` / `V1` / `Deprecated` / `TestTheme` / `Unused`；`OldScreen` / `HomeScreenV1` / `PlayerScreenOld`。
- 最终 `assembleDebug` 验证。

---

## 5. 旧 → 新 替换映射（照此执行，不要自创）

| 旧 | 新 | 备注 |
|---|---|---|
| `PillButton(text)` | `ProtoPill(text)` | 高 32；无图标、无禁用态 |
| `PillButton(text, primary = true)` | `ProtoPill(text, primary = true)` | 实心黑底白字 |
| `PillButton(text, ghost = true)` | `ProtoPill(text, compact = true)` | ghost 无对应，用次级胶囊 |
| 危险操作按钮 | `ProtoPill(text, danger = true)` | 1dp `LineStrong` 描边 |
| `MfEmptyState(...)` | `ProtoEmpty(glyph, title, text[, actionLabel, onAction])` | 图标用 `Glyph.*` |
| `MfLoading(...)` / 骨架 | `ProtoSkeletonList(count = 5)` | |
| `MfAnimatedNumber(...)` | 直接 `Text` | 去数字滚动动画 |
| `GlassCard { ... }`（内容卡） | `Modifier.clip(RoundedCornerShape(Radius.Card)).background(Frost2).border(1.dp, LineMid, shape)` | 需要真玻璃时用 `KTGlassSurface` |
| `GlassCard` 整屏背板 | **保留**（`GlassSongListScreen` L169 例外，属固定一屏背板） | |
| 品牌渐变按钮/进度 | `GlassTokens.Solid` 实心 / `ProtoPill(primary)` | 双色铁律 |
| `FontChip` / `OptionChip` | `ProtoChip(text, selected)` | |
| 页面标题（大号粗黑） | `PageHead(eyebrow, title, badge, lede)` | serif 标题 + 计数徽章 |
| 区块标题 | `SectionHead(title, meta, topSpace, action)` | |
| 列表行 | `ProtoSongRow(...)` | 序号/封面/标题/副标题/时长 |
| 顶栏 | `PageScaffold` / `PageTopBarLayer` / `SubTopBar` | 不要再手抄 statusBarsPadding |

**已废弃但暂时仍在的件**（P6 删）：`PillButton`、`ListRow`、`CoveredCover`、`GlassInputField`、`HamburgerButton`、`Section`、`GradientCover` 视使用情况。

---

## 6. 组件 API 速查（同包 `com.melodyflow.app.glass`，无需 import）

### `GlassPageScaffold.kt`

```kotlin
internal val Frost1: Brush              // L523 卡片/浮层底
internal val Frost2: Brush              // L530 次级胶囊/输入框底

@Composable internal fun PageScaffold(  // L113
    title: String, selectedTab: Int = 0, onTabSelected: (Int) -> Unit = {},
    onBack: () -> Unit = {}, onOpenMiniPlayer: () -> Unit = {},
    onSearch: (() -> Unit)? = null, topBarExtra: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
)

@Composable internal fun BoxScope.PageTopBarLayer(  // L162
    title: String, onBack: () -> Unit,
    onSearch: (() -> Unit)? = null, extra: (@Composable ColumnScope.() -> Unit)? = null
)

@Composable internal fun PageHead(     // L542
    eyebrow: String?, title: String, badge: Int? = null, lede: String? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null
)
@Composable internal fun CountBadge(count: Int)                       // L597
@Composable internal fun SectionHead(title: String, meta: String? = null,
    topSpace: Dp = 32.dp, action: (@Composable () -> Unit)? = null)   // L620
@Composable internal fun ProtoPill(text: String, primary: Boolean = false,
    danger: Boolean = false, compact: Boolean = false, onClick: () -> Unit = {})  // L649
@Composable internal fun ProtoChip(text: String, selected: Boolean = false,
    onClick: () -> Unit = {})                                          // L684
@Composable internal fun ProtoEmpty(glyph: Glyph, title: String, text: String,
    actionLabel: String? = null, onAction: () -> Unit = {})           // L710
@Composable internal fun ProtoSkeletonList(count: Int = 5)            // L772
@Composable internal fun ProtoSongRow(index: Int, title: String, subtitle: String,
    duration: String, cover: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    playing: Boolean = false, paused: Boolean = false, onClick: () -> Unit = {})  // L814
@Composable internal fun BatchSelectBar(...)                          // L1171
@Composable internal fun SelectionTick(checked: Boolean)              // L1213
internal fun selectTitle(selecting: Boolean, selected: Int, fallback: String): String  // L1243
```

注意：
- `ProtoPill` **没有图标参数**、**没有禁用态**。需要图标时用 `Row { GlyphCanvas(...); Text(...) }` 自组，或改用文案。
- `ProtoSongRow` 的 `trailing` 在 `duration` **之前**。
- `PageScaffold` 已内建 `PageHPad` / `PageTop` / `PageBottom`，页面内容不要再重复加。

### `GlassHomeScreen.kt`

```kotlin
internal fun homeDuration(ms: Long): String       // L307，未知 → "--:--"
internal fun SubTopBar(title: String, onBack: () -> Unit,
    onSearch: (() -> Unit)? = null)               // L889
internal fun NetCover(url: String?, colors: List<Color>,
    modifier: Modifier = Modifier,
    cornerShape: Shape = RoundedCornerShape(GlassTokens.Radius.Small),
    showPlaceholder: Boolean = true)              // L1097（⚠️ 必须显式给尺寸）
internal fun SongRow(...)                         // L1280 共享榜单行
internal enum class Glyph { ... CLOSE, LIST, CHECK, PLUS, SEARCH, BACK, PLAY, MIC, CLOCK, CLOUD }
internal fun GlyphCanvas(glyph: Glyph, tint: Color, modifier: Modifier, strokeWidth: Float) // L1540
internal fun playSongsAndOpenPlayer(context: Context, songs: List<Song>,
    index: Int, radioSource: String? = null)      // L1863
internal fun RowFavButton(fav: Boolean, onClick: () -> Unit)
```

### `GlassChrome.kt`

```kotlin
internal object ChromeMetrics { RailWidth, TopBarHeight = 52.dp, DockHeight = 58.dp,
    TabBarHeight = 58.dp, DockBottom = 16.dp, RailRadius = 32.dp, ColMax }   // L77
internal fun MfGlassRail(selectedTab, onTabSelected, onOpenSub, modifier, embedded = false) // L103
internal fun MfTopBar(title, modifier, showMenu = false, showMic = false, onMenu = {}, onMic = {}) // L270
internal enum class Transport { PREV, PLAY, PAUSE, NEXT }                    // L324
internal fun MfDock(...)                                                      // L327
internal fun TransportGlyph(kind: Transport, tint: Color, modifier: Modifier = Modifier) // L453
internal fun MfTabBar(...)                                                    // L509
internal fun MfDrawer(...)                                                    // L539
```

### 其他

- `GlassTheme.kt`：`FreezeShimmerWhileScrolling(scroll)`、`rememberPageLazyListState()`、`rememberPageScrollState()`
- `GlassSurface.kt`：`Modifier.pressClick(enabled = true, onClick)`、`GlassCard`
- `GlassTokens.Layout`：`PageTop = 104.dp`、`PageBottom = 160.dp`、`TopBarInset = 8.dp`、`PageHPad = 16.dp`、`RowHPad = 14.dp`、`ColMax = 760.dp`、`LandscapeContentMaxW`、`DrawerWidthRatio`、`Rail`
- `GlassTokens` 颜色：`Ink #0B0B0C` / `InkSub #2E2E31` / `Ink3 #616166` / `Ink4 #8E8E93` / `Solid #0A0A0B` / `SolidInk White` / `Line 8%` / `LineMid 14%` / `LineStrong 26%`
- `GlassTokens.Type`：`SerifDisplay 32`、`SerifH1 26`、`SerifTitle 17`、`SerifPlayer 24`
- `GlassTokens.Radius`：`Card`、`Field = 14.dp`、`Small = 10.dp`
- `GlassLibraryViewModel`：`favorites` / `history` / `favoriteIds` / `var loading` / `refresh()` / `toggleFavorite(song)` / `clearHistory()`
- `RememberMusicService.kt`：`rememberMusicService(): MusicService?`

---

## 7. 视觉与文案规范（照原型）

- **页面标题**：`PageHead` 的 `title` 用 `SerifH1`（26sp serif），eyebrow 12sp `Ink4`，lede 13sp `Ink4`。
- **顶栏标题**：17sp serif，居中。
- **列表行**：min-height 58dp，序号 18dp 槽 12sp `Ink4`，封面 38dp，标题 14sp/W600/`InkSub`，副标题 12sp `Ink3`，时长 12sp `Ink4`。
- **按钮**：主操作只有**一个** `ProtoPill(primary = true)`；其余为次级胶囊或 `ProtoChip`。
- **空态文案**（沿用已落地风格，不要写英文 kicker、不要 emoji）：
  - 无歌曲：「暂无歌曲」/「换个榜单或歌单再试一次。」
  - 歌单空：「这个歌单还没有歌」/「用「导入歌单」搬入，或在搜索结果里多选后加入。」
  - 搜索无匹配：「没有匹配的歌曲」/「换个歌名或歌手再试一次。」
- **危险操作**：`ProtoPill(danger = true)`，并保留两步确认（清空历史已实现：2.6s 窗口 + 文案「确认清空」）。
- **禁止**：品牌紫、粉金渐变、emoji、英文小标题、直角卡片。

---

## 8. 构建与坑（照做能省大量时间）

### 构建命令

```powershell
.\gradlew.bat assembleDebug --console=plain -q
```

### `dexBuilderDebug` AccessDenied（高频，已复发 3+ 次）

```powershell
Remove-Item -Recurse -Force app\build\intermediates\dex\debug\project_dex_archive
```

然后重跑，**不要 clean**。

### 工具限制

- PowerShell **不支持 heredoc**；多行 commit 用多个 `-m`。
- PowerShell 无 `tail` / `grep` / `cat`：用 `Select-Object -Last N`、Grep 工具、Read 工具。
- 查行号用 Grep 工具的 `-n`，不要用 shell。

### Kotlin / Compose 坑

- `LaunchedEffect` 里 `launch {}` 必须显式 `import kotlinx.coroutines.launch`。
- reduceMotion 时动画 spec 传 `null`（`animateItem` 等同理）。
- 删除 import 前先 grep 确认零引用；改完后补 `border` / `clip` / `sp` / `TextAlign` 等。
- `NetCover` 必须显式尺寸（`Modifier.size(38.dp)`），否则不显示。
- `PageTopBarLayer` 的修饰符顺序有讲究：先 `widthIn` 再（竖屏）`fillMaxWidth`，反过来限宽失效。
- 不要给 `ProtoPill` 传不存在的参数（无 icon / enabled）。

### 残留检查 grep（每批必做）

```
PillButton\(|MfEmptyState\(|MfLoading\(|MfAnimatedNumber\(|GlassCard\(
PageScaffold\(
```

基线（2026-10-27，改造前）：

| 文件 | 旧件数 |
|---|---|
| `GlassMoreScreens.kt` | 116 |
| `GlassPageScaffold.kt` | 9（含 `PillButton` 定义，P6 删） |
| `GlassPerformanceScreen.kt` | 7 |
| `GlassRadioDetailScreen.kt` | 4 |
| `GlassPlaylistsScreen.kt` | 4 |
| `GlassSongListScreen.kt` | 1（整屏背板，**保留**） |
| `GlassHomeScreen.kt` | 1（L1019，待判定） |
| `GlassActivityRoot.kt` | 1（注释） |
| `GlassSurface.kt` | 1（`GlassCard` 定义） |
| **合计** | **144** |

`PageScaffold(` 基线：`GlassMoreScreens.kt` 15、其余 5 个文件各 1（含定义）。

---

## 9. 每批次必须输出的五要素

1. **删除文件**列表
2. **新增文件**列表
3. **修改文件**列表
4. **架构树**（只画本批涉及目录/文件）
5. **残留检查结果**（grep 命中数变化 + 结论）

---

## 10. 新任务第一个动作（建议顺序）

1. 读本文件 + `AGENTS.md`「Glass Music 2.0 架构重构 · 强制约束」段。
2. 跑基线 grep（§8），确认数字与本文一致（若已有变化，以实际为准）。
3. 先做**小文件**热身：`GlassRadioDetailScreen.kt`（4 处）→ `GlassPlaylistsScreen.kt`（4 处）→ `GlassPerformanceScreen.kt`（7 处）。
4. 再攻 `GlassMoreScreens.kt`：按「对话框 → 设置页 → 云盘 → 其余页」分组，**每 2–3 页编译一次**。
5. 播放页单独开批，先只读 `activity_player.xml`（竖屏 + 横屏）再动手。
6. P6 统一收尾：删 `PillButton`、清资源、全局 grep 归零、`assembleDebug`。

---

## 11. 交接时的未决问题

1. `GlassHomeScreen.kt` L1019 的 `GlassCard` 是哪个浮层？需读取上下文判定「替换为 Frost2 卡」还是「保留为真玻璃」。
2. `GradientCover`（L1446）与 `COVER_PALETTE` 属封面数据色，**允许保留**；但若某页仅用它当装饰背景，应改为 `Frost2`。
3. `GlassCard` 是否在 P6 彻底删除：取决于是否还有「整屏背板」场景（`GlassSongListScreen` L169 目前依赖它，倾向保留定义但限制用法）。
4. 播放页是否 Compose 化：默认**不**（风险高、收益低），只做 XML 视觉改造；若要 Compose 化需单独立项。
