# 视觉令牌（TOKENS）· 给落地程序员

**唯一真源**：`prototype-v3.html` 第 8–25 行 `:root` + 第 328–333 行封面渐变 + 第 1071–1080 行背景预设。
真机落地时请建一套同构的 `res/values/colors.xml` + `themes.xml` + `dimens.xml`，并在 `BackgroundManager` 中以「三停 180deg 渐变」实现 `--app-bg`。

---

## 1. 核心变量

| 变量 | 值 | 用途 |
|------|----|------|
| `--app-bg` | `linear-gradient(180deg,#F6E0B4 0%,#F0C2D0 48%,#DAC8E0 100%)` | **软件整体背景**（粉金：顶金→中粉→底淡紫） |
| `--brand` | `#6750A4` | 品牌主紫（选中态/播放键/开关开） |
| `--brand-2` | `#A78BFA` | 品牌亮紫（渐变高光/播放键） |
| `--brand-soft` | `#F4F1FB` | 浅紫底（图标底/徽标底） |
| `--text` | `#1B1822` | 主文字（深，保证在浅渐变上对比度） |
| `--text-2` | `#5F5E5A` | 次级文字 |
| `--text-3` | `#9A97A6` | 辅助/占位文字 |
| `--hair` | `rgba(27,24,34,.08)` | 1px 发丝分隔线 |
| `--hair-2` | `rgba(27,24,34,.14)` | 较强分隔线 |
| `--ease` | `cubic-bezier(.2,.8,.2,1)` | 普通过渡 |
| `--ease-emph` | `cubic-bezier(.16,1,.3,1)` | 强调/转场（A1/A3/A5/A4/A6 用） |
| `--glass-bg` | `rgba(255,255,255,.62)` | 白玻璃卡底（liquid glass） |
| `--glass-bg-2` | `rgba(255,255,255,.48)` | 更透白玻璃 |
| `--glass-brd` | `rgba(255,255,255,.65)` | 白玻璃 1px 描边 |
| `--glass-sh` | `0 1px 2px rgba(27,24,34,.04),0 12px 32px rgba(27,24,34,.08)` | 白玻璃阴影 |
| `--r-lg / -md / -sm` | `26 / 18 / 13 px` | 大/中/小圆角 |

## 2. 白玻璃卡（Apple Liquid Glass）
- `.glass-regular`：底 `--glass-bg` + `backdrop-filter:blur(26px) saturate(165%)` + 1px `--glass-brd` + `--glass-sh`。
- `.glass-thin`：底 `--glass-bg-2` + `blur(16px)`。
- **真机**：`MaterialCardView` `app:cardCornerRadius=18~22dp`、`cardBackgroundColor=#9EFFFFFF`(62%白)、`cardElevation=0` + 自定义 blur 背景层（或 `RenderEffect.createBlurEffect`）。MiniPlayer/顶部栏/底部导航均用此。

## 3. 封面占位渐变（art-1…6，真机可用同色做占位图）
- `art-1` `#A78BFA→#F0A6C0→#FFD9A0`
- `art-2` `#6EC6E8→#9D8DF1`
- `art-3` `#7CE0B0→#39A0ED`
- `art-4` `#FFB199→#FF6F91`
- `art-5` `#C9A7EB→#7EE8FA`
- `art-6` `#FBC2EB→#A6C1EE`

## 4. 官方背景预设（设置→外观→背景，8 套，三停 180deg）
`BG_PRESETS`，默认 `pinkgold`；`localStorage['mf-bg']` 存 id。

| id | 名 | gradient |
|----|----|----------|
| `pinkgold` | 粉金 | `180deg,#F6E0B4 0%,#F0C2D0 48%,#DAC8E0 100%`（默认） |
| `peach` | 蜜桃 | `180deg,#FFE0C2 0%,#FBC9C2 50%,#F3CFE0 100%` |
| `mist` | 晨雾 | `180deg,#D6E4F0 0%,#E8DDF0 50%,#F0E6E8 100%` |
| `mint` | 薄荷 | `180deg,#D5F0E0 0%,#CDEAF0 50%,#E0EAF0 100%` |
| `twilight` | 暮光 | `180deg,#C9C2F0 0%,#D8C2E8 52%,#E8D2DE 100%` |
| `amber` | 琥珀 | `180deg,#F5E0A8 0%,#F0D2B0 52%,#E9CBD8 100%` |
| `rose` | 雾粉 | `180deg,#F0D8DE 0%,#ECD8E8 52%,#E4DCEE 100%` |
| `cloud` | 云白 | `180deg,#FFFFFF 0%,#FBFAFC 60%,#F2F1F6 100%` |

- 全部低饱和 pastel，深色文字 WCAG AA 达标。
- 选中态：紫环 border + 阴影 + ✓ 徽标；不抢渐变色。
- **真机**：`BackgroundManager.applyGradientBackground(left, mid, right, dir=180)` 扩展（当前仅支持两色 LEFT_RIGHT）；`SharedPreferences` 改存 **preset id**（非完整 gradient 串）；切换广播 `BACKGROUND_CHANGED`，各页监听重绘根背景；`TextColorHelper` 自动调深色文字对比度。**播放器不套用**（用视频）。

## 5. 字体与排版
- 字体族：`-apple-system, "PingFang SC", "Microsoft YaHei", system-ui, sans-serif`。
- 标题 21–25px / 区块标题 15–16px(800) / 歌名 14–15px(700–800) / 副标题 11.5–13px(`--text-3`)。
- 严禁 AI 味 emoji + 英文 kicker；首页 20 条问候原文 + 8 条副文案不可删改（`HomeFragmentV3` C1 硬约束）。

## 6. 间距规则（已收紧，v10）
- `.sec-h` `margin:15px 4px 8px`（原 24）。
- 屏内 `.scroll` 统一 padding；卡片间距 10–16px；瓷砖网格 4 列 `gap`。
- 顶部栏高 96px（含状态占位），底部导航浮条贴底。
