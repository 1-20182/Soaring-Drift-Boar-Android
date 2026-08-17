# 验收报告：J2 · K3 · C2 修复（2026-08-10 「依次进行」）

> 用户回复「依次进行」→ 按顺序落实上一轮建议组合 **J2 → K3 → C2 修复**。
> 核实结论：**三项均已被并行自动化轮次完整落地并验证，本轮无需重复实现**。当前工作区 `assembleDebug` 编译通过。

---

## 一、J2　MediaPlayer 锁屏 WakeLock（✅ 已落地，第 17 轮实现 + 真机验证）

文件：`MusicService.kt`

| 证据 | 位置 |
|---|---|
| `MediaPlayer.setWakeMode(applicationContext, PowerManager.PARTIAL_WAKE_LOCK)`（try-catch 包裹） | :1045 |
| `updateWifiLock(hold)` 收口——所有播放状态变更汇聚到 `notifyPlayStateChanged` 后调用 | :94 / :98-121 |
| `wifiLock: WifiManager.WifiLock?` 声明 | :264 |
| `@Volatile currentPlayingPath`（供判断是否在线流） | :267 / :1237 |
| onDestroy 兜底释放双锁 | :593-599 |

真机验证（第 17 轮，设备 120332d0 / Android 15）：锁屏 15 秒后 `dumpsys power` 仍见 `PARTIAL_WAKE_LOCK 'android.media.MediaPlayer'` hold、`dumpsys wifi` 见 `WifiLock{MelodyFlow:playback type=4}`（`WIFI_MODE_FULL_LOW_LATENCY`）；force-stop 后两锁均释放。✅

## 二、K3　OkHttpClient 连接池碎片化（✅ 已落地，第 16 轮实现）

文件：`ListenTogetherManager.kt`

- 原问题：`connectToHost`(:282) / `connectSupabaseWebSocket`(:526) 每次连接/重连都 `new OkHttpClient.Builder()` → 各自独立 ConnectionPool + Dispatcher，重连堆积连接池。
- 修复：提升为 lazy 单例字段——`guestHttpClient`（ping 15s，:154）与 `supabaseHttpClient`（ping 30s，:159），保留原 pingInterval 差异，使用点 :296 / :539。

## 三、C2 修复　纯音乐占位误判（✅ 已落地）

文件：`MusicRepository.kt`

- 问题（第 5 轮真机回归实证）：网易云无词曲返回「纯音乐，请欣赏」占位（**带时间戳**，结构同正常 LRC），被 `getLyrics` 当成有效歌词提前 return，**LRCLIB 兜底永不到达**（穷举 13 曲风 100+ 首 0 首命中兜底）。
- 修复：`isInstrumentalPlaceholder()`（:1262）判定 + **4 处拦截**：
  - existingLrc 缓存入口（:1057）——占位歌词不再被缓存短路
  - QQ 镜像站歌词（:1083）
  - meting 主源结果（:1114）
  - R1 跨源回退结果（:1142）——跨源同样可能返回占位
- 防误杀策略：去掉时间戳后的非空行 ≤3 行 **且** 每行命中占位关键词（纯音乐/请欣赏/instrumental/纯音）才算占位；正常歌词几十行绝不可能误判。
- 依赖完整：`TIMESTAMP_TAG_REGEX = Regex("\\[[^\\]]*\\]")`（:455）已定义。

识别为占位后继续走 R1 跨源 → LRCLIB 兜底；与 K1 负缓存（第 13 轮）协同：占位返回 null → `putMissing` 负缓存 10 分钟 → 过期后重新全链兜底。

---

## 四、验证

- `./gradlew.bat :app:assembleDebug` → **BUILD SUCCESSFUL**（首次 FAILED 为并行 gradle daemon 瞬态；`compileDebugKotlin` 零错误，重跑全 UP-TO-DATE 绿）。
- 当前工作区含并行会话全部改动（M/L/K/H/A/R/F/J 各组），编译整体健康。

## 五、待办池（等授权，按跨轮次优先序）

1. **K5**（Glide 引了 ksp compiler 却无 `AppGlideModule`，编译空转）
2. **G1**（网易云 `yv=-1` 取 YRC 激活逐字歌词，渲染层已就绪，零渲染改动）
3. H5/H6（personas 死资源 1.55MB + release `isShrinkResources`）
4. J4/J6（首页首帧过重 / CacheManager 主线程 mkdirs）
5. F3 手动歌词匹配（M）· G0-G5 其余 · R7 拆提交（git 操作）· B/C3/D/E
