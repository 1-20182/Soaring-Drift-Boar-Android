# MelodyFlow · 第三轮增量 PRD（反馈入口置顶 / 版本 1.0 / 资料库优化 / 删「我的」tab）

> **文档版本** v1.0 ｜ **作者** 许清楚（产品经理）｜ **阶段** 增量需求定义（SOP 阶段 1 · 第三轮）
> **上游依据** `docs/lga-redesign/01-PRD.md`（6 屏/82 动效 LGA）+ `02-ARCH.md`（6 决策/C1/C6）+ `03-PRD-improvements.md`（8 项改进，已完成）+ AGENTS.md「版本管理」强约束（2026-08-12 用户指令）
> **下游交付** 软件架构师（阶段 2 增量架构与任务分解）
> **方法** Grep 精准定位 + 分段 Read 确认现状，未通读大文件

---

## 0. 项目信息

| 项 | 值 |
|---|---|
| Language | 中文（简体） |
| 技术栈 | Android View 体系 + Kotlin（沿用既有约束，禁止 Compose） |
| 包根 | `com.melodyflow.app` |
| 文档定位 | **增量 PRD** —— 仅描述本轮 3 点用户优化 vs 现有实现 的差量 |
| 既有铁律沿用 | C1（16 处 emoji 撒娇文案一字不动）· C6（目录扁平，新增只落 `ui/view/lga/`、`ui/anim/`、`res/anim/`）· 转场 640ms 进/出对称 · 播放页始终视频背景 · 仅做浅色不回退深色 · **AGENTS.md 版本强约束：正式版 versionName=1.0，3.9.0 禁止对外显示** |

### 原始需求复述（3 点优化，用户原文要点）

1. **反馈入口位置 + 版本号**：反馈群/建议入口"放到底下，谁闲没事干翻底下"，应放到**最上面**；版本号 v3.9.0 是测试版，**正式版版本是 1.0**——已按用户指令把「正式版 versionName=1.0、3.9.0 禁止对外显示」强约束写入 AGENTS.md「版本管理」段（本 PRD 方案遵循该强约束，不改 AGENTS.md）。
2. **资料库显得乱**：用户原话"资料库是一个歌单一个歌单排列那种排列上。然后你要具体要听哪个歌单，你直接点进去，然后歌单详情里面再播放。这样显得比较的乱"——即：歌单展示 → 点进歌单详情 → 再播放 的层级/排列让用户觉得乱，需优化展示与进入流程（**本轮给出 2-3 个方案选项，待确认由用户拍板**）。
3. **删除「我的」tab**：我的页做成直接进 SettingsActivity 后与设置界面冲突（"点一下直接进入设置界面了…设置就点不了了"），用户要求**删掉「我的」页面先不做**，回归设置界面并优化好。

---

## 1. 产品目标

**一句话目标：** 在保持 LGA 视觉体系与既有动效成果的前提下，用一轮低风险增量把「反馈入口」提到最显眼处、把正式版版本号收敛为 1.0、把资料库从"歌单排排列 + 进详情才播"改成更直接的组织方式，并撤销「我的」tab 回归 3 tab 设置入口。

| # | 目标 | 可验收标准 |
|---|---|---|
| G1 | **反馈入口首屏可达** | 首屏（不滚动）顶部即见明确"反馈"视觉入口，触控区 ≥44dp，点击弹既有 `showFeedbackDialog()`（QQ 群号 1070171969 与二维码功能不变）；无任何用户可见"3.9.0"字样 |
| G2 | **版本对外统一 1.0** | `versionName=1.0`（build.gradle.kts）；反馈页脚/关于/检查更新等所有用户可见版本文案显示 1.0；`InfoPagerAdapter` 更新日志最新条目与 1.0 对齐 |
| G3 | **资料库信息组织自洽** | 用户选定的歌单方案落地后，资料库不再"歌单排排列 + 必须进详情才播"，目标路径 ≤2 步（选方案而定）；既有收藏/历史/本地/更多功能零丢失 |
| G4 | **导航回归 3 tab** | 底部导航 + 横屏 NavigationRail 均只剩 发现/搜索/资料库；「我的」菜单项、MainActivity 全部 `nav_profile` 映射移除；设置入口保留（资料库顶栏 + 首页顶栏）且功能可用 |
| G5 | **零回归** | C1 文案 0 删除；C6 目录零冲突；6 屏动效不回退；8 项改进成果不回退（⑤⑥ 的 SettingsActivity 改造内容可回收保留，见 §3） |

---

## 2. 三点逐条拆解（主体）

### ① 反馈入口放到最上面 + 版本号 1.0（P0）

**现状（Grep 定位）**
- 反馈双入口已存在：`fragment_home_v3.xml` 顶栏 `btnTopFeedback`（L820-830，44dp 品牌色 icon，代码绑 `showFeedbackDialog()`，HomeFragmentV3.kt:213-219）+ 页脚 `tvMarqueeFeedback`（L767-789，玻璃胶囊卡，HomeFragmentV3.kt:591-613 动态拼接文案）
- **页脚文案含版本号**：`HomeFragmentV3.setupMarqueeFeedback` L594-601 读 `packageManager.versionName` 追加 `" ／ v" + version` → 当前显示 "反馈建议 · QQ 群 1070171969 ／ v3.9.0"，改 build.gradle `versionName` 即全局生效
- 版本号位置：`app/build.gradle.kts:25-26` `versionCode=30900 / versionName="3.9.0"`；`SettingsActivity.kt:1198` `tvVersion.text = getString(R.string.setting_version, BuildConfig.VERSION_NAME)`（"版本 %s"）；`MainActivity.kt:382` / `UpdateChecker.kt:127` 均用 `BuildConfig.VERSION_NAME` → 单点改动全局生效
- `InfoPagerAdapter.kt` 更新日志最新条目为 `v1.0.0 正式版 (2026-08-09)`（L121-158），已与 1.0 语义对齐
- 用户诉求"放到底下，谁闲没事干翻底下"→ 虽然顶栏已有 icon 入口，但用户仍感知"反馈在底下"，说明**顶栏 icon 可见性不足**（icon 形态小、与设置 icon 并列不突出），需把主入口明确提到最上面并强化

**目标**
- 首屏最上方出现明确"反馈建议"入口（非仅 icon），一眼可识别
- 正式版对外版本号 = 1.0；3.9.0 不出现在任何用户可见文案

**方案建议（A/B 双方案，待确认 Q1 拍板）**
- **方案 A（推荐·顶栏文字胶囊）**：把顶栏 `btnTopFeedback` 由"纯 icon"升级为"文字胶囊按钮"（icon + "反馈建议"文案，44dp 高，品牌色底 `lga_pill_cta` 风格），与 `btnTopSettings` 并列置于顶栏右侧；点击仍弹 `showFeedbackDialog()`。页脚 `tvMarqueeFeedback` 保留为次级入口（版本号随之显示 v1.0）——双入口共存但主入口明确在顶部
- **方案 B（hero 区 + 页脚收敛）**：在 Hero 卡 CTA 行（`btnHeroPlay`/`btnListeningStats` 同一行或下一行）新增"反馈建议"文字胶囊按钮，视觉层级高于页脚；页脚 `tvMarqueeFeedback` 由"玻璃胶囊卡"降级为纯文字链接或直接移除（视用户对"底下不要"的态度，待确认 Q1）
- 两方案均**不得删改** `showFeedbackDialog()` 内的 QQ 群号 1070171969、二维码、加群链接（功能内容）
- 版本号：`app/build.gradle.kts:26` `versionName = "3.9.0"` → `"1.0"`（versionCode 保持 30900 单调递增）；`InfoPagerAdapter` 更新日志最新条目已是 v1.0.0，保持与 1.0 对齐即可（如用户希望精确 "v1.0" 字样可在 Q1 附带确认，但语义已对齐）

**优先级**：P0（用户明确指令 + AGENTS.md 强约束）

**验收标准**
- 首屏（不滚动）顶部可见"反馈建议"入口（文字或 icon+文字），触控区 ≥44dp，对比度 ≥3:1
- 点击任一反馈入口弹 `showFeedbackDialog()`，QQ 群 1070171969 不变
- `grep -rn "3.9.0" app/src/main` 用户可见路径 0 命中（`InfoPagerAdapter` 更新日志历史条目如含 3.9.0 属历史记录，需在 Q1 确认保留策略）
- 关于页/设置页版本显示"版本 1.0"

---

### ② 资料库优化：歌单展示与进入流程（P0，方案待确认）

**现状（Grep 定位）**
- 资料库结构（`fragment_library.xml` 自上而下）：统计卡 `cardProfile`/`statsRow` → 快捷 chips → 已收藏歌曲 `rvFavorites` → 网易云收藏歌曲 `rvNeteaseSongs` → QQ 收藏歌曲 `rvQqSongs` → 网易云收藏歌单 `layoutNeteasePlaylists`/`rvNeteasePlaylists`（L455-500）→ QQ 收藏歌单 `layoutQqPlaylists`/`rvQqPlaylists`（L502-547）→ 最近播放 → 本地音乐 → 更多
- 歌单区块形态：`LibraryFragment.setupNeteasePlaylists`（L379-388）/`setupQqPlaylists`（L392-401）均用 `ChartAdapter(itemLayout=R.layout.item_chart_row)` + `LinearLayoutManager`；`item_chart_row.xml` 为 48dp 圆角封面 + 歌单名 + 副标题 + chevron 的长条行（44-56dp 高，玻璃卡）
- 歌单点击行为：`ChartAdapter.onItemClick → openPlaylist(chart)`（L404-412）→ `startActivity(SongListActivity)`（歌单详情页）→ 在详情页内播放
- **用户痛点**："歌单一个歌单排列 → 点进去 → 详情里再播放"——即**歌单区块为"长条行列表"、要听必须先进详情页再播放**，层级深、列表长显得乱
- `LibraryFragment.kt:21` import `GridLayoutManager` 存在但实际歌单用 Linear（历史遗留 import，可在实施时清理）

**目标**
- 让"听一个歌单"更直接：减少"列表 → 详情 → 播放"的层级；同时保持歌单详情浏览能力
- 资料库整体视觉不再"一个歌单一个歌单排排列"的杂乱感

**方案建议（2-3 个选项，待确认 Q2 由用户拍板）**

| 方案 | 核心改动 | 目标路径 | 工作量/风险 |
|---|---|---|---|
| **方案 A：歌单区块改"分组折叠 + 行内可播"** | 网易云/QQ 两个歌单区块合并为"收藏歌单"一个区块（平台用角标/副标题区分）；每行右侧加"▶ 播放"按钮，点播放直接播整张歌单（进播放器），点行主体仍进详情 | 歌单 → 播放 = 2 步（选单即播）；想浏览再进详情 | 小-中；动 ChartAdapter 行布局 + LibraryFragment 合并区块 |
| **方案 B：歌单行点击即播 + 详情入口降级** | 歌单行默认点击 = 直接播放整张歌单（进播放器）；详情浏览改为行内"详情"小图标/长按进入 SongListActivity | 歌单 → 播放 = 1 步（点即播） | 中；改变用户习惯，需引导提示 |
| **方案 C：信息架构重组（推荐）** | 资料库顶部加"歌曲 / 歌单 / 更多"三类分组切换（Segmented/Tab 或折叠头部）；歌单类内 网易云/QQ 合并展示 + 行内可播；歌曲类保持 5 类长条 | 整体信息密度降低，歌单 → 播放 = 2 步 | 中-大；涉及布局重构，动效需沿用 LGA stagger |

**我的倾向**：方案 C 最能根治"显得乱"（信息架构重组 + 行内可播），方案 A 为低成本折中。**必须由用户在 Q2 拍板。**

**优先级**：P0（用户明确反馈）

**验收标准（按所选方案微调）**
- 选定方案落地后，"听一个歌单"可达 ≤2 步（列表 → 播放）
- 网易云/QQ 歌单分类零串台（平台标识清晰）
- 收藏歌曲/历史/本地/更多功能零丢失
- 真机滚动流畅（复用 `StaggerItemAnimator`），C1 文案不触碰

---

### ③ 删除「我的」tab，回归 3 tab（P0）

**现状（Grep 定位）**
- 底部导航 4 入口：`res/menu/bottom_nav_menu.xml` L16-19 `nav_profile`；横屏 NavigationRail 4 入口：`res/menu/nav_rail_menu.xml` L16-19 `nav_profile`
- `MainActivity.kt` 全部 `nav_profile` 映射（需逐一移除）：
  - L271 `3 -> R.id.nav_profile`（startPosition when）
  - L727 navRail 监听 `R.id.nav_profile -> startActivity(SettingsActivity)`
  - L739 / L746 `updateNavSelection` 两处 `3 -> R.id.nav_profile`
  - L879 onPageSelected `3 -> R.id.nav_profile`
  - L904 `R.id.nav_profile -> -1`
  - L909-910 `if (item.itemId == R.id.nav_profile) startActivity(SettingsActivity)`
- `MainPagerAdapter.kt` `getItemCount()=3`（首页/搜索/资料库）——**「我的」本就不在 ViewPager 内**，仅靠菜单项映射跳 SettingsActivity，删除菜单项 + 映射即完成，不动 adapter
- 设置入口现状：
  - 资料库顶栏 `btnSettings`（`fragment_library.xml:868-873`）：**仅有 `LgaMotion.popIn` 动画（LibraryFragment.kt:198-200），无点击监听** → 删除「我的」后若不加监听，资料库设置入口会失效（**关键风险点**）
  - 首页顶栏 `btnTopSettings`（HomeFragmentV3.kt:220-226）：已有 `startActivity(SettingsActivity)`，正常
- `activity_settings.xml:34` 顶栏 `app:title="@string/nav_profile"`（"我的"）→ 删 tab 后标题语义需改"设置"
- `strings.xml:11` `nav_profile="我的"` → 移除 tab 后不再被菜单引用（SettingsActivity 标题若改用新串则此串可保留不删，遵循 C3 资源保留惯例）

**目标**
- 底部导航 + 横屏 NavigationRail 回归 **3 tab：发现 / 搜索 / 资料库**
- 设置入口保留且可用：资料库顶栏齿轮 + 首页顶栏齿轮
- SettingsActivity 回归"设置界面"语义（标题"设置"，不再以"我的"个人中心自居）

**方案建议**
- 移除菜单项：`bottom_nav_menu.xml` 删 L16-19；`nav_rail_menu.xml` 删 L16-19
- 移除映射：`MainActivity.kt` L271/L727/L739/L746/L879/L904/L909-910 全部 `nav_profile` 分支删除（保留 0/1/2 三档；L909-910 简化为 `viewPager.setCurrentItem(position, true)` 或直接 else 分支）
- **补齐资料库设置入口**：`LibraryFragment.kt` 给 `btnSettings` 加 `setOnClickListener { startActivity(Intent(requireContext(), SettingsActivity::class.java)) }`（P0 关键，避免设置入口只剩首页一处）
- 标题语义：`activity_settings.xml:34` `app:title` 改为新串 `settings_title="设置"`（或复用 `library_settings="设置"` 已有串）；`nav_profile` 串按 C3 保留不删
- 设置界面回归优化（既然设置成为唯一设置入口，可顺带优化）：
  - 顶部用户信息卡 `cardSetProfile`（⑤ 改造成果：真实头像/昵称/登录态）**保留**——它是"账号/登录管理"合理入口，不是"我的页"本身
  - ⑥ 个性化设置分组（频谱/转场/低动效开关）**保留**——仍在 SettingsActivity 内，不依赖 tab
  - 设置内"我的"相关文案/动效若引用 `nav_profile` 语义需顺带修正（Grep 复核）

**优先级**：P0（用户明确指令）

**验收标准**
- 底部导航与横屏 NavigationRail 均仅 3 项（发现/搜索/资料库），无 `nav_profile`
- `grep -rn "nav_profile" app/src/main` 0 命中（菜单/代码全清；`strings.xml` 保留串可豁免并在注释说明）
- 资料库顶栏齿轮点击 → SettingsActivity 正常；首页顶栏齿轮点击 → SettingsActivity 正常
- SettingsActivity 标题显示"设置"；设置内用户信息卡、个性化开关、去 PRO 成果不回退
- 启动快捷方式（shortcuts.xml `nav_to=library`）仍指向资料库 tab，功能正常

---

## 3. 冲突 / 连带

| # | 依赖/冲突 | 说明 | 处理 |
|---|---|---|---|
| D1 | ① ↔ AGENTS.md 版本强约束 | versionName 改 1.0 是强约束落地的工程兑现；`InfoPagerAdapter` 更新日志最新条目已 v1.0.0 | build.gradle 单点改 versionName；日志保持 v1.0.0（如需精确 v1.0 字样 Q1 确认） |
| D2 | ① ↔ 8 项改进① | 改进①已强化反馈双入口（顶栏品牌 icon + 页脚玻璃胶囊卡）；本轮用户仍觉得"在底下" | 保留 showFeedbackDialog 功能；主入口明确上移强化，页脚降级/保留二选一（Q1） |
| D3 | ② ↔ 8 项改进④ | 改进④把资料库歌单从 2 列网格改为 5 类长条行；本轮用户对"歌单排排列 + 进详情才播"不满 | 在 ④ 成果基础上叠加"行内可播 / 分组重组 / 点即播"（Q2 选定），不推翻长条行成果 |
| D4 | ③ ↔ 8 项改进⑤⑥ | ⑤ 把 SettingsActivity 改造成"我的"个人中心（真实用户卡 + 分组设置）；⑥ 新增个性化开关。本轮删「我的」tab 后，这些**改造内容可回收保留**（不是重做） | cardSetProfile 用户卡保留为账号入口；⑥ 开关保留；仅删菜单项 + 映射 + 标题语义改"设置" |
| D5 | ③ ↔ C6 / C3 | 删除 `nav_profile` 菜单与映射属既有文件修改；`strings.xml nav_profile` 串按 C3 保留不删；新增代码只落既有目录 | 不新建平级包；资源保留注释说明 |
| D6 | ③ ↔ G3 快捷方式 | `shortcuts.xml` 的 `nav_to=library` 指向资料库 tab（收藏/历史/本地），不受删 tab 影响 | 保持；实施时 Grep 复核无 nav_profile 引用 |
| D7 | ② ↔ C1 | 资料库歌单行/区块文案（"收藏歌单""播放"等）非 C1 撒娇文案，可改 | 仅改资料库功能文案，不触碰 16 处 emoji 文案 |

---

## 4. 需求池汇总

### P0 · Must have

| ID | 需求 | 核心验收 |
|---|---|---|
| P0-1 | 反馈入口置顶强化（①，A/B 方案 Q1 定） | 首屏顶部见"反馈建议"；弹窗功能不变 |
| P0-2 | versionName 3.9.0 → 1.0（①） | 全部用户可见版本文案 = 1.0；3.9.0 可见路径 0 命中 |
| P0-3 | 资料库歌单优化（②，A/B/C 方案 Q2 定） | 听歌单 ≤2 步；分类零串台；功能零丢失 |
| P0-4 | 删「我的」tab 回归 3 tab（③） | 菜单/映射全清；3 tab 正常 |
| P0-5 | 资料库设置入口补监听（③ 关键风险） | `btnSettings` 点击 → SettingsActivity |
| P0-6 | SettingsActivity 标题"我的"→"设置"（③） | 标题语义回归设置 |

### P1 · Should have

| ID | 需求 | 核心验收 |
|---|---|---|
| P1-1 | 设置界面回归优化（③ 连带）：用户信息卡保留 + ⑥ 开关保留 | 设置页信息卡/个性化开关可见可用 |
| P1-2 | 历史遗留清理：`LibraryFragment.kt:21` 未用 `GridLayoutManager` import | 移除未用 import，detekt 不新增告警 |

---

## 5. 待确认问题（4 条）

| # | 问题 | 影响 | 我的倾向 |
|---|---|---|---|
| Q1 | **反馈入口形态**：A. 顶栏"文字胶囊"为主入口、页脚保留次级；B. Hero 区文字胶囊、页脚降级/移除？页脚 `tvMarqueeFeedback` 上"v3.9.0"历史记录是否允许保留在更新日志内（对外仅显示 1.0）？ | ① 改动范围、版本显示口径 | 倾向 **A**：顶栏文字胶囊 + 页脚保留次级（双保险）；更新日志历史条目允许保留但最新条目对齐 1.0 |
| Q2 | **资料库方案拍板（必须选）**：A. 歌单区块合并 + 行内"▶ 播放"；B. 歌单行点击即播、详情降级为图标；C. 资料库"歌曲/歌单/更多"分组重组 + 行内可播？ | ② 全部工作量与交互形态 | 倾向 **C**（最根治"乱"），A 为低成本折中 |
| Q3 | **删「我的」后，SettingsActivity 顶部用户信息卡**（⑤ 改造的 `cardSetProfile`：头像/昵称/登录态）是否保留在设置页顶部？ | ③ 设置页形态 | 倾向**保留**（它是账号/登录管理入口，不是"我的页"本身），仅标题改"设置" |
| Q4 | **版本显示口径**：对外统一显示 "v1.0" 还是 "1.0"（`setting_version` 现为 "版本 %s" → 版本 1.0；反馈页脚现为 "／ v1.0"）？ | ① 文案一致性 | 倾向**统一 "1.0"**：页脚去掉 "v" 前缀（`append(" ／ 1.0")` 或 `append(" ／ v").append(version)` 中 version 已为 "1.0" 时显示 "v1.0"，建议统一为无 v 前缀），设置页保持 "版本 1.0" |

---

> **文档状态**：待交付总监（齐活林）拍板 Q1–Q4 后，交软件架构师进入阶段 2 增量架构与任务分解。
