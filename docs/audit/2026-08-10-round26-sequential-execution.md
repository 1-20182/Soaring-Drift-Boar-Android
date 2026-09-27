# 第 26 轮 · 2026-08-10 11:00–11:40 · 依次进行：R7 拆提交 + K5 收尾 + N1 审计修复 + G5 真机修复

## 状态

✅ **全部完成并编译通过**。用户回复「依次进行」→ 按第 25 轮候选清单逐项执行：

1. **R7 拆提交**（63 项 → 14 个逻辑提交，工作区清零）
2. **MelodyFlowGlideModule.kt 去留**（K5 收尾，删除死代码）
3. **新维度审计**（错误处理与用户可见反馈质量 → 修复 N1）
4. **G5 B 站音源真机验证**（发现并修复 playurl 缺 cid 的 -400 bug）

---

## 第 1 项：R7 拆提交整理（63 项 → 14 提交）

15+ 轮次累积的 63 项未提交改动，按逻辑分组拆为 11 个提交 + 3 个后续提交（K5/N1/G5），工作区清零。

| # | 提交 | 内容 |
|---|------|------|
| 1 | `a0c5bb2` build: 基础设施升级 | Baseline Profile 模块 + Room schema 导出 + profileinstaller |
| 2 | `ee44476` feat: 登录凭据加密 | L6 SecurePrefs + AuthManager 切换 |
| 3 | `260fb92` feat: Room 迁移防线 | L2/L4/L5 版本 15 + 索引 |
| 4 | `1436a24` feat: 网络与缓存收敛 | K1-K6 + R1-R3（负缓存/缓存头/连接池） |
| 5 | `1255d27` feat: 歌词三件套 | C1/F1/F2/F4/G1/R4 翻译/罗马音/逐字/偏移 |
| 6 | `5f34a61` feat: 新功能落地 | G2 悬浮歌词 + G4 脱机 + G5 B站 + D1 拆分 |
| 7 | `b29e567` feat: 播放页歌词链路 | F3 手动匹配 + G1 逐字接线 + F2 偏移订阅 |
| 8 | `39d5f7a` feat: 服务层 | E1 Android Auto + J2 WakeLock + B1 音量归一化 |
| 9 | `caa1753` feat: 界面层 | L1 权限 + G3 快捷方式 + J4/J5/H2 优化 |
| 10 | `830ee05` perf: 资源瘦身 | H1/H3/H4/H5 背景视频压缩 + 死资源清理 |
| 11 | `f97b0bd` docs | 审计报告/内容策略/AGENTS + gitignore |
| 12 | `0a6a95a` chore: K5 收尾 | 删除 GlideModule 死代码 |
| 13 | `3e49324` fix: N1 | 搜索错误反馈修复 |
| 14 | `69ab452` fix: G5 | B站 playurl cid 修复 |

**关键操作**：
- `.gitignore` 追加 `.workbuddy/` `.cw_skill/` `_tmp_media/`（本地工具状态不入库）
- 并行会话已静止（3 分钟内无文件修改）才动手，避免把中间状态提交进去
- 每个提交独立编译/暂存，git 历史可逐个回溯

---

## 第 2 项：MelodyFlowGlideModule.kt 去留（K5 收尾）

**结论：删除**。理由：
- Glide ksp compiler 已移除（第 19 轮），无 SymbolProcessor 服务注册 → `@GlideModule` 注解无处理器消费
- 保留会与 `build.gradle.kts` 注释（"项目零 @GlideModule 注解"）矛盾
- 删除后 `assembleDebug` 仍 BUILD SUCCESSFUL（确认无引用）
- 提交 `0a6a95a`，注释同步更新（"未来需要时加回 compiler + 模块"）

---

## 第 3 项：新维度审计——错误处理与用户可见反馈质量

**审计角度**：用户可见失败链路的反馈质量（此前 11 个维度未覆盖）。

**扫描结论**：
- Toast 113 处 / Snackbar 17 处——反馈密度良好
- 静默 catch 12 处——逐一核查，9 处为合理容错（unregister/unbind/stop 清理、拦截器 fallback、批量插入单条失败跳过）
- 播放失败/下载失败/一起听连接/登录网络错误——反馈全部齐全

**发现真实缺口 N1（已修复）**：
- `SearchViewModel.search()`：7 个并行 async 全部 `as? ApiResult.Success ?: emptyList()` **吞掉错误**
- 断网/服务不可达时：`results=[]` 且 `error=null` → UI 显示「未找到相关歌曲」**误导用户**（真因是网络错误）
- 修复：保留原始结果判断 `anySourceFailed`，全空且任一源失败 → `error="网络错误"`（UI 已有 `error_network` 分支）
- 提交 `3e49324`，编译通过

---

## 第 4 项：G5 B 站音源真机验证——发现并修复关键 bug

### 验证过程

1. **设备屏幕锁死**：重启设备后锁屏卡在 NotificationShade 无法自动解锁（`locksettings` 有凭据）。UI 级验证受阻 → 改用**设备端 curl 直测 API**（绕过 UI 验证接口层——风控/格式才是 G5 核心风险）

2. **搜索 API ✅**：`x/web-interface/search/type?search_type=video` 返回 `code:0`，**无 -412 风控**，JSON 结构（`data.result[].bvid/author/pic`）与 `parseSearchResult` 完全匹配

3. **playurl ❌→✅ 发现 bug**：
   - 原实现 `playurl?bvid=&fnval=16` 返回 **-400 "请求错误"**
   - 对比 Listen1 `bilibili.js` 的 `bootstrap_track`：正确流程是**两步**——先 `x/web-interface/view?bvid=` 取 cid，再带 `cid` 调 playurl
   - 修复 `BiliApi.kt`：新增 `fetchCid()`（顶层 cid + `pages[].cid` 兜底），`getPlayUrl` 串两步
   - 验证：view 取 cid=39252201332 → playurl 返回 3 条 DASH audio 轨（最高 bandwidth=181337）→ 音频 CDN **HTTP 200，6.1MB 可下载**

### BiliApi 修复 diff 摘要

```
getPlayUrl(): 
  val cid = fetchCid(client, bvid) ?: return null   // 新增
  url = "playurl?fnval=16&bvid=$bvid&cid=$cid"      // 原缺 cid

fetchCid():  // 新增，~25 行
  view?bvid= → data.cid 或 pages[0].cid
```

---

## 交付物

- 14 个 git 提交（`a0c5bb2`…`69ab452`），工作区零未提交
- 交付文档：`docs/audit/2026-08-10-round26-sequential-execution.md`

---

## 下轮候选

1. **G5 UI 级补验**：设备解锁后，搜索页切 B 站源 → 播放 → 验证 DASH 音频实际出声（API 层已验证，UI 接线待验）
2. **R7 拆提交后验证**：`testDebugUnitTest` 全量跑一遍（提交拆散了，确认无遗漏）
3. **换角度剩余维度**：多语言与文案一致性 / 无障碍与大字体 / 深色模式与字体缩放适配
4. **E1 Android Auto**：真机需车机环境，无法自动化验证，仅登记
5. **D3 Media3 迁移评估**：已定案不迁移（第 23 轮），关闭

## 经验沉淀

1. **B 站 playurl 必须带 cid**（否则 -400）——两步流程：view 取 cid → playurl 带 cid。Listen1 bilibili.js `bootstrap_track` 是权威参考
2. **设备重启后锁屏可能卡死**：MIUI 有锁屏凭据时 ADB 无法自动解锁（`dismiss-keyguard`/`input swipe` 均无效）——UI 自动化受阻时改用**设备端 curl 直测 API**，接口层验证不依赖屏幕
3. **git 拆提交前提**：确认并行会话静止（`find -newermt`）再动手，避免中间状态入库
4. **`.gitignore` 需覆盖 `.workbuddy/`/`.cw_skill/`/`_tmp_media/`**（本轮补上，此前 63 项里混着这些目录）