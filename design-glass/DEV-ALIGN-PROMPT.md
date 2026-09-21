# MelodyFlow 前端 UI 重构 · 开发对齐提示词

> **用法**：复制下面【对齐提示词开始】到【对齐提示词结束】之间的全部内容，直接粘贴给负责落地的开发工程师（或粘贴进开发 Agent）。
> 开发**必须先打开**「最新交互原型」预览效果，再按「最新设计规范」与本文逐条落地。
> 所有界面必须对应软件**已实现**的功能，禁止凭空造界面。

---

## 一、权威文档路径清单（必读，绝对路径）

| 用途 | 路径 |
|---|---|
| **最新交互原型（看效果，先打开）** | `D:\melodyflow-android\design-glass\prototypes\prototype-v13-glass.html` |
| **最新设计规范（文字权威）** | `D:\melodyflow-android\design-glass\GLASS-3TAB-SPEC.md` |
| 原始 LGA 设计真源原型（历史参考） | `D:\melodyflow-android\design-glass\prototypes\prototype-v3.html` |
| 原始设计令牌 | `D:\melodyflow-android\design-glass\DESIGN-TOKENS.md`、`D:\melodyflow-android\design-glass\tokens.css`、`D:\melodyflow-android\design-glass\SPEC\00-05` |
| 项目红线权威（版本号/音源/测试机等） | `D:\melodyflow-android\AGENTS.md` |
| 重构计划（Phase 进度） | `D:\melodyflow-android\feature-plan\glass-redesign-plan.md` |

### 真实代码路径速查（开发定位用）

| 模块 | 路径 |
|---|---|
| 导航菜单 | `app/src/main/res/menu/bottom_nav_menu.xml` |
| 主壳布局 | `app/src/main/res/layout/activity_main.xml` |
| 设置布局（**真实设置项权威源**） | `app/src/main/res/layout/activity_settings.xml` |
| 设置逻辑 | `app/src/main/java/com/melodyflow/app/ui/SettingsActivity.kt` |
| 主页 | `app/src/main/java/com/melodyflow/app/ui/HomeFragmentV3.kt` |
| 搜索 | `app/src/main/java/com/melodyflow/app/ui/SearchFragment.kt` |
| 资料库 | `app/src/main/java/com/melodyflow/app/ui/LibraryFragment.kt` |
| 播放器 | `app/src/main/java/com/melodyflow/app/ui/PlayerActivity.kt` |
| 页面注册 | `app/src/main/java/com/melodyflow/app/data/AppPages.kt` |
| 自定义歌单仓库 | `app/src/main/java/com/melodyflow/app/data/CustomPlaylistRepository.kt` |
| 玻璃容器 | `app/src/main/java/com/melodyflow/app/ui/view/lga/LgaGlassContainer.kt` |
| 极光背景（玻璃皮肤） | `app/src/main/java/com/melodyflow/app/ui/view/lga/LgaAuroraBackgroundView.kt` |
| 转场（圆形扩散签名） | `app/src/main/java/com/melodyflow/app/ui/anim/LgaTransitionController.kt` |
| 黑胶 | `app/src/main/java/com/melodyflow/app/ui/view/VinylDiscView.kt` |
| 频谱 | `app/src/main/java/com/melodyflow/app/ui/view/PcmWaveformView.kt` |
| 歌单墙适配 | `app/src/main/java/com/melodyflow/app/adapter/PlaylistWallAdapter.kt` |

---

## 【对齐提示词开始】

你是 MelodyFlow（Kotlin/Android，包名 `com.melodyflow.app`）的前端开发工程师。当前软件正在进行「Liquid Glass Aurora（LGA）」整体 UI 重构，方向已定稿。请你**严格按下面条款**把新 UI 落地到真机，不新增任何软件未实现的功能。

### 一、任务背景与目标
- 重构后方向：**底部常驻三 Tab（主页 / 搜索 / 资料库）+ 左上角悬浮圆形汉堡键滑出左侧玻璃侧栏（个人主页）**，全局玻璃语言、强制浅色。
- 视觉语言：粉金极光背景 + 真实磨砂玻璃卡（半透白、细高光边、分层柔影、全圆角），玻璃后面有流动光斑被折射——这是「玻璃感」来源。
- 不破坏既有播放链路与数据层，只换视觉壳。
- 先打开 `prototype-v13-glass.html` 看交互效果，再读 `GLASS-3TAB-SPEC.md` 与 `activity_settings.xml`，逐条对齐。

### 二、强制红线（不可破坏）
1. **C1**：`HomeFragmentV3` 的 16 条 emoji 问候文案（及 Hero 逻辑）是产品标识，**绝对不可删改**；只能新增功能、不可削弱。落地建议：把 emoji 字形替换为「自绘 SVG 小图示 + 文字」（保留原语气与数量），去 AI 味 emoji。
2. **强制浅色**：`MODE_NIGHT_NO` 不变（用户未批准暗色变体）。
3. **动画是重点**：圆形扩散（Circular Reveal）是播放器进出的签名级转场，`LgaTransitionController` 640ms Choreographer 实时墙钟驱动，必须保留且**只用于播放器 / 二级页进出**（频繁切换用轻动效，不喧宾夺主）。
4. **全圆角**：任何可见元素不得直角（卡 26、浮条 20、播放器封面 34、图标钮 50%、胶囊 999）。
5. **目录约束**：新代码落在 `ui/view/lga/`、`ui/anim/`、`res/anim/`（`lga_` 前缀动画），禁止新增 `ui/home/` 子包。
6. **数据层不动**：`MusicRepository` / DB / 播放队列不动，只换视觉壳。
7. **版本号权威**：以 `AGENTS.md` 为唯一权威，安装/降级前必须 `dumpsys package` 比对 `versionCode` 防 `INSTALL_FAILED_VERSION_DOWNGRADE`。

### 三、导航架构
- 外壳改用 `DrawerLayout`（或等效）：内容层 + 左侧玻璃侧栏 + scrim 遮罩。
- **底部常驻三 Tab**：主页 / 搜索 / 资料库（玻璃浮条，圆形图标钮，选中态高亮 + 轻微形变动画）。
- **取消全宽顶栏**：改为左上角 `position` 固定的**圆形玻璃汉堡键**（46dp，磨砂 + 高光边 + 柔影），点它滑出侧栏；二级页时同位置切换为返回箭头圆钮。
- **侧栏 = 个人主页**：未登录卡 / 头像 + 菜单——「我的歌单」跳资料库歌单页、「我喜欢」跳我喜欢页、「最近播放」跳最近播放页、「外观」跳外观页、「设置」跳设置页、「反馈加群」跳反馈页、「关于」跳关于页。

### 四、视觉语言（LGA 玻璃）
- 背景：粉金极光渐变 `#F6E0B4→#F0C2D0→#DAC8E0` + 流动光斑（极光 View 后接 blur 折射）。
- 玻璃卡：半透白 `rgba(255,255,255,.16→.05)` + `backdrop-filter: blur(7px) saturate(160%)` + 1px 高光边 + 多层柔影 + 顶部受光 sheen + 彩色内描边（边缘左红右蓝色散，模拟真实玻璃折射）。**透明度 70%~80%，背景清晰透出**。
- 真实折射：玻璃表面挂 SVG `feTurbulence → feDisplacementMap` 滤镜让边缘内容扭曲（非 Chromium 回退纯模糊）。
- 全圆角（见红线 4）。
- **无 AI 味 emoji**：所有图标自绘 SVG line-art（`stroke=currentColor`）。

### 五、各页面逐一对齐（以 `GLASS-3TAB-SPEC.md` 与原型为准）
1. **主页 `HomeFragmentV3`**：问候 Hero（SVG 晨光 + 文字）→ 个性电台（音乐电台=网易云私人FM / 开放音源电台=QQ，**点直接播放**，卡片下 3 张封面**扇形排布**）→ 今日推荐（**轮播**，每 3.6s 自动，非扇形主题）→ 快捷入口（6 宫格：听歌识曲 / 情绪电台 / 音乐星座命盘 / 音迹报告 / 音乐时光机 / 听歌统计）→ 此刻心情 → 排行榜 → 歌单墙 → 最近播放。保留所有真实数据绑定。
2. **搜索 `SearchFragment`**：玻璃搜索框 + 搜索历史 + 热搜榜 + 猜你想听 + 热门歌单（**无分类宫格**）。
3. **资料库 `LibraryFragment`**：未登录卡（双平台登录）+ 单列「我的音乐」**10 行**（收藏 → 歌单 → 历史 → 导入 → 已缓存 → 本地音乐 → 下载管理 → 网盘 → 存储 → 音源），副标题接真实计数；**去掉「艺术家」项**。
4. **二级页（真实映射）**：
   - 收藏 = 歌曲列表；歌单 = **单列分三节**（导入歌单 → 网易云音乐歌单 → QQ音乐歌单，节内按**播放频率降序**，用户导入置顶）；历史 = 带时间戳行；导入 = 玻璃拖拽区 + 格式 chips + 列表；本地音乐 = 扫描卡 + 列表；已缓存 = 「已缓存」标；下载管理 = 进度条；网盘 = WebDAV 登录卡 + 快速接入 + 列表；存储 = 用量条；音源 = 开关列表。
   - 榜单 & 专辑 → `SongListActivity`；网盘 → `CloudDriveActivity`；鸣谢 → `CreditsActivity`；歌曲详情 → `SongDetailActivity`。
   - **播放全部 / 收藏等所有批量操作按钮一律做横向胶囊型**（`border-radius:999px` + 文字），不做大圆钮。
5. **播放器 `PlayerActivity`**：视频背景 + 白淡遮罩 + 黑胶 `VinylDiscView` + 频谱 `PcmWaveformView` + 控制条（播放模式 / 收藏 / 播放列表 / 来源切换等）。进/出用 640ms 圆形扩散 + A1 涟漪（`LgaTransitionController` 已验证）。
6. **设置 `SettingsActivity`**：**严格对齐 `activity_settings.xml` 全部真实项**（见下方清单），去除虚构分组。清单：个人信息/登录头卡 → 支持开发者 → 定时关闭 → 个人纪念日 → 字体（→ 字体页，6 款 OFL）→ 缓存管理 → 自动备份（开关）→ 扫描目录管理 → 收藏反向同步 → 渐变背景预设（8 套）→ 自定义背景图片（→ 自定义背景窗口）→ 杜比全景声（开关）→ 歌词增强 → 歌词时间轴微调 → 下载线路选择（含一键测速）→ 强制最高背景质量（开关）→ 悬浮歌词 → 脱机模式 → 自定义图标 → 宣传提示频次（每次启动/每天一次/从不）→ 关于（→ 关于页）。
7. **外观页**：8 套渐变预设 + **自定义背景窗口**（实时预览 + 相册选择 + 在线图片 URL + 模糊度滑块 + 应用/取消）。
8. **关于页**：仅 6 项——版本号 / 更新日志 / 检查更新 / Bug 反馈 / 明细（鸣谢 & 明细）/ 新手引导。
9. **反馈加群页**：QQ 群号 `1070171969`（可复制）+ 加群链接 + 扫码加入 + Bug 反馈 + 意见反馈。
10. **侧栏个人主页**：见第三点。

### 六、组件化组织（新增，均落 `ui/view/lga/`，动画 `lga_`）
`LgaGlassTabBar` / `LgaTopHamburger` / `LgaProfilePanel` / `LgaGreetHero` / `LgaRadioCard`（扇形封面）/ `LgaFanCarousel`（今日推荐轮播）/ `LgaQuickGrid` / `LgaLibList` / `LgaPlayAll`（胶囊）/ `LgaPresetGrid`（外观）/ `LgaSettingsGroup` / `LgaToggle` / `LgaBgWindow`。
**复用既有**：`LgaGlassContainer` / `LgaAuroraBackgroundView` / `LgaTransitionController` / `PcmWaveformView` / `VinylDiscView` / `PlaylistWallAdapter`。

### 七、动效规范（总表，详见 `GLASS-3TAB-SPEC.md` §4）
- Tab 切换：内容淡入上移 200ms + 图标微弹 160ms spring。
- 侧栏滑出：300ms emphasized + 条目 stagger 40ms·idx + scrim 压暗。
- 今日推荐轮播：每 3.6s 自动，指示点。
- 进播放器：640ms 圆形扩散 + A1 涟漪（**仅此**）。
- MiniPlayer 出现：下移 20px + 透明 → 就位 300ms。
- 底栏三 Tab 变换指示：滑动亮玻璃从左弹到右（cubic 弹性）+ 选中图标微弹 + idle pulse。
- 全部受 `LgaMotion` reduced-motion 闸门。

### 八、真实功能映射（禁止造功能）
- `AppPages.kt` 注册：`favorites` / `playlists` / `localsongs` / `artists` / `history` / `cached` / `downloads` / `storage` / `sources` / `bg` / `features`。
- 二级页 Activity：`PlayerActivity` / `SongListActivity` / `CloudDriveActivity` / `CreditsActivity` / `SettingsActivity` / `SongDetailActivity`。
- 个性电台真实：音乐电台 = 网易云私人 FM，开放音源电台 = QQ。
- **8 项改进并入**：① 反馈入口视觉增强；② 电台卡片尺寸统一 + 封面不截断 + 命名去模糊；③ 转场统一（推广圆形扩散为播放器全局进出）；④ 资料库改长条分类条目；⑤ 我的页加入个人信息（侧栏承载）；⑥ 设置页去除 Pro 字样；⑦ 频谱实时律动 Visualizer；⑧「更多」单层浮窗。

### 九、响应式适配
- Compact（<600dp）overlay 抽屉 + scrim；
- Medium（600–839）常驻图标 Rail；
- Expanded（≥840）常驻双态 Rail / Panel。
- 新增 `layout-sw600dp` / `layout-w720dp`。

### 十、待用户拍板决策（实现前需确认）
1. C1 原 emoji 字形是否保留（建议转 SVG 小图示）。
2. 暗色玻璃变体是否推翻 `MODE_NIGHT_NO`（原型已支持预览，真机需决策）。

### 十一、验收标准（真机 ADB，设备 `120332d0`）
- 构建前确认 `versionCode`；`assembleDebug` 重装；`settings put global animator_duration_scale 1`。
- `uiautomator dump` 解析真实 bounds 验证三 Tab、汉堡、各二级页入口可达。
- 圆形扩散进播放器帧差/梯度采样验证。
- 全圆角 + 玻璃折射在真机可见（非模拟器 / logcat 自证）。
- 不破坏既有播放链路（`MusicService` 播放正常）。

### 十二、已知坑（避坑）
- HTML 原型二级页滚动有 flex `min-height` bug（已修 `min-height:0`，但原型仍可能偶发）；**真机用 `NestedScrollView` / `RecyclerView` 天然可滚，不受影响**。
- MIUI 自绘 View 合成异常：`120332d0` 上全屏 Canvas View 可能不上屏，复用已验证能上屏的组件（`LgaAuroraBackgroundView`）+ 轻量子视图。
- `backdrop-filter` 折射需 API 级别足够（建议 `minSdk 24+`，低版本回退纯模糊）。

【对齐提示词结束】

---

## 附：给开发的一句话交付说明
> 本次 UI 相当于整体重构了一遍。请以上述「最新交互原型 + 最新设计规范」为唯一对齐基准，先预览原型确认观感，再逐页落地；所有界面必须对应 `AppPages` / 各 Fragment / `activity_settings.xml` 的真实功能，禁止新增未实现板块。遗留两份待拍板事项（C1 emoji 字形、暗色变体）实现前先向我确认。
