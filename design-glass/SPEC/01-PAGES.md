# 页面规格（PAGES）· 给落地程序员

**唯一真源**：`design-glass/prototypes/prototype-v3.html`。下文每条都给出：布局结构、关键元素、数据字段、视觉令牌、真机建议映射。

通用约定：
- 所有主屏根布局 = 透明，显示 `#phone` 的 `--app-bg` 粉金渐变（见 `03-TOKENS.md`）。
- 卡片 = 白玻璃（`.glass-regular` / `.glass-thin`）：`rgba(255,255,255,.62)` + `blur(26px)` + 1px 白描边 + 柔和阴影，圆角 18–26px。
- 顶部栏（`.topbar`）实色白底 + 1px hairline，标题左、操作右。
- 底部导航（`.bottomnav`）白玻璃浮条，4 个 Tab，选中态品牌紫。
- 列表分段标题 `.sec-h`：`margin:15px 4px 8px`，左标题右「更多/全部」。

---

## 1. 启动页 Splash（`#splash`）

- 满屏 `--app-bg` 渐变背景。
- 中央：96×96 圆角 28px 紫渐变 Logo（播放图标），`bob` 漂浮动画（A14）。
- 应用名「悠音流」+ 标语「MelodyFlow · 让旋律陪你度过每一刻」。
- 「进入 →」黑色实心按钮（圆角 30px）。点击 → 移除 splash.active，切到 `home`（`showTab('home')`，无圆形扩散，仅淡入）。

## 2. 发现（首页 `home`）

结构自上而下（`.scroll` 内）：
1. **问候区 `.hero`**：随时间段变化的问候语（早/午/下/晚，文案见原型 `GREET` 常量，20 条 + 8 条撒娇副文案，**不可删改**）+ 副文案。
2. **个性电台**：2 张白玻璃电台卡（网易云/QQ），左侧 3 张层叠封面 `.radio-deck`，右侧标题+副标题+「登录后解锁个性电台 ›」紫色提示。点击 → 二级页（`data-feat`，未登录态说明页）。
3. **今日推荐（扇形）`.fan-sec`**：`.fan-stage`（高 236px，`touch-action:pan-y`）内 7 张卡水平扇形轮播（A9）；下方标题+副标题+「点中间封面沉浸式播放」提示。中心卡点 → 播放器。
4. **快捷入口 `.feat-grid`**：4 瓷砖（一起听歌 / 情绪电台 / 音迹报告 / 音乐时光机），图标+标题+副标题，`reveal` 入场（A13）。
5. **飙升榜**：1 大卡（封面+标题+描述）+ 右侧 2 小卡。
6. **此刻心情 `.hsc`**：横向滚动卡片（封面+标题+标签）。
7. **排行榜 `.stack-list`（视差焦点放大，A8）**：4 行（新歌榜/热歌榜/原创榜/飙升榜），每行图标+标题+副标题+箭头。
8. **歌单墙 `.stack-list`（A8）**：5 行歌单，封面+标题+「N 首」+播放按钮。
9. **最近播放**：3 行歌曲（第 1 行带频谱律动 `.eq`，A12）。
- 底部 **MiniPlayer**（白玻璃浮条）：封面+歌名+歌手+播放按钮，点 → 播放器。

## 3. 搜索（`search`）

- 顶部搜索框（白玻璃，放大镜+占位文案）。
- **热搜榜**：6 行（由 `HOT` 数组渲染），序号+歌名+标签。
- **猜你想听**：横向卡片。
- **热门歌单 `.stack-list`（A8）**：5 行。
- 底部 MiniPlayer + 导航。

## 4. 资料库（`library`）—— 9 个真实入口

顶部未登录卡（头像+「未登录」+「通过开放第三方音源聚合多个音乐平台」+「登录」紫按钮）。

三段瓷砖（`.feat-grid`，每段前有 `.sec-h`）：
- **我的**：`favorites` 我的收藏 / `playlists` 我的歌单 / `history` 最近播放 / `artists` 关注艺人
- **本地与下载**：`localsongs` 本地歌曲 / `cached` 已缓存 / `downloads` 下载管理 / `storage` 存储管理
- **音源**：`sources` 音源管理

> 每个瓷砖 `data-page="<key>"` → `openPage(APP_PAGES[key], 该瓷砖)`。点击即二级页圆形扩散进入（A3）。

## 5. 设置（`settings`）

- 未登录卡（同资料库，文案略不同）。
- **音源管理**：单行瓷砖 `data-page="sources"`（显示「已启用音源 · 网易云·QQ音乐·酷狗」）。
- **通用 `.stack-list`**：播放设置 / 音质与下载 / 通知与提醒 / 关于悠音流（每行点 → 三级说明页 `FEATURES`）。
- **外观**：主题（浅色·跟随系统）。
- **背景**：`#bgSwatches` 横向滚动色板，8 套官方渐变（见 `03-TOKENS.md`），选中态紫环+✓，写入 `localStorage['mf-bg']`。

## 6. 播放器（`player`）

- 独立 overlay（`z-index:60`），背景 = **视频**（`design/bg_scenery_1.mp4` 等，`object-fit:cover` 铺满）+ 白色淡遮罩 `.player-dim`（.20/.34/.42，保暗色文字可读，**不要用 mix-blend 染视频**）。
- 兜底深色 `#0c0a14`（视频未加载时）。
- 顶部：关闭（←）、「正在播放」、菜单。
- 中央 **hero-cover** 248×248 圆角 30px（封面图，`.cl-a`/`.cl-b` 双图层可交叉淡入）。
- 歌名 + 歌手 + 进度条 + 时间 + 控制条（上一首/播放/下一首，播放键紫渐变大圆）。

## 7. 通用二级/三级页容器（`#subPage`）—— 26 个 `APP_PAGES` 注册页内容

> `#subPage` 容器本身不变（满屏 `--app-bg` 渐变 + A3/A4 圆形扩散 + `subStack` 多层钻取）。其承载的 `kind` 已从最初 9 个扩展到 26 个注册键。**§7.1–§7.9 是库内 9 个核心 kind；其余 17 个旧功能页（星盘/统计/热力/跨源匹配/歌词卡/日历/导入/歌曲详情/自定义歌单/定时关闭/捐助/关于/悬浮歌词/小组件/账号登录/缓存进度/播放器工具）的完整布局与真机映射见 `05-LEGACY-FEATURES.md`。** 它们复用同一容器与同一套转场（A3 进入 / A4 关闭 / A15–A22 页内动效）。

容器：满屏 `--app-bg` 渐变，`clip-path` 圆形扩散进入/关闭（A3/A4）。顶部 `.sub-top` 返回（←）+ 标题；`.scroll` 内：`.sub-hero`（图标+名称+描述）+ 自适应内容区 `.sub-body-h`（按 kind 显示「歌曲/播放全部」「艺人」「歌单」「任务」「占用」「音源」，历史/纯文本隐藏）。

### 7.1 我的收藏 `favorites`（kind: songs）
紫色「播放全部」行动条（`.page-act`，渐变紫底白字）→ 6 行歌曲（封面+歌名+歌手）。

### 7.2 我的歌单 `playlists`（kind: playlists）
双列网格 `.pl-grid`：每格封面(108px)+歌名(白字压暗)+「N 首 / 时长」。点格 → 三级歌曲详情页。

### 7.3 本地歌曲 `localsongs`（kind: songs, badge:'本地'）
同上歌曲列表，每首歌名行末尾带紫色「本地」徽标 `.song-badge`。

### 7.4 关注艺人 `artists`（kind: artists）
3 列圆形头像网格 `.artist-grid`：每格 76px 圆头像（白描边+阴影），Aimer 带红色「LIVE」徽标；下方艺人名+「N 首」。点头像 → 三级「艺人名」歌曲详情页（4 首示例）。

### 7.5 历史记录 `history`（kind: history）
按「今天 / 昨天 / 更早」分组（`.grp-h`），每组下列歌曲行。无「播放全部」头。

### 7.6 已缓存 `cached`（kind: songs, badge:'缓存'）
歌曲列表，每首带紫色「缓存」徽标。

### 7.7 下载管理 `downloads`（kind: downloads）
任务列表 `.dl-row`：图标 + 歌名 + 副标题 + 进度条（`.dl-prog`，紫色填充）+ 右侧状态（已完成=绿「已完成」/ 进行中=紫「64%」）。

### 7.8 存储管理 `storage`（kind: storage）
白卡 `.store-card`：总占用 `3.4 GB` + 三色分段占用条（紫/粉/绿，按比例 flex）+ 图例（歌曲缓存 1.2GB / 下载歌曲 1.6GB / 歌词封面 0.6GB）+ 「清理可释放约 1.0 GB」+「清理缓存」紫按钮。

### 7.9 音源管理 `sources`（kind: sources）
白玻璃行 `.src-row`：平台首字母彩色方块（网易云红 `#C20C0C`/QQ绿 `#31C27C`/酷狗黑 `#2B2B2B`）+ 名称+副标题 + 右侧紫色 **toggle**（开=紫底旋钮右移 20px，关=灰底）。点 toggle 即时切换文案「已启用·即时生效 / 已关闭」。**严禁宣称破解 VIP**，仅做开关聚合。

---

## 真机映射速查（详情见 `04-ARCHITECTURE.md`）

| 原型元素 | 真机建议 |
|----------|----------|
| `#phone` `--app-bg` | `BackgroundManager` 三停 180deg 渐变，根 Activity 背景 |
| `.glass-regular` 白卡 | `MaterialCardView` 圆角 18–22 + `#glass-bg`(62%白)+26px blur |
| `data-page` 入口 | `APP_PAGES` 同构路由表 → 二级 Fragment/Activity |
| `#subPage` 容器 | 单一二级容器 + `subStack` 返回栈 |
| `.fan-stage` | ViewPager2 / 自定义 carousel |
| `.stack-list` A8 | RecyclerView 滚动监听驱动 scale |
| `player` 视频 | `PlayerActivity` + `VideoView`/`ExoPlayer` |
| `sources` toggle | 复用 `MusicSource.SEALED_SOURCES` 开关集合 |
