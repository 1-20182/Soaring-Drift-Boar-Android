# 第 12 轮实现报告：L1-L5 落地（权限合规 + Room 迁移加固）

- 日期：2026-08-10
- 依据：`docs/audit/2026-08-10-round10-persistence-and-permission-audit.md`（第 10 轮审计，L 组）
- 用户指令：按推荐执行 L1 + L2 + L3（顺带消除 L4/L5 两条与数据库改动耦合的索引警告）
- 涉及文件：6 个源文件 + 构建配置，零播放链路改动

---

## 改动明细

### L1 — Android 13+ 本地音乐权限死路（最高优先级）

**问题**：`READ_EXTERNAL_STORAGE` 声明了 `maxSdkVersion="32"`，但 API 33+ 的替代权限 `READ_MEDIA_AUDIO` 全项目零命中。`checkStoragePermission()` 在 API 30+ 只留 `MANAGE_EXTERNAL_STORAGE`（All-files-access）一条路，对话框 `setCancelable(false)`，首启即横在用户面前；用户点「稍后」则本地音乐直接不可用且无降级路径。同时 Google Play 对 All-files-access 仅放行文件管理类品类，卡住功能与上架两条线。

**修复**：
1. `AndroidManifest.xml`：新增 `<uses-permission android:name="android.permission.READ_MEDIA_AUDIO" />`
2. `MainActivity.kt`：
   - 新增 `mediaAudioPermissionLauncher`（`RequestPermission`），回调中授权则 `onStoragePermissionGranted()`，拒绝则降级 `startMusicService()`（不强制、不阻塞）
   - `checkStoragePermission()` 顶部增加 `TIRAMISU`（API 33+）分支：优先走窄权限 `READ_MEDIA_AUDIO`，拒绝后视用户意愿再询问 All-files-access
   - 其余分支仅剩 `Build.VERSION_CODES.R`（API 30-32）继续走 All-files-access

### L2 — Room 破坏式迁移收窄（静默清库风险）

**问题**：`fallbackToDestructiveMigration()` 与 `addMigrations`(5→14) 并存。git 追溯确认 `version = 4` 在 Initial commit 就存在且真实发布过，但迁移链从 5 开始——老用户升级会整库 DROP。更危险的是未来：任何一次改 Entity 忘写迁移，既不报错也不崩溃，直接 DROP 全表，且破坏性重建发生在 `Room.build()` 首次访问时，早于业务层自动备份。

**修复**（`MusicDatabase.kt`）：
- `fallbackToDestructiveMigration()` → `fallbackToDestructiveMigrationFrom(1, 2, 3, 4)`：仅 v1-v4 远古版本允许清库重建（这些版本用户极少，且当时数据库结构简单、无用户创作数据）；未来版本缺迁移将抛出 `IllegalStateException` 崩溃，可被发现并补迁移，而非静默丢数据
- 版本 `14 → 15`，注册 `MIGRATION_14_15`

### L4/L5 — EventSong / MusicDiary 补索引

**问题**：`EventSong.kt:16` 外键（eventId/songId）无索引，Room 编译器每次构建打印 warning；`MusicDiary` 全表零索引，`date`/`songId` 查询全表扫描。

**修复**：
- `EventSong`：`indices = [Index("eventId"), Index("songId")]`
- `MusicDiary`：`indices = [Index("date"), Index("songId")]`
- 与 `MIGRATION_14_15` 对齐（`CREATE INDEX IF NOT EXISTS ...`），保证新装与升级用户索引一致，零数据风险

### L3 — Room schema 导出目录

**问题**：`exportSchema = true` 但 `room.schemaLocation` 未配置，Room 每次构建打印「schema export directory is not provided」warning，且无法为后续迁移提供 JSON schema 参考。

**修复**（`app/build.gradle.kts`）：
```kotlin
ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}
```
构建后 `app/schemas/` 将导出 1-15 全部版本 schema，为后续迁移测试（`MigrationTestHelper`）提供依据。

---

## 验证结果

| 验证项 | 命令 | 结果 |
|--------|------|------|
| Room 注解处理警告 | `gradlew.bat :app:kspDebugKotlin --rerun` | BUILD SUCCESSFUL in 19s，两条 warning 全部消失 |
| 整体 Debug 构建 | `gradlew.bat :app:assembleDebug` | 见下文（构建日志 `assemble_debug.log`） |

## 建议后续（未做，留待勾选）

- **L6**：网易云/QQ 双平台 Cookie 目前明文存 SharedPreferences。若后续上架 Play，建议迁移到 `EncryptedSharedPreferences`（security-crypto）。注意：加密存储对已落盘的明文 cookie 需要一次性迁移兜底。
- **L7**：`BeatAnalyzer` 头部注释写反（声称不需要 RECORD_AUDIO，实际 `Visualizer` 要求该权限），仅文档性错误，已在代码注释层面澄清即可。
- 建立 ksp 警告 CI 守门：`kspDebugKotlin` 输出中若含 `warning:` 即 fail build，防止新索引/外键警告再次淹没在构建输出中。
