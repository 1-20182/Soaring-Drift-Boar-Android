# 更新日志

所有项目的显著变更都将记录在此文件中。

格式基于 [Keep a Changelog](https://keepachangelog.com/zh-CN/1.0.0/)，
并且本项目遵循 [语义化版本](https://semver.org/lang/zh-CN/)。

## [Unreleased]

### Added
- 端侧 AI 模型下载管理器（阶段 3）：
  - 新增 `SimpleModelDownloadManager`：OkHttp Range 请求断点续传 + StateFlow 状态聚合，支持下载 / 暂停 / 取消 / 删除 / SHA256 校验（当前阶段降级为大小校验，待 release 填值后启用真实校验）；进程重启从 `.part` 文件大小自动恢复
  - 故意省略的复杂度（YAGNI）：不用 WorkManager（用户主动触发的前台操作）、不用 Room 持久化（从文件大小恢复足够可靠），升级路径已在源码注释中标注
  - `AISettingsActivity` 新增「端侧 AI 模型」区：展示内嵌嵌入模型（开箱即用）+ 可下载 LLM 列表（Qwen2.5-0.5B Q4_K_M / Q8_0），实时显示下载进度 / 速度 / 暂停 / 校验状态，预检失败（存储/RAM/ABI 不达标）弹框提示
- AI 推荐合并到首页（阶段 3-A）：
  - 新增 `DefaultSmartRouter`：SmartRouter 接口的最小可用实现，按优先级路由云端 API（CLOUD_LLM）→ 本地 LLM（LOCAL_LLM，stub）→ 规则降级（RULE_FALLBACK，取榜单歌曲占位）
  - 移除底部「AI 推荐」Tab，三场景切换（每日推荐 / 相似歌曲 / 场景电台）合并到首页 `HomeFragmentV3` 顶部 `MaterialButtonToggleGroup`
  - 首页推荐区数据源从 charts 占位切换到 `SmartRouter.recommend()` Flow，流式更新列表，显示来源标签（云端/本地/规则/已降级）
  - 接入 `CandidateAligner`：CLOUD_LLM 路径 LLM 返回结果先经对齐器校验曲库存在性并回填 `songId`/`url`/`pic`/`playable=true`，让推荐歌曲真正可播放；三级降级（歌名+歌手 → 仅歌名 → 仅歌手首首）+ 缺位补全（同歌手 → 风格）由对齐器负责；对齐 0 命中时自动降级到 RULE_FALLBACK
- V20 专辑搜索补全：
  - `MusicRepository.searchAlbum()` 新增：Meting API 不支持按关键词搜专辑（无 type=album 关键词搜索），用 type=search 搜歌曲后按 `album` 字段过滤（同 searchArtist 模式）；天花板：limit=30 截断，升级路径 cloudsearch type=10
  - `SearchViewModel.search()` 改三路并行（歌曲/歌手/专辑 async），总延迟 ≈ max 而非 sum；`SearchState` 加 `albumResults`
  - 搜索 Tab 从 2 个（歌曲/歌手）增至 3 个（歌曲/歌手/专辑）；专辑 Tab 按 `album` 字段 `groupBy` 聚合成 `AlbumGroup`（封面+专辑名+歌手·N首），点击播放整张专辑
  - 新增 `AlbumAdapter` + `item_album_card.xml`（复用 item_song 视觉语言，无收藏/缓存按钮）
- V20 全局轻量动态星河背景：
  - 新增 `AnimatedGalaxyDrawable`：自定义 Drawable，线性渐变背景 + 径向星云呼吸 + 64 星点闪烁，`scheduleSelf` 自驱动 ~24fps，View 不可见时不 draw 自动停止（零独立线程，零 RenderThread 常驻开销，不影响列表滚动）；支持明暗双套配色
  - `BackgroundManager.applyDefaultBackground()` 默认背景分支改用 `AnimatedGalaxyDrawable`（custom bg / gradient 分支保留）
  - 6 个 Fragment 布局根背景从 `?attr/colorSurface`（不透明）改 `@android:color/transparent`，让动态背景透出；item 卡片保持 `?attr/colorSurfaceContainer` 不透明保证文字可读

### Changed
- V20 页面动画大批量优化（UI/UX）：
  - 新增 `Animation.MelodyFlow.Activity` windowAnimationStyle + 4 个过渡 anim（enter/exit/pop_enter/pop_exit），所有 Activity 统一淡入微位移过渡，告别硬切
  - 新增 `layout_galaxy_enter` LayoutAnimation（alpha + translate Y 错峰渐入），应用于 6 个 RecyclerView/ViewGroup（搜索结果/本地歌曲/收藏/首页推荐/首页榜单/设置卡片），列表首次布局 item 错峰渐入
  - ViewPager2 已有视差切换动画（MainActivity），无需改动
- `Chart` 模型新增 `var picUrl: String?` 字段，`getCoverUrl()` 返回 `picUrl ?: ""`，支持异步填充封面 URL
- `HomeFragmentV3` 异步加载每个榜单第一首歌的封面填入 `chart.picUrl`，修复首页推荐/最近播放只显示默认图标的问题
- 搜索界面 `fragment_search.xml` 的 `contentContainer` 加 `paddingTop="?attr/actionBarSize"`，修复热搜榜被顶部 SearchBar 遮挡的问题
- `item_home_card.xml` 卡片 padding 从 8dp 改 12dp，marginBottom 从 8dp 改 12dp，歌名 marginTop 从 8dp 改 12dp，缓解整体过于紧凑
- 底部导航从 4 项（首页/搜索/库/AI推荐）改为 3 项（首页/搜索/库），横屏 NavigationRail 同步移除 navAI
- 首页信息架构重排（修复「看不见 AI 推荐」「最近播放显示成榜单名」问题）：
  - AI 推荐三场景切换区（每日/相似/电台）+ 推荐网格从首页中部上移到顶部（紧跟 greeting），让用户一进来就看到 AI 推荐
  - 「最近播放」区数据源从 charts 占位切换到 `repository.getHistory()` Flow，显示真实最近播放的歌曲（之前显示「热歌榜/新歌榜/飙升榜/原创榜」等榜单名是占位假数据）
  - `RECENT_MAX` 从 8 改为 5（横滑卡片更紧凑，避免一屏显示过多榜单名卡片造成滑动错觉）
  - `HistoryEntity.toChart()` 扩展函数把历史记录映射成 Chart 复用 HomeCardAdapter，不新建 Adapter
- 辅助 Activity 主题统一收尾（阶段 2-E）：
  - 删除死代码：`AIRecommendationActivity` + `AIRecommendationFragment` + 2 个对应布局 + Manifest 注册（已被合并到首页，无任何引用方启动）
  - `SettingsActivity` 移除已失效的「启动页面」卡片（AI Tab 已删，单选项无意义；保留 prefs 读取兼容性，旧值 `"ai"` 仍映射到首页）
  - `activity_playlist.xml` 工具栏从 `androidx.appcompat.widget.Toolbar` 升级为 `MaterialToolbar`，硬编码 `@color/surface` / `@color/text_primary` / `@color/text_secondary` 改为主题属性 `?attr/colorSurface` / `?attr/colorOnSurface` / `?attr/colorOnSurfaceVariant`
  - **结论**：13 个辅助 Activity 主题切换已自动完成（v3.0 主题基座重写时，所有 `@color/*` 旧 token 已映射到 MD3 等价值并支持深浅色双套，所有 Activity 均在 `Theme.MelodyFlow` 下，无硬编码十六进制颜色），无需逐个重写布局

### Fixed
- V19 进入播放列表后歌词有时不显示修复（用户反馈"进入播放列表他这个歌词就自动隐藏了"）：
  - **根因**：`loadLyrics()` 立即设 `lyricStageView.visibility = GONE`；切歌后退出播放列表时 `foldContent(false)` 恢复 alpha 但不恢复 visibility，需等 `updateLyricsFocusPosition` 重评 visibility（受歌词加载状态影响），存在时序窗口导致歌词不显示
  - **修复**：`hideCoverQueue()` 在 `foldContent(false)` 后 postDelayed 320ms 调用 `updateLyricsFocusPosition(service.getCurrentPosition())` 强制重评 visibility（等动画结束后再刷新，避免被动画覆盖）

- V18 歌曲切换 UI 更新延迟修复（用户反馈"播放列表更新不及时/播放一首歌却播放成另一首/歌曲固定性不高"）：
  - **根因**：V16 修复把 `notifySongChanged` 从 `playAt`/`playSong` 等方法移到了 `startPlayback` 内部（异步协程），导致 UI 要等网络请求（获取 URL）完成才更新；这期间用户若再次点击切歌，异步的 `notifySongChanged(A)` 可能在 `playAt(B)` 之后才触发，UI 显示 A 但实际播放 B
  - **修复**：`notifySongChanged(song)` 移到 `playCurrentWithSource` 旧播放器清理后、失败跳过路径之后、`playJob` 启动前（主线程同步调用）；删除 `startPlayback` 内部的 `notifySongChanged`（避免异步竞态）；UI 现在在旧播放器停止后立即更新到新歌曲，无需等网络请求

- V17 搜索"歌手/专辑/歌单"tab 全部空结果修复（用户反馈"点击歌手、专辑、歌单都显示未找到相关的歌曲"）：
  - **根因**：Meting API 的 `type=artist&id=关键词` 实测返回 `{"error":"unknown song"}`（需要歌手 ID 而非名字），`type=album` 返回 `{"error":"unknown type"}`（完全不支持）；`MusicRepository.searchArtist`/`searchAlbum` 调用的 API 端点本身就是错的，永远返回空
  - **修复 searchArtist**：改用 `type=search` 搜歌曲后按 `artist` 字段过滤包含 query 的结果（实测搜"周杰伦"返回 30 首全部匹配）；同时修复 `CandidateAligner` 的歌手对齐路径（AI 推荐降级的潜在根因之一）
  - **移除"专辑/歌单"tab**：Meting API 不支持按关键词搜索专辑/歌单（无对应 type），保留只会永远空结果；搜索 Tab 从 4 个精简为 2 个（歌曲/歌手）
  - **移除 dead code**：`MusicApiService.searchArtist`/`searchAlbum` + `MusicRepository.searchAlbum` + `SearchState.albumResults` 全部删除（YAGNI）

- V16 歌曲切换时序 + 更新日志 + 赞赏入口修复（用户反馈"换歌后旧歌仍播放/更新日志没更新/赞赏码没有了"）：
  - **歌曲切换时序**：`MusicService.playCurrentWithSource` 将旧播放器清理（stop/reset/release）移到方法最前，在失败跳过路径之前执行，避免旧音频在新歌失败时继续播放；`playSong`/`playAt`/`playNext`/`playPrevious` 四处删除过早的 `notifySongChanged` 调用（startPlayback 内部已有），UI 只在新播放器开始准备时才更新；stop() 抛异常时 catch 块仍尝试 reset()/release() 防止播放器泄漏（偶发播放错误的潜在根因）
  - **更新日志**：`InfoPagerAdapter.getChangelog()` 补充 v3.0.0 区块（沉浸式播放页/银河粒子复刻/AI 推荐合并首页/主题重写/3D 歌单架/歌曲切换时序修复等），原停在 v2.2.0
  - **赞赏入口恢复**：`activity_settings.xml` About 卡片新增"赞赏支持"按钮（Outline 样式），`SettingsActivity.kt` 添加点击启动 `DonateActivity` 处理器；DonateActivity + 布局 + QR 图片 + Manifest 声明均完好，仅 v3.0 LibraryFragment 重写删除了原入口

- V15 沉浸式播放页纯净重排（用户反馈"不做封面/歌词正中间/按钮独立/要旋转动画/侧列表太小"）：
  - **主页不做封面**：`GalaxySurfaceView` 新增 `setCoverVisible(false)` 跳过封面模糊层+清晰黑胶+进度环绘制，galaxy 纯净粒子全景；`PlayerActivity.updateCoverView` 仍加载封面用于 CoverPalette 取色（歌词/标题/频谱渐变不变），但不再喂 galaxy 显示
  - **歌名/歌手顶部居中**：横竖屏 `activity_player.xml` 的 `tvTitle`/`tvArtist` 从底部上移到 topBar 下方居中；`lyricStageView` 约束改为 top/bottom→parent 居中（屏幕正中央），`clickable=false` 让触摸穿透到 galaxy 双击唤起队列
  - **旋转折叠动画**：`foldContent()` 对 lyricStageView/tvTitle/tvArtist/spectrumView 施加 rotationY(-25°)+scale(0.8)+translationX+alpha 折叠/展开（"旋转动画"感），galaxy 粒子与底部按钮不受影响保持全屏/独立
  - **overlay 交互修正**：点击中间专辑 → 切换播放（`ivDetailCover.setOnClickListener`→`onPickCallback`），点击空白处才退出；snap 切换时 `ivDetailCover` 翻牌动画（rotationY 0→90→0）
  - **侧列表放大**：`item_cover_card.xml` 90→130dp，overlay rv 宽 110→140dp（用户反馈"太小了"）
  - **横屏禁用滑动手势**：`setupSwipeGestures.onFling` 横屏直接 return false（用户反馈"右滑空白页"）

- V14 cover-flow 队列布局重设计（用户反馈"边缘显示封面 + 中间显示详细信息"）：
  - 背景特效丢失修复：scrim 从 30% 降到 5%，去掉 rootLayout alpha 动画（旧值 0.85 + 30% dim 叠加导致银河粒子"完全没有特效"）
  - 布局改为"中间大封面详情 + 右侧边缘小封面列表"：中间 220dp 大封面（圆角）+ 歌名/歌手，右侧 110dp 宽 90dp 方形封面 cover-flow 列表
  - `item_cover_card.xml` 从 200dp 宽长方形（封面+文本）缩为 90dp 方形纯封面（详情移至中间区）
  - 加 `LinearSnapHelper.findSnapView` 监听滚动停止 → 实时更新中间详情区封面/歌名/歌手
  - `submit` 后自动滚动到当前播放歌曲位置 + 更新详情
  - 去掉 rootLayout 旋转转场（用户反馈"粒子动画应全屏/全景、按钮应独立、页面单一化"）：`CoverQueueOverlay.show/hide` 改为纯 overlay translationX + alpha 滑入/滑出，galaxy（SurfaceView）与底部播放按钮留在 rootLayout 中保持全屏不动；淡出范围从仅 `lyricStageView` 扩展到 `tvTitle`/`tvArtist`/`spectrumView`，让位更彻底


- 修复「已缓存歌曲」列表显示歌曲 ID 而非歌名的问题（issue #2）：
  - `CacheManager.restoreCachedFilesFromDisk()` 占位条目不再把 songId 拼入 songName，避免在补全失败时把 ID 当歌名展示
  - `completeMissingCacheInfo()` 对 Meting API 返回的相对路径（如 `/meting/?type=pic&...`）调用 `resolveRelativeUrl()` 拼成绝对地址后再缓存封面/歌词
  - 新增 `executeFollowingRedirects()` 手动跟随 301/302/307/308 重定向（client 配置 `followRedirects(false)`），修复 `cachePicture()` / `cacheLyrics()` 因 pic/lrc 接口 302 重定向导致封面与歌词缓存失败的问题
  - `Song.getCoverUrl()` 支持返回本地缓存文件路径（/sdcard、/storage、/data 前缀），让已缓存歌曲在断网或 API 失败时仍能展示本地封面

### Mineradio 视觉移植（V3-V7）
- V3: 词级 LRC 解析修复尾随空格；PlayerActivity 接入 LyricStageView 当前行逐字填充舞台 + 鼓点发光
- V4: 接入 androidx.palette 动态取色，封面加载后喂银河粒子与歌词舞台主色调（vibrantSwatch → mutedSwatch → dominantSwatch 三档兜底）
- V5: LyricAdapter 改用主题属性（?attr/colorPrimary / colorOnSurfaceVariant）替代硬编码绿色，自动适配深浅色
- V6: 新增 Shelf3DView（OpenGL ES 3.0 carousel 卡片阵型 + 触控旋转 + 拾取）与 Shelf3DDialog；双击封面唤起 3D 歌单架切歌
- V7: 新增 layout-land/fragment_home_v3.xml 横屏双栏布局（40% AI 推荐 + 60% 最近播放/排行榜）；applyResponsiveLayout() 横屏固定 2 列
- V7-3: 删除横屏右侧播放队列面板（rightPanel），mainContent 占满全宽；同步清理 MainActivity 中 `initPlaylistRecyclerView`/`updatePlaylistData`/`updatePlaylistHighlight` 死代码；修复竖屏首页 `tvChartsTitle` 与 `tvRecentTitle` 重叠（锚点从 `rvRecommend` 改为 `rvRecent`）
- V7-3 Fixed: 修复 `GalaxySurfaceView` 渲染线程 `ConcurrentModificationException` 崩溃（点击播放闪退根因）— `initParticles()` 从 `surfaceChanged` 移到 `surfaceCreated` 的 `startRendering()` 之前，消除主线程 add 与渲染线程 forEach 的竞态
- V8: `GalaxySurfaceView` 银河粒子壁纸首版（Canvas + SurfaceView，dpr 缩放 + ADD 混合 + 节拍脉冲）；竖屏歌词 overlay 用 70% 实色 colorSurface 面板 + horizontal slide 动画（用户反馈「比较突兀」，V9 已重写）
- V9: 银河粒子完美复刻原版 `wallpaper.html` + 竖屏歌词沉浸式玻璃重写：
  - **rand 函数修正（CRITICAL）**：V8 误用 GLSL 经典哈希 `fract(sin(seed*12.9898)*43758.5453)`，原版实际用 `abs(sin(seed*3187.917)*43758.5453) % 1` — 乘数与归约方式都不同，导致所有粒子参数（x/lane/z/size/speed/wobble/twinkle）为错误序列；修正后粒子场与原版完全一致
  - 粒子 1-based 索引（`val i = idx + 1`，首粒子 seed=11.37）；dpr `min(1.35, max(1, density))` + `canvas.scale(dpr,dpr)` 对齐原版 `setTransform`
  - 背景对角线性渐变 `#050608 → rgba(primary,.12)@.52 → rgba(secondary,.10)`；封面两层绘制（模糊层 *1.24 scale + alpha .16 + blur 28px / 清晰层原尺寸 + alpha .20）+ 呼吸 `side=min(W,H)*(.42+sin(now*.21)*.012)` + 浮动 `y+=sin(now*.37)*8`
  - aura 径向渐变 highlight@.12 @0 / secondary@.08 @.34 / transparent @1，globalAlpha=.9；4 色系统 primary+secondary（动态取色覆盖）+ highlight(#FFF0B8 固定) + glow；opacity 钳制 `max(.35, min(1, opacity))`；绘制顺序 bg→封面→粒子(ADD)→aura(ADD)
  - 新增 `GalaxySurfaceView.setCoverBitmapClear(bmp)` 喂清晰层封面；`setTint(argb)` 同时覆盖 primary+secondary（保留动态取色）
  - 竖屏歌词 overlay 重写为沉浸式玻璃：模糊封面背景（alpha 0.55）+ `bg_lyrics_scrim` 上下深中间浅渐变替代 70% 实色面板；顶部 header（迷你封面 40dp + 歌名/歌手 + 关闭按钮）保留上下文；动画从 horizontal slide 改为淡入+微缩放(0.92→1.0, 350ms, DecelerateInterpolator) / 淡出+微缩(1.0→0.95, 250ms)
  - `GalaxyMathTest` 新增 3 个 rand 纯函数校验（匹配原版公式 / 100 seed 落在 [0,1) / 与 GLSL hash 不同）
- V10: 四问题修复（首页播放 / 搜索栏显示 / 圆形黑胶封面 / 歌词可读性）：
  - **问题 1（首页推荐/最近播放无法播放）**：`HomeFragmentV3` 新增 `playSongById(songId, songName)`，用 songId 调 `repository.getSongDetailById()` 查完整 Song（含 url）后直接播放；推荐区与最近播放区 onItemClick 从 `openChartSongs`（误用 songId 当榜单 ID 查 API 必然空）改为 `playSongById`；排行榜区保持 `openChartSongs`（用真实榜单 ID）
  - **问题 2（搜索后 SearchBar 仍显示 hint）**：`SearchFragment.performSearch()` 在 `searchView.hide()` 前加 `searchBar.title = query`，MD3 SearchBar 继承 Toolbar 用 title 显示搜索词
  - **问题 3（取消方形封面卡片，改为银河中心圆形黑胶）**：`GalaxySurfaceView` 封面绘制从方形双层（模糊 *1.24 + 清晰原尺寸, alpha .16/.20, 呼吸+浮动）改为圆形黑胶（模糊层全屏铺底 alpha .25 + 清晰层 clipPath 圆形裁剪 alpha .92 + 黑胶旋转 isPlaying 时 +0.15°/帧 + spindle hole 黑金双色中心圆）；`activity_player.xml` 竖屏移除 cardContainer/ivCover/coverPlayOverlay 整块，新增 guidelineCoverBottom(0.60) 定位歌名链；`PlayerActivity` 封面相关字段改 nullable（横屏保留 coverContainer），双击入口从 coverContainer 迁移到 galaxyView（竖屏双击空白 / 横屏双击封面 唤起 3D 歌单架），V4 取色 listener 从 ivCover 迁移到 galaxy 清晰层 listener（竖屏无 ivCover 仍可取色）
  - **问题 4（竖屏歌词文字可读性差）**：`LyricAdapter` 4 个颜色方法从 `resolveThemeColor`（跟随主题 colorOnSurfaceVariant）改为白色系（当前行纯白 / 已唱未唱行白+alpha 0.6/0.4 / 当前行背景白 10% alpha），因歌词 overlay 背景是模糊封面（恒深色），主题色在浅色下对比度不足
- V11: 播放页性能优化 + 3D 歌单架修复（Canvas 2D 替换 OpenGL ES）：
  - **性能优化（`GalaxySurfaceView`）**：帧率 16→33ms（60→30fps，CPU 负载减半，粒子动画 30fps 足够流畅）；粒子数上限 760→380 / 下限 420→220（公式除数 4200→8400，视觉差异肉眼难辨）；缓存 `LinearGradient`/`RadialGradient` 到字段，`surfaceChanged`/`setTint` 时置 null 重建，避免每帧 alloc；黑胶旋转增量 0.15→0.30°/帧（保持 30fps 下 9°/s）
  - **3D 歌单架修复（`Shelf3DView` 重写）**：根因 — 原 OpenGL ES 实现 `glClearColor(0f,0f,0f,0f)` alpha=0 透明清屏 + `onDrawFrame` 在 `n==0` 时直接 return 不画任何东西，导致封面加载期间 dialog 透过显示底层 PlayerActivity，用户看到「无显示」；GL 纹理上传 `queueEvent`/`onSurfaceCreated` 竞态也是潜在根因。换用 Canvas 2D 伪 3D carousel 投影（透视 `focal/(focal+z+radius)` + 卡片侧倾 `canvas.scale(cos(cardAngle),1f)` 模拟 Y 轴旋转 + z 远→近排序保证前景遮挡 + facing≤0.05 背面跳过），接口与 GL 版完全一致（`setPlaylists`/`setOnCardClickListener`/`pickCardFront` 完美移植），`Shelf3DViewPickTest` 5 个用例无需改动全部通过；无封面时 onDraw 显示「加载中…」fallback 文字；按需重绘（仅触控时 invalidate），静态时 0 CPU 优于 GL 持续渲染
  - **`Shelf3DDialog` 深色背景**：`window.setBackgroundDrawable(ColorDrawable(0xFF050608))` — Shelf3DView 透明背景，dialog window 必须设深色否则卡片/文字看不清（原 GL 版透明清屏根因的对症补丁）
- V12: 3D 歌单架升级为真 3D 硬件加速（`Shelf3DView` Canvas 2D → `View.rotationY`）：
  - V11 的 Canvas 2D 用 `canvas.scale(cos(cardAngle),1f)` 近似侧倾，非真 3D 透视；用户反馈「它在电脑表现为 3D 界面」，要求更好技术栈
  - 换用 Android 原生 `View.rotationY` + `cameraDistance`（API 12+，minSdk 21 OK）：`rotationY=toDegrees(cardAngle)` 卡片绕 Y 轴真 3D 旋转 + `cameraDistance=density*800` 控制透视强度，卡片侧倾时自然出现近大远小的真 3D 透视；硬件加速走 RenderNode + GPU，比 Canvas 2D 软渲染高效；零新依赖
  - 实现从 `View`（Canvas onDraw）改为 `ViewGroup`：每张卡片是 `ImageView`（CENTER_CROP），`onMeasure`/`onLayout` 居中放置后用 `translationX`+`rotationY`+`scaleX/Y`+`alpha` 变换实现圆环 carousel；`getChildDrawingOrder` 按 z 远→近排序保证前景遮挡
  - 接口与 V6/V11 完全一致（完美移植）：`setPlaylists`/`setOnCardItemClickListener`/`pickCardFront`，`Shelf3DViewPickTest` 5 用例无需改动全部通过
- V13: 沉浸式播放页重写（仿 Mineradio `#bottom-bar` 悬浮玻璃底栏 + 3D 歌词入场）：
  - **取消方形专辑卡片**：横屏 `layout-land/activity_player.xml` 移除 `coverContainer`/`coverCard`/`ivCover`/`coverPlayOverlay`/`btnCoverPlay` 与 40/60 split 主区，改用底栏左下 52dp 小封面（`ivMiniCover`，仿 Mineradio `.control-cover`）；竖屏布局同步移除方形封面，仅保留银河中心圆形黑胶
  - **悬浮玻璃底栏**：新增 `bg_bottom_bar_glass.xml`（半透明黑底 `#1A000000` + 28dp 圆角 + 1dp 白边，ponytail 天花板：Android<31 无 `backdrop-filter` 实时毛玻璃，靠半透明黑底 + 后方 bgBlurImage/galaxy 兜底）；横屏 3 列 grid（小封面+信息 | transport FAB | modes），竖屏 2 行（进度+时间 / 5 按钮居中）
  - **青→紫渐变进度条**：新增 `bg_progress_glow.xml`（layer-list：灰白 track 4dp + `fc_accent`→`primary` clip 渐变），SeekBar 统一横竖屏（移除 Material `Slider`）；新增 `fc_accent=#00F5D4` / `fc_accent_glow=#3300F5D4` 强调色（青 glow + 紫主色混合，深浅色同值）
  - **透明系统栏沉浸式**：`onCreate` 设 `window.statusBarColor`/`navigationBarColor = TRANSPARENT`（ponytail 天花板：未做 edge-to-edge 真实内容延伸到状态栏下，靠 `fitsSystemWindows` 兜底）
  - **LyricStageView 3D 入场**：`setLyricLine` 检测新行 + VISIBLE 时触发 `animate3DEntrance()`（`rotationX 28°→0`/`rotationY -22°→0`/`scale 0.7→1`/`alpha 0→1`，900ms AccelerateDecelerateInterpolator，仿 Mineradio `lyr-in`）；API12+ 硬件加速，零新依赖；省略 blur（RenderEffect API31+，视觉天花板已注释）
  - **死代码清理**：移除 `Slider` import/字段/listener、`bgGradientMask` 字段/findViewById/visibility、`coverContainer`/`ivCover`/`coverPlayOverlay`/`btnCoverPlay` 字段与 `showCoverPlayOverlay`/`hideCoverPlayOverlay`/`updateCoverAnimation` 三个方法；`updateCoverView` 封面加载从 `ivCover` 迁移到 `ivMiniCover`（galaxy 双封面 + CoverPalette 取色保留不动）
  - **沉浸感精修（用户反馈「粗糙/不纯净/银河没宏大感」）**：移除冗余 `bgBlurImage`（GalaxySurfaceView 自带封面层，双层互遮）— 横竖屏布局均删；`bg_player_scrim` 从 60/20/60% 改为 40/0/40%（中部全透，银河粒子宏大可见，顶底保按钮可读性）；横屏 `lyricsPreviewContainer` 移除 `rvLyricsPreview`+`tvNoLyricsPreview`，仅留 `lyricStageView` 当前行（完整歌词经 `btnLyrics` 唤起 overlay）；`LyricStageView` 文本从 48f 改为按宽 6% 自适应（56-130f，仿 Mineradio `clamp(34px,5.6vw,76px)`）+ 长行等比缩放防溢出 + 光晕加大（14+44×beat）
  - **浩瀚感 + 渐变歌词 + 移除唱片轴（用户反馈「粗糙/不浩瀚/歌词无渐变/歌名可读性差/唱片轴丑」）**：
    - 银河远景 depth layers（仿 Mineradio 多层 Three.js Points）：新增 400 颗静态远景星点（固定位置慢闪烁，冷色调 `#EAF6FF` 与主粒子暖峰拉深度）+ 2 团星云径向渐变（primary/secondary 色调，极低 alpha，渲染在 cover 之前作远景大气）；shader 缓存复用，setTint/surfaceChanged 时失效重建
    - 移除黑胶 spindle hole（中心黑+金小圆，用户反馈「有点丑」），纯净圆形封面更沉浸
    - `CoverPalette.extract` 从单色返回改为独立双色（primary=vibrant/dominant, secondary=muted/darkVibrant/lightVibrant，无第二 swatch 时对 primary 做 hue-shift 0.08 生成对比副色），用于歌词/标题渐变
    - `LyricStageView` 已唱部分从单色 `tintColor` 改为 `LinearGradient(primary→secondary)` shader（根据专辑封面自主变色，仿 Mineradio stage-lyrics `background-clip:text` 渐变文字）；新增 `setGradient(primary, secondary)` 接口
    - `PlayerActivity` `applyTitleGradient()`：歌曲名同步应用 `LinearGradient` shader（与歌词同色）+ `brighten()` 提升暗色封面可读性（HSV value×0.55+0.45、饱和度×0.85）+ `setShadowLayer(6f,0,2,#CC000000)` 暗阴影兜底，`setTextColor(WHITE)` 作 shader 失效兜底
  - **悬浮透明播放队列 + 浩瀚黑背景 + 封面双色粒子 + 性能优化（用户反馈「原版悬浮/背景固定黑/封面影响粒子色/仍卡顿」）**：
    - 移除 V12 的 3D 歌单架（`Shelf3DView` + `Shelf3DDialog` + `Shelf3DViewPickTest` 全删），替换为仿 Mineradio `.mini-queue-popover` 的全透明悬浮播放队列 `FloatingQueueDialog`：window 透明无深色底 + 0.22 dim + 底端悬浮，`bg_bottom_bar_glass` 玻璃面板，RecyclerView 列表（38dp 封面+歌名+歌手），当前曲 `bg_queue_item_now` accent 高亮，双击银河唤起
    - 银河背景固定浩瀚宇宙黑（`#020306→#000000→#020306` 对角渐变），不再随封面 primary/secondary 染色
    - `setTint(primary, secondary)` 双色独立存储，粒子按 `lane` 选 primary/secondary（封面双色影响粒子色），暖峰高亮保留
    - 性能优化：远景星云+400 静态星点预渲染到离屏 `Bitmap`（`rebuildBgLayer`），每帧仅 1 次 `drawBitmap` blit + 全局慢脉冲呼吸替代 400 次 `drawCircle`+2 次 `drawRect`，大幅降低每帧 draw call


## [2.4.0] - 2026-06-27

### Added
- AI 推荐引擎三层架构：候选集对齐器 CandidateAligner（曲库存在性校验 + 三级降级 + 同歌手/同风格补全）、行为重排器 BehaviorReRanker（收藏歌手 +40%、常听流派 +25%、跳过 -60%、近 30 天去重）、相似度引擎 SimilarityEngine（MFCC 余弦 60% + 元数据 40%，无特征降级纯元数据）
- 推荐模式三场景拆分：每日推荐 / 相似歌曲 / 场景电台，各自独立排序策略
- 负反馈闭环：FeedbackEntity + FeedbackType（LIKE/SKIP/DISLIKE），「不感兴趣」按钮降权并过滤
- 音频特征库 AudioFeatureEntity（MFCC/BPM/能量/调性），WorkManager 后台按需提取
- RecommendationCacheManager：每日推荐 24h 缓存，避免重复调用 LLM
- MusicService 预加载：当前歌曲播放至最后 30 秒时预取下一首播放链接，切歌秒播
- 流派映射 GenreMapping：歌手/专辑 → 流派推断 + 场景事件 → 流派集合

### Changed
- 数据库升级 v7 → v8，新增 MIGRATION_7_8（feedback / audio_feature 两表）
- CandidateAligner 构造依赖从 MusicRepository 改为两个 suspend 函数参数，便于测试与解耦
- 测试依赖升级：mockito 5.11.0 + mockito-kotlin 5.4.0（支持 JDK 21 + final 类 inline mock）

### Fixed
- 修复 mockito 对 final 类 suspend 方法 stub 不生效导致的 CandidateAlignerTest 失败

## [2.3.4] - 2026-06-22

### Fixed
- 修复 AISettingsActivity、PlaylistActivity 与 CachedSongsActivity 因主题 ActionBar 与 Toolbar 共用导致的潜在闪退
- 统一为所有调用 setSupportActionBar 的 Activity 应用 Theme.MelodyFlow.NoActionBar

## [2.3.3] - 2026-06-22

### Fixed
- 修复「我的」页面点击「已缓存歌曲」时 CachedSongsActivity 因主题 ActionBar 与 Toolbar 冲突导致的闪退（issue #1）

## [2.3.2] - 2026-06-22

### Fixed
- 修复 release 构建中 RecyclerView setHasFixedSize 与 wrap_content 冲突的 lint 错误（彻底固化）

## [2.3.1] - 2026-06-22

### Fixed
- 修复从数据库 v5 升级到 v7 时缺少迁移路径导致的启动崩溃
- 补充 MIGRATION_5_6 与 MIGRATION_5_7，覆盖旧版本数据库直升到当前 v7 结构

## [2.3.0] - 2026-06-21

### Added
- 引入 ViewModel 层：PlayerViewModel、HomeViewModel、SearchViewModel、LibraryViewModel、FavoritesViewModel、SettingsViewModel
- MusicService 全面迁移到 StateFlow 状态管理（currentSongFlow / isPlayingFlow / playbackProgressFlow / playbackDurationFlow / playModeFlow / playlistFlow）
- 新增音频焦点管理，来电或其他音频播放时自动暂停
- 新增外部公共目录歌曲缓存 `/sdcard/MelodyFlow/cache/`，卸载应用后缓存不丢失
- 新增智能缓存容量管理：LRU 淘汰策略 + 收藏歌曲保护
- 新增缓存一致性校验：启动时自动清理幽灵条目和孤立文件
- 新增本地歌曲扫描服务 LocalScanService，支持增量扫描和自定义扫描目录
- Library 页新增"在线收藏"和"本地歌曲"双 Tab
- 新增 JSON 歌曲存档备份/导入系统（收藏、历史、日历事件、音乐日记、AI 配置）
- 新增自动备份功能：收藏变更后 5 分钟防抖自动导出
- 新增启动时恢复引导：数据库为空且检测到备份时提示恢复
- 新增 Material You MD3 动态颜色主题与深色模式完整适配
- 新增播放器封面圆形裁剪与 FAB 风格播放按钮
- 新增 MD3 Slider 进度条和 MD3 SearchBar 搜索框

### Changed
- 优化横屏播放器布局：歌曲信息移至顶部居中显示
- 优化歌曲列表布局：歌曲名称和歌手显示在卡片中间
- 优化歌词界面关闭按钮层级，避免被遮挡
- 优化播放队列高亮更新为局部刷新，不再重建 Adapter

### Fixed
- 修复 LyricsFocusAdapter 双绑定崩溃
- 修复缓存恢复 url=null 导致重新缓存失败
- 修复历史记录无限增长，新增按歌曲 ID 去重与自动清理
- 修复取消收藏同时删除缓存的问题
- 修复 SearchFragment 清除单条历史误清全部
- 修复 PlayerActivity 进度更新频率过高（50ms → 200ms）
- 修复 AnimatorSet 缩放动画两组同时播放的问题
- 修复 SleepTimer 生命周期绑定错误，移至 MusicService
- 修复横屏播放队列内容不同步与点击崩溃
- 修复背景图片/渐变被 Fragment 不透明层遮挡的问题
- 修复 PlayerActivity viewModel 未初始化导致的崩溃

### Security
- 数据库升级使用 Migration(v6 → v7)，移除 fallbackToDestructiveMigration，避免升级丢数据

## [0.1.0] - 2024-06-11

### Added
- 初始版本发布
- 基础音乐播放功能
- 音乐搜索功能
- 歌词显示功能
- 收藏管理功能
- 本地音乐扫描
- 横竖屏适配
- Material Design 3 UI
