# 第 23 轮收尾报告 · 全量验证 + 待办清零盘点 + D3 评估

> 授权来源：用户回复「继续」→ 并行会话已推进至第 21 轮实现（J4+F3+D1+E1+G2+G4+G5 七项落地），剩余待办仅 R7/M4/D3。本轮做 **trust-but-verify 验证 + 收尾盘点**。

## 1. 全量验证（✅ 全部通过）

| 项 | 结果 |
|----|------|
| `assembleDebug` | ✅ BUILD SUCCESSFUL（并行会话构建后全 UP-TO-DATE，无编译问题） |
| `testDebugUnitTest` | ✅ 13 tests 0 失败（含 G1 yrc 解析 5 用例等） |
| 真机启动冒烟（120332d0 / Android 15） | ✅ 重装最新 debug 包 → Splash → MainActivity 前台，logcat 无 FATAL |

## 2. 并行第 21 轮七项成果静态核实（✅ 接入完整）

| 项 | 内容 | 核实点 |
|----|------|--------|
| **G2** 悬浮歌词 | `LyricOverlayService`（TYPE_APPLICATION_OVERLAY + 500ms tick）+ 设置页开关（`SettingsActivity:578-604`，SYSTEM_ALERT_WINDOW 授权引导） | ✓ service 定义 + 开关接线 |
| **G4** 脱机模式 | `MusicService.isOfflineModeEnabled` + `playCurrentWithSource` 脱机分支（`:822`） | ✓ 开关 + 分支 |
| **G5** B站音源 | `BiliApi`（search/type + playurl fnval=16）+ `MusicSource.BILI` 四处接入（search `:556` / url `:691` / charts `:1781` / 跨源回退 NETEASE `:67`） | ✓ 四接入点 |
| **D1** 架构拆分 | `LibraryRepository`（收藏+历史集群），MusicRepository 同名方法委托，字段零残留 | ✓（编译通过即验证） |
| **E1** MediaBrowser | `onLoadChildren` 媒体树（root→队列→带封面 MediaItem） | ✓ 编译通过 |
| **J4/F3** | 首页首帧 post{} 延迟 / 歌词链路核实 | ✓ 编译通过 |

## 3. 待办池盘点（基本清零）

- ✅ 已实现：M/L/K/H/A/C/R/F/J/G 全系列、D1/E1、G0-G5、B1
- 剩余三项均为「非代码实现」性质：
  - **R7 · 拆提交**（需用户确认）：工作树 63 项未提交改动（41 修改 + 22 新增），建议按逻辑分组 commit。**本轮未动 git 历史**（属仓库操作，需明确授权）。建议分组：歌词链路 / 音乐源接入（BiliApi）/ 权限与安全（SecurePrefs）/ 性能资源 / 架构拆分（LibraryRepository）/ 构建配置（baseline profile）/ 数据库迁移（v15）
  - **M4 · 仅登记**：goAsync 已核实非问题
  - **D3 · 仅评估**：见下

## 4. D3 · Media3 迁移评估（仅评估，不动手）

| 维度 | 评估 |
|------|------|
| 现状 | `android.media.MediaPlayer` + 自建 `MusicService`（前台服务 + MediaSessionCompat + 1s Handler 循环 + playbackVersion 版本戳防竞态） |
| Media3 收益 | ① ExoPlayer 流式缓冲/自适应码率更强（在线流为主场景）；② MediaSessionService 框架化（通知/媒体按钮/回调生命周期官方最佳实践）；③ 队列/合并媒体源内置；④ 音频焦点/唤醒锁官方处理 |
| 迁移成本 | **高**：MusicService ~1500 行自建状态机（playbackVersion/isPlayerPrepared/lastKnownPosition/跨源解析/preload/缓存/听歌统计钩子）全部要重映射；ListenTogether 依赖 currentPosition 语义；歌词逐字/进度对齐依赖 MediaPlayer.currentPosition；覆盖测试面大 |
| 风险 | 播放链路是项目核心，迁移期间回归面 = 全部播放功能；并行开发中不宜大重构 |
| 结论 | **暂不迁移**。建议：若未来遇到在线流断流/缓冲不足（当前 J2 唤醒锁已缓解），再专项评估；当前架构对 540p 视频背景、逐字歌词、跨源解析的定制耦合过深，Media3 收益 < 迁移成本 |

## 5. 真机状态与建议

- 设备 120332d0：装有含全部最新改动（并行七项）的 debug 包，可继续功能回归。
- 下轮建议（按优先）：
  1. **真机验证 G5/G2/G4**（编译通过 ≠ 可用：B站源风控 -412 需实测、悬浮歌词 SYSTEM_ALERT_WINDOW 授权链、脱机模式无缓存跳过逻辑）；
  2. **R7 拆提交**（若用户授权）；
  3. 若继续「换角度」：剩余未审计维度为 **深色模式/字体缩放适配、多语言与文案一致性、无障碍与大字体、错误处理与用户可见反馈质量**。
