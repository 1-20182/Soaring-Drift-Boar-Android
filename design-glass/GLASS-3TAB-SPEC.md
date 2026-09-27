# MelodyFlow 玻璃风格重构规范（原创 Liquid Glass · 贴合真实功能）

> 唯一真源（可交互原型）：`design-glass/prototypes/prototype-v11-glass.html`（**v11**，更透·更薄·更圆·今日推荐轮播·资料库 10 入口全二级页，已对齐软件已实现功能）
> 设计语言：Liquid Glass Aurora（LGA）—— 粉金极光背景 + 真实磨砂玻璃卡。强制浅色红线 `MODE_NIGHT_NO` 不变。
> 本规范**取代** `SPOTIFY-3TAB-SPEC.md` / `SIDEBAR-REDESIGN-SPEC.md` / 早期 v6–v8 内部稿：用户明确「不要照搬 Spotify，要我们自己的玻璃设计」，且 **UI 必须贴合 MelodyFlow 已实现的功能，不凭空造界面**。

> ⚠️ **v9 内容校正说明**（相对 v6–v8）：v6–v8 曾混入若干**不存在的板块**（如「继续收听横滑」「为你精选 2 列瓦」「华语金曲馆」「浏览分类宫格」「设置的 通用/账号服务 分组」等）。经核对真实代码（`HomeFragmentV3`/`SearchFragment`/`LibraryFragment`/`AppPages`/`SettingsActivity`），这些均已移除，原型 v9 的每一屏均对应真实功能。

---

## 0. 设计立场（原创，不抄 Spotify；内容源自真实功能）

- **玻璃是主角，不是皮肤**：所有常驻/内容表面都是**高透明真实折射玻璃** + `backdrop-filter: blur(6~7px) saturate(160%) url(#lga-refract)`（侧栏/二级页/播放器 14–18px），玻璃填充 `rgba(255,255,255,.16→.05)`（≈82~95% 透明，背景色清晰透出）——v10→v11 降模糊提透，v13 再提透并接入真实边缘折射（`feTurbulence→feDisplacementMap`，背景在卡边被水波纹扭曲）+ 色散彩边。玻璃质感来自**边缘折射 + 受光高光 + 棱镜彩边 + 流动极光**，而非厚模糊。Spotify 是实色块 + 暗底，本设计刻意反其道：浅色、通透、有景深。
- **布局原创，内容忠于功能**：底部三 Tab 的「常驻主航道」范式可参考主流播放器，但**每一屏展示的板块都来自 `HomeFragmentV3` / `SearchFragment` / `LibraryFragment` 的真实 Section**，不是自造的推荐墙。
- **红色线全部保留**：HomeFragmentV3 的问候文案与 Hero 逻辑（C1）、播放器视频背景 + 频谱、强制浅色、全圆角、唯一签名级圆形扩散转场（640ms）。

---

## 1. 界面结构（分层）

```
┌─ 极光背景层（固定，z0）：粉金渐变 + 4 个缓动光斑（玻璃的折射源）
├─ 内容层（z1，可滚动）
│   ├─ 主页 / 搜索 / 资料库 三视图（底部 Tab 切换，内容=真实 Section）
├─ 悬浮汉堡键（z30，左上角圆形玻璃钮，无顶栏条；v12 起去整条顶栏，右圆钮也去除）
├─ MiniPlayer（z24，玻璃**胶囊浮条**，播放时出现，v13 瘦身：高 ~56px、`border-radius:999px` 胶囊、封面 42px）：封面+标题+播放键
├─ 底部三 Tab（z25，玻璃浮条，**v13 起加滑动指示 `.tab-ind` + 变换动画**：选中态亮玻璃指示从左滑到右、图标 scale/微弹+缓慢 idle pulse；常驻主航道）：主页 / 搜索 / 资料库
├─ scrim 遮罩（z40）+ 侧栏（z50，左滑出）= 个人主页（账户与设置集散）
└─ 播放器全屏（z60，圆形扩散进入）
```

### 1.1 区域职责（均对应真实功能）
| 区域 | 职责 | 真实板块 / 元素 |
|---|---|---|
| 顶栏 | 全局标题 + 唤出侧栏（汉堡）| 汉堡、标题/问候副标题、反馈入口 |
| **主页** | 个性化首页（`HomeFragmentV3`）| ① 问候 Hero（自绘 SVG 晨光 + 纯文字，**无 emoji**）② **个性电台**（音乐电台=网易云私人FM / 开放音源电台=QQ，真实存在，非虚构）③ **今日推荐**（A9 扇形 `LgaFanView` 主题歌单）④ **快捷入口**（6 宫格：听歌识曲/情绪电台/音乐星座命盘/音迹报告/音乐时光机/听歌统计）⑤ **此刻心情**（按时间推荐横滑）⑥ **排行榜**（`loadCharts`）⑦ **歌单墙**（`getRecommendPlaylists`，5 个）⑧ **最近播放**（历史 top3）|
| **搜索** | 发现与检索（`SearchFragment`）| 玻璃搜索框 + **搜索历史** chips + **热搜榜**（→ `SongListActivity`）+ **猜你想听**（横滑）+ **热门歌单**（横滑）。**无分类宫格**。有查询时：结果 `TabLayout`+`ViewPager2`（歌曲/歌手/专辑）|
| **资料库** | 个人收藏管理（`LibraryFragment`）| **未登录卡**（登录 + 账号管理 sheet）+ **「我的音乐」单列 10 行**（收藏/歌单/历史/导入/已缓存/本地音乐/下载管理/**网盘**/存储/音源，自绘 SVG 图标 + 副标题 + 右箭头进二级页）。无筛选胶囊、无「艺术家」列 |
| MiniPlayer | 常驻播放态（唯一常驻播放元素）| 封面、歌名、播放/暂停 |
| 底部三 Tab | 主航道导航 | 主页 / 搜索 / 资料库，选中高亮+图标微弹 |
| **侧栏 = 个人主页** | 账户与设置集散 | 头像+签名、数据(歌单/收藏/关注)、菜单：我的歌单→playlists / 我喜欢→favorites / 最近播放→history / 外观背景→bg(8预设) / 设置→SettingsActivity / 反馈加群 / 关于 |

> 「我的 / 设置」从底部 Tab 移出，统一收进**侧栏个人主页**（用户指令：侧栏滑出个人主页）。真实「我的」即 `SettingsActivity` 的个人信息头卡，侧栏菜单项均映射到真实目的地。

### 1.2 ⚠️ 关于 C1（HomeFragmentV3 问候文案）的冲突与建议
- 项目红线 C1 规定 `HomeFragmentV3` 的问候文案（项目文档记为 16 条 emoji 撒娇/活力文案；代码中为按时间段分桶的问候候选池 + 副文案）**不可删改**。但用户明确要求「AI 味的 emoji 不要用，宁可用 SVG」。
- **处理建议（待用户最终拍板）**：原型层已彻底去除 emoji、改用 SVG/纯文字；**真机落地时**建议把问候行的 emoji 字形转为「自绘 SVG 小图示 + 文字」的 greeting 卡（保留原文案语气与数量，仅替换 emoji 字形为 SVG），既保产品个性又去 AI 味。若坚持保留原 emoji 字形则维持 C1 不变。此决策影响 `HomeFragmentV3` 落地，需明确。

### 1.3 真实二级页清单（AppPages / Activity 映射，落地依据）
- `AppPages` 已注册：`favorites`(songs) / `playlists` / `localsongs`(songs) / `artists` / `history` / `cached`(songs) / `downloads` / `storage` / `sources` / `bg`(外观) / `features`(text)。
- 经其他入口：榜单 & 专辑 → `SongListActivity`；网盘 → `CloudDriveActivity`；鸣谢 → `CreditsActivity`；设置/个人 → `SettingsActivity`；歌曲详情 → `SongDetailActivity`。
- **v11 原型已为以下每个真实入口做出示例二级页（统一玻璃语言）**：
  - 资料库 10 行 → 收藏(歌曲列表)/**歌单(单列,按音源分节:导入歌单→网易云音乐歌单→QQ音乐歌单,每节内按播放频率智能降序;用户导入置顶)**/历史(带时间戳行)/导入(玻璃拖拽区+格式 chips+已导入列表,重做)/本地音乐(扫描卡+列表)/已缓存(带「已缓存」标)/下载管理(进度条)/网盘(WebDAV 登录卡+快速接入+已同步,创新重做)/存储(用量条)/音源(开关列表)。
  - 个性电台 → 电台详情（音乐电台=网易云私人FM / 开放音源电台=QQ）；榜单/歌单/最近播放 → 歌曲列表页；侧栏 → 我的歌单/我喜欢/最近播放/外观(8预设)/设置(真实卡片栈)/关于/反馈。
- 播放器（`PlayerActivity`）真实能力：视频背景 + 频谱 `PcmWaveformView` + 黑胶 `VinylDiscView` + 均衡器浮层；控制 playPause/prev/next/playMode(顺序→随机→单曲→循环)/playlist/favorite/more/comments/source-switch；双击；`moreDialog` BottomSheet + `SongDetailActivity`。

---

## 2. 响应式适配

| 窗宽 | 策略 |
|---|---|
| Compact <600dp（手机）| 底部三 Tab 浮条 + 侧栏 overlay（左滑 340dp + scrim 压暗）|
| Medium 600–839dp | 侧栏改为**常驻图标 Rail**（72dp，收起态只显示头像/主页/设置图标），主内容右移；底部 Tab 仍保留 |
| Expanded ≥840dp | 侧栏常驻展开为**个人主页面板**（300dp），主内容区居中限宽 720dp；底部 Tab 可保留或上移为左 Rail（二选一，默认保留浮条）|

- 新增资源限定符：`layout-sw600dp/`（常驻 Rail）、`layout-w720dp/`（居中限宽）。
- 极光背景与玻璃卡在所有尺寸共用，仅壳层（侧栏常驻/overlay、主内容边距）随尺寸变化。

---

## 3. 组件化组织（落 `ui/view/lga/`，动画 `lga_` 前缀）

新增：
- `LgaNavRail`（侧栏/常驻 Rail 容器，含滑出/收起状态）
- `LgaProfilePanel`（侧栏内容 = 个人主页：头像、数据、菜单）
- `LgaTopBar`（玻璃顶栏，汉堡触发 `openProfile()`）
- `LgaGlassTabBar`（底部三 Tab 浮条，选中态 `sel_state`）
- `LgaGreetHero`（主页问候卡，承载 C1 问候文案）
- `LgaRadioCard`（个性电台双卡：音乐电台=网易云私人FM / 开放音源电台=QQ）/ `LgaFanCarousel`（今日推荐**轮播轮询**展示，不取扇形主题；自带指示点+自动 3.6s 轮播）/ `LgaQuickGrid`（快捷入口 6 宫格）/ `LgaLibList`（资料库「我的音乐」单列 10 行）

复用既有（不重建）：
- `LgaGlassContainer` / `LgaAuroraBackgroundView`（极光+玻璃皮肤）
- `LgaTransitionController`（圆形扩散 + A1 涟漪，播放器签名转场）
- `LgaEqBarsView`（播放器频谱，保持实时律动）
- `PlaylistWallAdapter`（搜索/主页歌单墙共用）

> **v11 移除**：原先主页右上角的全局悬浮 FAB（听歌识曲/扫一扫）整组删除——听歌识曲已并入首页「快捷入口」宫格，「扫一扫」非核心常驻能力。汉堡键改为**圆形玻璃按钮**，融入顶栏常态，不做独立悬浮列。

> 严禁新增 `ui/home/` 子包（C6）。所有新代码落在 `ui/view/lga/`、`ui/anim/`、`res/anim/`（lga_ 前缀）。

---

## 4. 动效规范（服务于功能理解，非纯装饰）

### 4.1 原则
- **频繁操作 = 轻动效**：Tab 切换、列表滚动入场用短促淡入上移，不打断心流。
- **稀有操作 = 强动效**：仅「进入播放器」用 640ms 圆形扩散 + A1 涟漪（已验收签名级），保持稀缺即特别；二级页用右滑入（push 语义）。
- **全部受 `LgaMotion.reduced-motion` 闸门**：开启减弱动效时，扩散转场降级为 220ms 淡入、stagger 关闭、光斑静止。

### 4.2 动效总表
| 触发 | 前态 → 后态 | 时长 | 缓动 | 说明 |
|---|---|---|---|---|
| 切底部 Tab | 旧视图淡出 / 新视图内容淡入上移 | 200–340ms | `cubic-bezier(.22,1,.36,1)` (emphasized) | 内容 stagger 40ms·idx；图标微弹 |
| 卡片入场（加载/切换）| 透明+下移22px → 就位 | 520ms | emphasized | 每项 delay 40ms·idx（最多 8 项）|
| **汉堡开侧栏** | 侧栏 `translateX(-112%)` → `0`；scrim 0→0.26 | 420ms / 300ms | emphasized | 侧栏内条目 stagger 50ms·idx 左滑入 |
| 关侧栏 | 反向 | 300ms | emphasized | scrim 同步淡出 |
| MiniPlayer 出现 | 下移20px+透明 → 就位 | 300ms | emphasized | 仅播放态出现（v13 胶囊形、更薄） |
| **底栏三 Tab 切换（变换动画）** | 亮玻璃指示 `.tab-ind` 从左滑到右（cubic `.34,1.56,.64,1` 弹性）+ 选中图标 scale 1.12→1.18 微弹 + 缓慢 idle pulse | 420ms | emphasized | 用户要求「标变换的动画」，主页/搜索/资料库均带 |
| **进播放器（签名）** | MiniPlayer 中心 `circle(0%)` → `circle(150%)` 全屏 | 640ms | emphasized | 从 MiniPlayer 圆心扩散；A1 双圈白环涟漪 |
| 退播放器 | 反向收圆 | 520ms | emphasized | 退回 MiniPlayer 位置 |
| 二级页（右滑入）| `translateX(100%)` → `0` | 340ms | emphasized | 顶栏返回键逐级回退 |
| 上下文浮钮 | 点击展开/收起玻璃浮钮组 | 220ms | emphasized | 缩放+淡入 |

### 4.3 视觉签名（v13 真实折射玻璃）
- **更高透明度（用户要求「再透一点」，≈82~95% 透明）**：半透白 `rgba(255,255,255,.16→.05)`（侧栏 `.22→.07` / 二级页 `.18→.05` / 播放器 `.12→.03`）+ **`blur(6~7px)` 轻磨砂**，粉金极光底色直接透出。
- **真实边缘折射（v13 新，联网调研后采用）**：所有玻璃表面 `backdrop-filter: blur(7px) saturate(160%) url(#lga-refract)`，滤镜 `#lga-refract` = `feTurbulence`(fractalNoise, `baseFrequency 0.012 0.016`, 水波纹噪声) → `feGaussianBlur` → `feDisplacementMap`(scale 15, `xChannel=R / yChannel=G`)。**玻璃背后的极光/内容在卡片边缘被真实扭曲**——像透镜/水波纹，中心保持清晰、文字不影响可读性（backdrop-filter 只扭曲背景、不动卡片自身子元素）。Chromium 生效，Safari/Firefox 自动回退纯 `blur()` 不破版（`@supports` 兜底声明）。来源：CodeFronts / kube.io / liquid-glass 库共识（2025-2026）。
- **色散彩边（prism fringe）**：`::after` 内层 `box-shadow: inset 1px 0 0 rgba(255,86,128,.18) + inset -1px 0 0 rgba(86,162,255,.20)` + 1px 紫 tint——模拟真实玻璃边缘的红色/蓝色棱镜折射，强化「玻璃感」。
- **极光更艳更分明**：粉金渐变 + **4 个** `blur(64px)` 缓动光斑（含青蓝光），`saturate(135~140%)`，透明玻璃下折射清晰可读——「玻璃感」的来源。
- **无 AI 味 emoji**：所有图标用自绘 SVG line-art（`stroke=currentColor`），含 汉堡/主页/搜索/资料库/播放/暂停/心/齿轮/信息/邮件/加/关/音符/用户/箭头/下载/设备/电台/星/波形/画笔/历史/云/文件夹/链/列表/钟/柱状/日历/月/备份/字体/礼物/翻译/图/同步/导入/磁盘；问候 Hero 用自绘晨光 SVG + 纯文字，杜绝彩色 emoji 装饰。
- **封面提质**：`.cover/.cv/.dc/.mc` 统一双高光（`::after` 斜向白 + 右上径向），封面不再显廉价。
- **全圆角（v11 整体更圆）**：任何可见元素无直角（卡 26、浮条 20–34、图标钮 **圆形 50%**、胶囊 999、封面/行 16–24）。
- **播放全部 / 播放类按钮 = 胶囊型（v13）**：所有「播放全部」(`.playall` / `.dact`)、歌单每行的快捷播放(`.playpill`)、MiniPlayer 自身均为 **`border-radius:999px` 胶囊**，不再用孤立圆形浮钮（用户反馈圆形「播放全部」突兀）。单个曲目播放键保持圆形属正常语义。

---

## 5. 用户操作流程（真实功能路径）

1. 启动 → 极光背景 + 主页问候 Hero → **个性电台（音乐电台 / 开放音源电台）** → 今日推荐（**轮播轮询展示**，非扇形）→ 快捷入口（6 宫格）→ 此刻心情 → 排行榜 → 歌单墙 → 最近播放，底部三 Tab 常驻。
2. **切 Tab**：点搜索/资料库 → 内容淡入上移 + 底栏指示滑动 + 选中图标微弹；无独立顶栏（汉堡为左上角悬浮圆钮）。
3. **进个人主页**：点左上角悬浮汉堡键 → 左侧玻璃侧栏滑出（条目 stagger 入）+ scrim 压暗；含头像/数据/我的歌单/我喜欢/最近播放/外观/设置/反馈加群/关于；点 scrim 或左滑收起。
4. **听歌 / 进二级页**：点任意卡片、个性电台、榜单、歌单 → 从右滑入对应**二级页**（歌单/歌手/专辑/榜单/电台详情，统一玻璃语言，数据来自 `AppPages`/`SongListActivity`）；点「播放全部」或 MiniPlayer → 640ms 圆形扩散进全屏播放器（视频背景+频谱律动）；退播放器收圆回 MiniPlayer。
5. **搜索**：玻璃搜索框输入 / 点搜索历史 / 点热搜榜 / 点猜你想听或热门歌单 → 进入对应二级页（搜索结果/榜单/歌单）。
6. **管理收藏**：资料库「我的音乐」单列 10 行，点任一行进入真实二级页（收藏/歌单/历史/导入/本地音乐/已缓存/下载管理/网盘/存储/音源）；未登录卡提示登录后同步。
7. **设置/外观/反馈/关于**：经侧栏个人主页进入，均为玻璃二级页（设置=真实卡片栈；外观 8 预设；反馈含 QQ群号+二维码；关于含版本与开源致谢）。

---

## 6. 落地清单（真机 Kotlin/XML，内容对齐真实功能）

- [ ] `activity_main.xml`：保留底部三 Tab（`LgaGlassTabBar`），增 `LgaTopBar` 汉堡 + `DrawerLayout`/`LgaNavRail` 容器。
- [ ] 新增 `LgaProfilePanel` + `LgaNavRail` + `LgaGlassTabBar` + `LgaGreetHero` + `LgaRadioCard` + `LgaFanCarousel` + `LgaQuickGrid` + `LgaLibList`（均 `ui/view/lga/`，动画 `lga_`）。**不新建 `LgaFabCluster`**（v11 已移除主页全局悬浮 FAB）。
- [ ] 侧栏个人主页承载：头像/数据 + 菜单（我的歌单/我喜欢/最近播放/外观/设置/反馈加群/关于），复用现有 `AppPages`/`SettingsActivity`/`CreditsActivity`/QQ群入口。
- [ ] `HomeFragmentV3`：问候区改自绘 SVG 晨光 + 纯文字（C1 见 §1.2 决策）；**真实板块**按序重组为 个性电台 / 今日推荐(**轮播 `LgaFanCarousel`，非扇形**) / 快捷入口(6) / 此刻心情 / 排行榜 / 歌单墙 / 最近播放 —— 复用既有各 Section 数据绑定，不新增虚构板块。
- [ ] `SearchFragment`：玻璃搜索框 + 搜索历史 chips + 热搜榜 + 猜你想听 + 热门歌单；**不加分类宫格**（真实无此功能）。
- [ ] `LibraryFragment`：未登录卡 + **「我的音乐」单列 10 行**（`LgaLibList`：收藏/歌单/历史/导入/已缓存/本地音乐/下载管理/网盘/存储/音源，自绘 SVG + 副标题 + 右箭头；**不含「艺术家」**）；每行 onClick 进对应 AppPages 二级页。
- [ ] 汉堡 `openProfile()` 接 `LgaTransitionController`（侧栏滑出，非圆形扩散）；播放器进入仍用 640ms 圆形扩散 + A1 涟漪。
- [ ] 设置页改用**真实卡片栈**结构（对齐 `activity_settings.xml`，v13 原型已补全）：个人信息/登录头卡→支持开发者(赞赏)→常用(定时关闭/个人纪念日/字体)→数据与存储(缓存管理/自动备份[开关]/扫描目录管理/收藏反向同步)→外观(渐变背景预设8/自定义背景图片)→音质与歌词(杜比全景声[开关]/歌词增强/歌词时间轴微调)→高级(下载线路选择[测速]/强制最高背景质量[开关]/悬浮歌词[开关]/脱机模式[开关]/自定义图标/宣传提示频次)→关于(→about 页 6 项)。去除虚构的「通用/账号服务」分组；「鸣谢」归关于页、「下载线路选择/强制最高背景质量/悬浮歌词/脱机模式/自定义图标/宣传提示频次」均并入设置高级组。
- [ ] 响应式：`layout-sw600dp/`（常驻 Rail）、`layout-w720dp/`（居中限宽）。
- [ ] 验收：设备 A `120332d0`，`animator_duration_scale 1`，uiautomator 解析真实 bounds；圆形扩散帧差验证；玻璃 `backdrop-filter` 真机观感复核（设备 B 人眼）。

---

## 7. 待确认（非阻塞）
- 侧栏触发仅顶栏汉堡，是否还需「右滑边缘唤出」手势？（原型仅汉堡）
- Expanded 屏底部三 Tab 是否保留（默认保留浮条）；若改左 Rail 需单独决策。
- 暗色玻璃变体：当前强制浅色；`tokens.css` 已备 `[data-glass-theme=dark]`，需推翻 `MODE_NIGHT_NO` 红线方可启用，单独拍板。
- C1 原 emoji 字形是否保留（§1.2 决策待拍板）。
