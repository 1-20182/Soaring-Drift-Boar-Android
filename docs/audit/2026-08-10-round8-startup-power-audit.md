# 第 8 轮巡检：冷启动链路 / 主线程 ANR / 后台唤醒与电量

- 时间：2026-08-10 03:38–04:0x
- 代码状态：仍在 `29d624e`，工作区 24 项未提交，169 文件 / 40,485 行 —— **与第 6/7 轮完全一致，用户未勾选编号**
- 本轮策略：按「换角度原则」，切入前 7 轮从未审计的维度 —— **冷启动耗时、主线程阻塞、后台唤醒与电量**
- 本轮编号用 **J 组**（跳过 I，避免与数字 1 混淆）
- 本轮**未修改任何生产代码**

---

## 一、真机实测数据（设备 120332d0 / Android 15）

### 1.1 冷启动耗时

`am force-stop` + `am start -W -S -n com.melodyflow.app/.ui.SplashActivity`，连续三次：

| 轮次 | LaunchState | TotalTime | WaitTime |
|------|-------------|-----------|----------|
| 1 | COLD | 2421 ms | 2443 ms |
| 2 | COLD | 2378 ms | 2389 ms |
| 3 | COLD | 2353 ms | 2373 ms |

系统侧确认：`ActivityTaskManager: Displayed com.melodyflow.app/.ui.MainActivity for user 0: +2s408ms`

> **重要前提**：设备上安装的是 **DEBUGGABLE 构建**（`dumpsys package` → `flags=[ DEBUGGABLE HAS_CODE ]`，logcat 有 `Late-enabling -Xcheck:jni`）。debug 包关闭了部分 ART 优化，release 会明显更快。**因此 2.4 s 这个绝对值不能直接当作发版指标**，本轮真正有价值的是下面的**耗时结构占比**。

### 1.2 耗时结构拆解

用应用自身 `Log.i("MelodyFlow", ...)` 打点 + 系统 `Displayed` 卡点：

| 阶段 | 时间戳 | 耗时 |
|------|--------|------|
| 进程创建 `Start proc` | 57.714 | — |
| `Application.onCreate` 开始 | 57.945 | |
| `MusicRepository 初始化完成` | 57.997 | 52 ms |
| `Auth managers 初始化完成` | 57.999 | 2 ms |
| `Application.onCreate` 结束 | 58.004 | **合计 59 ms** |
| MainActivity 首帧 `reportNextDraw` | 59.846 | |
| `Displayed MainActivity` | 00.101 | **约 1.85 s** |

**结论：`Application.onCreate` 只占 59 ms，完全不是瓶颈。瓶颈在 MainActivity 首帧。**

### 1.3 首帧卡顿证据

```
I/HWUI: Davey! duration=1634ms; PerformTraversalsStart=569361249400038,
        DrawStart=569362426093788
I/Choreographer: Skipped 129 frames! The application may be doing too much work on its main thread.
I/HWUI: Davey! duration=1614ms
I/Choreographer: Skipped 43 frames!
I/HWUI: Davey! duration=1031ms / 896ms / 765ms
```

`DrawStart − PerformTraversalsStart = 1,176,694 µs` → **单帧内 measure/layout 阶段独占约 1.18 s**，draw 还没开始。

关键理解：ViewPager2 在自己的 layout pass 里创建并附加 Fragment，所以这 1.18 s **不只是纯布局测量**，而是包含了 `HomeFragmentV3` 的 inflate + `onViewCreated` 整条链（10 个 `setup*` 方法同步执行）。

---

## 二、本轮发现（J 组，6 项）

### J1 · 小部件 1 Hz AlarmManager 自唤醒循环，且与服务端已有循环完全重复（电量，**本轮最高**）

**证据**：`widget/SpectrumWidgetProvider.kt:127-149`，`TICK_MS = 1000L`

```kotlin
private fun scheduleTickIfNeeded(context: Context) {
    ...
    val triggerAt = System.currentTimeMillis() + TICK_MS   // 1 秒
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
        alarm.setAndAllowWhileIdle(AlarmManager.RTC, triggerAt, pi)   // 显式请求突破 Doze
    }
}
```

播放中且桌面存在小部件时，这是一条**自我续期的 1 Hz 系统闹钟循环**。每一次 tick 的成本：AlarmManager 触发 → system_server 派发广播 → 唤起应用进程 → `readState`（SharedPreferences 读）→ 渲染频谱 Bitmap → `RemoteViews` 跨进程序列化回 system_server。

**三重问题**：

1. **与已有循环重复**。`MusicService.kt:303-329` 已经有一个**进程内 1 秒 Handler 循环** `updateProgressRunnable`；`MusicService.kt:96-112` 已经有 `notifyWidgetRefresh()`，发的就是小部件闹钟触发的**同一个** `ACTION_WIDGET_REFRESH` 广播。也就是说播放时两条 1 Hz 循环在并行做同一件事。
2. **`setAndAllowWhileIdle` 语义错配**。这个 API 的用途是「即使在 Doze 也必须准时送达」，用在一个**息屏时根本不可见**的桌面小部件上完全不成立。息屏期间的每一次 tick 都是 100% 纯浪费。
3. **OEM 后台耗电判定**。MIUI / 华为的后台耗电统计对高频 alarm 极其敏感，容易被标记「后台异常耗电」进而限制甚至杀掉播放服务 —— 对音乐播放器是致命的。

**修复**（净删代码，不新增依赖）：删掉 `scheduleTickIfNeeded` 里的 AlarmManager 整段，改为在 `MusicService.updateProgressRunnable` 的既有 1 秒循环里调用 `notifyWidgetRefresh()`（可加节流，如 2 秒一次）；再用 `ACTION_SCREEN_ON/OFF` 门控，息屏直接停推。

**成本**：低。约 −25 行 / +8 行，无新依赖。

---

### J2 · `MediaPlayer` 从未调用 `setWakeMode`，也没有 WifiLock（播放稳定性 + 电量，**高**）

**证据**：全项目 grep

- `WAKE_LOCK` 权限已在 `AndroidManifest.xml:12` 声明
- `setWakeMode` / `WakeLock` / `WifiLock` 在 `app/src/main/java` 下 **零命中**
- 播放器是 `android.media.MediaPlayer`（`MusicService.kt:16,221,968`），不是 ExoPlayer/Media3

**影响**：

- 前台服务只保证进程不被回收，**不保证 CPU 不进入深睡**。Android 官方对 `MediaPlayer` 的明确要求就是调用 `setWakeMode(context, PowerManager.PARTIAL_WAKE_LOCK)`，否则息屏后播放可能卡顿、断续甚至停止。
- 本项目是**在线流播放为主**。息屏后 Wi-Fi 进入省电轮询会造成缓冲欠载。`ACCESS_WIFI_STATE` 权限也已声明，但没有配套的 `WifiManager.WifiLock`（`WIFI_MODE_FULL_LOW_LATENCY`）。
- 顺带：`WAKE_LOCK` 是声明了却零使用的权限，属于权限面暴露 + 审核异味。

**修复**：`MediaPlayer` 创建处（`MusicService.kt:968` 的 `MediaPlayer().apply{}`）加一行 `setWakeMode(applicationContext, PowerManager.PARTIAL_WAKE_LOCK)`；再加一个跟随播放状态 acquire/release 的 `WifiLock`。

**成本**：极低。约 +10 行。属于「三行代码换锁屏播放可靠性」。

---

### J3 · 完全没有 Baseline Profile（启动，中高）

**证据**：

- `app/build.gradle.kts` 中 `baselineProfile` / `androidx.profileinstaller` / `androidx.startup` **零命中**
- `app-debug.apk` 内 `assets/dexopt/baseline.prof` **不存在**

**影响**：没有基线配置文件时，首次冷启动路径上的所有代码都要走解释执行 + JIT。对一个 40k 行、大量 Material 组件与 ConstraintLayout 的应用，Baseline Profile 通常能把冷启动砍掉 20%–40%，而且**只改构建配置，不改一行业务代码**。这是当前投入产出比最高的启动优化。

**成本**：中。加 `androidx.profileinstaller` 依赖 + 一个 baseline profile 模块（或先手写 `baseline-prof.txt` 覆盖启动类）。

---

### J4 · 首页首帧过重（启动，中）

**证据**：

- `fragment_home_v3.xml`：922 行 / **80 个元素 / 最大嵌套深度 9**，根是 `SwipeRefreshLayout > NestedScrollView`（滚动容器内所有子项首帧一次性 measure，无懒加载），含 5 个 `ConstraintLayout`、9 个 `MaterialCardView`、24 个 `MaterialTextView`
- **`include` 0 个、`ViewStub` 0 个** —— 首屏之外的模块没有任何延迟膨胀手段
- `HomeFragmentV3.kt:83-108`：`onViewCreated` 里同步串行执行 `updateGreeting / setupChips / setupSwipeRefresh / setupRecyclerViews / setupDiscView / setupMosaicClicks / setupSoundTrailCard / setupMarqueeFeedback / observeViewModel / observeRecentPlayed`，随后立刻 `viewModel.loadCharts()` + `loadRadio()` + `initHomeBeatAnalyzer()`

已核实**不是**问题的点（避免误导）：`offscreenPageLimit` 是 `OFFSCREEN_PAGE_LIMIT_DEFAULT`，只创建当前页，没有三个 Fragment 一起建；`BackgroundManager` 的自定义背景图解码走的是独立线程，没占主线程。

**修复方向**：首屏之外的卡片（声音轨迹、马赛克、心情电台等）改 `ViewStub` 延迟膨胀；`setupDiscView` / `initHomeBeatAnalyzer` 挪到 `view.post{}` 或 `doOnPreDraw` 之后；`loadCharts/loadRadio` 延到首帧之后再发起。

**成本**：中。需要逐块判定首屏可见性，建议单独一轮做。

---

### J5 · 每次冷启动都弹「求 Star」弹窗，且启动弹窗链最多 4 个窗口竞争（体验，中低）

**证据**：`MainActivity.kt:460-474`

```kotlin
val frequency = prefs.getString("promote_frequency", "every_time") ?: "every_time"
```

默认值就是 `every_time` —— **每一次冷启动都会弹**一条「呜…人家给你唱了好多歌，可是连一个小星星都没有…」的求 Star 弹窗。

同时 `onCreate:268-276` 顺序触发了四条独立的弹窗/跳转链：`checkStoragePermission()`（AlertDialog）→ `checkAndShowInfoDialog()`（startActivity 到 InfoDialogActivity）→ `checkAndShowOnboarding()`（Overlay）→ `checkForUpdateOnLaunch()`（异步回来还会弹）→ `showPromoteDialog()`。代码注释里已经写了「同时弹多个窗口叠加 fragment 切换会触发 ANR」，说明这条链踩过坑，但目前只是靠执行顺序错开，没有统一的弹窗队列。

**修复**：默认值从 `every_time` 改 `daily`（甚至 `weekly`）；把五条链收进一个串行弹窗队列，前一个 dismiss 后再取下一个。

**成本**：改默认值极低（1 行）；弹窗队列中等。

---

### J6 · `Application.onCreate` 主线程对外置存储 `mkdirs` ×3（启动，低）

**证据**：`CacheManager.kt:83-86`，经由 `MelodyFlowApp.onCreate` → `repository`（lazy 立即触发）→ `CacheManager.getInstance` 同步执行：

```kotlin
init {
    cacheDir.mkdirs()      // /sdcard/悠音流/cache/music
    picCacheDir.mkdirs()   // /sdcard/悠音流/cache/pic
    lrcCacheDir.mkdirs()   // /sdcard/悠音流/cache/lrc
    ...
    val prefs = appContext.getSharedPreferences("melodyflow_cache", 0)  // 同步加载 XML
}
```

外置存储走 FUSE/sdcardfs，`mkdirs` 比内部存储慢一个量级。同一路径的缓存迁移（`migrateFromInternalCache`）**已经正确地放在 `cacheScope.launch` 里了**，唯独这三个 `mkdirs` 留在主线程。

**实测影响有限**（整个 `Application.onCreate` 才 59 ms），所以定级为低。但这是能顺手消除的主线程 I/O，改成懒建目录或挪进 `cacheScope` 即可。

顺带记录：全项目 `getSharedPreferences` 有 62 个调用点、8 个不同的 prefs 文件名，其中 `"MelodyFlow"` 一个文件被 29 处引用。首次访问每个文件都会同步解析 XML。当前规模下不构成瓶颈，仅登记。

---

## 三、优先级建议

| 顺序 | 编号 | 理由 | 成本 |
|------|------|------|------|
| 1 | **J2** | 用户可感知的锁屏断流/卡顿，约 10 行代码 | 极低 |
| 2 | **J1** | 电量 + OEM 杀后台风险，且是**净删代码**（与服务端循环重复） | 低 |
| 3 | **H2**（第 7 轮） | 仍是唯一的崩溃级问题：打开设置页解码约 197 MB 位图 | 低 |
| 4 | **J5** | 一行默认值消除「每次启动被乞讨」的观感 | 极低 |
| 5 | **J3** | 启动收益最大且零业务代码改动 | 中 |
| 6 | **J4 / J6** | 启动细化，建议单开一轮 | 中 |

**推荐本轮组合：`J2 + J1 + J5`**（三项互不冲突，全部是小改动，合计约 40 行，直接命中「锁屏断流 / 后台耗电 / 启动骚扰」三个用户可感知面），有余力再加第 7 轮的 `H2`。

---

## 四、待勾选池（压缩登记）

`J1-J6`（本轮）、`H1-H6`（资源与运行时）、`C2修复`、`R4 R6 R7`、`F3 F4`、`G0-G5`、第 1 轮 `B / C3 / D / E` 各组。

---

## 五、GitHub 增量对标

按 `android music player language:Kotlin pushed:>=2026-07-25` 排序，本轮榜单相对第 7 轮**无实质变化**：

| ★ | 仓库 | 备注 |
|---|------|------|
| 6011 | `PixelPlayerHQ/PixelPlayer` | 第 7 轮已登记 |
| 5238 | `RetroMusicPlayer/RetroMusicPlayer` | 已知 |
| **4341** | **`rukamori/ArchiveTune`** | **本轮新登记**：本地文件 + YouTube 多源，与本项目多源聚合定位有重合，可作参照 |
| 4125 | `OxygenCobalt/Auxio` | 已知 |
| 2736 | `cwuom/NeriPlayer` | 既定首选对标 |
| 2203 | `FoedusProgramme/Gramophone` | media3 范本 |

仅登记，本轮不展开功能提案 —— 本轮已有 6 项技术债待决，再叠功能提案只会稀释决策。

---

## 六、方法论沉淀（供后续复用）

1. **冷启动分段测量三件套**（无需改代码）：
   - `am start -W -S` 取 `TotalTime`（跑 3 次取中位）
   - logcat 过滤应用自身 `Log.i` 打点，算 `Application.onCreate` 净耗时
   - 抓 `Davey! duration=` 里的 `DrawStart − PerformTraversalsStart`，直接得到 measure/layout 占比
2. **务必先确认包是不是 debuggable**（`dumpsys package | grep flags`）。debug 包的启动绝对值没有发版参考价值，但**耗时结构占比仍然有效**。
3. `find -exec` 在本机报 `environment too large`，统计一律走 Python `os.walk`（沿用第 3 轮教训）。
4. 「换角度原则」再次验证有效：同一份代码在第 8 轮仍能挖出 2 项高价值问题，靠的是换维度而不是重读。**已用维度**：缺陷扫描(A/R)、歌词链路(C/F/G1)、架构(D)、功能对标(G2-G5)、资源与运行时开销(H)、**启动与电量(J)**。**未用维度**：网络请求次数与缓存命中率、无障碍（本轮顺手测得 contentDescription 覆盖 101/119，尚可，不单独立项）、深色模式/字体缩放适配、数据库索引与查询计划。
