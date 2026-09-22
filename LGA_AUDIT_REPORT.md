# MelodyFlow 全 App LGA 审计报告

> 审计目标：扫描整个 App，定位尚未落地的非 LGA 表面（实心背景遮挡粉金渐变、实心卡片、非品牌强调色、MONOSPACE 字体），并分级给出修复建议。
> 审计基准：LGA 设计令牌（`tokens_aurora.xml` / `colors.xml` 中 `mf_*`、`lga_*`），原型 `design-glass/prototypes/prototype-v3.html`。
> LGA 红线（来自 project memory / AGENTS.md）：
> - 根背景透明 → 露出主题 `windowBackground` 粉金渐变（`#F6E0B4→#F0C2D0→#DAC8E0`）。
> - 卡片 = 玻璃：`mf_glass_bg`(#9EFFFFFF, 62% 白) + `mf_glass_brd`(#A6FFFFFF) 白边。
> - 强调色仅品牌紫：`lga_brand_primary`=#6750A4 / `lga_brand_primary_bright`=#8B6FE8。
> - **禁用**：青绿 `mf_accent`=#00B89A、霓虹青 `#00F5D4`/`#06B6D4`、金色 `mf_champagne`=#D4A853、Hot Pink `#EC4899`、淡紫 `#CDB6E8` 等。
> - **禁用**：`MONOSPACE`（除非作为用户可选字体功能）。

---

## 一、审计范围与方法

- **代码库**：`app/src/main/**/*.{kt,xml}`（layout / drawable / values / 业务代码）。
- **方法**：
  1. 扫描 XML 根 `android:background` 与 `MaterialCardView` `cardBackgroundColor`，定位实心背景/实心卡。
  2. 扫描代码与 XML 中的禁用色（`mf_accent`、`mf_champagne`、硬编码青/金/粉/霓虹 hex）与 `MONOSPACE`。
  3. 读取关键文件确认"实心背景是否为可见面"还是"兜底层"。
- **已达标（基线，本次不再处理）**：
  - 4 个底部 Tab（发现 `HomeFragmentV3` / 搜索 `SearchFragment` / 资料库 `LibraryFragment` / 我的 `SettingsActivity`）+ 播放器 `PlayerActivity`（视频背景 + Circular Reveal 签名转场）已 LGA。
  - Task C 已统一的 6 个首页快捷入口子页：听歌识曲 `Recognizer`、情绪电台 `MoodRadio`、听歌足迹 `SoundTrail`、音乐时光机 `TimeMachine`、音乐星座命盘 `Astrology`、听歌统计 `ListeningStats`。
  - `SplashActivity`（启动屏）、`PlayerActivity`（视频背景）属核心设计，不在审计范围。

---

## 二、问题清单（按严重度分级）

### P0 — 核心违规：实心根背景遮挡粉金渐变 / 签名面非玻璃

| # | 文件 | 位置 | 现状 | LGA 要求 |
|---|------|------|------|----------|
| P0-1 | `res/layout/activity_sleep_timer.xml` | L10 根 `android:background="@color/mf_bg_light"` | 浅色实心整页，未透明露出渐变 | 根改透明，玻璃卡覆盖渐变 |
| P0-2 | `res/layout/activity_cross_match.xml` | L9 根 `android:background="@color/mf_bg_light"` | 浅色实心整页 | 根改透明 |
| P0-3 | `res/layout/activity_listen_together.xml` | L7 根 `android:background="@color/mf_bg_light"` | 浅色实心整页 | 根改透明 |
| P0-4 | `res/layout/activity_heatmap.xml` | L8 根 `android:background="@color/mf_bg_dark"` | 深色实心整页（设计注释"暗色基底"） | 根改透明（深色面可用深色玻璃） |
| P0-5 | `res/layout/activity_lyric_card.xml` | L9 根 `android:background="@color/mf_bg_dark"` | 深色实心整页（歌词卡分享页） | 根改透明 |
| P0-6 | `res/layout/dialog_player_more.xml` | L13 根 `@color/surface`；L28/94/153/213/274/345/406/465/524/583/642/701/760 全部内卡 `@color/background`；滑块 L70-71/81 `mf_accent` | **整个"更多"面板使用旧 Material 调色板（`surface`/`background`/`text_*`），非玻璃、非品牌紫**；播放器签名面的核心浮层 | 根透明 + 玻璃卡 + 滑块改 `lga_brand_primary` |

> P0-6 特别重要：它是播放器（签名面）的"更多"浮窗，目前是脱离 LGA 体系的旧主题壳，用户从播放器点开即见明显割裂。

### P1 — 非品牌强调色（青绿 / 金色 / 霓虹）出现在可见 UI

| # | 文件 | 位置 | 非品牌元素 | 建议改为 |
|---|------|------|-----------|----------|
| P1-1 | `activity_sleep_timer.xml` | L65 `mf_champagne`、L67 `#24D4A853`、约 13 处 `mf_accent` | 金色 kicker 文字 + 金色 pill 底、青绿强调 | 紫 `#6750A4`/`#8B6FE8` |
| P1-2 | `activity_heatmap.xml` | L49 `mf_champagne`、L198 `#1A1A2E`、L222 `#A888E8` | 金色 kicker、深色 hex、淡紫 | 紫家族 |
| P1-3 | `activity_lyric_card.xml` | L50 `mf_champagne`、L140 `mf_accent`、L169 `#0DFFFFFF` | 金/青绿 | 紫 |
| P1-4 | `activity_cross_match.xml` | L168/177/304（横屏 176/185/299）`mf_accent` | 青绿强调 | 紫 |
| P1-5 | `item_cross_match.xml` | L159/184/191/198/207 `mf_accent` | 结果列表青绿 | 紫 |
| P1-6 | `activity_listen_together.xml` | L225/265/419 `mf_accent` | 青绿强调 | 紫 |
| P1-7 | `CrossMatchAdapter.kt` | 多处 `mf_accent` | 适配器内青绿 | 紫 |
| P1-8 | `ListenTogetherActivity.kt` | L223 `mf_accent` | 代码内青绿 | 紫 |
| P1-9 | `SleepTimerActivity.kt` | 约 13 处 `mf_accent` | 代码内青绿 | 紫 |
| P1-10 | `FadeCurveView.kt` | `champagneColor` / `champagneDeep` | 金色渐弱曲线 | 紫家族 |
| P1-11 | `activity_settings.xml` | L1262 `tvCurrentIconName` `textColor="@color/mf_accent"` | 设置页（主 Tab）当前图标名青绿文字 | 紫 `#8B6FE8` |
| P1-12 | `dialog_lyric_font.xml` | `mf_accent` | 歌词字体弹窗青绿 | 紫 |
| P1-13 | `LxPluginManagerDialog.kt` | `mf_accent` | 落雪插件管理弹窗青绿 | 紫 |
| P1-14 | `HomeFragmentV3.kt` | L1216 `mf_accent` | 首页（主 Tab）一处青绿强调 | 紫（小范围，P2 亦可） |
| P1-15 | `item_recognizer_candidate.xml` | L10 `cardBackgroundColor="@color/mf_surface_container_highest"` | 听歌识曲候选卡为实心（非玻璃） | `mf_glass_bg` + `mf_glass_brd` |

### P2 — 字体 / 细节

| # | 文件 | 位置 | 说明 | 处置 |
|---|------|------|------|------|
| P2-1 | `LxPluginManagerDialog.kt` | L214 `MONOSPACE` | 插件 ID 等宽标签 | 改 `Typeface.DEFAULT` 或保留为代码区块样式（低优） |
| P2-2 | `item_storage_card.xml` | L77/141 `#C9C2F0` 淡紫 | 存储卡内部三色条装饰（卡本身已是 `GlassCard`） | 改紫家族（低优） |
| P2-3 | `HomeFragmentV3.kt` L1216 / `SettingsActivity.kt` 等 `mf_accent` | 散点青绿 | 见 P1-11/P1-14 | 随 P1 一并改 |

---

## 三、已排除（有意设计 / 不在 LGA 范畴，无需修改）

| 文件 / 位置 | 排除理由 |
|-------------|----------|
| `activity_aura_space.xml` L8 `#0B0817` | 仅为 `LgaAuroraBackgroundView` + `VideoBackgroundView` 播放失败兜底层，实际可见面是极光/视频，已 LGA 对齐 |
| `activity_onboarding.xml` L54/76/86 `#C8E6FF`/`#E0C8FF`/`#C8FFF0` | Onboarding 装饰性渐变插画，非主流程表面 |
| `LyricStyleManager.kt` L60 `MONOSPACE` | **功能**：用户可选"等宽"歌词字体，属合法选项，非违规 |
| `SpectrumWidgetProvider.kt` / `widget_btn_ghost.xml` / `widget_btn_accent.xml` / `mf_progress_accent/gradient.xml` | 桌面小部件独立主题，不在 App 内 LGA 范畴 |
| `art_gradient_1.xml`（`#A78BFA/#F0A6C0/#FFD9A0` 等） | 专辑封面艺术渐变，品牌内容 |
| `bg_login_btn.xml`（`#6750A4/#A78BFA`） | 已是品牌紫，合规 |
| `tokens_aurora.xml` `lga_brand_dark #A78BFA` | 合法 LGA 令牌定义 |
| Task C 已统一的 6 子页 | 已达标 |

---

## 四、修复优先级建议

1. **P0-6 `dialog_player_more.xml`**：最高优先。播放器"更多"面板是签名面延伸，整壳脱离 LGA。改根透明 + 内卡 `mf_glass_bg`/`mf_glass_brd` + 滑块 `lga_brand_primary`。
2. **P0-1~P0-5 五个全屏 Activity**：根背景改透明，露出粉金渐变；内部已有不少 `mf_glass_*` 元素（如 sleep_timer header 用 `mf_glass_ctrl`），顺势把剩余实心卡转玻璃。深色面（heatmap/lyric_card）用深色玻璃而非纯 `mf_bg_dark`。
3. **P1 青绿/金色**：批量替换 `mf_accent`→`lga_brand_primary`、`mf_champagne`→`#6750A4`、硬编码青/金/粉 hex→紫家族。建议用 `replace_all` 在各自文件内处理（注意仅限这些遗留文件，勿波及已达标页面）。
4. **P2**：随 P1 顺手处理；`item_storage_card` 淡紫条、`LxPluginManagerDialog` 等宽标签。

> ⚠️ 注意：P0-1~P0-5 这五个 Activity 当前注释明确"浅色基底固定 / 暗色基底"，即原设计刻意做浅/深独立页。**转 LGA 透明根后会变成玻璃覆盖粉金渐变**，视觉从"纯浅/纯深"变为"浅玻璃浮于渐变上"，属预期的设计语言统一，但需真机复核对比度（尤其深色文字在浅渐变上的可读性，与白色文字在深色玻璃上的可读性）。

---

## 五、附：文件级清单（供派单）

**需改（P0）**
- `app/src/main/res/layout/activity_sleep_timer.xml`
- `app/src/main/res/layout/activity_cross_match.xml`
- `app/src/main/res/layout/activity_listen_together.xml`
- `app/src/main/res/layout/activity_heatmap.xml`
- `app/src/main/res/layout/activity_lyric_card.xml`
- `app/src/main/res/layout/dialog_player_more.xml`

**需改（P1，青绿/金色）**
- `app/src/main/res/layout/activity_sleep_timer.xml`（金+青）
- `app/src/main/res/layout/activity_heatmap.xml`
- `app/src/main/res/layout/activity_lyric_card.xml`
- `app/src/main/res/layout/activity_cross_match.xml` + `item_cross_match.xml` + `CrossMatchAdapter.kt`
- `app/src/main/res/layout/activity_listen_together.xml` + `ListenTogetherActivity.kt`
- `app/src/main/java/com/melodyflow/app/ui/sleep/SleepTimerActivity.kt`
- `app/src/main/java/com/melodyflow/app/ui/view/FadeCurveView.kt`
- `app/src/main/res/layout/activity_settings.xml`（L1262）
- `app/src/main/res/layout/dialog_lyric_font.xml`
- `app/src/main/java/com/melodyflow/app/ui/library/LxPluginManagerDialog.kt`
- `app/src/main/java/com/melodyflow/app/ui/home/HomeFragmentV3.kt`（L1216）
- `app/src/main/res/layout/item_recognizer_candidate.xml`

**需改（P2）**
- `app/src/main/java/com/melodyflow/app/ui/library/LxPluginManagerDialog.kt`（L214 MONOSPACE）
- `app/src/main/res/layout/item_storage_card.xml`（#C9C2F0）

**排除（见第三节）**
- `activity_aura_space.xml`、`activity_onboarding.xml`、`LyricStyleManager.kt`、`SpectrumWidgetProvider.kt` + widget drawables、`art_gradient_1.xml`、`bg_login_btn.xml`、`tokens_aurora.xml`、Task C 6 子页。

---

## 六、结论

- 核心 4 Tab + 播放器 + Task C 6 子页 **已 LGA 达标**。
- 剩余非 LGA 表面集中在 **5 个独立全屏功能页 + 播放器"更多"浮窗 + 若干遗留青绿/金色强调**。
- 最高杠杆修复：①`dialog_player_more`（签名面延伸，整壳非 LGA）②5 个全屏页根背景透明化。
- 全部为**视觉层替换**，功能逻辑不受影响；改完需真机 ADB 复核对比度与玻璃质感（建议 `settings put global animator_duration_scale 1` 后 `uiautomator dump` 取样）。
- 像素级验收仍依赖人工肉眼（模型无法读取截图像素）。
