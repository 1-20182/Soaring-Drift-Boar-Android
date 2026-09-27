# 旧功能 Activity 设计规格（LEGACY FEATURES）· 给落地程序员

> **适用**：原型 `prototype-v3.html` 此前**没有设计入口 UI**、或**没有写入任何 SPEC 文档**的一批「旧功能」Activity（约 20 个）。
> 本次在原型中补齐了**入口瓷砖 + 二级页视觉 + 交互**，本文是它们的精确落地说明。
> **唯一真源**：`design-glass/prototypes/prototype-v3.html`（所有 `APP_PAGES` 键、各 `render*` 函数、入口 `data-page` 均在其中）。
> **自动化验证**：`scripts/verify-all-pages.js`（26 个 `APP_PAGES` 键全部打开、背景=渐变、0 报错）。

---

## 0. 总览：20 个旧功能 → 入口与映射

| # | 功能 | 真机 Activity / Service / Widget | 原型入口 | data-page / 路由 | kind |
|---|------|----------------------------------|----------|------------------|------|
| 1 | 音乐星座命盘 | `MusicAstrologyActivity` | 首页快捷入口瓷砖 | `astrology` | astrology |
| 2 | 听歌统计 | `ListeningStatsActivity` | 首页快捷入口瓷砖 | `stats` | stats |
| 3 | 导入歌单 | `PlaylistImportActivity` | 资料库「我的」段 | `importpl` | import |
| 4 | 听歌热力图 | `HeatmapActivity` | 设置「数据与统计」段 | `heatmap` | heatmap |
| 5 | 跨源匹配 | `CrossMatchActivity` | 设置段 / 播放器工具 | `crossmatch` | crossmatch |
| 6 | 歌词卡 | `LyricCardActivity` | 设置段 / 播放器工具 | `lyriccard` | lyriccard |
| 7 | 音乐日历 | `MusicCalendarConfigActivity` + `MusicCalendarWidget` | 设置「数据与统计」段 | `calendar` | calendar |
| 8 | 缓存进度 | `CacheProgressActivity` | 设置「数据与统计」段 | `cacheprog` | cacheprog |
| 9 | 定时关闭 | `SleepTimerActivity` | 设置段 / 播放器工具 | `sleep` | sleep |
| 10 | 支持开发者 | `DonateActivity` | 设置「服务与账号」段 | `donate` | donate |
| 11 | 关于与条款 | `InfoDialogActivity` | 设置「服务与账号」段 | `info` | info |
| 12 | 悬浮歌词 | `LyricOverlayService` | 设置「服务与账号」段 | `lyricoverlay` | overlay |
| 13 | 桌面小组件 | `MusicCalendarWidget` / `MusicTodayWidget` / `SpectrumWidgetProvider` | 设置「服务与账号」段 | `widgets` | widgets |
| 14 | 账号登录 | `NeteaseLoginActivity` / `QqLoginActivity` | 设置「服务与账号」段 | `login` | login |
| 15 | 歌曲详情 | `SongDetailActivity` | 播放器工具 → 钻取 | `songdetail` | songdetail |
| 16 | 自定义歌单详情 | `CustomPlaylistDetailActivity` | 资料库「我喜欢的音乐」 | `custompl` | custompl |
| 17 | 播放器工具（汇总） | （容器页，聚合 5/6/9/15） | 播放器右上「···」菜单 | `playertools` | tools |
| 18 | 一起听 | `ListenTogetherActivity` | 首页快捷入口 `data-feat` | — | — |
| 19 | 音乐时光机 | `TimeMachineActivity` | 首页快捷入口 `data-feat` | — | — |
| 20 | 音迹报告 | `SoundTrailActivity` | 首页快捷入口 `data-feat` | — | — |
| 21 | 情绪电台 | `MoodRadioActivity` | 首页快捷入口 `data-feat` | — | — |

> 第 18–21 项此前已在原型有 `data-feat` 入口（首页快捷入口 4 瓷砖），本次补写 SPEC 说明；第 1–17 项为本次**新增入口 UI**。

---

## 1. 音乐星座命盘 `astrology`（MusicAstrologyActivity）

- **入口**：首页快捷入口 `.feat-grid` 新增瓷砖 `data-page="astrology"`（图标 `ICON.star`）。点击 → 二级页圆形扩散进入（A3）。
- **布局**（#subPage 容器，kind: astrology）：
  - 顶部 hero：星盘图标 + 标题「音乐星座命盘」+ 副标题。
  - **命盘圆盘**：12 宫格环形 `.zodiac-grid`，每宫一个 `.zodiac-cell`（宫名 + 代表曲风 + 数量）；中心 `太阳/上升` 一对 `.astro-pair`（太阳=最偏爱的曲风，上升=次偏爱）。
  - 下方白玻璃卡：列出 12 宫 `{s,a,v}`（宫位 / 曲风 / 首数）。
- **数据**：`sun:{sign,desc}`、`moon:{sign,desc}`、`houses:[12]`。
- **动画**：
  - 进入 = A3（自瓷砖圆心圆形扩散）。
  - **命盘旋转浮现（A15）**：圆盘 `rotate(-12deg)+scale(.9)+opacity0` → `0/1/1`，620ms `--ease-emph`，旋转带轻微回弹。
  - 关闭 = A4。
- **真机映射**：`MusicAstrologyActivity` 复用 `ListeningLog`（近 30 天）做宫位聚合；圆盘用自定义 `View` 或 `Canvas` 绘制，配 `ObjectAnimator` 旋转。

## 2. 听歌统计 `stats`（ListeningStatsActivity）

- **入口**：首页快捷入口瓷砖 `data-page="stats"`（图标 `ICON.bars`）。
- **布局**（kind: stats）：
  - **周期 Tab** `.stat-tabs`：今日 / 本周 / 本月 / 本年（`.stat-tab`，选中态品牌紫下划线）。切换即时刷新数字。
  - **大数字** `.stat-big`：听歌时长，下方 3 个小指标（首数 / 艺人 / 小时）。
  - **迷你柱状** `.mini-bars`：24 小时分布（`.dist` 24 值），高峰时段高亮。
  - **音乐人格** `.stat-card`：`personality` 文案 + `topArtist` + `topSong` + `peakHour`。
- **数据**：`periods:[4]`、`personality`、`peakHour`、`topArtist`、`topSong`、`dist:[24]`。
- **动画**：进入 A3；Tab 切换数字 `count-up` 过渡（300ms）+ 柱状高度过渡（A13 风格）。关闭 A4。
- **真机映射**：`ListeningStatsActivity`，`ViewPager2`/`TabLayout` 切周期，柱状用 `LgaEqBarsView` 思路自绘或 `BarChart`。

## 3. 导入歌单 `importpl`（PlaylistImportActivity）

- **入口**：资料库「我的」段新增瓷砖 `data-page="importpl"`（图标 `ICON.import`）。
- **布局**（kind: import）：
  - **导入方式 Tab**：「链接」/「文本」（`URL` 输入框 + 解析按钮 / 多行文本粘贴框）。
  - 解析中：`.imp-box` loading 骨架；解析成功：预览歌曲列表条 + 「导入 N 首」紫按钮。
- **数据**：无预置（运行时由用户输入驱动）。
- **动画**：进入 A3；解析按钮点击 `ripple` + `.imp-box` 淡入进度。关闭 A4。
- **真机映射**：`PlaylistImportActivity`（`ViewPager2` 两 Tab）；链接走 `MusicRepository.parsePlaylistUrl()`，文本走逐行识别。

## 4. 听歌热力图 `heatmap`（HeatmapActivity）

- **入口**：设置「数据与统计」段瓷砖 `data-page="heatmap"`（图标 `ICON.heat`）。
- **布局**（kind: heatmap）：
  - 顶部统计：活跃天数 `activeDays` / 总时长 `totalHours` / 连续 `streak` 天。
  - **365 天 GitHub 风格网格** `.hm-grid`：53 列 × 7 行 `.hm-cell`，5 级颜色（浅→深粉紫）；悬浮高亮 + tooltip（日期+次数）。
  - 图例 `.hm-legend`：少 → 多。
- **数据**：`cells:Array(371)`（0–4 随机等级，原型用 `Math.random` 模拟；真机由 `ListeningLog` 聚合）。
- **动画**：进入 A3；**cell 悬浮放大（A16）**：`hover` 时 `scale(1.35)` + 提升 `z-index` + 浅阴影，200ms `--ease`。关闭 A4。
- **真机映射**：`HeatmapActivity` + `HeatmapView`（自定义 `View`，按日绘制），与音迹报告 `SoundTrailActivity` 共享日期数据。

## 5. 跨源匹配 `crossmatch`（CrossMatchActivity）

- **入口**：设置「数据与统计」段 `data-page="crossmatch"`；播放器工具 `playertools` 内「跨源匹配」行也钻取到此页。
- **布局**（kind: crossmatch）：
  - 顶部参考歌曲卡 `.ref-card`（封面 + 歌名 + 艺人）。
  - **三平台匹配行** `.match-row`：网易云 / QQ / 酷狗，每行显示匹配标题/艺人/音质 + 匹配度 `.match-pill`（紫色进度环或百分比）。
- **数据**：`ref:{t,a,art}`、`matches:[3]{plat,name,title,artist,ver,score}`。
- **动画**：进入 A3；**并行进度（A20）**：三行 `.match-pill` 宽度/数字从 0 长到 `score`，错峰 80ms stagger。关闭 A4。
- **真机映射**：`CrossMatchActivity`，依赖 `MusicRepository.getCrossSourceUrl()` 的 `CrossSourceMatcher` 互搜结果；匹配度由标题/艺人相似度 + 音质加权得出。

## 6. 歌词卡 `lyriccard`（LyricCardActivity）

- **入口**：设置「服务与账号」段 `data-page="lyriccard"`；播放器工具内「歌词卡」行钻取。
- **布局**（kind: lyriccard）：
  - 顶部歌曲信息 `.lc-preview`（封面 + 歌名 + 艺人）。
  - **歌词预览** `.lc-lyric-pick`：可点选一句 `lines` 作为卡片主文案（选中态紫描边）。
  - **工具条** `.lc-tools`：「生成卡片」→ 模拟生成可分享位图（`.lc-card` 预览）+ 「分享」紫按钮。
- **数据**：`song:{t,a,art}`、`lines:[4]`。
- **动画**：进入 A3；**卡片生成（A17）**：封面 + 选中歌词 `opacity0→1` + 轻微 `translateY` 浮现，随后整卡 `scale(.96→1)` 定稿 500ms。关闭 A4。
- **真机映射**：`LyricCardActivity` + `LyricCardView`（封面 + 渐变文字 + 歌词），`Bitmap` 导出经 `MediaStore`/`FileProvider` 分享；歌词色取封面色（与播放器同案）。

## 7. 音乐日历 `calendar`（MusicCalendarConfigActivity + Widget）

- **入口**：设置「数据与统计」段 `data-page="calendar"`（图标 `ICON.calendar`）。
- **布局**（kind: calendar）：
  - 月视图 `.cal-head`（「2026 年 8 月」+ 左右切月）+ 7 列 `.cal-grid7` 日期格 `.cal-cell`。
  - 有事件的日期带色点（`leisure` 粉 / `study` 蓝 / `social` 绿），点开显示 `t`+`m`。
- **数据**：`month`、`events:{'8':{t,m,k},...}`。
- **动画**：进入 A3；**月切换淡入（A18）**：切月时网格 `opacity+translateX` 淡入 320ms。关闭 A4。
- **真机映射**：`MusicCalendarConfigActivity`（主题 Radio）+ `MusicCalendarWidget`（`RemoteViews`，`CalendarEvent` 实体做数据源）；事件写入 `CalendarProvider` 或本地 DB。

## 8. 缓存进度 `cacheprog`（CacheProgressActivity）

- **入口**：设置「数据与统计」段 `data-page="cacheprog"`（图标 `ICON.download`）。
- **布局**（kind: cacheprog）：
  - 顶部「总进度」`.cache-overall` 条（已完成/总）。
  - 每首歌 `.cache-song`：封面 + 歌名 + 副标题 + 进度条（`.pct` 百分比，紫填充）。
- **数据**：`songs:[3]{t,a,art,pct}`。
- **动画**：进入 A3；进度条 `width` 过渡。关闭 A4。
- **真机映射**：`CacheProgressActivity`，复用 `CacheManager` 的逐歌缓存进度回调（`onProgress`）。

## 9. 定时关闭 `sleep`（SleepTimerActivity）

- **入口**：设置「服务与账号」段 `data-page="sleep"`；播放器工具内「定时关闭」行钻取。
- **布局**（kind: sleep）：
  - **预设卡片** `.sleep-presets`：15 / 30 / 45 / 60 / 90 分钟 + 「播完本列表」(n:-1)。选中态紫环。
  - **倒计时状态** `.sleep-state`：SVG 圆环递减（剩余时间）。
  - **渐弱提示** `.fade-note`：「最后 30 秒平滑渐弱音量」。
- **数据**：`presets:[6]{n,u}`。
- **动画**：进入 A3；**倒计时环（A19）**：SVG `stroke-dashoffset` 随剩余时间递减，实时刷新。关闭 A4。
- **真机映射**：`SleepTimerActivity` + `MusicService` 的 `scheduleSleep(mins)`，到点 `AudioManager` 渐弱 `setStreamVolume`。

## 10. 支持开发者 `donate`（DonateActivity）

- **入口**：设置「服务与账号」段 `data-page="donate"`（图标 `ICON.donate`）。
- **布局**（kind: donate）：满屏 `--app-bg`，居中 `.donate-card`（白玻璃）：感谢语 + 赞赏码占位 + 「赞赏」紫按钮。
- **动画**：进入 A3；卡片 `scale(.94→1)+opacity` 浮现（A13）。关闭 A4。
- **真机映射**：`DonateActivity` 调用 `BackgroundManager.applyToActivity(this)` 吃渐变；赞赏码用 `ImageView` + 分享。

## 11. 关于与条款 `info`（InfoDialogActivity）

- **入口**：设置「服务与账号」段 `data-page="info"`（图标 `ICON.info`）。
- **布局**（kind: info）：`ViewPager2` 三页 `用户协议 / 隐私政策 / 更新日志`（`.imp-tabs` + `.imp-box`），底部「已读并同意」`.imp-btn`。
- **动画**：进入 A3；Tab 切换淡入。关闭 A4。
- **真机映射**：`InfoDialogActivity`（`ViewPager2` 三 Fragment，文案来自 `assets`）。

## 12. 悬浮歌词 `lyricoverlay`（LyricOverlayService）

- **入口**：设置「服务与账号」段 `data-page="lyricoverlay"`（图标 `ICON.overlay`）。
- **布局**（kind: overlay）：说明卡 `.ov-row`：功能描述 + 开关（默认 `on:false`）+ 「去开启权限」按钮（指向 `TYPE_APPLICATION_OVERLAY` 权限）。
- **动画**：进入 A3；开关滑块平移（A11 同款）。关闭 A4。
- **真机映射**：`LyricOverlayService`（`TYPE_APPLICATION_OVERLAY` 悬浮窗，可 `WindowManager` 拖动），依赖 `SYSTEM_ALERT_WINDOW` 权限。

## 13. 桌面小组件 `widgets`（Widget Providers）

- **入口**：设置「服务与账号」段 `data-page="widgets"`（图标 `ICON.widget`）。
- **布局**（kind: widgets）：`.widget-row` 列表：今日音乐组件（4×2）/ 频谱组件（4×1·4×2），每项有预览描述 `.prev`。
- **动画**：进入 A3；长按预览 `scale` 微动。关闭 A4。
- **真机映射**：`MusicCalendarWidget`（4×2）、`MusicTodayWidget`（4×2）、`SpectrumWidgetProvider`（4×1/4×2，`RemoteViews` + `AppWidgetProvider`），频谱数据来自 `LgaEqBarsView` 同源 FFT。

## 14. 账号登录 `login`（NeteaseLogin / QqLogin）

- **入口**：设置「服务与账号」段 `data-page="login"`（图标 `ICON.user`）。
- **布局**（kind: login）：`.login-card` 列表：网易云登录 / QQ 音乐登录，每项显示登录状态 + 「登录 / 退出」按钮（复用 `sources` 同款彩色平台方块）。
- **动画**：进入 A3；按钮 `ripple`。关闭 A4。
- **真机映射**：`NeteaseLoginActivity`（`weapi` 登录，见 AGENTS.md 审计修复）、`QqLoginActivity`。

## 15. 歌曲详情 `songdetail`（SongDetailActivity）

- **入口**：播放器工具 `playertools` 内「歌曲详情」行钻取（三级页）。
- **布局**（kind: songdetail）：
  - 歌曲信息（封面 + 歌名 + 艺人）。
  - **跨源音质对比** `.qualities`：网易云/QQ/酷狗 各行 音质 + 是否可用（✓ / ✗）。
  - **操作列表** `.actions`：播放 / 下一首播放 / 加入歌单 / 生成歌词卡 / 跨源匹配 / 分享。
- **数据**：`song`、`qualities:[3]`、`actions:[6]`。
- **动画**：进入 A3（自工具行圆心）；关闭 A4，**多层按 `subStack` 出栈**回播放器工具页。
- **真机映射**：`SongDetailActivity`，音质来自 `MusicRepository` 各源 `getSongUrl` 探测结果。

## 16. 自定义歌单详情 `custompl`（CustomPlaylistDetailActivity）

- **入口**：资料库「我的」段 → 「我喜欢的音乐」瓷砖 `data-page="custompl"`（此前该瓷砖跳通用 `openSongsDetail`，本次改为跳专属二级页）。
- **布局**（kind: custompl）：歌曲列表（kind: songs，带「播放全部」），支持拖拽排序 / 滑动删除 / 工具栏重命名 + 删除（`.toolbar` 菜单）。
- **数据**：`songs:[6]`（来自 `S[]` 示例歌曲数组）。
- **动画**：进入 A3；列表项 `reveal`（A13）；删除/排序 `ItemTouchHelper` 过渡。关闭 A4。
- **真机映射**：`CustomPlaylistDetailActivity`（`RecyclerView` + `ItemTouchHelper` + 工具栏 `Menu`）。

## 17. 播放器工具（汇总页）`playertools`

- **入口**：播放器右上「···」菜单（`#playerMore`，`data` 已接 `openPage(APP_PAGES.playertools, …)`）。
- **布局**（kind: tools）：4 行 `.tool-row`：歌词卡 / 跨源匹配 / 定时关闭 / 歌曲详情，每行 `tool-ic` + `tool-meta`(标题+副标题) + `›`。点行 → 钻取到对应三级页（仍吃 `--app-bg`）。
- **数据**：`tools:[4]{k,t,s}`（`k` 指向其他 `APP_PAGES` 键）。
- **动画**：进入 A3（自播放器菜单圆心）；钻取 = A3 再叠一层（多层 `subStack`）；关闭 = A4 逐级出栈。
- **真机映射**：`PlayerActivity` 弹出 `BottomSheet`/`Dialog` 或二级页，4 个入口分别 dispatch 到 `LyricCardActivity`/`CrossMatchActivity`/`SleepTimerActivity`/`SongDetailActivity`。

---

## 18–21. 此前已有入口的旧功能（补写说明）

这 4 项此前已在原型有 `data-feat` 首页快捷入口（4 瓷砖：**一起听歌 / 情绪电台 / 音迹报告 / 音乐时光机**），本次补 SPEC 说明，未改动入口。

| 功能 | 真机 | 原型入口 | 说明要点 |
|------|------|----------|----------|
| 一起听 | `ListenTogetherActivity` | 首页 `data-feat="listen"` | 局域网/远程同步播放（`ViewFlipper` 切模式）；真机走 `ListenTogetherManager` 跨线程 `@Volatile` 状态（见 AGENTS.md 审计）。 |
| 情绪电台 | `MoodRadioActivity` | 首页 `data-feat="mood"` | 6 种心情 → 触发搜索/推荐；真机按 `MOOD→query` 映射。 |
| 音迹报告 | `SoundTrailActivity` | 首页 `data-feat="trail"` | 11 张瀑布流卡片 + 周期选择器 + 与热力图共享 `ListeningLog`；真机 `SoundTrail` 实体。 |
| 音乐时光机 | `TimeMachineActivity` | 首页 `data-feat="machine"` | 年代按钮（如 80s/90s/00s）→ 触发对应年代搜索；真机 `search(query)`。 |

> 这 4 项若后续也要补独立二级页视觉，遵循本文 §1–§17 同款「瓷砖入口 + `#subPage` 容器 + A3/A4 转场」模式扩展即可。

---

## 真机落地检查清单（给程序员）

- [ ] 全部 17 个新入口在真机对应屏上有真实瓷砖/菜单项，非占位。
- [ ] 每个二级页根布局背景 = `BackgroundManager` 渐变（`--app-bg`），**无纯白 Activity**。
- [ ] 进入/关闭统一走 `LgaTransitionController.playEnterReveal/playExitReveal` + `spawnRipple`（A3/A4），圆心取自触发 View。
- [ ] 多层钻取（播放器工具→歌词卡/跨源匹配/定时关闭/歌曲详情）走单一 `#subPage` 容器 + `subStack` 返回栈，渐变背景在每一层都在。
- [ ] 权限类（悬浮歌词 `SYSTEM_ALERT_WINDOW`、组件 `widget` 添加）有引导跳转，不静默失败。
- [ ] 音源相关（跨源匹配/歌曲详情音质/导入）复用 `MusicRepository` 既有方法，不重复造轮子；不宣称破解 VIP。
- [ ] 用 `scripts/verify-all-pages.js` 复验：26 个 `APP_PAGES` 键全部打开、背景=渐变、0 报错。
