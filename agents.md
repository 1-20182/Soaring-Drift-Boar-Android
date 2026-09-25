# AGENTS.md

本文件记录悠音流音乐播放器开发中需要长期记忆的细枝末节规则，供后续开发参考。

## 青听逆向多音源直连接入（2026-09-21，阶段1：酷我/咪咕/B站）

> 参照：`D:\cankao\qingmusic_extract\README.md` + `REVERSE_ENGINEERING.md`（青听 v1.3.9 逆向）。
> 原则：重直连不碰青听私有聚合后端（qt.haitangw.net，违反本项目「不依赖外部私有服务器」硬约束）。

### 各源连通性实测结论（设备A 120332d0, curl 真实验证, 2026-09-21）
| 源 | 搜索 | 播放 | 歌词 | 现状 |
|----|------|------|------|------|
| 酷我 kw | `search.kuwo.cn/r.s?client=kt` code 200（已验证 3536 命中）| `antiserver.kuwo.cn/anti.s?type=convert_url&rid=&format=mp3&response=url` → CDN `kw-bj.kuwo.cn/*.mp3`（`audio/mpeg` 200 可播）| `wapi.kuwo.cn/openapi/v1/www/lyric/getlyric?musicId=` 返回 `data.lrclist[]`（time秒+lineLyric）| **已接通** KuWoApi.kt |
| 咪咕 mg | `jadeite.migu.cn/music_search/v3/search/searchAll` + MD5 签名 → `code:"000000"` 真实咪咕结果（contentId/copyrightId/lyricUrl）| **无公开直连接口**（青听也走聚合后端下发）；qijieya meting `server=migu` 已失效（url 空/search 退化网易云）| `lyricUrl` 字段直接指向 LRC 文本（`tyqk.migu.cn/...`）| **搜索/歌词直连已通** MiguApi.kt；播放走 getOtherSource 跨源网易云 |
| B站 bili | `api.bilibili.com/x/web-interface/search/type`（**必须带** UA+Referer+`Accept`+`Accept-Language`+`Origin` 全套头才返回 code:0，缺任一回风控 HTML）| `x/player/playurl?fnval=16&bvid=&cid=` DASH 取最高 bandwidth audio 轨（需先 view 取 cid）| 无歌词接口（B站视频无歌词，走通用跨源）| **已修 header** BiliApi.kt |
| 网易云 wy | meting(qijieya) 直连 | meting url 聚合 | Meting 主链 + 网易官方 + LRCLIB | 已通 |
| 酷狗 kg | `songsearch.kugou.com/song_search_v2`（无签名，code 0）| gateway.kugou.com/v5/url（签名盐 OIlwieks28dk2k092lksi2UIkp + getSongUrl key=MD5(hash+URL_KEY_SECRET+appid+mid+0)）| lyrics.kugou.com 两步（search→download base64）| 已通 KuGouApi.kt |

### 关键实现/常量（逆向文档§7 速查表）
- **咪咕签名**：`SECRET = "6cdc72a439cef99a3418d2a78aa28c73yyapp2d16148780a1dcc7408e06336b98cfd50963" + "B7AA0D21511ED807EE5846EC87D20"(deviceId尾20)`，`sign = MD5(keyword未编码 + SECRET + timestamp_ms)`，header 必带 `uiVersion=A_music_3.6.1`/`deviceId=963B7AA0D21511ED807EE5846EC87D20`/`timestamp`/`sign`/`channel=0146921`。成功码 `code=="000000"`；结果在 `songResultData.resultList[]`（**嵌套数组**，取含 copyrightId 元素）；`SigerName` 兜底 `singerList[].name`；封面 `albumImgs.P4/P3/P2`；`lyricUrl` 即 LRC 文本地址。
- **咪咕解析**：单测 `MiguApiParseTest`（含 code!=000000 拒收、无 copyrightId 跳过、singerName 兜底）。
- **B站 WBI**：web 搜索**不需要** WBI 签名，只需完整浏览器头（UA/Referer/Accept/Accept-Language/Origin）即可 code:0。nav 接口可拿 wbi_img key（未登录也有）但当前搜索未必需。
- **酷我 MUSICRID** 常带 `MUSIC_` 前缀（如 `MUSIC_228908`），antiserver 需纯数字 → parseSearchResult 已剥离前缀作 id。DURATION 为秒。搜索字段 `abslist[]`/SONGNAME/ARTIST/DURATION/MUSICRID。
- **酷我音质**：KuWoApi.Quality（STANDARD mp3 128k / LOSSLESS flac）；getPlayUrl 默认 mp3（flac 老设备兼容风险）。

### 阶段1待补（进入阶段2/3前确认）
- 咪咕播放地址直连缺失：因无公开接口，咪咕曲**能搜能看歌词，点播时跨源到网易云同名曲**。连通性页应如实标注。
- 音质切换（阶段2）：当前 getSongUrl 无音质参数维度；真正支持多音质切换的可信源 = 酷我(standard/lossless)。需服务层+API 层+播放器横竖屏按钮全链路。

## Liquid Glass 主界面重构 · 回归审计记录（2026-08-18）

> 设计稿唯一真源：`design-glass/prototypes/prototype-v3.html` / `tokens.css` / `DESIGN-TOKENS.md` / `SPEC/00-05`
> 任务清单：`feature-plan/glass-redesign-plan.md`（Phase 0-9，勾选状态即进度）

### 已完成对齐（Phase 1-7）
- **令牌层**：圆角 lga_radius_{xs..screen}、五档玻璃 rgba、blur 档、双层阴影 LgaShadow、玻璃动效时长、字号阶梯均补齐到 tokens_aurora
- **骨架壳**：底栏浮条化（圆角30 + 62%白玻璃 + 左右margin14贴底18高64）、设置 Tab 入底栏（4 Tab）、首页顶栏玻璃化、搜索页根透明吃粉金渐变、MiniPlayer 玻璃浮条（高62圆角20）
- **首页**：排行榜/歌单墙/最近播放迁回首页 + 区块标题 `.sec-h`(17px/800+品牌紫)；四季问候系统已生效
- **搜索页**：搜索框玻璃化（占位「搜歌、歌手、专辑…」）、热搜榜6行、猜你想听（网易云每日推荐→时段关键词→历史）、热门歌单（共享 PlaylistWallAdapter）
- **资料库**：未登录卡 + 三段瓷砖（我的/本地与下载/音源）共10入口接 AppPages
- **设置页**：登录卡→音源→通用4→数据玩法5→账号服务5→外观→背景色板；版本 1.2.0 与 versionName 一致
- **播放器**：视频背景+白淡遮罩（bg_player_scrim）、hero-cover 248×248 圆角30dp 双图层(cl-a/cl-b)交叉淡入接管黑胶、控制条染品牌紫（播放键紫底白标60dp）、工具浮层4入口（含歌曲详情）

### 回归审计发现并修复（Phase 9，本轮）
1. **热门歌单空白**（SearchFragment）：163api discovery/personalized 整体超时 → `getRecommendPlaylists` 加多级回退（recommend→personalized→内置 getCharts），一处守卫修首页歌单墙+搜索热门歌单两处。设备实测已显示内容。
2. **[HIGH] `@color/bottom_nav_color` 悬空引用**：activity_main.xml:46-47 + layout-land 引用但**从未定义**（规划 Phase0.1 曾误判已有 selector）。AAPT2 按 lazy symbol 容忍，运行时底栏 tint 静默退化。已新建 `res/color/bottom_nav_color.xml` selector（选中 `lga_icon_active`#3D2E66 / 未选中 `lga_icon_inactive`#6E6A82）。设备实测选中紫/未选中灰 ✓。
3. **[MED] `lyricsPreviewContainer` 死代码**：portrait 布局已删该 id，Kotlin 仅赋值从不读取。已删字段+赋值行。
4. **[LOW] `heroCoverPrev` 缺 `clipToOutline`**：交叉淡入旧封面 400ms 内可能在圆角边缘露直角。已补 `clipToOutline=true` 与 heroCover 对称。
5. **[LOW] `VinylDiscView` XML 未设 gone**：隐藏仅依赖 Kotlin 一行(PlayerActivity:696)。已在 XML 加 `android:visibility="gone"` 兜底，防该行被删后黑胶重现压住 hero-cover。

### 关键红线（重构时不可破坏）
- 封面容器重构**不得破坏 Glide 加载链**；交叉淡入用双 ImageView 各自 attach Target，切歌 `clear` 旧 Target（PlayerActivity bgBlurTarget/galaxyCoverTarget 跟踪）
- 全圆角：任何可见元素不得直角（底栏/顶栏/封面/卡片/输入框/按钮/图片）
- 数据层（MusicRepository/DB/队列）不动，只换视觉壳；强浅色模式不变；播放器背景用视频

### 待确认/关注点（非本轮回归，外部音源降级）
- 设备实测播放器：进入/退出、hero 封面加载、控制键接线（btnPlayPause→ACTION_PLAY_PAUSE 等）均正常。但单曲流播出现 `MediaPlayer error what=-38 (getDuration in wrong state)` 后服务 reset，UI 停在 ▶/00:00 —— 日志显示 `MusicService Got 1 URLs` 已拿到真实 meting URL，判定为外部 meting/netease 网络降级（与当日 163api 整体超时同源），**非 UI 回归**。待稳定网络下复测播放音频是否持续。

## 音乐源解析规则

### 优先源：qijieya Meting API

基础地址：`https://api.qijieya.cn/meting/`

综合测试延迟最低，优先使用此源解析网易云音乐与 QQ 音乐的歌曲。

参数说明：
- `server`：数据源
  - `netease`：网易云音乐（默认），支持解析 VIP 歌曲
  - `tencent`：QQ音乐
- `type`：类型
  - `name`：歌曲名
  - `artist`：歌手
  - `url`：链接
  - `pic`：封面
  - `lrc`：歌词
  - `song`：单曲
  - `playlist`：歌单
- `id`：类型 ID（封面 ID / 单曲 ID / 歌单 ID）

调用示例：
- 歌曲链接：`https://api.qijieya.cn/meting/?type=url&id=1969519579`
- 歌曲链接：`https://api.qijieya.cn/meting/?type=url&id=416892104`
- 单曲信息：`https://api.qijieya.cn/meting/?type=song&id=591321`
- 歌单：`https://api.qijieya.cn/meting/?type=playlist&id=261936628`

### VIP 歌曲处理规则

碰到 VIP 歌曲，统一走网易云管道（`server=netease`）。qijieya 源支持解析网易云 VIP 歌曲。

### 当前代码状态

`MusicRepository.kt` 中 `METING_BASE_URLS` 列表当前顺序（已调整）：
1. `https://api.qijieya.cn/`（优先源，延迟最低，`BASE_URL` 与 `activeMetingBaseUrl` 默认指向此源）
2. `https://api.injahow.cn/`（fallback）
3. `https://meting.jinghuashang.cn/`（fallback）

OkHttp interceptor 优先请求 qijieya，失败/返回 error JSON 时自动遍历其余源并更新 `activeMetingBaseUrl`。`getSongUrl()` 用 `activeMetingBaseUrl` 构造 URL，因此网易云与 QQ 解析均默认走 qijieya；QQ VIP 歌曲在直连与 `server=tencent` 均失败后返回 null，由 `MusicService` 触发跨源回退，跨源到网易云时复用 qijieya `server=netease` 解析（支持 VIP）。

### 歌词获取链（2026-09-21 青听逆向接入）
`MusicRepository.getLyrics()` 按当前源分派原生歌词优先（比 meting/LRCLIB 更准）：
- **kuwo**：`KuWoApi.getLyric(client, id)` → `wapi.kuwo.cn/.../getlyric?musicId=<纯数字rid>&httpsStatus=1`（返回 `data.lrclist[]`）。注意 Song.id 是去皮后的纯数字 rid；带 `MUSIC_` 前缀会报「参数错误」。
- **kugou**：`KuGouApi.getLyric(client, hash)` → 签名 krc 接口 `m3ws.kugou.com/api/v1/krc/get_lyrics`，`MD5(key+params+key)`，key=`NVPh5oo715z5DIWAeQlhMDsWXXQV4hwt`，`data.lrc` 即纯文本时间轴 LRC（无需 KRC 解密）。**勿用 `lyrics.kugou.com/v1/search` 两步链——设备侧实测返回空体**。
- **migu**：`Song.lrc` 存的是 lyricUrl（LRC 文本地址），getLyrics 顶部识别 `existingLrc` 以 http 开头即下载。
- **bili**：无官方歌词接口，落 meting/LRCLIB 兜底。
- 版式兜底顺序不变：原生 → meting → 网易云官方 → LRCLIB → QQ 官方。

### 死曲（无法播放）自动跳过规则（2026-08-21，最小改动）

> 死曲 = 音源有搜索/条目但拿不到可播 URL，或 URL 无法播放。我们不预先知道哪首是死曲，靠日常使用实测触发。

**机制**：`MusicService.markSongFailed(songId)` 在记录失败后**直接调用 `playNext()` 自动跳下一首**（用 try-catch 兜底，避免跳歌抛异常导致卡死）。

**防死循环闸门**：`playCurrentWithSource()` 顶部已有 `songFailCount >= playlist.size` 判断——当整张歌单全部失败时执行 `resetPlayback()` 并提示用户，**绝不死循环**。

**实现现状**：
- `MusicService`：`markSongFailed` → 内存记录 `failedSongIds` + `songFailCount++` → `playNext()`。
- 失败仅记内存，**不写入 SharedPreferences**（不再做"变灰死曲"持久化）。
- 每根音源抛出 `UNPLAYABLE` / URL 为 null 时都会走到 `markSongFailed`，故各根共用同一处守卫（一处修补，全链生效）。

**测试**：日常使用中遇死曲应自动切下一首，整单全死后提示并复位、不卡死。改动必须保持最小，不重复在每根音源加跳过逻辑。

### 镜像解析：按优先级串行（2026-08-30 修订；原「多镜像并发解析」2026-08-21）

> 背景：20 个候选音源实测仅 meting(qijieya/injahow) 可解析成可播 URL；TuneHub/kxzjoker 域名整体查无此名（下线）、nxvav 401 密钥未知、BugPk 慢且网易版权受限、kit9 只给外链弱流。故**不加新音源**，改**同音源多镜像**。

`MusicRepository.raceMetingUrl(path)`：
- **2026-08-30 起由「并发竞速」改为「按优先级串行」**：实测 `api.injahow.cn` / `meting.jinghuashang.cn` 对 VIP 网易云歌曲返回 ~481KB 试听片段，并发时「快而坏」的镜像抢先胜出 → 播 30 秒试听 / 跳歌。现按 `baseUrlPriority` 顺序**逐一探测**，首个返回 200/206 + audio Content-Type 且**非试听大小**的镜像即胜出并写回 `activeMetingBaseUrl`。
- 探针读 `Content-Range` / `Content-Length`，`< TRIAL_CLIP_MAX_BYTES`(900KB) 判为 VIP 试听片段 → 拒收并继续试下一个镜像；全部镜像均为试听则返回 null，交由 `MusicService` 跨源找完整版。
- 探针用独立短超时 client（connect 5s / read 8s），镜像不可达时快速落空，避免起播被 30s readTimeout 卡住。
- 放弃 OkHttp application interceptor（构建期拿不到 client）。网易云 + QQ 的 meting 回退路径都走此函数；search/pic/lrc 仍走 interceptor 串行 fallback（非播放关键路径，不动）。
- 天花板：串行意味着最坏情况要等前面的镜像各自超时（5+8s）。实测首源 qijieya 通常直接命中，起播等待不增反稳。

## 氛围空间/频谱 实现备忘（2026-08-29）

- **氛围空间 v2 = 视频背景**：`res/raw/bg_aura_1.mp4`（NASA SVS15077 阿拉斯加极光延时，公有领域，ffmpeg 裁 540×960/24fps/无音轨/1.16MB），VideoBackgroundView 循环播放，极光 canvas 保留在视频下作播放失败兜底。接入容易+性能开销小（硬件解码）。
- **频谱条（AuraBarsView）**：氛围空间底部+播放器进度条上方复用，`configure()` 配颜色/高度/内缩（播放器品牌紫 26dp 矮条，氛围空间极光青）。默认隐藏至有有效 FFT 数据。
- **MIUI 120332d2 上 session Visualizer FFT 恒零**：播放正常（dumpsys state=started、session 号匹配、effect enabled）但 FFT 全零——疑似音频 offload/MIUI 音效链路旁路 session effect。无解，已做优雅降级（无数据 3s 隐藏条带）；标准 ROM 上 Visualizer 正常即自动律动。
- **自绘 View 重绘驱动优先级**：`ValueAnimator + invalidate()`（HomeDiscView 同款）> `postInvalidateOnAnimation`（该机被吞）> Choreographer 自驱 + postInvalidateOnAnimation（首帧后不更新）。AuraBarsView 已实现双机制自适应自检。

## MIUI 自绘 View 合成异常（2026-08-29 实测）

- 120332d0 上：全屏自定义 Canvas View（继承 View、Choreographer 60fps invalidate）**onDraw 正常执行（日志证实）但绘制内容不上屏**——连 LAYER_TYPE_SOFTWARE、满屏纯色 Rect 都不显示；同窗口的 TextView 正常。
- 已验证的绕行方案：**复用已验证能上屏的组件做底**（如 LgaAuroraBackgroundView）+ 轻量子视图（频谱条）叠加。
- 新写全屏自绘 View 时必须真机验证上屏，不要只在模拟器/logcat 确认。
- 应用内截图 View.draw() 拿不到 RenderThread 合成内容（存出纯色空图）——**用 PixelCopy.request(window, ...)**（注意 compileSdk 无 Activity 重载，用 Window 重载）。

## 测试设备（双设备分工，2026-09-02 起明确）

项目有两台真机，**用途不同，严禁混用**：

### 设备 A — AI 自动化测试设备（给我用的）
- 设备 ID：`120332d0`
- 型号：`24117RK2CC`（Redmi/小米，1200×1920，MiuiPad）
- 用途：**AI 代理做自动化 ADB 验证**（uiautomator dump 解析 bounds、启动/导航、logcat 崩溃检查、帧差/梯度采样等）。所有"机器自测"都跑在这台。
- 命令：一律 `adb -s 120332d0 …`
- 注意：该机 MIUI 上 `adb shell am start` **无法启动 exported=false 的组件**（debug 构建也不行），rom 对 shell 启动未导出组件做了硬化；导航必须走首页 tile bounds 点按，勿靠 `am start` 直拉内部 Activity。

### 设备 B — 人类程序员测试设备（给人用的）
- 设备 ID：`85d56ea6`
- 型号：`24117RK2CC`（Redmi/小米，1440×3200，zorn）
- 用途：**人类程序员真机验收 / 人工点测**（人眼复核观感、交互、对比度、动效手感）。AI 不应把这里当主验证机；如需在这台上装包交付给人，装完仅做"能启动、无崩溃"的底线确认即可。
- 命令：一律 `adb -s 85d56ea6 …`

### 分工铁律
- 构建/安装测试包时，**先确认目标设备机内 versionCode**，新包必须 > 已装（`adb -s <ID> shell dumpsys package com.melodyflow.app | grep versionCode` 比对），避免 INSTALL_FAILED_VERSION_DOWNGRADE。
- 设备 A 是 AI 验证的事实来源；设备 B 只承载人类的人工验收，不替代 A 的自动化结论。

## 播放链路试听修复与审计（2026-08-28/29）

### 30 秒试听 / 无法获取链接（已修复，本版本合入）
- **根因**：163api `song/url` 对免费账号+VIP 歌返回带 `freeTrialInfo` 的 30s 试听 URL，旧代码只判 url 非空就采信，短路了本可给完整 VIP 曲的 Meting 路径；Meting 探针不看大小；流播路径无时长校验
- 三层拦截：①getSongUrl 网易云分支解析 `freeTrialInfo` 拒收试听 ②raceMetingUrl 探针按 `TRIAL_CLIP_MAX_BYTES`(900KB) 拒收试听大小音频 ③MusicService onPrepared 时长兜底（实际 <90s 且已知应 ≥150s → 跨源一次，`trialFallbackTriedFor` 防循环，失败跳歌）
- 短曲保护：缓存/下载/preload 的「<90s 判残」都必须带 `song.duration` 上下文（已知 1–150s 短曲放行），否则 OST 插曲会陷入「删缓存→重下→再删」死循环
- 163api 502 是常态性故障（enrichAlbumData/song/url 均会 502），修复后只影响路径选择不再产生试听曲；实测 QQ VIP 晴天跨源后完整播放 04:39
- 跨源匹配只认同名曲（normalizeForMatch 相等）——**绝不静默取搜索第一条**，宁跳歌不播错歌

### 同步/重名规则（本轮新增）
- 自定义歌单新建/重命名必须过 `CustomPlaylistRepository.isNameTaken`（trim+忽略大小写），重名 Toast「此名字已经重复，换一个吧~」
- 云备份上传前必须探测同名备份，存在则弹「覆盖备份」确认（云端按 display_name 寻址同名即覆盖）
- 备份导入：日历事件按 (title,date) 去重 + eventId 重映射；日记按 (date,content) 去重——同一备份重复导入不得产生重复行

### 安全红线（本轮新增）
- CloudRestoreSenderActivity `exported=false`（防第三方爆破备份密码；代价：MIUI 上 adb 恢复入口关闭，恢复走应用内对话框）
- 禁止日志打印 QQ uin / cookie 键名列表（只报 hasCookie/hasUin 布尔）
- 审计报告：`deliverables/gstack/修复与审计汇总_20260829.md`（H3 ACRCloud、M1-M6 网络面、L 系列等延后项在列）


## 代码审计修复记录（2026-08-06）

### 已修复问题（12项）

**高危（1项）**：
- trust-all SSL + hostnameVerifier 全放行 → 已移除 `trustAllManager`/`trustAllSslSocketFactory` 定义及3处引用（neteaseOkClient/likeClient）。163api.qijieya.cn 和 music.163.com 证书均正常，无需 trust-all。

**中危（7项）**：
- weapi 请求无 try-catch（3处：getNeteaseAccount/getNeteaseAccountWeapi/weapiPostWithCookie）→ 加 try-catch + `execute().use{}`
- Response 异常路径未 close（CacheManager redirectResponse + response 2处）→ return 前 `response.close()`
- FileOutputStream 未 use{}（CacheManager downloadToFile）→ 改为 `FileOutputStream(outputFile).use {}`
- Gson fromJson 未判空（BackupManager previewBackup + importBackup 2处）→ `?: return null/false`
- GlobalScope 协程泄漏（CacheManager + MelodyFlowApp 2处）→ 改用受管 `CoroutineScope(SupervisorJob() + Dispatchers.IO)`
- ListenTogether 跨线程状态无同步 → 12个跨线程 var 加 @Volatile

**跨源搜索慢问题**：
- `getCrossSourceUrl` 用 `awaitAll().firstOrNull` 等所有源完成 → 每源加 `withTimeoutOrNull(5s)` + 外层 `withTimeoutOrNull(8s)` 兜底，从1-2分钟降到最多8秒

### 已知低危问题（暂未修，有空再处理）
- `execute().body?.string()` 链式未 use{}（KuGouApi/QqMusicApi/MusicRepository 多处，body==null 边界泄漏）
- loadBitmap Response 未 use{}（CacheManager.kt:258,293）
- runBlocking 自检死代码（MusicRepository.kt:711 verifyMetingUrlFormat）
- WebSocket client 无显式 connectTimeout（ListenTogetherManager.kt:280,524）

## 免费音乐源调研结果

### 推荐集成的新音源（按优先级）

> 公网 Meting 源实测（2026-08-08）：qijieya/injahow/jinghuashang 三个源中，**仅 `server=migu` 在 qijieya 上端到端可用**（search/url/lrc 正常，pic 404 降级，url 返回 audio/mpeg 真实音频）。
> `server=kuwo` 全部源返回空或 `{"error":"unknown type"}`；`server=baidu` 全部源返回空。
> **硬约束**：project_memory 禁止 PHP/Vercel 外部服务依赖，故"自建 Vercel"路线已否决，只走公网 Meting + 直连 API。

| 优先级 | 音源 | 集成方式 | 状态 | 曲库特点 |
|--------|------|----------|------|----------|
| P0 | 咪咕音乐 | 公网 Meting `server=migu`（qijieya）| **已集成** MusicSource.MIGU | 移动系版权，周杰伦等 |
| ✗ | 酷我音乐 | 公网 Meting 不支持，需直连 API（未实现）| 待定 | 中文流行全 |
| ✗ | 千千/百度 | 公网 Meting 不支持，需直连 API（未实现）| 待定 | 中文老歌/经典 |
| P1 | B站音频区 | 移植 Listen1 `bilibili.js` 到 Kotlin | 待定 | UP主翻唱/同人/纯音乐 |
| P1 | Audius | REST API（免key） | 待定 | 欧美独立/电子/嘻哈 |

### 咪咕集成要点（MusicSource.MIGU）
- 枚举：`MIGU("migu", "咪咕音乐")`，server="migu"
- search：走 MusicRepository.search() 的 `else` 分支（Meting 通用搜索），已验证可用
- getSongUrl：走通用 Meting URL 路径（line 678），返回 audio/mpeg 真实音频
- 跨源：getCrossSourceUrl 的 `when(src)` 已加 MIGU 分支（调 search）；CrossSourceMatcher 已加 migu 互搜
- 回退：getOtherSource(MIGU)→NETEASE；getCharts(MIGU)→emptyList()
- 自检：verifyMetingUrlFormat() 已含 MIGU

### 关键参考项目
- **metowolf/Meting**（MIT，PHP）：https://github.com/metowolf/Meting — 公网源仅稳定支持 netease/tencent/kugou/migu
- **listen1/listen1_chrome_extension**（MIT，JS）：https://github.com/listen1/listen1_chrome_extension — provider 源码库，移植 `bilibili.js` 到 Kotlin（kuwo/migu Meting 已覆盖，无需移植）
- **Audius API**（免key）：https://docs.audius.co/api — `GET /v1/tracks/search?query={kw}`，`GET /v1/tracks/{id}/stream`

## 核心解析逻辑单测（MusicApiParseTest）
- 文件：`app/src/test/java/com/melodyflow/app/data/MusicApiParseTest.kt`
- 覆盖：QqMusicApi.parseSearchResult（字段提取+缺mid跳过）、KuGouApi.parseSearchResult（字段+封面{size}/https转换+空列表）、QqMusicApi.parseSongUrl（空purl→null回归VIP试听bug、有效purl→https升级、mid不匹配→null）、畸形JSON健壮性
- 运行：`./gradlew :app:testDebugUnitTest --tests "com.melodyflow.app.data.MusicApiParseTest"`
- 原则：只测纯解析函数（输入JSON字符串→输出Song/URL），不测网络 suspend 函数（getSongUrl/getCrossSourceUrl 靠设备实测）
- build.gradle.kts 已开 `testOptions.unitTests.isReturnDefaultValues = true`，android.util.Log 在单测返回默认值不抛异常

## MusicRepository 拆分架构审计（brooks-audit，本轮不拆）
MusicRepository.kt = 2480 行 / 62 函数 / 18 职责集群 = God Object。
- 天然可拆（低风险）：收藏(F)、历史(G)、待播(P)、网易云登录(H)、QQ登录(I) —— 内部封闭，拆后保留同名方法即可
- 必须捆绑（高风险）：搜索(A)+播放URL(B) 是底层枢纽，被跨源(N)/本地识别(O)/汽水回退(M)反向依赖，四者须作为「播放解析层」整体拆出，否则循环依赖
- 最大障碍：`client`(OkHttp)+Meting拦截器+`activeMetingBaseUrl`(@Volatile全局) 构成 Meting 网络层，是主耦合点 —— 须先抽 `MetingHttpClient` 单例承载 client+源切换+token，子 repo 依赖它
- 爆炸半径：MusicService.kt 一处触及 6 集群，是拆分后接口聚合瓶颈 —— 建议同步设计 `PlaybackFacade` 收口播放调用
- 硬约束（拆分时不可破坏）：getSongUrl() 保持 6 行（兼容 Meting 302）；跨源搜索保持 coroutineScope+async/awaitAll 并行
- 推荐分阶段：Phase1 抽 F/G/P（低风险）→ Phase2 抽 H/I（中，需共享 neteaseOkClient）→ Phase3 先抽 MetingHttpClient 再抽播放解析层（高风险）

### 不推荐集成的音源
- Jamendo：免费层禁商用
- SoundCloud：新应用注册已关闭
- Deezer：免费仅30s预览
- 5sing/街声：无稳定公开API
- 喜马拉雅/荔枝FM：非音乐内容

## 视频动态背景方案

### 决策：用 TextureView + MediaPlayer 替代 GLSL shader

- **复用源**：`EasterEggVideoActivity.kt` 已有跑通的 `TextureView + MediaPlayer(isLooping, setVolume(0))` 模式
- **零新依赖**：MediaPlayer 是 framework 类，TextureView 是 framework View
- **性能**：硬件解码器独立解码，GPU 几乎闲置（对比 GLSL 17个片元着色器全屏每像素算 fbm/noise 持续60fps满载）
- **取舍**：丢失节拍脉动/封面取色响应，但 VinylDiscView + ParticleProgressView 已独立承担封面/进度可视化

### 视频压缩方案
```bash
ffmpeg -i input.mp4 -vf "scale=960:540:flags=lanczos" -r 24 -c:v libx264 -profile:v high -crf 28 -an -movflags +faststart bg_540p.mp4
```
- 540p/24fps/H.264/无音轨 ≈ 1.5-2 MB/30s
- 720p/30fps/H.264/无音轨 ≈ 4.5 MB/30s

### 落地步骤（已完成）
1. ffmpeg 压缩竖屏视频到 540x960/24fps/H.264/无音轨 → `res/raw/bg_mingchao_1.mp4`（0.72MB）+ `bg_mingchao_2.mp4`（1.66MB）
2. 创建 `VideoBackgroundView : TextureView, PlayerBackground`，实现静音循环播放 + 普通 center-crop
3. 在 `PlayerActivity` 加 `createVideoBackground()`（随机选取两版之一）+ `switchBackgroundForSong()` 分支
4. 鸣潮歌曲切歌时自动切换视频背景，非鸣潮歌曲切回 GL/Canvas 动态背景

### 鸣潮彩蛋触发条件（EasterEggManager.match）
- 歌名含：飞行雪绒 / 鸣潮先约电台 / 爱弥斯 / 愿戴荣光坠入天渊
- 专辑名含：鸣潮 / 飞行雪绒
- 歌手名含：鸣潮先约电台 / 飞行雪绒 / Fleet Snowfluff / 爱弥斯 / Aimi / Aimisi / jixwang / 詹文雅 / VISION SOUND / TLK天翔 / TLK

### 背景切换逻辑
- `switchBackgroundForSong(song)` 在 `currentSongFlow` collect 中调用，仅在背景类型不匹配时重建
- 鸣潮→视频背景：`createVideoBackground()` 随机选取 `R.raw.bg_mingchao_1` 或 `bg_mingchao_2`
- 非鸣潮→动态背景：`setupBackground()` + 恢复 GL coverDiscVisible/setDiscScale + updateCoverView
- `onResume/onPause` 分别调用 `VideoBackgroundView.onActivityResume/onActivityPause`

### 关键文件路径
- 依赖：`app/build.gradle.kts`
- 现成视频背景模式（复用源）：`app/src/main/java/com/melodyflow/app/ui/EasterEggVideoActivity.kt`
- 背景接口：`app/src/main/java/com/melodyflow/app/ui/view/PlayerBackground.kt`
- 装配入口：`app/src/main/java/com/melodyflow/app/ui/PlayerActivity.kt`（setupBackground ~L1532）
- 画质分级：`app/src/main/java/com/melodyflow/app/ui/view/gl/BackgroundQualityManager.kt`
- 被替换的 GL 背景：`app/src/main/java/com/melodyflow/app/ui/view/gl/CosmicBackgroundView.kt`
- 布局容器：`app/src/main/res/layout/activity_player.xml`（galaxyView ~L37）

## UI 改进方向

### 设计原则（遵循现有框架，不做大改）
- 整体不做大的更改，让页面更加流畅
- 加入动画，凸显高级感
- 圆角方框、玻璃框、仿 iPhone 设计
- 软件强制浅色模式（MODE_NIGHT_NO）
- 避免'AI味重'元素（无emoji、无英文kicker、无紫色径向光晕）
- 歌词和歌名用基于封面的渐变文字颜色

### 可借鉴的开源项目（许可证友好）
- **lx-music-desktop**（Apache-2.0, 42k stars）：多源聚合+热更新源脚本机制
- **RetroMusicPlayer**（GPL-3.0, 17k stars）：封面取色自适应主题
- **InnerTune**（GPL-3.0, 5k stars）：Kotlin + Media3 + 协程现代架构范本
- **androidx/media (Media3)**（Apache-2.0）：MediaSession + 缓存 + 队列官方最佳实践

## 已安装的技能插件及适用性

| 技能 | 适用性 | 用途 |
|------|--------|------|
| test-android-apps:android-emulator-qa | ✅ | 设备测试、UI检查、截图、logcat |
| test-android-apps:android-performance | ✅ | 性能 profiling |
| brooks-lint:brooks-health | ✅ | 综合代码健康检查 |
| brooks-lint:brooks-review | ✅ | 代码审查 |
| frontend-design:frontend-design | ✅ | UI设计 |
| whiteboard:whiteboard-design | ✅ | 架构图/设计图 |
| personal-data-protection | ⚠️可选 | 隐私合规审查 |
| frappe-agent / chrome-devtools / separateweb-capture | ❌ | 与Android无关 |

## Git 推送规则

### 提交作者身份
- **必须用个人名义**提交：`飞翔的死猪 <3317812824@qq.com>`
- **禁止**用团队/匿名身份（如 `MelodyFlow Developer <dev@melodyflow.app>`）
- 命令：`git -c user.name="飞翔的死猪" -c user.email="3317812824@qq.com" commit -m "..."`
- 或永久配置：`git config user.name "飞翔的死猪"; git config user.email "3317812824@qq.com"`

### 远程仓库
- **源码仓库**（开发用）：`https://github.com/1-20182/Soaring-Drift-Boar-Android.git`
- **发行版仓库**（面向终端用户）：`https://github.com/1-20182/music-app-release`
- 远程 URL 已内嵌 token（`https://1-20182:ghp_xxx@github.com/...`），推送时无需额外输入凭证

### Token 权限限制
- 当前 token **无 `workflow` scope**，无法推送 `.github/workflows/*.yml`
- 遇到此报错时：从提交中移除 CI 配置文件后重新提交，**不要**强制要求用户提供新 token
- CI 配置非必要源码，移除不影响应用功能

### 文件清理规则
- **禁止提交**：截图（`*.png` 临时截图）、UI dump（`ui*.xml`、`dump*.xml`）、临时视频（`video_frames/`）、PowerShell 哈希残留（`System.Collections.Hashtable.dst`）
- `.gitignore` 已覆盖这些模式，但若文件在规则添加前已被跟踪，需用 `git rm` 显式移除
- **保留**的有用脚本：`detect-arch-violation.py`（架构违规检测）、`verify-config.py`（配置验证）
- 推送前检查：`git ls-files | Select-String -Pattern "screenshot|ui\.xml|screen\.png"` 应返回空

### 仓库清理纪律（2026-09-22 修订，最高效力）
- **删除尺度**：死了 **≥3 个版本** 的实现全部删除；判死依据 = 当前发布版本线（内部 2.0.x / 对外 1.9.x）下，Manifest 与活代码均不再引用。
- **回滚能力**：仓库保留 **3~5 个版本** 回滚即可。git 已有 18 个 tag（v0.1.0~v3.9.0）覆盖历史；**当前工作树（teardown+rebuild）须干净提交并打 tag** 形成可回滚基线，外部归档 `D:\melodyflow-android-archive-20260903` 降级为二级保险。
- **删除前核验（缺一不可）**：① 引用核验（被 `deliverables/`·`content-strategy/` 引用的图删了会破图）；② 覆盖核验（CRC32 逐文件）。核验不过 → 先打包 zip 到**仓库外**再删。
- **免删清单**：`.relbuild-171/`、`releases/`、`.workbuddy/` 及用户历次选择保留的资产目录；但用户每轮可明确点名删除其中项（如 2026-09-22 删 `OVERVIEW_*.md` 等）。
- **源码死代码判定**：空包（0 文件）、全仓 0 引用的副本/旧实现可直接删；被活代码引用的包（如 `piano`/`recognizer`/`musicintelligence`/`listentogether`/`sync`/`recommend`）一律保留。删除动作以 `CLEANUP_LOG.md` 为权威记录。

### PowerShell 命令注意事项
- PowerShell **不支持** heredoc（`<<'EOF'`），多行 commit message 用多个 `-m` 参数
- PowerShell **无** `tail` 命令，用 `Select-Object -Last N` 替代
- PowerShell **无** `grep`/`find`/`cat`，用 Grep/Glob/Read 工具或 `Select-String` 替代
- git push 进度信息写到 stderr，PowerShell 会误报为错误，看到 `xxx..yyy main -> main` 即为成功

## QQ 音乐登录规则

### 扫码登录协议（ptlogin2）
- **走直接 QQ 音乐登录**，不走 QQ 互联（OAuth）
  - `requestQrCode`：**不带** `pt_3rd_aid` 参数（去掉 `pt_3rd_aid=100497308`）
  - `pollQrStatus`：`u1` 参数指向 `https://y.qq.com/`（**非** `graph.qq.com/oauth2.0/login_jump`）
  - 否则重定向到 graph.qq.com，拿不到 `uin`/`qqmusic_key` cookie

### Cookie 收集
- `exchangeForCookie` 用 `followRedirects=false` 的 client **手动跟随每一跳**，累积所有 `Set-Cookie`
- **跳过空值**：ptlogin2 会先设 `p_uin` 再清空它（过期删除），用空值覆盖非空值会导致 `extractUinFromCookie` 正则失配
- 有效登录态标志：`uin` / `p_uin` / `wxuin` / `p_skey` / `qqmusic_key` / `qm_keyst` / `pt2gguin` 任一存在

### UIN 提取
- `extractUinFromCookie` fallback 链：`p_uin` → `uin` → `wxuin` → `pt2gguin`
- `pt2gguin` 始终包含 `o+QQ号`（如 `o3317812824`），作为 `p_uin` 为空时的可靠后备
- 提取后 `trimStart('o', '_')` 去掉前缀

### g_tk 计算
- 从 `p_skey` 计算 g_tk（`computeGtkFromCookie`），**不要**硬编码 `5381`（未登录态）
- fallback：`p_skey` → `skey` → 返回 `5381`
- `extractAuthstFromCookie` fallback：`qqmusic_key` → `qm_keyst` → `authst` → `p_skey`

### 后台 Cookie 失效修复
- Android 后台网络受限导致 `exchangeForCookie` 失败
- `QqLoginActivity` 用 `pendingCallbackUrl` 保存扫码成功的回调 URL，`onResume` 时 `retryPendingCookieExchange` 重试
- 重试上限 3 次（`cookieRetryCount`），超过清空 `pendingCallbackUrl` 提示刷新二维码
- 新 `callbackUrl` 到达时重置计数

## 自动备份规则

### 触发时机
- `MainActivity.onPause` 调用 `autoBackup()`（用 `appCoroutineScope` 确保 Activity 销毁后仍完成）
- 设置页开启自动备份开关时立即触发一次
- 5 分钟节流（`last_auto_backup` 时间戳），避免频繁写文件

### SharedPreferences 名称
- `auto_backup_enabled` 存在 **`melodyflow_settings`**（SettingsViewModel 管理）
- `last_auto_backup` 存在 **`melodyflow_backup`**（BackupManager 管理时间戳）
- **两个 prefs 名称不同**，读取时必须用对应名称，否则开关失效

### 备份路径
- 自动备份：`Environment.getExternalStorageDirectory()/悠音流/backup/melodyflow_auto_backup.json`
- 手动导出：同目录下 `melodyflow_backup_yyyyMMdd_HHmmss.json`

### 设置页 UI
- 标题「自动备份」（非「备份与恢复」）
- 保留「导入备份」按钮（换机恢复用）
- **移除**「导出备份」按钮（自动备份已覆盖此功能）

## 静默恢复规则

### 启动恢复
- `MainActivity.checkBackupAndRestore`：检测到备份文件且数据库为空时**静默自动恢复**，**不弹窗**
- 条件：`hasBackupFile() && isDatabaseEmpty()` → 直接 `importBackup`
- 用户不再需要每次启动点「恢复」按钮

## 其他硬约束（必须遵循）

### 播放器
- `PlayerActivity` 用 `singleTop` launch mode，防止多实例
- `MainActivity` 需 `configChanges="orientation|screenSize|screenLayout|smallestScreenSize|keyboardHidden"`，防止旋转重建
- `PlayerActivity.onDestroy` 的 `super.onDestroy()` **必须在最后**调用（旧代码 super 在前导致 VideoBackgroundView 销毁时 ANR）
- 返回播放页面同一首歌且暂停状态时调用 `MusicService.resume()`（**非** `playCurrent()`，后者从头播放）
- `VideoBackgroundView.releaseForDestroy()` 先置 `@Volatile destroyed` 标志，再 release MediaPlayer

### 视频背景
- 鸣潮歌曲用 `res/raw/bg_mingchao_1.mp4` 或 `bg_mingchao_2.mp4` 随机二选一
- 非鸣潮歌曲用 `res/raw/bg_scenery_1.mp4` 或 `bg_scenery_2.mp4` 随机二选一
- 切歌时 `switchBackgroundForSong` 复用已有 `VideoBackgroundView` 调 `setVideoUri` 换源，避免 View 重建闪烁
- 鸣潮视频用 fit XY 拉伸填满屏幕（用户已手动裁剪为 9:16）

### 全局主题
- 强制浅色模式（`MODE_NIGHT_NO`），深色模式预设全部禁用
- Splash 主题 `windowBackground` 用 `@color/md_theme_surface`（非深色），避免新用户首次安装深→浅闪烁（光敏性癫痫风险）
- `windowDisablePreview=true`，`HomeDiscView.onAttachedToWindow` 不自动启动 `beatPulse`（无歌曲时假频谱脉冲有光敏风险）

### 版本管理
- **版本体系（用户约定，2026-08-17 确认）**：对外新版本**从 v1.2.0 起算**；3.9.0 及之前的 3.x 是旧体系，已废弃。
  - `build.gradle.kts` 的 `versionName` 必须是新体系名（如 `"1.2.0"`），**不能写回 3.9.0**。
  - `versionCode` 必须**单调递增**：当前设备/已发布最新 = 30902（对应 3.9.2 编码，name=v1.2.0），新包 versionCode 必须 **> 30902**（如 30903），否则覆盖安装报「无法降级安装 / INSTALL_FAILED_VERSION_DOWNGRADE」。
  - 历史教训：某轮把源码 versionCode 停在 30900/3.9.0（旧值），设备实装 30902/1.2.0（新体系），构建的包比设备旧 → 用户安装直接报降级。**构建前先 `adb shell dumpsys package com.melodyflow.app | grep versionCode` 对比，确保新版 > 已装**。
- `versionName` 必须与 `InfoPagerAdapter` 更新日志最新条目一致（曾出现 versionName=1.0 但日志到 v3.9.0 导致检查更新误判）
- 软件启动时自动检查更新（24 小时冷却避免频繁请求 GitHub API）

### 签名
- Debug/Release 共用固定 keystore：`D:/CODE/melodyflow-debug.jks`，alias 与密码从 `local.properties` 读取（`DEBUG_STORE_PASSWORD` / `DEBUG_KEY_ALIAS` / `DEBUG_KEY_PASSWORD`，该文件不入库）
- **安全红线（2026-08-28 审计）**：禁止把 keystore 密码/别名明文写进任何 git 跟踪的文件（agents.md、build.gradle.kts、文档、源码注释）；丢失时改 local.properties 并在历史清理前不推送公开仓库
- 确保跨设备签名一致

### 品牌文本
- 所有用户可见品牌文本用「悠音流」（非 `MelodyFlow`）：UI 标签、文件路径、默认歌单名、通知标题

### 游戏功能
- 音乐游戏/休闲小游戏功能**已完全移除**，用户明确表示不再做任何游戏类功能
- 后续需求聚焦于音乐播放核心功能优化

## LGA 三 Tab 壳重构（2026-09-03，v1.8.0-next，已上真机 30945）

> 对齐真源：`design-glass/prototypes/prototype-v13-glass.html` + `design-glass/GLASS-3TAB-SPEC.md`。用户已拍板：C1 emoji 字形转 SVG（文案池保留）、增加暗色玻璃变体。

- **壳层**：`activity_main.xml` = DrawerLayout；左玻璃侧栏 `LgaProfilePanel`（ui/view/lga/）承载个人主页（双平台登录态 + 歌单/收藏/关注真实计数 + 7 菜单）；左上角 46dp 圆形玻璃汉堡键 `btnHamburger`；二级页时汉堡随 `setPrimaryChromeVisible` 隐藏。BottomNavigationView 已替换为自绘 `LgaGlassTabBar`（滑动亮玻璃指示 + `LgaMotion.tabIcon` 微弹 + `pulseSoft` idle pulse），MainActivity 字段 `tabBar`。
- **主页**：问候 hero = SVG 晨光/月亮 + `stripEmoji()`（码点遍历，正则代理对区间会吞全角标点，勿用）；今日推荐 `LgaFanCarousel`（3.6s 自动轮播 + 指示点，API 与 LgaFanView 同名兼容）；电台封面 -22/0/22° 扇形（renderStackedCovers）。
- **资料库**：`fragment_library.xml` 重写为单列 10 行（无「艺术家」项）；副标题接真实计数（收藏/歌单/本地/缓存）。
- **暗色玻璃**：`values-night/`（tokens_aurora/colors_night/bg_app_gradient）+ 外观页「玻璃主题」浅/暗胶囊切换（`SecondaryFragment.buildGlassThemeAdapter`）；pref `melodyflow_settings#glass_dark_mode`，MelodyFlowApp 启动时决定 night mode（默认浅色）。`BackgroundManager.clearIntermediateBackgrounds` 已加守卫：背景是 GradientDrawable/RippleDrawable 的容器视为可视玻璃面，不清底。
- **已知坑（本轮踩过）**：① 自绘 FrameLayout 里 track+dots 直接 addView 会叠放——用纵向 LinearLayout+weight；② 宽 0 时填充的 MATCH_PARENT 子项 measure 成 0 后不会自愈——`LgaFanCarousel.syncSlideWidths()` 显式落宽 + onLayout 矫正；③ Java 正则字符类相邻代理对折叠成 U+10FFFF，吞全角标点——stripEmoji 用码点遍历。
- **2026-09-03 第二轮（30946）已完成**：快捷入口 3×2 宫格化（LgaQuickTile 系列 style）、SongListActivity「播放全部」玻璃胶囊（btnPlayAll，整表入队起播）、热搜榜榜位数字品牌紫、`layout-sw600dp/activity_main.xml` 常驻图标 Rail（railAvatar 唤出完整侧栏 + 歌单/收藏/设置直达，汉堡键在该布局 GONE，MainActivity rail* null-safe 接线）。
- **性能修复**：MainActivity onPause 暂停 MiniPlayer 进度轮询(500ms)与封面旋转（onResume 按播放态恢复）；renderStackedCovers 重渲染前清容器（此前 onResume 反复叠加封面 ImageView）；LgaAuroraBackgroundView GONE 时跳过无效重绘。
- **遗留**：w720dp（无 Expanded 设备可验，暂缓）、Carousel 单可视张方案（已重写为叠放+淡入，规避平移 measure 踩空）。

## 网盘补全 + 关于页 + LGA 审计修复（2026-09-03 第三轮，30947）

- **网盘（CloudDriveActivity/WebDAV）补全**：①添加源对话框加「快速接入」预设 chips（坚果云/InfiniCLOUD/Alist/Nextcloud，点选自动填地址）；②保存后自动 PROPFIND Depth=0 连接测试并 Toast 结果（`WebDavClient.test`）；③目录浏览页「播放全部」玻璃胶囊（当前目录全部音频按浏览顺序入队，歌手填源名）；④源长按弹「编辑/删除」（编辑预填原值）；⑤`WebDavClient.resolveHref` 修复——绝对路径 href（`/dav/sub/`）此前会丢 scheme://host 致 404（单测抓出的真实 bug），单测见 `WebDavParseTest`（XML 解析/Base64 依赖 android stub，JVM 单测不覆盖，靠真机）。
- **关于页**：新增 `AboutActivity`（仅 6 项：版本号/更新日志/检查更新/Bug 反馈/明细/新手引导，全部复用 InfoDialogActivity、UpdateChecker、CreditsActivity、OnboardingPrefs）；侧栏「关于」与设置页按钮统一指向它；已注册 Manifest。
- **LGA 审计 P0/P1/P2 批量修复**（对照 `LGA_AUDIT_REPORT.md`）：sleep_timer/cross_match/listen_together/heatmap/lyric_card 五个全屏 Activity 根背景转透明（露粉金渐变）；`dialog_player_more.xml`（播放器更多浮窗）根透明+内卡 `mf_glass_bg`+滑块品牌紫；全库 Kotlin/XML `mf_accent`→`lga_brand_primary_bright`、`mf_champagne`→`lga_brand_primary`、金色曲线/淡紫/`#1A1A2E` 等违规 hex → 紫家族；`LxPluginManagerDialog` MONOSPACE→DEFAULT（LyricStyleManager 的等宽是合法字体功能，保留）；新增 `lga_brand_primary_bright_soft`(#1F8B6FE8) 补 `mf_accent_soft` 误伤。小部件/Onboarding 插画/art_gradient 按审计排除清单不处理。


## 构建高频坑：dexBuilderDebug AccessDeniedException（2026-09-13 记录）
- 症状：Kotlin 源码改动后 assembleDebug 间歇性失败于 `:app:dexBuilderDebug`（DexWorkAction / Failed to process ... kotlin-classes\debug），日志无具体文件。已复发 3+ 次。
- 根因：Windows 文件锁残留（前次构建的 dex 归档被杀软/索引服务/上次异常退出的 gradle daemon 占用）。
- 修复（固定动作）：`Remove-Item -Recurse -Force app\build\intermediates\dex\debug\project_dex_archive` 后重跑 assembleDebug，无需 clean。


## Glass Music 2.0 架构重构 · 强制约束（2026-09-22 用户拍板，最高效力）

> 真源：`docs/GlassMusic2_Rebuild_Spec.md`（V2.0）。本约束与既有「最小化改动」红线冲突时，**以用户本次明确选择为准**：本轮 Glass Music 2.0 重构采用「严格整体重建、删旧实现」路线，且下面第 4 条已按用户要求**原文照写**为强制规则。

1. **本任务定性为 Architecture Refactor，不是 Incremental Update**。目标是一个统一、干净、可维护、可扩展的 Glass Music 2.0，最终态禁止任何 V1/V2 并存残留。
2. **核心原则**：旧实现与新设计冲突 → **直接删除旧实现**。不兼容、不保留、不保守修改。禁止在旧系统基础上继续叠加代码。
3. **执行顺序不得跳步**：Phase 1 审计 → Phase 2 清理 → Phase 3 设计系统 → Phase 4 动画系统 → Phase 5 页面重构 → Phase 6 性能优化 → Phase 7 残留检查。
4. **残留检查（每个合入批次必做）**：全局搜索 `Old` / `Legacy` / `V1` / `Deprecated` / `TestTheme` / `Unused`；搜索 `animateDpAsState` / `animateFloatAsState`；确认不存在 `OldScreen` / `HomeScreenV1` / `PlayerScreenOld`。命中即清理。
5. **设计系统唯一真源** `ui/designsystem/`（Color/Radius/Typography/Spacing/Elevation/Motion/Glass）；**动画系统唯一真源** `ui/motion/`（MotionSpec/MotionTokens/MotionExtensions/MotionComponents）；**Glass 组件唯一真源** `ui/glass/`（GlassSurface/GlassSearchBar/GlassPlayer/GlassDialog）。禁止页面内散写硬编码 `12.dp`/随机色/裸 `tween()`/`spring()`。
6. **性能硬约束**：首页 60FPS+（高端 120FPS）、冷启动 <800ms、首页内存 <300MB、全页 Blur 组件 ≤2；禁止大列表内 `Modifier.blur()` 与逐项动画/逐项 Blur。歌曲列表用 `items(list, key={it.id})`。
7. **状态分层**：Composable 禁止直接调用 Repository，必须 Composable → ViewModel → UseCase → Repository。
8. 执行与提交时，任何涉及新增/删除/修改的批次都必须输出：①删除文件列表 ②新增文件列表 ③修改文件列表 ④架构树 ⑤残留检查结果。

> 注（工程安全边界，不因此推翻上述约束的效力）：数据层（MusicRepository/DB/MediaPlayer 播放链路/跨源解析）与规范无关，不因「裸删」误伤；旧 UI 应在对应新页面落地替换后才删除，最终态满足验收标准「无遗留/无重复/Legacy 全清」。

## 【硬性要求】能用现成就不自研（2026-09-25 用户指令，最高效力）

1. **默认姿态 = 不自己造轮子**。凡是"业界已有成熟做法"的能力（动画/转场/共享元素/手势/可视化/模糊取色/列表虚拟化/**一切 UI 交互手感**），**优先采用现成开源库或成熟开源项目的实现**，而不是手搓一套。
2. **对标基准**：以当前 **GitHub star 数最高的开源音乐播放器**（或同领域公认最佳开源实现）源码为参考对象，先克隆源码、读其实现、按其做法落地/移植。**禁止"自研奇奇怪怪的东西"**。
3. **强制举证**：任何自研方案在落地前，必须先说明"为什么现成库/现成做法不能满足或不可用"（许可证不兼容 / 依赖体积超限 / 与本项目工具链冲突 等），否则一律走现成方案。
4. **本规矩优先于"最小改动"与"个人偏好"**：与既有习惯冲突时，以"采用现成方案"为准。
5. 相关领域（动画/可视化）**先查现成**：动画库（如 Compose 动画、RecyclerView 动画、共享元素方案）、可视化库（如音频频谱可视化）、取色库（Palette）等，避免重复造轮子。
