# 第 11 轮代码巡检 · 并发与线程安全专项（M 组）

> 自动化任务 `automation-1786288884230`（每小时触发，SeniorDeveloper）。
> 硬约束：**未经用户勾选编号，不得修改生产代码**。本轮代码树零变化，故只出报告、不改代码。

## 0. 执行摘要

- **本轮角度**：按「换角度原则」切入第 11 个从未审计的维度——**并发与线程安全**。前 10 轮已覆盖：缺陷(A/R)、歌词链路(C/F/G1)、架构(D)、功能对标(G)、资源/运行时(H)、冷启动/电量(J)、网络/缓存(K)、数据持久化/权限(L)。
- **代码基线**：自 `29d624e`（2026-08-10 00:49）起**零变化**，24 项未提交，169 个 Kotlin 文件 / 40,485 行（与第 9/10 轮基线一致）。
- **新发现**：M 组 4 项 —— **M1（最高）** ListeningLogger 非受管 scope、**M2（高）** SettingsActivity 裸 scope+裸 Thread、**M3（高）** SpectrumWidgetProvider AlarmManager 重复 tick（即第 8 轮 J1 未修）、**M4（低）** 广播无 goAsync。
- **信噪比**：核实 6 项「非问题」并写入报告，避免提案被当成噪音。
- **GitHub 增量**：新增 **Echo-Music（3.2k★）** 流式聚合竞品；PixelPlayer ~5.5k↑、ArchiveTune ~4.2k、Rhythm ~840（活跃）。
- **内联架构图**：见 §3 线程模型图（SVG）。

---

## 1. 代码基线快照

| 项 | 值 |
|----|----|
| 当前 commit | `29d624e`（fix: QQ音乐歌单获取 + 自动备份 + 静默恢复） |
| 未提交条目 | 24（含 agents.md、build.gradle.kts、LyricAdapter、MusicRepository、PlayerActivity、LyricFontDialog/LyricOffsetManager/LyricStyleManager 等） |
| Kotlin 文件 | 169 |
| Kotlin 行数 | 40,485 |
| 单元测试 | 1（`MusicApiParseTest`） |

> 注：`find -exec` 在本机报 `environment too large`，行数由 Python 遍历得出，与第 9/10 轮基线（170 文件 / 40,604 行）差异为测量方式所致，git 树完全一致。

---

## 2. 并发与线程安全审计（M 组）

### M1 · ListeningLogger 非受管协程作用域（最高）

**位置**：`app/src/main/java/com/melodyflow/app/service/ListeningLogger.kt:12`

```kotlin
object ListeningLogger {
    private val scope = CoroutineScope(Dispatchers.IO)   // ← 裸 scope：无 SupervisorJob、无 Job 句柄、无生命周期绑定
    fun logPlayback(...) {
        scope.launch {
            val db = MusicDatabase.getInstance(context)
            val logId = logDao.insertLog(log)             // 落库「听歌日记」
            try { /* 关联日历事件 */ } catch (_: Exception) { /* 静默 */ }
        }
    }
}
```

**风险**：
1. **缺 `SupervisorJob`**：若某次 `launch` 抛出未被内部 `try` 覆盖的异常（如 `MusicDatabase.getInstance` 初始化失败），整个单例 `scope` 被取消，**此后所有 `logPlayback` 全部静默 no-op**——「听歌日记 / 日历关联」功能悄悄停摆，且无任何日志。
2. **进程死亡丢记录**：`scope` 不绑定进程生命周期，若 OS 在 `insertLog` 执行中途回收进程（后台播放被杀），该条日记丢失，且无「重新提交」机制。
3. 同类作用域在 `MelodyFlowApp` 已有**规范实现** `appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)`（:26），本项目却未复用。

**修复（约 3 行）**：改用受管作用域，二选一：
- 复用 `MelodyFlowApp.appScope`（已是 SupervisorJob 结构），或
- 改为 `private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)` 并保留对象级生命周期（等价于 app 级）。
数据可靠性收益最高，推荐本轮优先。

### M2 · SettingsActivity 裸 scope + 裸 Thread（高）

**位置**：`app/src/main/java/com/melodyflow/app/ui/SettingsActivity.kt`

| 行 | 写法 | 问题 |
|----|------|------|
| :692 | `CoroutineScope(Dispatchers.IO).launch { updateTotalCacheSize() }` | 作用域未被任何字段持有 → **Activity 销毁后无法取消**；`withContext(Main)` 回调里写 `tvTotalCacheSize.text` 时视图可能已 detach |
| :1197 | `CoroutineScope(Dispatchers.IO).launch { updateMusicCacheSize() }` | 同上 |
| :1224 | `CoroutineScope(Dispatchers.IO).launch { clearMusicCache() }` | 同上 |
| :1207 | `Thread { Glide.clearDiskCache(); runOnUiThread { Toast... } }.start()` | 经典泄漏：用户离开设置页时 Thread 仍在跑，结束后 `runOnUiThread` 向已死 Activity 弹 Toast |

**风险**：三处裸 `CoroutineScope(Dispatchers.IO).launch` 每次调用都新建一个无法取消的作用域；`clearCache()` 的裸 `Thread` 在 Activity 销毁后继续运行并回调 UI。虽不崩溃，但属明确的线程纪律违规，且 `lifecycleScope` 已现成可用。

**修复（约 4 行）**：全部改为 `lifecycleScope.launch(Dispatchers.IO) { ... }`；`clearCache` 的磁盘清除移入 `lifecycleScope` 内，`lifecycleScope` 在 `onDestroy` 自动取消。零逻辑改动、纯纪律整改。

### M3 · SpectrumWidgetProvider AlarmManager 重复 1Hz tick（高，= 第 8 轮 J1 未修）

**位置**：`app/src/main/java/com/melodyflow/app/widget/SpectrumWidgetProvider.kt:127-149`

```kotlin
private fun scheduleTickIfNeeded(context: Context) {
    ...
    val alarm = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
    if (ids.isEmpty() || !state.isPlaying) { alarm.cancel(pi); return }
    val triggerAt = System.currentTimeMillis() + TICK_MS   // TICK_MS = 1000
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
        alarm.setAndAllowWhileIdle(AlarmManager.RTC, triggerAt, pi)   // ← 突破 Doze 的 1Hz 自续期闹钟
    }
}
```

**问题（三重）**：
1. **与 `MusicService` 内已有 1 秒循环完全重复**：`MusicService.kt:223` `handler = Handler(Looper.getMainLooper())`，`:328` `handler.postDelayed(this, 1000)`，且在循环中已调用 `notifyWidgetRefresh()`（`:86/:91/:96`）发出同一个 `ACTION_WIDGET_REFRESH` 广播。小组件的刷新本已由服务驱动，AlarmManager 段是冗余的第二条心跳。
2. **`setAndAllowWhileIdle` 突破 Doze**：用在「息屏后根本不可见」的小部件上，息屏 tick 100% 浪费电量。
3. **后台耗电被杀风险**：MIUI/华为等 ROM 易将此类自唤醒判为异常后台耗电，进而杀掉前台音乐服务，间接影响播放稳定性。

> `widgetScope`（:160 `CoroutineScope(SupervisorJob() + Dispatchers.IO)`）本身是**规范**的，问题仅在这段 AlarmManager 自续期逻辑。

**修复（净删代码）**：删除 `scheduleTickIfNeeded` 的 AlarmManager 段，改为在 `MusicService` 既有 1 秒循环里调用 `notifyWidgetRefresh()`，并用 `SCREEN_ON/OFF` 广播门控（息屏即停 tick）。预计**删除 ~20 行、零新增**，同时解决 J1。

### M4 · 广播接收器未用 `goAsync`（低，仅登记）

**位置**：全项目 `goAsync` 命中 **0 处**。

**分析**：`BroadcastReceiver.onReceive` 默认在主线程度过，耗时工作需 `goAsync()` 或立即 offload 到协程。本项目现状：
- `SpectrumWidgetProvider.onReceive`（:42-48）只做 `super.onReceive` + 读 intent extra + `refreshAll`（后者 `widgetScope.launch` 把重活 offload 到受管 IO 作用域），`onReceive` 本身**立即返回、不阻塞** → 安全。
- 其余 Receiver（如 `MusicService` 内 `AUDIO_BECOMING_NOISY`，第 2 轮 A2 已注册）均轻量。

**结论**：当前无 `goAsync` 不构成立即风险，但属「可改进项」——若未来在 `onReceive` 内新增同步 IO，应先 `goAsync()`。本轮**不展开**，仅登记备查。

### 已核实「非问题」（保持信噪比）

| 项 | 证据 | 结论 |
|----|------|------|
| MediaPlayer 回调竞态 | `playbackVersion`（:263）虽未标 `@Volatile`，但仅主线程 Looper 改写/读取；`:971/:1033/:1087` 以 `playbackVersion != versionAtStart` 校验丢弃旧版本回调 | 版本戳机制正确，**非问题**（Looper 约束下无需 volatile） |
| `@Volatile` 覆盖 | 全项目 60+ 处，含 `ListenTogetherManager` 12 个跨线程 var、`MusicService.isPlayerPrepared/lastKnownPosition`、`VideoBackgroundView` 等 | 共享可见性覆盖充分 |
| 单例 DCL | `LocalScanService/BackupManager/MusicDatabase/CacheManager/MusicRepository` 均 `synchronized + @Volatile INSTANCE` | 正确 |
| 崩溃处理器 | `MelodyFlowApp.installCrashHandler`（:94-128）子线程异常静默吞（Log.w）；logcat 实测无崩溃日志 | 刻意设计，**非问题** |
| 集合线程安全 | `albumArtCache`/`prefetchedUrls` 用 `ConcurrentHashMap`，多处 `CopyOnWriteArrayList` | 规范 |
| 受管作用域 | `appScope/serviceScope/cacheScope/moodScope/discoveryScope/widgetScope` 全部 `SupervisorJob()` 且生命周期绑定（`serviceJob` 在 `MusicService.onDestroy:500` `cancel()`） | 规范 |
| Timer/Executors 滥用 | `Timer(`/`Executors.new` 全项目 **0 命中**；sleep timer 走 AlarmManager+Handler | 无泄漏 |

---

## 3. 线程模型架构图（M 组违规点定位）

![MelodyFlow 线程/协程作用域模型](embedded-svg)

<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 680 470" font-family="Segoe UI, Helvetica, Arial, sans-serif">
  <!-- background -->
  <rect x="0" y="0" width="680" height="470" fill="#fbfcfe"/>
  <text x="24" y="32" font-size="18" font-weight="700" fill="#1a2233">MelodyFlow · 协程作用域纪律模型</text>
  <text x="24" y="52" font-size="12" fill="#6b7280">绿色 = 受管(SupervisorJob+生命周期绑定) · 红色 = 违规逃逸点(M1/M2/M3)</text>

  <!-- Process boundary -->
  <rect x="16" y="70" width="648" height="378" rx="14" fill="#ffffff" stroke="#d6dce8" stroke-width="1.5"/>

  <!-- App-level managed -->
  <rect x="40" y="92" width="180" height="58" rx="9" fill="#e8f6ee" stroke="#22a35a" stroke-width="1.5"/>
  <text x="52" y="114" font-size="13" font-weight="700" fill="#14733f">MelodyFlowApp.appScope</text>
  <text x="52" y="134" font-size="11" fill="#3f7a55">SupervisorJob + IO · 应用级</text>

  <!-- MusicService managed -->
  <rect x="40" y="170" width="180" height="92" rx="9" fill="#e8f6ee" stroke="#22a35a" stroke-width="1.5"/>
  <text x="52" y="192" font-size="13" font-weight="700" fill="#14733f">MusicService</text>
  <text x="52" y="210" font-size="11" fill="#3f7a55">serviceScope(SupervisorJob)</text>
  <text x="52" y="226" font-size="11" fill="#3f7a55">+ 1s Handler loop (L223/328)</text>
  <text x="52" y="242" font-size="11" fill="#3f7a55">→ notifyWidgetRefresh()</text>
  <text x="52" y="258" font-size="10" fill="#6b7280">onDestroy: serviceJob.cancel()</text>

  <!-- other managed scopes -->
  <rect x="40" y="282" width="180" height="120" rx="9" fill="#eaf3fb" stroke="#2f7fd6" stroke-width="1.5"/>
  <text x="52" y="304" font-size="12" font-weight="700" fill="#1f5fa8">其余受管作用域</text>
  <text x="52" y="322" font-size="11" fill="#3a6ea5">cacheScope · moodScope</text>
  <text x="52" y="338" font-size="11" fill="#3a6ea5">discoveryScope</text>
  <text x="52" y="354" font-size="11" fill="#3a6ea5">widgetScope (SupervisorJob)</text>
  <text x="52" y="370" font-size="11" fill="#3a6ea5">→ 全部正确</text>
  <text x="52" y="390" font-size="10" fill="#6b7280">对照基准：无 Timer/Executors</text>

  <!-- Offenders column header -->
  <text x="430" y="90" font-size="13" font-weight="700" fill="#b42318">违规逃逸点（待修）</text>

  <!-- M1 -->
  <rect x="320" y="100" width="320" height="70" rx="9" fill="#fdecec" stroke="#e04848" stroke-width="1.5"/>
  <text x="334" y="122" font-size="bold" font-weight="700" fill="#b42318">M1 · ListeningLogger.kt:12</text>
  <text x="334" y="140" font-size="11" fill="#a83a2c">CoroutineScope(Dispatchers.IO) 裸 scope</text>
  <text x="334" y="156" font-size="11" fill="#a83a2c">无 SupervisorJob → 异常取消整作用域</text>
  <text x="334" y="162" font-size="10" fill="#a83a2c">进程死丢日记</text>

  <!-- M2 -->
  <rect x="320" y="182" width="320" height="80" rx="9" fill="#fdecec" stroke="#e04848" stroke-width="1.5"/>
  <text x="334" y="204" font-size="13" font-weight="700" fill="#b42318">M2 · SettingsActivity.kt</text>
  <text x="334" y="222" font-size="11" fill="#a83a2c">:692 / :1197 / :1224 裸 scope.launch</text>
  <text x="334" y="238" font-size="11" fill="#a83a2c">:1207 裸 Thread{}.start()</text>
  <text x="334" y="254" font-size="10" fill="#a83a2c">→ Activity 销毁无法取消 (改 lifecycleScope)</text>

  <!-- M3 -->
  <rect x="320" y="274" width="320" height="92" rx="9" fill="#fdf3e0" stroke="#e0a030" stroke-width="1.5"/>
  <text x="334" y="296" font-size="13" font-weight="700" fill="#a86a12">M3 · SpectrumWidgetProvider.kt:145</text>
  <text x="334" y="314" font-size="11" fill="#9a6410">setAndAllowWhileIdle 1Hz AlarmManager</text>
  <text x="334" y="330" font-size="11" fill="#9a6410">突破 Doze · 与 MusicService 循环重复</text>
  <text x="334" y="346" font-size="10" fill="#9a6410">= 第8轮 J1 未修 → 净删代码修复</text>

  <!-- duplicate arrow M3 -> MusicService -->
  <path d="M320 320 C 260 320, 230 230, 222 220" fill="none" stroke="#e0a030" stroke-width="1.6" stroke-dasharray="5 4"/>
  <text x="232" y="300" font-size="10" fill="#a86a12" transform="rotate(-34 232 300)">冗余心跳</text>

  <!-- M4 note -->
  <rect x="320" y="378" width="320" height="48" rx="9" fill="#eef0f4" stroke="#9aa3b2" stroke-width="1.2"/>
  <text x="334" y="398" font-size="12" font-weight="700" fill="#5b6472">M4 · goAsync 0 命中（低）</text>
  <text x="334" y="416" font-size="10" fill="#6b7280">Receiver 均 offload 到受管 scope，当前无风险，仅登记</text>

  <!-- legend bottom -->
  <text x="24" y="466" font-size="10" fill="#9aa3b2">本轮只出报告不改代码 · 等待用户勾选 M1-M4 或历史待勾选池编号</text>
</svg>

---

## 4. GitHub 增量对标

> 规则：仅登记**有实质变化**的项目；本机实测 star 取自 GitHub / gittrend / HelloGitHub（搜索日 2026-08-09）。

| 项目 | 上一轮 | 本轮 | 变化 | 与 MelodyFlow 相关性 | 可借鉴功能 |
|------|--------|------|------|----------------------|-----------|
| **Echo-Music** (EchoMusicApp/Echo-Music) | 未登记 | **3.2k★** | **新增** | **高**——同为流式聚合（saavn/ytmusic/newpipe），定位重合 | 同步歌词、离线播放、ad-free 流媒体聚合架构 |
| PixelPlayer (theovilardo/PixelPlayer) | 6013★ | **~5.5k★** | ↑ 活跃（+32/day） | 中——本地优先/隐私，不同 niche | Chromecast 投屏、听歌统计面板、Material 3 Expressive |
| ArchiveTune (rukamori/ArchiveTune) | 4341★ | **~4.2k★** | 持平 | 中——YT Music 流媒体 | **音频归一化**、**变速/变调**、LastFM/ListenBrainz 记录、Discord Rich Presence、Android Auto |
| Rhythm (cromaguy/Rhythm) | 840★ | **~840★** | 活跃（v5.3.440, 2026-08） | 中——本地优先/隐私 | 多队列、TTML 歌词、Weblate 众译流程 |
| Metrolist / Auxio（参照） | 11.5k / 4.1k | 持平 | — | 低（YT 专属 / 本地） | — |

**可借鉴功能（仅登记，不展开新提案组，待用户决定）**：
- **音频归一化 / 变速变调**（ArchiveTune）——MelodyFlow 当前缺失的音质增强项。
- **LastFM / ListenBrainz Scrobbling**——与本项目已有的「听歌日记」天然互补。
- **Chromecast / 投屏**、**听歌统计面板**——PixelPlayer 已验证的用户价值点。

---

## 5. 推荐组合 & 跨轮次最高优先

- **本轮推荐**：`M1 + M2 + M3`（约 30 行，纯线程纪律整改，零功能回归风险；M3 实为净删代码）。
- **跨轮次三项最高优先（更新）**：**L1 · L2 · K1**（来自 L 轮持久化/权限、K 轮网络放大）。
- **本轮回填**：第 8 轮 J1 已等价于本轮 M3，合并处理。

---

## 6. 待勾选池（压缩）

累积未决编号（用户勾选任意编号即进入下一轮实现）：
`L1-L7` / `K1-K6` / `J1-J6` / `H1-H6` / `C2修复` / `R4/R6/R7` / `F3/F4` / `G0-G5` / `B/C3/D/E` / **本轮 `M1-M4`**。

---

## 7. 下一步

- **等待用户勾选编号**。用户长期未勾选时，按「换角度原则」下轮继续切未审计维度。
- **剩余未审计维度**：深色模式/字体缩放适配、多语言与文案一致性、无障碍与大字体、错误处理与用户可见反馈质量。
