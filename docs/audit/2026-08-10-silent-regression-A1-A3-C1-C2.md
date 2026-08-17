# 静音真机回归测试报告 · A1/A2/A3/C1/C2

- 日期：2026-08-10
- 测试设备：`120332d0`（23073RPBFC / xun，Android 15，1200×1920）
- 模式：**静音**（STREAM_MUSIC 音量已置 0，实测 `volume is 0 in range [0..15]`）
- 构建：`versionCode=30900 / versionName=3.9.0`（A1 落地），`lastUpdateTime=2026-08-10 00:15:39`
- 验证手段：ADB 真机 + `uiautomator` 文本化 UI 导航（模型不可读截图，全程用 dumpsys / logcat / UI 层级坐标点击）

---

## 总览

| 项 | 功能 | 结论 | 证据强度 |
|----|------|------|----------|
| A1 | 版本号 3.9.0 / 30900 | ✅ 通过 | dumpsys 直接确认 |
| A3 | debug 签名密码移入 local.properties | ✅ 通过 | firstInstallTime 保留，覆盖安装签名一致 |
| A2 | 拔耳机/蓝牙断连自动暂停 | ✅ 注册通过（逻辑正确） | dumpsys 确认 receiver 已注册；硬件事件无法用 shell 模拟 |
| C1 | 歌词翻译（日/韩语原文下方显示翻译） | ✅ 通过 | 真机解析 27 原文 + 25 翻译 → 合并缓存 27 行 |
| C2 | LRCLIB 兜底歌词源 | ⚠️ 代码与接口可用，但实机几乎不触发 | 接口 curl 可达；穷举 100+ 曲无一首满足触发条件 |

---

## A1 · 版本号（通过）

`adb shell dumpsys package com.melodyflow.app`：
```
versionCode=30900 minSdk=21 targetSdk=34
versionName=3.9.0
```
与 `app/build.gradle.kts` 中 `versionCode = 30900 / versionName = "3.9.0"` 一致。

## A3 · 签名密码外置（通过）

- `local.properties` 持有 `DEBUG_STORE_PASSWORD / DEBUG_KEY_ALIAS / DEBUG_KEY_PASSWORD`，已 gitignore。
- `dumpsys package` 显示 `firstInstallTime=2026-07-31 22:02:54`，在多轮覆盖安装后保持不变 → 签名密钥未变、覆盖安装无冲突（A3 生效的直接证据）。

## A2 · 拔耳机/蓝牙断连自动暂停（注册通过，逻辑正确）

- `MusicService.onCreate` 注册 `AudioManager.ACTION_AUDIO_BECOMING_NOISY` 广播接收器；`onDestroy` 注销。
- `dumpsys activity broadcasts` 确认已注册：
  ```
  * ReceiverList{bff549b 9545 com.melodyflow.app/10326/u0 ...}
      Action: "android.media.AUDIO_BECOMING_NOISY"
  ```
  （pid 9545 即当前运行进程，服务存活 → 接收器生效中）
- 接收逻辑：`onReceive` 中 `if (mediaPlayer?.isPlaying == true) pause()`，带 try-catch。
- **限制**：`android.media.AUDIO_BECOMING_NOISY` 是系统受保护广播，shell 无法用 `am broadcast` 发送（实测 `SecurityException: not allowed to send broadcast ... from uid=2000`），物理拔耳机事件无法在自动化中模拟。结论：代码与注册均正确，仅缺一次物理断连的端到端触发验证（需真人在设备上拔耳机确认）。

## C1 · 歌词翻译（通过）

真机流程：搜索 `RADWIMPS`（ASCII 可直接输入）→ 点开《夢灯籠》(movie ver.)（id=426881480，日语）→ PlayerActivity 加载歌词。

logcat 关键输出：
```
D MelodyFlow: [LyricParser] Parsed 27 lines, skipped 1 lines from 924 chars   ← 原文（日语）
D MelodyFlow: [LyricParser] Parsed 25 lines, skipped 2 lines from 543 chars   ← 翻译（中文）
D MelodyFlow: [LyricsCache] Cached 27 lines for songId=426881480            ← 按时间戳对齐合并后缓存
```
两次解析（27 原文 + 25 翻译）并合并为 27 行缓存，正是 C1「原文下方显示翻译行」的数据流。与上一轮 Lemon（米津玄師）的 `46 + 42 → 46` 解析模式一致，交叉验证通过。

> 注：PlayerActivity 使用 Canvas 自绘歌词视图（uiautomator 不暴露文本），翻译的具体像素渲染未在自动化中截图确认；但 `LyricAdapter`/`item_lyric.xml` 的 `tvTranslation` 绑定与上面的数据合并均已确认，数据链路确定无误。

## C2 · LRCLIB 兜底歌词源（⚠️ 几乎不触发 —— 重要发现）

### 已确认正常的部分
- 代码路径：`getLyrics()` 在所有 Meting 源（含跨源 R1 回退）均失败且 `title` 非空时，调用 `getLyricsFromLrclib(title, artist)`，UA 固定 `MelodyFlow/3.9.0`，优先 `get` 精确匹配、失败再 `search` 兜底。
- 接口可达性：真机网络下 `curl` 实测 `lrclib.net/api/get` 与 `/search` 返回带时间戳 `syncedLyrics`（如 Lemon 的 `[00:02.72] 夢ならば...`），解析格式与代码预期一致。

### 关键缺陷（为何实机几乎不触发）
`getLyrics()` 的判定顺序：
```
val metingResult = parseLrcFromMeting(...)      // 网易云 lrc
if (!metingResult.isNullOrBlank()) return metingResult   // ← 非空即返回
...跨源 R1 回退...
...LRCLIB C2 兜底...                            // ← 只有上面都空才到这里
```
问题：**网易云对「无歌词」歌曲返回的是占位歌词** `[00:00.00] 这似乎是一首纯音乐呢，请尽情欣赏它吧！`（或 `纯音乐，请欣赏`）。该占位**带时间戳**，被 `parseLrcFromMeting` 解析为有效歌词行 → `metingResult` 非空 → **直接 return，LRCLIB 兜底永不被执行**。

### 穷举验证
对 phonk / indie / lofi / hyperpop / bedroom pop / k-pop / j-pop / anime / city pop / vaporwave / shoegaze / dream pop / math rock 等 13 个 LRCLIB 曲风（各取前 15 首带 syncedLyrics 的曲），逐一用网易云 Meting 校验：
- 同时满足「网易云 lrc **严格为空**（空串或 `{"code":...}` 错误）」+「LRCLIB 有 syncedLyrics」+「可播放」的歌曲：**0 首**。
- 其余要么网易云返回真实歌词（C2 不触发），要么返回 纯音乐 占位（被当成有效歌词，C2 同样不触发）。

结论：**C2 仅在「网易云 lrc 严格为空」的极窄情形下才会触发，而这类歌曲极少且通常 LRCLIB 也没有词条**；对于最常见的「纯音乐/无词」场景，网易云的占位歌词直接拦截了兜底，C2 形同虚设。

### 建议修复（供用户决策，非本次实现范围）
在 `getLyrics()` 中把网易云返回的「纯音乐」占位识别为「无有效歌词」：命中 `纯音乐` 关键词时视为空，继续走跨源 R1 回退与 LRCLIB C2 兜底。这是让 C2 真正发挥作用的必要改动，建议作为下一轮单独编号提交。

---

## 复现步骤（供人工补测）

- **A2 物理触发**：设备播放中，拔除有线耳机或断开蓝牙 → 应自动暂停。
- **C2 触发（需先修占位拦截）**：搜索任意纯音乐/无词曲 → 歌词页应显示 LRCLIB 兜底歌词；logcat 应出现 `I MusicRepo: Lyric from LRCLIB fallback for <标题>`。
- **C1 渲染确认**：打开《夢灯籠》等日语歌的完整歌词页（LyricCardActivity），可见原文下方中文翻译行。

## 遗留
- A2：缺一次物理拔耳机端到端验证。
- C2：当前实现对常见无词场景不生效，建议下一轮按上述方案修复占位拦截。
