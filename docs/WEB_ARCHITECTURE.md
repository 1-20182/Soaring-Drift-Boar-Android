# Web 前端架构与入口规则（2026-10-28）

> 背景：Web 前端上线后，旧 Compose 界面仍散落在若干入口里（新手引导、通知栏点回 App、桌面 alias、深链），
> 导致过「用户莫名其妙回到旧界面」的严重回退 bug。本文件是这条链路的**唯一权威说明**，
> 改动入口或新增页面时必须对照检查。

## 1. 入口：唯一，且只有一个写法

```
桌面图标 / 通知 / 引导完成 / 深链
        ↓
SplashActivity（开屏）  ──►  WebEntry.homeIntent(this, from)
        ↓
glass.WebPlayerActivity（WebView 承载 index.html）
```

- **`WebEntry`**（`app/src/main/java/com/melodyflow/app/glass/WebEntry.kt`）是全局唯一入口工具。
  任何「回 App / 进首页」的意图都必须走 `WebEntry.home(ctx, from)`，**禁止**再直接 `Intent(ctx, XxxActivity::class.java)`。
- `from` 参数只用于日志排查（`splash` / `onboarding` / `notification` / `legacy-guard` …），
  出问题时 `adb logcat -s WebEntry GlassHome PlayerActivity` 一眼能看出是谁把用户带进来的。

### 已改造的入口清单

| 入口 | 文件 | 改造前 | 现在 |
|---|---|---|---|
| 冷启动 | `ui/SplashActivity.kt` | `use_web_home` 开关，可切回旧壳 | 恒定 `WebEntry`，开关已删 |
| 新手引导完成 | `ui/onboarding/OnboardingActivity.kt` | 写死 `GlassHomeActivity`（**回退 bug 主因**） | `WebEntry` |
| 通知栏 / 媒体会话点回 App | `service/MusicService.kt#homePendingIntent` | 写死 `glass.GlassHomeActivity`（**第二主因**） | `glass.WebPlayerActivity` |
| 设置里的「经典界面（旧版）」 | `glass/GlassSettingsScreens.kt` | 手动把开关置 false | 入口已删除 |

## 2. 旧界面：保险丝 + 不导出

旧 Compose 界面（`glass.GlassHomeActivity` / `ui.PlayerActivity`）**不再是任何入口的目标**，
但仍保留代码（数据安全第一，删代码单独一轮做）。保护措施是双层的：

1. **`onCreate` 保险丝**：`if (WebEntry.shouldRedirect()) { startActivity(WebEntry...); finish(); return }`
   —— 任何遗漏入口把用户拉起来，都会在 200ms 内被弹回 Web。
2. **Manifest 不导出**：`android:exported="false"`，外部 App / 深链 / 桌面快捷方式无法启动它。

调试时才需要放行旧界面：`WebEntry.allowLegacy = true`（默认 false，且没有任何 UI 会去改它）。

## 3. 前端（assets/webmvp）

| 文件 | 职责 |
|---|---|
| `index.html` | 结构 + 内联样式 + 主脚本（首页/搜索/资料库/歌单/设置/关于、桥接调用） |
| `player.css` | 播放页专用样式（液态玻璃、卡片、轮盘） |
| `player.js` | 播放页交互（手势切歌、轮盘、面板、动效）—— **已内联进 index.html** |

> ⚠️ `player.js` 之所以内联：`file://` 协议下 `<script src>` 曾出现加载失败，
> 表现为「点『更多』完全没反应」，排查了两轮才定位。**以后不要改回外链脚本**。
> `player.css` 外链是可靠的（样式一直正常），可以继续用。

### 3.1 与原生通信（`Native` 桥）

| 方法 | 方向 | 说明 |
|---|---|---|
| `home()` / `favorites()` / `history()` / `searchResult()` / `profile()` | JS 轮询拉取 | 返回 JSON 字符串；`loading` 字段表示是否就绪 |
| `state()` | JS 轮询（600ms） | 播放态：hasSong/playing/title/artist/pic/position/duration/mode/favorite/id |
| `lyrics()` | JS 轮询 | 当前曲 LRC 原文 |
| `playSong(songId)` | JS 调用 | **列表点击必须用它**（按 id 反查队列，索引会错位） |
| `playList(kind, index)` | JS 调用 | 仅在「播放全部」这类确定的整表场景用 |
| `toggleFavorite(songId)` | JS 调用 | 乐观 UI + 下一轮轮询校正 |
| `cyclePlayMode()` / `sleepTimer(min)` | JS 调用 | 立即 `publishState()` 回推，避免状态不同步 |
| `openRecognizer()` / `openLogin(kind)` | JS 调用 | 打开识曲 / 登录 |
| `myPlaylists()` / `openMyPlaylist(i)` / `myPlaylistTracksResult()` | JS 轮询 | 我的歌单 |

### 3.2 硬规则（踩过的坑）

1. **顶部让位**：Android WebView 的 `env(safe-area-inset-*)` 恒为 0，靠 CSS 让开状态栏无效。
   由原生给根容器加 `WindowInsets` padding（`WebPlayerActivity` 里），WebView 视口整体下移。
2. **列表点击用 `playSong(songId)`**，不要用索引：首页兜底列表是「历史减去收藏」的子集，索引必然错位。
3. **`setHTML` 有内容去重**：轮询每 600ms 都会渲染一次，重写 innerHTML 会让进场动画无限重播。
4. **轮盘定位**：整环居中 + 一个 `transform` 平移（`openWheel` 里），不要用逐钮三角函数 —— 试过，会在角落被屏幕裁剪。
5. **滚动锁**：播放页 / 抽屉打开时加 `body.pf-lock` / `body.drawer-lock`。
6. **播放页开关有令牌**（`playerToken`）：关闭动画 260ms 后无条件 `hidden` 会导致「关掉立刻再点开被吃掉」。

## 4. 数据安全边界（不可破）

- 零 DB schema 变更、零 SharedPreferences key 变更；
- 所有读操作走既有 `MusicRepository` / Room DAO；
- 推荐算法改动只影响排序/召回，不改表结构（`getCompletionWeightedTopArtists` 是纯查询）。

## 5. 后续待办

- [ ] 删除旧 Compose 界面（`glass/GlassHomeActivity` + `glass/*Screen.kt` + 相关布局），删除前先跑全量单测 + 真机全流程；
- [ ] 旧 `.player-*` CSS 残留清理；
- [ ] 搜索页 / 资料库接上统一的动效规范。
