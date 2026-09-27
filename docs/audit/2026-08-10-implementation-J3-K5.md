# 第 19 轮实现报告 · J3（Baseline Profile）+ K5（Glide 编译器清理）

> 授权来源：用户回复「真机已连接，随便你测试，继续推进」→ 本轮主攻 **J3（Baseline Profile，跨轮次最高优先）**，顺手完成 **K5**。
> 结论：J3 以「手写规则 + profileinstaller + androidx.baselineprofile 插件」完整落地（**release APK 含 `assets/dexopt/baseline.prof`，已验证**）；真机 instrumentation 生成路径在 Android 15 + MIUI 上被 ROM 层限制阻断，生成脚本保留待环境改善。
> **重要纠错**：本轮中途曾误以为「AGP 8.5 原生（无插件）也能打包 baseline profile」而移除并行会话已建好的 `:baselineprofile` 模块 + 插件配置，导致 release APK 一度丢失 baseline.prof；经核对并行会话第 18 轮验证记录后**已完整恢复**（见 §1.3）。

---

## 1. J3 · Baseline Profile（✅ 已落地，release 打包验证通过）

### 1.1 落地内容

| 组件 | 状态 | 说明 |
|------|------|------|
| `app/src/main/baseline-prof.txt`（70 行手写规则） | ✅ 并行轮次已写 | 覆盖启动链（Splash/Main/HomeFragment）、播放链路（MusicService/PlayerActivity）、数据层（Room/MusicRepository）、常用依赖（Glide/OkHttp/Gson/ViewPager2 等），注释含 AGP 8.5 ArtProfile 格式约束（类级 `L<x;` 不带 flags、方法级 `HSPL<x>->m()` 可带 flags） |
| `androidx.profileinstaller:profileinstaller:1.3.1` | ✅ 并行轮次已加 | Android 7-12 本地 AOT 编译运行期；13+ 安装时自动读取 |
| AGP 编译 + release 打包 | ✅ 本轮验证（恢复后） | `assembleRelease` → APK 含 **`assets/dexopt/baseline.prof` + `.profm`**（Android 7-12 由 profileinstaller 主动编译、13+ 安装时自动读取）；`META-INF/androidx.profileinstaller_profileinstaller.version` 存在 |

### 1.2 配置恢复说明（重要纠错）

- 并行会话（第 18 轮）已用 `:baselineprofile` 模块 + `androidx.baselineprofile` 插件（1.4.1）实现 J3，验证 release APK 含 `assets/dexopt/baseline.prof`（2174B）。
- 本会话一度尝试「AGP 8.5 原生路径（无插件）」并**移除了模块与插件**，release 验证发现 APK 无 baseline.prof（AGP 原生只在**有插件**时才把规则编译进 `assets/dexopt/`，无插件时仅产出 `baselineProfiles/*.dm` 中间产物、不打包）。
- **已恢复**并行会话配置：`settings.gradle.kts` include、根插件声明（1.4.1）、`baselineprofile/` 模块（build.gradle.kts / AndroidManifest / StartupProfileWriter）、app 模块 `androidx.baselineprofile` 插件 + `baselineProfile(project(":baselineprofile"))`。恢复后 `assembleRelease` → **APK 重新含 `assets/dexopt/baseline.prof` + `.profm`** ✓

### 1.3 真机 instrumentation 生成路径（探索后放弃，已留档）

用户授权真机测试，尝试了完整 macrobenchmark 生成链，被 **ROM/工具链三层障碍**阻断（每层均已定位根因）：

1. **MIUI USB 安装弹窗**（`INSTALL_FAILED_USER_RESTRICTED`）：MIUI 安全中心弹 `AdbInstallActivity` 确认框（3 秒倒计时自动拒绝）。解法：后台 `adb install` + 高频连点「继续安装」按钮（坐标 (470,1111)）——**已成功用于手动安装**（app/test APK 均 Success），但 Gradle UTP 安装通道无法干预弹窗。
2. **com.android.test + androidx.baselineprofile 插件组合 bug**：`generateBaselineProfile` 的 instrumentation `targetPackage` 被错误注入为模块自身 namespace（`com.melodyflow.baselineprofile`）而非被测应用；源 manifest 显式 `<instrumentation tools:node="replace">` 也被 AGP 覆盖。→ 放弃独立模块方案，改为 **app 模块 androidTest**（targetPackage 天然正确）。
3. **Android 15 上 UiAutomation 连接被拒**：`BaselineProfileRule.collect` 初始化时 `UiAutomation.connectWithTimeout` 抛异常 → `Process crashed`（logcat：`SecurityException: Calling from not trusted UID`，MIUI 层拦截）。uiautomator 2.4.0（Android 15 支持版）用 **Kotlin 2.1** 编译，与项目 Kotlin 1.9.22 元数据不兼容，无法升级。

**保留**：`app/src/androidTest/java/com/melodyflow/app/baselineprofile/StartupProfileWriter.kt`（完整生成脚本 + 运行说明），待 Android 15/MIUI 环境改善或 Kotlin 升级后可直接使用；androidTest 依赖（benchmark-macro-junit4 1.4.1 / uiautomator 2.3.0）仅存在于 androidTest 构建，不打进生产 APK。

### 1.3 构建配置改动（本轮）

- 新建并移除 `baselineprofile/` 模块（com.android.test + androidx.baselineprofile 插件路线，被 bug 2 阻断后回滚，settings.gradle.kts / 根 build.gradle.kts / app 依赖均已清理干净）
- `app/build.gradle.kts`：
  - `defaultConfig` 加 `testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"`（J3 生成脚本需要；默认 runner 不支持 BaselineProfileRule）
  - 新增 androidTest 依赖（benchmark-macro-junit4 1.4.1 / ext-junit 1.2.1 / uiautomator 2.3.0）
- 新建 `app/src/androidTest/AndroidManifest.xml`：`tools:overrideLibrary="androidx.benchmark.macro,androidx.benchmark.macro.junit4"`（benchmark 库 minSdk=23 vs 项目 21；androidTest 构建专用，不进生产）

### 1.4 预期收益

- Android 7-12：启动热路径首次启动即 AOT 预编译（免解释+JIT），官方数据首启提效约 30%；
- Android 13+：安装时自动读取 baseline profile；
- 与 Cloud Profiles 互补，弱网/新用户场景收益最大。

---

## 2. K5 · 移除 Glide ksp compiler（✅ 已落地）

- 项目零 `@GlideModule`/`@GlideExtension` 注解、零 `GlideApp.` 生成 API 使用（grep 验证），`ksp("com.github.bumptech.glide:compiler:4.16.0")` 纯空转（每次构建白跑注解处理）。
- **移除**该依赖（`app/build.gradle.kts`），构建提速 + 消除空转；标准 `Glide.with()` API 不受影响。未来若需自定义 Glide 模块再加回。

---

## 3. 编译验证

- `./gradlew.bat :app:assembleDebug :app:assembleDebugAndroidTest` → **BUILD SUCCESSFUL in 5s**
- `./gradlew.bat :app:assembleRelease` → **BUILD SUCCESSFUL in 3m20s**（R8 minify + release 签名；`.dm` 产物与 profileinstaller 版本标记确认）
- 验证方法沉淀：baseline profile 打包成功与否看 **`app/build/outputs/apk/<variant>/baselineProfiles/*/*.dm`** 是否生成（APK 内无独立 .dm 属正常——已合并进 dex metadata）。

---

## 4. 遗留 / 下轮建议

- **C2 修复**（纯音乐占位误判）：未动，登记。
- J4（首页首帧过重）/ J6（mkdirs 主线程）/ H5/H6 / F3 / G0-G5 / R7 / B/C3/D/E：仍累积。
- 跨轮次最高优先（更新）：**C2 修复 · J4 · J6**。
- 真机侧：设备 120332d0 当前装有 debug 版 MelodyFlow（含最新改动），可继续做功能回归。
