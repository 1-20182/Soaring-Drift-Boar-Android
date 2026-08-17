# MelodyFlow 巡检第 3 轮：上轮改动复审 + 新增提案（待审核）

> 生成时间：2026-08-10 00:20 CST
> 本轮**未改动任何生产代码**。重点是对第 2 轮落地的 A1/A2/A3/C1/C2 做代码级复审，并给出下一批候选。
> 上轮已选并已实现的编号不再重复出现。

---

## 一、增量状态快照

| 指标 | 第 1 轮基线 | 本轮 | 变化 |
|---|---|---|---|
| Kotlin 文件数 | 168 | 168 | — |
| 代码总行数 | 40,096 | 40,297 | +201 |
| 单元测试文件 | 1 | 1 | **未增** |
| `MusicRepository.kt` 行数 | 2,580 | 2,675 | +95（God Object 继续变大） |
| TODO / FIXME | — | 3 | 低 |
| 最新提交 | `29d624e` | `29d624e` | **无新提交** |

工作区：16 个已修改文件 + 3 个新文件，全部未提交。内容横跨两批独立功能（歌词字体自定义 / A1-A3 + C1-C2）。

已核实无误的部分：Meting 多源 fallback 拦截器有 `encodedPath.contains("meting")` 守卫，**没有**误劫持 LRCLIB 与网易云直连请求；`MusicService` 已正确声明 `foregroundServiceType="mediaPlayback"`；导出的 15 个 Activity 均为图标别名，属正常用法。

---

## 二、复审发现的问题（新，均为本轮首次提出）

### R1　跨音源歌词回退沿用同源 ID —— 可能返回**完全不相干歌曲**的歌词

`MusicRepository.kt:1051-1057`

```kotlin
val otherSource = MusicSourceManager.getOtherSource(currentSource)
val otherResult = api.getLrc(server = otherSource.server, id = id)  // ← id 没换
```

换了 `server`，却沿用当前音源的 `id`。各平台 ID 空间互不通用，于是：

- 常见情况：对方平台不存在这个 ID → 返回空，白跑一次网络请求；
- 危险情况：对方平台恰好也有这个 ID → **返回另一首歌的歌词**，用户看到的是完全对不上的词，而且没有任何提示。

项目里其实已经有 `CrossSourceMatcher`（跨源**播放**链路用它按标题 + 歌手重新匹配 ID），歌词链路没有复用它。

修法：这一级先用 title + artist 在目标源搜出该源自己的 ID 再取词，搜不到就直接落到 LRCLIB。**工作量 S，风险低。**

### R2　LRCLIB 的标识性 User-Agent 被全局拦截器悄悄覆盖

`getLyricsFromLrclib` 里显式设了 `User-Agent: MelodyFlow/3.9.0`，但 `MusicRepository.kt:111-121` 的第一个拦截器无条件执行：

```kotlin
.header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; ...)")   // 无条件覆盖
if (originalRequest.header("Referer").isNullOrBlank()) { ... } // Referer 却做了判断
```

结果有两个：自定义 UA 被丢弃；lrclib.net 收到一个 `Referer: https://y.music.163.com/`（语义上是错的）。LRCLIB 官方文档明确要求调用方带可识别的 UA，用浏览器 UA 有被限流的风险。

同一个拦截器里 Referer 做了「已有则不覆盖」的判断，UA 没做 —— 属于一处内部不一致。修法照抄 Referer 那三行。**工作量 XS，风险低。**

### R3　QQ 歌词镜像站响应未关闭 —— 每首 QQ 歌曲泄漏一个连接

`MusicRepository.kt:1017-1023`

```kotlin
val response = client.newCall(request).execute()
val body = response.body?.string()?.trim()
if (...) return body     // ← Response 从未 close
```

同文件另有 5 处同样写法（660 / 1819 / 2354 / 2392 / 2434 行），是 AGENTS.md 里记着的历史低危项，这次 C1/C2 又新引入了同款。建议一并改成 `.use { }`。**工作量 XS，风险低。**

### R4　LRCLIB 数组反序列化未判空

`gson.fromJson(json, Array<LrclibTrack>::class.java)` 返回的是平台类型。LRCLIB 在异常时返回的是错误**对象**而非数组，此时结果为 null，紧接着的 `list.firstOrNull()` 触发 NPE。虽然被外层 catch 兜住不会崩，但走的是异常路径，日志会脏。加个 `?: emptyArray()` 即可。**XS。**

### R5　歌词翻译反查无缓存，每次切歌多 2 次网络往返

非网易云音源播放时，`getLyricTranslation` 要先 `api.search(server="netease", ...)` 反查 ID，再请求 tlyric。同一首歌反复播放就反复反查，结果完全不缓存。

修法：按 songId 做内存 LruCache；歌词本体已有 `CacheManager.cacheLyrics` 磁盘缓存，翻译可以挂靠同一套。**工作量 S。**

### R6　`registerReceiver` 未声明导出标志

`MusicService.kt:432`。`ACTION_AUDIO_BECOMING_NOISY` 属受保护系统广播，targetSdk 34 下有豁免、**不会崩**，但 lint 会报 `UnspecifiedRegisterReceiverFlag`，且一旦 targetSdk 提升语义就不明确了。改用 `ContextCompat.registerReceiver(..., ContextCompat.RECEIVER_NOT_EXPORTED)`。**XS。**

### R7　两批功能堆在同一个未提交工作区

「歌词字体自定义」和「A1-A3 + C1-C2」是两次独立迭代，现在挤在同一份 diff 里。任何一项要单独回滚，粒度都已经没了。建议拆成 2 笔提交落库。

### 延续未解（本轮复核仍存在）

- targetSdk 仍是 34，Google Play 要求 35
- `MusicRepository` 涨到 2,675 行，拆分方案在 AGENTS.md 里躺着没动
- 单元测试仍是 1 个文件对 40,297 行

---

## 三、新增功能提案（F 组 · 歌词链路继续做深）

选这个方向的理由：C1/C2 已经把网易云直连歌词接口和 LRCLIB 两条管道铺好了，下面几项都是在**同一条管道上加字段、加一层 UI**，边际成本远低于开新战场。

| 编号 | 功能 | 工作量 | 风险 | 说明 |
|---|---|---|---|---|
| **F1** | **罗马音（音译）歌词** | **S** | 低 | C1 已经在直连 `music.163.com/api/song/lyric`，URL 里把 `rv=-1` 加上，同一个响应里就会多出 `romalrc` 字段。时间戳对齐逻辑直接复用 C1 的 `LyricParser.parse(lrc, translation)`。日文歌跟唱刚需，二次元向用户感知极强。**本组性价比最高。** |
| **F2** | 歌词时间轴偏移调节 | S | 低 | 全项目零命中 `lyricOffset`。多源聚合特有痛点——同一首歌换个音源，音频起点差半秒，歌词就整体错位。±5s、步长 0.1s 的滑杆，按 songId 持久化。单源播放器没这个问题，我们有 |
| **F3** | 手动歌词匹配 | M | 中 | R1 修完仍会有匹配不准的情况。让用户手动搜索并选定歌词，LRCLIB 的 search 接口 C2 已经接好，只差一个选择弹窗 |
| **F4** | 原文 / 翻译 / 罗马音三行渲染 | S | 低 | F1 的配套。三行同屏时的字号层级与行距需要和已有 `LyricStyleManager` 打通，否则字体自定义会和翻译打架 |

### 上轮提出但未选的，仍然有效（不重复展开）

`B1` 音量归一化 · `B2` crossfade · `B3` gapless · `C3` 歌词卡片美化 · `D1` Repository 拆分 Phase 1 · `D2` 补单测 · `D3` Media3 迁移评估 · `E1` Android Auto · `E2` WebDAV 同步

> 提醒：`B2`/`B3` 在 MediaPlayer 上实现都很别扭，做之前建议先出 `D3` 的评估结论。

---

## 四、本轮建议

**第一梯队（建议直接批）：`R1 R2 R3`**
三项都是上轮代码引入或暴露的真实缺陷，R1 甚至会让用户看到错误歌词。合计工作量 S + XS + XS，风险全低。

**第二梯队（有余力就一起做）：`F1 F2`**
和 C1/C2 复用同一条管道，改动集中在两个文件里，做完歌词这块就基本补齐了。

**可顺手带上：`R4 R5 R6 R7`** —— 全是 XS，其中 R7 只是 git 操作。

---

## 五、请审核

回复要纳入本轮迭代的编号即可，例如：

- `R1 R2 R3` —— 只修缺陷
- `R1 R2 R3 F1 F2` —— 缺陷 + 罗马音 + 歌词偏移（**推荐**）
- `R1-R7 F1 F2 F4` —— 全清一遍歌词链路
- 也可以直接说「按建议来」，我执行 `R1 R2 R3 F1 F2`

收到编号后再动代码。
