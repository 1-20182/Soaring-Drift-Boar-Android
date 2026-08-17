# MelodyFlow · 第三轮增量架构设计与任务分解（反馈入口置顶 / 版本 1.0 / 资料库 C 重组 / 删「我的」tab）

> **文档版本** v1.0 ｜ **作者** 高见远（软件架构师）｜ **阶段** SOP 阶段 2 · 第三轮增量架构
> **上游依据** `docs/lga-redesign/05-PRD-round3.md`（许清楚 · 第三轮增量 PRD，Q1–Q4 已由交付总监齐活林拍板）
> **下游交付** 软件工程师（阶段 3 实现）→ 软件测试工程师（阶段 4 真机验证）
> **方法** 分段 Read + Grep 精准定位现状，未通读大文件；本次为**增量架构**，只描述差量

---

## 0. 拍板决策（输入，不可变更）

| 编号 | 决策 |
|---|---|
| Q1 | 反馈入口形态 = **顶栏文字胶囊**（品牌色 icon+「反馈建议」）；页脚 `tvMarqueeFeedback` 保留为次级小字 |
| Q2 | 资料库方案 = **C 信息架构重组**：歌曲/歌单/更多分组更清晰 + 歌单行内可直接播放 |
| Q3 | SettingsActivity `cardSetProfile` 用户卡**保留**为账号入口；⑤⑥ 改造内容回收保留；只删菜单项+映射+标题改「设置」 |
| Q4 | 版本显示统一 **"1.0"**（去掉 v 前缀；反馈入口/关于页/设置页均显示 "1.0"） |
| 硬约束 | C1 文案锁死 · C6 目录扁平 · 6 决策不变 · AGENTS.md 版本强约束 · 无 Compose/无第三方 blur · `dialog_player_more.xml`/`feedback_banner_pulse.xml` 保留 |

---

## 1. 实现方案

### ① 反馈入口置顶（顶栏文字胶囊）+ 版本统一 1.0（P0）

**现状（已确认）**
- `fragment_home_v3.xml` L820-830：`btnTopFeedback` 为 **ImageView**（44dp 品牌色 icon，`lga_icon_feedback_brand` + `ic_lga_feedback`），与 `btnTopSettings` 并列于顶栏右侧
- `fragment_home_v3.xml` L767-789：页脚 `tvMarqueeFeedback` 玻璃胶囊卡（`lga_pill_cta` 背景 + icon + "反馈建议 · 点这里加入 QQ 群"）
- `HomeFragmentV3.kt` L213-219：`btnTopFeedback` 已绑定 `attachPressIcon` + `rippleOut` + `showFeedbackDialog()`
- `HomeFragmentV3.kt` L594-601：`setupMarqueeFeedback` 读 `packageManager.versionName`，拼接 `" ／ v" + version` → 当前显示 "反馈建议 · QQ 群 1070171969 ／ v3.9.0"
- 版本真源：`app/build.gradle.kts` L26 `versionName="3.9.0"`；`SettingsActivity` L1198 / `MainActivity` L382 / `UpdateChecker` L127 均用 `BuildConfig.VERSION_NAME`
- `InfoPagerAdapter.kt` L121 更新日志最新条目已为 `v1.0.0 正式版 (2026-08-09)`，L159 分隔线后为开发阶段历史（含 v3.9.0）

**方案（Q1 顶栏文字胶囊 + Q4 统一 "1.0"）**
1. **`app/build.gradle.kts` L26**：`versionName = "3.9.0"` → `"1.0"`（versionCode 30900 不变，满足单调递增）
2. **`fragment_home_v3.xml` L820-830**：`btnTopFeedback` 由 ImageView 改为 **MaterialTextView 文字胶囊**：
   - `wrap_content` 宽 / 40dp 高（内 padding 保证触控 ≥44dp），`background="@drawable/lga_pill_cta"`（**复用既有品牌色玻璃胶囊**，零新增 drawable），`drawableStart="@drawable/ic_lga_feedback"` + `drawablePadding="6dp"` + `drawableTint="@color/lga_text_on_brand"`
   - `text="反馈建议"`、`textColor="@color/lga_text_on_brand"`、`textSize=13sp`、`textStyle=bold`、`clickable/focusable=true`
   - 与 `btnTopSettings` 之间 `marginEnd` 保留；`contentDescription="反馈建议"`
3. **`HomeFragmentV3.setupTopBar` L213-219**：绑定逻辑**保持不动**——`LgaMotion.attachPressIcon(this)`/`rippleOut(this)` 签名均为 `View`（已确认 LgaMotion.kt L134/L142），MaterialTextView 兼容；点击仍 `showFeedbackDialog()`。仅当 binding 类型推断报错时补类型适配（ImageButton→TextView）
4. **`HomeFragmentV3.setupMarqueeFeedback` L598-601**：
   - 版本真源统一：`packageManager.versionName` → `BuildConfig.VERSION_NAME`（同值，单一来源更稳）
   - 去 "v" 前缀：`append(" ／ v").append(version)` → `append(" ／ ").append(version)` → 显示 "反馈建议 · QQ 群 1070171969 ／ 1.0"
5. **`SettingsActivity.setupVersionDisplay` L1198**：已是 `getString(R.string.setting_version, BuildConfig.VERSION_NAME)` → 自动显示 "版本 1.0"，**零代码改动**（可加注释说明正式版口径）
6. **`InfoPagerAdapter.kt`**：**不改**。最新条目 v1.0.0 已对齐；v3.9.0 位于 "开发阶段历史记录" 分隔线后，属历史记录保留（待明确 #3 最终确认）
7. **`MainActivity` L382 / `UpdateChecker` L127**：均用 `BuildConfig.VERSION_NAME`，自动生效，**零代码改动**

**版本显示口径决策**：以 **`BuildConfig.VERSION_NAME` 为唯一真源（单点改 build.gradle）**，显示层统一去 "v" 前缀。**不硬编码 "1.0" 到多处**——避免未来版本号变更漏改。全工程仅 `HomeFragmentV3.setupMarqueeFeedback` 一处显示层需去前缀（设置页 "版本 %s" 本就无 v 前缀），收敛成本最低。

**验收**：`grep -rn "3.9.0" app/src/main` 用户可见路径 0 命中（InfoPagerAdapter 历史分隔线后豁免）；首屏顶部见"反馈建议"文字胶囊；点击弹既有反馈弹窗；页脚显示 "／ 1.0"；设置页显示 "版本 1.0"。

---

### ② 资料库 C 信息架构重组（歌曲/歌单/更多分组 + 歌单行内直接播放）（P0）

**现状（已确认）**
- `fragment_library.xml` 自上而下：统计卡 → 快捷 chips → 已收藏 `rvFavorites` → 网易云歌曲 `rvNeteaseSongs` → QQ 歌曲 `rvQqSongs` → 网易云歌单 `layoutNeteasePlaylists/rvNeteasePlaylists`（L455-500）→ QQ 歌单 `layoutQqPlaylists/rvQqPlaylists`（L502-547）→ 最近播放 → 本地 → 更多
- 歌单区块：`LibraryFragment.setupNeteasePlaylists`（L379-388）/`setupQqPlaylists`（L392-401）均用 `ChartAdapter(itemLayout=R.layout.item_chart_row)` + `LinearLayoutManager`；`onItemClick → openPlaylist(chart)` → `startActivity(SongListActivity)` 进详情页再播放
- `item_chart_row.xml`：`ivIcon(48dp) + tvName + tvSubtitle + ivChevron`，ChartAdapter 绑定零额外逻辑
- `ChartAdapter.kt`：构造 `(onItemViewClick, itemLayout, onItemClick)`，bind 时 `itemView.setOnClickListener → animatePress + onItemClick + onItemViewClick`；无行内播放回调
- `Chart` 模型（Song.kt L106-109）：`id / name / server`（server="netease"/"tencent" 可作平台角标）

**方案（Q2 已拍板 C：信息架构重组）**

**交互决策（核心）**：
- **歌单行主体点击 → 仍进详情页**（SongListActivity，保留浏览能力）
- **歌单行内新增「▶ 播放」按钮 → 直接播放整张歌单**（目标路径 2 步：列表 → 播放，根治"要进详情才播"）
- 双路径天然隔离：`btnPlay` 子 View 消费点击（`btnPlay.setOnClickListener` 优先，父 `itemView.setOnClickListener` 不触发），零手势冲突
- **分组形态 = 常驻分组标题**（「歌曲」「歌单」「更多」），不引入 Tab/Segmented 切换（避免新增折叠/切换动效，超出既有 82 动效体系；见待明确 #1）

**分组结构（fragment_library.xml 重组，自上而下）**：
1. 统计卡 `cardProfile/statsRow` —— 不变
2. 快捷 chips —— 不变
3. **「歌曲」分组标题**（新增 `tvGroupTitleSongs`）+ 已收藏 / 网易云歌曲 / QQ 歌曲 3 个长条区块 —— 原样保留
4. **「歌单」分组标题**（新增 `tvGroupTitlePlaylists`）+ **合并歌单区块 `layoutPlaylists`**（新增，替代 `layoutNeteasePlaylists` + `layoutQqPlaylists` 两区块）：单个 `rvPlaylists` + `tvPlaylistsEmpty`
5. **「更多」分组标题**（新增 `tvGroupTitleMore`）+ 最近播放 / 本地 / 更多 —— 原样保留

**歌单合并逻辑（LibraryFragment）**：
- 单一 `ChartAdapter(itemLayout=R.layout.item_chart_row, onItemClick=openPlaylist, onPlayClick=playPlaylist)` 驱动 `rvPlaylists`
- 合并列表：`state.neteasePlaylists + state.qqPlaylists`（网易云在前，保持既有视觉顺序）
- 空态：两平台全空 → `layoutPlaylists` GONE；任一非空 → VISIBLE + `submitList(合并列表)`（单平台空天然只显示非空方）
- 平台区分：行内平台角标 `tvSource`，复用 SongAdapter「音源 A/音源 B」通用称呼 + 品牌色（netease=音源 A/红 0xFFE60026、tencent=音源 B/绿 0xFF31C27C）——与歌曲行视觉语言一致（既有红线通用称呼）

**item_chart_row.xml 改造**：
- 保留 `ivIcon/tvName/tvSubtitle/ivChevron`（ChartAdapter 既有绑定零破坏）
- 新增 `btnPlay`（MaterialImageButton/ImageButton，44dp 触控，品牌色 ▶ 播放胶囊；复用 `ic_play` 或新增 `ic_lga_play` 矢量），置于 `ivChevron` 左侧
- 新增 `tvSource`（平台角标，9sp 圆角色块，与 SongAdapter.applySourceLabel 同款）

**ChartAdapter.kt 改造（向后兼容）**：
- 新增构造参数 `onPlayClick: ((Chart) -> Unit)? = null`（默认 null，既有调用方零改动）
- bind 中：`itemView.findViewById<View>(R.id.btnPlay)?.setOnClickListener { animatePress(it); onPlayClick?.invoke(chart) }`（null 安全，兼容 item_chart 等其他 itemLayout）
- bind 中：`itemView.findViewById<TextView>(R.id.tvSource)?.let { applySourceLabel(it, chart.server) }`（平台角标，null 安全）
- `ChartDiffCallback` 不变

**行内播放数据流（LibraryFragment.playPlaylist，与 SongListActivity.loadPlaylistSongs+playSong 同构，零新 API）**：
```
点击 ▶ → lifecycleScope.launch { repository.getPlaylistTracksWithAuth(chart.server, chart.id) }
  → Success(songs) 且非空：
      repository.setPendingPlaylist(songs)
      PlayerActivity(song=songs[0], clickIndex=0, FLAG_ACTIVITY_SINGLE_TOP)
      —— 走 LgaTransitionController.launch（640ms reveal 进 + 封面共享元素 FLIP，封面取行内 ivIcon）
  → Error/空：Toast「暂无歌曲数据」（与 SongListActivity 空态语义一致，文案可复用）
```
- 6 决策不变：转场 640ms 进 / 播放页始终视频 / MiniPlayer 封面坐标 Intent 等全保留
- 播放中反馈（P1 可选）：`refreshPlaying()` 已由 `ACTION_SONG_CHANGED` 驱动，本轮仅需保证返回资料库后既有刷新逻辑不回归

**LibraryFragment.kt 改造清单**：
- `bindViews`：`layoutNeteasePlaylists/rvNeteasePlaylists/tvNeteasePlaylistsEmpty/layoutQqPlaylists/rvQqPlaylists/tvQqPlaylistsEmpty` → `layoutPlaylists/rvPlaylists/tvPlaylistsEmpty`；新增分组标题引用（如需动效）
- `setupNeteasePlaylists()`/`setupQqPlaylists()` → `setupPlaylists()`（单 ChartAdapter：onItemClick=openPlaylist、onPlayClick=playPlaylist）
- `observeViewModel`：两平台可见性逻辑 → 合并列表逻辑
- `setupLgaMotion` L203-211：`enterSequence` 参数 `layoutNeteasePlaylists/layoutQqPlaylists` → `layoutPlaylists` + 新分组标题（沿用既有 riseIn stagger，封顶 320ms）
- 新增 `playPlaylist(chart)`（行内播放数据流，见上）
- `openPlaylist()` 不变（进详情）
- L21 清理未用 `GridLayoutManager` import（P1-2）
- **`btnSettings` 补点击监听**（P0 关键）：L198-200 `val btnGear = view.findViewById<View>(R.id.btnSettings)` 后追加 `btnGear.setOnClickListener { startActivity(Intent(requireContext(), SettingsActivity::class.java)) }`（现有仅 `LgaMotion.popIn(btnGear)` 无监听，删「我的」后必须补齐，否则设置入口失效）

**验收**：资料库三组标题清晰；歌单组网易云/QQ 合并、平台角标区分、分类零串台；行内 ▶ 点击 → 2 步播放整单；行主体点击 → 仍进详情；收藏/历史/本地/更多零丢失；C1 文案 0 触碰；资料库顶栏齿轮 → SettingsActivity 正常；真机滚动流畅（复用 StaggerItemAnimator）。

---

### ③ 删除「我的」tab 回归 3 tab + 设置入口补齐（P0）

**现状（已确认）**
- `bottom_nav_menu.xml` L16-19 `nav_profile`；`nav_rail_menu.xml` L16-19 `nav_profile`
- `MainActivity.kt` 7 处 `nav_profile` 映射：L271 / L727 / L739 / L746 / L879 / L904 / L909-910
- `LibraryFragment.kt` L198-200：`btnSettings` 仅 `popIn` 动画、**无点击监听**（P0 关键风险）
- `activity_settings.xml` L34：`app:title="@string/nav_profile"`（"我的"）
- `strings.xml` L11 `nav_profile="我的"`；L23 `library_settings="设置"`（已有串）
- `MainPagerAdapter.getCount()=3`：**「我的」本不在 ViewPager 内**，删菜单项+映射即完成，adapter 不动
- `shortcuts.xml`：`nav_to=library` 指向资料库 tab，不受删 tab 影响

**方案**：
1. **`bottom_nav_menu.xml`**：删 L16-19 `nav_profile` item → 3 tab：发现/搜索/资料库
2. **`nav_rail_menu.xml`**：删 L16-19 `nav_profile` item → 3 tab（保留 L20-25 音迹 TODO 注释）
3. **`MainActivity.kt`** 删 7 处 `nav_profile` 映射：
   - L271 `3 -> R.id.nav_profile` 删除（startPosition when 只剩 0/1/2）
   - L727 `R.id.nav_profile -> startActivity(SettingsActivity)` 删除（navRail 监听 when 只剩 3 项）
   - L739 / L746 `3 -> R.id.nav_profile` 删除（updateNavSelection 两处）
   - L879 `3 -> R.id.nav_profile` 删除（onPageSelected）
   - L904 `R.id.nav_profile -> -1` 删除（setupBottomNav when）
   - L909-910 `if (item.itemId == R.id.nav_profile) startActivity(...) else viewPager.setCurrentItem(position, true)` → **简化为 `viewPager.setCurrentItem(position, true)`**（position 恒 0/1/2，`playTabSwitchMotion` 保留）
4. **`activity_settings.xml` L34**：`app:title="@string/nav_profile"` → `@string/library_settings`（"设置"，复用已有串零新增）
5. **`strings.xml` L11**：`nav_profile="我的"` 按 C3 保留不删，加 XML 注释 `<!-- 已无菜单引用（round3 删「我的」tab），保留避免资源清理误伤 -->`
6. **`LibraryFragment.kt` `btnSettings` 补监听**（P0 关键，见 ②）
7. **`shortcuts.xml`**：保持不动；实施时 `grep -rn "nav_profile" app/src/main` 复核代码 0 命中

**设置唯一入口确认**：删 tab 后设置入口 = **首页顶栏齿轮（已有）+ 资料库顶栏齿轮（本轮补监听）**。SettingsActivity 内部 ⑤⑥ 改造内容（cardSetProfile 用户卡 + 频谱/转场/低动效 3 个性化开关）**全部保留**，仅标题语义改「设置」。

**验收**：底部导航 + NavigationRail 均仅 3 项；`grep -rn "nav_profile" app/src/main` 代码 0 命中（strings 保留串豁免）；3 tab 切换正常（含快捷方式 nav_to=library）；资料库齿轮 + 首页齿轮 → SettingsActivity 正常；SettingsActivity 标题「设置」、用户卡/个性化开关/去 PRO 成果不回退。

---

## 2. 文件清单

### 新增（可选，优先复用既有资源）
| 文件 | 说明 |
|---|---|
| `app/src/main/res/drawable/lga_pill_feedback_top.xml` | **可选**：顶栏胶囊背景。若复用 `lga_pill_cta` 则零新增（推荐） |

### 修改（11 个）
| # | 文件 | 改动 |
|---|---|---|
| M1 | `app/build.gradle.kts` | L26 `versionName="3.9.0"` → `"1.0"` |
| M2 | `app/src/main/res/layout/fragment_home_v3.xml` | L820-830 `btnTopFeedback` ImageView → MaterialTextView 文字胶囊 |
| M3 | `app/src/main/java/com/melodyflow/app/ui/HomeFragmentV3.kt` | `setupTopBar` 类型兼容（如需）；`setupMarqueeFeedback` L598-601 版本真源改 `BuildConfig.VERSION_NAME` + 去 "v" 前缀 |
| M4 | `app/src/main/res/menu/bottom_nav_menu.xml` | 删 L16-19 `nav_profile` |
| M5 | `app/src/main/res/menu/nav_rail_menu.xml` | 删 L16-19 `nav_profile` |
| M6 | `app/src/main/java/com/melodyflow/app/ui/MainActivity.kt` | 删 7 处 `nav_profile` 映射；L909-910 简化 |
| M7 | `app/src/main/res/layout/activity_settings.xml` | L34 `app:title` → `@string/library_settings` |
| M8 | `app/src/main/res/layout/fragment_library.xml` | 分组标题「歌曲/歌单/更多」；歌单两区块合并为 `layoutPlaylists`；`btnSettings` 不变 |
| M9 | `app/src/main/res/layout/item_chart_row.xml` | 新增 `btnPlay` + `tvSource`（保留 ivIcon/tvName/tvSubtitle/ivChevron） |
| M10 | `app/src/main/java/com/melodyflow/app/adapter/ChartAdapter.kt` | 新增 `onPlayClick` 参数 + `btnPlay` 绑定 + `tvSource` 平台角标（均 null 安全） |
| M11 | `app/src/main/java/com/melodyflow/app/ui/LibraryFragment.kt` | 歌单合并 `setupPlaylists()` + `playPlaylist()` + `btnSettings` 监听 + 空态逻辑 + 清理 `GridLayoutManager` import |
| M12 | `app/src/main/res/values/strings.xml` | L11 `nav_profile` 加保留注释（可选新增「反馈建议」串；项目硬编码惯例可不用） |

### 验证（零改动）
| 文件 | 说明 |
|---|---|
| `MainActivity.kt` L382 / `UpdateChecker.kt` L127 / `SettingsActivity.kt` L1198 | 均用 `BuildConfig.VERSION_NAME`，versionName=1.0 自动生效 |
| `InfoPagerAdapter.kt` | 最新条目 v1.0.0 已对齐；历史 v3.9.0 保留分隔线后 |
| `MainPagerAdapter.kt` | getCount=3 不动 |
| `shortcuts.xml` | nav_to=library 指向资料库 tab，不动 |

---

## 3. 类图 / 接口（Mermaid）

```mermaid
classDiagram
    class HomeFragmentV3 {
        -binding: FragmentHomeV3Binding
        +setupTopBar()
        +setupMarqueeFeedback()
        +showFeedbackDialog()
    }
    class MainActivity {
        +viewPager: ViewPager2
        -bottomNav: BottomNavigationView
        -navigationRail: NavigationRailView
        -setupBottomNav()
        -updateNavSelection(position: Int)
        -setupViewPager()
    }
    class LibraryFragment {
        -playlistAdapter: ChartAdapter
        -rvPlaylists: RecyclerView
        -btnSettings: View
        +setupPlaylists()
        +openPlaylist(chart: Chart)
        +playPlaylist(chart: Chart)
        +setupLgaMotion(view: View)
    }
    class ChartAdapter {
        +onItemViewClick: ((Chart, View) -> Unit)?
        +itemLayout: Int
        +onItemClick: (Chart) -> Unit
        +onPlayClick: ((Chart) -> Unit)?
        +bind(chart: Chart)
        -animatePress(view: View)
    }
    class Chart {
        +String id
        +String name
        +String server
    }
    class SongAdapter {
        +onItemClick: (Song, Int) -> Unit
        +setPlayingId(id: String?)
        +sourceMeta(source: String): Pair<String, Int>?
    }
    class MusicRepository {
        +getPlaylistTracksWithAuth(server: String, id: String): ApiResult
        +setPendingPlaylist(songs: List<Song>)
    }
    class PlayerActivity
    class SongListActivity
    class SettingsActivity
    class LgaTransitionController {
        +launch(activity, coverView, intent)
        +launch(activity, intent)
    }

    LibraryFragment --> ChartAdapter : 驱动 rvPlaylists（onItemClick=openPlaylist, onPlayClick=playPlaylist）
    LibraryFragment --> MusicRepository : getPlaylistTracksWithAuth / setPendingPlaylist
    LibraryFragment --> LgaTransitionController : 行内播放转场（640ms + 封面 FLIP）
    LibraryFragment --> PlayerActivity : 行内播放（song=songs[0]）
    LibraryFragment --> SongListActivity : 行主体进详情（chart_id/name/server/is_playlist）
    LibraryFragment --> SettingsActivity : btnSettings 补监听（P0）
    ChartAdapter --> Chart : ListAdapter<Chart>
    ChartAdapter ..> SongAdapter : tvSource 平台角标同款（音源 A/B）
    HomeFragmentV3 --> SettingsActivity : btnTopSettings 既有入口
    HomeFragmentV3 --> MainActivity : ViewPager2 tab 0
    MainActivity --> LibraryFragment : tab 2（3 tab 之一）
```

**接口要点**
- `ChartAdapter` 构造签名（改造后）：`ChartAdapter(onItemViewClick: ((Chart, View) -> Unit)? = null, itemLayout: Int = R.layout.item_chart, onItemClick: (Chart) -> Unit, onPlayClick: ((Chart) -> Unit)? = null)` —— **新增参数放末尾且默认 null**，既有调用方（排行榜/搜索等使用 item_chart 的）零改动
- `LibraryFragment.playPlaylist(chart: Chart)`：私有方法，suspend 加载 → setPendingPlaylist → 转场进播放器
- `LibraryFragment.setupPlaylists()`：替代 setupNeteasePlaylists/setupQqPlaylists 单例装配

---

## 4. 程序调用流（Mermaid 时序图）

```mermaid
sequenceDiagram
    autonumber
    actor U as 用户
    participant H as HomeFragmentV3
    participant L as LibraryFragment
    participant C as ChartAdapter
    participant R as MusicRepository
    participant TC as LgaTransitionController
    participant P as PlayerActivity
    participant SL as SongListActivity
    participant S as SettingsActivity
    participant M as MainActivity

    %% ① 反馈胶囊
    U->>H: 点击顶栏「反馈建议」文字胶囊（btnTopFeedback）
    H->>H: LgaMotion.rippleOut(this)
    H->>H: showFeedbackDialog()
    H-->>U: BottomSheetDialog（QQ 群 1070171969 / 二维码，功能不变）

    %% ② 歌单行内播放（本轮新增核心路径）
    U->>L: 资料库「歌单」组 行内点 ▶（btnPlay）
    L->>C: onPlayClick(chart)
    C->>L: playPlaylist(chart)
    L->>R: getPlaylistTracksWithAuth(chart.server, chart.id)
    R-->>L: ApiResult.Success(songs)
    alt songs 非空
        L->>R: setPendingPlaylist(songs)
        L->>TC: launch(activity, ivIcon, PlayerActivity(song=songs[0], clickIndex=0))
        TC->>P: 640ms reveal 进 + 封面 FLIP
    else Error / 空
        L-->>U: Toast「暂无歌曲数据」
    end

    %% ③ 歌单详情（保留）
    U->>L: 歌单行主体点击
    L->>L: openPlaylist(chart)
    L->>SL: startActivity(SongListActivity)
    SL-->>U: 详情页浏览 / 列表内播放

    %% ④ 资料库设置入口（P0 补监听）
    U->>L: 顶栏 btnSettings 齿轮
    L->>S: startActivity(SettingsActivity)
    S-->>U: 标题「设置」+ 用户卡 + 个性化开关（⑤⑥ 保留）

    %% ⑤ 3 tab 导航（删 nav_profile 后）
    U->>M: 底部导航点「资料库」
    M->>M: playTabSwitchMotion + viewPager.setCurrentItem(2, true)
    M-->>U: 3 tab（发现/搜索/资料库）正常
```

**覆盖说明**：CRUD/初始化关键路径均覆盖——①反馈入口（既有弹窗不回归）、②行内播放（新增核心）、③详情浏览（保留）、④设置入口（P0 补齐）、⑤导航（删 tab 后 3 tab）。版本显示路径（build.gradle → BuildConfig → SettingsActivity/反馈页脚）为纯数据流，无需时序图。

---

## 5. 有序任务列表（含依赖与验收）

> 分组原则：按功能模块整组拆分，**3 个任务文件零重叠、可并行**；T01 为构建基线（versionName=1.0）先落地，T02/T03 依赖 T01 统一验收环境。每个任务 ≥3 个文件。

### T01 版本 1.0 收敛 + 反馈入口置顶（文字胶囊）｜P0
- **依赖**：无（首个任务，含构建配置文件）
- **文件**：`app/build.gradle.kts`（M1）、`fragment_home_v3.xml`（M2）、`HomeFragmentV3.kt`（M3）、`strings.xml`（M12 可选）
- **改动**：
  - M1：versionName "3.9.0"→"1.0"（versionCode 30900 不变）
  - M2：btnTopFeedback ImageView → MaterialTextView 文字胶囊（复用 lga_pill_cta / ic_lga_feedback / lga_text_on_brand）
  - M3：setupTopBar 类型兼容；setupMarqueeFeedback 版本真源改 BuildConfig.VERSION_NAME + 去 "v" 前缀
  - M12：可选新增「反馈建议」串或直接硬编码（项目惯例）；nav_profile 保留注释可在此或 T02
- **验收**：
  - `grep -rn "3.9.0" app/src/main` 用户可见路径 0 命中（InfoPagerAdapter 历史分隔线后豁免）
  - 首屏顶栏见「反馈建议」文字胶囊（icon+文字、品牌色、触控 ≥44dp）
  - 点击胶囊弹 `showFeedbackDialog()`，QQ 群 1070171969 不变
  - 页脚显示 "反馈建议 · QQ 群 1070171969 ／ 1.0"（无 v 前缀）；设置页显示 "版本 1.0"
  - `InfoPagerAdapter` 最新条目 v1.0.0 与 versionName 对齐（零改动确认）

### T02 删除「我的」tab 回归 3 tab + 设置标题｜P0
- **依赖**：T01（构建基线）
- **文件**：`bottom_nav_menu.xml`（M4）、`nav_rail_menu.xml`（M5）、`MainActivity.kt`（M6）、`activity_settings.xml`（M7）、`strings.xml`（M12 nav_profile 注释）
- **改动**：
  - M4/M5：删 nav_profile item → 3 tab
  - M6：删 7 处 nav_profile 映射；L909-910 简化为 `viewPager.setCurrentItem(position, true)`
  - M7：标题 nav_profile → library_settings（"设置"）
  - M12：nav_profile 串保留 + 注释
- **验收**：
  - 底部导航 + NavigationRail 均仅 3 项（发现/搜索/资料库）
  - `grep -rn "nav_profile" app/src/main` 代码 0 命中（strings 保留串豁免）
  - 3 tab 切换正常；快捷方式 nav_to=library → 资料库 tab 正常
  - SettingsActivity 标题「设置」；cardSetProfile 用户卡 + 3 个性化开关 + 去 PRO 成果保留（⑤⑥ 回收确认）
  - 首页顶栏齿轮 → SettingsActivity 正常（资料库齿轮由 T03 验收）

### T03 资料库 C 信息架构重组 + 设置入口补监听｜P0
- **依赖**：T01（构建基线）
- **文件**：`fragment_library.xml`（M8）、`item_chart_row.xml`（M9）、`ChartAdapter.kt`（M10）、`LibraryFragment.kt`（M11）
- **改动**：
  - M8：新增「歌曲/歌单/更多」分组标题；歌单两区块合并 `layoutPlaylists`（rvPlaylists + tvPlaylistsEmpty）
  - M9：item_chart_row 新增 btnPlay + tvSource（保留既有四控件）
  - M10：ChartAdapter 新增 onPlayClick（默认 null）+ btnPlay/tvSource null 安全绑定 + 平台角标（音源 A/B）
  - M11：setupPlaylists() 合并装配 + playPlaylist() 行内播放数据流 + 合并空态 + enterSequence 参数更新 + btnSettings 补监听 + 清理 GridLayoutManager import
- **验收**：
  - 资料库三组标题「歌曲/歌单/更多」清晰；歌单组网易云/QQ 合并、平台角标区分、分类零串台
  - 歌单行 ▶ → 2 步直接播放整张歌单（进播放器，640ms 转场）；行主体 → 仍进详情页
  - 收藏歌曲/历史/本地/更多功能零丢失；C1 文案 0 触碰
  - **资料库顶栏齿轮 → SettingsActivity 正常（P0 关键）**
  - GridLayoutManager 未用 import 清理，detekt 不新增告警
  - 真机滚动流畅（复用 StaggerItemAnimator）

---

## 6. 不冲突策略（跨轮约束对照）

| 约束 | 本轮处理 |
|---|---|
| **C1 文案锁死** | 16 处 emoji 撒娇文案一字不动；本轮仅新增「反馈建议」「歌曲/歌单/更多」等资料库功能文案（PRD D7 明确可改）；不触碰 HomeFragmentV3 任何撒娇文案 |
| **C6 目录扁平** | 新增资源仅可能 1 个 drawable（可选，推荐复用 lga_pill_cta 零新增）；代码零新增文件、全部修改既有；不新建子包；新增/修改均落 `ui/view/lga/`、`ui/anim/`、`res/anim/`、`res/drawable/`、`res/layout/`（item_/lga_ 前缀） |
| **6 决策不变** | 转场 640ms 进/出对称（行内播放复用 playSong 转场路径）· 播放页始终视频 · 仅浅色 · 取色 halo+scrim+控件染色 · 退出 640ms · MiniPlayer 封面坐标 Intent —— 全保留零触碰 |
| **AGENTS.md 版本强约束** | versionName="1.0"；versionCode 30900 单调递增；InfoPagerAdapter 日志与 1.0 对齐；3.9.0 禁止对外显示（历史记录保留分隔线后，待明确 #3） |
| **8 项改进回收保留** | ①反馈双入口保留升级（顶栏强化+页脚次级）；④资料库长条行保留叠加行内播放；⑤⑥ SettingsActivity 改造保留（cardSetProfile+3 开关），仅删菜单项+映射+标题改「设置」；其余改进零触碰 |
| **C3 资源保留** | `nav_profile` 串保留不删，加注释说明 |
| **无 Compose / 无第三方 blur** | 零新依赖；复用既有 View 体系 + LgaMotion + StaggerItemAnimator |

---

## 7. 待明确事项（≤3）

1. **分组切换形态**：本设计采用「常驻分组标题式重组」（歌曲/歌单/更多 3 个标题 + 歌单合并 + 行内播放），未采用 Tab/Segmented 视图切换。若用户期望"点分组标题折叠/切换视图"需再确认——将引入折叠/切换动效（超出既有 82 动效体系，需新增动效编排），改动范围显著扩大。
2. **歌单平台角标文案**：设计复用 SongAdapter「音源 A/音源 B」通用称呼 + 品牌色（与歌曲行一致、符合既有红线）。若用户更希望直白显示「网易云/QQ」，需确认（将新增平台字样串，属 strings.xml 平台字样改动，不违反 C1）。
3. **InfoPagerAdapter 历史条目**：更新日志中 `v3.9.0 (2026-08-01)` 位于 "开发阶段历史记录" 分隔线后，设计保留（对外活跃文案已无 3.9.0）。若用户要求日志内也不出现 3.9.0，需在 T01 一并处理（PM 已倾向保留，最终确认即可）。

---

> **文档状态**：待交付总监（齐活林）审阅后，交软件工程师（阶段 3）按 T01→T02/T03 实现；真机设备 `120332d0`、包 `com.melodyflow.app`。
