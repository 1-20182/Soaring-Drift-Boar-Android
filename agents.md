# AGENTS.md

本文件记录悠音流音乐播放器开发中需要长期记忆的细枝末节规则，供后续开发参考。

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

## 测试设备

- 设备 ID：`85d56ea6`
- 型号：`24117RK2CC`（Redmi/小米）
- 用 `adb -s 85d56ea6` 指定设备执行命令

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
- `versionName` 必须与 `InfoPagerAdapter` 更新日志最新条目一致（曾出现 versionName=1.0 但日志到 v3.9.0 导致检查更新误判）
- 软件启动时自动检查更新（24 小时冷却避免频繁请求 GitHub API）

### 签名
- Debug 构建用固定 keystore：`app/melodyflow-debug.jks`，alias `melodyflow`，密码 `127879@XMH`，RSA 2048，SHA384withRSA
- 确保跨设备签名一致

### 品牌文本
- 所有用户可见品牌文本用「悠音流」（非 `MelodyFlow`）：UI 标签、文件路径、默认歌单名、通知标题

### 游戏功能
- 音乐游戏/休闲小游戏功能**已完全移除**，用户明确表示不再做任何游戏类功能
- 后续需求聚焦于音乐播放核心功能优化
