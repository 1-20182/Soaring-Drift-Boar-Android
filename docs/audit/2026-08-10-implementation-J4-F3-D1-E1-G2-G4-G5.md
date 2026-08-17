# 第 21 轮实现报告：J4 + F3 + D1 + E1 + G2 + G4 + G5（七项全落地）

- 日期：2026-08-10
- 用户指令：「J4,F3,D1,G2,G4,G5,E1推进」——7 项全部推进
- 协作说明：J4/F3/E1（Callback 部分）已由并行会话实现，本轮核实；其余由本轮实现
- 验证：`assembleDebug` BUILD SUCCESSFUL + `testDebugUnitTest` 13 tests 0 failures

---

## 各项状态与改动

| 项 | 状态 | 说明 |
|----|------|------|
| J4 首页首帧 | ✅ 并行已做，本轮核实 | onViewCreated 首帧只绑首屏内容，`view.post{}` 延迟非关键 setup（Mosaic/音效/BeatAnalyzer/登录监听），保留 Hero Blur 同步 |
| F3 手动歌词匹配 | ✅ 并行已做，本轮核实 | MusicRepository:1202 LRCLIB 候选搜索 + PlayerActivity:1590 弹窗 + :1704 应用选定（解析+缓存+刷新） |
| D1 MusicRepository 拆分 | ✅ 本轮实现 | 新建 `LibraryRepository.kt`（收藏 F + 历史 G 集群），MusicRepository 保留同名方法委托，调用方零改动。删除 favoriteDao/historyDao 字段（-80 行），2403 网易云历史同步改走 `insertHistoryDirect` |
| E1 Android Auto | ✅ 本轮补媒体树 | 并行已实现 `MediaSessionCompat.Callback.onPlayFromMediaId`（song:{queueIndex}）；本轮补 `onLoadChildren` 媒体树（root→播放队列→歌曲 MediaItem，含封面 IconUri）。收藏/历史实体缺 source 字段无法可靠重建 Song，暂不暴露（如实记录） |
| G2 悬浮歌词 | ✅ 本轮实现 | 新建 `LyricOverlayService`（TYPE_APPLICATION_OVERLAY 可拖动窗口 + 500ms tick 按进度取当前行 + 歌词自取解析）；Manifest 加 `SYSTEM_ALERT_WINDOW` + service 声明；设置页「悬浮歌词」开关（未授权跳系统授权页） |
| G4 脱机模式 | ✅ 本轮实现 | `MusicService.playCurrentWithSource` 加脱机分支（只播缓存/本地文件，跳过全部网络解析，无缓存跳过本曲）；companion 加 `isOfflineModeEnabled`；设置页「脱机模式」开关。基础能力（缓存优先播放）原本就存在，本轮补齐开关与网络跳过 |
| G5 B站音源 | ✅ 本轮实现（API 待真机验证） | 新建 `BiliApi.kt`（Listen1 bilibili.js 移植：搜索 `search/type` + 播放 `playurl?fnval=16` DASH 最高码率音频轨，带 UA/Referer）；`MusicSource.BILI("bilibili","B站音乐")`；MusicRepository search/getSongUrl/getCharts/getOtherSource 四处分支接入 |

## 关键实现细节

### D1（拆分）
- `LibraryRepository(db)`：favoriteDao + historyDao 全部方法（getFavorites/addFavorite/isFavorite/clearFavorites/getAllFavoritesDirect + getHistory/getHistorySongById/addToHistory/clearHistory/insertHistoryDirect）
- MusicRepository 保留同名 12 个方法 → 一行委托；`db` 字段保留（其他集群仍用）
- 验证：`favoriteDao/historyDao` 在 MusicRepository 零残留

### E1（媒体树）
- `onLoadChildren("root")` → 「播放队列（N 首）」分类；`onLoadChildren("queue")` → playlist 的 MediaItem
- MediaItem：mediaId=`song:{index}`、title/subtitle、封面 IconUri（`song.getCoverUrl()`）
- 播放：Callback.onPlayFromMediaId（并行已实现）按索引 `playSong`
- 踩坑：`MediaDescriptionCompat` 在 `android.support.v4.media` 包（非 androidx.media）；`onPlayFromMediaId` 属于 MediaSessionCompat.Callback 而非 MediaBrowserServiceCompat

### G2（悬浮歌词）
- 窗口：`TYPE_APPLICATION_OVERLAY` + `FLAG_NOT_FOCUSABLE`，半透明黑底白字，可拖动（onTouch 更新 LayoutParams）
- 数据：`MainActivity.getLatestInstance()?.musicService` 取 currentSong/getCurrentPosition；歌词 `repository.getLyrics` 自取 + LyricParser.parse
- 生命周期：onCreate 建窗 + tick，onDestroy 移除窗口 + 取消 scope
- 设置：开关未授权跳 `ACTION_MANAGE_OVERLAY_PERMISSION`；授权后 startService；关闭 stopService + 持久化
- 已知限制：依赖 MainActivity 存活（App 前台播放场景成立）

### G5（B站音源）
- 搜索：`api.bilibili.com/x/web-interface/search/type?search_type=video`，标题剥 HTML 高亮标签
- 播放：`x/player/playurl?bvid=..&fnval=16`，取 dash.audio 中 bandwidth 最高轨的 baseUrl
- 接入点：search when 分支 / getSongUrl 顶部 BILI 分支（走直连不走 Meting）/ getCharts 空列表 / getOtherSource → NETEASE
- **已知限制（如实记录）**：无登录 Cookie 时高频请求可能 -412 风控 → 返回 null 由跨源兜底；播放 URL 是 DASH 音频段（非完整文件），依赖 B站 CDN 可用性

## 验证

| 项 | 结果 |
|----|------|
| `assembleDebug` | BUILD SUCCESSFUL in 13s |
| `testDebugUnitTest` | 13 tests / 0 failures / 0 errors |

## 待办池更新

- **本轮完成**：J4 ✅、F3 ✅、D1 ✅、E1 ✅、G2 ✅、G4 ✅、G5 ✅
- 剩余：R7（拆提交，需用户确认 git 操作）、M4（仅登记）、第 1 轮 D3（Media3 迁移评估，仅评估不动手）
- 建议下轮：**真机验证 G5（B站音源）/ G2（悬浮歌词）/ G4（脱机）**——三个新功能均为实机依赖型，编译通过不代表可用；以及综合回归
