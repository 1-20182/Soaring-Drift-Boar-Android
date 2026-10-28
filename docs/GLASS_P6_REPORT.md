# Glass Music 2.0 · P5 收尾 + P6 报告

> 生成时间：2026-10-27（本轮会话）
> 承接：`docs/GLASS_P5_HANDOVER.md`
> 规范真源：`AGENTS.md`「Glass Music 2.0 架构重构 · 强制约束」+ `docs/GlassMusic2_Rebuild_Spec.md`
> 设计唯一真源：`prototype-minimal-glass/`（未改动）

---

## 0. 结论

- **P5 全部完成**：交接文档 §4 列出的 15 个二级页 + 20 余个对话框/浮层、`GlassRadioDetailScreen`、`GlassPlaylistsScreen`、`GlassPerformanceScreen`、播放页视觉改造，全部落地。
- **P6 全部完成**：旧件定义删除、主题配色中性化、全局残留 grep 归零、`assembleDebug` 通过。
- 旧件 grep（`PillButton` / `MfEmptyState` / `MfLoading` / `MfAnimatedNumber` / `ListRow` / `CoveredCover` / `GlassInputField` / `ControlledSwitchRow` / `PrefSwitchRow` / `SwitchRow` / `Chip` / `ChipRow` / `GlyphIcon` / `Section`）**命中 0**。
- `GlassCard(` 仍余 3 处：定义本体（`GlassSurface.kt`）+ `GlassSongListScreen` 的**整屏背板**（按交接文档 §5 例外保留）+ `GlassActivityRoot.kt` 注释。这是刻意保留项，不是残留。

---

## 1. 删除文件

| 文件 | 原因 |
|---|---|
| `app/src/main/java/com/melodyflow/app/glass/GlassLibraryScreen.kt` | 上一批（P4）已删，本轮确认无引用 |
| `app/src/main/java/com/melodyflow/app/util/GlassUi.kt` | 全仓 0 引用的旧玻璃绘制助手（含粉彩渐变 + 音源彩虹品牌色） |
| `app/src/main/java/com/melodyflow/app/anim/MfEmptyState.kt` | 旧空态件，已被 `ProtoEmpty` 取代（先迁出 `LocalMfFeedback` 体系再删） |
| `app/src/main/java/com/melodyflow/app/anim/MfLoading.kt` | 旧加载件，已被 `ProtoSkeletonList` 取代 |
| `app/src/main/java/com/melodyflow/app/anim/MfAnimatedNumber.kt` | 旧数字滚动件，已被直接 `Text` 取代 |

> ⚠️ 事故与还原记录：`MfAnimatedNumber.kt` 里**同时**定义了全局反馈体系
> （`MfFeedback` / `MfFeedbackController` / `MfFeedbackKind` / `LocalMfFeedback` / `MfFeedbackHost`）。
> 直接删文件导致 20+ 处 `Unresolved reference`。已按编译产物 `javap` 出的公开签名
> **重写为 `anim/MfFeedback.kt`**（API 与行为对齐：`success/failure` + 2.4s 自动收起 +
> 墨底反白胶囊 + 减少动效直接跳终态）。该文件是新增，不是重新引入旧件。

---

## 2. 新增文件

| 文件 | 作用 |
|---|---|
| `glass/GlassCloudScreens.kt` | 从 `GlassMoreScreens.kt` 拆出：网盘 / 备份 / WebDAV |
| `glass/GlassSettingsScreens.kt` | 拆出：存储 / 音源管理 / 音源连通性 / 外观 / 设置 |
| `glass/GlassDialogs.kt` | 拆出：14 个对话框（定时关闭 / 纪念日 / 扫描目录 / 歌词偏移 / 下载线路 / 宣传频次 / 全局字体 / 歌词字体 / 音源数量 / 图标选择 / 更新日志 / 隐私政策 / 用户协议 / 信息骨架） |
| `glass/GlassAboutScreens.kt` | 拆出：关于 / 反馈加群 / 多端同步 / 鸣谢 / 歌曲详情 + 共享 `Divider` |
| `anim/MfFeedback.kt` | 全局轻量反馈（见上） |
| `res/drawable/bg_player_card.xml` | 播放页浮卡卡体（白面 + 26dp 圆角 + 1dp 墨边） |
| `res/drawable/bg_player_grip.xml` | 播放页浮卡 grip |

> `GlassMoreScreens.kt` 由 **3816 行 / 40 个 composable**（God file）按职责拆成 5 个模块，
> 每块 300~900 行，纯 Contiguous 拆分、无逻辑改动。

---

## 3. 修改文件

### 3.1 设计系统（`glass/GlassPageScaffold.kt`）

新增 7 个公共件（把 P5 各页已落地的写法收成唯一实现，避免每页重抄）：

```kotlin
ProtoCard(modifier, radius, contentPadding, content)      // 原型 --frost-2 内容卡
ProtoSheet(modifier, radius, contentPadding, scroll, …)   // 原型 --frost-1 弹层卡
ProtoSheetTitle(title, subtitle)                          // 弹层标题（serif 17sp）
ProtoTextField(value, onValueChange, placeholder, …)      // 原型 .field 输入框
ProtoListRow(title, subtitle, leading, trailing, isLast, onClick)  // 原型 .row 列表行
ProtoSwitchRow(title, subtitle, checked, isLast, onCheckedChange)  // 受控开关行
ProtoPrefSwitchRow(title, subtitle, prefsName, prefsKey, …)        // 持久化开关行
```

删除 11 个旧件定义：`PillButton` / `ListRow` / `SwitchRow` / `ControlledSwitchRow` /
`PrefSwitchRow` / `Chip` / `ChipRow` / `CoveredCover` / `GlassInputField`
（另在 `GlassHomeScreen.kt` 删 `GlyphIcon` / `Section`）。

### 3.2 页面（全部旧件 → 新件）

| 文件 | 旧件 | 处理 |
|---|---|---|
| `GlassRadioDetailScreen.kt` | 4 | 全页重写：唱片直排壁纸 + `ProtoCard`/`SectionHead`/`ProtoPill`；删品牌渐变"开始收听"与幽灵胶囊 |
| `GlassPlaylistsScreen.kt` | 4 | 全页重写：搜索框 Frost2 输入面 + `SectionHead` + `ProtoCard` + 私有 `FolderRow` |
| `GlassPerformanceScreen.kt` | 7 | 3×`ProtoCard` + 4×`ProtoPill`；FPS 状态色改墨阶深浅 |
| `GlassMoreScreens.kt` | 116 | 导入 / 本地 / 已缓存 / 下载 四页重写 |
| `GlassCloudScreens.kt` | — | 网盘页 + 备份查看/恢复/删除 + `WebDavCard`（4 个输入框 → `ProtoTextField`，1 列表行 → `ProtoListRow`） |
| `GlassSettingsScreens.kt` | 37 | 存储 / 音源 / 连通 / 外观 / 设置 五页重写：25×`ListRow` → `ProtoListRow`，12×`Section` → `SectionHead`，假开关 → `ProtoSwitchRow` / `ProtoPrefSwitchRow` |
| `GlassDialogs.kt` | 3 | 14 个对话框统一 `ProtoSheet` + `ProtoSheetTitle`；删私有 `FontChip`/`OptionChip`；删 `⛔`/`⚠️` emoji |
| `GlassAboutScreens.kt` | 14 | 5 页重写：删品牌 hero 与彩色图标座，区块化 `SectionHead` + `ProtoListRow` |
| `GlassHomeScreen.kt` | 1+2 | 彩蛋浮层 `GlassCard` → `ProtoSheet`；删 `GlyphIcon` / `Section` 定义 |
| `ui/MusicInsightActivity.kt` | 5 | `GlassCard` → `ProtoCard`（唯一一处 glass 包外的旧件调用） |

### 3.3 播放页（`PlayerActivity` + XML）

按交接文档 §4.3「不重写播放链路、只做 XML 视觉改造」执行：

- `res/layout/activity_player.xml`：根背景 `player_bg_white` → 新增 `player_bg_canvas`(#F2F2F5)；
  新增**浮卡卡体** `playerCard`（内缩 10/8dp、26dp 圆角、1dp 墨边）+ `playerGrip`（36×4dp 抓取条）
  + `tvEyebrow`（11sp/0.14em「正在播放」，顶栏三列中列）；`tvTitle` 改 **serif 24sp**。
  **未给卡体 `android:elevation`** —— 同级 View 按 Z 排序绘制，elevation 会整片盖住后续内容。
- `res/values/colors.xml`：`player_accent` #7A63C4 → #0A0A0B，`player_ink*` 全部对齐
  `GlassTokens.Ink/Ink3/Ink4`，新增 `player_bg_canvas`。
- `drawable/bg_lyric_placeholder.xml`：88% 黑胶囊 + 深墨字（读不出）→ frost 白面 + 墨边。
- `ui/view/MeteorProgressBar.kt`、`ui/view/LyricCardView.kt`、`ui/view/VinylLoadingView.kt`、
  `util/CoverPaletteExtractor.kt`、`ui/PlayerActivity.kt`：写死的品牌紫常量改墨阶。
- 播放链路（Glide 链 / `CoverQueueOverlay` / 下拉 `translationY` 手势 / 视频背景）**一行未动**。

### 3.4 主题与资源（P6）

- `values/colors.xml`：MD3 品牌紫整套（`md_theme_primary/primaryContainer/secondary/tertiary/
  error/background/surface/outline/…` + 旧别名 `primary/accent/background/surface/text_*`）→ 中性墨阶。
- `values/tokens_aurora.xml`、`values-v31/themes.xml`、`drawable/{bg_bottom_sheet_glass,
  lga_pill_cta,mf_bottom_fade,mf_glass_card,mf_glass_ctrl,mf_glass_hero}.xml`、`layout-land/activity_player.xml`：
  全部 `#7A63C4 / #9B8CFF / #B9A9FF / #E8E2F7 / #F3EDF7` 字面量 → 中性墨阶。
- 结果：`res/` 内品牌紫残留 **0 命中**（`ic_launcher_background` 为应用图标身份色，按例外保留）。

---

## 4. 架构树（本批涉及）

```
app/src/main/java/com/melodyflow/app/
├── anim/
│   ├── MfAnimatedDialog.kt        对话框动画外壳（未改）
│   ├── MfFeedback.kt              ★新增 全局反馈（Controller / Host / Local）
│   ├── MfSheetDialog.kt
│   ├── MfMotion.kt / MfSpring.kt / MfEffects.kt / MfPageTransitions.kt / LgaCoverMorph.kt
│   └── （删）MfEmptyState.kt · MfLoading.kt · MfAnimatedNumber.kt
├── glass/
│   ├── GlassPageScaffold.kt       ★设计系统：Proto* 七件 + 页面骨架 + 共享 row
│   ├── GlassHomeScreen.kt         一级页 + SubTopBar + SongRow + Glyph + NetCover
│   ├── GlassChrome.kt / GlassTokens.kt / GlassTheme.kt / GlassSurface.kt
│   ├── GlassSearchScreen.kt / GlassFavoritesScreen.kt
│   ├── GlassPlaylistDetailScreen.kt / GlassSongListScreen.kt / GlassPlaylistsScreen.kt
│   ├── GlassRadioDetailScreen.kt / GlassPerformanceScreen.kt
│   ├── GlassMoreScreens.kt        ★本地媒体四页（拆后 934 行）
│   ├── GlassCloudScreens.kt       ★新增 网盘 / 备份 / WebDAV
│   ├── GlassSettingsScreens.kt    ★新增 存储 / 音源 / 连通 / 外观 / 设置
│   ├── GlassDialogs.kt            ★新增 14 个对话框
│   └── GlassAboutScreens.kt       ★新增 关于 / 反馈 / 多端同步 / 鸣谢 / 歌曲详情
├── ui/
│   ├── PlayerActivity.kt          播放页（仅常量中性化，链路未动）
│   ├── MusicInsightActivity.kt    GlassCard → ProtoCard
│   └── view/{MeteorProgressBar,LyricCardView,VinylLoadingView}.kt  品牌紫 → 墨阶
└── res/
    ├── layout/activity_player.xml           浮卡 + grip + eyebrow + serif 标题
    ├── drawable/{bg_player_card,bg_player_grip}.xml   ★新增
    ├── drawable/bg_lyric_placeholder.xml     可读性修复
    └── values/{colors,tokens_aurora,themes}.xml      中性化
```

---

## 5. 残留检查结果

| 检查项 | 基线（交接文档 §8） | 现状 |
|---|---|---|
| `PillButton(` | 64 | **0** |
| `GlassCard(` | 48 | **3**（定义本体 + 整屏背板 + 注释，刻意保留） |
| `MfEmptyState(` | 4 | **0** |
| `MfLoading(` | 1 | **0** |
| `MfAnimatedNumber(` | 0 使用 | **0**（文件已删） |
| `ListRow(` | 40 | **0** |
| `CoveredCover(` | 2 | **0** |
| `GlassInputField(` | 8 | **0** |
| `ControlledSwitchRow(` / `PrefSwitchRow(` / `SwitchRow(` | 4 | **0**（`LyricOverlaySwitchRow` 为本项目自定义组合件，非旧件） |
| `Section(` | 27 | **0** |
| `GlyphIcon(` | — | **0** |
| `TestTheme` / `OldScreen` / `HomeScreenV1` / `PlayerScreenOld` / `Legacy` / `Unused` | — | **0** |
| `res/` 品牌紫字面量 | 多处 | **0** |
| `animateDpAsState` / `animateFloatAsState` | — | 2 / 20，**全部在动效系统与组件内**（`GlassSwitch`/`TabItem`/`MfFeedback` 等），页面层无裸动画 |
| `PageScaffold(` 调用点 | 21 | 21（新页面全部走骨架） |
| `assembleDebug` | exit 0 | **exit 0** |

---

## 6. 遗留 / 需人工确认

1. **未做真机验证**：本会话 `adb devices` 为空、且本机无 emulator 二进制，所有结论基于编译 + 静态核验。
   需在设备 A（`120332d0`）上跑一遍：首页/搜索/收藏/历史 → 各二级页 → 播放页（切歌、下拉关闭、歌词、队列）。
2. **播放页未 Compose 化**：按交接文档建议只做 XML 视觉改造，浮卡/主题色/字体已对齐，但 sheet 左右分栏版式
   仍是原来的竖排（封面 → 歌词 → 进度 → 控制台），与原型 `index.html` L343-425 的左右分栏不同。
   若要完全对齐需单独立项（涉及手势与 Glide 链）。
3. **`IconPickerDialog` 无显式关闭按钮**（原本也没有，靠点遮罩/返回键关）。
4. **字体 chip 失去「以自身字体渲染」预览**、歌词颜色 chip 失去色点（`ProtoChip` 无 `fontFamily`/装饰参数）；
   需要时给 `ProtoChip` 扩展参数（属于设计系统，建议下一批做）。
5. **如实降级**：`收藏反向同步` / `全景声音效` / `歌词增强` / `强制最高背景质量` 四个原本"点了什么都不发生"的假开关，
   改成静态说明行（写着「暂未接入」）。若后续接入，再换回 `ProtoSwitchRow`。
