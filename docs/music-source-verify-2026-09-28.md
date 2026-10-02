# 音源可用性验证报告（2026-09-28）

> 对象：用户提供的一份 MusicFree / 洛雪音乐社区音源清单（订阅源 + 单插件）。
> 判定标准（用户给定）：一般验证 = 请求 VIP 歌曲；**严苛验证 = 请求【今天不是明天 — 兰音，电音联盟】**。
> 结论一句话：**清单里的"订阅地址"多数还活着，但里面的"插件"成片取不到链——根因是它们共用的取链网关 `lxmusicapi.onrender.com` 已被停服（503 Service Suspended）。**

---

## 0. 结论速览

| 维度 | 结果 |
|---|---|
| 订阅清单地址 | 6 个中 **5 个存活**（返回合法 JSON，共 69 条插件条目），1 个 403 |
| 单插件 JS 地址 | **成片塌方**：只有 maotoumao 官方库、kevinr/tvbox、GuGuMur、ThomasBy2025 四路能取到真 JS |
| 严苛验证（今天不是明天·兰音） | **仅 bilibili 源真正取到可播放音频流**（206 + 4096B 真实媒资） |
| 其余源取链 | **全灭**，统一 503 / 无直链 |
| 致命根因 | 取链网关 `https://lxmusicapi.onrender.com` → `503 Service Suspended`（Render 免费主机服务已停用） |
| 对本 App | ① 这批是 **MusicFree 格式**，本 App 运行时 `require` 返回空对象 → **格式层面不兼容**；② App 内置市场的「Huibq」洛雪源**同源污染**，现在同样取不到链 |

---

## 1. 验证方法（可复现）

- **执行环境**：Node 22（managed）+ 真实 npm 依赖 `axios / crypto-js / qs / big-integer / dayjs / cheerio / he`，与 MusicFree 沙箱提供的全局一致。
- **判定链路**：`require(plugin)` → `search(曲名 歌手, 1, "music")` → 取最佳匹配 → `getMediaSource(item, quality)`（回退 `getMusicUrl`）→ 对拿到的直链发 `Range: bytes=0-4095` 实测，校验 **HTTP 码 + content-type + 前 4 字节 magic**。
- **脚本**：`.workbuddy/tmp/srccheck/verify.js`（插件验证台）、`gw.js`（通用 HTTP 探测）。
- **环境注记**：本机 `curl` 撞 Windows TLS 吊销检查离线（`CRYPT_E_REVOCATION_OFFLINE`），一切探测改走 Node undici，结论不受影响。

判据说明：只有 **HTTP 200/206 + 返回真实媒体字节**（而非 HTML 错误页）才算"可用"。

---

## 2. 订阅清单地址核验

| # | 名称 | 地址 | 状态 |
|---|---|---|---|
| 1 | MusicFree 官方插件库 | `gitee.com/maotoumao/MusicFreePlugins/raw/master/plugins.json` | ✅ 200 · 合法 JSON · 12 条 |
| 2 | keep-alive 综合订阅 | `fastly.jsdelivr.net/gh/Huibq/keep-alive/Music_Free/myPlugins.json` | ✅ 200 · 合法 JSON · 5 条（均指向 jsdelivr 的 .js） |
| 3 | 综合订阅源三 | `musicfreepluginshub.2020818.xyz/plugins.json` | ✅ 200 · 合法 JSON · **35 条**（混装多仓库） |
| 4 | 综合订阅源四 | `gitlab.com/acoolbook/musicfree/-/raw/main/music.json` | ✅ 200 · 合法 JSON · 11 条（**全部指向 adad23u，见 §3❌**） |
| 5 | 长青 / 元力聚合 | `13413.kstore.space/musicfree.json` | ✅ 200 · 合法 JSON · 6 条（haitangw×5 + maotoumao bilibili） |
| 6 | 个人自用订阅源 | `gitee.com/sinmite/source/raw/master/musicfree/synthesis.json` | ❌ **403 `["Access denied", 4]`** |

> 订阅 JSON 本身存活 ≠ 里面的插件可用。4 号整包指向已失效的 adad23u，5 号整包指向 418 的 haitangw。

---

## 3. 单插件地址核验

| 名称 | 地址 | 状态 |
|---|---|---|
| keep-alive 五源（清单原域名 `raw.niuma666bet.buzz`） | `.../xiaoyun.js` `xiaoqiu.js` `xiaogou.js` `xiaowo.js` `xiaomi.js` | ❌ **域名已废**（502 / 410 / DNS 连接失败） |
| 同五源（jsdelivr 镜像） | `fastly.jsdelivr.net/gh/Huibq/keep-alive/Music_Free/*.js` | ✅ 200 · 真 JS（16–26 KB） |
| maotoumao 官方 bilibili | `gitee.com/maotoumao/MusicFreePlugins/raw/v0.1/dist/bilibili/index.js` | ✅ 200 · 真 JS（20 KB） |
| adad23u 五源（qq/kuwo/migu/bilibili/5sing…） | `adad23u.appinstall.life/dist/*/index.js` | ❌ **反爬挑战页**（`Loading...` + `window.location.replace(...?ch=1&js=...)`），非插件 |
| gitee rayc n120 netease | `gitee.com/raycn120/musicfree/raw/master/netease.js` | ❌ **423 仓库已被封禁** |
| kevinr / tvbox 系列 | `gitee.com/kevinr/tvbox/raw/master/musicfree/plugins/*.js` | ✅ 200 · 真 JS（12–29 KB） |
| haitangw `cqapi` 五源 | `music.haitangw.net/cqapi/*.js` | ❌ **418 空响应**（反爬） |
| ThomasBy2025 wy.js | `raw.githubusercontent.com/.../plugins/wy.js` | ⚠️ 直连不通；走 `gh-proxy.com` ✅ 200 · 真 JS（23 KB） |

---

## 4. 严苛验证实测（真取链）

| 插件 | search 严苛曲 | 取链结果 | 实测直链 |
|---|---|---|---|
| **bilibili**（maotoumao 官方） | ✅ 20 条，**精确命中**「尽情享受吧！因为『今天不是明天』✨【兰音原创曲】」— 兰音Reine | ✅ 拿到直链 | `upos-sz-mirrorcos.bilivideo.com` → **206 · application/octet-stream · 4096 B · magic `00000024`** ✅ **真实媒资** |
| 小秋音乐 / QQ（keep-alive） | ✅ 14 条，精确命中「今天不是明天 (feat. 兰音Reine)」 | ❌ `503` | 目标 URL：`lxmusicapi.onrender.com/url/tx/003IUdpN2DrWrb/{quality}` |
| 小芸音乐 / 网易（keep-alive） | ✅ 4 条 | ❌ `503` | 同上网关 |
| 酷狗（kevinr） | ⚠️ 仅 1 条「晴天 (Live)」 | ❌ 无直链 | search 走 `mobilecdn.kugou.com` ✅；取链 `wwwapi.kugou.com/yy/index.php` 连调 3 次均空 |

**对照（VIP 曲《晴天》周杰伦）**：bilibili 源同样取到 `206 + 4096 B` 真实媒资；酷狗源取链仍空。

> 注意 bilibili 源的本质：它返回的是 **B 站 UGC 视频的音轨**（`upos/mcdn.bilivideo`，需带 `Referer: https://www.bilibili.com/` 否则 403）。所以"能放 VIP 歌"是靠 UP 主上传版本，不是版权曲库。

---

## 5. 根因：共享取链网关 onrender 已停服

```
GET https://lxmusicapi.onrender.com/                     → 503
GET https://lxmusicapi.onrender.com/url/tx/<id>/320k     → 503
响应体：<title>Service Suspended</title> ... This service has been suspended
```

**波及面**（对插件 JS 做主机扫描得出，凡出现该主机的插件取链必挂）：

- keep-alive 五源：`ha_xy`(小芸/网易)、`ha_xq`(小秋/QQ)、`ha_xw`(小蜗/酷我)、`ha_xg`(小枸/酷狗)、`ha_xm`(小蜜/咪咕)
- kevinr/tvbox 同系列：`kr_xy`、`kr_xq`、`kr_xg`、`kr_xm`、`kr_xw`
- **pdone 洛雪版 Huibq**：`pdone/lx-music-source/huibq/latest.js` 里写着 `const API_URL = 'https://lxmusicapi.onrender.com'`

**不依赖该网关的**：`mt_bili`（只用 B 站官方 API）、`kr_kugou`（酷狗官方 `wwwapi`）、`gg_radio`（网易电台）。

> 一句话：**这是"一个免费网关挂掉，整片生态取链全灭"的单点故障**，不是各个源各自失效。

---

## 6. 对本 App 的结论与处置建议

1. **格式层面就不兼容**（维持既有结论）
   这批是 MusicFree 格式，插件里 `require("axios")` / `require("crypto-js")`。而本 App 运行时把 `require` 实现为**返回空对象**（`LxJsRuntimePlugin.kt:175`）→ `axios.default` 为 `undefined` → 即便源活着也必崩。
   与 `LxPluginManager.kt:151-159` 的注释（"MusicFree 格式，我们引擎不兼容，故不接入"）完全一致。

2. **⚠️ 建议处置：App 内置市场里的「Huibq」源已名存实亡**
   `LxPluginManager.FALLBACK_PLUGINS` 里的 `Huibq`（`pdone/lx-music-source/huibq/latest.js`）同样把取链指向 `lxmusicapi.onrender.com` → **该源现在搜得到歌、但放不出来**。
   可选动作：下架 / 降权 / 在 UI 上标注"该源取链服务已停用"（符合项目"实事求是"口径）。

3. **实测唯一能出声的**：**bilibili（maotoumao 官方）** —— 建议作为兜底源保留。

4. **本清单中"整体不建议"的**：`adad23u`（反爬）、`haitangw`（418）、`raw.niuma666bet.buzz`（域名废）、`gitee/raycn120`（仓库封）、`gitee/sinmite`（403）。

---

## 7. 复现步骤

```bash
cd .workbuddy/tmp/srccheck
# 依赖（Node 22）
npm i axios crypto-js qs big-integer dayjs cheerio he
# 单插件严苛验证：<插件.js> [曲名] [歌手]
node verify.js ha_xq.js 今天不是明天 兰音
# 通用 HTTP 探测（绕开本机 curl 的 TLS 吊销问题）
node gw.js "https://lxmusicapi.onrender.com/"
```

*本报告全部结论均来自实测；未标注"实测"的推断已在文中显式说明。*

---

# 8. 收口落地（v2.0.31 / 2026-09-28 晚）

上面第 1–7 节是**可用性考古**。本节是据此做出的**代码收口与真机验证**。

## 8.1 落雪（LX）插件：真机确证不可用 → 整块删除

**决定性实验（真机注入法）**：`run-as` 注入一个**标准 LX v2 最小插件**（只注册 `lx.on(EVENT_NAMES.request, ...)`）+ 写 `lx_plugins` prefs 置为已启用 → 冷启动抓日志：

```
LxPluginMgr: 已恢复插件注册: [T1v2(开)]
PluginManager: 插件自检通过: [netease:网易云音乐, tencent:QQ音乐, t1:T1v2]
LxPluginMgr: JS 插件运行时自检通过
LxPluginMgr: DIAG 插件=T1v2 id=t1 rows=0 err=null      ← 关键
```

`rows=0 err=null` = **取不到任何结果且不报错**（静默失效）。

**双根因**：
1. 本栈取处理器用 `__lxHandlers['search']` / `['getMusicUrl']`；真实 LX v2 插件只注册**单一** `__lxHandlers['request']`（靠 `action` 字段区分）→ 键名不匹配。
2. 更深一层：LX 插件本质是**多平台适配器**（一插件声明 netease/qq/kw 多个平台），而本 App 是**单源模型** → 模型层不匹配，非补 glue 可修。

**附带**：搜索入口从未接入主链路（`plugin.search` 无消费者），整条链本就是断的。

**处置**：删除 `LxPluginManager.kt` / `LxJsRuntimePlugin.kt` / `LxPluginManagerDialog.kt` + 音源页入口 + `MusicService` 的 `PluginRegistry.byId` 分发分支。保留 `MusicPlugin` / `PluginRegistry` / `MetingPlugin`（内置源封装契约层）。

## 8.2 关闭酷我

`kuwo` 移出 `UNSEALED_USABLE` → 不再出现于源选择器 / 聚合搜索 / 跨源回退 / 连通性探测。`KuWoApi` 直连保留仅供**历史歌**兜底，失败直接 `return null`（不再白等 `meting=kuwo`）。

> 实测酷我 antiserver **仍可用**（`206 audio/mpeg magic=fffb90`），但尊重用户"经常回退报错"口径关闭。

## 8.3 齐杰链路核实（《大象的葬礼》徐佳莹）

| 链路 | 结果 |
|---|---|
| 网易 ① 官方直连 | `200` 但 `url:null, code:-110`（VIP 拿不到）|
| 网易 ② 163api 镜像 | **`521` 整站挂**（`musicapi.qijieya.cn`）|
| 网易 ③ **齐杰 Meting** | **`206 audio/mpeg magic=49443304`** → `m801.music.126.net` ✅ **唯一可播** |
| QQ ① 直连 | `200` 但 `login_key:""`（匿名拿不到 VIP）|
| QQ ② 齐杰 Meting | `200 0B` ❌（徐佳莹原版）；71canto / DJ 阿若版 ✅ `206` |

**结论**：齐杰**不在首位**（网易首位=官方直连、QQ 首位=QQ 直连），但它是**网易 VIP 曲的唯一可播通道**。

## 8.4 链路优化

移除已死的 163api 层（`neteaseApi.getSongUrl`，每轮省 ~385ms）→ 网易链路变「官方直连 → 齐杰 Meting」。

## 8.5 真机端到端验证（设备 A `120332d0`，v2.0.31 / 31046）

| 验证项 | 结果 |
|---|---|
| 安装 + 冷启动 | `Success`，无 FATAL，无崩溃 |
| 落雪残留日志 | **彻底消失** ✅（`LxPluginMgr`/`DIAG 插件`/`JS 插件运行时` 全无） |
| `PluginManager` | `已注册内置插件: [netease, tencent]` ✅ |
| 音源管理页 | 只剩 7 行：网易云/QQ/自定义/汽水(插件开关)/酷狗/咪咕/B站 —— **酷我消失 ✅、落雪入口消失 ✅** |
| 搜索 chips | 聚合全部 / 网易云 / QQ / 酷狗 / 咪咕 / B站 —— **无酷我 ✅** |
| **播放《大象的葬礼》** | 经齐杰取链 → `https://m701.music.126.net/...mp3 (ct=audio/mpeg)` → 起播，进度 **00:05 / 04:53**（完整曲，非试听）✅ |

播放链路日志（截取）：
```
MusicService: Fetching song URLs for 2721767346, source=netease
okhttp: --> GET https://api.qijieya.cn/meting/?server=netease&type=url&id=2721767346
MusicRepo: resolvePlayableUrl: ... -> https://m701.music.126.net/...mp3 (ct=audio/mpeg)
MediaFocusControl: requestAudioFocus() ...
```

## 8.6 复现（本节新增脚本）

```bash
# LX v2 运行时离线模拟（判源侧能力 + 插件 v1/v2）
node <skill>/scripts/lxsim.js
# App 实际取链链路核实（网易官方/163api/齐杰 + QQ 直连/齐杰）
node <skill>/scripts/linkcheck.js
```
`lxsim` 与 `linkcheck` 已并入技能 `musicfree-source-verify/scripts/`。
