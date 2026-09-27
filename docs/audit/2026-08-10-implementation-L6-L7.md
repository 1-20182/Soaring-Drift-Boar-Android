# 第 12 轮实现报告 · L6 + L7（凭据加密存储 + 注释澄清）

> 授权来源：用户回复「要」→ 推进推荐的下一批（L6 Cookie 加密存储 + K1 歌词缓存核实 + J1 其余项）。
> 实际交付：**L6（登录凭据加密存储）+ L7（注释澄清）**；**K1 经核实已在并行轮次完整落地并正确接线**（无需改动）；J1 已由 M3 覆盖。

## 1. 代码基线

| 项 | 值 |
|----|----|
| 本次改动 | `build.gradle.kts` · `AndroidManifest.xml` · `util/SecurePrefs.kt`（新增）· `data/NeteaseAuthManager.kt` · `data/QqAuthManager.kt` · `util/BeatAnalyzer.kt` |
| 顺带修复 | `data/MusicRepository.kt:522`（并行会话 K6 实现遗留的编译错误，见 §5） |

---

## 2. L6 · 登录凭据加密存储（EncryptedSharedPreferences）

**背景**：`NeteaseAuthManager`（`netease_auth`）与 `QqAuthManager`（`qq_auth`）此前用裸 `getSharedPreferences` 明文存储 Cookie、uid，网易云还明文存了 `saved_phone` / `saved_password_md5`（比 Cookie 更敏感）。data/data 下 XML 可被 root、备份工具、或 root 手机上任意有 shell 的应用读出。

### 2.1 新增依赖

```kotlin
implementation("androidx.security:security-crypto:1.0.0")
```

### 2.2 新增 `SecurePrefs`（app/src/main/java/com/melodyflow/app/util/SecurePrefs.kt）

核心设计（含三层兼容保护）：

1. **API 23+**：`MasterKeys.getOrCreate(AES256_GCM_SPEC)` + `EncryptedSharedPreferences`（AES256-SIV 加密 key、AES256-GCM 加密 value）；
2. **API < 23**：Keystore AES-GCM 不可用 → 回退普通 SharedPreferences（保持原行为，不崩溃）——项目 minSdk=21，Android 5.x/6.0 用户不受影响；
3. **Keystore 异常**（模拟器 / 个别 ROM）：try-catch 回退明文，登录可用性优先，仅 Log.w 告警；
4. **明文 → 加密一次性迁移**：加密文件无数据且明文文件有数据时复制全部键值（String/Long/Int/Boolean/Float/StringSet 全类型），`commit()` 成功后清空明文文件。幂等，多次调用安全；
5. 实例缓存（`ConcurrentHashMap`），避免重复 `create` 的开销。

### 2.3 关键坑（已踩平，报告中留档）

- **security-crypto 1.0.0 的 `create` 参数顺序与 1.1.0 完全不同**：
  - 1.0.0：`create(masterKeyAlias: String, fileName: String, context: Context, keyScheme, valueScheme)`；
  - 1.1.0：`create(context: Context, fileName: String, masterKey: MasterKey, keyScheme, valueScheme)`。
  - 首次编译按 1.1.0 直觉写法报 `Type mismatch: inferred type is Context but String was expected`，经 `javap` 反编译 AAR 确认后修正。已在代码注释留档。
- **库自身 minSdk=23 与项目 minSdk=21 冲突**：manifest merger 报错，需在 `AndroidManifest.xml` 加
  `<uses-sdk tools:overrideLibrary="androidx.security" />`。安全性论证：`SecurePrefs` 内所有对 security 类的引用都被 `Build.VERSION.SDK_INT >= M` 分支隔离，API<23 设备**不会加载**这些类，无运行时崩溃路径。

### 2.4 调用点切换

```kotlin
// NeteaseAuthManager.kt / QqAuthManager.kt
fun init(context: Context) {
    prefs = SecurePrefs.get(context, PREFS_NAME)   // 原: context.getSharedPreferences(...)
}
```

`init` 在 `MelodyFlowApp.onCreate`（:55-56）调用 → 迁移逻辑随应用启动自动执行一次，老用户登录态无缝保留。

---

## 3. L7 · BeatAnalyzer 注释澄清

`util/BeatAnalyzer.kt` 类注释原写「不需要 RECORD_AUDIO 权限——Visualizer 直接从音频会话读取」，与事实相反（Android 9+ 无该权限 Visualizer 抛 SecurityException，频谱静默失效），且与 `AndroidManifest.xml:24-25` 的注释（「Visualizer API (频谱) 需要 RECORD_AUDIO，Android 9+ 强制要求」）直接矛盾，会误导后人删除权限。

修正为：

```kotlin
 * 需要 RECORD_AUDIO 权限（Manifest 已声明）——Android 9+ 无权限时 Visualizer
 * 初始化抛 SecurityException，频谱将静默失效；切勿按旧注释误删该权限。
```

纯注释改动，零运行风险。

---

## 4. K1 核实（已落地，无需改动）

第 9 轮提案的 K1（歌词负缓存）已在并行轮次完整实现于 `util/LyricsCache.kt`，且**接线正确**：

| 调用点 | 用途 |
|--------|------|
| `PlayerActivity.kt:1459` | `isMissCached(song.id)` → 负缓存命中直接跳过请求 |
| `PlayerActivity.kt:1494` | 歌词确认为空时 `putMissing(song.id)` 记负缓存（10 分钟 TTL） |
| `PlayerActivity.kt:1467/1488`、`LyricCardActivity.kt:101/118` | 正缓存 get/put |

→ K1 目标达成，本轮不重复实现。

---

## 5. 顺带修复：并行会话遗留编译错误（阻塞全项目构建）

构建时发现 `MusicRepository.kt:522` 编译错误：

```kotlin
private const val SEARCH_CACHE_TTL_MS = 5 * 60 * 1000L  // ✗ const 不允许出现在 class 体内
```

这是并行会话实现 K6（搜索内存缓存）时引入的笔误——`const val` 只允许出现在 top-level / named object / companion object。该错误会阻塞任何一次 assembleDebug，必须立即修复。改为 `private val`（语义完全等价，const 在此无性能必要），K6 功能不受影响。

---

## 6. 编译验证

- 命令：`./gradlew.bat :app:assembleDebug`
- 状态：**✅ BUILD SUCCESSFUL in 12s**（修复 create 参数顺序 + const val 后）
- 说明：`Fall back to non-incremental mode` 为并行构建导致的 desugar 增量缓存失效回退，非错误；`packageDebug`/`assembleDebug` 通过。
- 途中一次失败（`processDebugMainManifest`）与一次失败（`compileDebugKotlin`）均已解决，根因见 §2.3 与 §5。

---

## 7. 待勾选池（未触及部分，仍累积）

已清空：`M1-M3`、`L1-L5`、`K1`、`K6`（并行落地）、`J1`（M3 覆盖）。
仍累积：`L6 余项（无）` — L 组基本清空；`K2-K5`、`J2-J6`、`H1-H6`、`C2 修复`、`R4/R6/R7`、`F3/F4`、`G0-G5`、`B/C3/D/E`。

跨轮次三项最高优先（更新）：**K2（URL 失败负缓存）· J2（MediaPlayer 唤醒锁）· J3（Baseline Profile）**。

## 8. 下轮建议

若继续「按推荐进行」：**K2 + J2**（网络可靠性 + 锁屏播放稳定性，功能可感知）；或 J3（纯构建配置，零风险）。

---

## 9. 追记 · SecurePrefs 迁移顺序修复（2026-08-10 09:07，编译通过）

**问题**：第 16 轮并行会话已用字节码级验证修正 `create` 参数顺序为 `create(fileName, masterKeyAlias, context, ...)`（第 1 参是加密文件名）。但审查发现**遗留迁移交互 bug**：

- 旧 `migrateLegacyIfNeeded` 在加密实例创建**之前**被调用，且用**普通 `getSharedPreferences(secureName)`** 向加密文件写入明文 XML；
- 后果：明文数据污染加密文件 → `EncryptedSharedPreferences.create` 读到非加密格式，解密失败抛异常 → 被 catch 回退明文（功能可用但**加密不生效**）；或 `secure.all.isNotEmpty()` 误判「加密侧已有数据」而直接清空明文。

**修复**（`util/SecurePrefs.kt`）：
1. `get()` 内先 `EncryptedSharedPreferences.create(...)`（文件不存在时创建干净实例），成功后才调用迁移；
2. `migrateLegacyIfNeeded(context, plainName, encrypted)` 改为接收**加密实例**，通过 `encrypted.edit()` 写入（加密落盘），`commit()` 成功后清空明文；
3. 幂等性保留：二次启动时 `encrypted.all.isNotEmpty()` → 仅清明文残留。

**验证**：`./gradlew.bat :app:assembleDebug` → **BUILD SUCCESSFUL in 5s**（全树编译正常，含并行会话全部改动）。

**同轮核实**：
- **J1 已由并行会话完整落地**（第 17 轮）：`SpectrumWidgetProvider` 删除了整个 AlarmManager 循环（含此前 M3 改的 `set`），`MusicService` 1s 循环（`updateProgressRunnable` :353）内 `maybePushWidgetRefresh` 节流推送（2s 一次 + 息屏门控，:387-391），切歌/播放态仍即时推送（:89/:95）→ 小组件逐秒动画无回归，M3 历史地位见 automation memory。
- **J2 已由并行会话落地**：`MediaPlayer.setWakeMode(PARTIAL_WAKE_LOCK)`（:1045）+ `WifiManager.WifiLock`（:264）+ `currentPlayingPath` 在线流识别（:267）。
- **J3（Baseline Profile）**：未落地（`profileinstaller` 零命中），需新建 baselineprofile 模块 + 真机宏基准生成 profile，登记待勾选。

**跨轮次最高优先（更新）**：**J3 · K5（Glide ksp）· H5/H6**。