# MelodyFlow 设计稿落地规格 · 入口索引（INDEX）

> **面向**：落地工程师 / 程序员 AI。这份文档是导航，所有「页面长什么样」「动画怎么动」的精确要求都拆在分册里，避免口头描述产生歧义。
> **配套原型（唯一真源）**：`design-glass/prototypes/prototype-v3.html`
> **效果截图**：`design-glass/references/v11-*.png`
> **自动化验证**：`design-glass/scripts/verify-all-pages.js`

---

## 0. 一句话原则（落地前必读）

1. **粉金渐变 = 软件整体背景**（`--app-bg`），铺在所有主屏（发现/搜索/资料库/设置）与**所有二级/三级页**底部。主屏根布局透明，只显示这层渐变，绝不允许任何纯白/纯黑 Activity 根布局。
2. **播放器背景 = 准备好的视频**（`design/bg_scenery_1.mp4` 等），不走 `--app-bg`。播放器是独立 overlay，从封面圆心做圆形扩散进入。
3. **白玻璃卡**（Apple Liquid Glass）浮在暖色渐变之上：背景 `rgba(255,255,255,.62)` + `blur(26px)` + 1px 白色描边 + 柔和阴影。
4. **每一个入口都要有真实二级页**，不是占位卡；二级页（如「关注的艺人」）要有专属布局，不是塞进通用页。
5. **先 HTML 微型应用做到位并验证，再落地真机**。本原型就是所有页面的「视觉与交互真源」。

---

## 1. 文件导航

| 文件 | 内容 | 谁该看 |
|------|------|--------|
| **本文（INDEX.md）** | 导航、页面总表、动画总表、红线 | 所有人先看 |
| `00-README.md` | 设计目标、视觉语言、真机现状、落地优先级、路径对照 | 架构/负责人 |
| `01-PAGES.md` | **每个页面**布局/元素/数据/视觉/真机映射 | 做 UI 的工程师 |
| `02-ANIMATIONS.md` | **每个转场与动画**参数/时序/真机映射/验收 | 做动画/转场的工程师 |
| `03-TOKENS.md` | 颜色/圆角/玻璃/封面渐变/8 套背景预设/字体 | 主题/适配工程师 |
| `04-ARCHITECTURE.md` | 路由机制/状态/subStack 多层钻取/真机模块划分 | 架构工程师 |
| `05-LEGACY-FEATURES.md` | **约 20 个旧功能 Activity** 的入口/二级页/动画/真机映射（此前无入口 UI 或未写文档） | 做 UI/动画的工程师 |

---

## 2. 页面总表（共 4 主屏 + 1 Splash + 1 播放器 + 1 通用二级页容器 + 26 个 `APP_PAGES` 注册页）

### 主屏（底部导航 4 个 Tab）

| ID | 屏 | 关键区 | 详细规格 |
|----|----|--------|----------|
| `splash` | 启动页 | Logo + 进入按钮 | `01-PAGES.md` §1 |
| `home` | 发现 | 问候语 / 个性电台 / 今日推荐扇形 / 快捷入口 / 飙升榜 / 此刻心情 / 排行榜 / 歌单墙 / 最近播放 / MiniPlayer | `01-PAGES.md` §2 |
| `search` | 搜索 | 搜索框 / 热搜榜 / 猜你想听 / 热门歌单 | `01-PAGES.md` §3 |
| `library` | 资料库 | 登录卡 + **9 个真实入口瓷砖** | `01-PAGES.md` §4 |
| `settings` | 设置 | 登录卡 / 音源管理 / 通用 / 外观 / **背景预设色板** | `01-PAGES.md` §5 |
| `player` | 播放器 | 视频背景 + 中央封面 + 控制条 | `01-PAGES.md` §6 |
| `subPage` | 二级/三级通用容器 | 顶部返回 + hero 图标 + 自适应内容区 | `01-PAGES.md` §7 |

### 资料库 9 个入口 → 二级页（`APP_PAGES` 注册表，文件 `prototype-v3.html` 第 874 行起）

| key | 标题 | kind | 布局 | 详细规格 |
|-----|------|------|------|----------|
| `favorites` | 我的收藏 | songs | 歌曲列表 + 播放全部条 | `01-PAGES.md` §7.1 |
| `playlists` | 我的歌单 | playlists | 双列歌单墙 | `01-PAGES.md` §7.2 |
| `localsongs` | 本地歌曲 | songs(badge:本地) | 歌曲列表 + 紫色「本地」徽标 | `01-PAGES.md` §7.3 |
| `artists` | 关注艺人 | artists | 3 列圆形头像网格（Aimer 带 LIVE） | `01-PAGES.md` §7.4 |
| `history` | 历史记录 | history | 按「今天/昨天/更早」分组 | `01-PAGES.md` §7.5 |
| `cached` | 已缓存 | songs(badge:缓存) | 歌曲列表 + 紫色「缓存」徽标 | `01-PAGES.md` §7.6 |
| `downloads` | 下载管理 | downloads | 任务列表（进度条 + 百分比） | `01-PAGES.md` §7.7 |
| `storage` | 存储管理 | storage | 总览 + 三色分段占用条 + 清理入口 | `01-PAGES.md` §7.8 |
| `sources` | 音源管理 | sources | 网易云/QQ/酷狗 白玻璃卡 + 紫色 toggle | `01-PAGES.md` §7.9 |

> 多层钻取：二级页内部元素也能再钻取。例：关注的艺人 → 点某艺人 → 推入「艺人名」歌曲详情页（三级，仍吃 `--app-bg`）。

### 旧功能 Activity 入口（本次新增设计 · 共 17 个新入口 + 4 个补文档 = 21 项，详见 `05-LEGACY-FEATURES.md`）

| key | 标题 | 真机 Activity / Service / Widget | 入口位置 | kind |
|-----|------|----------------------------------|----------|------|
| `astrology` | 音乐星座命盘 | `MusicAstrologyActivity` | 首页快捷入口瓷砖 | astrology |
| `stats` | 听歌统计 | `ListeningStatsActivity` | 首页快捷入口瓷砖 | stats |
| `importpl` | 导入歌单 | `PlaylistImportActivity` | 资料库「我的」段 | import |
| `heatmap` | 听歌热力图 | `HeatmapActivity` | 设置「数据与统计」段 | heatmap |
| `crossmatch` | 跨源匹配 | `CrossMatchActivity` | 设置段 / 播放器工具 | crossmatch |
| `lyriccard` | 歌词卡 | `LyricCardActivity` | 设置段 / 播放器工具 | lyriccard |
| `calendar` | 音乐日历 | `MusicCalendarConfigActivity`+`MusicCalendarWidget` | 设置「数据与统计」段 | calendar |
| `cacheprog` | 缓存进度 | `CacheProgressActivity` | 设置「数据与统计」段 | cacheprog |
| `sleep` | 定时关闭 | `SleepTimerActivity` | 设置段 / 播放器工具 | sleep |
| `donate` | 支持开发者 | `DonateActivity` | 设置「服务与账号」段 | donate |
| `info` | 关于与条款 | `InfoDialogActivity` | 设置「服务与账号」段 | info |
| `lyricoverlay` | 悬浮歌词 | `LyricOverlayService` | 设置「服务与账号」段 | overlay |
| `widgets` | 桌面小组件 | `MusicCalendarWidget`/`MusicTodayWidget`/`SpectrumWidgetProvider` | 设置「服务与账号」段 | widgets |
| `login` | 账号登录 | `NeteaseLoginActivity`/`QqLoginActivity` | 设置「服务与账号」段 | login |
| `songdetail` | 歌曲详情 | `SongDetailActivity` | 播放器工具 → 钻取 | songdetail |
| `custompl` | 自定义歌单详情 | `CustomPlaylistDetailActivity` | 资料库「我喜欢的音乐」 | custompl |
| `playertools` | 播放器工具（汇总） | 容器页，聚合 lyriccard/crossmatch/sleep/songdetail | 播放器右上「···」菜单 | tools |
| 一起听 / 情绪电台 / 音迹报告 / 音乐时光机 | — | `ListenTogetherActivity`/`MoodRadioActivity`/`SoundTrailActivity`/`TimeMachineActivity` | 首页 `data-feat` 4 瓷砖（已有入口，本次补文档） | — |

---

## 3. 动画 / 转场总表（全部在 `02-ANIMATIONS.md`）

| 编号 | 动画 | 触发 | 机制 | 时长 | 真机映射 |
|------|------|------|------|------|----------|
| A1 | 主屏圆形扩散进入 | 点设置 Tab | clip-path 圆 0→maxR（自 Tab 图标圆心） | 620ms | `LgaTransitionController.playEnterReveal` |
| A2 | 主屏交叉淡入 | 切 Tab（非设置） | opacity+scale 淡入 | 420ms | Activity/Fragment 转场 |
| A3 | 二级页圆形扩散进入 | 点任意入口 | clip-path 圆 0→maxR（自入口元素圆心） | 620ms | `LgaTransitionController.playEnterReveal` |
| A4 | 二级页反向收敛关闭 | 点返回 | clip-path 圆 maxR→0（回原圆心） | 620ms | `playExitReveal` |
| A5 | 播放器圆形扩散进入 | 点封面 | clip-path 圆 0→maxR（自封面圆心） | 620ms | `playEnterReveal` + 视频 |
| A6 | 播放器反向收敛关闭 | 点关闭 | 回封面圆心 0 | 620ms | `playExitReveal` |
| A7 | 水波纹环 | 每次进入动画 | 扩散环 8→360px 淡出（4 变体） | 600ms | `spawnRipple` |
| A8 | 列表焦点放大（视差） | 滚动/切屏 | 距视口中心近的卡片 scale 放大 | 实时 | RecyclerView 滚动监听 |
| A9 | 今日推荐扇形轮播 | 拖/滚轮/点 | 中心卡最大，两侧旋转缩小 | — | ViewPager2/自定义 |
| A10 | 歌单封层面板展开 | 点歌单卡 | 封面层叠展开 | — | 状态切换 |
| A11 | 音源开关 | 点 toggle | 滑块平移 + 底色过渡 | 250ms | Switch/自定义 |
| A12 | 频谱律动 | 播放中 | 条形高度起伏（40 根） | 循环 | `LgaEqBarsView`(FFT) |
| A13 | 入场浮现 | 区块首次出现 | translateY+opacity | 500ms | 列表项 anim |
| A14 | Splash Logo 漂浮 | 常驻 | 上下+旋转 | 3.4s 循环 | 装饰动画 |

---

## 4. 给落地程序员的落地顺序建议

1. **先把骨架与背景跑通**：4 主屏 + Splash + 播放器 + `--app-bg` 粉金渐变 + `BackgroundManager` 三停 180deg 扩展（见 `04-ARCHITECTURE.md`）。
2. **转场系统**：`LgaTransitionController` 圆形扩散 + `spawnRipple`，先打通 A1/A3/A5（进入）与 A4/A6（关闭）。
3. **二级页注册表**：真机用 `APP_PAGES` 同构的路由表（Activity 或 Fragment + 单一二级容器），26 个 `APP_PAGES` 键各自的 render（含 17 个旧功能页，详见 `05-LEGACY-FEATURES.md`）。
4. **焦点放大 A8** 与 **扇形 A9**：滚动驱动 scale，是用户明确点名「很美妙」的设计，务必还原。
5. **设置背景预设**：8 套渐变 + SharedPreferences 存 preset id。

> 所有验收都以原型 `scripts/verify-all-pages.js` 为基准（26/26 `APP_PAGES` 页背景=渐变、标题正确、0 报错、真实点击路由通过、多层钻取渐变仍在）。
