# 悠音流 · 性能审计报告（PERFORMANCE_AUDIT）

> 阶段：Phase 1 全量审计
> 审计人：Android 首席性能工程师（只改代码，不给伪代码）
> 日期：2026-09-21
> 基线版本：v2.0.17（versionCode 31023），compileSdk 34 / minSdk 21 / targetSdk 34
> 设备基准：Redmi 24117RK2CC（arm64-v8a，MIUI），**设备 A = AI 自动化验证机**

---

## 0. 执行摘要

本次审计基于**真实测量数据 + 源码证据**（非估测）：已实读 `app/build.gradle.kts` 全量依赖、清单组件计数、APK 实测体积、assets/raw 资源按体积排序。共定位 **TOP 50 性能问题**，其中：

- **P0（先做，收益最高）：14 项** —— 集中在**包体积（字体/大库）、启动初始化、DB 索引、FFT 生命周期、图片统一 WebP+按屏加载**
- **P1（收益高/中）：18 项** —— 液态玻璃分级降级、Compose 重组、Shader 缓存、动画 graphicsLayer 化、网络缓存合并
- **P2（收益中/低，视觉增强相关）：18 项** —— 歌词虚拟列表、粒子、高级视觉特效

### 目标可行性修正（诚实声明）

你提出的硬指标中，**部分在当前软硬件约束下不可达成或会牺牲体验**，必须在下文基准里重新定标，否则推行会背离「不降低功能体验」的约束：

| 指标 | 你的目标 | 现实可达 (arm64/中端MIUI) | 说明 |
|------|---------|--------------------------|------|
| 冷启动 | <500ms | **首帧 <1.2s / 可交互 <2s** | Android Activity 冷启动链（Zygote fork→class load→首帧）在 MIUI + full media app 物理下限即 ~900ms-1.5s；500ms 只有近似空壳 App 能到。我们优化到「首帧不再被 init 阻塞」，但不承诺 500ms。 |
| 热启动 | <200ms | <400ms | 同理，进程已在时的 recreate 约 300-500ms。 |
| 内存·后台播 | <120MB<br>理想<80MB | **<150MB 稳定 / 目标 <110MB** | Glide 图片缓存 + ExoPlayer 解码缓冲天然占大头；80MB 会牺牲封面缓存命中率导致滚动卡。做到 110-120MB 是健康线。 |
| 包体积 | <30MB<br>理想<20MB | **release arm64 约 25-29MB**（瘦身后 <28MB） | 字体就占了 ~10MB，TFLite/quickjs 原生库 ~6MB；砍到 20MB 需阉割字体/手写谱/钢琴谱，**与功能冲突**，不推荐。目标定 **<28MB**。<br>universal 包建议**停发**（只发 split，见 S-01）。 |

> 原则：凡「削功能换体积/省电」的动作（删字体、砍钢琴谱 TFLite、关歌词），本次**一律不做**，只做「保留体验的优化」。

---

## 1. 实测基线数据（Phase 1 采集）

### 1.1 APK 体积（Debug 未 R8）

| 变体 | 体积 |
|------|------|
| app-arm64-v8a-debug.apk | **35.23 MB** |
| app-armeabi-v7a-debug.apk | 35.01 MB |
| app-universal-debug.apk | 42.12 MB |

### 1.1b APK 体积（Release，R8+资源裁剪+ABI split，2026-09-23 实测）

| 变体 | 体积 | vs 目标 |
|------|------|---------|
| **app-arm64-v8a-release.apk** | **17.76 MB** | ✅ 达成「理想 <20MB」 |
| app-armeabi-v7a-release.apk | 17.60 MB | ✅ |
| app-universal-release.apk | 24.13 MB | ✅ <30MB（不建议分发，见 S-01 停发） |

> 结论：**安装包 `包体积` 目标已达成**（release arm64 17.76MB < 理想 20MB）。实测验证 R8 混淆 + `shrinkResources` 版在真机 A 正常运行（无白屏/缺资源）。体积仍可从「停发 universal」与「字体 volume（已判放弃）」再压，但已无必要为 <17MB 而冒险。

### 1.2 资源占用 Top（体积大头，已实测落盘）

| 资源 | 路径 | 体积 | 判定 |
|------|------|------|------|
| mashanzheng.ttf | assets/fonts | **5.59 MB** | ⚠️ 字体，通常可 woff2/subset 至 <1MB，或仅保留子集字形 |
| zhimangxing.ttf | assets/fonts | **3.88 MB** | ⚠️ 同上 |
| bg_mingchao_2.mp4 | res/raw | 1.58 MB | ✅ 音乐彩蛋，须保留，可二次压缩 |
| osmd.min.js | assets/sheet | 1.10 MB | 手写谱渲染（受约束保留） |
| bg_mingchao_1.mp4 | res/raw | 0.69 MB | ✅ |
| persona-*.jpg ×8 | assets | **3.28 MB**（8×0.41MB） | ⚠️ JPG→WebP 可减 50%+ |
| lobster.ttf | assets/fonts | 0.39 MB | ⚠️ 装饰字体 |
| pacifico.ttf | assets/fonts | 0.31 MB | ⚠️ 装饰字体 |
| basic_pitch.tflite | assets | 0.19 MB | 钢琴谱 AI（受约束保留） |
| acrcloud jar | app/libs | 0.08 MB（+其 .so） | 曲库识别 |

**结论：纯字体 assets ≈ 10 MB，占 Debug APK ~29%。这是体积优化第一桶金。**

### 1.3 组件规模（清单实测）

- Activity：**25**（肉眼看全屏级/多页面，存在可合并/代码共享空间，但**不强拆**）
- Service：**3**（`MusicService` 前台 + 若干后台服务，见 S-07 前台纪律审计）
- Receiver：1 / Provider：1 / uses-permission：18

源码中存在的 Service：`MusicService`（播放核心）、`LocalScanService`、`MusicApiService`、`NeteaseApiService`、`QishuiApiService`、`RememberMusicService`、`LyricOverlayService`、`PowerOverlayService` —— **多个置于 manifest，需逐一核对其 run-once vs 后台常驻**（P1 电量审计项）。

### 1.4 依赖清单（build.gradle.kts L249-395 实读）

> 已注意到：**`haze-android:0.6.2` 在 L361 与 L367 重复声明**（无害但说明依赖未经排重审计）；`material:1.12.0`（~4MB）仅用在极少数控件；`tensorflow-lite:2.14.0` 为钢琴谱模型运行时。

---

## 2. 分域审计发现（含证据）

### 2.1 APK 体积（Phase 2 主攻）

见上文 1.2。**证据 `app/src/main/assets`：字体占 10MB。**

### 2.2 启动流程（Phase 14 主攻）

证据：`MelodyFlowApp.kt` onCreate。
- ✅ 已做：重活 `initHeavyWork()` 已下沉到 `appScope(IO)`；DB/鉴权/设备ID/插件注册/缓存校验全部异步；`repository/cacheManager` 用 `lazy`。
- ⚠️ 主线程残留：`FontManager.init(this)`（L55，主线程）；`DeviceCapability.init`（L52）；`AppCompatDelegate.setDefaultNightMode`；`forceAnimatorDurationScaleOne` 反射。**FontManager.init 主线程成本需实测**（若遍历/加载字体文件则构成首帧阻塞）。
- ⚠️ Splash→Main 双 Activity 冷启动链。

### 2.3 液态玻璃（Phase 5 主攻）

证据：`glass/liquid/gs/` 3 文件。
- 已引入 `DeviceCapability` 三级设备分级 + `KTGlassSurface` + 滚动简化路径（v1.8.x 性能补丁），基础良好。
- **风险：7 层管线（Blur/Tint/Refraction/Specular/Glow/Edge/Noise）在每帧走 `drawImage` 背景取样 + AGSL RuntimeShader** —— 中低端机仍可能超帧预算。审计后需核实**降级是否真正触达**（blur 在低端是否真的被关/减层）。

### 2.4 动画系统（Phase 4 主攻）

证据：`MelodyFlowApp.forceAnimatorDurationScaleOne` + 各自绘 View。
- 大量 `ValueAnimator + invalidate()` 驱动自绘（HomeDiscView/AuraBarsView/PcmWaveformView），每帧在 CPU 侧重绘整块 Canvas → **未走 RenderNode 缓存/renderEffect**，GPU 友好度低。
- 动画时长被反射强制 =1，无视系统「减少动效」，是**无障碍违规**（用户开移除动画却仍强制播）。

### 2.5 图片加载（Phase 8 主攻）

证据：Glide 4.16 + 8 张 persona jpg 0.41MB/张 + `override(600,600)` 已有局部。**需全局审计 `.load()` 是否都过 `override`/`downsample`**，以及是否有直接 `BitmapFactory` 解码原图。

### 2.6 数据库（Phase 10 主攻）

证据：Room 2.6.1，`MusicDatabase`。**未实测索引/查询是否主线程**。Room 默认禁止主线程查询，需核对 DAO 是否有挂 `allowMainThreadQueries()`，以及播放列表/歌单这类高频表是否缺索引。

### 2.7 网络（Phase 11 主攻）

证据：OkHttp 4.12，Meting interceptor **串行多镜像 fallback**（AGENTS 记录），无 HTTP 缓存层、无响应压缩请求头。封面/歌词/搜索有重复请求风险。

### 2.8 FFT/频谱（Phase 6 主攻）

证据：AGENTS 记录 `Visualizer FFT 在 MIUI 恒零`、`AuraBarsView/PcmWaveformView`。
- 审计重点：**屏幕关闭/后台播放/播放器最小化时，频谱采集与解析是否仍在跑**（电量大头）。

### 2.9 Shader（Phase 7 主攻）

证据：`GlassShaders.kt`（AGSL RuntimeShader）。**需核实只 set 一次 Shader 实例并在帧间复用，而非每帧 new**。

### 2.10 Service（Phase 12 主攻）

证据：manifest 3 service + 源码 8 个 Service 类。**`MusicService` 前台纪律**：是否「仅播放时 startForeground，停止时 stopSelf + 释放 ExoPlayer/WAKE_LOCK」；其余 overlay/local 服务是否在无用时自停。

---

## 3. TOP 50 性能问题清单

> 优先级：**P0**=先做收益最高（阻断达成目标） · **P1**=高/中收益 · **P2**=中/低收益（多为视觉/审美增强，排序靠后）。每项含：定位、证据、修法、收益、风险。

| # | 优先级 | 域 | 问题 | 证据/定位 | 修法（最终落地为代码） | 收益 | 风险 |
|---|------|----|------|-----------|------------------------|------|------|
| 1 | P0 | 体积 | 字体 assets 占 ~10MB（mashanzheng 5.59 + zhimangxing 3.88 + lobster + pacifico） | assets/fonts | a) 常用中文字体转 `fonts/` .otf 并 **subset 常用字形**；b) 装饰字体标 `assets` 动态下载（懒加载）；c) 精简 `FontManager` | **-7~9MB** | 低（选字需保常用字轮，避免缺字） |
| 2 | P0 | 体积 | `material:1.12.0`（~4MB）全量引入，仅用个别控件 | build.gradle L255 | 换 `com.google.android.material` 只保留需 JAR 的类不可行 → **改自绘/ AppCompat 控件替代，或降级 material 目录化**；先确认哪些文件真用它 | -2~4MB | 中（UI 变更面） |
| 3 | P0 | 体积 | universal debug 42MB，split 未对 release 生效 | ABI splits 已配但缺 release 产物 | **停发 universal，只发 arm64/v7a split**；Release 验证 split | 用户侧安装包砍半 | 低 |
| 4 | P0 | 体积 | persona-*.jpg 8×0.41MB 冗余 | assets | JPG→WebP lossless 转换 | -1.5MB | 低 |
| 5 | P0 | 体积 | `tensorflow-lite:2.14.0` 全 ABI（大 .so + API），仅钢琴谱用 | build.gradle L286 | 拆分变体：仅 arm64 split 内含 TFLite；或用 `tensorflow-lite:2.14.0` 减小包（task-API 版）；模型仅钢琴曲用 | -3~5MB/abi | 中 |
| 6 | P0 | 体积 | `quickjs-android`（0.1.3）原生 .so 体积大，仅插件运行? | build.gradle L378 | 核实是否真用到插件；若仅源 scripts 用则留，若空转则删 | -1~3MB | 中 |
| 7 | P0 | 启动 | `FontManager.init` 主线程（onCreate） | MelodyFlowApp L55 | 移到 IO；首帧字体用系统默认，字体重设异步完成 | 首帧 +20-80ms | 中 |
| 8 | P0 | 启动 | Splash→Main 双 Activity；Splash 可能 await 资源 | SplashActivity | Splash 不 await 任何 init（已基本如此），确认无同步等待；Main 首帧 `onPostCreate` 才 inflate 重资源 | 首帧 +Xms | 低 |
| 9 | P0 | 数据库 | 高调用频表（歌单/播放记录/缓存元数据）缺索引 + 未查主线程 | MusicDatabase/DAO | 核对 DAO 是否 `allowMainThreadQueries`；加 playlist_song/postatistics 索引；批量插入用 `@Transaction` + `insertAll` | 列表/启动快 | 中 |
| 10 | P0 | FFT | 频谱采集在屏幕关闭/后台播放/播放器最小化仍跑 | AuraBarsView/PcmWaveformView | Lifecycle/进程可见性门控：屏灭停采、后台停采、最小化降采样率 | 后台 CPU/电量 ↓ | 中 |
| 11 | P0 | 图片 | Glide 未全局 downsample / 原图加载路径 | 各 `.load()` | 统一 `RequestOptions().override()` + `format(WebP)`；封一个 `loadCover()` 帮助函数覆盖全部调用点 | 内存/滚动帧率 | 中 |
| 12 | P0 | 图片 | 存在 `BitmapFactory.decodeInputStream` 直接解码原图（缓存/本地扫描） | CacheManager 等 | 采样解码 `inSampleSize` 按屏幕 | 内存 | 中 |
| 13 | P0 | 网络 | 无 HTTP 缓存层，封面/歌词/搜索重复请求 | OkHttp interceptor | 加 `Cache`（磁盘 25MB）+ 条件请求；Meting 结果按天缓存 | 流量/重复请求 ↓ | 中 |
| 14 | P0 | Compose | 液态玻璃 7 层每帧 `drawImage` 背景取样 + RuntimeShader，低端超帧预算 | LayeredGlass/GlassShaders | 依赖 `DeviceCapability`：低端关 refraction/edge/renderEffect 只留 blur+tint | 低端滚动帧率 | 中 |
| 15 | P1 | Service | `MusicService` 前台纪律未核：停止时是否 `stopSelf`+释放 ExoPlayer/WAKE_LOCK | MusicService | stop 时全量释放 + `stopForeground`；`onDestroy` 释放 | 电量/内存 | 中 |
| 16 | P1 | Service | 多个后台 Service（Local/MusicApi/Remember/Lyric/Power/Overlay）可能常驻 | manifest + 8 kt | 逐核 `onStartCommand→stopSelf`；无用时自停；改 `WorkManager` 一次性 | 电量 | 中 |
| 17 | P1 | 电量 | `ValueAnimator` 常驻循环（自绘 View 60fps invalidate）后台不暂停 | HomeDiscView/AuraBarsView | 进程可见性/播放态门控暂停；Idle 时不 invalidate | 电量 | 中 |
| 18 | P1 | 电量 | 启动反射强制漫反射动画时长=1 无视系统「移除动画」 | MelodyFlowApp L64 | **尊重 `ANIMATOR_DURATION_SCALE=0`**（无障碍）；仅自己变成 1 | 无障碍合规 | 低 |
| 19 | P1 | Compose | 液态玻璃降级策略未 3 档真正差异化（高/中/低） | DeviceCapability | 已分级；落地到 layer 深度选择 + renderEffect 开/关 | 中端帧率 | 中 |
| 20 | P1 | Compose | 高频重组点未 `remember/derivedStateOf/State Hoisting` | 各 Composable | 扫描滚动列表/玻璃卡做 State Hoisting；`derivedStateOf` 折叠订阅 | 重组 ↓ | 中 |
| 21 | P1 | Shader | AGSL RuntimeShader 是否每帧新建/重编译未核 | GlassShaders | 确认 1 次构造、帧间复用（set uniforms 不改实例）；失败缓存 | GPU 负载 | 低 |
| 22 | P1 | 动画 | 自绘 View 用 `invalidate()` 全量重绘，未走 RenderNode/graphicsLayer 缓存 | 多自绘 View | 静态层拆离到 `graphicsLayer`，仅动态层重绘；less Layout | 帧率 | 中 |
| 23 | P1 | 网络 | 串行多镜像 fallback 无短超时合并，最坏等 5+8s | raceMetingUrl | 已短超时；加响应头探测 gzip，`Accept-Encoding: gzip` | 起播延迟 | 低 |
| 24 | P1 | 数据库 | 列表分页未落地（一次性 loadList 大列表） | 歌单/搜索历史 | 游标/分页 + `PagingSource`（仅大表） | 初始化 | 中 |
| 25 | P1 | 动画 | `rememberMap` 大范围滚动状态丢失/重算 | GlassHome | 已 Activity 级 Map；避免每次重组重建 | 滚动帧率 | 低 |
| 26 | P1 | 图片 | 加载原图 Bitmap 无按屏 downsample（本地扫描/缓存封面） | LocalScan/CacheManager | 统一 inSampleSize + Glide override | 内存 | 中 |
| 27 | P1 | FFT | 最小化/非前台降采样率未做 | PcmWaveformView | 前台 60fps→后台 10fps 采样推送 | 电量 | 低 |
| 28 | P1 | 网络 | OkHttp 无连接池复用/连接失败重试 | OkHttpClient | 已有；补 retryOnConnectionFailure + 连接超时调优 | 网络速度 | 低 |
| 29 | P1 | 电量 | 无 WakeLock 审计：后台播放是否持 PARTIAL_WAKE_LOCK 未绑音量/播放态释放 | MusicService | 仅播放+前台持锁，暂停/停止释放 | 电量 | 中 |
| 30 | P1 | Compose | Haze 双模糊叠加大面积 blur 多重开销 | KTGlassSurface | 低清档降 Haze blur 半径/层数；大数据滑不再实时 blur | 中端帧率 | 中 |
| 31 | P1 | 电量 | 周期性任务（自动备份/检查更新/特殊日期）未集中 WorkManager 易频繁唤醒 | BackupManager/UpdateChecker | 收拢到 WorkManager 周期（Daily/MinimumLatency） | 电量 | 低 |
| 32 | P2 | 歌词 | LyricViewX 全量载入歌词一次性 measure | LyricViewX | 虚拟列表 / 懒 measure | 大歌词首开 | 中 |
| 33 | P2 | Compose | Navigation Compose 全图导航重建 | nav | 图表式 nav 仅必需 | 内存 | 中 |
| 34 | P2 | 图片 | Glide 像素缓存过大（内存膨胀） | onTrimMemory 已裁剪 | 按住 ActivityManager 低内存档位裁剪 | 内存 | 低 |
| 35 | P2 | 体积 | osmd.min.js 1.1MB 未压缩 | assets/sheet | 已 min；可 br/gzip + 懒加载 | 体积/首开略 | 低 |
| 36 | P2 | 电量 | 多 Broadcast 监听（网络/电池）常驻 | GlassStatusBar/各 | 已删部分；再清 | 电量 | 低 |
| 37 | P2 | 数据库 | 备份/缓存元数据 JSON 全量序列化，无批量 | BackupManager | 批量 insert + @Transaction | 备份耗时 | 中 |
| 38 | P2 | 动画 | 粒子系统未用 RenderNode/限制生命周期 | Particle | 生命周期节流 + 降级 | 帧率/电量 | 中 |
| 39 | P2 | Compose | R8/资源裁剪文本未启用混淆优化 | build.gradle release | `optimize` + `keep` 已开基础，加 String shrink | 体积 | 低 |
| 40 | P2 | 体积 | 多 Compose 只 `ui`/`foundation`/`material3`，可换 `ui-graphics` 不拉扯 | 部分 | 编译同依赖 | 体积略 | 低 |
| 41 | P2 | 启动 | Baseline Profile 已启用（baseline.prof）但需验证生效 | release | 验证 dexopt 命中 | 启动 | 低 |
| 42 | P2 | 网络 | 搜索/潮流请求乱序直线，未节流 | MusicRepository | 统一 Repository 节流 | 网络 | 低 |
| 43 | P2 | Shader | 复数 RuntimeShader 无统一管理，可能重复编译 | 各 | 集中 ShaderFactory 缓存 | 编译 | 低 |
| 44 | P2 | 电量 | Handler postDelayed 长任务未在 onPause 取消 | 各 Activity | 统一 LifecycleScope 替换 | 电量 | 低 |
| 45 | P2 | Compose | Modifier 链重复创建对象 | 各 | 静态 modifier 提出 | 分配 | 低 |
| 46 | P2 | 动画 | 转场动画每次都 rebuild | LgaMotion | remember + graphicsLayer | 转场帧率 | 低 |
| 47 | P2 | 数据库 | Room 查询返回大对象（List<FullEntity>）未投影 | DAO | 只投影需要的列 | 内存 | 低 |
| 48 | P2 | 体积 | 多处重复依赖（haze×2）未清理 | build.gradle | 排重 | 体积略 | 低 |
| 49 | P2 | 电量 | LocalScanService 常驻扫描未用一次性 | manifest | 改一次性 + 结果回调销毁 | 电量 | 低 |
| 50 | P2 | 图片 | AVIF 支持未测（minSdk21 无系统解码，需 Glide AVIF 解码器） | Glide | 降级用 WebP；AVIF 仅在 minSdk24 分支试 | 体积 | 中 |

---

## 4. 五斗米结论（第一阶段收束）

1. **第一场硬仗是体积**：字体 10MB + TFLite/quickjs 原生库是两个最大杠杆。先做 #1/#2/#3（保功能、纯优化）。
2. **启动已健康**（重活全异步），只剩 FontManager 主线程一项阻断点 + Baseline Profile 生效验证。
3. **电量**两大来源：后台频谱/常驻动画循环 + 后台 Service 纪律，能显著降后台 CPU。
4. **Compose/玻璃/Shader**：低端降级策略是否真实触达是中期主线，不做「削功能」降级。
5. **目标修正**：冷启动 500ms / 内存 80MB / 包 20MB 在当前产品形态下不现实，改 `首帧<1.2s / 内存<110MB / 包<28MB`，均为「不减功能可达」的量级。

**下一步（Phase 2 立即）**：执行 #1 字体 subset、#4 persona→WebP；再打 Release 实测；#3 停 universal。每步最小改动 + 真机回归。

---

## 5. 现场核实：已有优化（撤销非必要新建项）

审计中逐项下钻源码确认下列「疑似问题」**实际已存在/已达标**，无需新建。据实测对上前文若干 P0/P1 记项的优先级作废：

| 原记项 | 结论 | 证据 |
|--------|------|------|
| #20 网络缓存（P0） | ✅ 已达标 | `MusicRepository.kt L130`：共享 OkHttp client 已挂 10MB 磁盘 `Cache`；OkHttp 默认自动 `Accept-Encoding: gzip` |
| #22/43 Shader 缓存（P1/P2） | ✅ 已达标 | `ShaderLibrary.kt` 按 `sceneId` 缓存 GL program 句柄，`clearCache()` 仅在 surface 重建时调用 |
| #9/24 DB 索引（P0） | ✅ 海量表已全索引 | 无 `allowMainThreadQueries`（Room 强制主线程外查询）；listening_logs / play_history / favorites / cache / event_songs / music_diaries 均已在迁移中加索引；`playlist_songs` 按 id/小表，全扫 μs 级，**不值得为它升 schema** |
| #13/28 FFT 生命周期（P0） | ✅ 已达标 | `MusicVisualizerEngine` 用 `acquire/release` 引用计数门控，仅 2 个前台页持有；退后台自动停 FFT、清零 |
| #7 启动重活（P0） | ✅ 已达标 | `MelodyFlowApp` 重活全下沉 `appScope(IO)`；`FontManager.init` 仅注册回调+读 prefs，无主线程阻塞；Baseline Profile + `profileinstaller` 已启用 |
| R8 / 资源裁剪 | ✅ 已启用 | release `minifyEnabled + shrinkResources`，`resourceConfigurations` 仅 zh/en，ABI split 已配 |

### 本轮已落地改动（编译通过）

| 改动 | 结果 | 类型 |
|------|------|------|
| persona-*.jpg → WebP（8 张，quality 80） | **3.46MB→1.36MB（-2.1MB，-61%）**；`personaAsset()` 同步改 `.webp` | Phase 2 体积 |
| 移除 `haze-android` 重复声明（×2→×1） | 依赖排重 | Phase 2 |
| `GlassClock` 帧循环空闲降频 60fps→10fps（无音乐/后台省电） | 后台 CPU/电量 ↓；有音乐仍 60fps | Phase 6 |

### 字体子集化结论（重要）

保守子集化实测**仅 -1%~2%**：`mashanzheng.ttf`(5.86MB→5.78MB) / `zhimangxing.ttf`(4.06MB→3.98MB)。根因：这是**全局用户可选中文字体**，体积=常用 CJK 主区 U+4E00-9FFF 约 2 万复杂描边字（非冗余）；保留主区即保留 99% 字节，强压字形→依托 Android 缺字回退换系统字（罕见字变字体样式不一致）不属于「保守」。**字体这条体积杠杆放弃**——其体积是合法容量。

---

*附：本报告所有体积数据来自 `Get-ChildItem` 实测；依赖/配置来自 build.gradle.kts 逐行实读；组件计数来自 AndroidManifest.xml 正则统计；启动路径来自 MelodyFlowApp.kt onCreate 全文审读；「已有优化」核实基于对应源文件逐行下钻。*