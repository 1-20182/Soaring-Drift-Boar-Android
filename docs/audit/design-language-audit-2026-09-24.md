# 全屏设计语言一致性审计 · 2026-09-24

> 依据：`C:\Users\q1278\Downloads\ui统一语言.md`（Glass Music 2.0 Experience Rebuild）
> P0 #1「Unified Design Language」——"若两张截图并排，用户应当立刻认出它们属于同一个产品"
> 对应任务：#5（审计，本文件为交付物）→ #7（按本清单收口）

## 0. 结论摘要

| 层 | 规模 | 本轮结果 |
|---|---|---|
| **玻璃层**（`glass/*.kt`，26 个二级/三级页共用的页面层） | 22 文件 | ✅ **四类字面量全部清零**（仅剩已登记豁免的封面调色板） |
| 玻璃引擎（`GlassSurface` / `LiquidGlass` / `gs/GlassLevel`） | 3 文件 | 白/黑按"光学常量"豁免；重复取值已改为主令牌别名 |
| 照搬层（`glass/operit/`） | 5 文件 | 保 1:1 对 Operit 的保真度，**豁免**，不改 |
| **老 UI 层**（`ui/`，20 个 Activity） | 20 Activity + 77 个带硬编码色的 XML | ✅ **已统一**（P0-c 收口，见 §8）：View/XML/Kotlin-View 面待收口 **0 处** |
| 第三套令牌 `LiquidGlassTokens` / `GlassLevel` | 2 文件 | ✅ 形状与色已收编为主令牌别名（唯一真源） |
| 重复设计系统 `ui/designsystem/` | 6 文件 | ✅ 零引用，已删除 |

**一句话**：玻璃层从"令牌化"升级为"零字面量"；老 Activity 层已于同日第二轮（P0-c）收口（详 §8）。

## 1. 扫描口径与工具

工具：`~/.workbuddy/skills/compose-design-token-unification/scripts/token_audit.py`

```
python token_audit.py <源码根> [--exclude <文件名…>] [--engine <文件名…>]
```

四类违规 ↔ 四组令牌：`Color(0x…)`→语义色、`= N.sp`（含 lineHeight/letterSpacing）→`Type/Leading/Tracking`、
`RoundedCornerShape(N.dp)`→`Radius.*`、`fontSize = N.sp`→`Type.*`。

两条豁免规则（**必须成文写清理由，禁止滥用**）：

1. **单点豁免**：源码内 `// token-audit-exempt-begin <理由> … // token-audit-exempt-end` 区间免检。
   只允许两种用途：(a) 内容数据（等价于图片像素），如封面调色板 `COVER_PALETTE`、背景预设配色；
   (b) **已逐一复核并接受的光学常量**，如 `GlassLevel.glowColorBase` 的纯白辉光叠加色。
2. **集合豁免**：`--exclude-dir`（照搬/移植层，改它破坏与上游 1:1 保真度，如 `glass/operit/`）
   与 `--engine`（玻璃引擎本体的白/黑是 specular / rim / 内阴影 / 扫光，属实现细节而非设计取值；
   硬编码色/字号/圆角仍照统计）。

## 2. 玻璃层：改前 → 改后

首扫（`glass/` 根目录 + `ui/`，排除 `operit/` `liquid/` 与引擎）：

| 项 | 首扫 | 收口后（玻璃层页面） |
|---|---|---|
| 硬编码色 `Color(0x…)` | 60（22 文件） | **0** |
| `sp` 字面量（含行高/字距） | 48 | **0** |
| 数字圆角 `RoundedCornerShape(N.dp)` | 56 | **0** |
| `fontSize` 数字 | 24 | **0** |

本轮共归零 **≈106 处字面量**：行高/字距 17、圆角 40、白/黑 36、liquid 层 sp+fontSize 6、第三套令牌重复取值 7。

其中三处**不是**简单替换，是补令牌（见 §3）：`lineHeight` 全局第二套体系、`18.dp` 顶栏圆角、`2/5/6.dp` 角标圆角。

## 3. 令牌侧变更（`GlassTokens.kt` 唯一真源）

新增 **13 条**：

| 分组 | 令牌 | 解决什么 |
|---|---|---|
| `Leading` | `Tight 16` / `Body 19` / `BodyLoose 21` / `Desc 17` | **第二套隐形体系**：`Type` 自带的 lineHeight 是单行控件的紧凑行距（≈1.3×），中文多行段落要 1.45~1.6×；审计发现同一字级被写了 15/16/17/18/19/21 共 6 个行高 |
| `Tracking` | `Wide 0.3` / `Display 0.5` | 字距也曾是裸值 |
| 语义色 | `OnBrand` | 品牌实底上的文字/图标/描边（原为裸 `Color.White`，19 处） |
| 语义色 | `OnBrandVeil` | 品牌实底上的半透明载面（原 0.25/0.32/0.35/0.38 四种写法，收敛为 0.32） |
| 语义色 | `Scrim` | 全屏压暗遮罩（原裸 `Color.Black`） |
| 语义色 | `SurfaceSolid` | 不透明实心浮层（二维码卡等） |
| 语义色 | `CoverRing` | 大圆盘封面**外侧**实白环（区别于 `CoverHairline` 的图上极淡内边） |
| `Radius` | `Tag 6.dp` | 角标/色块档（原散落 2/5/6/8.dp） |
| `Radius` | `TopBar 18.dp` | 从 `LiquidGlassTokens.TopBarRadius` 收编，原先只在那套令牌里存在 |

**判例原则**（本轮确立）：

- 「自身高度的一半」不算设计取值 → 开关轨道 22/11、圆钮 18/9、进度条 7/4、分段条 9/5 一律改
  `RoundedCornerShape(percent = 50)`，改高度时自动跟随，不再产生"高度的一半"这类伪令牌。
- 半透明白的不同 alpha **不是**多个令牌，而是同一个令牌被写了多次 → 收敛为 `OnBrandVeil` 单值。
- 同义近值直接归并：`0.38/0.35/0.25 → 0.32`、`12.5.sp → Type.Body(13)`、`18.dp → Radius.Chip(16)`（圆角）、
  `Rim.Highlight`（原 `Color.White` 高光）。

## 4. 死代码清理

| 对象 | 证据 | 处置 |
|---|---|---|
| `ui/designsystem/`（`GmColors` `GmElevation` `GmMotion` `GmRadius` `GmSpacing` `GmTypography`） | 6 个符号**外部引用全 0** | 删除，6 文件（Typography 63 行 / Motion 18 / Radius 14 / Spacing 13 / Color / Elevation） |
| 第三套令牌 `LiquidGlassTokens` 的形状与色 | `FloatRadius 28`=`RadiusFloat`、`CapsuleRadius 999`=`Radius.Capsule`、`BorderColor 0xFFCFE0F5`=`Rim.Dispersion1`、`BackdropColor 0xFFF5F8FF`=`TintColor2`、`TintColor 0xFFF7FAFF`（第三处冷白） | 全部改为**主令牌别名**，零视觉变更；本文件只保留"材质规格"（模糊/饱和/体色 alpha/投影） |
| 同上 `gs/GlassLevel.kt` | `TintColorBase` 同第三处冷白；`RadiusLevel1/2/Capsule` 与主令牌等值；`RadiusLevel3 30.dp` 属无人使用的 `LEVEL_3` | 改别名；`LEVEL_3` 登记为待删死档位 |

## 5. 修复地图：老 UI 层（**尚未统一**）

### 5.1 结构性事实

- `ui/` 下 **20 个 Activity**，**没有一个**引用玻璃组件（`GlassCard/GlassPanel/GlassFloat/KTGlassSurface/PageScaffold` 命中 0）。
- 全项目只有 `GlassHomeActivity:306` 提供 `LocalGlassBackdrop` → 其余 Activity 即使使用玻璃组件也会退化成"半透明白片"。
  结论：老层是**自成一套的另一种语言**，不是"玻璃层没对齐"。
- 玻璃层能跳到老层的入口（= 用户真实会撞上的不一致）：

| 目标 | 玻璃层入口数 | 优先级 |
|---|---|---|
| `PlayerActivity` | **6**（`GlassHomeActivity` 3、`GlassHomeScreen` 2、`GlassSongListScreen` 1） | **P0 —— 文档称"播放页是应用的心脏"** |
| `QqLoginActivity` / `NeteaseLoginActivity` | 各 3 | P1（第三方品牌色，可能刻意保留） |
| `TimeMachineActivity` / `SoundTrailActivity` / `MoodRadioActivity` / `DeveloperToolsActivity` | 各 1 | P2 |

### 5.2 老层违规分布（Kotlin）

| 文件 | 硬编码色 | sp | 数字圆角 | fontSize | 白/黑 |
|---|---|---|---|---|---|
| `ui/MusicInsightActivity.kt` | **27** | **16** | **11** | **16** | 6 |
| `ui/PlayerActivity.kt` | 5 | 0 | 0 | 0 | 0 |
| `ui/PowerOverlayService.kt` | 3 | 0 | 0 | 0 | 0 |
| `ui/view/CoverQueueOverlay.kt` | 2 | 0 | 0 | 0 | 0 |
| `ui/LyricCardActivity.kt` / `LyricFontDialog.kt` / `anim/LgaTransitionController.kt` / `astrology/MusicAstrologyActivity.kt` | 各 1 | 0 | 0 | 0 | 0 |
| **合计** | **41** | 16 | 11 | 16 | 6 |

`MusicInsightActivity`（367 行，从 `PlayerActivity:2605` 可达）一家占老层违规的 **≈84%**：自绘渐变背景
`Color(0xFFF4F2FC)…`、自带 TopBar、零令牌消费 —— **"不同页面像不同 App"最典型的一条现存罪证**。

> **同日收口进度（提交 `905e7e5`）**：`ui/MusicInsightActivity.kt` 已重写（`GlassActivityRoot` +
> `PageScaffold` + `GlassCard` + 全令牌）→ 五类全 0。老层合计降至
> **硬编码色 14 / sp 0 / 圆角 0 / 字号 0 / 白黑 0**。
> 剩余 14 处**全部是 View/XML 层**的 `setXxxColor(0x…toInt())` 调用：`PlayerActivity` 5、
> `PowerOverlayService` 3、`view/CoverQueueOverlay` 2、`LyricCardActivity` 1、`LyricFontDialog` 1、
> `astrology/MusicAstrologyActivity` 1、`anim/LgaTransitionController` 1（`0x00000000` 纯功能透明，可豁免）。
> 它们消费的是 **`Int`** 而非 Compose `Color`，需 `.toArgb()` 桥接 → 与 P0-c 合并为
> 「XML/View 令牌化」一轮。其中 `0xFFFF7A29` 是**第三套品牌橙**（歌词高亮），与品牌紫 `#7A63C4` 冲突。

### 5.3 XML 层

- **77 个** `res/layout/*.xml`、`res/drawable/*.xml` 含硬编码色；`res/values/colors.xml` **212 条** `<color>`。
- 高频值：`#FFFFFF`×37、`#6750A4`×12（Material3 默认 primary，与品牌紫 `#7A63C4` **不是同一个紫**）、`#F4F1F8`×9、`#1B1822`×8、`#9A95A8`×6。

### 5.4 建议顺序

1. ✅ **P0-a `GlassActivityRoot`**（已完成，提交 `905e7e5`）：`glass/GlassActivityRoot.kt` 打包
   `LocalGlassBackdrop` + `OperitTheme` + 背景层/内容层并列接线；背景源与主页**同源同实例**
   （命中同一 `GlassBackdropCache` 条目），并抽 `GlassTheme.rememberDefaultWallpaper()` 作壁纸解码单一真源。
2. ✅ **P0-b `MusicInsightActivity`**（已完成，同提交）：以它为试点重写，一次消掉老层 84% 违规，验证了 (1) 可用。
   坑：`GlassActivityRoot` 的 lambda receiver 是 `BoxScope`，会遮蔽 Activity 的 `this` → `Intent` 需写 `this@XxxActivity`。
3. **P0-c `老 View/XML 层`**（下一轮）：`PlayerActivity`（文档称"心脏"、6 条入口）+ 其余 13 处
   `setXxxColor(0x…)` + XML 层（77 个 layout/drawable、`colors.xml` 212 条、`#6750A4` → 品牌紫）。
   需先开「XML/View 层审计面」——`token_audit.py` 目前只覆盖 Compose 语义。
4. P1/P2 登录与其余页面。

## 6. 未修项（登记）

- ~~`GlassLevel.LEVEL_3` 无人使用~~ → **已删**（提交 `905e7e5`：enum 常量 / `Level3` 预设 /
  `RadiusLevel3` / `GlassLevel.leveled` / `GlassSystem.of` / `GlassSystem.radius` 三处 `when` 分支）。
- `glass/operit/`（照搬层）与 `glass/liquid/gs/GlassLevel.kt` 的纯白辉光基色按豁免保留。
- 老 View/XML 层：View/XML 面已归零（见 §8）；[资产] 52 处（矢量图标 fillColor/strokeColor）与
  [光学] 53 处（渐变玻璃色标/文字阴影）按判类豁免，不视作违规。

## 8. P0-c 收口：老 View/XML 层令牌化 + `PlayerActivity` 玻璃化

> 完成于同日第二轮。新增审计器 `view_xml_audit.py`（前序工具只认 Compose 语义）。

### 8.1 审计面扩展（任务 #22）

新脚本 `~/.workbuddy/skills/compose-design-token-unification/scripts/view_xml_audit.py`，抓三类字面量：

| 面 | 样式 |
|---|---|
| `res/layout*/` | `android:xxx="#RRGGBB"` 属性色 |
| `res/drawable*/` | `<solid android:color="#…">` / `<stroke …>` 单色面描边 |
| Kotlin（跳过 `/glass/`） | `0xAARRGGBB` / `Color.parseColor("#…")` / `Color.rgb(…)` |

三档判类：**[该管]** layout 色值、drawable 单色面/描边、Kotlin View 层色值 → 必须改令牌；
**[资产]** `android:fillColor`/`strokeColor`（矢量图形本体，等同图片像素）；**[光学]**
`startColor/centerColor/endColor`/`shadowColor`（渐变玻璃与文字阴影的实现常量）。后两档默认不计违规。

内置误报过滤：位运算掩码（`and/or/shl/xor 0x…`）、`hashCode/currentTimeMillis/nextInt`、
`0x7fffffff`/`0x00FFFFFF` 等非颜色长整型。

### 8.2 令牌桥（任务 #23）

View 层消费 `Int` 而非 Compose `Color`，故在 `res/values/colors.xml` 集中登记归属 View 层的令牌：

| 组 | 令牌 | 用途 |
|---|---|---|
| 深底叠加层 | `overlay_scrim_deep/strong/soft/mid`、`overlay_surface_soft/dim/faint/veil`、`overlay_hairline(_bright)`、`overlay_text_primary/secondary/muted/bright/dim/soft`、`overlay_bg_veil` | 悬浮窗 / 浮层 / 暗底卡 / 玻璃卡渐变白面 |
| 对比度算法 | `contrast_ink` / `contrast_ink_sub` | `TextColorHelper` 按背景亮度二选一；**不随夜间主题翻转**（若复用 `mf_text_*` 会被 `values-night` 覆写成浅字 → 逻辑反转） |
| 半透明毛玻璃卡 | `bg_glass_dark` / `bg_glass_light` | `BackgroundManager` 给 MaterialCardView / Toolbar 覆写的玻璃底 |
| 占卜页 | `astro_gold(_bright/_soft)`、`astro_purple(_soft)`、`astro_cyan`、`astro_pink`、`astro_text_primary/dim/body`、`astro_bg_deep`、`champagne`、`champagne_soft` | 占卜页深底星座主题（自成一色的内容皮肤） |
| 图表序位 | `chart_amber/green/cyan/pink/teal`（`mf_accent`=teal） | 听歌统计仪表盘 |
| 平台身份 | `mf_platform_netease/qq/kugou/soda` | 音源标记色 |

**品牌色统一（决策）**：全项目「品牌色」收敛到**紫 `#7A63C4`**。改前并行 4 套 ——
玻璃层紫 `#7A63C4` / XML 令牌 `tokens_aurora` 蓝 `#3D5CF0` / Material3 紫 `#6750A4` / 播放页橘 `#FF7A29`。
`tokens_aurora.xml`（日/夜）31 处、`colors.xml` 29 处、全项目 `#6750A4`→34 处、`#FF7A29`→4 处按 name 精确改紫
（豁免 `lga_cover_1b` 封面调色板等内容数据）。

### 8.3 `PlayerActivity` 玻璃化（任务 #24）

决策：**深底玻璃（对齐主站蓝夜）**，弃用原「浅灰白底 + 橘色点缀」新拟物。

- 新玻璃底图 `bg_glass_circle`（圆钮）/ `bg_glass_panel`（面板，圆角 28dp=`Radius.Float`）/
  `bg_glass_field`（场，14dp=`Radius.Field`）/ `bg_glass_pill`；深底 `bg_player_night`（渐变 `#171226→#0C0A14→#1A1330`）。
- `activity_player.xml`（503 行，竖/横两版）替换：`bg_neu_button`×9→`bg_glass_circle`、
  `bg_neu_convex`→`bg_glass_panel`、`bg_neu_concave`/`bg_glass_button`→`bg_glass_field`/`bg_glass_circle`、
  `bg_player_neu_light`→`bg_player_night`、`textColor="#FFFFFF"`→`@color/player_ink` 等。
- `PlayerActivity.kt`（2858 行）12 处硬编码色令牌化：歌词三态色→`player_ink_lyric`、
  `setCurrentColor/setAccent(0xFF7A63C4)`→`player_accent`、`sourceMeta` 四平台色→`mf_platform_*`。
- 删除 5 个新拟物资源（`bg_neu_button` / `bg_neu_convex` / `bg_neu_concave` / `bg_player_neu_light` / `bg_glass_button`），
  删前核验 XML + `R.drawable` 零引用（新拟物"软阴影凸起"与玻璃"模糊半透明"互斥）。
- 播放页三态文字色随深底反转：`player_ink`→`#F2F1F8`、`player_ink_sub`→`#B4AFC4`、`player_ink_lyric`→`#8A85A0`。

### 8.4 逐文件清零（任务 #25）

由 288 处（过滤后）降到 **0**：[该管] 全部改令牌；[资产] 52 + [光学] 53 判类豁免。

判类豁免的「内容数据」文件（源码内 `token-audit-exempt-begin/end` 标记，理由写入标记）：
`SourceMarker.kt`（音源平台身份色）、`GlassUi.kt`（封面占位粉彩 + 音源品牌色）、
`CoverPalette.kt` / `CoverPaletteExtractor.kt` / `CoverGradients.kt`（封面取色兜底与占位渐变）、
`BackgroundManager.kt` 的 `BG_PRESETS`（8 套官方背景预设三停色）、`MoodRadioActivity.kt` 的 `moodColors`
（情绪→色板）、`SoundTrailData.kt` 的 `cardGradient`（11 张卡片渐变身份色）。

> **判例**：`strokeAllColor` 只有两种豁免用途 —— (a) 内容数据（等价图片像素）；(b) 已复核的光学常量。
> **禁止**拿它掩盖页面手写样式值。配套纪律：同类豁免必须写明理由；近义值应补令牌而非豁免。

其余改令牌的页面：`ListeningStatsActivity`（21 处）、`OnboardingActivity`（7 处）、
`SoundTrailActivity`（3 处）、`SoundTrailAdapter`（6 处）、`SoundTrailViews`（20 处）、
`AstrologyChartView`（11 处）、`MusicAstrologyActivity`（32 处）、`LyricCardActivity`、`LyricOverlayService`、
`RecognizerCandidateAdapter`、`CoverQueueOverlay`、`PowerOverlayService`、`LyricFontDialog`、
`LgaTransitionController`、`TextColorHelper`。

### 8.5 验收

- `view_xml_audit.py`：**[该管] 0 处**；[资产] 52 + [光学] 53 判类豁免。
- `BUILD SUCCESSFUL`（`:app:assembleDebug -PabiSplits=false`）；`app-debug.apk` 安装 `120332d0` 成功。
- 冒烟：冷启动 → `GlassHomeActivity` 无 `FATAL`/`InflateException`；`PlayerActivity` 未导出
  （`am start` 报 Permission Denial），由用户功能测试覆盖。

### 8.6 坑（已记入 skill）

1. **源码内豁免标记必须整行可注释**：往 `<View …>` 开标签**内部**插注释会截断标签
   （`元素类型 "View" 必须后跟属性规范 ">" 或 "/>"`）。标记要放在元素**之外**；XML 的 begin/end 都必须以 `-->` 收尾，
   Kotlin 用 `//`。批量插入后先跑 XML 解析器全量校验再构建。
2. **作用域 `this` 陷阱**：`apply {}` / 协程 / lambda receiver 里的 `this` 不是 Activity/Context →
   须写 `this@XxxActivity`，或用可用资源引用（`tv.context`、`view.context`）。
3. **Kotlin `object` 无 Context**：`TextColorHelper` 之类的纯函数工具要消费令牌必须加 `Context` 参数
   （已改，调用点 `view.context`）。
4. **夜间主题翻转**：需要"按背景亮度"选色的令牌不可复用会被 `values-night` 覆写的 `mf_text_*`，
   否则深/浅判定反转。
- 玻璃层剩余 0 违规，但 `--engine` 名单之外若新增文件需同步维护。

## 7. 复检命令

```bash
AUDIT=~/.workbuddy/skills/compose-design-token-unification/scripts/token_audit.py

# 玻璃层 —— 期望输出「✅ 未发现字面量违规（页面层已完全消费令牌）」
python $AUDIT app/src/main/java/com/melodyflow/app/glass \
  --exclude GlassTokens.kt GlassTheme.kt \
  --exclude-dir glass/operit/ \
  --engine GlassSurface.kt LiquidGlass.kt GlassLevel.kt

# 老层 —— 当前 硬编码色 14 / sp 0 / 圆角 0 / 字号 0 / 白黑 0（余 14 全是 View/XML 层 setXxxColor）
python $AUDIT app/src/main/java/com/melodyflow/app/ui

# View/XML 面（任务 #22 新增脚本；期望「待收口 0 处」）
python ~/.workbuddy/skills/compose-design-token-unification/scripts/view_xml_audit.py \
  app/src/main --kotlin --skip-dir piano ui/view
```
