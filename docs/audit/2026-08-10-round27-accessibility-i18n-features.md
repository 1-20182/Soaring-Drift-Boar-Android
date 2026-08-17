# 第 27 轮审计报告 · 无障碍/国际化/设计一致性 + GitHub 功能扫描

> 时间：2026-08-10 21:05–22:30  
> 执行：自动化循环 · SeniorDeveloper Expert  
> 设备：120332d0（平板，1200×1892 可用）  

---

## 1. 本轮目标

前 26 轮已覆盖：缺陷扫描、歌词链路、架构、功能对标、资源与运行时、启动与电量、网络与缓存、数据持久化与权限、并发与线程安全、错误处理与用户反馈。  
本轮切换到一个**尚未审计的维度**：

- 无障碍（Accessibility）
- 国际化/文案一致性（i18n / Copy consistency）
- 设计系统一致性（Design tone / emoji / hardcoded strings）

并同步做一次 GitHub 热门音乐播放器功能扫描，为下一轮迭代提供候选功能池。

---

## 2. 基线验证

| 检查项 | 结果 |
|--------|------|
| `assembleDebug` | ✅ BUILD SUCCESSFUL（2m 6s，大部分 UP-TO-DATE） |
| `testDebugUnitTest` | ✅ 13 tests 0 失败 |
| 真机安装 | ✅ 包 `com.melodyflow.app` 已安装，可启动 |
| 设备字体缩放 | 测试前恢复为 `1.0`，测试期间调至 `1.3`，测试后恢复 `1.0` |

---

## 3. 静态审计结果

### O1 · 硬编码中文文案（布局层）

| 指标 | 数值 | 说明 |
|------|------|------|
| `strings.xml` 条目 | 82 条 | 仅含中英混合基础文案，无多语言 values 目录 |
| 布局中硬编码中文 `android:text` | **323 处** / 59 个布局文件 | 集中在设置页、首页、更多弹窗、曲库页 |
| 前 5 文件 | `activity_settings.xml`(77)、`fragment_home_v3.xml`(27)、`dialog_player_more.xml`(26)、`fragment_library.xml`(25)、`activity_listen_together.xml`(23) | 文案与代码严重耦合，后续翻译/文案 A/B 测试成本高 |

**风险**：所有文案写死在布局里，一旦要调整语气、做繁体/英文版，必须改 XML；且部分 XML 文案与 `strings.xml` 重复定义，易造成不一致。

### O2 · 无障碍 contentDescription 缺失

| 指标 | 数值 |
|------|------|
| ImageView / ImageButton 总数 | 110 个 |
| 已有 `contentDescription` | 101 个 |
| 缺失 | **18 个** |

缺失较多的文件：

- `activity_qq_login.xml`：6 个（7 图只 1 个带描述）
- `activity_netease_login.xml`：6 个（全部缺失）
- `fragment_search.xml`：2 个
- `item_home_card.xml`、`fragment_home_v3.xml`、`dialog_playlist.xml`、`activity_playlist.xml`：各 1 个

> TalkBack 用户无法识别登录页图标按钮的具体功能。

### O3 · 点击热区过小（<48dp）

Material Design 推荐可点击元素最小 **48×48dp**。扫描到 **15 个**不满足：

| 文件 | 控件 | 尺寸 | 用户影响 |
|------|------|------|----------|
| `activity_player.xml` | btnClose / btnFavorite / btnLyrics / btnMore / btnPrevious / btnNext / btnPlayMode / btnPlaylist / btnCloseLyrics | 36×36dp | 播放页顶部/底部高频按钮，易误触 |
| `dialog_playlist.xml` | btnClose | 40×40dp | 播放列表弹窗关闭 |
| `item_song.xml` | btnCache / btnFavorite | **28×28dp** | 歌曲列表最频繁操作，误触率最高 |
| `layout_mini_player.xml` | btnMiniPrevious / btnMiniPlay / btnMiniNext | 36×36dp | 迷你播放器 |

**关键发现**：

- `item_song.xml` 的缓存/收藏按钮仅 **28dp**，且 `padding` 为 0、`background` 是 `selectableItemBackgroundBorderless`，有效热区就是 28×28dp。
- 全代码库**没有任何 `TouchDelegate`** 做热区补偿。

### O4 · 文案调性：emoji 与“AI 味”

设计原则要求：避免 emoji、避免过度营销/撒娇语气。但代码中仍存在：

| 文件 | 场景 | 示例 |
|------|------|------|
| `MainActivity.kt:494-504` | 求 Star 弹窗 | 10 条撒娇文案，每条含 emoji（🥺✨🍜💖🌟😢🐱💕🎵） |
| `HomeFragmentV3.kt:145` | 首页问候 | 含 ☀ |
| `MainActivity.kt:494` | 同上 | 🥺 |
| `InfoPagerAdapter.kt:123` | 引导/信息页 | 🎉 |
| `PlayerActivity.kt:2033` | 播放器 | 🎵 |
| `LyricOverlayService.kt:154` | 悬浮歌词 | ♪ |
| `ListeningStatsActivity.kt:234` | 听歌统计 | ♪ |
| `MusicAstrologyData.kt:52` | 星座数据 | ♈ |
| `MusicAstrologyActivity.kt:293` | 星座页 | ★ |

**截图佐证**：首页大字号问候随机出现“人家舍不得你走！🥺”并带 💕，与“正式克制”的开发者视角冲突。

### O5 · 字体缩放适配

好消息：

- 全布局 `textSize` 均为 `sp`（277 处），无 `dp` 写死字体，**系统字体缩放会正常响应**。

问题：

- `item_song.xml` 中来源平台标签 `tvSource` 使用 **9sp**，即使默认尺寸也已偏小，大字体下几乎不可读。
- 大字体（1.3x）实测“我的”页：
  - 顶部“导入歌单/我的收藏/最近播放/本地歌曲/下载管理”分段控件空间吃紧；
  - “VIP” 小红标与歌名紧贴；
  - 底部迷你播放器文字被压缩。

---

## 4. 真机大字体压力测试

在设备 `120332d0` 上将系统 `font_scale` 从 `1.0` 调至 `1.3`，截取了首页、搜索页、播放页、“我的”页，测试后恢复 `1.0`。

| 屏幕 | font_scale=1.0 | font_scale=1.3 | 观察 |
|------|----------------|----------------|------|
| 首页 | `preview/fs10_home.png` | `preview/fs13_home.png` | 问候语换行正常；emoji 更突兀； banner 文字变大 |
| 搜索页 | — | `preview/fs13_current.png` | 文字清晰，无截断 |
| 播放页 | — | `preview/fs13_player_ok.png` | 黑色背景正常，控制按钮排布未崩，但 36dp 按钮在高龄/视障用户场景下偏小 |
| 我的页 | — | `preview/fs13_mine_ok.png` | 分段控件边缘吃紧；歌曲项 VIP 标贴字；28dp 收藏/缓存按钮过小 |

---

## 5. GitHub 热门功能扫描

使用 GitHub Search API，按 `music player android language:kotlin pushed:>=2026-07-10` 检索，并重点跟踪与 MelodyFlow 定位最接近的项目。

### 5.1 对标项目速览

| 项目 | ⭐ | 语言 | 与 MelodyFlow 相关点 |
|------|----:|------|----------------------|
| [PixelPlayerHQ/PixelPlayer](https://github.com/PixelPlayerHQ/PixelPlayer) | 6.0k | Kotlin | Material 3 Expressive，离线优先 |
| [RetroMusicPlayer/RetroMusicPlayer](https://github.com/RetroMusicPlayer/RetroMusicPlayer) | 5.2k | Kotlin | Material You、封面取色、通知稳定性 |
| [rukamori/ArchiveTune](https://github.com/rukamori/ArchiveTune) | 4.4k | Kotlin | 本地 + YouTube Music，外观设置 |
| [OxygenCobalt/Auxio](https://github.com/OxygenCobalt/Auxio) | 4.1k | Kotlin | Media3、本地播放器标杆 |
| [cwuom/NeriPlayer](https://github.com/cwuom/NeriPlayer) | 2.7k | Kotlin | **多源聚合 + 本地 + 歌词 + 自建同步，定位与本项目最重合** |
| [FoedusProgramme/Gramophone](https://github.com/FoedusProgramme/Gramophone) | 2.2k | Kotlin | Media3、Material Design、多语言翻译流程 |
| [zyrouge/symphony](https://github.com/zyrouge/symphony) | 1.7k | Kotlin | 9+、队列管理 |
| [sosauce/Chocola](https://github.com/sosauce/Chocola) | 1.0k | Kotlin | 离线、可爱风格、Weblate 翻译 |

### 5.2 近期 commit 透露的功能方向

| 项目 | 最近动向 | 可借鉴功能 |
|------|----------|------------|
| **NeriPlayer**（最 comparable） | 2026-08-10 启用默认淡入/交叉淡化；拆分设置页；优化启动阶段过渡 | **F1 淡入/交叉淡化播放**、设置页分栏 |
| ArchiveTune | 2026-08-09 新增“库与播放列表外观设置” | **F2 库/列表外观设置（紧凑/列表/网格）** |
| RetroMusicPlayer | 2026-07 新增“按加入日期排序专辑”；修复通知无限重生 bug | **F3 本地/历史按时间排序**、通知稳定性兜底 |
| Chocola / Gramophone | 持续通过 Weblate 更新翻译 | 建立 strings.xml 基线后接入社区翻译 |
| symphony | 2025 新增“添加到队列” | **F4 歌曲长按“下一首播放 / 加入队列”** |

---

## 6. 下轮可执行候选清单

按“高价值 + 低风险”排序，给每个候选一个编号，便于你在回复中勾选。

### O 系列：无障碍/文案/设计一致性（本轮新维度）

| 编号 | 内容 | 风险 | 预计改动 | 收益 |
|------|------|------|----------|------|
| **O1** | 将 15+ 布局中的高频硬编码文案抽入 `strings.xml`，统一命名空间（如 `settings_xxx`、`player_xxx`） | 低 | 约 20 个 XML 文件 + 少量 Kotlin | 为翻译/文案迭代扫清障碍 |
| **O2** | 补齐 18 处缺失的 `contentDescription`，登录页优先 | 低 | 7 个 XML | TalkBack 可用性 |
| **O3** | 扩大点击热区：`item_song.xml` 缓存/收藏按钮扩至 48dp（或加 padding/TouchDelegate）；播放页/迷你播放器 36dp 按钮同理 | 低 | 3-4 个布局 | 显著降低误触率 |
| **O4** | 重写求 Star 弹窗文案，移除所有 emoji，语气改为正式克制；清理 HomeFragment/PlayerActivity 等处的 emoji | 低 | 2-3 个 Kotlin 文件 | 符合设计基调红线 |
| **O5** | 大字体适配：分段控件可滚动/自动换行；`tvSource` 最小字号 11sp；歌曲项 VIP 标增加 margin | 中 | 3-4 个布局 | 系统字体缩放场景不崩 |

### F 系列：从 GitHub 扫描得到的功能灵感

| 编号 | 内容 | 风险 | 预计改动 | 收益 |
|------|------|------|----------|------|
| **F1** | 播放淡入/交叉淡化（Fade-in / Crossfade），默认开启，设置里可关 | 中 | `MusicService` ExoPlayer `setAudioAttributes` / `Crossfade` 或自定义音量渐变 | 对标 NeriPlayer，提升高级感 |
| **F2** | “库与播放列表外观设置”：紧凑/列表/网格三态 | 中 | LibraryFragment + 设置项 + Adapter 多 viewType | 对标 ArchiveTune |
| **F3** | 本地/历史/收藏支持“按加入时间排序” | 低 | Room DAO + UI 排序选项 | 对标 RetroMusicPlayer |
| **F4** | 歌曲长按菜单新增“下一首播放 / 添加到队列末尾” | 中 | `MusicService` queue + UI menu | 对标 symphony |

---

## 7. 建议执行顺序

若你回复“继续 / 按你的想法来”，我将按以下顺序自动落地：

1. **O4**（移除 emoji）— 10 分钟，影响文案基调，立竿见影。
2. **O3**（热区扩大）— 20 分钟，用户体验直接提升。
3. **O2**（contentDescription）— 15 分钟，无障碍合规。
4. **O1**（文案抽 strings.xml）— 40 分钟，为后续翻译奠基。
5. **F3**（按加入时间排序）— 30 分钟，功能增量。
6. **F4**（添加到队列）— 60 分钟，功能增量。
7. **F1**（淡入/交叉淡化）— 90 分钟，高级感。
8. **O5**（大字体适配）— 60 分钟，收尾。
9. **F2**（库外观设置）— 120 分钟，可选。

---

## 8. 交付物

- 本报告：`docs/audit/2026-08-10-round27-accessibility-i18n-features.md`
- 截图：`preview/fs10_home.png`、`preview/fs13_home.png`、`preview/fs13_player_ok.png`、`preview/fs13_mine_ok.png`、`preview/fs13_current.png`

---

## 9. 下轮待办

- 等待你勾选编号或回复“继续”。
- 若 24 小时内无回复，自动进入下一轮新维度审计候选：深色模式/系统主题适配、权限授权链路、后台播放保活边界。
