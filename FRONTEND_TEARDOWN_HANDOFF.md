# MelodyFlow 前端拆解交接文档（2026-09-03）

> 背景：用户判定当前原生 Android 前端 UI 观感不达标，决定整体移除前端代码、交由专人重写 UI，
> 由本 Agent 保留播放/数据引擎并负责后续"接入"。本文档是给**前端专人的边界与接入点说明**。

## 0. 唯一保险（回滚用）
- 完整源码归档：`D:\melodyflow-android-archive-20260903`
  - 24289 个文件 / 2.154 GB / 0 失败，含被删前的全部 `ui/ adapter/ viewmodel/ widget/` 与原始 `AndroidManifest.xml`。
  - git 历史已损坏且当前 457 个改动未提交，此归档是**唯一可靠回滚点**。需要任何被删代码，从这里取。

## 1. 已删除（前端代码，一点不留）
源码包（整个删）：
- `app/src/main/java/com/melodyflow/app/ui/`（全部 Activity / Fragment / lga 视图 / anim）
- `app/src/main/java/com/melodyflow/app/adapter/`（RecyclerView 适配器，UI 胶水）
- `app/src/main/java/com/melodyflow/app/viewmodel/`（AAC ViewModel）
- `app/src/main/java/com/melodyflow/app/widget/`（桌面组件 Activity + AppWidgetReceiver）
- `app/src/main/java/com/melodyflow/app/recognizer/RecognizerFragment.kt` + `RecognizerCandidateAdapter.kt`（识别页 UI，仅删这两个）

资源：
- `res/layout/`、`res/layout-land/`、`res/layout-sw600dp/`（全部布局）
- `res/menu/`、`res/anim/`、`res/animator/`、`res/interpolator/`、`res/transition/`
- `res/drawable/` 中非白名单项（含 `bg_*`/`lga_*`/`mf_*` 全部玻璃资源，你嫌丑的那批）——仅留 12 个通知栏/启动图标
- `res/drawable-night/`（清空）、`res/drawable-nodpi/`（仅留 `app_icon.png`）
- `res/xml/shortcuts.xml` 与 4 个 widget info xml

Manifest：移除全部 `.ui.*`（~40 个 Activity / 13 个图标 activity-alias）/`.widget.*` 入口，不再有 LAUNCHER。

## 2. 已保留（播放/数据引擎，专人重写 UI 时直接复用）
- `service/MusicService.kt` —— 播放引擎（MediaBrowserService + MediaSession + 通知栏）
- `service/LyricOverlayService.kt` —— 悬浮歌词服务
- `data/` —— `MusicRepository`（音源解析 qijieya/injahow 多镜像串行）、各平台 API、Cache/Backup/SilentCache、LocalScan、KuGou/Netease/QQ API
- `db/` —— `MusicDatabase` + DAO（含日历事件/听歌日志，供桌面组件后端 `repository/WidgetRepository`）
- `model/` —— `Song` / `MusicSource` 等
- `audio/BpmAnalyzer.kt` —— 自动 BPM 分析
- `plugin/`（4 文件）、`recognizer/`（逻辑 4 文件：AcrCloud/AudioCapture/Result/SongRecognizer）、
  `recommend/`（DailyRecommend 协调器+引擎）、`repository/WidgetRepository`、`listentogether/`、`util/`（24 文件，含工具类）
- `MelodyFlowApp.kt`、`Changelog.kt`
- `res/values/`（主题/字符串/颜色/尺寸）、`res/xml/`（FileProvider/network_security/backup 规则）、`res/raw/`、`res/mipmap-*`、`res/color/`

## 3. 引擎 → UI 的已知悬挂引用（专人必须处理）
1. **`MelodyFlowApp.kt:52`** 调用 `com.melodyflow.app.ui.view.lga.LgaMotion.reducedMotion(this)`
   —— 已删类的减少动效闸门。重建一个等价的"是否开启减少动效"判断（读 SharedPreferences），
   或在新 UI 层接入时移除该行（保留 `forceAnimatorDurationScaleOne()` 反射调用即可）。
2. **`MelodyFlowApp.kt` 全局字体注入**（FontManager：Factory + 视图树遍历）引用 `ui.view` 包
   —— 属于 UI 层关注点，新 UI 重写时一并重建，本处仅保留 Application 级协程/崩溃处理骨架。
3. `MelodyFlowApp` 注释/字符串里提及 `MainActivity`/`SplashActivity`（仅文案与冷启动注释，非硬引用，可忽略）。

> 好消息：`MusicService` 未发现直接 import 任何已删 Activity —— 它通过 `MediaSession` + binder 与 UI 解耦，
> 专人重建 `PlayerActivity`/`MainActivity` 后，用标准 `MediaBrowserCompat`/`MediaController` 接回即可。

## 4. 接入方式（"你来接入"具体指什么）
- 专人交付新的 `ui/`（Activity/Fragment/布局/drawable）后，本 Agent 负责：
  1. 把新 UI 包挂回 `AndroidManifest.xml`（加回 launcher Activity + 各页面 Activity）；
  2. 确认新 UI 通过 `MusicService` 的 MediaSession/binder 接口取播放状态、下发控制指令；
  3. 回填 `res/values/themes.xml` 中新 UI 依赖的主题；修正 `MelodyFlowApp.kt:52` 的 reduced-motion 闸门；
  4. 跑 `assembleDebug` + 设备 120332d0（AI 验收机）验证启动/播放/通知栏/转场。
- 引擎侧**不改动** `MusicRepository` / `MusicService` 播放管线 / 数据库，只换视觉壳（与历史红线一致）。

## 5. 当前工程状态
- 工程此刻**无法独立编译**：无 launcher Activity、且 `MelodyFlowApp.kt` 有 1 处对已删 `LgaMotion` 的硬引用。
  这是预期状态（前端已抽空，等专人重写）。专人补回 UI 后由本 Agent 接入即可恢复。
- 版本号：`app/build.gradle.kts` 当前 `versionCode 30950`，对外 `versionName 1.7.5`（接入新 UI 后按 AGENTS.md 递增）。

## 6. 前端对齐规范（专人必读，先于写码）
- **权威 Brief**：`FRONTEND_ALIGNMENT_SPEC.md`（用户下达的 LGA v13 重建提示词，含 C1/强制浅色/动画/令牌/导航/逐页/组件/验收全套条款）。
- **资源路径（已实测，提示词原写有偏差已更正）**：
  - 真源原型：**`D:\UI\prototype-v13-glass.html`**（本仓库 `design-glass/` 已无，勿在仓库内找）。
  - 参考 Compose 实现真实路径：**`D:\UI\MelodyFlowGlass\app\src\main\java\com\melodyflow\glass\ui\`**（原提示词漏 `app/src/main/java/com/melodyflow/glass/` 前缀）；`screens/`、`components/`、`theme/Theme.kt` 在此下。
  - 被删组件取回：归档 `D:\melodyflow-android-archive-20260903\app\src\main\java\com\melodyflow\app\ui\`。
- **令牌必须先校正**：`app/src/main/res/values/tokens_aurora.xml` 现存为旧作废值，须按规范 §三 用 v13 值覆盖 `lga_*` 同名项（否则复现"观感不达标"）。
- **reduced-motion 闸门**：`MelodyFlowApp.kt:52` 调已删 `LgaMotion.reducedMotion`，重建等价判断（规范 §七末）。
