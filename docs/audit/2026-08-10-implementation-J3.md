# 第 18 轮实现报告：J3 Baseline Profile（启动性能，零业务代码改动）

- 日期：2026-08-10
- 依据：`docs/audit/2026-08-10-round8-startup-power-audit.md`（J3：APK 无 `baseline.prof`，`profileinstaller` 零命中）
- 用户指令：「继续」（上一轮推荐 J2+J3；开工确认 J2 已由第 17 轮落地，本轮实际实施 J3）
- 性质：**纯构建配置 + 规则文件，零业务代码改动**

---

## 背景（第 8 轮审计结论）

冷启动实测 2.4s（debug 包），首帧 measure/layout 独占 1.18s。项目完全没有 Baseline Profile：
- `profileinstaller` 依赖零命中
- APK 内无 `baseline.prof`
- 启动热路径类（Application/Activity/Fragment）全部走解释器 + JIT 预热，每次冷启动重复预热

Baseline Profile 让启动热路径类在**安装时**（Android 13+ 自动；7-12 由 profileinstaller 主动编译）预编译成 AOT，冷启动跳过 JIT 预热，可显著降低首帧耗时。

## 改动内容

### 1. `app/build.gradle.kts` — 加 profileinstaller 依赖

```kotlin
// J3: Baseline Profile——启动热路径 AOT 预编译（Android 7-12 需 profileinstaller 主动编译，
// 13+ 安装时自动读取；规则在 app/src/main/baseline-prof.txt）
implementation("androidx.profileinstaller:profileinstaller:1.3.1")
```

### 2. `app/src/main/baseline-prof.txt` — 启动热路径规则（73 行）

覆盖 4 组：
- **Application/启动**：`MelodyFlowApp`、`SplashActivity`（onCreate/onResume）、`MainActivity`（onCreate + 5 个 setup*）
- **首页/列表**：`HomeFragmentV3`（onCreateView/onViewCreated）、`LibraryFragment`、`LocalSongsFragment`、`InfoPagerAdapter`
- **播放链路**：`MusicService`（onCreate/onStartCommand）、`PlayerActivity`
- **数据层 + 常用依赖**：`MusicDatabase`/`MusicRepository`/`LyricsCache`、Glide/OkHttp/Gson/Room/coroutines/material 核心类

## 关键踩坑（AGP 8.5 格式约束）

第一次 release 构建失败：
```
> Task :app:expandReleaseArtProfileWildcards FAILED
> Error parsing baseline-prof.txt : baseline-prof.txt:1944:1 error:
  Class rules don't support flags, but 'HSP' were specified
```

**根因**：类级规则写成 `HSPLcom.melodyflow.app.MelodyFlowApp`（带 HSPL 前缀），但 AGP 8.5 的 ArtProfile 解析器只允许**方法级规则**带 flags。报错行号 1944 是合并展开后的行号（app 规则排在依赖库 profile 之后，2005 行合并文件里我的文件从 1940 行开始），最初误以为是依赖库问题。

**修正**：
- 类级规则 → `Lcom.melodyflow.app.MelodyFlowApp;`（L 前缀 + 分号，无 flags）
- 方法级规则 → `HSPLcom.melodyflow.app.ui.MainActivity->onCreate(android.os.Bundle)`（保留 flags）

## 验证

| 验证项 | 结果 |
|--------|------|
| `assembleDebug` | BUILD SUCCESSFUL in 17s（依赖解析正常） |
| `assembleRelease` | 第一次 FAILED（格式错误）→ 修正后 **BUILD SUCCESSFUL in 44s** |
| APK 内产物 | `assets/dexopt/baseline.prof`（2183 B）✅、`baseline.profm`（212 B）✅、`META-INF/androidx.profileinstaller_profileinstaller.version` ✅ |
| release APK 体积 | 23.85 MB（minify 后） |

## 效果说明与验证建议

- **Android 13+**：安装时系统自动读取 `baseline.prof` 编译，无需额外动作
- **Android 7-12**：profileinstaller 库在 app 启动后台线程执行 profile 编译（首启可能慢一点，后续冷启动受益）
- 冷启动收益建议真机对比：安装本 release APK 后 `adb shell am start -W -S` 对比冷启动 `TotalTime`（debug 包基线 2421/2378/2353 ms）
- 规则覆盖是**静态手写**的近似值；更精确的做法是 BaselineProfileRule + `generateBaselineProfile` 任务跑真机采集（需要设备 + 测试 APK，留给后续可选优化）

## 待办池更新

- **本轮完成**：J3 ✅
- 剩余：K5（Glide AppGlideModule，编译空转）、C2 修复（纯音乐占位误判）、H5/H6（personas 死资源 + shrinkResources）、G1（yrc 逐字歌词激活，渲染层已就绪）、F3/F4、G0/G2/G3/G4/G5、R7 拆提交、第 1 轮 B/C3/D/E
- 跨轮次最高优先（下轮推荐）：**K5（Glide 编译空转，构建配置级）· C2 修复（用户可见）· G1（逐字歌词，渲染层已就绪）**
