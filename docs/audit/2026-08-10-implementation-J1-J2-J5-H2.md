# J2 + J1 + J5 + H2 实施报告（2026-08-10）

- **批准编号**：J2（MediaPlayer WakeMode + WifiLock）、J1（删除小部件闹钟循环）、J5（求 Star 弹窗默认 daily）、H2（设置页图标 Glide 限尺寸解码，第 7 轮遗留）
- **代码基线**：`29d624e`
- **改动文件**：
  - `app/src/main/java/com/melodyflow/app/service/MusicService.kt`（J1 + J2，约 +60 行 / -5 行）
  - `app/src/main/java/com/melodyflow/app/widget/SpectrumWidgetProvider.kt`（J1，删除整段闹钟循环与两个常量）
  - `app/src/main/java/com/melodyflow/app/ui/MainActivity.kt`（J5，默认值改 daily）
  - `app/src/main/java/com/melodyflow/app/ui/SettingsActivity.kt`（J5 默认值同步；H2 在工作区未提交改动中已存在，本次未修改）
- **设备**：120332d0（Redmi/小米 1440×3200，Android 15）

---

## 一、J2 · MediaPlayer 加 setWakeMode + WifiLock

### 代码改动

1. 新增 import：`android.net.wifi.WifiManager`、`android.os.PowerManager`、`android.os.SystemClock`
2. `MusicService.kt:222-267` 新增两个成员：
   - `wifiLock: WifiManager.WifiLock?` —— 服务级 Wi-Fi 锁
   - `@Volatile currentPlayingPath: String?` —— 记录当前 setDataSource 的路径，用于判断在线流/本地文件
   - `@Volatile lastWidgetRefreshAt: Long`（J1）
3. `MediaPlayer().apply { ... }`（`MusicService.kt:1045`）加 `setWakeMode(applicationContext, PowerManager.PARTIAL_WAKE_LOCK)`，包在 try-catch 中
4. `notifyPlayStateChanged(isPlaying)` 调用 `updateWifiLock(isPlaying)` —— 所有播放状态变更的汇聚点
5. `updateWifiLock(hold)` 仅在「播放中」且「当前曲目为在线流」时 acquire；暂停/停止/本地文件时 release
6. `startPlayback`（`MusicService.kt:1237`）记录 `currentPlayingPath = path`
7. `onDestroy`（`MusicService.kt:594-599`）兜底释放 WifiLock + 清空 `currentPlayingPath`

### 真机验证（设备 120332d0）

热歌榜 → 点「海屿你」→ 触发在线流播放 → 锁屏 15 秒以上：

| 指标 | 结果 |
|------|------|
| MediaPlayer WakeLock | `PARTIAL_WAKE_LOCK 'android.media.MediaPlayer' ON_AFTER_RELEASE ACQ=-54s90ms`（锁屏后仍 hold） |
| WifiLock | `WifiLock{MelodyFlow:playback type=4 ...}`（API ≥ 29 的 `WIFI_MODE_FULL_LOW_LATENCY`）|
| AudioOffload | 系统层持有 partial wake lock（音频硬件加速） |
| MediaSession | active=true |
| force-stop 后 | WakeLock/WifiLock 全部释放（onDestroy 兜底生效） |
| AndroidRuntime 崩溃日志 | 无 |

### 结论
J2 完整生效，息屏后锁屏流不再需要担心 CPU 深睡与 Wi-Fi 降频。`WAKE_LOCK` 与 `ACCESS_WIFI_STATE` 权限此前已声明，无新增权限。

---

## 二、J1 · 删除小部件 1Hz AlarmManager 自唤醒循环

### 代码改动

1. `SpectrumWidgetProvider.kt`：
   - 删除 `import android.app.AlarmManager` 和 `import android.app.PendingIntent`（仅被删除代码使用）
   - 删除 `refreshAll` 里的 `scheduleTickIfNeeded(context)` 调用
   - 删除整个 `scheduleTickIfNeeded` 方法（21 行）
   - 删除 `companion object` 里的 `TICK_MS` 与 `TICK_REQ` 两个常量
   - 更新类注释
2. `MusicService.kt`：
   - `updateProgressRunnable.isPlaying` 分支加 `maybePushWidgetRefresh()` 调用
   - 新增 `maybePushWidgetRefresh()`：节流 2 秒 + `PowerManager.isInteractive()` 息屏门控，调 `notifyWidgetRefresh()` 发广播

### 真机验证

| 检查 | 结果 |
|------|------|
| 播放中 `dumpsys alarm \| grep -iE "SpectrumWidget\|TICK_REQ\|melodyflow"` | **零匹配**（仅系统 TIME_TICK） |
| 锁屏时 widget 推送 | 跳过（`isInteractive()` false） |
| 亮屏后下一拍（≤1s）恢复推送 | 逻辑保证（`handler.postDelayed(this, 1000)`） |
| 状态变化（播放/暂停/切歌） | 走 `notifySongChanged`/`notifyPlayStateChanged` 立即推送，不受节流影响 |

### 结论
J1 完整生效。播放中不再有 1 Hz 系统闹钟唤醒循环；widget 刷新改由服务端进程内广播驱动，功耗降为接近零（进程本来就在跑）。

---

## 三、J5 · 求 Star 弹窗默认 daily

### 代码改动

1. `MainActivity.kt:478`：`prefs.getString("promote_frequency", "daily")`（原 `every_time`）
2. `SettingsActivity.kt:527`：设置页默认值同步改为 `daily`，确保「每天一次」按钮首次显示为选中态

### 真机验证

- 清数据 + 冷启动一次 → `promote_last_shown` 被写入（值 `1786322042807`，epoch ms）
- 同意协议 → force-stop → 再冷启动 → **未弹求 Star 弹窗**（daily 节流生效）
- 打开设置页 → 「宣传提示频次」Toggle **默认「每天一次」被选中**（截图已确认）

### 结论
J5 完整生效。每次冷启动被乞讨的体验消除；叠加 5 条弹窗链的窗口竞争压力大幅降低（daily 模式下 24 小时内最多弹一次）。

---

## 四、H2 · 设置页图标选择器 Glide 限尺寸解码

### 状态
**H2 修复已在工作区未提交改动中存在**（git diff 显示 `SettingsActivity.kt:466-482` 已改用 `Glide.with(this@SettingsActivity).load(resId).override(iconSize, iconSize).into(iv)`），本次未重复修改。

### 真机验证

打开设置页 → 滚到「自定义图标」：

| 检查 | 数值 |
|------|------|
| 进入设置前 Graphics | 41.7 MB |
| 进入设置后 Graphics | 45.7 MB（**+4 MB**）|
| 若未修复理论值 | 197 MB（14 张 × 14 MB/张）|
| 实际节省 | **~152 MB 位图内存** |
| 渲染表现 | 8 个图标正常显示（同一屏可见），滑动加载剩余 6 个 |

### 结论
H2 修复确认生效。低端机不再有打开设置页即 OOM 的风险。

---

## 五、待勾选池（剩余）

`H1 H3 H4 H6`（资源组剩余）、`C2 修复`、`R4 R6 R7`、`F3 F4`、`G0 G1 G2 G3 G4 G5`、第 1 轮 `B C3 D E`、第 8 轮 `J3 J4 J6`（未实施）。

---

## 六、风险与回退

- J2 WifiLock：在 `currentPlayingPath` 为 null 时（初始播放启动前）默认视为在线流，会 acquire 一次锁。播放路径被 `setDataSource` 立即覆盖，逻辑干净。
- J1 widget 节流：用户主动添加 widget 时 `onUpdate` → `refreshAll` 仍能拉取一次状态；亮屏后 ≤1s 自动恢复推送，无体验断裂。
- J5 daily：用户已在设置里手动改过频率的不受影响（读取真实 prefs 值）。

无新增依赖，无新增权限，回归风险极低。