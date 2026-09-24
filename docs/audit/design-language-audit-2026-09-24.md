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
| **老 UI 层**（`ui/`，20 个 Activity） | 20 Activity + 77 个带硬编码色的 XML | ⛔ 仍未统一 —— 见 §5 修复地图 |
| 第三套令牌 `LiquidGlassTokens` / `GlassLevel` | 2 文件 | ✅ 形状与色已收编为主令牌别名（唯一真源） |
| 重复设计系统 `ui/designsystem/` | 6 文件 | ✅ 零引用，已删除 |

**一句话**：玻璃层从"令牌化"升级为"零字面量"；现在唯一还"像另一个 App"的地方是**老 Activity 层**（尤其是播放器与 `MusicInsightActivity`）。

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
- 老 View/XML 层共 14 处 `setXxxColor(0x…)` + XML 层（见 §5，下一轮）。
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

# View/XML 面（脚本暂不覆盖，需手工）：
#   grep -rn "set[A-Za-z]*Color(0x" --include=*.kt app/src/main/java
#   grep -rhoE "#[0-9A-Fa-f]{6,8}" app/src/main/res/layout/*.xml app/src/main/res/drawable/*.xml | sort | uniq -c | sort -rn
```
