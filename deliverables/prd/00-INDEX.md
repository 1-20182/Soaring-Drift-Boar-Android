# MelodyFlow 新周期 PRD 总览（P0 设计文档）

> 产出阶段：PM（许清楚）/ 设计。本文档集为「设计先行」交付物，后续按 PM→Architect(高见远)→Engineer(寇豆)→QA(严过关) 四阶段 SOP 派单实现。
> 生成时间：2026-08-27（当前版本 v1.7.0 / versionCode 30922）。

## 一、范围

用户本轮确认纳入下一周期的新功能与基础工程项：

| 编号 | 功能 | 类型 | 建议优先级 | PRD | UI 设计文档 |
|------|------|------|-----------|-----|------------|
| ROADMAP | **版本路线图 + 界面挂载总览 + 令牌勘误（设计闭环，先读）** | 规划 | — | [01-ROADMAP](01-ROADMAP.md) | [prototype-next](ui-design/prototype-next.html)（可交互设计稿） |
| PERF | 性能基线测量 + 整体整改 | 工程基建 | **P0（地基）** | [PERF-PRD](PERF-PRD.md) | — |
| B | 端侧 BPM 节奏引擎（跑步/专注/助眠自适应） | 音频智能 | **P0** | [FEAT-B](FEAT-B-BPM-Engine.md) | [UI-B](ui-design/UI-B-Runner-Sleep.md) |
| C | Aura 氛围空间（沉浸式极光） | 沉浸式视觉 | **P0** | [FEAT-C](FEAT-C-Aura-Space.md) | [UI-C](ui-design/UI-C-Aura-Immersive.md) |
| E | 谐波混音歌单（Harmonic Mixing） | 音频智能/队列 | P1 | [FEAT-E](FEAT-E-Harmonic-Mixing.md) | [UI-E](ui-design/UI-E-Harmonic-Queue.md) |
| F | 极光 Live Wallpaper / 音乐锁屏 | 沉浸式视觉/系统 | P1 | [FEAT-F](FEAT-F-Aurora-Wallpaper.md) | [UI-F](ui-design/UI-F-Wallpaper-Picker.md) |
| G | 听歌 DNA · 声纹年轮艺术图 | 数据资产/分享 | P2 | [FEAT-G](FEAT-G-Listening-DNA.md) | [UI-G](ui-design/UI-G-DNA-Art.md) |
| H | 本地库智能整理（重复去重/自动分类） | 实用/音频指纹 | P2 | [FEAT-H](FEAT-H-Smart-Organize.md) | [UI-H](ui-design/UI-H-Dedupe.md) |

## 二、设计红线（贯穿所有 PRD，不可违背）

- **LGA 视觉语言**：强制浅色 `MODE_NIGHT_NO`；软件整体背景 `--app-bg` = 粉金渐变(`#F6E0B4→#F0C2D0→#DAC8E0`)；玻璃卡 + 全圆角；品牌紫仅点缀。
- **4 个底部 Tab**（发现/搜索/资料库/我的）圆角风格，新增入口必须归属到既有 Tab 或二级页，禁止新增底部入口。
- **HomeFragmentV3 的 16 条 emoji 撒娇/活力文案 + Hero 逻辑（C1 硬约束）不可删改**，仅允许新增功能。
- 动画一律 `Choreographer` 实时墙钟驱动（`ui/anim/`、`res/anim/` 下 `lga_` 前缀），不受系统 `ANRIMATOR_DURATION_SCALE` 影响。
- 新代码目录受控：`ui/view/lga/`、`ui/anim/`、`res/anim/`，禁止新增 `ui/home/` 子包；UI 组件优先落在 `ui/view/lga/`。
- 内容创作不点名具体平台，统称「音乐平台/第三方音源/开放音源」。
- 版本号以 `AGENTS.md` 为唯一权威；任何安装/降级前先比 versionCode。

## 三、依赖与复用资产（已在 `app/src/main` 核实存在）

- **极光 GL 资产**：`AuraPulseShader` / `NebulaShader` / `PrismBeamShader` / `ShaderLibrary` / `SolarShader` / `MinimalLightShader` / `CosmicBackgroundView`（实现 `PlayerBackground`），`LgaAuroraBackgroundView`（LGA 版）。
- **实时频谱**：`MediaPlayer.getAudioSessionId()` → `Visualizer` FFT（无 RECORD_AUDIO 权限）。
- **播放/睡眠管线**：`MusicService` / `VolumeFader`（淡出）/ `SleepTimerActivity`。
- **音源插件**：`LxPluginManager`（多源解析）+ `CQ-5` 竞速；`CrossMatchAdapter`（跨源对比雏形）。
- **数据资产**：`MusicDatabase`（v16，迁移链 v5→v16）、`ListeningLogger`、`SoundTrail`、`MusicAstrology`、`GenderProfile`、`DailyRecommendEngine`/`Coordinator`、`MoodRadioActivity`、`EqualizerOverlay`、`LyricCardActivity`。
- **性能隐患点（PERF 整改对象）**：`MelodyFlowApp.onCreate` 主线程同步重活（repository/Auth×3/PluginManager/FontManager/UnplayableSongsHolder）；自建 `CoroutineScope`：`NextTrackPreloader`、`ListenTogetherManager`、`LyricOverlayService`、`SpectrumWidgetProvider`(+4x1/4x2)；OkHttp 连接回收（P2 审计项 63:7）；`MainActivity` 巨型类。

## 四、推进顺序建议

1. **第一轮（P0）**：PERF 基线测量 → B + C 实现。性能是地基，B/C 是用户点名的"新颖玩法"。
2. **第二轮（P1）**：E（依赖 B 的 BPM/Key 分析）、F（依赖 C 的极光渲染 + 系统壁纸 API）。
3. **第三轮（P2）**：G、H（音频指纹/艺术图，算法与计算较重，放后期）。

> 注：所有 PRD 的「验收标准」均为 P0 可测项，QA 须按 SOP 在真机 120332d0（1200×1920）做像素级/动态验证。
