# 第 19 轮落地 · C2 补全 + H5 + H6（含并行遗留构建修复）

日期：2026-08-10 09:17–09:30
用户指令：「继续」
基线：`29d624e`，工作区未提交 46→53 项（并行会话持续在改）

> 开工核查：C2 主体、K5 已被并行会话落地；本轮实际交付 **C2 跨源缺口补全 + H5 + H6**，并**修复并行会话遗留的 baselineprofile 插件构建阻断**。

---

## 一、本轮改动

### 1. C2 补全 [MusicRepository.kt] — 跨源回退占位拦截

并行会话已实现 `isInstrumentalPlaceholder()`（≤3 行非空且全命中占位关键词的防误杀判定），覆盖 meting 主路径（:1111）与 QQ 镜像站（:1080）。但**跨源 R1 回退**的 `otherResult`（原 :1138）漏了——同一占位失败模式（当前源有词但跨源命中「纯音乐，请欣赏」时仍会提前 return）。

补全：

```kotlin
// C2 补全: 跨源回退同样可能返回纯音乐占位，一并拦截继续落 LRCLIB
if (!otherResult.isNullOrBlank() && !isInstrumentalPlaceholder(otherResult)) return otherResult
```

### 2. H5 [assets/personas] — 删除 4 个 `(1)` 死资源副本

`persona-entc(1).jpg` / `persona-entr(1).jpg` / `persona-envc(1).jpg` / `persona-isvc(1).jpg`
（`ListeningStatsData.personaAsset()` 生成名永不带 `(1)`，grep 零引用；共 **1.55 MB**，git 可回溯）

### 3. H6 [app/build.gradle.kts] — release 开启 `isShrinkResources = true`

```
release {
    isMinifyEnabled = true
    isShrinkResources = true   // ← 新增
    ...
}
```

### 4. 顺带修复：baselineprofile 插件声明（并行会话遗留的构建阻断）

症状：`assembleDebug/Release` 直接 FAILED——`Plugin [id: 'androidx.baselineprofile'] was not found ... plugin dependency must include a version number`。

根因：并行会话（J3 模块化改造）在 `app/build.gradle.kts:10` 无版本应用该插件，根 build.gradle.kts 注释误称「AGP 8.1+ 内置插件无需版本」——**该插件并非 AGP 内置，必须声明版本**。

处理（最终状态，两次修正）：
- 根 `build.gradle.kts`：`id("androidx.baselineprofile") version "1.4.1" apply false`（并行会话已补齐，版本与 `benchmark-macro-junit4:1.4.1` 对齐）
- `app/build.gradle.kts`：**保留** `id("androidx.baselineprofile")`（无版本）——app 需要它解析 `baselineProfile(project(":baselineprofile"))` DSL（:171）；初次我误删插件行导致 `Unresolved reference: baselineProfile`，复查后恢复，并留档正确注释

---

## 二、验证

```bash
./gradlew.bat :app:assembleDebug :app:assembleRelease   # BUILD SUCCESSFUL in 50s（91 tasks）
```

| 项 | debug APK | release APK |
|---|---|---|
| 体积 | 35.23 MB | **21.51 MB**（上轮 23.85 MB → −2.34 MB）|
| personas `(1)` 副本 | 0 ✅ | 0 ✅ |
| 背景视频（scenery+mingchao）| 0.22/1.10/0.69/1.58 MB ✅ | 同 4 个，路径混淆为 `res/{T5,Xj,b3,ug}.mp4` ✅ |
| baseline.prof | 0（debug 正常不打包）| 2（`.prof`+`.profm`，J3 完好）✅ |
| 关键类（Player/Main/Splash/MusicService）| — | 全部在 dex ✅ |

- **无功能回归**：release 视频背景完整（AGP 资源路径混淆导致短名，不是丢失）；personas 8 个正式文件完好。
- **中途两次扰动均为并行会话干扰**：① R8 一次 `Compilation failed to complete`（并行会话改源码期间输入不一致，retry 即过）；② `app/build/outputs/apk/{debug,release}/` 一度被并行 `clean` 清空，重建后恢复。

---

## 三、未涉及

- **G1（yrc 逐字歌词激活）**：渲染层已就绪，需 `MusicRepository` 网易云 URL 加 `yv=-1` 取 yrc + YRC 解析为 LyricWord——中复杂度，留独立轮次
- J4（首页首帧）/ J6（mkdirs 主线程）/ F3 / G0/G2-G5 / R7 / B/C3/D/E 等仍在池

## 四、待办

- 真机回归建议：release 包安装 → 非鸣潮歌曲确认 scenery 视频背景正常（混淆路径不影响 `android.resource://` 解析）；听纯音乐曲目确认 LRCLIB 兜底现在会触发（C2）
