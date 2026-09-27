# MUSIC_ANALYSIS.md — 现有音频架构分析（Music Intelligence 前置调研）

> 日期：2026-09-21
> 目的：为「统一音乐智能层 music-intelligence」做前置调研，厘清现有数据流、瓶颈与可复用点，确保新层**只做抽象不做平行管道**。
> 结论先行：本项目**已具备** ExoPlayer→PCM→FFT→band 能量的完整实时管线（单一分析路径），新建层应**订阅既有引擎产出**聚合出 `MusicFeature`，而非再造一条 PCM+FFT。

---

## 1. ExoPlayer 架构

入口 `com.melodyflow.app.service.ExoPlayerEngine`（MediaPlayer 兼容替身，供 `MusicService` 使用）。

- 播放器：media3 `ExoPlayer` 单例构建（`ExoPlayer.Builder`），`WAKE_MODE_LOCAL`、默认 AudioAttributes。
- 渲染器工厂：重写 `DefaultRenderersFactory.buildAudioSink(...)`，在 `DefaultAudioSink.Builder` 上 `.setAudioProcessors(arrayOf(pcmProcessor, pianoProcessor))` 注入两个**透传式处理器**。
  - `PcmAudioProcessor`：可视化波形用（降混+降采样）。
  - `PianoCaptureProcessor`：AI 钢琴谱连续 PCM 采集。
- media3 1.4.x 已取消 `buildAudioProcessors` 扩展点，只能以 `buildAudioSink` + `DefaultAudioSink.Builder.setAudioProcessors` 注入——这是当前架构**唯一**的 PCM 掐点。
- 音频会话：`player.audioSessionId`，失败回退随机值（供 LoudnessEnhancer 绑定）。
- 无 Android Visualizer、无 `RECORD_AUDIO` 权限，音频来源 = **解码链路真实 PCM**，天然规避 MIUI offload 旁路与录音权限问题。

## 2. AudioSession

- 单一全局 `ExoPlayerEngine` 实例（`MusicService` 持有），`audioSessionId` 从 player 取。
- 分析链路不依赖 AudioSession：所有分析锚定解码后的 PCM，而非系统 `AudioRecord`（好——不受会话抢占影响）。
- 意味着「同时只有一路正在解码的音频」，分析层绑定单一路即可，无需多会话仲裁。

## 3. FFT 实现

`com.melodyflow.app.audio.MusicVisualizerEngine`：

- **大小**：1024 点，原地迭代基-2 Cooley-Tukey，无第三方依赖（自实现）。
- **窗函数**：预生成汉宁窗（`init` 一次），工作区 `re/im/window/acc` 全部复用成员数组 = **零每帧分配**。
- **处理链**：PCM(16-bit) → 单声道下混 → 汉宁窗 → 1024 点 FFT → 幅度谱 → 分频带能量(bass 20–250Hz / mid 250–4k / treble 4k–16k) + 整体 RMS(energy) → 一阶低通(attack 快/release 慢) → 软膝/AGC 归一 0..1。
- 采样率：取自 `PcmSource.sampleRate`（PcmAudioProcessor.onConfigure 写入），>1k 才用，回落 44.1kHz。
- **可听度模型**：`audible()` 把线性幅度按 -60dB~+6dB 映射到 0..1（dB 域，保证呼吸起伏）；频带用**带内总和 + 各自 AGC**（pk 峰值按 0.999 缓慢回落）——避免高频 bin 多被稀释、避免永久饱和。
- 触发频率：handlePcm 累积凑满 1024 样本跑一次 FFT，采样率 44.1k 下 ≈ 每 23ms 一拍 ≈ **~43Hz 发布**；主线程耗时 <1ms。
- **双通道输出**：`StateFlow`（Compose `collectAsState`）+ `@Volatile raw*`（View 侧 Choreographer 帧循环零协程读）。
- **生命周期门控**：`acquire()/release()` 引用计数——最后一个前台持有者 exit 时 `stop()`（后台零 FFT、零 StateFlow 写入）。

## 4. PCM 获取方式

- 掐点：`PcmAudioProcessor`（跑在 ExoPlayer 音频线程，`BaseAudioProcessor`）`queueInput` 时绝对下标读取 `inputBuffer`，捕获后**原样透传**（经独立 ByteArray 中转，规避 media3 自引用回收缓冲陷阱）。
- 处理链：1) 声道降混（立体声逐帧平均→单声道）；2) 降采样（每块 ≤1024 帧步进取样，覆盖整块分布，防高频大拷冲垮主线程）；3) 采样率上报 `PcmSource.sampleRate`。
- 支持 16-bit 与 Float 双编码分支（Float 输出开启时可视化不退化）。
- 投递：`PcmSource`（object 总线）一律 `mainHandler.post` 到主线程（已是主线程则同步）。
- **多订阅**：`listener`（特权，波形视图 feedPcmData）+ `extraListeners`（CopyOnWrite 注册表，分析型消费者）——`MusicVisualizerEngine` 就走 extra 槽。

## 5. 数据流向

```
ExoPlayer (音频线程)
  └─ PcmAudioProcessor.queueInput
        ├─ capture() → PcmSource.post(ShortArray)   [降混+降采样后]
        └─ 透传输出 → DefaultAudioSink（不改变音频）
             └─ PianoCaptureProcessor → PianoCapture 环形缓冲（AI 钢琴谱）

PcmSource (主线程总线)
  ├─ listener        → PcmWaveformView.feedPcmData（波形，自身 PcmWaveEngine 处理，非 FFT）
  └─ extraListeners  → MusicVisualizerEngine.handlePcm（1024 点 FFT → energy/bass/mid/treble）

UI 消费
  ├─ Compose：collectAsState 订阅 MusicVisualizerEngine.energy/bass/mid/treble（4 个 StateFlow）
  ├─ View：rawEnergy/rawBass/rawMid/rawTreble（@Volatile）
  ├─ GlassPulse/GlassClock：读 energy（液态玻璃呼吸）
  └─ PcmWaveformView：直接吃 PCM（波形，不经 FFT）

BPM（离线，独立路径）
  └─ PcmExtractor(MediaExtractor+MediaCodec 抽前60s) → BpmAnalyzer.detectBpm(自相关) → local_songs.bpm 落盘
```

## 6. 性能瓶颈

| 环节 | 现状 | 量级/风险 |
|---|---|---|
| FFT 计算 | 1024 点原位，主线程 <1ms @~43fps | 低。无每帧分配（成员缓冲复用） |
| 主线程投递 | PcmSource.post → mainHandler.post，每块一个回调链 | 中低。降采样已把每块压在 ≤1024 frames |
| StateFlow 发布 | 4 个 StateFlow 每 FFT 帧写一次；Compose 各自 collectAsState | 中。**多订阅并存**：energy/bass/mid/treble 四个 flow + raw 字段同步写 |
| 多消费者重复订阅 | 引擎被多个页面同时读取 | 中。无合并订阅，Compose 每 collector 各算一遍 |
| BPM 离线 | 抽 60s → 自相关 O(N²)（lag 窗口） | 一次性 IO 线程，首播有延迟，已异步 |
| GC | FFT 路径零分配；`out = ShortArray(...)` 每块在 PcmAudioProcessor 内新建 | 低。每块一个小数组，虽短命但主线程高频 |
| 曲目时长/8s 窗 | 在线 BPM 需滑动窗自相关 | 新增功能需控制频率 |

**核心结论**：FFT 本身已高度优化（零分配、引用计数门控、后台停机）。真正可提升点是 **UI 侧消费模型的碎片化**：同一份频谱数据被按 energy/bass/mid/treble 拆开多 flow 读取 + raw 字段，未来 beat/bpm/mood 又要加 flow——缺一个**统一模型 + 单一 StateFlow** 汇聚层。这正是 music-intelligence 的职责。

## 7. 功耗瓶颈

| 环节 | 现状 | 风险 |
|---|---|---|
| 后台空转 | `acquire/release` 引用计数：最后一个前台态离开即 `stop()` | 低。后台零 FFT / 零 StateFlow 写 |
| 无音乐 | PCM 停止投递 → 数值自然衰减到 0；`ProvideGlassClock` 无音乐回落 10fps 慢呼吸（`delay(100ms)`） | 低 |
| 有音乐常驻 | FFT ~43fps 常跑；GlassClock 跟屏 60fps 读 pulse | 中。纯需跟屏的自然成本 |
| 每 FFT 帧 publish | 4×StateFlow + 4×raw 字段每次 FFT 帧都写 | 中。写次数可减（见下） |
| BIBS 频率随内容 | 未按曲目/屏幕状态动态降档 | 可优化项：暂停停分析已由 release 覆盖 |

**结论**：现有架构功耗控制已相当好（引用计数 + 后台停机 + 无音乐降频）。新层的功耗目标不是"再造停机逻辑"，而是**继承既有停机 + 提供更细粒度 AnalysisMode**（见 MUSIC_INTELLIGENCE 设计）。

---

## 可复用清单（新层直接接管，不重写）

1. `PcmAudioProcessor` + `PcmSource`：PCM→主线程总线的完整链路。
2. `MusicVisualizerEngine`：FFT + 分频带 + AGC 归一 + 引用计数门控——**作为 FFTAnalyzer/EnergyAnalyzer 的真实实现来源**。
3. `BpmAnalyzer` + `PcmExtractor`：离线 BPM（供「缓存结果」）。
4. `PianoCaptureProcessor` + `PianoCapture`：连续 PCM 环形缓冲（PitchAnalyzer 预留层的输入锚点，Basic Pitch 已存在 tflite）。

## 新层需补齐（现有缺失）

- 统一特征模型 `MusicFeature`（energy/bass/mid/treble/beatStrength/bpm/mood/notes）。
- 单一 `StateFlow<MusicFeature>` 汇聚 + `rememberMusicFeature()`。
- 在线 Beat / 在线 BPM / Mood 分析器（当前只有离线 BPM）。
- PitchAnalyzer 接口与未来后端（CREPE/Basic Pitch/Onsets & Frames）预留。
- MusicFeature 驱动的 Pulse API，收敛「UI 直接读 energy/raw*」。
- 更细的 AnalysisMode（暂停/后台/熄屏变频）。

（本分析基于 2026-09-21 工作树现状，源文件：`service/ExoPlayerEngine.kt`、`audio/PcmAudioProcessor.kt`、`audio/PcmSource.kt`、`audio/MusicVisualizerEngine.kt`、`audio/BpmAnalyzer.kt`、`audio/PcmExtractor.kt`、`glass/liquid/gs/GlassPulse.kt`。）