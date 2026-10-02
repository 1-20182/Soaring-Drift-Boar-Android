# 更新日志

所有项目的显著变更都将记录在此文件中。

格式基于 [Keep a Changelog](https://keepachangelog.com/zh-CN/1.0.0/)，
并且本项目遵循 [语义化版本](https://semver.org/lang/zh-CN/)。

## [2.0.33] - 2026-09-29 · 播放页「去花哨」改纯白底 + 沉浸模式全量恢复

> versionName 2.0.33 ｜ versionCode 31048 ｜ 基线 2.0.32 (31047)
> 本版做两件事：把播放页的花哨背景换成清爽纯白，且把 2026-09-22「性能大改」中删掉的沉浸式频谱与封面背景整块找回。

### Changed

- **播放页背景改纯白**（`layout/activity_player.xml` / `layout-land/activity_player.xml`）：`rootLayout` 底图由 `@drawable/bg_player_portrait`（蓝紫玻璃 JPG）/ `bg_player_landscape` 改为 `@color/player_bg_white`；`values/themes.xml` 与 `values-land/themes.xml` 的 `Theme.MelodyFlow.Player.windowBackground` 同步改纯白（**同源**，防冷启动闪深色）。封面气息层 `ivAlbumBg` / `ivAlbumBgPrev` 保留但统一压到极淡 `alpha=0.12`（原竖屏 0.16 / 横屏 0.45），只留一丝配色氛围。
- **标题去渐变**（`PlayerActivity.applyTitleGradient`）：不再上 `LinearGradient` shader 与文字阴影，统一纯色墨字（保留方法签名与 `brighten` 依赖，不影响取色链路）。
- **白底连锁配色反转**（关键，否则白底上控件与文字全部隐形）：
  - `colors.xml`：`player_ink` `#F2F1F8`→`#2A2733`、`player_ink_sub` `#B4AFC4`→`#6B6678`（`player_ink_lyric` / `player_accent` 白底可用，保持）。
  - 玻璃资产由「半透明白 + 白边」翻为「浅灰 + 灰边」：`bg_glass_circle` / `bg_glass_pill` / `bg_glass_field` / `bg_glass_panel`；`glass_ctrl_start/center/end`（`bg_control_bar_glass`）同步翻转为浅灰调。
  - `MeteorProgressBar.trackPaint`：未播轨道 `0x33FFFFFF`→`0x33201C2E`（白底上原轨道隐形）。

### Added

- **纯白底专用的「极淡封面气息」生成**（`util/BlurUtil.blurCoverToWhite`）：新增向白混合模式（`out = src*(1-tint) + 255*tint`，`tint=0.86`），保留封面配色倾向但把亮度拉到接近白。修复实测「白底变灰脏水」：原 `blurCover(brightness=0.22)` 是**乘性压暗**（为深底设计），叠在纯白底上使整页从 `#FFFFFF` 掉到 `#E1E1E1`。全屏歌词页背景的 `blurCover` 调用**保持不动**（那里确实需要压暗）。
- **沉浸式贴底实时频谱恢复**（`ui/view/ImmersiveVizView.kt`，246 行）：从 `0a0daf1^`（tag `v2.0.19`）取回。数据链 ExoPlayer PCM → `PcmSource` → `PcmWaveEngine`（TarsosDSP FFT，40 频段）→ Choreographer 实时绘制；56 根柱、白→粉渐变 + 底部渐隐倒影 + 白色峰值帽、顶部频率折线 + 数据点 + 心跳波形，空闲自动停帧省电。
- **沉浸式封面切片背景恢复**（`ui/view/ImmersiveBackdropView.kt`，184 行）：同源取回。左侧专辑封面斜线裁切 + Ken Burns 26s 推拉、左缘可读性暗纱、斜线分割辉光呼吸（4.5s）+ 红青平行缘线、两颗漂浮光斑（18s 游移）。
- **接线**（`PlayerActivity.kt` / `layout-land/activity_player.xml`）：`immersiveOverlay` 内加回 `immBackdrop` / `immViz`（背景层在最下、频谱在其上）；字段声明与 `findViewById` 绑定；`bindAudioFeeds()` 增沉浸分支（同一份 PCM 复用总线喂频谱，不额外订阅）；`enterImmersive` 增 `resetViz()` + `staggerIn(immViz, 380L)`（对齐定稿 0.18/0.28/0.38/0.48 错峰）；`exitImmersive` 增 `resetViz()`；封面加载回调 `galaxyCoverTarget` 与无歌清空分支同步 `immBackdrop.setCoverBitmap`。

### 验证

- 构建 `BUILD SUCCESSFUL`；依赖链核查：`PcmWaveEngine`（含 `feed/advance/render/isIdle/reset/setSampleRate`）、`PcmSource.sampleRate`、`bg_immersive_right` 均在位。
- **真机验证通过**（设备 `120332d0`，v2.0.33 / 31048）：
  - 竖屏播放页背景逐像素实测 **#FCFCFC~#FFFFFF**（四角纯白 `#FFFFFF`），深色文字/浅灰玻璃控件正确显示；旧灰底 `#E1E1E1` 已消除。
  - 横屏播放页同样纯白；「沉浸播放」胶囊与「更多」键不再重合。
  - **沉浸模式**：打开后截图确认左侧封面切片（Ken Burns）+ 斜线分割辉光 + 贴底实时 FFT 频谱 + 深酒红右栏（`bg_immersive_right` 实测 `#310D24`）+ 歌名/歌手 + 迷你控制条全部在位。
  - **频谱实时性**：两帧相隔 1.2s 逐像素比对，频谱区 **139/888 像素变化 → LIVE**（非冻结）。
  - 退出沉浸并转回竖屏正常，无崩溃（进程存活）。

## [2.0.32] - 2026-09-28 · 播放顺序 / 定时关闭「真正生效」收口

> versionName 2.0.32 ｜ versionCode 31047 ｜ 基线 2.0.31 (31046)
> 本版把两处「看着有、其实不生效」的功能补成真功能：播放模式（顺序 / 随机 / 单曲 / 列表循环）与定时关闭的「播完当前列表再关闭」。

### Fixed

- **顺序播放不再等于列表循环**（`MusicService.playNext`）：此前 `PlayMode.SEQUENCE` 与 `PlayMode.LOOP` 共用 `(index+1) % size` 同一个分支 → 「播到列表末尾是停还是回卷」这条唯一差异根本不存在，「顺序播放」名不副实。现在自动播完到末曲时走新增的 `stopAtPlaylistEnd()`：停在末曲（`seekTo(0)`，按播放键从末曲重播）、**不回卷**；**手动点「下一首」在末曲仍回卷**（`playNext(fromCompletion = false)`），与通用播放器手感一致。补 `stopAtPlaylistEnd` 而非复用 `pause()`，因为本曲已播完时 player 非 playing 态，`pause()` 会整体空转（通知与播放态都不更新，UI 看起来「卡在播放中」）。
- **播放模式不持久化**（`MusicService.onCreate` / `setPlayMode`）：`playMode` 此前只活在内存里，冷启动必然回落 `SEQUENCE` —— 用户切的单曲 / 列表循环退出 App 就没了（「设置不生效」的来源之一）。现写入 / 读取 `play_mode` pref，并在 `onCreate` 打 `restored playMode=X` 便于观测。
- **顺序播放与列表循环图标相同**（`PlayerActivity.updatePlayModeIcon`）：两者都用 `ic_repeat`，用户无从分辨当前处于哪个模式。新增 `ic_play_sequence`（列表 + 右向箭头）供顺序播放使用，`dialog_player_more.xml` 的播放模式卡片图标同步。
- **定时关闭「播完当前列表再关闭」是假开关**：`sleep_timer_finish_playlist` 只写不读（`SleepTimerActivity` 负责持久化，`MusicService` 侧无任何消费者），勾选后到点依旧硬切。现真实接线 —— `performSleepPause()` 首查新增的 `deferStopToPlaylistEnd()`：固定时长到点时若开关为 ON 且不在末曲，**撤销可能已启动的渐弱、把模式转成 `AFTER_SONGS`**（剩余曲数 = 列表剩余量），等这一轮列表播完再停，末曲最后阶段照常渐弱。仅对 `FIXED_TIME` 生效，不改写用户显式选择的「本曲结束」。
- **`maybeStartSleepFade` 合分支导致的潜伏 bug**：`END_OF_SONG` 与 `AFTER_SONGS` 共用 `remaining in 1..fadeMs` 分支 → `AFTER_SONGS` 模式下**每一首**播到末尾都会启动渐弱，而渐弱回调会 `pause()` + `cancelSleepTimer()`，整张列表只响第一首。因 UI 此前从未设置过 `AFTER_SONGS`（本次接线才第一次可达），该 bug 一直不可见。现 `AFTER_SONGS` 追加 `remainingSongsCount <= 1` 前置条件，仅末曲渐弱。

### Changed

- `SleepTimerActivity`：`AFTER_SONGS` 倒计时文案由「本曲」改为「列表」（不再误报）；点「开始定时」时一并落盘两个开关（渐弱 / 播完列表）；类注释纠正「播完当前列表开关仅持久化、行为留 Phase 4」的过时说明。
- `MusicService.maybePreloadNext`：顺序播放处于末曲时不再预取首曲（末曲之后会自动停，预取纯属浪费流量）。

### 验证

- **真机已验证**（设备 `120332d0`，v2.0.31 基线）：顺序模式点「下一首」→ 确定性切到列表下一首；切「随机」后连点 3 次 → 歌曲 id 非连续（随机生效）。证明模式切换真实抵达服务并改变行为。
- **真机已验证**：`SleepTimerActivity` 由播放页「更多 → 定时关闭」真实入口打开；页面显示注入的 `01:00` 自定义时长；点「开始定时」后服务日志 `setSleepTimer: minutes=1` + `alarm scheduled via AlarmManager for 1 minutes`。
- **代码级定论**：末曲停止、模式持久化、假开关接线、渐弱分支修复。
- **未跑完整的一环**：AlarmManager 触发 → 渐弱 → 暂停。测试期间设备被外部进程反复 `am_kill` / `pm disable`（`pm list packages -d` 中一度出现本应用）并进入安全锁屏，长窗口真机验证无法完成，留待用户实机过检。

## [2.0.31] - 2026-09-28 · 音源「实事求是」收口：移除落雪插件 + 关闭酷我 + 取链清理

> versionName 2.0.31 ｜ versionCode 31046 ｜ 基线 2.0.30 (31045)
> 本版不新增功能，只做「把不能用的拿掉、把死链路清掉」：移除跑不通的落雪插件整块、关闭经常回退报错的酷我音源、清掉已整站 521 的网易镜像死环节。

### Removed

- **落雪（LX）插件整块移除**：删除 `LxPluginManager` / `LxJsRuntimePlugin` / `LxPluginManagerDialog`、音源管理页「落雪插件」入口，以及 `MusicService` 里的插件分发分支。**判据（真机确证）**：注入一个标准 LX v2 插件后启动，日志为 `DIAG 插件=T1v2 rows=0 err=null` —— 取不到任何结果且不报错（静默失效）。根因有两条：① 本栈取处理器用 `__lxHandlers['search']` / `['getMusicUrl']`，而真实 LX v2 插件只注册单一 `__lxHandlers['request']`、靠 `action` 字段区分，键名对不上；② 更深一层，LX 插件本质是**多平台适配器**（一个插件声明 netease / qq / kw 等多个平台），而本 App 是**单源模型**，模型层不匹配 —— 不是补几段 glue 能解决的。加之内置 8 个 pdone 源的后端多已失效（`huibq` / `ikun` 依赖的共享网关 `lxmusicapi.onrender.com` 已 `503 Service Suspended`），保留即半残死功能，且搜索入口本就从未接入主链路。
- **关闭酷我音源**：`kuwo` 移出 `UNSEALED_USABLE`，不再出现在音源选择器、不参与聚合搜索（`ACROSS_SOURCES` / chips 同步移除）、不作为跨源回退目标、不参与连通性探测。原因：用户侧反馈酷我「经常回退报错、播不出来」。仅保留 `KuWoApi` 直连实现与取链分支，服务**历史歌**兜底。

### Changed

- **网易取链清理死环节**：移除已实测**整站 521** 的 163api 镜像层（`musicapi.qijieya.cn/song/url`）—— 它夹在官方直连与 Meting 之间，每轮取播都要白等约 385ms 才落下一步。现链路为「官方直连 → 齐杰 Meting」。
- **酷我直连失败不再白等**：取链失败不再 fall through 到 `meting/?server=kuwo`（公网 Meting 无此 server，必然空转），直接返回 `null` 触发跨源回退，切歌更快。

### 实测结论（音源可用性，2026-09-28）

- **齐杰 Meting 是网易 VIP 曲的唯一可播通道**：以《大象的葬礼》（徐佳莹）验证 —— 网易官方直连返回 `code=-110`（`url=null`，VIP 拿不到），163api 镜像 `521`，**只有齐杰 `api.qijieya.cn/meting/?server=netease` 返回 `206 audio/mpeg`**（重定向至 `m801.music.126.net`）。
- **齐杰对 QQ 部分可用**：同为《大象的葬礼》，徐佳莹原版两条链均拿不到（版权曲），但 71canto 版 / DJ 阿若版经齐杰返回 `206 audio/mpeg`（`aqqmusic.tc.qq.com`）。
- **实测可出声的第三方源**：`bilibili`（maotoumao 官方，MusicFree 格式）—— 但该格式与本栈运行时**不兼容**（`LxJsRuntimePlugin` 已移除即为佐证），未接入；本栈的 B 站直连（`BiliApi`）已可用。

## [2.0.30] - 2026-09-28 · 浅色默认背景 + 性能无感优化 + 备份加固 + 设计规范化

> versionName 2.0.30 ｜ versionCode 31045 ｜ 基线 2.0.29 (31044)
> 本版聚焦：默认背景由蓝夜壁纸换成「极浅冷白渐变」（不花哨、开机零解码）、一批**用户无感**的性能瘦身、播放页手势与控制条的冲突修复、备份链四道闸门加固与真实状态展示、音源列表「实事求是」隐藏空实现占位源、二级歌单玻璃框与全站设计规范化。

### Changed

- **默认背景改为极浅冷白渐变**：默认背景不再是一张 jpg 照片（蓝夜钢琴 `bg_default_night`），改为**纯代码绘制**的极浅冷白渐变（纯白 → 极淡冷蓝，跨度刻意收窄）。冷启动窗口（`bg_window_boot`）、**系统启动画面**（`windowSplashScreenBackground`）、开屏页（`SplashActivity`）、首次引导页（`activity_onboarding`）四处同步换成同源浅色（`bg_default_light` / `mf_window_bg`），**开机全程无跳变帧**，且不再有图片解码。光斑与锐利细节层透明度压到约 1/3 —— 保留刚好够玻璃折射的层次，整体观感是「干净的白」。
- **播放页手势让位控制条**：底栏 7 个控制键在窄屏下总宽超过屏宽、必须能横滑，但横滑此前会被「左滑进歌词页」抢走方向，导致末尾的播放模式键**永远够不着**。现凡落点在控制条的横滑手势不再喂给翻页手势识别器，控制条可正常横向滚动。
- **二级歌单玻璃框与全站统一**：二级歌单（歌曲列表）是唯一不走 `PageScaffold`、自带满屏背板的页面，此前它用了全站唯一一处「廉价玻璃」（无折射/无高光/无 lens，材质偏哑），且背板与列表各自独立、滚动时歌行会**逃逸出背板边界**画在背景上（出现底色断层）。现背板与列表共用同一裁剪视口、改用标准玻璃、背板铺满屏幕底，材质与其余页面完全一致。
- **弹窗族与抽屉横屏可滚动**：全局信息弹窗、歌单导出弹窗、侧边栏补上高度上限 + 垂直滚动 —— 此前横屏可用高低时常溢出，「完成 / 导出」按钮**永远点不到**；侧边栏同时把版本号固定在底部。

### Added

- **手动备份毫秒留档**：网盘页「立即备份」每次产出带**毫秒**时间戳的独立备份文件（`melodyflow_backup_yyyyMMdd_HHmmss_SSS.json`），同一秒内连点两次也各留一份、绝不互相覆盖；手动备份**不受自动备份开关约束**（用户点了就执行）。
- **备份状态如实展示**：网盘页新增「上次自动备份 / 上次手动备份」的真实状态行（时间 + 成败 + 原因）—— 此前备份结果只写不读，用户无从得知到底跑没跑。

### Fixed

- **冷启动深色闪帧**：默认背景变浅后，原深色兜底（`mf_window_bg` #0B1430 / Compose 首帧兜底色）会造出「深蓝一闪再变浅」。已将**窗口兜底色、Compose 首帧兜底色、系统启动画面背景**一并改为与默认背景同源的浅色（#EEF4FB）—— 原「开机深底色」红线由「**禁改浅**」反转为「**禁改深**」（其「防白闪」前提随背景变浅而消失，深色反而成了闪帧元凶）。
- **自动备份从未触发（四道闸门全缺）**：① 无「所有文件访问」权限判定 → 写盘抛异常被静默吞掉；② 失败路径零日志；③ 指纹去重不看目标文件是否存在 → 文件被删后永久跳过；④ `mkdirs()` 返回值未判。四道闸门全部补齐，并把每轮结果落盘供网盘页展示。
- **启动初始化链单点失败拖垮后续**：`initHeavyWork` 内多步串行裸调用，任一步抛异常都会让后续步骤（含桌面图标重断言）集体消失。现每一步加独立护栏（`safeInitStep`），一步失败只记日志、不阻断其余；自动备份**独立于**该链启动，不再挂在别人的异常半径里。
- **播放页转场同步**：入场动画改由窗口放行后同一帧统一启动（此前在不可见窗口里空转，窗口显示时只剩尾巴 → 竖屏页「实底砸出」）；退出侧补齐整体退场编排（频谱环 / 视频背景 / 歌词面板 / 控制条 / 图标同一条时间轴），并加导航门闩，**动画播完才 finish**，连按返回不再叠加双动画。

### Performance

- **删除零消费的全屏位图**：背景渲染原生成三张全屏位图，其中第三张「40px 模糊」(`blurLarge`) 全项目只有定义与赋值、**零消费点** —— 每次冷启动都白算一张全屏模糊（约 10MB 内存 + 一次完整模糊）。已删除，纯净收益。
- **默认背景零解码**：退役 940×1672 的默认壁纸 jpg（约 6MB 常驻位图 + 首帧同步解码），改纯代码渐变后这笔开机固定成本归零。
- **背景调性统一**：老层页面此前对普通自定义背景误走「鲜艳管线」（不降饱和、无白蒙层），与主页的「调性管线」观感分裂；现按主页口径统一（只有图片预设才走鲜艳管线），可读性保障一致。

### Removed

- 删除死资源：默认壁纸 `bg_default_night.jpg`（约 344KB）、窗口兜底纯色 `bg_app_gradient.xml`（已无任何活引用）。
- 删除 `GlassTokens.FloatBlurPx` 及其唯一消费者 `blurLarge`（见上）。
- 音源列表**隐藏空实现占位源**：`AUDIUS` / `RADIO` 两个无任何解析实现的占位源（原以「未接入·暂不支持」显示）不再出现在音源列表 —— 软件做了哪些音源就显示哪些，实事求是。

## [2.0.29] - 2026-09-27 · 像素级自适应字色 + 省流量模式 + 字体/歌词/彩蛋修复

> versionName 2.0.29 ｜ versionCode 31044 ｜ 基线 2.0.28 (31043)
> 本版聚焦：花壁纸上的文字「像素级采样自动对比色」、侧边栏改为跟随背景的实时模糊玻璃、全局 / 歌词字体分离并修复不生效、省流量模式、流星播放进度条、彩蛋与鸣潮视频背景触发修复。

### Added

- **像素级自适应字色**：新增 `BackdropLuma`（16×32 背景栅格，亮度 + 饱和度**双维度**，按位图 identity 缓存）与 `AdaptiveInk`；直接压在壁纸上的文字（区块标题、「更多 / 全部 / 清空」、磁贴文案、搜索结果层）按**自身屏幕位置**采样背景，自动在深墨 / 白系之间取对比更强的一侧 —— 解决「黑字压紫底看不清」。
- **省流量模式**：设置新增开关（默认关）。开启后不做整曲预缓存、搜索只查点选渠道、测速类功能提示不可用；关闭时整曲预缓存**仅 Wi-Fi 下**执行。另新增「聚合搜索一次性请求源数」配置（1 / 2 / 3 / 6，默认 3，原为固定 6 源全打）。
- **流星播放进度条**：播放页视觉进度条（此前仅剩隐形拖拽热区）重做为流星 / 彗星观感 —— 渐变已播段 + 高亮流星头 + 拖尾 + 火花；播放中辉光呼吸，暂停静止不重绘，`onDraw` 零分配。
- **全局 / 歌词字体分离**：设置内「全局字体」控制全站字体族与字号；「歌词字体」独立控制歌词的字体 / 字号 / 颜色 / 字重，各附预览示例，不再互相串味。
- **搜索渠道直连**：搜索结果页新增音源选择（聚合全部 / 指定单源），聚合结果带彩色来源简称。

### Changed

- **侧边栏改为跟随背景的实时模糊玻璃**：原写死的纯白背板 → `GlassPanel`（kyant `drawBackdrop` GPU 每帧采样主页背景），横竖屏一致；用户自定义背景同样实时生效。
- **歌词区上下内缩**：竖屏底边距 52dp / 横屏 56dp，不再与流星进度条重叠。

### Fixed

- **全局字体设置不生效**（两个根因）：① 注入挂在 `MaterialTheme` **外层**，被其内部 `ProvideTextStyle(typography.bodyLarge)` 整个覆盖；② 注入值走普通 getter、不订阅 Compose state，切换字体不触发重组。改为在 `MaterialTheme` **内侧**注入并以 `remember(familyKey)` 订阅。
- **歌词字体回退为系统字体**：已播放 / 正在播放那行会退回默认字体。根因是播放页有 **5 个歌词渲染面**（横屏预览列表 / 专注列表 / `LyricViewX` / 沉浸 4 行 / `FontManager` 全树遍历注入）漏接或互相污染。以 `mf_lyric_managed` tag 让全局注入器让路 + 逐面接 `LyricStyleManager` + `safeStyled()` 守卫（防 `Typeface.create` 在字体族缺 Bold 权重时静默塌回系统字体）。
- **彩蛋无法触发**：入口头像在「检测到但未激活」时不可点（死区）；且 `KEY_ASKED` 闸门一经写入永不清除，拒绝过一次即永久失效（覆盖安装保留数据）。改为入口恒可点 + 点击现场重扫播放历史 + 闸门加 3 天冷却（历史脏数据升级即自愈）+ 退出彩蛋时复位。
- **鸣潮视频背景无法触发**：`EasterEggManager.match` 使用的艺人白名单比 `EggModeManager` 的关键词更窄，同一首歌「彩蛋认得出、视频认不出」。统一复用 `EggModeManager.detectSong() == WUWA`。
- **清理仓库残留**：删除 `CoverRingView.bak.kt`、`app/src/main/AndroidManifest.xml.bak` 两个备份残留文件。

### Performance

- 自适应字色的位置上报量化到 8px 网格：横滑 / 滚动时避免每帧重启采样（背景栅格单元约 60–75px，量化不损判定精度）。
- 自适应字色的栅格计算落在后台线程，且按背景位图 identity 缓存，每个背景只算一次。

## [2.0.28] - 2026-09-26 · Glass Music 2.0 体验重建 + 动效系统 B 轮 + 频谱/背景/彩蛋修复

> versionName 2.0.28 ｜ versionCode 31043 ｜ 基线 2.0.20 (31034)
> 本版聚焦：全站玻璃 2.0（kyant/backdrop 跟 Operit）、动效系统重建（真·共享元素 morph + 设备无动画兜底）、环形频谱观感重做、播放器竖/横屏玻璃背景、彩蛋双图标修复、自动备份改为「有新增才备份」。

### Added
- **播放器竖屏 / 横屏默认背景**：竖屏与横屏播放页底色由纯黑改为蓝紫玻璃图（替换原深色模式难看的纯黑底），主题 `windowBackground` 同步覆盖消除进页黑闪。
- **环形频谱观感重做**：离散柱改为连续 Catmull-Rom 闭合波形环；整圈均衡起伏（高 / 低音弱区也明显律动）；停止播放 / 检测不到音乐时约 0.8s 平滑收回封面边缘，不显示数值。
- **网盘页快速删除旧备份**：网盘备份列表每行新增行尾垃圾桶（Glyph.DELETE 线标），点击 → 确认弹窗 → 删除文件 → 刷新列表。
- **二级页横屏限宽居中**：新增 `LandscapeContentMaxW` 设计令牌，大屏上二级页内容统一限宽 720dp 居中，不再被拉散。
- **「继续播放」区块补全**：接真实封面 + 自建歌单 + 多选导入补全 + 便民四项。

### Changed
- **全站玻璃 2.0（Glass Music 2.0 体验重建）**：引入 Operit 同款 `kyant/backdrop` 玻璃栈替换自研玻璃，毛玻璃 / 液态玻璃 1:1 对齐 golden reference；品牌色全项目统一到紫 `#7A63C4`；老 View/XML 层全部设计令牌化，清零页面硬编码颜色与第三套令牌；播放页深底玻璃化。
- **动效系统重建（B 轮，L1 交互 + L2 导航）**：动效令牌对齐动画方案红线；窗口转场与插值器重做为 Fade/Scale 基线；统一共享元素名并打通「详情 → 播放页」真·morph（同一封面连续变化、进出双向 morph）；底部导航选中态 subtle scale+alpha；列表行接入封面 morph 起点（SharedCoverBridge 全路径接线）。
- **歌词 / 标题取色紫色规避**：封面取色命中紫色色相带（250°–320°）自动替换为同亮度琥珀暖金，解决「紫字叠紫底无可读性」；歌词、标题渐变、黑胶 tint 一并生效。
- **音源容灾**：网易云官方免签名端点优先，齐杰源（meting-api-enhanced）为回退，连通性探测加硬超时。
- **自动备份**：改为每次启动核对——有新增才重写备份、无新增直接跳过（MD5 内容指纹闸门，替代原 5 分钟节流），不再每次启动都重写。
- **彩蛋图标切换**：三入口（默认 / 卡拉彼丘 / 鸣潮）改为三个 `activity-alias` 三选一、SplashActivity 本体永不切状态。

### Fixed
- **彩蛋模式桌面双图标**：根因是 MIUI 桌面对「运行时禁用原始 LAUNCHER Activity + 启用 alias」缓存旧条目；结构性改为本体卸下 MAIN/LAUNCHER + 默认 alias 接管（任意时刻至多一个 LAUNCHER），并在 Application 启动时重断言三选一（覆盖安装残留态兜底）。
- **冷启动纯色闪屏**：修复预热 key 失配导致模糊每帧重算、自定义背景主线程解码、窗口背景纯色兜底，消除白 / 黑闪。
- **歌单滑动掉帧根治**：拆掉「包住全部歌曲行」的万级 dp 玻璃巨卡（千首 ≈ 6 万 dp 整屏重绘），改为背板固定一屏高 + 单层 LazyColumn；巨型卡零离屏 + 列表行零逐帧重组。
- **返回键失效**：`enableOnBackInvokedCallback=true` 使 `onBackPressed()` 变死代码，返回逻辑统一改走 `onBackPressedDispatcher.addCallback`。
- **设备「移除动画」致全站无动效**：本进程动画缩放无条件强制 = 1（仅救进程内 View 系动画；系统转场 / Compose 动画由设备决定）。
- **回程补间结束后封面弹回**：回程补间结束不再恢复封面 alpha，消除「飞回迷你条后又弹回全屏原位」。
- **底部 Tab 点击区被系统导航栏覆盖（#31）**。
- **资料库计数闪 0**：收藏 / 历史计数改为进程级缓存，消除「先闪 0 首再跳数」。
- **歌单数据源区分**：歌单加 `source` 字段区分自建与平台导入（Room 17→18）。

### Performance
- 环形可视化器 `onDraw` 归零分配 + 静止不重绘。

### Build / 工程
- 升级 Kotlin 2.3.10 / AGP 8.13.2 / Room 2.8.4。
- `gradle.properties` 下调 Gradle daemon 与 Kotlin daemon 堆上限（6GB→4GB / 3.5GB→2.5GB），给常驻游戏留内存，不影响构建速度。
- `.gitignore` 增补 release 构建临时目录 `.relbuild-*/`。

## [1.7.1] - 2026-09-01 · 开发者生日特别更新

> versionName 1.7.1 ｜ versionCode 30923 ｜ 基线 1.7.0 (30922)
> 本版聚焦：彻底解决「只能听 30 秒试听」、转场动画手感重做、重名/云同步校验、安全收敛。
> 注：本版**不含**下个版本的「氛围空间视频背景 / 自动 BPM 分析 / 首页此刻心情小卡」等新功能（那些属 v1.8.0-next，未合入本包）。

### Fixed
- **30 秒试听 / 无法获取链接彻底修复（P0）**：三层拦截 —— ① `getSongUrl` 网易云分支解析 `freeTrialInfo` 拒收试听 URL，改走 Meting（qijieya 可解析 VIP 完整曲）；② `raceMetingUrl` 探针顺带读 Content-Range/Length，`<900KB` 判试听拒收；③ `MusicService.onPrepared` 时长兜底（实际音频 `<90s` 且已知应 `≥150s` → 跨源找完整版一次，`trialFallbackTriedFor` 防循环，再失败跳歌）。实测 QQ VIP《晴天》完整播放 04:39、网易云 asmr 曲完整播放 03:38，均超 30s 无截断。
- **播放状态机审计 10 项修复**：onError 非瞬时跨源补 `playbackVersion/currentSong` 守卫；缓存 `<90s` 判残加 `duration` 上下文（防「删缓存→重下→再删」死循环）；脱机模式补 `notifySongChanged`；`markSongFailed` 幂等计数；跨源匹配不到同名曲不再静默取搜索第一条（防播错歌）；`pendingSeekOnPrepare`/`retryCountForCurrentSong` 切歌复位；`resetSkipGuard` 清 `trialFallbackTriedFor`；探针 Call 取消进 finally。
- **横屏播放 NPE（CQ-2）**：`btnComments` 对齐 `btnLyrics` 模式（`ImageButton? = null` + `?.setOnClickListener`），连续横竖屏旋转 ≥5 次无崩溃、视频背景全画面、进度不归零。

### Changed
- **转场动画手感重做**：Circular Reveal 全局进出过渡（资料库→播放器签名级效果）、Onboarding 重写、HomeDiscView 黑胶转盘运动（`TurntableMotion`）。
- **镜像解析改为按优先级串行（`raceMetingUrl`）**：原「多镜像并发竞速」会让「快而坏」的镜像抢先胜出 —— 实测 `api.injahow.cn` / `meting.jinghuashang.cn` 对 VIP 网易云歌曲返回 ~481KB 试听片段，导致播 30 秒试听 / 跳歌。现改为按 `baseUrlPriority` 逐一探测、**只采纳完整音频**（探针读到 `<900KB` 判为试听片段，拒收并落到下一个镜像），命中即写回 `activeMetingBaseUrl`。弱网下首源（qijieya）通常直接命中，起播等待不增反稳。

### Removed
- **⚠️ 功能调整：一起听歌与云端备份暂停**：由于近期无人使用「一起听歌」和「云端备份」功能，其后端（Supabase）项目已被删除下线，两项功能的支持暂时暂停。若未来有人再次需要相关功能，将视情况恢复。暂停期间所存储的数据将依照《个人信息保护法》等相关法规安全删除。（对应 QA 用例 TP-01 / TP-02）

### Security
- keystore 密码移出 git 跟踪，改 `local.properties` 读取（遗留：git 历史仍含密码，公开推送前必须轮换 keystore 密码）。
- `CloudRestoreSenderActivity` `exported=false` + 注释脱敏（代价：MIUI 上 shell 无法启动该组件，云恢复走应用内对话框）。
- 日志不再打印 QQ uin / cookie 键名，降级为 `hasCookie`/`hasUin` 布尔。
- `FollowArtistActivity` 无 filter 却 `exported` → 改为 `exported=false`。

## [1.7.0] - 2026-08-28

> versionName 1.7.0 ｜ versionCode 30922
> 本版聚焦：落雪插件 v2 沙箱重写、启动性能、代码质量审计、死曲跳歌。

### Added
- **落雪插件（LX-Music）v2 事件式沙箱重写**：补全 `globalThis.lx`（`EVENT_NAMES`/`EventNames` 别名、`lx.on`/`lx.send`/`lx.request` Promise 化走原生 OkHttp）、`env`/`utils`/`currentScriptInfo`；`getMusicUrl`/`search` 增加 v2 处理器回退（`__lxHandlers`）；`{list}/{data}` 取行走集 + 求值后触发 `inited`；全局 `Buffer` 加 `__isBuf`/`isBuffer`，`__pluginId` 注入。修复六音/虎某等 v2 插件因沙箱未注入 `lx` 而崩溃（`cannot convert to object`）。

### Changed
- **性能优化（P0 Round 1）**：`MelodyFlowApp.onCreate` 启动重活下沉 `Dispatchers.IO`（冷启动 2849ms → 2652ms，-6.9%）；`SpectrumWidgetProvider.widgetScope` 由文件级永久 Scope 改为绑组件生命周期（`onEnabled` 重建、`onDisabled` 取消），消除后台协程泄漏。

### Fixed
- **代码质量审计（CQ-1~28）**：统一存储闸门 `CacheManager.ensureWritable()`（写前 `mkdirs()` 判成功 + API<30 真校验）；`MusicService.onDestroy` 释放 `MediaSessionCompat`；竞速早退首胜后 `calls.forEach{it.cancel()}`；OkHttp `execute()` 全改 `.use{}` 闭合（含 302 分支）；`albumArtCache` 无界→有界 LRU（上限 8）；`VolumeFader.isFading` 加 `@Volatile`；`DownloadManagerActivity`/`StorageManagerActivity` 自建 Scope `onDestroy` 取消；Room 迁移空 catch 补 `Log.e`；识曲多源 `async` 并发+截断；`PlayerViewModel.checkFavorite` 无限 `collect`→`first()`；`MiniPlayerHelper` 8 处 `miniPlayer!!`→`?:return`；`pluginsDir()` 裸 `context!!`→可读 `IllegalStateException`；删除 `verifyMetingUrlFormat()` 死方法、`PlaylistAdapter_restored.kt` 遗留文件；缓存日志 URL 脱敏（`substringBefore('?')`）。
- **死曲自动跳下一首 + 防死循环闸门**：`markSongFailed` 失败直接 `playNext()`；整张歌单全失败 `resetPlayback()` 提示，绝不死循环。

## [3.9.0] - 2026-08-01

### Fixed
- 修复所有歌曲播放约59秒后自动切歌——根因是旧试听逻辑残缺缓存（960KB/59秒）未被清理，播放命中残缺缓存触发 onCompletion 切歌。播放前用 MediaMetadataRetriever 校验缓存时长，<90秒视为残缺试听片段自动删除并走 Meting API 获取全曲
- 修复 CacheManager "already cached" 误判——数据库有记录但文件已删除时阻止重新缓存，现校验文件存在性，文件缺失时清除记录重新下载
- 修复一起听歌异地/局域网连接问题——Supabase Realtime v2 topic 格式修正、NanoWSD 无限超时、AIDL 跨进程操作移至 IO 线程、切歌改用 songIndex
- 修复酷狗源歌曲仅播放60秒试听——KuGouApi IsFreePart 硬编码 "1" 改为 "0"
- 修复网易云音乐歌单无法获取——163api CDN 证书链不完整，添加 trust-all SSL 配置
- 修复反向收藏重复创建同名歌单——保留歌单ID缓存实现歌曲合并

### Removed
- 删除试听相关死代码：trialFallbackAttemptedForCurrentSong、launchTrialFallback、onCompletion 试听检测块
- 删除只写不读字段 failedTimestamps
- 删除未使用方法：syncNeteaseFavorites、shouldRetrySong、QqMusicApi.getSongUrl
- 删除 7 个死 drawable（社交分享图标 + 录音功能残留）
- 删除 assets/mineradio 目录（已取消的外部依赖）
- 删除 values-night 目录（强制浅色模式）
- 删除死字符串 nav_radio/nav_ai、死颜色 primary_dark/fc_accent_glow/mf_primary_deep/mf_accent_glow

### Changed
- 恢复误删的 item_playlist_song.xml（PlaylistAdapter 依赖）

## [3.6.0] - 2026-07-28

### Added
- 自定义背景热更换：选择渐变/图片背景后点击「确认使用此背景」立即生效，无需重启应用
- BackgroundManager.pendingUpdate 标记机制：所有 Activity 在 onResume 时检测并刷新背景

### Changed
- 所有 Activity 的 onResume 背景刷新从 applyToActivity 改为 applyIfPending，仅在有变更时刷新，减少不必要的重绘
- 网易云反向收藏同步：同步前先 await Cookie 刷新完成，避免异步竞态导致首次同步 100% 失败
- QR/Cookie 登录用户：同步前用 getUserAccount 验证 Cookie 有效性，过期时提前提示重新登录
- 创建歌单和添加歌曲 API 遇到 code=301（Cookie 过期）立即中止，避免后续批次全部失败

### Fixed
- 修复自定义背景设置后需重启应用才能生效——新增「确认使用此背景」按钮，预览→确认→热更换
- 修复网易云反向收藏首次手动同步 100% 失败——根因：Cookie 异步刷新竞态，同步时新 Cookie 未就绪
- 修复 QR/Cookie 导入登录用户反向收藏永远失败——无法自动刷新 Cookie，现增加有效性检查并提示

### Removed
- 删除 8 个僵尸布局文件：bottom_sheet_more、bottom_sheet_playlist、4 个 fragment_login_*、overlay_lyrics_focus、template_sliding_pane
- 删除 BackgroundManager 空方法 clearCache() 及 3 处空调用
- 删除 SettingsActivity 中 3 个未使用变量（btnEveryTime/btnUpdateOnly/btnNever）
- 删除 BackgroundManager 未使用 import DisplayMetrics

## [3.5.0] - 2026-07-22

### Changed
- 首页问候语改为可爱活泼风格（早上好呀主人～/晚上好呀～等），每次 onResume 随机刷新
- 首页 tvKicker 从日期改为 MELODYFLOW 品牌标识
- 问候语在 onResume 中热更新，不再只在 onViewCreated 调用一次

### Fixed
- 移除首页唱片下方多余的方形封面卡片（drawAlbumCard），恢复 DiscView 高度为 190dp
- 修复频谱 Visualizer 无法启动——在 HomeFragment onResume 中检查 RECORD_AUDIO 权限，未授权时自动弹出请求
- 修复播放器切歌时封面有概率不更新——Glide 加载前 clear 旧请求 + 添加 signature 强制刷新缓存
- 修复首页问候语不是热更新，已到早上但仍显示晚上好

## [3.4.0] - 2026-07-22

### Added
- 自动更新检查：启动时自动检测新版本（24h 冷却），一键下载安装
- 下载线路选择：4 条预设镜像线路 + 一键测速 + 自动选择最快线路
- 启动宣传弹窗：每次启动用可爱文案请求用户点 Star/分享/投喂
- 新手教程重写：动态 View 定位替代硬编码坐标，11 步引导更精准

### Fixed
- 修复数据恢复失败（Gson null 值导致 NPE 崩溃）
- 修复未登录时个性电台元素显示不完全
- 修复新手教程高亮位置偏移

## [3.3.0] - 2026-07-19

### Added
- 首页唱片频谱条真实音频驱动：BeatAnalyzer 新增 FFT 分频段分析，28 个独立频段对数映射 + EMA 平滑 + 自适应峰值归一化，每根频谱条独立反映对应频率的能量
- 频谱条视觉增强：barMaxH 38dp→52dp、barMinH 5dp→3dp、间距收窄、新增矿石青发光层、alpha 随幅度动态变化
- 唱片 sleeve 卡片显示正在播放歌曲标题和歌手名，自动截断适配宽度
- 首页标签（流行/电子/民谣/摇滚/R&B/古典）点击跳转搜索页并自动搜索对应标签

### Fixed
- 修复竖屏模式下首页唱片和频谱条不显示（visibility=gone→visible + 移除 screenWidthDp 条件限制）
- 修复频谱条不是跟随实际音乐变化（原 beatLevel 单值+sin 模拟改为真实 FFT 分频数据驱动）
- 修复 Chip 标签与频谱条重叠（添加 Barrier 约束 chipGroup 在 homeDiscView 下方）
- 修复 BeatAnalyzer 启动时序问题（onResume 重试 + isPlayingFlow 监听，service 延迟绑定不再导致频谱失效）
- 修复 RECORD_AUDIO 权限缺失导致 Visualizer 初始化失败

## [3.2.1] - 2026-07-06

### Changed
- 移除 AI 推荐功能（SmartRouter、RecommendationEngine 等 26 个文件），精简项目体积
- 首页布局重新设计：问候 → 个性电台 → 最近播放 → 排行榜，去除 AI 推荐区
- 横屏首页双栏布局：左栏（个性电台 + 最近播放）| 右栏（排行榜），解决留白问题
- 数据库 v10→v11 迁移，自动清理 ai_config、ai_recommendations、user_conversations 表
- 设置页移除 AI 推荐开关和 AI 设置入口
- MusicService 移除后台音频特征提取逻辑
- 定时关闭改用 AlarmManager 替代 Handler，Doze 模式下也能准时触发
- 电台数据5分钟内存缓存，减少重复 API 调用；排行榜封面 URL 内存缓存
- MainActivity 添加 configChanges 属性，横竖屏切换不再闪退

### Fixed
- 修复搜索功能在新设备上无法使用（键盘监听方式修正）
- 修复横屏首页上下内容分布不均（上方空白、下方拥挤）
- 修复横竖屏切换时应用闪退
- 修复定时关闭功能在应用后台时不生效

## [3.1.0] - 2026-07-02

### Added
- V20 专辑搜索补全：
  - `MusicRepository.searchAlbum()` 新增：Meting API 不支持按关键词搜专辑（无 type=album 关键词搜索），用 type=search 搜歌曲后按 `album` 字段过滤（同 searchArtist 模式）；天花板：limit=30 截断，升级路径 cloudsearch type=10
  - `SearchViewModel.search()` 改三路并行（歌曲/歌手/专辑 async），总延迟 ≈ max 而非 sum；`SearchState` 加 `albumResults`
  - 搜索 Tab 从 2 个（歌曲/歌手）增至 3 个（歌曲/歌手/专辑）；专辑 Tab 按 `album` 字段 `groupBy` 聚合成 `AlbumGroup`（封面+专辑名+歌手·N首），点击播放整张专辑
  - 新增 `AlbumAdapter` + `item_album_card.xml`（复用 item_song 视觉语言，无收藏/缓存按钮）

### Changed
- V20 页面动画优化（UI/UX）：
  - 新增 `Animation.MelodyFlow.Activity` windowAnimationStyle + 4 个过渡 anim（enter/exit/pop_enter/pop_exit），所有 Activity 统一淡入微位移过渡
  - 新增 `layout_galaxy_enter` LayoutAnimation（alpha + translate Y 错峰渐入），应用于 6 个 RecyclerView/ViewGroup（搜索结果/本地歌曲/收藏/首页推荐/首页榜单/设置卡片）
- V21 背景设计回归纯净白/暗色（跟随系统设置）：
  - `BackgroundManager` 从 240 行简化为 13 行 no-op stub（保留公共 API 避免 21 处调用编译失败）
  - 删除 `AnimatedGalaxyDrawable`（V20 创建，V21 因取消自定义背景已删除）
  - 7 个 Fragment 布局（含横屏变体）恢复 `?attr/colorSurface` 不透明背景，由 MD3 DayNight 主题自动处理亮/暗色切换
  - 设置页隐藏「渐变预设」「自定义背景图片」卡片
- V21 ViewPager 页面切换改为线性交叉淡入 `(1f - absPos).coerceIn(0f, 1f)`，避免相邻页元素穿透叠加（原 pageTransformer alpha=0.5 堆叠视差 + 透明 Fragment 导致穿帮）
- `Chart` 模型新增 `var picUrl: String?` 字段，`getCoverUrl()` 返回 `picUrl ?: ""`，支持异步填充封面 URL
- `HomeFragmentV3` 异步加载每个榜单第一首歌的封面填入 `chart.picUrl`，修复首页推荐/最近播放只显示默认图标
- 搜索界面 `fragment_search.xml` 的 `contentContainer` 加 `paddingTop="?attr/actionBarSize"`，修复热搜榜被顶部 SearchBar 遮挡
- `item_home_card.xml` 卡片 padding/margin 从 8dp 改 12dp，缓解整体过于紧凑
- 底部导航从 4 项（首页/搜索/库/AI推荐）改为 3 项（首页/搜索/库），横屏 NavigationRail 同步移除 navAI
- 首页信息架构重排（修复「看不见 AI 推荐」「最近播放显示成榜单名」问题）：
  - AI 推荐三场景切换区（每日/相似/电台）+ 推荐网格从首页中部上移到顶部（紧跟 greeting）
  - 「最近播放」区数据源从 charts 占位切换到 `repository.getHistory()` Flow，显示真实最近播放的歌曲
  - `RECENT_MAX` 从 8 改为 5；`HistoryEntity.toChart()` 扩展函数复用 HomeCardAdapter
- 辅助 Activity 主题统一收尾（阶段 2-E）：
  - 删除死代码：`AIRecommendationActivity` + `AIRecommendationFragment` + 2 个对应布局 + Manifest 注册
  - `SettingsActivity` 移除已失效的「启动页面」卡片
  - `activity_playlist.xml` 工具栏升级为 `MaterialToolbar`，硬编码颜色改为主题属性

### Fixed
- V21 修复定时关闭无法使用（用户反馈"定时关闭音乐无法使用"）：
  - **根因**：横屏平板上 `BottomSheetDialog` 默认折叠到 peekHeight（112px），定时器/倍速/均衡器按钮全部不可见
  - **修复**：`showMoreDialog()` 在 `dialog.show()` 后强制 `dialog.behavior.state = STATE_EXPANDED` + `skipCollapsed = true`
- V21 修复横屏首页背景色与其他页面不一致：`layout-land/fragment_home_v3.xml` 遗漏未更新背景
- V21 修复 ViewPager 相邻页面元素穿透叠加（用户反馈"好几个页面元素相互重叠"）：
  - **根因**：pageTransformer 让相邻页 alpha=0.5 同屏可见 + Fragment 透明背景
  - **修复**：alpha 改为线性交叉淡入

## [3.0.0] - 2026-06-29

### Added
- 端侧 AI 模型下载管理器（阶段 3）：
  - 新增 `SimpleModelDownloadManager`：OkHttp Range 请求断点续传 + StateFlow 状态聚合，支持下载 / 暂停 / 取消 / 删除 / SHA256 校验；进程重启从 `.part` 文件大小自动恢复
  - `AISettingsActivity` 新增「端侧 AI 模型」区：展示内嵌嵌入模型 + 可下载 LLM 列表，实时显示下载进度 / 速度 / 暂停 / 校验状态
- AI 推荐合并到首页（阶段 3-A）：
  - 新增 `DefaultSmartRouter`：SmartRouter 接口的最小可用实现，按优先级路由云端 API → 本地 LLM → 规则降级
  - 移除底部「AI 推荐」Tab，三场景切换（每日推荐 / 相似歌曲 / 场景电台）合并到首页 `HomeFragmentV3` 顶部 `MaterialButtonToggleGroup`
  - 接入 `CandidateAligner`：CLOUD_LLM 路径 LLM 返回结果先经对齐器校验曲库存在性并回填 `songId`/`url`/`pic`/`playable=true`；三级降级（歌名+歌手 → 仅歌名 → 仅歌手首首）+ 缺位补全由对齐器负责；对齐 0 命中时自动降级到 RULE_FALLBACK

### Changed
- 沉浸式播放页重写（仿 Mineradio）：银河粒子壁纸 + 圆形黑胶封面 + 环形进度条 + 3D 歌词入场动画
- 银河粒子完美复刻原版 `wallpaper.html`：多层远景星点 + 星云径向渐变 + 双色粒子（封面取色）
- 歌词/歌名渐变色：`CoverPalette` 双色取色 + `LinearGradient` shader（已唱部分渐变文字）
- 悬浮玻璃底栏 + 透明系统栏沉浸式（仿 Mineradio `#bottom-bar`）
- cover-flow 队列 overlay：中间大封面详情 + 右侧边缘小封面列表，snap 切换翻牌动画
- 3D 歌单架升级为真 3D 硬件加速（`View.rotationY` + `cameraDistance`）
- v3.0 主题基座重写：MD3 token 映射，深浅色自动切换，所有 Activity 统一主题
- 均衡器改为悬浮 overlay（不再跳独立 Activity，`EqualizerOverlay` attach/show/hide/detach）
- V19 竖屏布局：移除 btnLyrics（歌词入口由滑动手势承担），`SpectrumView` 替换为 `ParticleProgressView`（线性渐变 + 脉冲点）+ 时间行
- V19 `GalaxySurfaceView` 新增流星层（8-15s 随机生成，渐变尾迹，~1.2s 生命）增强浩瀚星海感

### Fixed
- V19 进入播放列表后歌词有时不显示（用户反馈"进入播放列表他这个歌词就自动隐藏了"）：
  - **根因**：`loadLyrics()` 立即设 `lyricStageView.visibility = GONE`；切歌后退出播放列表时 `foldContent(false)` 恢复 alpha 但不恢复 visibility，存在时序窗口
  - **修复**：`hideCoverQueue()` 在 `foldContent(false)` 后 postDelayed 320ms 调用 `updateLyricsFocusPosition` 强制重评 visibility
- V18 歌曲切换 UI 更新延迟（用户反馈"播放列表更新不及时/播放一首歌却播放成另一首"）：
  - **根因**：V16 修复把 `notifySongChanged` 移到 `startPlayback` 内部（异步协程），UI 要等网络请求完成才更新，存在异步竞态
  - **修复**：`notifySongChanged(song)` 移到 `playCurrentWithSource` 旧播放器清理后、`playJob` 启动前（主线程同步调用）
- V17 搜索"歌手/专辑/歌单"tab 全部空结果（用户反馈"点击歌手、专辑、歌单都显示未找到相关的歌曲"）：
  - **根因**：Meting API 的 `type=artist&id=关键词` 返回 `{"error":"unknown song"}`（需歌手 ID 而非名字），`type=album` 返回 `{"error":"unknown type"}`（完全不支持）
  - **修复 searchArtist**：改用 `type=search` 搜歌曲后按 `artist` 字段过滤；移除永远空结果的"专辑/歌单"tab，搜索 Tab 从 4 个精简为 2 个
- V16 歌曲切换时序 + 更新日志 + 赞赏入口修复：
  - `MusicService.playCurrentWithSource` 将旧播放器清理移到方法最前，避免旧音频在新歌失败时继续播放
  - `InfoPagerAdapter.getChangelog()` 补充 v3.0.0 区块
  - `activity_settings.xml` About 卡片新增"赞赏支持"按钮恢复赞赏入口
- V15 沉浸式播放页纯净重排（用户反馈"不做封面/歌词正中间/按钮独立/要旋转动画/侧列表太小"）：
  - `GalaxySurfaceView` 新增 `setCoverVisible(false)` 跳过封面绘制，galaxy 纯净粒子全景
  - 歌名/歌手顶部居中；`lyricStageView` 约束改为 top/bottom→parent 居中
  - `foldContent()` 施加 rotationY(-25°)+scale+translationX+alpha 折叠/展开
  - 点击中间专辑 → 切换播放，点击空白处才退出；snap 切换翻牌动画
  - `item_cover_card.xml` 90→130dp，overlay rv 宽 110→140dp
  - 横屏禁用滑动手势（用户反馈"右滑空白页"）
- V14 cover-flow 队列布局重设计（用户反馈"边缘显示封面 + 中间显示详细信息"）：
  - scrim 从 30% 降到 5%，去掉 rootLayout alpha 动画，银河粒子特效恢复
  - 中间 220dp 大封面（圆角）+ 歌名/歌手，右侧 110dp 宽 90dp 方形封面 cover-flow 列表
  - `LinearSnapHelper.findSnapView` 监听滚动停止实时更新中间详情区
  - `CoverQueueOverlay.show/hide` 改为纯 overlay translationX + alpha 滑入/滑出
- 修复「已缓存歌曲」列表显示歌曲 ID 而非歌名（issue #2）：
  - `CacheManager.restoreCachedFilesFromDisk()` 占位条目不再把 songId 拼入 songName
  - 新增 `executeFollowingRedirects()` 手动跟随重定向，修复 pic/lrc 接口 302 导致封面与歌词缓存失败
  - `Song.getCoverUrl()` 支持返回本地缓存文件路径

### Mineradio 视觉移植（V3-V13）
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
