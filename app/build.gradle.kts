import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.parcelize")
    id("com.google.devtools.ksp")
    id("io.gitlab.arturbosch.detekt")
    // J3: Baseline Profile——使 baseline-prof.txt 编译打包进 release APK（assets/dexopt/baseline.prof）
    id("androidx.baselineprofile")
}

// Kotlin 2.3.x：jvmTarget 改在顶层 kotlin {} 扩展的 compilerOptions DSL 配置（android {} 内的 kotlinOptions 已废弃）。
kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

android {
    namespace = "com.melodyflow.app"
    // 2026-09-23：compileSdk 35 → 36。Haze 2.0.0 / Compose 1.10 依赖链要求 android-36 平台（Operit 同值）。
    compileSdk = 36

    defaultConfig {
        applicationId = "com.melodyflow.app"
        // 2026-09-23：minSdk 21 → 23。原因：升级工具链引入 Haze 2.0.0（Compose 1.10 兼容档）要求 minSdk 23。
        // 属"跟 Operit / 改规矩"升级的连带影响；2026 年 API21-22（Android 5.0/5.1）设备占比 <0.1%，可忽略。
        minSdk = 23
        targetSdk = 34

        // SIZE(2026-09-26)：剔除 x86 / x86_64 模拟器 ABI——只投放 ARM 真机（arm64-v8a + armeabi-v7a）。
        // 依赖 AAR 里带 4 套 .so，此前只靠 splits.abi.include 过滤，**实测 universal 包仍打进 x86/x86_64**
        // （tensorflow 3.8M + quickjs 1.0M + acrcloud 0.3M 各一套），白占 ~11.4MB。
        // ndk.abiFilters 才是对所有产物（含 universal）生效的硬过滤，与下方 splits.abi 并行不冲突。
        // 本机调试设备（120332d0 / 85d56ea6）均为 arm64；模拟器包在另一发布渠道单独出。
        // SIZE(2026-10-30 · 2.5.3)：用户拍板只发 arm64-v8a 单包（不再考虑老旧 32 位机）。
        // abiFilters 是硬过滤：连 universal 产物也只留 arm64，避免把 v7a 那套 .so 打进包里。
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
        // J3: androidTest 需要 JUnit4 runner（默认 android.test.InstrumentationTestRunner 不支持 BaselineProfileRule）
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // PERF/SIZE：仅保留中/英资源限定符，剥离第三方依赖打包进来的其他语言/密度资源，减小 APK 体积。
        // 实际配置见下方 android{} 层的 androidResources.localeFilters（AGP 8.13 已不支持在 defaultConfig 内设置）。

        // ponytail: A1 — versionCode 编码为 major*10000+minor*100+patch。
        // ⚠️ 版本体系（用户约定，2026-08-17 修正）：对外新版本从 v1.2.0 起算，3.9.0 及以前是旧体系。
        // versionCode 必须单调递增（> 已发布 APK），否则老用户/设备无法覆盖安装（报 downgrade）。
        // v1.8.1：PERF-01/MEM-01 性能与内存热修——列表卡降级为轻量玻璃（去折射环带+重描边），
        // 首页滚动 janky 56.7%→22.8%、搜索 31.9%→5.6%；onTrimMemory 裁剪 Glide 缓存防内存膨胀。
        // v1.8.2：Liquid Glass 分层治理——引入 Haze 0.6.2 做真背景模糊（替换自研位图取样），
        // 新增 DeviceCapability 三级设备分级 + KTGlassSurface 统一对外组件 + GPU 预算闸门；
        // 浮动层（顶栏/底栏/MiniPlayer/悬浮键/弹窗）接入弯曲真玻璃，内容层观感保持不变。
        // ⚠️ 工具链最小联动：Kotlin 1.9.22→1.9.25、Compose Compiler 1.5.8→1.5.15、
        //    BOM 2024.01.00→2024.02.00（Haze 0.6.2 要求 Compose 1.6.0）。AGP/Gradle/minSdk 均未动。
        // v1.8.3：背景图源（5 张鲜艳预设）绕过冲淡管线，玻璃折射更通透。
        // v1.8.4：回归官方光斑渐变默认背景（开机清掉已持久化的鲜艳图片预设）；玻璃边框改「水灵」——
        //   压低顶部高光、把硬白描边换成「宽柔光晕+细冷色折射线」，白边不再像描上去的；
        //   外观页渐变预设新增暮光/雾蓝/奶绿/藕粉几版柔和色。
        // v1.8.5：玻璃外缘硬白描边彻底改成「模糊晕染柔光」——白色由透明内里沿圆角平滑涨到边缘，
        //   消除"啪一下变白"的割裂感；顶部高光略提亮，流光态叠极淡冷色渐变描边做色彩流动。
        // v1.8.6：把单层模糊描边升级为 5 层同心圆角描边叠加，越靠边缘越亮、越靠内越透明，
        //   真正做出"内里透明 → 边缘自然晕染"的水灵效果，避免再像一道硬框。
        // v1.8.7：调低 ContentBorderAlpha(1.0→0.5)+晕染带加宽到 5dp/6 层/峰值 0.55，
        //   彻底消除硬白框，只保留边缘水雾般的柔光过渡。
        // v1.8.8：修复背景迁移——若上次持久化的是鲜艳图片预设（日落/霓虹/极光/气泡/自然风景），
        //   启动时自动清空并回退到官方光斑渐变，避免白边在鲜艳背景上显得突兀割裂。
        // v1.8.9：外观页「渐变背景」网格从 GlassTheme.BACKGROUND_PRESETS 动态读取，
        //   新增的暮光/雾蓝/奶绿/藕粉 4 个柔和预设真正显示在 UI 中。
        // v1.9.0：外观页移除「图片背景」区块——用户已明确偏好柔和渐变背景，
        //   鲜艳图片预设与玻璃白边观感冲突，保留资源但不再对外暴露入口。
        // v1.9.1：歌单墙（首页 2×2）封面由原满宽方块缩到约 46%（居中），
        //   弱化"大唱片"的压迫感，留白更通透；仅改 PlaylistWall 调用处，通用 PlaylistCard 不动。
        // v1.9.2：V25 批次（登录真实接入/导入/网盘/存储/下载管理/双开屏/设置关于 10 死按钮清零）。
        // v1.9.3：V26 批次（全局字体/玻璃升级开屏/更新日志弹窗加宽/资料库登录卡接真）。
        // v1.9.4：V27 批次——滚动帧率优化（shimmer 降频+滚动冻结）、WebDAV 网盘备份真实接入
        //   （坚果云/Nextcloud/Alist，上传/列表/恢复/删除）、QQ 音乐登录入口恢复（平台选择弹窗），
        //   全量 QA 搜索页/主页 6 处死点清零（历史 chip 直搜、清空、换一批、歌单墙卡接真、假角标移除）。
        //   30981：V28 补丁——恢复备份接线（本地查看器/WebDAV 下载后直接导入 DB）+
        //   首启权限链补「所有文件访问」引导 + 存储页无权限告警条（缓存恒 0 根因）。
        //   30982：V28b——网盘页 ON_RESUME 重扫备份列表 + 无权限告警条（修复「本地有备份扫不到」：
        //   原 LaunchedEffect(Unit) 只扫一次，授权返回后不刷新，listFiles()=null 被吞成「暂无备份」）。
        //   30984：播放页全量重设计（新拟物）第二批——竖屏内嵌 LyricViewX 歌词替换 FanLyricsView 扇形舞台，
        //   封面外圈扩散环频谱 CoverRingView；歌词展示切换到 LyricViewX 依赖。
        //   30985：新拟物布局正式落地——竖屏整页重构（凸起圆盘按钮/凸起底栏控制台/凹陷进度+波形凹槽/
        //   大独立播放键/均衡器凸起入口 btnEq + 收藏/评论主界面可见）；普通歌浅灰白底露底。
        //   30994：AI 钢琴谱——流水卷帘 Canvas + 88键键盘 + OSMD 乐谱(assets/sheet/osmd.min.js) + MIDI/MusicXML 导出。
        //   30996：V28 性能补丁——首页竖屏 Column→LazyColumn，玻璃卡 onGloballyPositioned 滚动期 6px 节流，
        //     解决"新版本掉帧严重"（实测 GlassHome 滚动 janky 由 71%→目标 <20%）。
        //   30997：V28c 性能补丁——滚动期启用简化绘制路径：玻璃卡 Canvas 跳过整张 drawImage 背景取样
        //     （折射环带/柔光晕/内壁阴影/多层 rim/流光扫光全裁），仅保留半透明白片+梯度 tint；
        //     配合 FreezeShimmerWhileScrolling(homeScroll) 在 LazyColumn 滚动时冻结 shimmer 与简化绘制，
        //     消除每帧 GPU 重绘 main load（实测 30996 仍 83%~90% janky，本次目标 <20%）。
        //   30998：V28c 崩溃修复——GlassEdge 简化模式 rimSteps=1 时 (rimSteps-1)=0 致 0/0=NaN，
        //     inset=NaN→Offset.Unspecified→drawRoundRect 抛 "Offset is unspecified" 渲染线程崩溃
        //     （仅在滚动简化路径触发，正好卡住帧率测量）；顺带给顶部柔光晕/流光描边 drawRoundRect 显式 topLeft/size。
        //   30999：V28c 性能——滚动期去掉玻璃卡软阴影（阴影模糊随卡片每帧位移重栅格化，是滚动 GPU 主负载之一），
        //     配合简化绘制路径，目标把首页滚动 janky 从 62.7% 进一步压到 <20%。
        //   31000：V28c 性能——把玻璃卡"视觉层"包进最内 graphicsLayer（clip 之内），滚动期整层作为硬件层平移
        //     而非每帧重录 Canvas（12+ 张卡圆角渐变重绘是滚动 GPU 主负载）；实测首页滚动 janky 62%→目标 <20%。
        //   31001：V28c 性能——滚动期 onGloballyPositioned 直接 no-op（跳过 c.localToWindow 回溯父链，
        //     15+ 张卡每帧布局坐标查询是滚动 UI 线程过载主因之一），停止滚动后恢复取样。
        //   31002：V28c 性能——滚动简化路径再压 GPU fill：玻璃卡背景仅画单层淡白片(0.30)、跳过渐变 tint，
        //     GlassEdge 简化模式整段跳过（高光/柔光晕/内壁阴影/rim/流光），降滚动 overdraw/填充率。
        //   31003：V28c 性能——把 clip 折进 graphicsLayer（自带 clip 的硬件层），滚动期整卡作为硬件层平移
        //     而非每帧重录 Canvas/封面。⚠️实测回归：15 卡各自成独立离屏硬件层，MiuiPad GPU 显存吃紧→
        //     离屏层反复淘汰/重分配→4950ms GPU stall 尖刺，janky 由 31002 的 42.9% 飙到 66%~85%。已回退。
        //   31004：V28d 性能——回退 31003 的 graphicsLayer，并在 NetCover 滚动简化模式下跳过封面位图纹理
        //     绘制（改显低成本渐变占位），消除每帧 12~20 张 600px 封面 blit+圆角裁切，攻坚 <20% janky 最后一段。
        //   31005：[DIAGNOSTIC] 临时关闭全屏 Haze 源量化 GPU 贡献——结论：Haze 仅 ~2~5ms，非瓶颈；已回退。
        //   31005：V28e 性能（用户选 A）——滚动简化模式下去掉圆角/圆形裁切（卡片/封面/碟片改矩形），
        //     去除 Skia 圆角 stencil 开销（15 卡+12 封面+碟片每帧圆角 clip 是内容渲染 GPU 主负载之一）；
        //     简化白片 fill 同步改 drawRect，停下滚动 simplified=false 即恢复圆角观感。攻坚 <20% janky。
        //   31018：BUG-VIZ-01 修复——MusicVisualizerEngine 引用计数生命周期错配：
        //     PlayerActivity 用 onResume(+1)/onPause(-1)/onDestroy(-1) 净 -1，GlassHomeActivity 用
        //     onResume(+1)/onStop(-1) 不对称；从玻璃壳进一次播放页再返回即把 refCount 打到 0 并 stop()，
        //     令动态渐变背景 / 迷你播放器频谱 / 能量光环**静默失效**（raw* 恒 0）。
        //     统一改为 onStart/onStop 配对（框架保证成对），并加固 release() 防负数。
        //   31019：音乐驱动动态范围修复（BUG-VIZ-02）——MusicVisualizerEngine 原用 `1-exp(-6x)`
        //     软膝，真机实测三根频谱条**恒为满量程**（能量/频带全常年顶在 1.0），音乐驱动视觉
        //     退化为"恒定最大"、失去呼吸感。改用 dB 域归一（-48~+6dB）+ 频谱倾斜补偿，
        //     并把 EQ_BAR_GAIN 由 1.35 回调到 1.0，恢复线性可辨的起伏。
        //   31020：BUG-VIZ-02 二改——dB 固定窗口仍不理想（低音条恒顶格、高音条恒贴底，
        //     因三频带除数的 bin 数差异巨大：bass≈5 / treble≈419，均值把高频稀释掉）。
        //     改为 **AGC 自适应归一 × 绝对可闻度(-48..0dB)**：免手工标定阈值、天然防饱和，
        //     且保留频谱倾斜的真实性。stop() 一并复位 AGC 峰值，避免下次起播开头失真。
        //   31021：BUG-VIZ-02 三改（收口）——频带改「带内总和 + 各自 AGC」，energy 保持 dB 绝对
        //     响度（刻意不 AGC，否则背景不呼吸）；全局可闻度兼作静音闸门。实测三根条全部活起来：
        //     bass 14~19 / mid 9~18 / treble 亦脱离贴底（31020 时 treble 恒 7px）。
        //   31023：**滚动观感回归修复**（用户反馈"一滑动唱片全变成占位色块，松手才回来"）——
        //     V28 那一轮把 LocalGlassShimmerFrozen 从"仅冻结扫光相位"逐步加码成了"整屏降级开关"：
        //     封面被置 null 显渐变块、玻璃卡退化成半透明白片、边缘一笔不画、圆角改直角、阴影清零；
        //     于是任何一次滑动都会把整个界面拍成一片色块，松手才弹回。本轮把这些**牺牲观感**的
        //     降级全部收回，只保留真正贵的几项在滚动期跳过：折射环带 / 柔光晕 / 内壁阴影 /
        //     镜面扫光 / 软阴影 / 扫光相位。另外新增 32MB 封面位图 LRU —— 条目滚出视口后
        //     原先会连同已解码位图一起丢弃，滚回来必须重新 Glide 解码，表现为"松手后封面
        //     一张张才淡入"；缓存后滚出滚回零解码直接出图。
        //   31034：V30 性能大改 + 背景固定化——删除全部旧音乐驱动动画，MfDynamicBackground 静态化并
        //     disabled，滚动期冻结看穿取样，首页滚动 50th 17ms / Janky ~11%，≤20ms 达成；
        //     全局默认背景固定为蓝夜钢琴壁纸，去启动闪烁、去强制模糊、横竖屏 centerCrop 适配。
        //   31045（2.0.30）：体验收口——① 默认背景换「极浅冷白渐变」（纯代码绘制，退役蓝夜壁纸 jpg，
        //     省 344KB 死资源与开机解码）；② 性能无感优化（删零消费的 blurLarge 全屏位图、锐利细节层
        //     与光斑透明度压到约 1/3）；③ 播放页手势让位控制条横滑；④ 备份四道闸门加固 +
        //     手动备份毫秒留档 + 网盘页真实状态；⑤ 音源列表「实事求是」隐藏空实现占位源；⑥ 二级歌单
        //     玻璃框与全站统一（去 cheap + 背板裁剪视口）；⑦ 弹窗族/抽屉横屏可滚动。
        //   31046（2.0.31）：音源「实事求是」收口——① 移除「落雪插件」整块（LxPluginManager /
        //     LxJsRuntimePlugin / LxPluginManagerDialog + 音源页入口 + MusicService 分发分支）；
        //     判据：真机确证标准 LX v2 插件在本栈内 `rows=0`（App 取 `__lxHandlers['search']`，
        //     v2 插件只注册 `__lxHandlers['request']`；且插件是多平台适配器、本 App 是单源模型）。
        //     ② 关闭酷我音乐源（移出 UNSEALED_USABLE → 不再出现于选择器/聚合/跨源回退/连通性探测）；
        //     直连失败也不再白等 meting=kuwo，直接跨源回退。③ 网易取链清理：移除已整站 521 的
        //     163api 镜像层（musicapi.qijieya.cn），每轮省约 385ms；齐杰 Meting 仍是网易 VIP 曲
        //     唯一可播通道（官方直连对 VIP 返回 code=-110）。
        // v2.0.32：播放顺序与定时关闭「真正生效」收口——
        //     ① 顺序播放 vs 列表循环此前共用 `(index+1)%size` 分支、行为完全相同；现顺序播放
        //     自动播完到末曲即停（不回卷；手动切歌仍回卷）；
        //     ② 播放模式持久化（此前 playMode 只活在内存，退出 App 即回落顺序播放）；
        //     ③ 顺序播放换成专用图标（原先与列表循环共用 ic_repeat，看不出当前模式）；
        //     ④ 定时关闭「播完当前列表再关闭」开关此前只写 prefs 无人读（假开关），现真实接线：
        //     到点不硬切，转 AFTER_SONGS 等这一轮列表播完再停；并修正 maybeStartSleepFade
        //     把 END_OF_SONG/AFTER_SONGS 合分支导致的「每首末尾都渐弱并停」潜伏 bug。
        // v2.0.33：播放页视觉大改 —— ① 背景「去花哨」：蓝紫玻璃底图 → 纯白
        //     （rootLayout + windowBackground 同源改白，封面气息统一压到极淡 0.12、去标题渐变 shader）；
        //     ② 白底连锁反转：player_ink/sub/lyric 由「深底浅字」翻为「白底深字」，
        //     玻璃资产（circle/pill/panel/field/control_bar + meteor 轨道）由「半透明白」翻为「浅灰」，
        //     否则白底上控件与文字全部隐形；③ 沉浸模式全量恢复：取回 2026-09-22 性能大改删除的
        //     ImmersiveVizView（贴底实时 FFT 频谱）+ ImmersiveBackdropView（封面切片/Ken Burns/斜线辉光/光斑），
        //     重接 PCM 汇点、进场 stagger、封面同步。
        //     ★ 白底实测根因：封面气息曾走 BlurUtil.blurCover（乘性压暗 brightness=0.22，为深底设计），
        //     叠在纯白底上 = 一层灰脏水，整页从 #FFFFFF 掉到 #E1E1E1；改用新增
        //     BlurUtil.blurCoverToWhite（向白混合 tint=0.86）后实测 #FCFCFC~#FFFFFF（极淡气息保留）。
        // v2.5.1（2026-10-30，PATCH +0.01，基线 2.5.0/31500）：游戏主题彩蛋 —— 鸣潮 / 卡拉彼丘两套皮肤
        //     全站换肤（首页横幅·原作画廊·主题色板·页面立绘·点按特效），设置页「游戏主题」可切换/关闭；
        //     皮肤期间锁定深浅（鸣潮深色 / 卡拉彼丘浅色），退出回到用户自己的主题档位。
        //     素材原样全量入包 assets/webmvp/games/（17 文件 1,270,375 B，未压缩未转码）。
        // v2.5.2（2026-10-30，PATCH +0.01，基线 2.5.1/31501）：推荐权重重新平衡（跳过 0.25→0.15、
        //     收藏真正加重、单歌手权重设上限）+ 新增「尝点新东西」三档混排（熟悉 40% / 同类曲风 40% /
        //     全新 20%）+ 今日推荐与尝新都支持手动「换一批」，不再只能等零点。
        // v2.5.4（2026-11-01，PATCH +0.01，基线 2.5.3/31503）：只修用户反馈的两个体验 bug（功能不变）——
        //     ① 迷你播放器唱片封面「一直抽搐 / 转不起来」：轮询每 600ms 重建 <img> → discSpin 从 0° 重播，
        //        且 body.playing 只在播放页打开时才维护；改为节点常驻 + 只在换歌时换 src + 播放态全局维护；
        //        关键帧改 transform:rotate()（旧的 rotate 属性需要 WebView 内核 Chrome 104+）。
        //     ② 从播放页「更多」面板返回会闪一下 + 切歌/回播放页封面白闪：面板收起不再 display:none
        //        （backdrop-filter 面板摘出渲染树会让下面的毛玻璃卡整层重采样），封面/弥散光先解码再换。
        // v2.5.5（2026-11-01，PATCH +0.01，基线 2.5.4/31504）：播放历史（最近播放）上限 200 → 1000 首
        //     （用户要求）。历史表按 song id 去重，1000 行 = 1000 首不同的歌；配套瘦掉三处长列表开销：
        //     paintState 按 kind 缓存 itemsOf、补封面去掉 ids×rows 双重循环、长列表屏外行不渲染。
        // v2.5.6（2026-11-17，PATCH +0.01，基线 2.5.5/31505）：三件事 ——
        //     ① 歌单导入（用户要求「做完整」）：PlaylistImportParser（链接/M3U/JSON/TXT 纯解析，25 单测）
        //        + resolvePlaylistLink（网易云短链 302）+ fetchImportTracks（Meting，实测网易/QQ/酷狗可用）
        //        + matchImportTracks（同名匹配，并发 5）+ Bridge importProbe/importStart/importResult
        //        + Web「导入歌单」页（双 Tab：链接 / 文件，文件经 WebView file chooser FileReader 读文本）。
        //     ② 迷你播放器封面改静态（用户拍板「二选一做干净」）：discSpin 动画链整条移除。
        //     ③ 三处「闪一下」：.pf 与 .wn 改常驻渲染树（visibility 开关）、.pf-sheet 彻底常驻（不碰 hidden）、
        //        封面 precache 预解码。
        // v2.5.11（2026-11-24，PATCH +0.01，基线 2.5.10/31510）：沉浸播放器打回重做（用户亲测体验差）——
        //     ① 动画只用 transform/opacity + 420ms 连续插值 + 进出反向，去掉大层 backdrop-filter；
        //     ② 进沉浸统一请求横屏（SENSOR_LANDSCAPE），退出恢复 USER，CSS 强制横屏构图；
        //     ③ 歌词逐句由真实 positionMs 驱动 + transform 位移（不再布局重排），金色高亮放大；
        //     ④ 移除 WebView 调试开关与前端 imDbg 角标。
        // v2.5.12（2026-11-24，PATCH +0.01，基线 2.5.11/31511）：沉浸播放器追加两个效果 ——
        //     ① 真实频谱：复用 ExoPlayer PCM 链路加轻量 ImmersiveSpectrum（FFT→24 条对数分频），
        //        bridge 供 Web 侧 transform:scaleY 渲染；② 网络风景视频背景（Mixkit 免费直链），
        //        加载中用 CSS 渐变、失败自动回退、退出暂停。
        versionCode = 31516
        versionName = "2.5.16"

        // ponytail: 一起听歌异地模式 Supabase Realtime 配置（开发者填一次，终端用户开箱即用）
        // 创建步骤：https://supabase.com/ → 新建项目 → Settings → API → 复制 URL 和 anon key 填下方
        // 留空则回退到设置页手动配置（向后兼容）
        // 用邮箱注册即可（不需要 Google 账号）
        buildConfigField("String", "SUPABASE_URL", "\"https://sfqlfgsmislltawdqhdh.supabase.co\"")
        buildConfigField("String", "SUPABASE_ANON_KEY", "\"sb_publishable_CdjRi0-6ijUrfKlbNPxSlA_SkO-8v1k\"")

        // ponytail: 云备份/找回 专用独立 Supabase 项目（与「一起听歌」解耦，互不牵连）
        // 创建步骤：supabase.com → 新建项目 → Settings → API → 复制 URL 和 publishable key 填下方
        buildConfigField("String", "CLOUD_BACKUP_URL", "\"https://meuigosfjqbsbbasfyhv.supabase.co\"")
        buildConfigField("String", "CLOUD_BACKUP_ANON_KEY", "\"sb_publishable_sfXIYOLiz9w5z1XflV2_4Q_bkoEg9V9\"")

        // ponytail(安全): ACRCloud 识别密钥从 local.properties 注入（local.properties 已 gitignore，不入库），
        // 避免把 access_secret / 控制台 token 写死在源码。缺省为空串 → 缺密钥时构建仍可过，运行时识别会清晰报错。
        // ⚠️ access_secret 用于识别 HMAC 签名，仍会以常量打进 APK，release 需开 R8(已开) 加固；彻底消除需走服务端代理（受项目约束暂不引入）。
        val acrProps = Properties()
        val acrPropsFile = rootProject.file("local.properties")
        if (acrPropsFile.exists()) acrProps.load(acrPropsFile.inputStream())
        buildConfigField("String", "ACRCLOUD_ACCESS_KEY", "\"${acrProps.getProperty("ACRCLOUD_ACCESS_KEY", "")}\"")
        buildConfigField("String", "ACRCLOUD_ACCESS_SECRET", "\"${acrProps.getProperty("ACRCLOUD_ACCESS_SECRET", "")}\"")
        // ⚠️ 仅用于只读 day-stat 用量查询；必须换成只读 scope(read-base-projects) 的 token
        buildConfigField("String", "ACRCLOUD_CONSOLE_TOKEN", "\"${acrProps.getProperty("ACRCLOUD_CONSOLE_TOKEN", "")}\"")
        // ponytail(安全): 酷狗 getSongUrl 签名密钥移出源码，与 ACRCloud 同款从 local.properties 注入。
        // 缺省空串 → 构建仍可过；本地 local.properties 需配置 KUGOU_URL_KEY_SECRET，否则酷狗起播签名错误（该源为插件音源，默认不启用）。
        buildConfigField("String", "KUGOU_URL_KEY_SECRET", "\"${acrProps.getProperty("KUGOU_URL_KEY_SECRET", "")}\"")
    }

    testOptions {
        unitTests {
            isReturnDefaultValues = true
        }
    }

    signingConfigs {
        // ponytail: A3 — 签名统一绑定私人库 melodyflow-debug.jks，
        // 密码从 local.properties 读取（local.properties 已在 .gitignore 中，不入库）
        // 本地 local.properties 仅需 DEBUG_STORE_PASSWORD / DEBUG_KEY_ALIAS / DEBUG_KEY_PASSWORD（debug/release 共用）
        val localProps = Properties()
        val localPropsFile = rootProject.file("local.properties")
        if (localPropsFile.exists()) localProps.load(localPropsFile.inputStream())
        // 2026-11-17：keystore 原在 D:\CODE\，目录迁移后落在 E:\D-drive-code\CODE\；
        // 按「存在即用」解析，路径迁移不再卡构建（同一把 keystore，只是位置变了）。
        val keystoreFile = listOf(
            "D:/CODE/melodyflow-debug.jks",
            "E:/D-drive-code/CODE/melodyflow-debug.jks"
        ).map { File(it) }.firstOrNull { it.exists() }
            ?: File("D:/CODE/melodyflow-debug.jks")   // 都不在时保持原报错信息可读
        getByName("debug") {
            // ponytail: debug/release 统一绑定同一把私人签名 melodyflow-debug.jks，
            // 避免多把签名导致项目配置漂移；跨设备/跨机器一致，更新不卸载数据。
            // 2026-11-23：原 keystore 丢失（全盘搜索无果），已重新生成新 keystore（路径不变 E:\D-drive-code\CODE\）。
            // ⚠️ 新签名与 v2.3.2 及更早的线上包不兼容：用户升级需卸载重装（发版走「备份导出 → 卸载 →
            // 装新版 → 导入」引导，备份文件存公共目录卸载不丢，数据可完整恢复）。
            storeFile = keystoreFile
            storePassword = localProps.getProperty("DEBUG_STORE_PASSWORD")
            keyAlias = localProps.getProperty("DEBUG_KEY_ALIAS")
            keyPassword = localProps.getProperty("DEBUG_KEY_PASSWORD")
        }
        create("release") {
            // ponytail: release 复用同一把签名（同一 keystore / 密码 / 别名），配置与 debug 零漂移
            storeFile = keystoreFile
            storePassword = localProps.getProperty("DEBUG_STORE_PASSWORD")
            keyAlias = localProps.getProperty("DEBUG_KEY_ALIAS")
            keyPassword = localProps.getProperty("DEBUG_KEY_PASSWORD")
        }
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
        release {
            // 2026-10-26（规范 §第一阶段 1「关闭 debuggable」）：
            // 显式声明 debuggable=false —— 虽然 AGP 对 release 变体默认就是 false，
            // 但规范要求"正式构建强制关闭"落成可见配置，避免日后有人为了抓日志
            // 临时改成 true 后忘记改回（debuggable=true 会让任意本机进程 attach 调试器、
            // 读取应用私有数据，属商店审核高危项）。
            isDebuggable = false
            // R8 全量模式：代码收缩 + 资源收缩 + 优化（规范 §第一阶段 4）
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("release")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        // （2026-11-23 临时二分变体 noMinify 已删——定位完成后移除）
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        // SIZE(2026-11-17)：关闭 core library desugaring。
        // 背景：2026-10-29（2.4.0）起全仓已禁止 java.time / java.util.Base64 / stream / Optional /
        // ConcurrentHashMap.newKeySet（Base64 → kotlin.io.encoding.Base64，日期 → SimpleDateFormat+Calendar），
        // 主源码 grep 引用数为 0（本轮复核）。开着只会把 470KB 的 classes2.dex（j$/util/stream/time 脱糖库）
        // 白打进包 —— 关掉后 dex 从 2 个变 1 个。
        // ⚠️ 若未来重新需要 java.time，必须先恢复本开关 + desugar_jdk_libs 依赖（见下方注释掉的依赖行）。
        isCoreLibraryDesugaringEnabled = false
    }

    // AGP 8.13：resourceConfigurations 已废弃，资源限定符改在 androidResources 层配置。
    androidResources {
        localeFilters += listOf("zh", "en")
    }

    // SIZE(2026-11-17)：恢复 2.5.3 建立但在后续迭代中丢失的打包排除规则（AGENTS 2.4.0 红线第 6 条）。
    // 本轮实包盘点：META-INF 里 5×10KB 的 androidx LICENSE.txt、kotlin_builtins、DebugProbesKt.bin、
    // okhttp publicsuffix 表全部重新混了进来。注意不排 META-INF/LICENSE* 的通配（合规理由，见 AGENTS），
    // 只排 androidx 具体路径下的第三方 LICENSE 副本。
    packaging {
        resources {
            excludes += setOf(
                "/META-INF/{AL2.0,LGPL2.1}",
                "/META-INF/DEPENDENCIES",
                "/META-INF/versions/**",
                "/META-INF/androidx/**",
                "/META-INF/*.version",
                "kotlin_builtins",
                "kotlin/**/*.kotlin_builtins",
                "**/*.kotlin_builtins",
                "DebugProbesKt.bin",
                "okhttp3/internal/publicsuffix/NOTICE",
                "kotlin-tooling-metadata.json",
            )
        }
    }

    buildFeatures {
        buildConfig = true
        viewBinding = true
        // SIZE(2026-10-30)：Compose 彻底关闭 —— 全仓 0 个 @Composable，插件与依赖已一并移除
        compose = false
    }

    // 2026-09-23：工具链已升级 Kotlin 2.2.21 + compose 插件（org.jetbrains.kotlin.plugin.compose）。
    // 原 composeOptions{ kotlinCompilerExtensionVersion } 块已删除——Kotlin 2.x 的 Compose 编译由
    // 该插件统一管理，不再需要此字段（否则报 "this version of the Compose Compiler requires Kotlin"）。
    // 此红线改动经用户明确授权（"改规矩是死的人是活的敢"），对应 Operit 同款工具链。

    // ============================================================
    // 2026-10-30（2.5.3）用户拍板：**只发 arm64-v8a 单包**，不再考虑 32 位老机 / universal。
    //
    // 做法：关掉 ABI 拆分（splits），只用上面的 `ndk.abiFilters = ["arm64-v8a"]` 硬过滤。
    // 原因：AGP 不允许"ndk abiFilters"与"splits abi include"给出同一个单值
    //（Conflicting configuration : 'arm64-v8a' in ndk abiFilters cannot be present when splits abi filters are set），
    // 而单 ABI 时拆分本身也没有意义 —— 产物就一个 `app-release.apk`（内含 arm64 那一套 .so）。
    // 旧的 `-PabiSplits=false` 逃生口一并失效：现在永远单包，调试/发布同一份产物。
    // ============================================================
    splits {
        abi {
            isEnable = false
            reset()
            include("arm64-v8a")
            isUniversalApk = false
        }
    }
}

dependencies {
    // ponytail: 漏洞修复 P0——core library desugaring 依赖（配合 isCoreLibraryDesugaringEnabled）
    // SIZE(2026-11-17)：随 isCoreLibraryDesugaringEnabled=false 一并注释（重新启用时先恢复上面的开关）。
    // coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.4")

    // AndroidX Core & AppCompat
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")

    // SIZE(2026-10-30)：移除 gridlayout —— 代码/布局 0 引用（activity_song_detail 早已删除）

    // Material Design
    implementation("com.google.android.material:material:1.12.0")

    // RecyclerView
    implementation("androidx.recyclerview:recyclerview:1.3.2")

    // Fragment
    implementation("androidx.fragment:fragment-ktx:1.8.2")

    // Lifecycle (for lifecycleScope)
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.4")

    // Security — L6: 登录 Cookie/凭据加密存储（EncryptedSharedPreferences，API 23+）
    implementation("androidx.security:security-crypto:1.0.0")

    // Media & MediaSession
    implementation("androidx.media:media:1.7.0")

    // ponytail: 主播放引擎由 MediaPlayer 迁移到 media3 ExoPlayer——
    // 通过自定义 AudioProcessor 截取真实解码 PCM 喂给 PcmWaveformView（旧 MediaPlayer 不暴露 PCM 流）。
    implementation("androidx.media3:media3-exoplayer:1.4.1")
    // SIZE(2026-10-30)：media3-ui 移除 —— PlayerView/视频背景已随旧 UI 一起删除，0 引用
    // SIZE(2026-10-30)：tensorflow-lite 移除 —— 钢琴谱/AI 转录整个 piano/ 包已删，全仓 0 引用；
    // 它只贡献 libtensorflowlite_jni.so（arm64 单个 3.7MB），是 APK 最大的死重量。

    // J3: Baseline Profile——启动热路径 AOT 预编译（Android 7-12 需 profileinstaller 主动编译，
    // 13+ 安装时自动读取；规则在 app/src/main/baseline-prof.txt）
    implementation("androidx.profileinstaller:profileinstaller:1.3.1")

    // Room Database（2026-09-23：2.6.1 → 2.8.4。原因：2.6.1 的 KSP 处理器早于 Kotlin 2.1，
    // 处理 @Query 时遇到 void/Unit(V) 签名抛 `unexpected jvm signature V`；2.8.4 与 Kotlin 2.1.21/KSP 2.1.21-2.0.2
    // 兼容。minSdk 已抬到 23，满足 2.8.4 的 minSdk 约束。）
    implementation("androidx.room:room-runtime:2.8.4")
    implementation("androidx.room:room-ktx:2.8.4")
    ksp("androidx.room:room-compiler:2.8.4")

    // Retrofit + OkHttp
    implementation("com.squareup.retrofit2:retrofit:2.11.0")
    implementation("com.squareup.retrofit2:converter-gson:2.11.0")
    implementation("com.squareup.retrofit2:converter-scalars:2.11.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.squareup.okhttp3:logging-interceptor:4.12.0")

    // Gson
    implementation("com.google.code.gson:gson:2.11.0")

    // ponytail: ACRCloud 官方 Android SDK（本地 jar + JNI so；官方仓库 ACRCloudUniversalSDK 分发，非 Maven）。
    // 用其原生指纹提取取代手写 HMAC-HTTP 上传裸音频——原生特征的抗噪能力明显更强，
    // 环境音乐识别更准。access_secret 仍打进 APK，release 靠 R8 加固（见 proguard-rules.pro 的 keep）。
    implementation(files("libs/acrcloud-universal-sdk-1.3.33.jar"))

    // Glide（K5: 移除 ksp compiler + 删除 glide/MelodyFlowGlideModule.kt——项目零 @GlideModule/@GlideExtension 注解、
    // 零 GlideApp 生成 API 使用，编译器纯空转；未来若需自定义 Glide 模块再加回 compiler + 模块）
    implementation("com.github.bumptech.glide:glide:4.16.0")

    // SIZE(2026-10-30)：coil-compose / liquid 移除 —— AppBackgroundLayer 已不存在，全仓 0 引用

    // SIZE(2026-10-30)：palette 移除 —— galaxy/lyricStage 取色随旧播放页删除，0 引用

    // 物理弹簧（View 侧统一弹簧通道）。Compose animation-core 已传递引入 1.0.0，
    // 此处显式声明，避免"靠传递依赖编译"的脆弱性（构建离线可用，缓存中已有该 artifact）。
    implementation("androidx.dynamicanimation:dynamicanimation:1.0.0")



    // Kotlin Coroutines
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")

    // ============================================================
    // SIZE(2026-10-30 · 2.5.3)：一批"0 引用"依赖整批删除（用户要求 arm64 单包 + 压到 10MB 以内）
    //
    // 删掉的每一个都先全仓核过引用数（kt/java/xml 里都是 0，只有 credits 文案还提到名字）：
    //   · Compose 全家桶（plugin + buildFeatures.compose + BOM/ui/foundation/material3/activity-compose/
    //     navigation-compose/lifecycle-*-compose/ui-tooling/ui-test-manifest）—— 全仓 0 个 @Composable
    //   · io.github.kyant0:backdrop —— GlassBackdrop 已删，0 引用
    //   · androidx.work:work-runtime-ktx —— WorkManager 0 引用（只剩 credits 文案）
    //   · org.nanohttpd:nanohttpd(-websocket) —— 一起听歌 nanohttpd 服务端已删
    //   · com.github.netless-io:quickjs-android —— 落雪插件运行时已删；只贡献 libquickjs-android.so（1.0MB）
    //   · org.tensorflow:tensorflow-lite / media3-ui / gridlayout / viewpager2 / swiperefreshlayout /
    //     coil-compose / liquid / palette / LyricViewX / TarsosDSP / glide-transformations（见上方各处）
    // 这些库在 release 里本来就被 R8 裁掉 Java 侧代码，但 **.so 不会被裁**（tflite 3.7MB + quickjs 1.0MB），
    // 所以删依赖是这一轮体积收益的主要来源。
    // ============================================================

    // Supabase Realtime — 一起听歌异地连接（OkHttp WebSocket 直连 Phoenix Channel 协议，零额外依赖）
    // 不引入 Supabase SDK，用现有 OkHttp WebSocket 实现，避免 Ktor 传递依赖

    // Supabase Realtime — 一起听歌异地连接（OkHttp WebSocket 直连 Phoenix Channel 协议，零额外依赖）
    // 不引入 Supabase SDK，用现有 OkHttp WebSocket 实现，避免 Ktor 传递依赖

    // Test dependencies
    // mockito 5.x 默认 inline mock maker，支持 final 类 + suspend + JDK 21
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.mockito:mockito-core:5.11.0")
    testImplementation("org.mockito.kotlin:mockito-kotlin:5.4.0")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")

    // J3: Baseline Profile 生成。
    // 主链路：:baselineprofile 模块（generateBaselineProfile 任务）；当前基线用手写
    // app/src/main/baseline-prof.txt（AGP 编译进 release APK）。androidTest 路径为备用生成器。
    androidTestImplementation("androidx.benchmark:benchmark-macro-junit4:1.4.1")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.3.0")

    // J3: Baseline Profile 模块关联（其生成产物参与打包；版本 1.4.1 与 benchmark 匹配）
    baselineProfile(project(":baselineprofile"))
}

detekt {
    config.setFrom(rootProject.files("config/detekt/detekt.yml"))
    buildUponDefaultConfig = true
    parallel = true
    val baselineFile = file("$projectDir/detekt-baseline.xml")
    if (baselineFile.exists()) {
        baseline = baselineFile
    }
}

tasks.withType<io.gitlab.arturbosch.detekt.Detekt>().configureEach {
    reports {
        html.required.set(true)
        xml.required.set(false)
        txt.required.set(false)
        sarif.required.set(false)
    }
}

// ponytail: L3 — 导出 Room schema 到 app/schemas，消除 'schema export directory is not provided' 警告，
// 并为后续数据库迁移提供 schema 参考（配合 MusicDatabase 的 exportSchema = true）
ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}
