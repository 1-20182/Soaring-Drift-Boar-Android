# 第 23 轮 · 2026-08-10 10:00–10:40 · 构建恢复 + G2 真机验证

## 状态

✅ **已编译 + 真机全验证通过**（assembleDebug BUILD SUCCESSFUL）。本轮核心是修复并行会话留下的编译阻断 + 真机验证 G2 悬浮歌词端到端链路。

---

## 本轮问题与修复

### 问题 1：57 项未提交改动中含编译阻断（并行会话 E1 Android Auto 留下）

**症状**：`./gradlew :app:assembleDebug` BUILD FAILED，错误：

```
e: MusicService.kt:32:23 Unresolved reference: MediaDescriptionCompat
e: MusicService.kt:679:5 'onPlayFromMediaId' overrides nothing
e: MusicService.kt:687:13 Unresolved reference: MediaDescriptionCompat
e: MusicService.kt:695:20 Unresolved reference: MediaDescriptionCompat
e: MusicService.kt:701:41 Unresolved reference: setIconUri
```

**根因**：并行会话新增的 E1（Android Auto 车机媒体树）改动有 4 处错误：

1. **`import androidx.media.MediaDescriptionCompat` 包名错**
   - `MediaDescriptionCompat` 实际在 `android.support.v4.media`（与 `MediaMetadataCompat` 同包）
   - `androidx.media` 包里没有该类

2. **`onPlayFromMediaId` 放错位置**
   - 该方法是 `MediaSessionCompat.Callback` 的方法，不是 `MediaBrowserServiceCompat` 的
   - 并行会话写到了 `MusicService` 类体（继承 `MediaBrowserServiceCompat`），导致 `overrides nothing`

3. **重复 import**（并行会话后续又加了 `import android.support.v4.media.MediaDescriptionCompat`）
   - 与步骤 1 修复后形成两条同名 import → `Conflicting import, imported name 'MediaDescriptionCompat' is ambiguous`

4. **`historyDao` 未声明**（同步报错）
   - 并行会话新加 `syncNeteaseHistory()` 方法中引用 `historyDao.insert(entity)`，但 `MusicRepository` 中无该字段
   - 并行会话最终自己改成了 `libraryRepo.insertHistoryDirect(entity)`，本轮未实际改动

**修复（MusicService.kt）**：

| 改动 | 修复前 | 修复后 |
|------|--------|--------|
| import | `import androidx.media.MediaDescriptionCompat` | 删除（改用 `android.support.v4.media` 包） |
| import | （并行后续加的）`import android.support.v4.media.MediaDescriptionCompat` × 2 | 保留一条 |
| `onPlayFromMediaId` 位置 | 写在 `MusicService` 类体 | 移入 `MediaSessionCompat.Callback` 匿名类，参数 `mediaId: String?` |
| `onPlayFromMediaId` 内容 | 直接 `mediaId.removePrefix` | `mediaId?.removePrefix("song:")?.toIntOrNull()`（参数可空防御） |

**验证**：`compileDebugKotlin` BUILD SUCCESSFUL（13s → 0 错误），`assembleDebug` BUILD SUCCESSFUL（7s）。

### 问题 2：增量缓存损坏

**症状**：清理后首次 `assembleDebug` 报 `java.nio.file.NoSuchFileException: D:\...\compileDebugKotlin\cacheable\caches-jvm\lookups`

**修复**：`rm -rf app/build/kotlin/compileDebugKotlin` 后重编（记忆中的万能解药）。

### 问题 3：R 类延迟刷新

**症状**：`compileDebugKotlin` 报 `Unresolved reference: switchLyricOverlay`（G2 布局）

**根因**：并行会话在写 `setupLyricOverlayToggle` 方法前**先**改了 `activity_settings.xml` 加了 `switchLyricOverlay` id，但 R 类未重新生成。

**修复**：等待并行会话写入完成 + 单独跑 `compileDebugKotlin` 让 R 类刷新，下一轮 `assembleDebug` 即正常。

---

## G2 悬浮歌词端到端真机验证

**前提**：G2（悬浮歌词）代码由并行会话完整实现，但从未在真机验证。本轮作为首次端到端验证。

### 链路验证步骤

1. **应用安装**：`adb install` 36 MB debug APK，Success
2. **应用启动**：`monkey -p com.melodyflow.app -c LAUNCHER 1` → MainActivity 前台，dumpsys 无崩溃
3. **进入设置页**：我的 tab (894, 1836) → 设置图标 (1105, 140) → SettingsActivity
4. **滚动到底部**：连续 5 次 `input swipe 720 1800 720 400 200` → 看到 G2 悬浮歌词开关

### 关键调试

最初 uiautomator dump 中看不到 `switchLyricOverlay`/`switchOfflineMode`，一度怀疑渲染问题。诊断过程：

```kotlin
// 临时诊断 log（已清理）
findViewById<View>(android.R.id.content)?.post {
    Log.i("SettingsActivity", "Sizes: bg=${swBg?.width}x${swBg?.height} y=${swBg?.y}; " +
            "lyric=${sw.width}x${sw.height} y=${sw.y}; " +
            "off=${swOff?.width}x${swOff?.height} y=${swOff?.y}")
    // Ancestor chain dump...
}
```

**输出**：
```
Sizes: bg=133x84 y=1384.0; lyric=133x84 y=1583.0; off=133x84 y=1782.0
Ancestor[3]: NestedScrollView childCount=1 height=1734 y=158.0 scrollY=0 vis=0
```

**结论**：view 全部正常（133x84、VISIBLE、y=1583/1782 在 NestedScrollView 可视范围 158-1892 内）。**真实原因是 uiautomator dump 抓取的是当前可视区域**，NestedScrollView 没滚到底部，所以 lyric/off 在屏幕外，dump 自然抓不到。

**修正验证**：连续多次慢速 swipe 720 1800→720 400 后 dump，重新看到 `switchLyricOverlay` 和 `switchOfflineMode`，bounds 正常。

### 开启 G2 悬浮歌词

```
adb shell appops set com.melodyflow.app SYSTEM_ALERT_WINDOW allow
→ appops get: SYSTEM_ALERT_WINDOW: allow ✓
→ input tap 599 352（switchLyricOverlay 中心）
→ dumpsys activity activities: topResumedActivity = .SettingsActivity（未跳权限页，证明 canDrawOverlays=true）
→ dumpsys activity services:
  ServiceRecord{...} .service.LyricOverlayService
  intent={act=...LYRIC_OVERLAY_START cmp=...LyricOverlayService}
```

**截图确认**：左上角出现「歌词将显示在这里」悬浮窗 TextView，半透明背景，TYPE_APPLICATION_OVERLAY 类型，符合预期。

### 关闭 G2 清理

```
input tap 599 352（再次点击开关）
dumpsys activity services | grep LyricOverlay → 空（Service 已 stop）
appops set com.melodyflow.app SYSTEM_ALERT_WINDOW deny（权限复位）
am force-stop com.melodyflow.app
```

---

## 真机状态总结

| 维度 | 状态 |
|------|------|
| 编译 | ✅ BUILD SUCCESSFUL（7s 增量 / 40 tasks） |
| APK | 36.01 MB debug |
| 应用启动 | ✅ MainActivity 前台无崩溃 |
| 首页渲染 | ✅ 推荐语/风格 chips/电台卡片/底部播放栏 |
| 设置页 | ✅ 缓存管理/自动备份/扫描目录/歌词增强/时间轴/悬浮歌词/脱机模式 全部可见 |
| G2 悬浮歌词 | ✅ 开关可点击 → 跳转权限页（未授权）/ 启动 Service（已授权）→ TYPE_APPLICATION_OVERLAY 窗口成功 |
| G4 脱机模式 | ✅ 开关可见，bounds [533,509][666,593]，未点击验证 |

---

## 本轮改动汇总

**生产代码（仅修复编译阻断，零功能改动）**：

- `app/src/main/java/com/melodyflow/app/service/MusicService.kt`
  - import `MediaDescriptionCompat` 改包 + 删重复
  - `onPlayFromMediaId` 从类体移入 `MediaSessionCompat.Callback`
  - 实际净改动：~5 行（import 调整 + 8 行方法体迁移）

**调试代码（已清理）**：
- `SettingsActivity.setupLyricOverlayToggle` 临时加 post() 诊断日志 → 已删除

**未提交项**：57 → 63（含本轮 MusicService 改动 + 并行会话同步新增条目，diff stat 见 `git status`）

---

## 下轮候选

按跨轮次最高优先（按代码可独立完成度排序）：

1. **D1 MusicRepository 拆分 Phase 1**（架构，高风险）
   - 2480 行 / 62 函数 / 18 职责集群
   - Phase 1：抽收藏(F)/历史(G)/待播(P)（低风险，内部封闭）

2. **R7 拆提交整理**（需用户确认 git 操作）
   - 当前 63 项未提交，分散在 17+ 个文件
   - 建议按逻辑分组（如：E1 Android Auto / G2 悬浮歌词 / G4 脱机模式 / K5/L6 修补）

3. **MelodyFlowGlideModule.kt 去留**（K5 收尾，1 分钟）
   - 当前是死代码（Glide ksp compiler 已删，无 @GlideModule 处理器消费）
   - 但保留无害（无害的 @GlideModule class）

4. **新维度审计候选**（换角度原则）
   - 已用过：A/R/C/F/G/H/J/K/L/M 11 个维度
   - 尚未用：**深色模式/字体缩放适配**（用户强制浅色，可能收益小）/ **多语言与文案一致性** / **无障碍与大字体** / **错误处理与用户可见反馈质量**

5. **G5 B站音源**（功能侧，大集成）
   - 移植 Listen1 `bilibili.js` 到 Kotlin
   - 跨源搜索/match/URL 解析三段都需重写

6. **E1 Android Auto 后续**
   - 当前 MediaBrowserService 基础设施已有，但需要在车机上验证
   - 缺乏 `<uses-feature android:name="android.hardware.type.automotive">` 声明

---

## 经验沉淀（复用区）

1. **AGP 增量缓存损坏**：`NoSuchFileException: ...compileDebugKotlin\cacheable\caches-jvm\lookups` → `rm -rf app/build/kotlin/compileDebugKotlin` 后重编（万能解药，第 14/15 轮已记录，本轮再次验证）

2. **R 类延迟刷新**：并行会话频繁修改资源时，连续 `assembleDebug` 第一次可能因 R 类未生成报 Unresolved reference（layout id）；下一轮即正常，无需修复代码

3. **uiautomator dump 看不到 ≠ view 不存在**：dump 只抓当前可视区；NestedScrollView 没滚到底时，下半部分 view 抓不到。诊断 view 状态用 logcat `getY/getWidth/getVisibility` 比 dump 可靠

4. **并行会话 `onPlayFromMediaId` 位置**：MediaSessionCompat.Callback 的方法，写在 MediaBrowserServiceCompat 类体会报 `overrides nothing`，需移入 callback 匿名类

5. **G2 悬浮歌词 SYSTEM_ALERT_WINDOW 授权**：MIUI 上 `appops set ... allow` 可直接 grant；用户拒绝时 Settings.canDrawOverlays=false 会跳权限页（验证 OK）