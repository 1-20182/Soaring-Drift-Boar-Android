# 第 20 轮实现报告：G0 + G3 + B1 + 真机冒烟

- 日期：2026-08-10
- 依据：第 6 轮 G0/G3、第 1 轮 B1
- 用户指令：「继续，不要停」
- 备注：本轮推荐项 H5/H6/J6 开工时已由并行会话实现（personas 副本已清、`isShrinkResources=true` 已加、mkdirs 已移 IO scope），故实际动工 G0 + G3 + B1，收尾做真机冒烟

---

## 一、G0 — LyricStyleManager 死代码清理（`LyricStyleManager.kt`，-8 行）

**问题**（第 6 轮审计）：`listeners` / `addListener` / `removeListener` / `notifyChanged` 全项目**零调用点**——强引用集合 + 内联 lambda 无法注销必泄漏 Activity + 非线程安全。实际样式传播走 `LyricFontDialog` 显式回调 → `PlayerActivity` 的 `applyStyle()`。

**修复**：删除 4 个成员 + `setScale`/`setFamily` 内的 `notifyChanged()` 调用。功能零变化（setScale/setFamily 持久化逻辑不变）。

## 二、G3 — 启动器静态快捷方式（3 个新文件/1 处逻辑）

**背景**：第 6 轮核实缺失（`shortcuts` 零命中）。MainActivity 已支持 `nav_to`/`search_query` extra（通知/小组件跳转在用），可复用。

**实施**：
1. `res/xml/shortcuts.xml`：3 个快捷方式——搜索音乐（ic_search）、我的收藏（ic_favorite）、播放历史（ic_history），图标全复用现有 vector，零新增资源
2. `AndroidManifest.xml`：MainActivity 加 `<meta-data android:name="android.app.shortcuts" android:resource="@xml/shortcuts"/>`（MainActivity 已 `exported=true`，可被启动器直达）
3. `MainActivity.kt`：`startPosition` when 加 `navTo == "library" -> 2` 分支（收藏/历史入口在「我的」页）

## 三、B1 — 音量归一化（`MusicService.kt`，~25 行）

**背景**（第 1 轮 B1）：多源聚合播放器典型痛点——不同音源码率/母带不同，切歌音量忽大忽小。

**实施**（温和版，中低风险）：
- 新增 `loudnessEnhancer` 字段 + `releaseLoudnessEnhancer()` 辅助函数
- `startPlayback` 创建 MediaPlayer 后：`LoudnessEnhancer(player.audioSessionId).apply { setTargetGain(300); setEnabled(true) }`——固定 +3dB 补偿（在线流响度普遍偏低），内部 limiter 防削波
- 3 处旧 player 释放点（onDestroy/切歌/停止）统一 `releaseLoudnessEnhancer()` 防 native 泄漏
- **局限与升级路径**：固定增益无法消除源间差异；后续可接响度分析（LoudnessAnalyzer）按曲动态设置 targetGain

## 四、真机冒烟（120332d0 / Android 15）

19 轮累计改动后的首次综合冒烟：

| 验证项 | 结果 |
|--------|------|
| 安装（35.5 MB debug APK） | ✅ Success |
| 启动至首页 | ✅ MainActivity 前台，无崩溃（crash buffer 空）、无 ANR |
| 首页渲染 | ✅ 歌单/电台/统计/星座入口全部加载 |
| 运行日志 | ✅ 零 error/exception（MusicRepo/PlayerActivity 无新增错误） |
| 搜索 tab 切换 | ✅ 正常进入搜索页（输入框 + 热门榜单） |
| 搜索 API | ✅ QQ 30 结果 + KuGou 30 结果（`Search album/artist failed` 为既有已知限制：Meting type=album/artist 无关键词搜索，AGENTS.md 已记录） |

## 五、验证

| 项 | 结果 |
|----|------|
| `assembleDebug`（G0+G3 后） | BUILD SUCCESSFUL in 7s |
| `assembleDebug`（+B1 后） | BUILD SUCCESSFUL in 45s |
| 真机冒烟 | 全过（见上） |

## 六、待办池更新

- **本轮完成**：G0 ✅、G3 ✅、B1 ✅（H5/H6/J6 已由并行会话实现）
- 剩余：J4（首页首帧重构，高风险）、F3（手动歌词匹配）、D1（MusicRepository 拆分 Phase 1）、G2（悬浮歌词）、G4（脱机模式）、G5（B站音源）、E1（Android Auto）、R7（拆提交，需用户确认 git 操作）、M4（仅登记）
- 跨轮次最高优先（下轮推荐）：**真机回归播放+歌词链路**（本轮仅冒烟到搜索；G1/C2 的歌词链路建议实机播放验证）· J4 需人工评估后单独开工
