# 架构与路由（ARCHITECTURE）· 给落地程序员

**唯一真源**：`prototype-v3.html` 的 `bindTriggers` / `openPage` / `closePage` / `subStack` / `APP_PAGES` / `playerOrigin`。

---

## 1. 路由机制（原型 → 真机映射）

原型用**声明式属性 + 单一容器**实现全页路由，真机建议同构：

- 入口元素带 `data-page="<key>"`（如 `data-page="favorites"`）。
- `bindTriggers(root)` 给所有 `[data-page]` 绑点击 → `openPage(APP_PAGES[key], 该元素)`。
- `APP_PAGES` 是**注册表**（第 874 行）：每个页面 = `{title, sub, icon, kind, data}`，`kind` 决定渲染函数。
- `openPage(cfg, originEl)`：算圆心 → 圆形扩散 → 按 `kind` 调 `renderSongs/renderArtists/renderPlaylists/renderHistory/renderDownloads/renderStorage/renderSources/renderText` → 推 `{cx,cy}` 入 `subStack`。

**真机建议**：
- 维护 `AppPages` 注册表（Map<String, PageSpec>），`kind` → 对应 Fragment/RecyclerView Adapter。
- 单一二级容器（如 `SubPageFragment` 或 `SecondaryActivity` + 返回栈），避免每页一个 Activity 爆炸。
- 入口 View 设 `tag`/`transitionName` = pageKey，点击触发 `LgaTransitionController.launch(view)`。

## 2. 状态

| 状态 | 原型 | 真机建议 |
|------|------|----------|
| `subStack` | 二级/三级页圆心栈 `[]` | `FragmentManager` back stack 或自定义 `ArrayDeque<PageState>` |
| `playerOrigin` | 播放器进入圆心 `{cx,cy}` | `PlayerEntryState`（封面 View 引用/坐标） |
| `miniPlayer` 当前曲 | 静态示例 | `PlaybackService` 当前 `MediaItem` |

## 3. 多层钻取（关键）

- 二级页内容里的元素（如艺人头像、歌单格）也是 `originEl`，点击 → `openSongsDetail(title, sub, songs, cell)` → 再 `openPage`（三级），`subStack` 再入栈。
- 关闭按栈出：`closePage()` 弹栈顶圆心 → 反向收敛（A4）。
- **播放器作为顶层覆盖**：从二级页点歌 → `openPlayer(cover)`（A5），`playerOrigin`=该歌封面；关闭播放器（A6）回到二级页（二级页未出栈，仅被盖住）。

## 4. 真机工程现状（可复用基础设施）

包名 `com.melodyflow.app`；启动器 `SplashActivity`；`PlayerActivity` singleTop + `exported=false`（不可 `am start` 直接拉起）。

| 现有能力 | 位置 | 本设计如何复用 |
|----------|------|----------------|
| 圆形扩散转场 | `ui/anim/LgaTransitionController`：`playEnterReveal` / `playExitReveal` + `spawnRipple`(2 圈半透明白环, 640ms emphasized) | A1/A3/A5 进入、A4/A6 关闭直接复用 |
| 系统动效开关解耦 | `LgaMotion.reducedMotion()` | 已与 `ANIMATOR_DURATION_SCALE` 解耦（验收仍需 scale=1） |
| 频谱律动 | `BeatAnalyzer` 绑 `MediaPlayer.Visualizer(sessionId)`（无 RECORD_AUDIO）→ FFT 28 频段 → `LgaEqBarsView`(40 根) | A12 直接复用 |
| 背景系统 | `BackgroundManager`：两色 LEFT_RIGHT 渐变 + 自定义图片 + `BACKGROUND_CHANGED` 广播 + `TextColorHelper` 对比度 | 需扩展**三停 180deg**；`SharedPreferences` 改存 preset id；播放器排除 |
| 音源聚合 | `MusicSource.SEALED_SOURCES` 集合开关（NETEASE/QQ/KUGOU） | A11 音源 toggle 直接复用 |
| 全列表转场补齐 | `SongAdapter.onItemViewClick` 传 cover → `LgaTransitionController.launch(coverView)` | 各列表入口接此，圆心=封面 |

## 5. 建议落地模块划分

```
app/
  ui/
    splash/ SplashActivity
    home/    HomeFragment (+ 扇形 FanAdapter, 视差 StackAdapter)
    search/  SearchFragment
    library/ LibraryFragment (9 入口瓷砖)
    settings/SettingsFragment (+ BgSwatchAdapter)
    subpage/ SecondaryFragment (kind 分派渲染)
    player/  PlayerActivity (视频背景)
    anim/    LgaTransitionController / LgaMotion / LgaEqBarsView
  data/
    AppPages.kt (注册表, 同 APP_PAGES)
    MusicSource.kt (SEALED_SOURCES)
    BackgroundManager.kt (扩展三停渐变)
  res/ values/ (colors/themes/dimens 同 03-TOKENS.md)
```

## 6. 红线复核（落地必须守住）

1. 粉金渐变是**软件整体背景**，主屏与二级页根布局透明吃 `--app-bg`；播放器是**视频背景**，不套渐变。
2. 白玻璃卡浮在暖/冷渐变上，禁用纯白 Activity 根。
3. 不点名具体平台(网易云/QQ/酷狗)于对外文案，统称「音乐平台/开放音源」；音源开关仅聚合，不宣称破解 VIP。
4. 每个入口都有真实二级页；二级页（艺人等）有专属布局。
5. 焦点放大 A8、扇形 A9 是用户明确点名的设计，须还原。
6. 验证前 `adb shell settings put global animator_duration_scale 1`。
