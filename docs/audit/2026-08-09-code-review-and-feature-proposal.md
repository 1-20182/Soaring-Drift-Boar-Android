# MelodyFlow 代码状态审计 + 候选功能提案（待审核）

> 生成时间：2026-08-09 23:30 CST
> 本轮为自动化巡检第 1 次运行。**本文档仅供审核，未改动任何生产代码。**

---

## 一、代码状态快照

| 指标 | 数值 | 说明 |
|---|---|---|
| Kotlin 文件数 | 168 | — |
| 代码总行数 | 40,096 | — |
| 单元测试文件 | **1** | 覆盖率极低，40k 行仅 1 个测试类 |
| 资源文件 | 192 XML / 17 PNG / 4 MP4 | — |
| compileSdk / targetSdk | 34 / 34 | 距 Google Play 要求（35）已落后一档 |
| minSdk | 21 | 覆盖面广，但限制了部分新 API |
| 播放内核 | MediaPlayer + androidx.media 1.7.0 | **未使用 Media3/ExoPlayer** |

### 代码分布（行数）

```
ui             23,959  ←  60% 集中在 UI 层
data            6,425
util            2,704
service         1,672
adapter         1,330
widget          1,032
listentogether    889
db                858
viewmodel         642
model             297
repository         74
```

### 体量最大的 5 个文件

| 行数 | 文件 |
|---|---|
| 2,580 | `data/MusicRepository.kt` ← God Object，已在 AGENTS.md 中标记 |
| 1,951 | `ui/PlayerActivity.kt` |
| 1,607 | `service/MusicService.kt` |
| 1,363 | `ui/SettingsActivity.kt` |
| 1,295 | `ui/MainActivity.kt` |

### 工作区状态

- 分支有 6 个未提交改动（均为上一轮「歌词字体/字号自定义」功能，功能已在真机验证通过）
- 根目录堆积 20+ 个 `_verify_*.png` 临时验证截图、5 个 `_w*.xml`、`_pptx_build_tmp.py`，建议清理或加入 `.gitignore`

---

## 二、发现的问题

### P0-1　版本号回归：`versionCode=1` / `versionName="1.0"`，而实际已发布 3.9.0

`app/build.gradle.kts:19-20` 写的仍是脚手架初始值，但 `CHANGELOG.md` 顶部已是 `[3.9.0] - 2026-08-01`。

这不是一处笔误，它同时打断了 **3 条线上逻辑**：

1. **更新检查永远误报**
   `UpdateChecker.kt:127-128` 用 `compareVersions(latestTag, BuildConfig.VERSION_NAME)` 判断。
   `compareVersions("3.9.0", "1.0") > 0` 恒为 `true` → 用户即使装的就是最新版，也会一直被提示「有新版本可用」。

2. **升级说明弹窗永不触发**
   `MainActivity.kt:581` 的 `checkAndShowInfoDialog()` 比较 `last_version_code` 与 `BuildConfig.VERSION_CODE`。两者恒为 1 → 版本更新后的说明弹窗再也不会弹。

3. **收藏同步引导永久失效**
   `LibraryFragment.kt:467` 的 `FavoriteSyncManager.shouldShowSyncPrompt(versionCode)`。首次触发后写入 `markSyncPromptShown(1)`，此后任何版本都不再提示。

4. 附带：设置页「关于」显示的版本号是 `1.0`（`SettingsActivity.kt:705`）。

> ⚠️ 修复时需注意：`versionCode` 必须设为**大于历史已发布 APK 的值**，否则老用户无法覆盖安装。需要先确认历史发布包实际使用的 versionCode。

### P0-2　拔耳机 / 蓝牙断开不会自动暂停

全局检索 `AUDIO_BECOMING_NOISY`、`HEADSET`、`BluetoothDevice` —— **零命中**。

`MusicService` 已正确处理 `AudioFocus`，但音频焦点**不覆盖**耳机拔出场景。后果是：用户拔下耳机或蓝牙耳机断连时，音乐会立刻切到外放继续播。这是几乎所有主流播放器都会处理的标准行为，属于可感知的体验缺陷。

### P1-1　签名密码明文提交到 Git

`app/build.gradle.kts:40-42` 中 debug keystore 的 `storePassword` / `keyPassword` 以明文硬编码。release 配置已正确从 `local.properties` 读取，debug 这一处应保持一致。

### P1-2　测试覆盖近乎为零

40,096 行代码对应 1 个单元测试文件（`MusicApiParseTest`）。当前所有回归验证依赖真机手测，迭代速度会随代码量增长持续下降。

### P2　已知技术债（延续自 AGENTS.md，本轮复核仍存在）

- `MusicRepository` 2,580 行 / 62 函数 / 18 个职责集群，仍是 God Object
- `execute().body?.string()` 链式调用未 `use{}`（多处，body 为 null 时边界泄漏）
- `CacheManager.kt:258,293` loadBitmap 的 Response 未 `use{}`
- `MusicRepository.kt:711` `verifyMetingUrlFormat` 中的 `runBlocking` 自检死代码

---

## 三、候选功能提案

调研范围：本周 GitHub Kotlin 热门榜 + 定向检索 star>800 且近 6 个月活跃的 Android 音乐播放器项目。重点对标 **NeriPlayer**（多源聚合 + 富歌词，定位与 MelodyFlow 最接近）、**PixelPlayer**（Material 3 + Media3）、**Gramophone**（Media3 标准实践）。

已逐项核对现有代码，**排除**了 MelodyFlow 已实现的功能：逐字歌词渲染、倍速播放、睡眠定时、歌词卡片分享、均衡器、一起听、桌面小组件、听歌统计、本地备份、多源跨源回退。以下均为**真实缺口**。

### A 组 · 缺陷修复（建议本轮优先）

| 编号 | 功能 | 工作量 | 风险 | 说明 |
|---|---|---|---|---|
| **A1** | 修正版本号并恢复 3 条失效逻辑 | S | 低 | 见 P0-1。需先确认历史 versionCode |
| **A2** | 拔耳机 / 蓝牙断连自动暂停 | S | 低 | 见 P0-2。注册 `ACTION_AUDIO_BECOMING_NOISY` 接收器 |
| **A3** | debug 签名密码移入 `local.properties` | S | 低 | 见 P1-1 |

### B 组 · 播放体验增强

| 编号 | 功能 | 工作量 | 风险 | 说明 |
|---|---|---|---|---|
| **B1** | 音量归一化（按曲响度均衡） | M | 中 | **多源聚合播放器的典型痛点**——不同音源码率/母带不同，切歌音量忽大忽小。用 `LoudnessEnhancer` 实现 |
| **B2** | 交叉淡入淡出 crossfade | M–L | 中 | 已有 `VolumeFader` 可复用，但 MediaPlayer 需维护双实例 |
| **B3** | 无缝播放 gapless | M | 中 | `MediaPlayer.setNextMediaPlayer()`，对现场专辑/古典体验提升明显 |

> 依赖提示：B2/B3 在 MediaPlayer 上实现起来都比较别扭。若打算做，建议先评估 D3（Media3 迁移）——迁移后这两项几乎是配置项即可获得。

### C 组 · 歌词增强（差异化方向，且能反哺内容传播）

| 编号 | 功能 | 工作量 | 风险 | 说明 |
|---|---|---|---|---|
| **C1** | 歌词翻译显示 | S–M | 低 | 音源接口本就返回翻译歌词字段，当前直接丢弃了。日/韩语曲目收益最大 |
| **C2** | LRCLIB 兜底歌词源 | S–M | 低 | 免 key 的开源歌词库，专治「所有音源都搜不到歌词」。作为现有歌词链路的最后一级 fallback |
| **C3** | 歌词卡片分享美化 | M | 低 | 已有基础能力。强化后是**用户自发传播的钩子**，与小黑盒内容策略直接协同 |

### D 组 · 架构与质量

| 编号 | 功能 | 工作量 | 风险 | 说明 |
|---|---|---|---|---|
| **D1** | MusicRepository 拆分 Phase 1 | M | 中 | 只抽收藏 / 历史 / 待播三个封闭集群，AGENTS.md 已有完整方案，不碰播放解析层 |
| **D2** | 补核心链路单元测试 | M | 低 | 优先覆盖跨源回退、缓存校验、歌词解析 |
| **D3** | Media3 / ExoPlayer 迁移评估 | XL | 高 | 一次性拿到 gapless、crossfade、流媒体缓存、格式支持、Android Auto 完善。**建议先只做技术评估，不动手** |

### E 组 · 生态扩展

| 编号 | 功能 | 工作量 | 风险 | 说明 |
|---|---|---|---|---|
| **E1** | Android Auto 适配完善 | M | 中 | `MusicService` 已继承 `MediaBrowserServiceCompat`，骨架在，缺媒体树与车机测试 |
| **E2** | WebDAV 云端备份同步 | M | 中 | 现有备份仅本地文件，换机迁移不便 |

---

## 四、本轮建议

按「确定收益 / 工作量」排序，建议本轮先做 **A1 + A2 + A3**：三项都是 S 级工作量、低风险，但 A1 和 A2 修的是用户能直接感知的缺陷。

若还有余力，追加 **C1 + C2**（歌词链路补强，低风险、差异化明显）。

**B 组请先决策 D3**：如果中期打算迁 Media3，B2/B3 就不要在 MediaPlayer 上重复投入。

---

## 五、请审核

请回复要纳入本轮迭代的编号，例如：

- `A1 A2 A3` —— 只修缺陷
- `A1 A2 A3 C1 C2` —— 缺陷 + 歌词增强（推荐）
- `D3` —— 只做 Media3 迁移可行性评估，输出评估报告

也可以直接说「按建议来」，我会执行 A1+A2+A3。收到确认后再动代码。
