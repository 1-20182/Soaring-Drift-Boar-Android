# Round 19 实现报告：G1 激活 yrc 逐字歌词（含并行遗留修复）

- 日期：2026-08-10 09:16–09:30
- 授权：用户「继续按照你的想法来」→ 按跨轮次最高优先 **K5 · C2 修复 · G1** 执行
- 结论：**K5、C2 已被并行轮次完整落地（核实无重复），本轮实际交付 G1 的完整激活 + 修复并行会话遗留的 2 处编译阻断**

---

## 一、开工核实（避免重复做）

| 提案 | 状态 | 证据 |
|------|------|------|
| K5（Glide ksp 空转） | ✅ 并行已删 | `app/build.gradle.kts` ksp compiler 行已移除，仅剩 Room 的 ksp；注释已留 |
| C2（纯音乐占位误判） | ✅ 并行已落地 | `isInstrumentalPlaceholder()` 已在 QQ meting 分支与 metingResult 判定双接线（L1080/L1111） |
| G1（yrc 逐字） | ⚠️ **只做了一半** | URL 已带 `yv=-1`、`attachWords` 已建，但**正则与真实 yrc 格式不匹配 → 逐字挂载实际空转** |

## 二、核心发现：并行实现的 yrc 解析是错的

**实测网易云真实 yrc 格式**（curl id=33894312）：

```
[12580,3470](12580,250,0)难(12830,300,0)以(13130,370,0)忘(13500,430,0)记(13930,570,0)初…
```

- 行级：`[行开始毫秒,行时长毫秒]`（纯毫秒整数、逗号分隔）
- 词级：`(词开始毫秒,词时长毫秒,序号)词文本`，词开始是**绝对毫秒**（与行开始一致）

而并行实现假设格式是 `[mm:ss.xx]词[mm:ss.xx]词`（`YRC_LINE_START_REGEX = ^\[(\d{2}):(\d{2})\.(\d{2,3})\]`）——与真实返回**完全不同**，`attachWords` 对每行都返回空、`wordsByLine` 恒空、最终原样返回，逐字渲染永不生效（功能上不崩，但 G1 等于没做）。

## 三、本轮改动（3 个文件 + 1 个新测试）

### 1. `util/LyricParser.kt` — attachWords 正则适配真实格式
- `YRC_LINE_REGEX = ^\[(\d+),(\d+)\](.*)$`：行开始毫秒直接作为匹配键（与 LRC `[mm:ss.xx]`→毫秒精确对应，实测 12580ms 精确命中）
- `YRC_WORD_REGEX = \((\d+),(\d+),\d+\)([^(]*)`：词开始毫秒直接作为 `LyricWord.time`
- 删除旧正则与 `parseTagTime`
- 语义保持：≥2 词才挂载、不匹配行原样保留、不可变返回

### 2. `data/MusicRepository.kt` — 修复 Triple/Pair 类型错误（编译阻断）
`getLyricExtras` 返回类型已改 `Triple<String?,String?,String?>`（并行改），但 3 处失败分支仍返回 `(null to null to null)`（Pair 类型，无 component3）→ **编译错误**。全部改为 `Triple(null, null, null)`（L1212/L1222/L1231）。

### 3. `ui/PlayerActivity.kt` — yrc 与开关解耦
原 `if (showTranslation || showRomanization) fetchLyricExtras(song) else (null to null to null)` 有两个问题：
- 用户关闭翻译+罗马音 → yrc 也拿不到（逐字失效）
- `(null to null to null)` 是 Pair，三变量解构编译错误

改为**始终调用** `fetchLyricExtras(song)`（一次请求同时取翻译/罗马音/yrc，网易云源仅 1 次请求）。

### 4. 新增单测 `app/src/test/.../util/LyricParserYrcTest.kt`（5 用例）
用**实测真实 yrc 数据**验证：① 真实格式挂载 8/7 词且时间戳精确；② null/空 yrc 原样返回；③ 单词行不挂载；④ 部分匹配时缺失行原样；⑤ 旧格式/垃圾文本不崩溃。**全部通过**。

## 四、并行遗留构建问题修复（本轮顺带）

| 问题 | 现象 | 修复 |
|------|------|------|
| `baselineProfile` DSL Unresolved | `--offline` 下脚本编译失败（L171） | 联网编译正常——offline 模式缺 AGP 脚本编译 artifact，非代码问题 |
| Room DAO 增量缓存不一致 | 483 个 `找不到符号`（`PlayHistoryEntity` 等） | 增量缓存损坏；`--rerun-tasks` 强制同步 ksp 生成与 Kotlin 类后消失 |
| 资源打包幽灵残留 | `avd_play_to_pause.xml is not a file nor directory` | 中断残留；`rm -rf app/build/intermediates/packaged_res processed_res` 后正常 |

## 五、验证

```
./gradlew.bat :app:assembleDebug                 → BUILD SUCCESSFUL（7s 增量）
./gradlew.bat :app:testDebugUnitTest --tests "com.melodyflow.app.util.LyricParserYrcTest" → BUILD SUCCESSFUL（5 用例全过）
```

## 六、收益与建议真机验证

- **收益**：网易云有 yrc 的歌曲（热门/新歌覆盖率高）播放页歌词从「行级线性填充」升级为「逐字卡拉OK填充」，`LyricStageView` 已就绪的逐字插值渲染（L162-169）首次真正吃到数据
- **真机验证建议**：播放一首带 yrc 的歌（如《第一次》，id=33894312 所在曲目）→ 观察歌词是否逐字点亮；Logcat 过滤 `LyricParser` 看 `attachWords` 挂载行数
- **遗留**：非网易云音源歌词仍为行级（R1 跨源拿到的也是行级 LRC）——yrc 目前仅网易云管道；网易云 `[00:11:95]` 这类冒号时间戳怪行仍会被 LRC 解析跳过（既有问题，非本轮范围）

## 七、改动文件

| 文件 | 内容 |
|------|------|
| `app/src/main/java/com/melodyflow/app/util/LyricParser.kt` | attachWords 正则适配真实 yrc 格式 |
| `app/src/main/java/com/melodyflow/app/data/MusicRepository.kt` | 3 处 `(null to null to null)` → `Triple(null,null,null)` |
| `app/src/main/java/com/melodyflow/app/ui/PlayerActivity.kt` | yrc 与翻译/罗马音开关解耦 |
| `app/src/test/java/com/melodyflow/app/util/LyricParserYrcTest.kt` | 新增 yrc 解析单测（5 用例） |
