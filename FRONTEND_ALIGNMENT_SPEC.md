# MelodyFlow 前端对齐规范（LGA v13 重建 Brief · 权威源）

> 用途：本文件是给**前端专人**的 1:1 落地 Brief，也是本 Agent「接入」时的对照基线。
> 状态：2026-09-03 由用户下达；前端代码已于当日整体移除（`ui/ adapter/ viewmodel/ widget/` 整包删），本规范用于指导专人重写并交本 Agent 接入。
> 原始交接与回滚见 `FRONTEND_TEARDOWN_HANDOFF.md`；被删组件从归档 `D:\melodyflow-android-archive-20260903` 取回。

## 【本 Agent 核对附注 · 资源路径已实测】

| 提示词原写 | 实测结论 | 专人应使用的正确路径 |
|---|---|---|
| `prototype-v13-glass.html`（未给绝对路径，称"不在仓库内"） | 本仓库 `design-glass/prototypes/` 已无此文件；但 **`D:\UI\prototype-v13-glass.html` 存在且为锁定真源** | **`D:\UI\prototype-v13-glass.html`** ✅ |
| `D:\UI\MelodyFlowGlass` 的 `ui/screens/`、`ui/components/`、`ui/theme/Theme.kt` | 实际根目录为 `D:\UI\MelodyFlowGlass\app\src\main\java\com\melodyflow\glass\ui\`（参考实现是独立 Compose app，包名 `com.melodyflow.glass`） | **`D:\UI\MelodyFlowGlass\app\src\main\java\com\melodyflow\glass\ui\`** 下 `screens/`、`components/`、`theme/Theme.kt` ✅ |
| 原型浏览器预览 `http://127.0.0.1:8123/` | 需本地起静态服务（在 `D:\UI` 起 `http.server` 8123） | 专人自起；非本 Agent 维护 |
| 被删 UI 组件（`LgaAuroraBackgroundView`/`LgaTransitionController`/`VinylDiscView`/`PcmWaveformView`/`PlaylistWallAdapter` 等） | 已随 `ui/` 删除 | 从归档取回：**`D:\melodyflow-android-archive-20260903\app\src\main\java\com\melodyflow\app\ui\`** |
| `tokens_aurora.xml` | 现存于 `app/src/main/res/values/tokens_aurora.xml`，但仍是**旧作废值**（#6750A4 / 62% 白） | 必须按下方 §三 用 v13 值覆盖 `lga_*` 同名项 |

> 提示词"已知坑①"即"原型不在仓库内导致失败"——本次已确认锁定在 `D:\UI`，路径风险解除。

---

## 【对齐提示词原文】

你是 MelodyFlow（Kotlin/Android，包名 `com.melodyflow.app`）的前端开发工程师。当前软件在做「Liquid Glass Aurora v13（LGA v13）」整体 UI 重构，方向已定稿。**严格按下面条款把新 UI 1:1 落地到真机**，不新增任何软件未实现的功能。

### 一、任务背景与目标

- 重构后方向：**底部常驻三 Tab（主页 / 搜索 / 资料库）+ 左上角悬浮圆形玻璃汉堡键滑出左侧玻璃侧栏（个人主页）**，全局玻璃语言、强制浅色。
- 视觉语言：桃粉薰衣草青极光背景 + 真实磨砂玻璃卡（半透白、细高光边、棱镜彩边、分层柔影、全圆角），玻璃后面有流动光斑被折射——这是「玻璃感」来源。**玻璃感要"强"**：边缘折射 + 受光高光 + 棱镜彩边 + 流动极光，而非厚模糊。
- 不破坏既有播放链路与数据层，只换视觉壳。
- **先开 `prototype-v13-glass.html` + 浏览器预览 `http://127.0.0.1:8123/` 看交互效果，再读 `D:\UI\MelodyFlowGlass` 的 `ui/screens/`、`ui/components/`、`ui/theme/Theme.kt` 逐条对齐。** 参考实现是 Jetpack Compose，本工程是 View/XML，不能直接复制代码，只参考其"观感与令牌"。
  - ⚠️ 本 Agent 核对：参考实现真实路径为 `D:\UI\MelodyFlowGlass\app\src\main\java\com\melodyflow\glass\ui\`（原提示词漏了 `app/src/main/java/com/melodyflow/glass/` 前缀）；原型真源为 `D:\UI\prototype-v13-glass.html`。

### 二、强制红线（不可破坏）

1. **C1**：`HomeFragmentV3` 的 16 条问候文案池（及 Hero 逻辑）是产品标识，**绝对不可删改**；落地建议：把 emoji 字形替换为「自绘 SVG 小图示 + 文字」（保留原语气与数量），去 AI 味 emoji。
2. **强制浅色**：`MODE_NIGHT_NO` 不变（用户未批准暗色变体）。
3. **动画是重点**：圆形扩散（Circular Reveal）是播放器进出的签名级转场，640ms + A1 涟漪，必须保留且**只用于播放器 / 二级页进出**（频繁切换用轻动效，不喧宾夺主）。
4. **全圆角**：任何可见元素不得直角（卡 28、浮条 20、播放器封面 34、图标钮 50%、胶囊 999、行 16~24）。
5. **目录约束**：新代码落在 `ui/view/lga/`、`ui/anim/`、`res/anim/`（`lga_` 前缀动画），**禁止新增 `ui/home/` 子包**。
6. **数据层不动**：`MusicRepository` / DB / 播放队列不动，只换视觉壳。
7. **版本号权威**：以 `AGENTS.md` 为唯一权威，安装/降级前必须 `adb shell dumpsys package com.melodyflow.app` 比对 `versionCode` 防 `INSTALL_FAILED_VERSION_DOWNGRADE`。

### 三、设计令牌（必须用 v13 值直接覆盖 `tokens_aurora.xml` 的 `lga_*` 同名项）

- 品牌主色 `#6C4AB6`；品牌亮 `#9B6BD6`。
- 玻璃填充：`rgba(255,255,255,.18→.06)`（强 `.32→.16`）；玻璃边白 `rgba(255,255,255,.72)`；玻璃染色 `rgba(155,107,214,.30)`。
- 极光底（4 色线性）：`#ffe2b0 → #ffc2dc → #d4b3ff → #b6ecff`；极光光斑 4 团 `blur(64px)`：桃 `#ffcf8f`/紫 `#c08bff`/粉 `#ff8fc9`/青 `#7fe0ff`。
- 文本：`#241A3E` / `#6A5F86` / `#9B92B0`。
- **新增**：棱镜彩边 左 `rgba(255,86,128,.28)` 右 `rgba(86,162,255,.30)` + 1px 紫 tint；顶部受光 sheen `rgba(255,255,255,.62→0)`。
- 玻璃"强"的判据（参考预览已生效）：`backdrop-filter: blur(13px) saturate(190%)` + 白边 .72 + 棱镜 .28/.30 + sheen .72；真机须达到同等可见度（折射需 API 足够，低版本回退纯模糊但保留彩边/高光）。
- ⚠️ 旧 `tokens_aurora.xml` 的 `#6750A4`/62% 白玻璃/薰衣草蓝极光 **一律作废**，不要沿用，否则会复现上一轮"观感不达标"。

### 四、导航架构

- 外壳 `DrawerLayout`（或等效）：内容层 + 左侧玻璃侧栏 + scrim 遮罩。
- 底部常驻三 Tab：主页 / 搜索 / 资料库（玻璃浮条，圆形图标钮，选中态高亮 + 滑动亮玻璃指示 + 图标微弹 + idle pulse）。
- 取消全宽顶栏：左上角 `position` 固定圆形玻璃汉堡键（46dp，磨砂 + 高光边 + 柔影），点它滑出侧栏；二级页同位置切返回箭头圆钮。
- 侧栏 = 个人主页：未登录卡 / 头像 + 菜单（我的歌单/我喜欢/最近播放/外观/设置/反馈加群/关于）。
- MiniPlayer：玻璃胶囊浮条（高 ~56，封面 42），播放时出现。

### 五、各页面逐一对齐（以真源 + 参考实现为准）

1. **首页 `HomeFragmentV3`**：Hero（SVG 晨光+文字，C1）→ 个性电台（音乐电台=网易云私人FM / 开放音源电台=QQ，**点直接播放**，3 封面扇形）→ 今日推荐（**轮播** 3.6s 自动，非扇形）→ 快捷 6 宫格 → 此刻心情 → 排行榜 → 歌单墙 → 最近播放。保留所有真实数据绑定。
2. **搜索 `SearchFragment`**：玻璃搜索框 + 搜索历史 + 热搜榜 + 猜你想听 + 热门歌单（**无分类宫格**）。
3. **资料库 `LibraryFragment`**：未登录卡 + 单列「我的音乐」**10 行**（收藏→歌单→历史→导入→已缓存→本地音乐→下载管理→网盘→存储→音源，副标题接真实计数；**去「艺术家」**）。
4. **二级页（真实映射）**：收藏=歌曲列表；歌单=单列分三节(导入→网易云→QQ，节内按播放频率降序，用户导入置顶)；历史=带时间戳；导入=玻璃拖拽区+格式 chips；本地=扫描卡；已缓存/下载/网盘/存储/音源各有专页。榜单&专辑→`SongListActivity`；网盘→`CloudDriveActivity`；鸣谢→`CreditsActivity`；歌曲详情→`SongDetailActivity`。批量操作按钮一律横向胶囊（`border-radius:999px`）。
5. **播放器 `PlayerActivity`**：视频背景 + 白淡遮罩 + 黑胶 `VinylDiscView` + 频谱 `PcmWaveformView`(实时律动) + 控制条；进/出 640ms 圆形扩散 + A1 涟漪。
6. **设置 `SettingsActivity`**：严格对齐旧 `activity_settings.xml` 全部真实项（个人信息/登录头卡→支持开发者→定时关闭/个人纪念日/字体→缓存管理/自动备份/扫描目录管理/收藏反向同步→渐变背景预设8/自定义背景→杜比全景声/歌词增强/歌词时间轴微调→下载线路选择(测速)/强制最高背景质量/悬浮歌词/脱机模式/自定义图标/宣传提示频次→关于6项）。去除虚构分组 + **去除 Pro 字样**。
7. **外观页**：8 套渐变预设 + 自定义背景窗口（实时预览+相册+URL+模糊度滑块+应用/取消）。
8. **关于页**：仅 6 项。
9. **反馈加群页**：QQ 群 `1070171969`(可复制)+加群链接+扫码+Bug反馈+意见反馈（**反馈入口视觉增强**）。

### 六、组件化组织（新增，均落 `ui/view/lga/`，动画 `lga_`）

`LgaGlassTabBar` / `LgaTopHamburger` / `LgaProfilePanel` / `LgaGreetHero` / `LgaRadioCard`(扇形封面) / `LgaFanCarousel`(今日推荐轮播) / `LgaQuickGrid` / `LgaLibList` / `LgaPlayAll`(胶囊) / `LgaPresetGrid` / `LgaSettingsGroup` / `LgaToggle` / `LgaBgWindow`。
**复用/重建**：`LgaGlassContainer` / `LgaAuroraBackgroundView` / `LgaTransitionController`(640ms) / `PcmWaveformView` / `VinylDiscView` / `PlaylistWallAdapter`。（注：`ui/` 已整体删除，这些需从 `D:\melodyflow-android-archive-20260903` 取回或按 v13 重建。）

### 七、动效规范

- Tab 切换：内容淡入上移 200ms + 图标微弹 160ms spring。
- 侧栏滑出：300ms emphasized + 条目 stagger 40ms·idx + scrim 压暗。
- 今日推荐轮播：每 3.6s 自动，指示点。
- 进播放器：640ms 圆形扩散 + A1 涟漪（**仅此**）。
- MiniPlayer 出现：下移 20px + 透明 → 就位 300ms。
- 底栏三 Tab 变换指示：滑动亮玻璃从左弹到右 + 选中图标微弹 + idle pulse。
- 全部受 reduced-motion 闸门（重建 `MelodyFlowApp.kt:52` 处已删 `LgaMotion` 的等价判断）。

### 八、真实功能映射（禁止造功能）

- `AppPages.kt` 注册：`favorites`/`playlists`/`localsongs`/`history`/`cached`/`downloads`/`storage`/`sources`/`bg`/`features`。
- 二级页 Activity：`PlayerActivity`/`SongListActivity`/`CloudDriveActivity`/`CreditsActivity`/`SettingsActivity`/`SongDetailActivity`。
- 个性电台真实：音乐电台=网易云私人FM，开放音源电台=QQ。
- **8 项改进并入**：① 反馈入口视觉增强；② 电台卡片尺寸统一+封面不截断+命名去模糊；③ 转场统一（圆形扩散为播放器全局进出）；④ 资料库改长条分类条目；⑤ 我的页加入个人信息（侧栏承载）；⑥ 设置页去除 Pro 字样；⑦ 频谱实时律动 Visualizer；⑧「更多」单层玻璃浮窗。

### 九、响应式适配

- Compact(<600dp) overlay 抽屉 + scrim；Medium(600–839) 常驻图标 Rail；Expanded(≥840) 常驻双态 Rail/Panel。新增 `layout-sw600dp` / `layout-w720dp`。

### 十、待用户拍板决策（实现前确认）

1. C1 原 emoji 字形是否保留（建议转 SVG 小图示）。
2. 暗色玻璃变体是否推翻 `MODE_NIGHT_NO`（原型已支持预览，真机需决策）。

### 十一、验收标准（真机 ADB，设备 `120332d0`）

- 构建前确认 `versionCode`；`assembleDebug` 重装；`settings put global animator_duration_scale 1`。
- `uiautomator dump` 解析真实 bounds 验证三 Tab、汉堡、各二级页入口可达。
- 圆形扩散进播放器帧差/梯度采样验证。
- 玻璃 `backdrop-filter` + 棱镜彩边真机可见（非模拟器）。
- 不破坏 `MusicService` 播放链路。
- **像素级**：逐屏对照参考预览 `http://127.0.0.1:8123/` 与真源 `prototype-v13-glass.html`。

### 十二、已知坑（避坑）

- 上一轮失败根因：提示词指向的 `prototype-v13-glass.html` 不在仓库内 + 旧 `tokens_aurora.xml` 未校正。**本次已锁定 `D:\UI\prototype-v13-glass.html` 并强制覆盖令牌。**
- 旧审计指出 `dialog_player_more` + 5 个全屏 Activity 仍为旧主题 → 重建直接按 v13。
- MIUI 全屏 Canvas View 不上屏（`120332d0`）→ 复用已验证 `LgaAuroraBackgroundView` + 轻量子视图。
- `backdrop-filter` 折射需 API 足够；低版本回退纯模糊但保留彩边/高光。

---

## 附：给开发的一句话交付说明

> 本次 UI 相当于整体重建（ui/ 已删）。请以上述**真源原型 + 参考预览**为唯一对齐基准，先预览确认观感，再逐页落地；所有界面必须对应 `AppPages`/各 Fragment/`activity_settings.xml` 真实功能，禁止新增未实现板块。遗留两项待拍板（C1 emoji 字形、暗色变体）实现前先确认。
