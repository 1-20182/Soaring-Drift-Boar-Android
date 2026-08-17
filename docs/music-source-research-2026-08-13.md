# 免费公开音乐 API 调研报告（MelodyFlow 音源扩展候选）

- **日期**：2026-08-13
- **背景**：用户要求"找一下还有没有能用的免费公开 API"，并定下红线——**加入软件的每个 API 都必须能免费听；不接官方平台 SDK；只有登录那一块以官方为主**。
- **结论速览**：最值得加的是 **Audius（开放曲库，真正免费听）** 与 **网络电台 Radio Browser（62k 直播流，100% 免费听）**；B站音源 `BILI` 已在枚举且 G5 已接入，建议本轮一并真机验收；`QISHUI` 是未实现的死占位，建议清理。

---

## 一、本轮筛选红线

| 红线 | 含义 | 落地约束 |
|---|---|---|
| 免费听 | 返回**真实可播放音频**，不是 30s 预览 | 排除 Spotify/Deezer 等仅预览源 |
| 不接官方 | 不接网易云/QQ/Tencent **曲库**私有 SDK | 曲库只走第三方聚合 / 直连 REST |
| 登录以官方为主 | 登录鉴权用官方通道 | 现有 weapi 登录保留不动 |
| 既有硬约束 | 禁 PHP/Vercel 自建依赖 | 只走**公网 Meting + 直连 REST** |

---

## 二、现有音源状态（对照基线）

| 枚举 | server | 状态 | 说明 |
|---|---|---|---|
| `NETEASE` | netease | ✅ 已集成 | 主源，走 qijieya Meting + 163api 登录兜底 |
| `QQ` | tencent | ✅ 已集成 | Meting tencent |
| `KUGOU` | kugou | ✅ 已集成 | 无 fallback，回退网易云 |
| `MIGU` | migu | ✅ 已集成 | qijieya `server=migu` |
| `BILI` | bilibili | ✅ 已接入(G5) | `BiliApi` 直连，search/url/charts/跨源四处接入，**待真机验收** |
| `QISHUI` | qishui | ⚠️ 仅枚举无实现 | displayName "音乐平台 E"，全仓无 `QishuiApi` 实现，疑似汽水音乐占位**死源** |

> 现有 3 个 Meting 公网镜像（qijieya 主 / injahow / jinghuashang 兜底）已覆盖 netease/tencent/kugou/migu。

---

## 三、✅ 合格候选（免费听 + 非官方）

### 1. Audius —— ★ 首推（新开放曲库）
- **是什么**：去中心化开放协议（Open Audio Protocol），号称"最大的开放音乐曲库"，独立/电子/嘻哈/地下为主。
- **免费听**：读接口（tracks/users/playlists/search/resolve）**免 key**；播放地址走 `GET /v1/tracks/{track_id}/stream`，返回完整音频流。
- **实测可达（2026-08-13）**：
  - host 发现 `https://api.audius.co/` 返回节点列表；`https://discoveryprovider.audius.co/v1/tracks/search?query=lofi&limit=1` 返回真实曲目（含 `track_id`/`title`/`duration`）。
  - 注意：部分曲目 `is_original_available=false`，接入时**必须实测 `/stream` 返回完整音频而非仅 preview**（Audius 绝大多数曲目可整曲流，但需在真机验证）。
- **接入成本**：中等。新增 `AudiusApi.kt`（直连 REST，无 PHP/Vercel 依赖）+ `MusicSource.AUDIUS`；映射 track→`Song`、artist、playlist。
- **命名（按内容红线用通用称呼）**：`"开放音源"` 或 `"独立音乐"`。
- **host 策略**：维护少量已知 discovery 节点列表 + 以 `api.audius.co` 解析器兜底，请求失败切下一个节点。

### 2. 网络电台 Radio Browser —— 新品类（免费听直播流）
- **是什么**：社区维护目录，**62,230** 个电台（2026-08-13 实测），免 key、HTTPS、CORS 友好。
- **免费听**：返回 `url_resolved` 直接流地址。实测 `lofi` 搜索返回 `https://stream.laut.fm/lofi`（MP3 128k，可直连播放）。
- **形态差异**：是**直播流**不是点播，需独立品类入口（按 tag/国家/语言浏览、热门榜），**不要混进点播曲库**。
- **接入成本**：低（直连 REST）。但需新 UI 品类 + 流媒体播放适配（ICY/HLS/普通 MP3 流）。
- **命名**：`"网络电台"`。
- **风险**：部分流会失效（接口有 `hidebroken=true` 过滤坏流）；属直播非点播，体验与现有曲库不同。

### 3. B站音源 `BILI` —— 已接入，建议本轮一并真机验收
- 已在 `MusicSource` 枚举且 G5 完成 `BiliApi` 四处接入（搜索 `search/type` + 播放 `playurl?fnval=16` DASH 最高码率音频轨）。
- 属免费 UGC（翻唱/同人/纯音乐/现场），符合红线。
- **行动**：本轮用设备 `120332d0` 真机验证搜索/播放/封面，确认无回归即可转正。

### 4. 更多公网 Meting 镜像 —— 仅作兜底冗余（不扩曲库）
现 3 源已覆盖 netease/tencent/kugou/migu。额外公开镜像（稳定性参差，仅加为 fallback host，不作为新曲库）：
- `https://api.mizore.cn/meting/api.php`
- `https://meting.qjqq.cn/`
- `https://v.iarc.top/`（可解黑胶/VIP，公益）
- `https://mu-api.yuk0.com/`
- `https://www.bilibili.uno/api`

---

## 四、❌ 明确排除（违反红线）

| API | 排除原因 |
|---|---|
| 官方网易云/QQ/Tencent **曲库** SDK | 官方私有 → 红线禁曲库层（仅登录用官方） |
| Spotify API | 官方 + 仅 30s 预览，非免费整曲 |
| YouTube Music（Meting fork 版） | 非稳定全曲免费听，匹配准确率低 |
| Jamendo | 免费层**禁止商用**（AGENTS.md 已排除） |
| SoundCloud | 新应用注册已关闭 |
| Deezer | 仅 30s 预览 |
| Kuwo / 百度 公网 Meting | 实测返回空 / `unknown type`，死源 |

---

## 五、建议落地顺序（待用户拍板）

1. **Audius** —— 最符合"免费听 + 非官方"的新开放曲库。
2. **网络电台 Radio Browser** —— 全新免费听品类。
3. **验收 `BILI`** —— 已代码接入，补真机验收。
4. **（可选）扩 Meting 镜像兜底** —— 提升现有源稳定性。
5. **清理 `QISHUI`** —— 未实现死占位，按红线（非公开免费 API 难做）移除或保留为空壳。

### 待确认
- 现在就接 **Audius + 网络电台**？还是先只接其中一个？
- `QISHUI` 是否直接移除（保持枚举干净）？
- 网络电台是否要独立底部入口，还是放进"更多"浮窗？
