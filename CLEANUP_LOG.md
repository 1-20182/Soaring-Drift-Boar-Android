# 代码库清理说明（CLEANUP LOG）

> ## 现行清理纪律（2026-09-22 用户拍板，最高效力）
> 1. **删除尺度**：死了 **≥3 个版本** 的实现全部删除；「版本」指发布版本号（当前内部 2.0.x / 对外 1.9.x），判死依据 = 当前 Manifest 与活代码均不再引用。
> 2. **回滚能力**：仓库只需保留 **3~5 个版本** 的回滚能力。git 历史已含 18 个 tag（v0.1.0~v3.9.0）；**当前工作树（teardown+rebuild）必须干净提交并打 tag** 才能形成可回滚基线；外部归档 `D:\melodyflow-android-archive-20260903` 降级为**二级保险**（不再「唯一」）。
> 3. **删除前核验（缺一不可）**：① 引用核验（被 `deliverables/`·`content-strategy/` 文档引用的图删了会破图）；② 覆盖核验（CRC32 逐文件）。核验不过 → 先打包 zip 到**仓库外**再删。
> 4. **免删清单**：`.relbuild-171/`（v1.7.1 重打包树）、`releases/`、`.workbuddy/` 及下方「用户选择保留」资产目录。**但用户可在每轮明确点名删除其中项**（如 2026-09-22 删 OVERVIEW_*.md 等）。

---

## 2026-10-29 2.4.0 瘦身与死代码清理（本轮，用户点名「全删」）

> 触发：用户要求「打包不要把多余东西砸进去，把没调用的废的旧代码全删，代码区要干净」。
> 方法：三份只读审计（活根可达性 / assets·res 引用面 / 依赖×R8 产物反查）→ Lead 执行 → 独立复审。
> 报告：`deliverables/slim/01-native-deadcode.md`（死代码）、`02-assets-res.md`（资源）、`03-deps-packaging.md`（依赖）、`04-verify-report.md`（复审）。

### 结果（release arm64）
| 口径 | 清理前 2.3.2 | 清理后 2.4.0 | 变化 |
|---|---:|---:|---|
| APK（arm64） | 12.16 MiB（12,754,821 B） | **3.74 MiB（3,916,732 B）** | **−8.42 MiB（−69.3%）** |
| 估算下载体积（apkanalyzer gzip 口径） | 8.34 MiB | **3.00 MiB** | −64.0% |
| APK（armeabi-v7a / universal） | 10.83 / 15.85 MiB | 3.71 / 4.03 MiB | −65.7% / −74.6% |
| Kotlin 源文件（main） | 242 个 / 2,192,212 B（+2 未跟踪） | 91 个 / 1,108,337 B | −153 文件（−49% 字节） |
| res 文件 | 206 个 / 1,496,907 B | 71 个 / 420,588 B | −138 文件 |
| assets 文件 | 25 个 / 2,632,411 B（+5 未跟踪 egg 413,442 B） | 6 个 / 504,914 B | −24 文件 |
| 依赖声明行 | 61 | 31 | −30 行 |
| dex | classes.dex + classes2.dex（4.24MB） | 单 classes.dex（4.08MB，压缩 1.91MB） | 少一个 dex |
| 原生 so | 4 个 5.10 MB | 2 个 0.33 MB | −4.77 MB |

### 删除清单
**Kotlin（153 文件 / 约 1.08 MB 源码 + 12 个单测）**
- 审计判定 DEAD 的 140 个文件（清单见 `deliverables/slim/01-native-deadcode.md` §2）：
  `ui/view/gl/**` 22、`ui/view/**` 15、`util/**` 19、`data/**` 12、`ui/soundtrail/**` 4、`ui/astrology/**` 3、
  `ui/listeningstats/**` 2、`ui/onboarding/**` 3、`adapter/**` 6、`anim/**` 7、`musicintelligence/**` 9、
  `piano/{transcription,ui,midi,notation,core}` 14、`listentogether/` `sync/` `repository/` `viewmodel/` 各 1、
  `service/LyricOverlayService`、`glass/{GlassHighlight,PrototypeWebActivity}`、`db/{QueueDao,QueueEntity}` 等。
- 级联死簇 13 个：`piano/audio/*`+`core/TranscriptionConfig`（消费者全死）、`glass/{GlassBackdrop,GlassBackdropCache,GlassTokens,GlassGlobalFont}`、
  `glass/liquid/DeviceCapability`、`data/{LibraryStatsCache,SpecialDateManager}`、`util/{FontManager,LyricStyleManager}`（字体设置入口已无）。
- 单测 12 个（引用上述死类）：HarmonicSorter / CloudBackupManager×2 / WebDavParse / MusicConcurrency / MusicIntelligence / MusicPerf / SongDna / CoverRingBands / PcmWaveEngine / LyricDiskCache / LyricParserYrc。
- `Changelog.kt` 里 10 段历史日志常量（全仓 0 引用，历史留在 git）。

**AndroidManifest（354 → 190 行）**
- 删 23 条冗余组件声明：其中 13 条指向**根本不存在的类**（GlassHomeActivity、PlayerActivity、SongDetailActivity、MusicInsightActivity、MyPlaylistsActivity、CrossMatchActivity、LyricCardActivity、TimeMachineActivity、MoodRadioActivity、SleepTimerActivity、SoundTrailActivity、CustomPlaylistDetailActivity、SongListActivity），10 条类在但无人启动（PrototypeWebActivity、Comments/DeveloperTools/Heatmap/ListeningStats/Astrology/Onboarding/Playlist、PowerOverlayService、LyricOverlayService）。
- 删 3 条死权限：SYSTEM_ALERT_WINDOW、NEARBY_WIFI_DEVICES、ACCESS_FINE_LOCATION（全仓 0 调用点）+ `uses-sdk tools:overrideLibrary`。

**assets（24 文件 / 约 2.5 MB）**：`personas/`8（1.36MB 全同图）、`fonts/`3（0.74MB）、`prototype/`9（设计原型，仅 `tokens.css` 活 → 已迁到 `assets/webmvp/tokens.css` 并改 `index.html` 引用）、`basic_pitch.tflite`(204KB)、未跟踪的 `webmvp/egg/`5（413KB）。保留 `webmvp/index.html`+`player.css`+`player.js`+`tokens.css`+3 张图。

**res（138 文件）**：赞赏码 199KB、旧播放页底图 169+122KB、旧反馈码 163KB、personas 相关的听歌统计/星盘/音迹/引导/旧播放页/旧列表布局、死 drawable/anim/color/menu/interpolator 等。保留启动器图标链（`mipmap-anydpi-v26/*` + `ic_launcher_foreground`，OEM 桌面按名查找兼容）。

**依赖（30 条声明行，含 Compose 全家桶 11 项）**：`org.tensorflow:tensorflow-lite`（`.so` 3.75MB）、`netless-io:quickjs-android`（`.so` 1.01MB）、`androidx.media3:media3-ui`、`glide-transformations`、`coil-compose`、`fletchmckee liquid`、`kyant0:backdrop`、`Moriafly LyricViewX`、`TarsosDSP`、`nanohttpd`×2、`work-runtime-ktx`、`gridlayout`、`viewpager2`、`swiperefreshlayout`、`palette-ktx`、`kotlinx-coroutines-test`、`desugar_jdk_libs`；Compose 全家桶 → 只留 `animation-core`（且关闭 Compose 编译插件，全仓 0 个 `@Composable`）。

**构建配置**：关 `isCoreLibraryDesugaringEnabled`（另一件事：把 4 处 java.time/java.util.Base64/newKeySet 改成 API23 原生写法）、`packaging.resources.excludes` 排 META-INF/`*.version`/kotlin_builtins/okhttp 公共后缀表/`DebugProbesKt.bin`、proguard 删 `LyricDiskCache` keep。

### 验证
- `:app:testDebugUnitTest` 全绿（85 测试；顺带修正 `MusicSourceSealTest` 里自 v2.0.31 起就过期的「KUWO 未封存」断言）。
- `:app:assembleRelease` 成功（R8 + lintVital 通过）。
- 设备 A（120332d0）安装 2.4.0 冒烟：开屏→首页（今日推荐 30 首含封面）→点歌播放（media_session PLAYING）→自动切歌→搜索页输入→侧栏统计→原生网易云登录页→识曲弹窗，全程 logcat 无 FATAL。

### 回滚
- 代码/资源：全部走 `git rm`，一次 `git revert` 即可。
- 仓库外归档（含 git 无法恢复的未跟踪文件）：`D:\melodyflow-android-archive-20261029\deleted-untracked-webmvp-egg.zip`、`deleted-assets-2.4.0.zip`、`deleted-dirty-sources-2.4.0.zip`。

### 保留说明（有意不删）
- ~~`assets/webmvp/player.js`~~：复审确认全站无 `<script src>` 加载点，已删（git 历史可取回）。
- `res/mipmap-anydpi-v26/*` + `ic_launcher_foreground`：Manifest 用 `@drawable/app_icon`，但部分 OEM 桌面按 `ic_launcher` 名查找，收益 <2KB、风险不对称。
- `values/*.xml` 条目级裁剪（审计称 1199 条里仅 65 条可达）：需白名单脚本 + 逐条回归，留作下一批。
- `-keep class com.melodyflow.app.{data,db,model}.**` 全量保活：Gson/Room 反射契约敏感，收窄需单独一轮 + 真机回归。

---

## 2026-09-22 清理记录（保守清理 + 源码死代码）

### 删除清单
**源码死代码（确认安全）**
- `app/src/main/java/com/melodyflow/app/adapter/PlaylistAdapter_restored.kt` — 全仓 0 引用，是 `PlaylistAdapter.kt` 的死副本。
- 空包 `ai/`、`bridge/`、`recommendation/` — 各 0 文件，纯残留目录（已 rmdir）。

**根目录确认垃圾（保守范围，用户明确点名）**
- 隐藏工具目录：`.trae/`(~80MB) `.tmp_piano/` `.wrangler/` `.vscode/` `.uploads/`
- 版本概览快照：`OVERVIEW_30934/35/36/39/41/42/43/44/68/69.md`（10 个）
- 对比图（被文档引用，已删但**未留底备份**）：`bg_before.png` `bg_after.png` `player.png` `qa_drawer.png`
- `cosmic-background-prototype.html`

### 引用影响（对比图删除后的破图文档，供追溯）
- `content-strategy/xiaoheizi-promo/*.md`（3 篇小黑盒推广）内嵌上述对比图 → 显示破图。
- `deliverables/QA-*.md`（若干 QA 报告）内嵌上述对比图 → 显示破图。
- 另 `.workbuddy/memory/2026-09-10~20.md` 与 `.relbuild-171/.../DYNAMIC_REPORT.md` 历史日志也引用了这些图（历史记录，无需修复）。
> 说明：以上删除项为用户在「保守清理」选项中**明确点名**，故未保留备份（仓库外 `D:/melodyflow-android-cleanup-backup-20260922.zip` 为空壳 22 字节）。如需恢复，从 git 历史或外部归档 `D:\melodyflow-android-archive-20260903` 取回。

### 保留不动（本轮）
`design/` `docs/` `deliverables/` `content-strategy/` `design-glass/` `design-demos/` `feature-plan/` `scripts/` `ui-design/` `melodyflow-prototype/` `melodyflow-wrapped/` `promo-site/` `preview/` `app-icon-design/` `video_frames/` `FRONTEND_*.md` `LGA_AUDIT_REPORT.md` `promo-site.zip` 等资产目录（受免删清单保护）。

---

## 历史清理（2026-09-10，部分项已于 2026-09-22 删除，见上）

### 一、已删除内容（2026-09-10）
1. 根目录调试与临时文件（未被 git 跟踪，均为一次性产物）：构建日志 `_build*.log`、`_relbuild*.log` 等；UI dump/截图 `ui*.xml`、`_*.png`、`shot_*.png` 等；调试脚本 `qq_poll_test*.py`、`verify-config.py`；其它 `lga-full-pages-preview.md`、`._qa_home.png`、`ui-elements.txt`。
2. 构建缓存与产物（可安全重建）：`build/`、`.gradle/`、`app/build/`、`dist/` 内旧 APK。
3. 探测/临时代码目录：`_verify/`、`.verify/`、`_probe/`、`_lxtest/`、`_removed_frontend_20260903/`。

### 二、确认保留项（不可删）
- 构建必需：`app/`、`baselineprofile/`、`gradle/`、`*.kts`、`gradlew.bat`、`local.properties`、`.gitignore`、`README.md`、`CHANGELOG.md`、`LICENSE`、`agents.md`。
- 发布/重打包依赖：`.relbuild-171/`（v1.7.1 离线发布构建，不可删）、`releases/`、`config/`。
- 用户选择保留的资产目录：见上方「保留不动（本轮）」列表（其中 `OVERVIEW_*.md`、`cosmic-background-prototype.html`、对比图 `bg_*/player.png/qa_drawer.png` 已于 **2026-09-22** 删除）。

### 三、未改动但确认过（2026-09-10）
- `AuraBarsView.kt`：曾被 `AuraSpaceActivity` 引用，属在用代码，未删除。（注：该 Activity 已于 09-03 teardown 删除，此条已随前端拆解失效。）

### 四、后续建议
- 根目录资产目录（docs/design 等）体积仍大，若交付给他人可移出或归档，但按用户选择已保留（2026-09-22 仅删确认垃圾）。
- 删除缓存后下次构建为全量构建，耗时增加属正常。

---

## 2026-10-29 v2.5.0 暗色主题批次（顺带清理死样式/死资源）

> 本轮主线是「暗色主题 · 三档（跟随系统/浅色/深色）」，删除项是它的连带产物：旧玻璃主题体系与引导页样式已 0 引用，
> 且 `values-night` 必须在同一处重写。详见 `deliverables/theme/00-summary-2.5.0.md`。

### 删除清单（逐条 grep 确认 0 引用 + AAPT 通过）
- `res/values/styles_aurora.xml`（349 行）+ `res/values-v28/styles_aurora.xml`：旧玻璃体系全部 style（`LgaText.*` / `GlassCard.*` / `ObTab.*` / `ObChip.*`），0 个 layout 引用。
- `res/values-land/themes.xml`：旧 `Theme.MelodyFlow.Player` 的横屏全量副本（PlayerActivity 已删）。
- `res/values/themes.xml`：`Theme.MelodyFlow.Player`、`Theme.MelodyFlow.Dialog`（全仓 0 处 `setTheme`/Manifest 引用）。
- `res/values/styles.xml`：`ObDot/ObTab/ObChip/ObLoginCard`（唯一引用者是被删的 Ob* drawable，留着必断链）。
- `res/drawable/`：`lga_gcard.xml`、`lga_glass_icon_btn.xml`、`bg_lga_menu_icon.xml`、`bg_ob_glass.xml`、`ob_dot.xml`。
- `res/values-night/tokens_aurora.xml`：只保留 4 个仍被活代码引用的 `lga_*` 夜间值，其余 100+ 个旧紫黑令牌删除（旧玻璃 UI 遗产）。

### 本章节新增（不是删除，但属同批资产变更）
- `res/values-night/colors_night.xml` 全量重写（36 个 token，暖中性深灰；旧值为紫黑 #171226，与目标色系冲突）。
- `res/drawable-night/bg_default_light.xml`（开屏/冷启动窗口的深色渐变，消除白闪）。
- `res/values-night/` 不再有 `themes.xml`（同名 style 在限定目录是**整体替换**，只写 2 条会清空主题 40+ 项；
  改由 DayNight 父主题 + 三页显式 `isAppearanceLight*` 达成同效）。

### 验证
- `:app:testDebugUnitTest` 全绿（13 测试）；`:app:assembleRelease` 通过（R8 + lintVital）。
- 设备 A：三档切换 / 系统深浅实时跟随（不重载）/ 重启保持 / 开屏·登录·识曲·播放四页深色 / 冷启动录屏抽帧 0 白帧 / logcat 无 FATAL。
