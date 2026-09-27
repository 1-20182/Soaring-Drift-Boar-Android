# MelodyFlow · 8 项体验改进 增量 PRD

> **文档版本** v1.0 ｜ **作者** 许清楚（产品经理）｜ **阶段** 增量需求定义（SOP 阶段 1）
> **上游依据** `docs/lga-redesign/01-PRD.md`（6 屏/82 动效 LGA 重构）+ `02-ARCH.md` v1.1（架构决策）；本增量在既有重构之上追加，**不重述已实现内容**
> **下游交付** 软件架构师（阶段 2 增量架构与任务分解）
> **方法** Grep 精准定位 + 分段 Read 确认现状，未通读大文件

---

## 0. 项目信息

| 项 | 值 |
|---|---|
| Language | 中文（简体） |
| 技术栈 | Android View 体系 + Kotlin（沿用既有约束，禁止 Compose） |
| 包根 | `com.melodyflow.app` |
| 文档定位 | **增量 PRD** —— 仅描述 8 项用户改进 vs 现有实现 的差量 |
| 既有铁律沿用 | C1（16 处 emoji 撒娇文案一字不动）· C6（目录扁平，新增只落 `ui/view/lga/`、`ui/anim/`、`res/anim/`）· 转场 640ms 进/出对称 · 播放页始终视频背景 · 仅做浅色不回退深色 |

### 原始需求复述

用户针对 MelodyFlow 提出 8 项改进（原文要点）：
1. 主页反馈群/反馈渠道入口太不明显，与背景融为一体 → 增强视觉突出性
2. 电台双卡尺寸不一致；歌曲封面被截断无法完整显示；已有"网易云平台电台""QQ音乐电台"字样处不要再出现"音乐平台A/B"字样
3. 资料库点歌进播放页的动画好，全局统一推广（打开/退出播放器同规格、相似位置动画）
4. 资料库按 UI 原稿改为从上到下长条状条目：①已收藏歌曲 ②网易云收藏歌曲 ③QQ音乐收藏歌曲 ④⑤⑥ 分门别类（网易云歌曲与歌单单独存放、QQ 歌曲与歌单单独存放）
5. 个人用户信息放"我的"页实现；设置页不显示"Pro用户"字样
6. 增加个性化设置选项，将原有设置相关内容统一分门别类提取到"我的"页
7. 播放器频谱静止 → 随音乐实时律动，实时解析音乐频率特征
8. 播放器"更多"初次点击弹玻璃化悬浮界面、向上拉取调出所有功能；界面内不再放"更多选项"进第二界面

---

## 1. 产品目标

**一句话目标：** 在保持 Liquid Glass Aurora 视觉体系与既有动效成果的前提下，用一轮低风险增量修复 8 个「入口可见性 / 信息组织 / 真实律动 / 交互层级」体验问题，让用户找得到反馈、看得清收藏、摸得透播放器。

| # | 目标 | 可验收标准 |
|---|---|---|
| G1 | **关键入口可发现** | 反馈入口、个人用户信息、"我的"页个性化设置在首屏视觉层级中可被 3 秒内定位（反馈入口触控区 ≥44dp + 品牌色底；对比度 ≥3:1） |
| G2 | **信息组织自洽** | 资料库 6 条长条条目顺序与平台归属正确（网易云/QQ 分类零串台）；全 App 无"音乐平台A/B"用户可见字样 |
| G3 | **动画全局一致** | 打开/退出播放器在所有入口（首页/搜索/歌单/资料库/MiniPlayer）同一规格：640ms reveal 进 + 640ms 退出 + 400ms 共享元素；圆心规则统一 |
| G4 | **频谱真实律动** | 播放中频谱随音频 FFT 实时变化，帧率 ≥15fps、与节拍肉眼可辨同步；暂停 400ms 衰减停止；Visualizer 失败回落时间模拟不白屏 |
| G5 | **零回归** | C1 文案 0 删除；C6 目录零冲突；既有 6 屏动效不回退；12 个既有入口功能可用 |

---

## 2. 8 项改进逐条拆解（主体）

### 改进① 反馈渠道入口视觉强化（P0）

**现状（Grep 定位）**
- 顶栏反馈按钮 `btnTopFeedback`：`fragment_home_v3.xml:802`，样式 `Lga.IconGlass`（36dp 玻璃圆图标）+ `tint=lga_text_secondary`，与 `btnTopSettings` 并列 → 次级色小图标，与背景融为一体
- 页脚反馈跑马灯 `tvMarqueeFeedback`：`fragment_home_v3.xml:759-770`，样式 `LgaText.FooterLink`（`styles_aurora.xml:93` = caption 字号 + `lga_text_tertiary_aa` 弱对比 + 居中），文案"反馈建议 · 点这里加入 QQ 群" → 弱视觉小字，位于页面最底部
- 点击均弹 `HomeFragmentV3.showFeedbackDialog()`（行 615，含 QQ 群 1070171969 与二维码，功能完整）

**目标**：用户一眼能找到反馈群/反馈渠道，不再与背景融合。

**方案建议**
- 顶栏 `btnTopFeedback`：改品牌色高亮底（`lga_brand_primary` 渐变/描边 + `lga_text_on_brand` tint），触控区扩至 ≥44dp（对齐 Design Token `--touch-min 44px`）；保留 `Lga.IconGlass` 圆角玻璃形态但提高对比
- 页脚 `tvMarqueeFeedback`：由纯文字 FooterLink 升级为玻璃胶囊卡（`Lga.GlassCard` 或 `lga_pill_cta` 风格 + 反馈图标 + 群号文案），保留 marquee 滚动但加大字号/提升对比度
- 双入口保留其一强化即可，但**不得删改 `showFeedbackDialog()` 内的 QQ 群号与二维码**（功能内容）

**验收标准**
- 顶栏反馈按钮触控区 ≥44dp，品牌色底在浅色背景下可见对比度 ≥3:1
- 页脚反馈入口点击仍弹 `showFeedbackDialog()`，QQ 群号 1070171969 不变
- 真机 120332d0 首屏（不滚动）即可见至少一个明确"反馈"视觉入口

---

### 改进② 电台双卡尺寸一致 + 封面完整显示 + 平台文案统一（P0）

**现状（Grep 定位）**
- 尺寸不一致：网易云卡 `cardRadio`（`fragment_home_v3.xml:254`）登录态多一行 `btnRadioRefresh`"换一批"（行 314-321，`HomeFragmentV3.kt:1001` 置 VISIBLE）；QQ 卡 `cardQqRadio`（行 350）无对应行 → 两卡均 `wrap_content`，内容高度不同导致视觉不齐
- 封面截断：`HomeFragmentV3.renderStackedCovers`（行 1054-1096）封面 `coverSizePx = 72dp`，叠放 3 张（topMargin 累加至 10dp、rotation ±5°），放入容器 `radioNetease`/`radioQq`（行 301/397，**高 56dp**）→ 72dp 封面超出 56dp 容器被外层 `Lga.GlassCard` 的 `clipToOutline` 裁切，无法完整显示
- 平台 A/B 字样：`HomeFragmentV3.kt` 登录态分支行 996/1010/1016/1020 用"登录音乐平台 A/B""音乐平台 B 为你推荐"，与卡面已有"网易云电台"（xml:288）"QQ 音乐电台"（xml:384）自相矛盾；`FavoriteSyncManager.kt` 进度文案（行 43/151/189 等）也有"音乐平台 A/B"红线称呼

**目标**：双卡同尺寸；封面完整可见；全 App 平台称呼统一为"网易云 / QQ 音乐"。

**方案建议**
- 双卡结构对称：QQ 卡补"换一批"（新增 `btnQqRadioRefresh`，逻辑对齐 `btnRadioRefresh`），或两卡统一固定高度容器；**推荐两卡结构完全对称 + 统一内容高度**
- `renderStackedCovers`：封面由 72dp 缩至 ≤48dp、叠放偏移 8dp/4dp，保证 3 张封面在 56dp 容器内完整可见；或容器高度提至 64dp（二选一，以真机无裁切为准）
- 文案统一：`HomeFragmentV3.kt` 行 996/1010/1016/1020 的"音乐平台 A/B"改为"网易云 / QQ 音乐"；`FavoriteSyncManager.kt` 进度/注释中的"音乐平台 A/B"同步改为平台名（该文件为同步进度显示，用户可见）

**验收标准**
- 两卡高度差 ≤2dp（真机截图比对）
- 登录态下 3 张叠放封面完整可见、无上下裁切
- `grep -rn "音乐平台 [AB]" app/src/main/java` 用户可见路径 0 命中（注释允许保留或一并清理）

---

### 改进③ 播放器转场全局统一（P0）

**现状（Grep 定位）**
- `LgaTransitionController.launch` 已接 7 处：`HomeFragmentV3.kt:563/565`、`MainActivity.kt:951/991/1407`、`MiniPlayerHelper.kt:102`、`PlaylistActivity.kt:195`
- **未接**：`LibraryFragment.playSong`（行 664-671）仍是裸 `startActivity(Intent(PlayerActivity))`，无共享元素/圆形扩散 → 资料库点歌进播放页无统一转场（用户反馈资料库动画反而"好"，实为裸跳转无动画、要的是统一）
- 播放页进出 reveal 已接：`PlayerActivity.kt:428 playEnterReveal` / `:485 playExitReveal`

**目标**：资料库点歌进播放页与首页/歌单/MiniPlayer 一致：打开/退出同规格、相似位置动画。

**方案建议**
- `LibraryFragment.playSong` 改为 `LgaTransitionController.launch(requireActivity(), coverView, intent)`；需要 adapter item 暴露封面 View（`onItemClick` 回调增加封面 view 参数，覆盖 `rvFavorites`/`rvHistory` 及改进④新增条目）
- 圆心规则：沿用 02-ARCH 决策 #4（捕获封面 on-screen 坐标经 Intent extra 传入），四入口统一
- 退出侧已由 `playExitReveal` 覆盖，只需在 `LibraryFragment` 入口路径验证对称

**验收标准**
- 资料库点歌进播放页 = 640ms reveal 进入 + 400ms 共享元素封面 FLIP
- 播放页返回 = 640ms 反向 reveal，圆心与进入一致
- 五条入口（首页卡/搜索/歌单/MiniPlayer/资料库）转场规格逐条真机比对无差异

---

### 改进④ 资料库长条状条目重排（P0）

**现状（Grep 定位）**
- `fragment_library.xml` 现顺序（自顶向下）：`cardProfile` 账号卡（54）→ `statsRow` 三段统计（140）→ `chipGroup` 快捷 chips（252）→ `layoutNeteasePlaylists` 网易云歌单 2 列网格（358）→ `layoutQqPlaylists` QQ 歌单（404）→ `layoutFavorites` 收藏（450）→ `layoutHistory` 历史（514）→ `layoutLocalSongs` 本地（578）→ `layoutMore` 更多（654）
- 数据基础已有：`FavoriteEntity`（`db/FavoriteEntity.kt`）含 `source` 字段（"netease"/"tencent"），`FavoriteSyncManager.syncFavorites` 已按 source 过滤（行 163-164）；`LibraryRepository.kt:61` / `MusicRepository.kt:1634` 提供直接收藏列表
- 现状形态：歌单为 2 列网格，收藏/历史为列表，与用户要求的"从上到下长条状条目"不符

**目标**：资料库改为从上到下长条状条目：①已收藏歌曲 ②网易云收藏歌曲 ③QQ 音乐收藏歌曲 ④网易云收藏歌单 ⑤QQ 音乐收藏歌单（⑥ 及后续待确认），网易云/QQ 歌曲与歌单各自单独存放。

**方案建议**
- 布局重排（`fragment_library.xml` 顺序调整）：
  1. 条目① 已收藏歌曲（合并全部 source，或保留"全部收藏"语义）
  2. 条目② 网易云收藏歌曲（`source=="netease"`）
  3. 条目③ QQ 音乐收藏歌曲（`source=="tencent"`）
  4. 条目④ 网易云收藏歌单（`layoutNeteasePlaylists` 上移）
  5. 条目⑤ QQ 音乐收藏歌单（`layoutQqPlaylists` 上移）
  6. 后续条目：历史 / 本地 / 更多（顺序待确认 Q2）
- 形态：统一为长条行（每行 1 条：封面 44-56dp 圆角 + 歌名 + 歌手 + chevron，玻璃卡承载），替换歌单 2 列网格与收藏列表
- 数据：新增按 source 查询收藏的 adapter/数据通道（Room `FavoriteDao` 已有 source 索引，可加 `source` 条件查询；或复用 `getAllFavoritesDirect()` 后内存过滤）
- 每行点击进播放页走改进③的统一转场

**验收标准**
- 首屏自上而下 5 条长条条目顺序正确（①→⑤）
- 条目②内歌曲 source 全部为 netease、条目③全部为 tencent，零串台
- 歌单条目与歌曲条目平台归属各自独立、不混排
- 真机滚动流畅（复用 `StaggerItemAnimator` 入场，60fps）

---

### 改进⑤ 个人用户信息移入"我的"页 + 设置页去 PRO（P0）

**现状（Grep 定位）**
- "我的"tab：`MainActivity.kt:727` `R.id.nav_profile -> startActivity(Intent(this, SettingsActivity::class.java))` → 裸跳 SettingsActivity，非独立"我的"页
- `SettingsActivity` 顶部已有资料卡 `cardSetProfile`（`activity_settings.xml:58`）：头像 + "MelodyFlow 用户"（125）+ `tvSetProBadge`"PRO"（129/138）+ "无损音质 · 离线下载无限量 · 有效期至 2026-08"（149）；`SettingsActivity.setupLgaProfileCard`（行 305-330）含 6.4 PRO 徽标 pulseSoft 动效
- `LibraryFragment` 顶部也有 `cardProfile`（`fragment_library.xml:54`，ivAvatar/tvNickname/btnLogin/btnQqLogin），用户信息目前在资料库页

**目标**：个人用户信息（头像/昵称/登录态）在"我的"页实现；设置页不再显示"Pro用户"类字样。

**方案建议**
- "我的"页形态（推荐 A）：把 `SettingsActivity` 改造为"我的"个人中心 —— 顶部真实用户信息卡（头像/昵称/音源登录态/统计，数据源 `NeteaseAuthManager`/`QqAuthManager`），下方为分门别类的个性化设置区块（见改进⑥）
- 删除 PRO 相关：`activity_settings.xml` 移除 `tvSetProBadge` 节点与"无损音质 · 离线下载无限量 · 有效期至 2026-08"文案；`SettingsActivity.setupLgaProfileCard` 移除 PRO 徽标脉冲动效（行 324-325）
- 与资料库 `cardProfile` 的关系：用户信息以"我的"页为准；资料库顶部账号卡处理见 Q2（建议保留简化版或移除，避免双份用户信息）

**验收标准**
- "我的"tab 落地为个人中心页，头像/昵称/登录态与已登录平台一致（网易云/QQ）
- 设置/我的页 `grep "PRO\|Pro用户\|有效期至"` 用户可见路径 0 命中
- PRO 相关动效（pulseSoft）一并移除，无引用断裂（`tvSetProBadge` 相关 findViewById 同步删除）

---

### 改进⑥ 个性化设置提取到"我的"页（P0 随⑤ / 新增项 P1）

**现状（Grep 定位）**
- `activity_settings.xml` 现有设置分组：存储（缓存管理/数据备份/本地音乐 172-575）、音乐平台同步（收藏反向同步/自动同步 577-804）、显示与动效（渐变背景预设/自定义背景图片 806-907）、通用（关于/反馈/下载线路/赞赏/新手引导/宣传提示频次 910-1098）
- 现状为单一设置 Activity 内顺序堆叠，无"我的"语义分层

**目标**：个性化设置选项分门别类地提取进"我的"页，并新增个性化设置项。

**方案建议**
- 在"我的"页（改造后的 SettingsActivity）按用户价值重排分组：**用户信息卡 → 个性化（显示与动效 + 新增项）→ 音乐（平台同步/音质/本地）→ 存储（缓存/备份）→ 通用（反馈/关于/更新）**
- 新增个性化设置项候选（待确认 Q3）：播放页频谱动效开关、转场动效开关、低动效模式（对接 `LgaMotion.reducedMotion` 已有闸门）
- 分组复用既有 `Lga.GlassCard`/`LgaText` 令牌，不新建组件目录（C6）

**验收标准**
- 原设置全部条目在"我的"页按 ≥4 个分类聚合可见，无功能丢失
- 至少新增 1 项个性化设置（默认值与既有行为一致，开关即生效）
- 新增项文案不触碰 C1 撒娇文案区

---

### 改进⑦ 频谱实时律动（P0）

**现状（Grep 定位）**
- `LgaEqBarsView`（`ui/view/lga/LgaEqBarsView.kt`）：`isPlaying` 由 `musicService.isPlayingFlow` 驱动（`PlayerActivity.kt:274`），但动画为 `ValueAnimator` + `System.currentTimeMillis()` 时间模拟正弦（`start()` 行 107-124）—— **伪频谱，静止感来自无真实音频数据**
- `barCount = 40` 已设置（`PlayerActivity.kt:1574`），条数参数已就绪
- `BeatAnalyzer`（`util/BeatAnalyzer.kt`）已有 Visualizer FFT：`onFftBands(bands)` 回调；`PlayerActivity.initBeatAnalyzer`（行 2051-2068）已启动，当前只把 bands 喂给 `lyricsFocusAdapter`/`moodDataCollector`，**未喂给 eqSpectrum**

**目标**：频谱随音乐实时律动，实时解析音乐频率特征（真实 FFT 数据驱动，非模拟）。

**方案建议**
- `LgaEqBarsView` 新增 `setFftBands(levels: FloatArray)`：外部 FFT 数据 → 归一化后驱动 `scales`，替换时间模拟路径；保留 `isPlaying` 起停与暂停 400ms 衰减（decay()）；Visualizer 不可用时降级回时间模拟（健壮性，不白屏）
- `PlayerActivity.onFftBands`（行 2061-2066）追加 `eqSpectrum?.setFftBands(bands)`
- 复用既有 `BeatAnalyzer`（含 RECORD_AUDIO 权限与 output-mix 兜底），**不新建分析器类**（C6）

**验收标准**
- 播放中频谱随音乐节奏实时变化：帧率 ≥15fps，鼓点/节拍处肉眼可辨振幅跳变
- 暂停：400ms 衰减停止；继续播放：立即恢复真实数据驱动
- 蓝牙/无权限等 Visualizer 失败场景：回落时间模拟，频谱仍在动、不白屏（真机验证）

---

### 改进⑧ 播放器"更多"玻璃化单层悬浮（P0）

**现状（Grep 定位）**
- `btnMore`（`PlayerActivity.kt:1083`）→ `showLgaControlSheet()`（1635）玻璃 Sheet（`activity_player.xml:605 lgaControlSheet`）现有 4 项：播放队列 `tvSheetQueue` / 播放模式 `tvSheetMode` / 歌词全屏 `tvSheetLyrics` / **更多选项 `tvSheetMore`（666）**
- `tvSheetMore` 点击（`PlayerActivity.kt:787`）→ `hideLgaControlSheet(); showMoreDialog()`（2193）→ 二级 `BottomSheetDialog`（`dialog_player_more.xml`：睡眠定时/倍速播放/音质均衡器/分享歌曲/跨源匹配/跨源音质对比/邀请一起听/歌词卡/取消定时）→ **两级跳转，正是用户要消除的繁琐设计**

**目标**：点击"更多"一次弹出玻璃化悬浮界面，向上拉取调出所有功能；界面内不再有"更多选项"二级入口。

**方案建议**
- 把 `dialog_player_more.xml` 全部功能项并入 `lgaControlSheet`：Sheet 容器改为可滚动（`NestedScrollView` 内嵌），上方保留播放队列/播放模式/歌词全屏，下方新增睡眠定时/倍速/均衡器/分享/跨源匹配/跨源音质对比/邀请一起听/歌词卡，顶部保留上滑拉取语义
- 删除 `tvSheetMore` 节点与 `showMoreDialog()` 二级跳转调用（行 787/2193 区域）；`dialog_player_more.xml` 资源**保留不删**（沿用 C3"资源保留"惯例，避免引用断裂；其内部既有 ID 的 findViewById 若仍被引用需一并清理）
- 玻璃化样式沿用 `LgaGlassContainer` + `LgaMotion` Sheet 入场（400ms emphasized 上滑）

**验收标准**
- 点击"更多"只弹**一层**玻璃 Sheet，内含全部功能项（≥12 项），无"更多选项"字样
- Sheet 内可上下滚动（上滑拉取调出全部功能），玻璃模糊生效
- 各功能项行为与现二级菜单一致（睡眠定时/倍速/均衡器/分享/跨源/一起听/歌词卡逐一真机验证）

---

## 3. 相互依赖与冲突

| # | 依赖/冲突 | 说明 | 处理 |
|---|---|---|---|
| D1 | ③ ↔ ④ | 资料库重排后的收藏/歌单新条目点击进播放页都要走统一转场 | ③ 的覆盖范围含 ④ 新增条目；实施时 ③ 的 adapter 封面回调与 ④ 的新列表 adapter 一并设计 |
| D2 | ⑤ ↔ ⑥ | 同源改造（SettingsActivity → "我的"个人中心），改一处动两处 | ⑤⑥ 合并为同一任务实施，不做两次 SettingsActivity 大改 |
| D3 | ⑤ ↔ ④ | 用户信息卡 `cardProfile` 现位于资料库顶部，⑤ 要求用户信息移到"我的"页 | ④ 重排时决定 `cardProfile`/`statsRow` 去留（Q2）；避免双份用户信息 |
| D4 | ⑦ ↔ 02-ARCH P0-13 | `LgaEqBarsView.setBarCount(40)` 已完成；本次只加 `setFftBands` 数据通道 | 扩展既有类，不新建类（C6）；不触碰既有 4 条首页频谱行为 |
| D5 | ⑧ ↔ C3 惯例 | `dialog_player_more.xml` 资源保留不删，仅移除调用与二级入口 | 沿用"资源保留、开关化/弃用调用"策略 |
| D6 | ② ↔ C1 | 电台平台 A/B 字样非 C1 撒娇文案，可改 | 仅改平台称呼，不动 16 处 emoji 文案 |
| D7 | ① ↔ C3 | 反馈横幅历史形态（`feedback_banner_pulse.xml`）仍保留不删；本次强化的是 btnTopFeedback + 页脚入口 | 不删除既有横幅资源；默认形态切换到强视觉入口 |
| D8 | 全部 ↔ C6 | 新增代码（玻璃 Sheet 扩展/FFT 数据通道/长条条目 adapter）只落既有目录 | `ui/view/lga/`、`ui/anim/`、`res/anim/`（`lga_` 前缀） |

---

## 4. 需求池汇总

### P0 · Must have（7 项）

| ID | 需求 | 核心验收 |
|---|---|---|
| P0-1 | 反馈入口视觉强化（①） | 顶栏反馈 ≥44dp + 品牌色底；页脚入口对比度 ≥3:1；QQ 群功能不变 |
| P0-2 | 电台双卡对称 + 封面完整 + 平台文案统一（②） | 两卡高差 ≤2dp；封面无裁切；无"音乐平台A/B"可见字样 |
| P0-3 | 播放器转场全局统一（③） | 资料库点歌 640ms reveal + 400ms 共享元素；退出对称；五入口一致 |
| P0-4 | 资料库长条状条目重排（④） | ①→⑤ 顺序正确；网易云/QQ 分类零串台；长条行形态 |
| P0-5 | 个人用户信息移入"我的" + 设置页去 PRO（⑤） | 我的页展示真实用户信息；无 PRO 字样 |
| P0-6 | 频谱实时律动（⑦） | FFT 驱动 ≥15fps；暂停衰减；失败回落模拟 |
| P0-7 | 播放器"更多"单层玻璃 Sheet（⑧） | 一层 Sheet 含全部功能；无"更多选项"二级入口 |

### P1 · Should have（1 项）

| ID | 需求 | 核心验收 |
|---|---|---|
| P1-1 | 个性化设置提取到"我的"页 + 新增项（⑥） | 原设置 ≥4 分类聚合；≥1 新增个性化开关；零功能丢失 |

---

## 5. 待确认问题（5 条）

| # | 问题 | 影响 | 我的倾向 |
|---|---|---|---|
| Q1 | **"我的"页形态**：把现有 `SettingsActivity` 改造为个人中心（改动小、风险低），还是新建 `MyFragment` 入底部 viewPager 第 4 页（体验更原生但工作量大）？ | ⑤⑥ 工作量与架构 | 倾向**改造 SettingsActivity 为个人中心**（复用既有 1477 行逻辑，只换皮重排），本轮不做新 Fragment |
| Q2 | **资料库条目范围**：用户只定义前 6 条（①收藏歌曲 ②网易云歌曲 ③QQ 歌曲 ④网易云歌单 ⑤QQ 歌单 ⑥分门别类）。历史/本地/更多等现有区块是否保留？放哪里？`cardProfile` 账号卡是否因 ⑤ 从资料库移除？ | ④ 布局范围、与⑤冲突 | 倾向**保留**历史/本地/更多为 6 条之后的次级条目；`cardProfile` 简化或移除（用户信息以"我的"页为准） |
| Q3 | **⑥ 新增个性化设置项清单**：候选 = 播放页频谱动效开关 / 转场动效开关 / 低动效模式（对接既有 `LgaMotion.reducedMotion`）。是否够？有无用户预期外的项（如主题色、频谱样式）？ | ⑥ 新增项范围 | 倾向**频谱开关 + 转场开关 + 低动效模式**三项起步，默认值与现状一致 |
| Q4 | **电台双卡"换一批"归属**：现网易云卡有、QQ 卡无 → 是两卡都加（结构对称），还是统一移到"全部"入口？ | ② 卡片结构 | 倾向**两卡都加**（结构对称、行为一致），刷新逻辑复用现有 `loadRadio()` |
| Q5 | **反馈入口形态**：顶栏按钮 + 页脚跑马灯双入口是都保留强化，还是只强化其一（另一入口收敛）？与历史全宽横幅（C3 开关化）的关系？ | ① 改动范围 | 倾向**双入口都保留并强化**（顶栏品牌色图标 + 页脚玻璃胶囊卡），历史横幅维持默认关 |

---

> **文档状态**：待交付总监拍板 Q1–Q5 后，交软件架构师进入阶段 2 增量架构与任务分解。
