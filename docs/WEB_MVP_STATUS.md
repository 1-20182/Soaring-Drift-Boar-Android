# Web 前端 MVP · 状态交接（2026-10-27）

> 目标变更：用户拍板 **前端改走 Web（HTML/CSS/JS）**，视觉直接吃 `prototype-minimal-glass/`，
> 原生只保留播放引擎 / 数据层 / 权限。理由：Compose 重画的效果与原型差距明显（用户两次点名）。

---

## 1. 现在能跑什么

入口：**设置 → 开发者工具 → 「新版首页（Web）」**（`WebPlayerActivity`，也可以 `am start` 直接拉）

| 页面 | 数据 | 播放 |
|---|---|---|
| 推荐 | 真实每日推荐（`DailyRecommendCoordinator`）、收藏/历史/歌单真实计数 | 点任意一首即播 |
| 搜索 | 真实 `repository.search(q)` | 点结果即播 |
| 我喜欢 | 真实 `getAllFavoritesDirect()`（`FavoriteEntity → Song`） | 点任意一首即播 |
| 播放历史 | 真实 `getHistoryOnce()`（`HistoryEntity → Song`） | 点任意一首即播 |

底部：迷你播放条（封面 / 歌名 / 上下一首 / 播放暂停，**磨砂 blur 让滚动内容不打架**）+ 四 Tab。
实测：`PlaybackState=PLAYING`、position 递增，确认真的出声。

## 2. 关键文件

| 文件 | 作用 |
|---|---|
| `app/src/main/assets/webmvp/index.html` | 前端全部（HTML+CSS+JS 单文件，只 `<link>` 原型 `tokens.css`） |
| `app/src/main/java/com/melodyflow/app/glass/WebPlayerActivity.kt` | WebView 宿主 + JS Bridge |
| `app/src/main/assets/prototype/**` | 原型整包（预览用，`PrototypeWebActivity` 加载） |
| `app/src/main/java/com/melodyflow/app/glass/PrototypeWebActivity.kt` | 「原型预览」页（纯看设计稿） |

### Bridge 暴露面（`window.Native`）
```
home()          -> {loading, failed, daily[], playlists[], favoriteCount, historyCount}
favorites()     -> {loading, items[]}
history()       -> {loading, items[]}
search(q)       -> 触发；结果用 searchResult() 轮询（带 seq 防串台）
searchResult()  -> {seq, loading, items[]}
state()         -> {hasSong, playing, title, artist, pic}
playList(kind, index)   // kind: daily | favorites | history | search
toggle() / next() / prev()   // 走 MusicService 既有 ACTION_*
```

## 3. 数据安全（升级不丢数据）

- **零 schema 变更**：没动 Room 实体、没加迁移脚本。
- **零 SharedPreferences 键变更**：没改名、没清空。
- **全只读**：所有数据经既有 `MusicRepository` / `DailyRecommendCoordinator` 读取。
- **旧界面原样保留**：`GlassHomeActivity` 未动、未改启动入口（Splash 仍进 Compose 首页），
  Web 页只是并存的试验入口 → 随时回退。
- 正式切换启动入口时：`versionCode` +1 + 更新日志条目，老用户覆盖升级不会丢数据。

## 4. 还没做（按优先级）

1. **长列表虚拟化/分页**：现在 30 首一次铺；收藏 105 / 历史 200 也能扛，但千首级歌单需要分页
   （建议每页 100，滚动到底再拉）。
2. **收藏/取消收藏按钮**（列表 + dock 都没有心形）；写入仍要用 `repository.addFavorite/removeFavorite`。
3. **推荐歌单可点**：快捷卡「推荐歌单 18 张」目前只是数字，未接列表页（桥里已有 `playlists` 字段）。
4. **全屏播放页**：目前只有 dock；原型 `#playerCard` 版式还没搬。
5. 二级页（歌单详情 / 专辑 / 电台 / 设置）全部待建。
6. 视觉细节：tabbar 图标目前是 Unicode 字符，要换成原型 SVG（`#i-spark/#i-search/#i-heart/#i-clock`）。

## 5. 原型侧已按用户口径改过（改的是设计真源本体）

- 「推荐歌单」→ 区头改名 **「今日歌单」**；卡片压缩：手机档左列 104→76px、唱片 96→76、
  内边距 12→10、曲目预览 3 行（超出显示「还有 N 首」）、来源描述 1 行、
  **歌单切换胶囊从「唱片下方竖排」移到卡片底部整行横滑**（原来 3 枚竖排多吃 86px）。
- 「今日推荐」→ 只留**一张专辑卡**（封面 76 + 「为你挑选」+ 专辑名 + N 首·约 X 分钟 + 播放全部）；
  区头重复的「播放全部」已隐藏。
- 时长未知时不再显示「约 1 分钟」这种假信息（`minutesOf` 改为任一首时长缺失即返回 0）。

---

## 6. 2026-10-27 深夜补充（入口切换 + 播放页 + 胶囊底栏）

**启动入口已切到 Web**：`SplashActivity.launchMain()` 默认进 `WebPlayerActivity`。
`glass_prefs.use_web_home = false` 可回退旧 Compose 主壳（设置 → 开发者工具 → 「经典界面（旧版）」会置 false）。

**底部结构**：迷你播放器 + 三 Tab 都是**居中胶囊**（不再通栏）；
Tab 只剩 推荐 / 搜索 / 资料库；「我的」升级为**左侧抽屉**（汉堡键唤出：品牌 + 账号 + 三项计数 +
推荐/搜索/资料库 + 我喜欢/播放历史/我的歌单/设置/关于）。

**播放页**：`#player` 卡片浮层（照原型 `#playerCard`）—— grip、三列顶栏、大封面、
serif 歌名、可拖动进度条（真 seek）、上一首/播放/下一首、收藏占位、队列折叠。
过渡动画：`cardIn`（translate 22px + scale .962 → 1，340ms `cubic-bezier(.22,1,.36,1)`）、
关闭 `cardOut`（240ms）、Tab 切换 `viewIn`（220ms）。

**踩过的坑**
1. `env(safe-area-inset-*)` 在 Android WebView 恒为 0 —— 顶部让位必须由原生给根容器加
   `WindowInsets` padding，不能只写 CSS（否则汉堡键被状态栏压住）。
2. 某次 patch 误删了 `setContentView(root)` → 整页纯白（窗口底色），排查花了 3 轮。
   以后改这个 Activity 先 grep `setContentView`。
3. 首页数据原先「daily → 歌单 → 收藏 → 历史」四段**串行网络**，表现为"卡在读取数据"。
   已改成 4 路 `async` 并行；JS 侧写入改为 `setText/setHTML` 容错（节点缺失不再中断整页渲染）。
4. 首页已按用户要求**撤掉「推荐歌单/今日歌单」大卡**（该块要单独设计），
   主内容改为「今日推荐」曲目列表。

---

## 7. 播放器重设计（2026-10-28）

**交互模型**（卡片化，手势优先）
- **左右滑卡片** = 上一首 / 下一首（跟手位移 + 旋转 + 甩出动画 + 新卡从对侧滑入）；
  同时兼容系统媒体控制（MediaSession 已在 MusicService 里，通知栏/耳机键切歌后 UI 靠 600ms 轮询 state() 同步）
- **上下滑卡片** = 收起播放页（>96px 或快速甩）
- 方向判定：第一次 move 按 |dx| vs |dy| 定主轴，整段手势只走一个方向

**底部三键重排**（原来的上/下一首位置让出来做功能入口）
| 位置 | 功能 |
|---|---|
| 左 | 收藏（真 `toggleFavorite`，乐观 UI + 轮询校正） |
| 中 | 播放/暂停（72px 黑圆 + 双圈呼吸光环，播放时 halo 扩散动画） |
| 右 | 「更多」悬浮面板 |

**更多面板**（毛玻璃，底部滑入）：播放模式（顺序/随机/单曲/列表循环，走 `MusicService.setPlayMode`）、
定时关闭（取消/15/30/60 分钟，走既有 `ACTION_SET_SLEEP_TIMER`）、播放队列（最多 40 行，高亮当前曲）、歌曲信息。

**动效清单**：`pfIn`（卡片进场 translate+scale 380ms）、`pfOut`（收起 260ms）、
`flyLeft/flyRight` + `enterLeft/enterRight`（切歌横甩 300/380ms）、`artBreath`（播放时封面 6.4s 呼吸）、
`halo`（播放光环 2.8s 脉冲）、`playPop`（按键回弹）、封面弥散光（`filter: blur(58px) saturate(1.35)`，
取当前封面本身）、面板 `translateY` 滑入、tab 切换 `viewIn`。

**布局分区（无重叠）**：grip → 顶栏 → 封面（4:5 固定）→ 标题 → 歌词（3 行视窗，上下渐隐遮罩）→
进度（拖动时轨道 4→6px、滑块放大）→ 控制条。全部纵向 flex + gap，不靠 absolute 叠放。

## 8. 这一轮修掉的两个真 bug

1. **旧 bindDrag 崩溃导致整页不渲染**：重构后 `.player-card` 不复存在，
   旧手势代码 `card.addEventListener` 对 null 调用 → 抛错 → 其后所有绑定与 `refreshHome()` 都不执行，
   首页永远停在「正在读取数据…」。已删除旧手势块（player.js 接管）+ 关键绑定全部判空。
2. **每日推荐缓存命中条件过严**：原来要求 `cached.size >= 30`，候选不足时永远不命中 →
   每次启动都重算（8 次搜索网络），首屏等 1 分钟以上。改为 ≥60% 即命中。

## 9. 首页兜底（新增）

推荐算法首次生成期间，首页用**本地收藏前 30 首**兜底渲染（列表右侧标「先听这些」），
算法结果到了下一轮轮询自动覆盖 —— 用户不再需要等网络才能点歌。

## 10. 本轮未实测项（下次接手先验）

- 左右滑切歌（代码已实现，未真机验证）
- 收藏心形的真实写库（已接 `toggleFavorite`，未验证状态回写）
- 定时关闭到点是否真的停（走既有 service action，未等待触发）
