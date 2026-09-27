# J3 + K5 + C2 实施报告（2026-08-10 09:16–09:36）

- **本轮授权**：「继续按照你的想法来」→ 按 automation memory 跨轮次最高优先实施 **J3（Baseline Profile）+ K5（Glide 编译空转）+ C2 修复（纯音乐占位误判）**
- **代码基线**：`29d624e`；工作区并行会话持续活跃（未提交条目 24→46），**多轮构建失败均为并行改动竞态**
- **最终交付**：`docs/audit/2026-08-10-implementation-J3-K5-C2.md`

---

## 一、J3 · Baseline Profile（并行会话已实现，本轮验证定案）

### 现状核查
并行会话已完整落地标准方案：
- `app/build.gradle.kts:121` `implementation("androidx.profileinstaller:profileinstaller:1.3.1")`
- `app/src/main/baseline-prof.txt`（3260 B，覆盖 Application/Splash/MainActivity/HomeFragment/播放链路/Room/OkHttp/Glide 等启动热路径）
- `:baselineprofile` 模块（`com.android.test` + `androidx.baselineprofile` 插件 + `StartupProfileWriter.kt` + app 侧 `baselineProfile(project(":baselineprofile"))` DSL + settings include）
- `baseline-prof.txt` 中 `search(java.lang.String,com.melodyflow.app.model.MusicSource)` 签名与源码 `suspend fun search(keyword: String, source: MusicSource?)` 的 JVM descriptor 一致 ✓

### 验证（本轮完成）
```
./gradlew.bat :app:assembleRelease   → BUILD SUCCESSFUL in 2m9s
python zipfile 检查 app-release.apk  →
  assets/dexopt/baseline.prof   (2174 B)
  assets/dexopt/baseline.profm  (元数据)
release APK 20.5 MB
```
**关键认知**：AGP 默认只在**非 debuggable 变体**打包 baseline.prof——debug APK 里没有（只有 `META-INF/androidx.profileinstaller_profileinstaller.version`），必须用 release 验证。

### 结论
J3 已生效。`generateBaselineProfile`（真机 instrumented 生成更精准 profile）可在发版前择机执行，当前手写规则已提供兜底。

---

## 二、K5 · Glide 编译器空转（事实核查 + 定案）

### 事实核查（本轮完成，jar 级实证）
Glide 4.16.0 compiler jar：
- `META-INF/services/javax.annotation.processing.Processor` = `com.bumptech.glide.annotation.compiler.GlideAnnotationProcessor` → **javax（kapt）处理器**
- **无** `META-INF/services/com.google.devtools.ksp.processing.SymbolProcessor` 注册
- jar 内虽含 `com/bumptech/glide/annotation/ksp/Index.class`，但无 KSP 服务注册 → **KSP 不会调用**

**结论**：`ksp("com.github.bumptech.glide:compiler:4.16.0")` 声明必然空转，GeneratedAppGlideModule 永不生成。

### 定案过程
- 并行会话已把 Glide compiler 依赖**整个移除**（`app/build.gradle.kts:145-148`，注释「项目零 @GlideModule/@GlideExtension 注解、零 GlideApp 生成 API 使用，编译器纯空转」）——比「改 kapt」更彻底
- 全项目确认：`Glide.with` 45 处、`GlideApp.` 0 处 → 移除 compiler 无功能损失
- 本轮一度按 kapt 方案加 `kotlin.kapt` 插件（根 + app），后发现与并行会话方向冲突且引入无用构建配置，**已撤销**，恢复无 kapt 状态
- **遗留不一致**：`app/.../glide/MelodyFlowGlideModule.kt`（并行会话 09:17 建的 @GlideModule 空类）在 compiler 移除后成为无生成器的死代码——无害（运行时 Glide 反射扫描空模块），但按注释精神应删。**未擅自删并行会话文件**，标注待用户/并行会话决定

### 结论
K5 以「移除空转依赖」定案。Glide 运行时不需要 compiler（靠反射扫描 @GlideModule），功能零影响，构建少一个空转注解处理器。

---

## 三、C2 · 纯音乐占位识别为无歌词（本轮实现）

### 背景
网易云无词曲返回带时间戳的占位（如 `[00:00.00] 纯音乐，请欣赏`），被 getLyrics 当成有效歌词提前 return，LRCLIB 兜底永远到不了（第 5 轮真机穷举 13 曲风 100+ 首 0 首命中兜底）。

### 并行会话已实现（本轮核查）
- `isInstrumentalPlaceholder(lrc)`（MusicRepository.kt:1262）：去时间戳后非空行 ≤3 且每行命中关键词 → 占位；防误杀（正常歌词几十行不可能误判）
- 三处接入：QQ meting.mikus.ink（:1080）、meting 主链（:1111）、R1 跨源（:1139）

### 本轮补全（2 处）
1. **`existingLrc` 入口（getLyrics:1055）**：已缓存歌词命中占位时不返回，继续走 meting → 跨源 → LRCLIB 全链兜底。防御性补全（当前所有调用点 existingLrc 传 null），但语义正确
2. **关键词补全（isInstrumentalPlaceholder:1268-1272）**：原列表 `纯音乐/请欣赏/instrumental/纯音` 缺「暂无歌词」「没有歌词」（QQ 等其他源占位形式），已补

### 验证
Python 等价复刻判定逻辑（实际代码 TIMESTAMP_TAG_REGEX=`\[[^\]]*\]`）：

| 用例 | 期望 | 实际 |
|------|------|------|
| `[00:00.00] 纯音乐，请欣赏` | 占位 | PASS |
| `[00:00.00] 暂无歌词` | 占位 | PASS（补全后） |
| `[00:00.00] 此歌曲暂时没有歌词` | 占位 | PASS |
| 正常 4 行歌词 | 非占位 | PASS |
| 两行占位 | 占位 | PASS |

- `assembleDebug` BUILD SUCCESSFUL in 29s（Kotlin 真实重编）
- 空串判占位（`contentLines.isEmpty() → true`）在调用点已被 `isNullOrBlank()` 短路，无实际路径，不构成风险

### 闭环确认
`LyricsCache` 是**纯内存缓存**（LinkedHashMap，进程内）→ C2 修复后网络链路不再产出占位 → 新写入缓存皆为有效歌词，PlayerActivity 的缓存命中分支无需改动。

---

## 四、构建排障记录（并行会话竞态）

本轮遭遇 3 次构建失败，**全部为并行会话文件改动竞态**，非本轮代码问题：

1. `compileDebugJavaWithJavac`：DataBinding 找不到 `ui.view`/`ui.soundtrail` 包 → 并行会话移动文件中间态，`--rerun-tasks` 后消失
2. Room KSP 找不到 `CacheDao`/`CacheEntity`：`db/` 包 Kotlin class 数为 0 → Kotlin 增量编译 mtime 缓存错乱（文件 mtime 早于缓存），`--rerun-tasks` 强制全量后消失
3. AAPT `string/app_name not found`：资源任务单独跑无错 → 并行会话改 strings 的瞬态，重跑消失

**经验**：并行会话活跃期间，构建失败先重试/`--rerun-tasks`，不要急于改代码。`--rerun-tasks` 全量约 1m35s，可靠。

---

## 五、遗留

- `MelodyFlowGlideModule.kt` 是否删除（K5 收尾，待用户/并行会话定）
- `generateBaselineProfile` 真机生成更精准 profile（发版前可做）
- 待勾选池：`J4 J6`、`H5 H6`、`G1（yrc 逐字）`、`F3`、`G0/G2/G3/G4/G5`、`R7`、第 1 轮 `B/C3/D/E`
