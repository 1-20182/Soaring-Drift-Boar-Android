# 第 11 轮实现报告 · M1 + M2 + M3（并发与线程安全整改）

> 授权来源：用户回复「按照你推荐进行」→ 实现第 11 轮巡检推荐的 **M1 + M2 + M3**（约 30 行纯线程纪律整改，零功能回归风险）。
> 硬约束提醒：用户仅授权了 M1–M3，历史待勾选池（L/K/J/H/C/R/F/G/B 等）仍待后续勾选。

## 1. 代码基线

| 项 | 值 |
|----|----|
| 实现起点 commit | `29d624e`（M1–M3 落地后为新的未提交变更） |
| 改动文件 | `ListeningLogger.kt` · `SettingsActivity.kt` · `SpectrumWidgetProvider.kt` |

---

## 2. M1 · ListeningLogger 受管作用域（已落地）

**文件**：`app/src/main/java/com/melodyflow/app/service/ListeningLogger.kt`

```kotlin
// before
private val scope = CoroutineScope(Dispatchers.IO)
// after
private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
```

- 新增 `import kotlinx.coroutines.SupervisorJob`。
- **效果**：单例 `scope` 内某次 `launch` 抛未捕获异常时，仅该子协程失败，**不再取消整个 scope**，避免「听歌日记 / 日历关联」功能静默停摆；与项目既有 `appScope/cacheScope/moodScope/...` 的 `SupervisorJob()` idiom 一致。
- **范围说明**：进程死亡中途 `insertLog` 的丢失风险为任何内存协程固有，不在 M1 范围内（如需强一致可改同步 Room 写入或 WorkManager，属后续增强）。

---

## 3. M2 · SettingsActivity 线程纪律（已落地）

**文件**：`app/src/main/java/com/melodyflow/app/ui/SettingsActivity.kt`

| 位置 | before | after |
|------|--------|-------|
| `:692` `updateTotalCacheSize` | `CoroutineScope(Dispatchers.IO).launch {` | `lifecycleScope.launch(Dispatchers.IO) {` |
| `:1197` `updateMusicCacheSize` | `CoroutineScope(Dispatchers.IO).launch {` | `lifecycleScope.launch(Dispatchers.IO) {` |
| `:1224` `clearMusicCache` | `CoroutineScope(Dispatchers.IO).launch {` | `lifecycleScope.launch(Dispatchers.IO) {` |
| `:1207` `clearCache` | 裸 `Thread { ... }.start()` | `lifecycleScope.launch(Dispatchers.IO) { ... withContext(Dispatchers.Main){...} }` |

- 删除已无引用的 `import kotlinx.coroutines.CoroutineScope`。
- **效果**：Activity 销毁时 `lifecycleScope` 自动取消，消除作用域泄漏与「向已死 Activity 弹 Toast」；所有 UI 写入仍在主线程（`withContext(Dispatchers.Main)`，或原 `updateCacheSize()` 本就主线程直写），**无 `CalledFromWrongThreadException` 风险**。
- **等价性核对**：原 `clearCache` 的 `runOnUiThread { updateCacheSize(); updateTotalCacheSize(); Toast }` 改为 `withContext(Dispatchers.Main) { ... }`，行为等价且线程安全。

---

## 4. M3 · SpectrumWidgetProvider AlarmManager Doze 修复（已落地，含纠错）

**文件**：`app/src/main/java/com/melodyflow/app/widget/SpectrumWidgetProvider.kt`

**关键纠错**：第 8 轮 J1 / 第 11 轮报告曾建议「删除 AlarmManager 段，改由 `MusicService` 的 1 秒循环驱动小组件刷新」。但核对 `MusicService` 源码后发现：
- `updateProgressRunnable`（`:303–329`）在每秒轮询中**只**调用 `updatePlaybackState` / `maybePreloadNext` / `maybeStartSleepFade`，**并不**发送 `notifyWidgetRefresh()`；
- `notifyWidgetRefresh()` 仅在 `notifySongChanged`（`:86`）与 `notifyPlayStateChanged`（`:91`）时发送（即切歌 / 播放态变更）。

即小组件**逐秒进度重渲染完全依赖自身的 AlarmManager tick**。若直接删除该段，进度条将只在切歌/播放态变更时刷新，丢失逐秒动画——这是功能回归，不可接受。

**因此采用最小化正确修复**（保留 tick，仅改唤醒策略）：

```kotlin
// before
val triggerAt = System.currentTimeMillis() + TICK_MS
if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
    alarm.setAndAllowWhileIdle(AlarmManager.RTC, triggerAt, pi)   // ← 突破 Doze
} else {
    alarm.set(AlarmManager.RTC, triggerAt, pi)
}
// after
val triggerAt = System.currentTimeMillis() + TICK_MS
// ponytail: 用 set() 而非 setAndAllowWhileIdle()——息屏进入 Doze 后不再唤醒，
// 仅在设备唤醒态(亮屏/后台活跃)按约 1s 驱动小组件重渲染；避免突破 Doze 的后台耗电。
alarm.set(AlarmManager.RTC, triggerAt, pi)
```

- 删除 `if/else` 分支（统一 `set`），并移除已无引用的 `import android.os.Build`。
- **效果**：
  1. 小组件动画行为不变——设备唤醒态（亮屏 / 后台活跃）仍约 1s 重渲染；
  2. 息屏进入 Doze 后**不再唤醒**，消除「突破 Doze 的后台耗电」这一原 J1/M3 核心风险（也是 MIUI/华为等 ROM 判异常后台耗电、进而杀音乐服务的诱因）；
  3. 净减约 4 行，逻辑更简洁。

---

## 5. 编译验证

- 命令：`./gradlew.bat :app:assembleDebug`
- 状态：**✅ BUILD SUCCESSFUL in 28s**（2026-08-10 08:30）
- 说明：`compileDebugKotlin` 仅报既有警告（CacheManager/MusicService/MainActivity 的 deprecation 与 unused），无新增错误；`packageDebug`/`assembleDebug` 通过，APK 可正常打包。

---

## 6. 待勾选池（本轮未触及，仍累积）

`L1-L7` / `K1-K6` / `J1-J6` / `H1-H6` / `C2修复` / `R4/R6/R7` / `F3/F4` / `G0-G5` / `B/C3/D/E`。

跨轮次三项最高优先（未变）：**L1 · L2 · K1**。

## 7. 下轮建议

若用户继续「按推荐进行」，建议下一步切入 **L1 / L2 / K1**（持久化与权限合规 + 网络请求放大，属功能可用性与上架双重高优）；或按「换角度原则」切剩余未审计维度（深色模式/字体缩放、多语言与文案一致性、无障碍与大字体、错误处理与用户可见反馈质量）。
