# 第 13 轮实现报告：K3 + K6 落地，并修复 L6 加密存储参数顺序 bug

- 日期：2026-08-10
- 依据：`docs/audit/2026-08-10-round9-network-and-cache-audit.md`（K 组）+ 第 10 轮 L6
- 用户指令：「按照你的想法」
- 说明：本轮开工后发现 **K1/K2/K4（第 9 轮审计项）与 L6（第 10 轮审计项）已在未提交工作区被并行实现**（43 项未提交）。因此本轮实际动工项为 K3、K6，并顺带修复了并行实现 L6 时引入的一个**严重参数顺序 bug**。

---

## 一、核实已落地（并行会话完成，本轮验证通过）

| 项 | 内容 | 验证 |
|----|------|------|
| K1 | 歌词请求放大修复：`loadLyricsWithRetry` null 短路 + `LyricsCache` 负缓存（10 分钟 TTL）+ `lyricsInFlight` 并发去重 | `assembleDebug` 通过 |
| K2 | OkHttp 缓存头改写：`MusicRepository` network interceptor 按 `type` 白名单注入 `max-age`（pic/lrc 6h、playlist/toplist/song 10min、search 5min，url 绝不缓存） | 同上 |
| K4 | `CacheManager` 位图子系统死代码删除（loadBitmap×2 / bitmapLruCache / evict / clear，-106 行），连带消除 AGENTS.md 登记的「loadBitmap Response 未 use{}」低危项 | 全项目 0 引用 |
| L6 | `SecurePrefs`（EncryptedSharedPreferences 封装）+ `NeteaseAuthManager:27` / `QqAuthManager:21` 已切换 | 见下方 bug 修复 |
| H1 | `bg_scenery_1/2.mp4` 从 2160×3840/60fps（55 MB）重压为 **540×960 / 24fps / H.264**（235 KB + 1.15 MB，备份在 `res/raw/_scenery_backup/`） | ffprobe 实测确认；APK 91.6 MB → **37.5 MB** |

## 二、本轮实际改动

### K3 — ListenTogether 连接池合并（`ListenTogetherManager.kt`，+17/-6）

**问题**：`connectToHost()`(:282) 与 `connectSupabaseWebSocket()`(:526) 每次连接都 `new OkHttpClient.Builder()`——各带独立 ConnectionPool + Dispatcher，重连路径持续堆积实例。

**修复**：提升为两个 lazy 单例字段（`guestHttpClient` pingInterval 15s、`supabaseHttpClient` 30s），两处直接复用。保留原有 pingInterval 差异，零行为变化。

### K6 — 搜索内存缓存（`MusicRepository.kt` search，~60 行）

**问题**：搜索结果零缓存，弱网/手滑重复搜索每次都完整回源（叠加 K2 之前 10MB 磁盘缓存 0 命中的历史）。

**修复**：
- `SearchCacheEntry` + `ConcurrentHashMap` + `synchronized` 锁（CHM 的 getOrPut 非原子，双检锁防止并发重复请求）
- 缓存键 `"${source.server}|$keyword"`（音源+关键词）
- TTL 5 分钟；命中直接返回 `ApiResult.Success`；仅成功结果入缓存，失败不缓存（下次可重试）
- 注意：`const val` 不能放类体内（Kotlin 语法），用 `private val`

### L6 参数顺序 bug 修复（`SecurePrefs.kt`，关键）

**问题**：并行实现把调用写成 `create(masterKey, secureName, context, ...)`，注释还声称「第 1 参是 masterKeyAlias」。**经字节码级验证（javap 反编译 security-crypto 1.0.0 AAR）**，1.0.0 的签名是：

```java
create(String fileName, String masterKeyAlias, Context context,
       PrefKeyEncryptionScheme, PrefValueEncryptionScheme)
```

`withSharedPref(context, ..., aload_0)` 证明**第 1 参是加密文件名**。若按原顺序传参：
- 所有 prefs 写入名为 `"aes256-gcm"` 的同一个 SharedPreferences 文件 → **互相覆盖**
- Keystore 别名错误 → 密钥管理错乱

**修复**：改为 `create(secureName, masterKey, context, ...)` 并更正注释（写明与 1.1.0 的 `(Context, String, MasterKey, ...)` 相反，切勿调换）。

**教训沉淀**：security-crypto 1.0.0 与 1.1.0 的 `create` 参数顺序不同是知名坑（1.1.0 引入了 `MasterKey` 类并重构了签名）。升级 1.1.0 时需同步改调用处。

## 三、编译验证

```
./gradlew.bat :app:assembleDebug → BUILD SUCCESSFUL in 4s（compileDebugKotlin 真实执行）
APK: app/build/outputs/apk/debug/app-debug.apk（37.5 MB，08:37）
```

## 四、仍未落地（留待后续勾选）

- **K5**：Glide 有 `ksp compiler` 却无 `AppGlideModule`（编译器空转）+ 0 处 `diskCacheStrategy`——需新增 AppGlideModule 文件并在封面加载处加缓存策略
- **H2（高）**：图标选择器 14 个 1920×1920 PNG（drawable-nodpi）主线程裸解码 ≈197 MB 位图——打开设置页即触发
- H3：VideoBackgroundView 未设 AudioAttributes；H4：prepareAsync 状态竞态；H5：personas 4 个 `(1)` 副本 1.55 MB；H6：缺 `isShrinkResources=true`
- J1/J2（启动/电量）、G1（逐字歌词 yrc）、C2 修复（纯音乐占位识别）等历史提案

## 五、跨轮次最高优先级（更新）

**K1 ✅ · K2 ✅ · K6 ✅ · K3 ✅（本轮及并行已落地）→ 下一个三高：H2（崩溃级）· J2（锁屏断流）· G1（逐字歌词激活）**
