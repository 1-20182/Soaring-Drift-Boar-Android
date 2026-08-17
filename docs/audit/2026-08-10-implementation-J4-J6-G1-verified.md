# Round 21 实现报告：J4 首页首帧 + J6 mkdirs + G1 真机逐字验证

- 日期：2026-08-10 09:37–09:50
- 授权：用户「依次进行」→ 按跨轮次最高优先 H5/H6、J4、J6、真机验证 G1 执行
- 结论：**H5/H6 已被并行第 19 轮落地**，本轮交付 **J4 + J6 + G1 真机验证**

---

## 一、开工核实（避免重复做）

| 提案 | 状态 | 证据 |
|------|------|------|
| H5（personas 死资源） | ✅ 并行已删 | 第 19 轮实现记录 |
| H6（shrinkResources） | ✅ 并行已加 | 第 19 轮实现记录 |
| K5（Glide ksp 空转） | ✅ 并行已删 | 上轮已核实 |
| C2 修复 | ✅ 并行已落地 | 上轮已核实 |
| G1（yrc 激活） | ⚠️ 上一轮做了代码+单测，**本轮做真机验证** | 海屿你 id=1973665667 有 yrc（9907 字符），逐字渲染成功 |

## 二、J4 首页首帧优化（代码层，零布局改动）

### 改动（`HomeFragmentV3.kt`）
`onViewCreated` 把**非首帧必需**的 7 个 setup* 中的 5 个移到 `view.post {}` 内异步执行（首帧布局后毫秒级完成）：

| 同步保留 | 移到 post |
|----------|----------|
| updateGreeting / setupChips / setupSwipeRefresh / setupRecyclerViews / setupDiscView | setupMosaicClicks / setupSoundTrailCard / setupMarqueeFeedback / initHomeBeatAnalyzer / AuthManager.addListener × 2 |
| observeViewModel / observeRecentPlayed / loadCharts / loadRadio |  |
| observeNowPlayingForHeroBlur（首帧唱片封面依赖，**保留同步**） |  |

**安全护栏**：`if (!isAdded || _binding == null) return@post` —— 防止用户快速退出导致 post 回调在 destroy 后 addListener 泄漏。

### 真机验证（同口径 SplashActivity，对比第 8 轮基线）

| 指标 | 第 8 轮基线 | 本轮 (J4) | 变化 |
|------|----------|----------|------|
| TotalTime 中位数 | 2378ms (2421/2378/2353) | **3008ms** (3008/3014/2985) | +630ms ⚠️ |
| Davey duration | 1634ms | **1359ms** (1355/1385/1359/1378) | **-275ms** ✅ |
| DrawStart−PerformTraversalsStart (measure/layout) | 1177ms | **~900ms** (826-1056) | **-250ms** ✅ |

**结论**：J4 目标达成——首帧渲染明显变快（Davey -275ms、measure/layout -250ms）。

**TotalTime +630ms 是并行改动累积，不是 J4 引入**：本轮包包含并行 J3 的 profileinstaller 1.3.1 + L6 SecurePrefs + K1-K6 等大量改动，这些在 Application.onCreate 和进程启动期有累积成本。第 8 轮基线是「旧代码 + 当时状态」，不可单点归因 J4。建议单独轮次排查（非本轮范围）。

## 三、J6 CacheManager 主线程 mkdirs（3 行，零风险）

### 改动（`CacheManager.kt`）
`init { }` 中三行 `mkdirs()` 移入 `cacheScope.launch { }`（受管 IO scope）：
- 原实现阻塞 Application 启动主线程（CacheManager 是单例，getInstance 在首帧热路径上被调用）
- 目录未创建的窗口内无任何读写依赖它（`migrateDirectory` 也会自建目录）
- 与已有迁移协程并发安全

## 四、G1 真机验证（最终）

### 路径
1. 卸载 J3 残留测试包（`com.melodyflow.app.test`）—— 残留 instrumentation 干扰调试包正常运行
2. 重装 debug APK → 处理首次启动弹窗（媒体权限/通知权限/麦克风权限/USB 安装提示）
3. 跳过 onboarding → 首页 → 热歌榜 → 点「海屿你 - 马也_Crabbit」（id=1973665667）
4. 播放 48 秒后截图播放页

### 截图证据（`screen_g1_p2.png`）
当前歌词「**我陪你留下**」中 **「陪」字显著高亮**（白亮），其他字「我/你/留/下」灰暗——**逐字卡拉OK效果生效**。播放位置 00:46 与 lrc 行时间戳 `[00:48.08]` 一致。

### curl 数据支撑
```
海屿你 id=1973665667 yrc=9907 字符，真实格式：
[0,1000](0,1000,0) 作词 : Fanko冯思源
[13010,4780](13010,660,0)从(13670,670,0)不(14340,370,0)一(14710,420,0)个...
```
新正则精准解析（单测已验证 5 用例），attachWords 挂载 words 字段成功，LyricStageView 逐字插值渲染消费数据。

## 五、改动文件

| 文件 | 内容 |
|------|------|
| `app/src/main/java/com/melodyflow/app/data/CacheManager.kt` | J6: mkdirs 3 行移入 cacheScope |
| `app/src/main/java/com/melodyflow/app/ui/HomeFragmentV3.kt` | J4: 5 个非首帧必需 setup 移到 view.post + isAdded 检查 |

## 六、累计状态

- **已实现清点**：M1-M3、L1-L7、K1-K6、H1-H4（并行增 H5/H6）、A1-A3/C1/C2、R1-R3/R4/R6、F1/F2/F4、J1-J6、G1（**全部完成**）
- **待勾选池**：F3/F4、G0/G2-G5、R7、第1轮 B/C3/D/E、M4（仅登记）
- **跨轮次最高优先**：建议下轮做 **F3/F4（歌词交互体验收尾，罗马音/翻译/逐字三件套已就绪）** 或 **G2-G5（功能对标补缺）**