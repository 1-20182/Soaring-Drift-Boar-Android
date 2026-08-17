# Round 9 实现报告：K1 + K2 + K4（歌词收敛 / 缓存命中率 / 死代码清理）

- 日期：2026-08-10
- 依据：`docs/audit/2026-08-10-round9-network-and-cache-audit.md`
- 用户批准项：K1、K2、K4
- 状态：**全部完成，`./gradlew.bat :app:compileDebugKotlin` 通过（EXIT=0）**

---

## K1 歌词请求收敛（最高优先级，命中「无词歌曲卡顿/流量偏高」）

**问题**：`loadLyricsWithRetry(maxRetries=3)` 对 `null` 结果也零间隔重试（`delay` 只写在 `catch` 分支），单曲无词时每次进播放页完整重跑 6 段兜底链；`LyricsCache` 只缓存非空结果，`null` 永不落缓存。

**改动**（3 处，PlayerActivity.kt + LyricsCache.kt）：

1. **`LyricsCache` 增加负缓存**（`util/LyricsCache.kt`）
   - 新增 `missCache: LinkedHashMap<String, Long>`（songId → 确认无词时间戳）
   - `putMissing(songId)`：写入负缓存；容量与正缓存同上限（20），超限逐出最旧项
   - `isMissCached(songId)`：TTL 10 分钟，惰性过期（过期即删）
   - `put()` 命中时顺带清除对应负缓存项（这首歌后来有词了）

2. **`loadLyrics` 调用点**（`ui/PlayerActivity.kt`）
   - 新增 `lyricsInFlight = ConcurrentHashMap.newKeySet<String>()` in-flight 去重：同一首歌已有在途请求则跳过（快速切歌又切回不再打重复请求），`finally` 中移除
   - 缓存检查前先查 `isMissCached`：命中直接 `showNoLyrics()`，零网络请求
   - `lrcText` 为空时写 `putMissing(song.id)`，下次 10 分钟内不再请求

3. **`loadLyricsWithRetry`** 语义修正：`result` 为 null/空 → 立即 `return null`（整条兜底链确定查无，重试不会改变结果）；重试仅保留给异常路径（指数退避 1s/2s/3s 不变）

**效果**：无词歌曲请求数从「每次进入播放页 3×(6 段兜底链×镜像放大)」降为「首次完整 1 次 + 10 分钟内 0 次」。

## K2 OkHttp 磁盘缓存命中率（10MB 缓存从空转变生效）

**问题**：实测 Meting search/lrc/pic、QQ search 均不返回 `Cache-Control`，OkHttp 新鲜度为 0 从不写盘，`http_cache` 目录只写不读。

**改动**（`data/MusicRepository.kt`，client 构建段）：新增 **network interceptor**，对 `meting` 幂等只读接口按白名单注入 `Cache-Control`：

| type | TTL | 理由 |
|------|-----|------|
| `pic` / `lrc` | 6 小时 | 封面/歌词基本不变 |
| `playlist` / `toplist` / `song` | 10 分钟 | 歌单/榜单/单曲信息可能更新 |
| `search` | 5 分钟 | 搜索结果短时效 |
| `url`（及未知） | **不缓存** | 播放链接是 302 签名时效地址，缓存过期链接会直接播放失败 |

安全护栏：
- 只在响应码 200/203 时改写（Meting `type=url` 的 302 天然跳过）
- 上游已有 `Cache-Control` 则不覆盖（尊重源站）
- 顺带移除 `Pragma`/`Expires`，避免旧式头干扰

选 network interceptor 的原因：它位于 CacheInterceptor 之前执行，响应头改写发生在落盘判定之前，缓存才能写入（官方推荐做法）。

## K4 删除 CacheManager 位图死代码（纯删除，零风险）

**问题**：`CacheManager` 的位图子系统（`loadBitmap`×2 / `bitmapLruCache` / `evictBitmapFromCache` / `clearBitmapCache` / `calculateInSampleSize`）全项目零调用点（封面实际全走 Glide），还连带 AGENTS.md 登记的「loadBitmap Response 未 close」低危项。

**改动**（`data/CacheManager.kt`，-106 行）：
- 删除 3 个 import：`android.graphics.Bitmap` / `BitmapFactory` / `android.util.LruCache`
- 删除字段声明 `bitmapLruCache`
- 删除 init 中「1/8 可用内存」LRU 初始化
- 删除 companion 中 `calculateInSampleSize`
- 删除大段位图方法（含注释头）

验证：全项目 grep `loadBitmap|bitmapLruCache|evictBitmapFromCache|clearBitmapCache|calculateInSampleSize` → 零匹配。`client`（OkHttp）在 CacheManager 内仍有其他用途（下载/重定向/缓存），保留。

## 编译验证

```
./gradlew.bat :app:compileDebugKotlin --offline
EXIT=0（增量编译，15s）
```

## 改动文件汇总

| 文件 | 净变化 | 内容 |
|------|--------|------|
| `app/src/main/java/com/melodyflow/app/data/CacheManager.kt` | -106 行 | K4 死代码清理 |
| `app/src/main/java/com/melodyflow/app/data/MusicRepository.kt` | +~30 行（K2） | network interceptor 缓存头改写 |
| `app/src/main/java/com/melodyflow/app/ui/PlayerActivity.kt` | 3 处（K1） | in-flight 去重 + 负缓存检查 + retry 语义 |
| `app/src/main/java/com/melodyflow/app/util/LyricsCache.kt` | +33 行（K1） | 负缓存（TTL 10min + 容量上限） |

## 建议的真机验证（下轮可选）

1. 播放一首确定无歌词的歌 → 首次进播放页后退出再进，确认无二次请求（Logcat 看 `Negative cache hit`）
2. 同一首歌快速切走再切回 → 确认 `in-flight request exists, skip`
3. 搜索同一关键词两次间隔 <5 分钟 → 第二次走磁盘缓存（`http_cache` 目录出现命中文件）
4. 播放缓存过的歌曲 url → 确认不被缓存（302 每次回源）
