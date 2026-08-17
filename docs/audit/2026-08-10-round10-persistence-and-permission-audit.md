# 第 10 轮审计 · 数据持久化与权限合规（L 组）

日期：2026-08-10 05:50–06:10
基线：`29d624e`，170 个 Kotlin 文件 / 40,604 行 / 24 项未提交（自 08-10 00:49 起代码树零变化）
本轮性质：**只读审计，未改动任何生产代码**

---

## 为什么选这个角度

用户尚未勾选任何编号，按前几轮验证有效的「换角度原则」，本轮切入第 10 个此前从未覆盖的维度：
**Room 数据库 schema / 迁移 / 索引 + Android 权限与隐私合规**。

已用过的维度：缺陷扫描(A/R)、歌词链路(C/F/G1)、架构(D)、功能对标(G2–G5)、资源与运行时(H)、启动与电量(J)、网络与缓存(K)。

本轮结论一句话：**这个项目的问题不在「跑不动」，而在「新装的 Android 13+ 用户拿不到本地音乐」和「老用户升级可能被静默清库」——两个都属于用户能直接感知、但日志里看不见的静默失败。**

---

## L1 · Android 13+ 本地音乐权限死路（本轮最高，兼具上架阻断）

### 证据

`AndroidManifest.xml:14-20`

```xml
<uses-permission android:name="android.permission.MANAGE_EXTERNAL_STORAGE" tools:ignore="ScopedStorage" />
<uses-permission android:name="android.permission.WRITE_EXTERNAL_STORAGE" android:maxSdkVersion="29" />
<uses-permission android:name="android.permission.READ_EXTERNAL_STORAGE" android:maxSdkVersion="32" />
```

grep 全项目：**`READ_MEDIA_AUDIO` 零命中**。`targetSdk = 34`、`compileSdk = 34`、`minSdk = 21`。

`MainActivity.kt:1046-1074` `checkStoragePermission()`：

```kotlin
if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {   // API 30+
    if (Environment.isExternalStorageManager()) { ... }
    else {
        AlertDialog.Builder(this)
            .setTitle("需要存储权限")
            .setMessage("...请在设置中授予\"所有文件访问\"权限。")
            .setPositiveButton("前往设置") { ... }
            .setNegativeButton("稍后") { startMusicService() }
            .setCancelable(false)     // ← 不可取消
            .show()
    }
}
```

### 三层后果

1. **功能层**：API 33 起 `READ_EXTERNAL_STORAGE` 因 `maxSdkVersion="32"` 已不再声明，而替代它的 `READ_MEDIA_AUDIO` 从未声明。代码在 API 30+ 又只留了 `MANAGE_EXTERNAL_STORAGE` 一条路。用户点「稍后」→ 本地音乐**完全不可用且无降级路径**。
2. **体验层**：`setCancelable(false)` 让这个对话框在**首次启动**就横在用户面前，要求跳到系统设置开 Android 最高危的存储权限。这是新用户的第一印象。
3. **分发层**：`MANAGE_EXTERNAL_STORAGE`（All files access）在 Google Play 需专项申报，政策上只对文件管理器 / 备份 / 杀毒等品类放行，音乐播放器基本不获批 → **上架阻断**。

### 修法（约 30 行）

- Manifest 增补：`<uses-permission android:name="android.permission.READ_MEDIA_AUDIO" />`
- `checkStoragePermission()` 分三档：API 33+ 请求 `READ_MEDIA_AUDIO`（普通运行时弹窗）；API 30–32 请求 `READ_EXTERNAL_STORAGE`；API 23–29 维持现状。
- 本地扫描改走 `MediaStore.Audio`，不再依赖裸文件路径遍历。
- `MANAGE_EXTERNAL_STORAGE` 降级为**可选增强**，仅在用户主动设置自定义缓存目录时才引导，且允许取消。

> 顺带：同期同类项目（PixelPlayer 6013★、Rhythm 840★）都把 "privacy-first" 写进 slogan。本项目同时声明 `MANAGE_EXTERNAL_STORAGE` 和 `RECORD_AUDIO`，在权限面上是竞品对照里最重的一档。

---

## L2 · 破坏性迁移兜底把「迁移缺口」变成「静默清库」（高）

### 证据

`MusicDatabase.kt:272-287`

```kotlin
Room.databaseBuilder(context.applicationContext, MusicDatabase::class.java, "melodyflow_db")
    .addMigrations(
        MIGRATION_5_6, MIGRATION_5_7, MIGRATION_6_7,
        MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10,
        MIGRATION_10_11, MIGRATION_11_12, MIGRATION_12_13,
        MIGRATION_13_14
    )
    .fallbackToDestructiveMigration()   // ← 与上面的迁移链并存
    .build()
```

当前 `version = 14`，迁移链覆盖 **5 → 14**。git 追溯确认 `version = 4` 出现在 `bd0f4d7 Initial commit`，即 **v4 及更早的数据库真实发布过**，但没有任何 `MIGRATION_4_x`。

### 为什么这是「高」而不是「中」

`fallbackToDestructiveMigration()` 的语义是：Room 找不到迁移路径时，**不抛异常、不提示，直接 DROP 掉所有表重建**。落到用户身上就是收藏、播放历史、音乐日记、日历事件、本地曲库索引一次性归零，而 logcat 只有一行 info。

比历史遗留更值得担心的是**未来**：这个兜底一直挂着，意味着今后任何一次改 Entity 忘写迁移，都不会在编译期报错，也不会在运行时崩溃，而是静默清空全部用户数据。它把一个「响亮的失败」改造成了「无声的数据损失」。

第 2 轮加的自动备份救不了这一层——破坏性重建发生在 `Room.build()` 首次访问数据库时，早于任何业务层备份逻辑。

### 修法

- 移除 `fallbackToDestructiveMigration()`，让缺口在开发期就崩出来。
- 补 `MIGRATION_4_5`（若能还原 v4 schema），或提供 `MIGRATION_4_14` 一次性升级。
- 如果确实要保留兜底，改为 `fallbackToDestructiveMigrationFrom(1, 2, 3, 4)` 精确圈定历史版本，未来新版本不再受影响。
- 在兜底真正触发前先落一份 JSON 备份到 `filesDir`，并在下次启动时提示用户可恢复。

---

## L3 · `exportSchema = true` 但从未配置导出目录（中高）

`MusicDatabase.kt:23` 写了 `exportSchema = true`，但 `app/build.gradle.kts` 中**没有任何 `room.schemaLocation` 配置**（KSP arg 或 `room { schemaDirectory(...) }` 均无），`app/schemas/` 目录**不存在**。

后果：schema JSON 从未生成 → `MigrationTestHelper` 无法工作 → **14 个版本、10 条迁移从来没有被任何自动化测试验证过**。这正是 L2 长期没被发现的土壤。

修法（纯构建配置，不动业务代码）：

```kotlin
// app/build.gradle.kts
ksp { arg("room.schemaLocation", "$projectDir/schemas") }
android { sourceSets["androidTest"].assets.srcDir("$projectDir/schemas") }
```

然后为 5→14 补迁移测试。与 L2 是一对：L3 是检测手段，L2 是被漏掉的缺陷。

---

## L4 · `event_songs.eventId` 有外键但无索引（中）

`EventSong.kt:7-15`

```kotlin
@Entity(
    tableName = "event_songs",
    foreignKeys = [ForeignKey(
        entity = CalendarEvent::class,
        parentColumns = ["id"], childColumns = ["eventId"],
        onDelete = ForeignKey.CASCADE
    )]
)   // ← 没有 indices
```

对照组：同目录下 `CacheEntity` / `FavoriteEntity` / `HistoryEntity` / `LocalSongEntity` / `PlayHistoryEntity` / `ListeningLog` / `CalendarEvent` **都定义了 indices**，唯独 `EventSong` 漏了，且它是唯一带外键的表。

后果：删除或更新 `calendar_events` 记录时，CASCADE 需要对 `event_songs` 全表扫描。Room 注解处理器对此有专门警告。

修法：`indices = [Index(value = ["eventId"])]` + 一条 `MIGRATION_14_15` 建索引。

---

## L5 · `MusicDiary` 零索引（中低）

`MusicDiary.kt:6` `@Entity(tableName = "music_diaries")`，全表唯一索引是自增主键。日记按 `date` 查询是主要访问模式（日历页面按月拉取），随条目增长会退化为全表扫描。

第 13→14 迁移已经给 `listening_logs` / `calendar_events` / `favorites` / `cache` 补过索引，独独漏了 `music_diaries`。修法同 L4，可与之合并为一条迁移。

---

## L6 · 账号 Cookie 明文存 SharedPreferences（中低）

- `NeteaseAuthManager.kt:50` `putString(KEY_COOKIE, deduped)`
- `QqAuthManager.kt:36` `putString(KEY_COOKIE, cookie)`
- 全项目 `EncryptedSharedPreferences` / `MasterKey` / `security-crypto` **零命中**

缓解因素：`allowBackup="false"` 已设，非 root 设备上应用私有目录外部不可读，实际风险等级中低。但音乐平台的登录 Cookie 等价于账号凭据，Android 官方对这类数据推荐 `EncryptedSharedPreferences`。改动约 15 行（换一个 prefs 构造 + 一次性迁移旧值）。

---

## L7 · `BeatAnalyzer` 注释与事实相反（低，但会误导后续维护）

`BeatAnalyzer.kt:11` 写着：

```
 * 不需要 RECORD_AUDIO 权限——Visualizer 直接从音频会话读取。
```

而 `MainActivity.kt:560-568` 确实在请求 `RECORD_AUDIO`，Manifest 也声明了。事实是 Android `android.media.audiofx.Visualizer` **要求** `RECORD_AUDIO` 权限，代码写对了、注释写反了。

危害不在当下，在将来：有人照着这条注释去精简权限，删掉 `RECORD_AUDIO`，频谱功能会在真机上静默失效（`Visualizer` 构造抛异常 → 被 catch → 回退链全败）。改一行注释即可。

---

## 编译器其实一直在报警（L3 / L4 的直接证据）

本轮跑了 `./gradlew.bat :app:kspDebugKotlin --rerun`（1 分 06 秒，BUILD SUCCESSFUL），Room 注解处理器原样输出：

```
w: [ksp] .../db/EventSong.kt:16: eventId column references a foreign key but it is not part of
   an index. This may trigger full table scans whenever parent table is modified so you are
   highly advised to create an index that covers this column.

w: [ksp] .../db/MusicDatabase.kt:25: Schema export directory was not provided to the annotation
   processor so Room cannot export the schema. You can either provide `room.schemaLocation`
   annotation processor argument by applying the Room Gradle plugin (id 'androidx.room')
   OR set exportSchema to false.
```

这不是推断，是每次构建都在打印、但一直没人看的两行 warning。L4 和 L3 各自被点名，连行号都对得上。

顺带一个可执行的过程改进：Room 的这类警告不会让构建失败，在几百行 Gradle 输出里极易淹没。可在 CI 里加一条 `grep -q "w: \[ksp\]" && exit 1` 的守门，或至少把 ksp 警告单独收集成构建产物。

---

## 已核实、不列为提案的项

| 项 | 结论 |
|---|---|
| `cleartextTrafficPermitted="true"` 全局放开 | `network_security_config.xml` 注释已完整论证取舍（LAN 一起听 `ws://` 无法用 domain-config 通配 IP），远端 API 全 HTTPS。属**已知取舍**，非缺陷 |
| `allowBackup` | 已设 `false`，且配了 `dataExtractionRules` + `backup_rules`，正确 |
| `allowMainThreadQueries` | 零命中，Room 主线程保护未被关闭 |
| `.commit()` 同步写盘 | 全项目仅 1 处（`LocalSongsActivity.kt:19`），非热路径 |
| 两个 `*Sync` DAO | `WidgetUpdateWorker`（Worker 线程）与 `ListeningLogger`（`scope.launch`）调用，均不在主线程 |
| SharedPreferences 分散 | 8 个 prefs 文件 / 62 个调用点，偏架构整洁度，当前无实际故障，不单独立项 |

---

## GitHub 增量对标

`music player android` + `pushed:>=45 天` + `stars:>=800`，共 14 个结果，较第 9 轮**无实质变化**：

| 项目 | 星数 | 变化 |
|---|---|---|
| Moriafly/SaltPlayerSource | 7144 | — |
| namidaco/namida | 6159 | — |
| PixelPlayerHQ/PixelPlayer | 6013 | 持平（第 9 轮 6013） |
| RetroMusicPlayer | 5238 | — |
| rukamori/ArchiveTune | 4343 | +2 |
| cwuom/NeriPlayer | 2736 | 定位最接近，持续跟踪 |

新登记（不展开）：`sosauce/Chocola` 1029★、`cromaguy/Rhythm` 840★，均为 Material 3 Expressive 方向。**本轮不因对标新增功能提案**——L1/L2 的优先级高于任何新功能。

---

## 推荐组合

跨轮次三项最高优先级已更新为：**L1 · L2 · K1**

本轮内部推荐一次做掉 **L1 + L2 + L3**：

- L1 解决「Android 13+ 用户装了用不了本地音乐」+ 解除上架阻断，约 30 行
- L2 + L3 是一对（缺陷 + 检测手段），移除破坏性兜底 + 配置 schema 导出，约 20 行 + 构建配置
- 三项互不冲突，都不触碰播放链路，回归面小

有余力再加 **L4 + L5**（合并为一条 `MIGRATION_14_15`，纯加索引，零数据风险）。

---

## 待勾选池（压缩记法）

L1–L7 · K1–K6 · J1–J6 · H1–H6 · C2修复 · R4/R6/R7 · F3/F4 · G0–G5 · 第 1 轮 B/C3/D/E
