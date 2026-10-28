# MelodyFlow 转场关系图（orca-transition-skill 规则落地）

> 规则来源：`~/.workbuddy/skills/orca-transition-skill/references/transitions.md`（GitHub `zhenwusw/orca-ppt-skill`，原仓库名 `orca-transition-skill`）。
> 核心原则：**观众要看得见连续运动** —— 每次导航先写「两屏的关系」，再按关系选「手法」。
> 优先级链（越靠前连续运动越多）：共享元素 / 形态变换 > 一变多 / 多合一 > 放大进元素内部 > 整页推近 / 匹配放大 > 元素交接 > 遮挡剪辑。

---

## 一、手法 → MelodyFlow 落点对照

| orca 手法 | 语义（两屏关系） | MelodyFlow 落点 |
|---|---|---|
| **共享元素 / 形态变换** | 同一个东西还在，换位置/尺寸/形状（圆→圆角矩形） | 封面 morph：`LgaCoverMorph`（唯一引擎） |
| **放大进元素内部** | 钻进某个元素，它放大成下一屏 | 迷你条/列表封面 → 全屏播放页（播放页签名转场） |
| **遮挡剪辑** | 无视觉联系，换章节/话题 | 抽屉「我的」浮层、子页 push（Compose `AnimatedContent` 横滑+淡） |
| **匹配剪辑** | 形状对齐的硬切（无动画） | Tab/子页切换（壳不变、内容换，安静淡入） |
| **元素交接** | 同版式、内容顺序流动 | 列表滑动、ViewPager 类翻页（已由 `AnimatedContent` 覆盖） |

---

## 二、导航关系 → 当前手法 → 一致性

| # | 导航（上级 → 下级） | 关系 | 手法 | 状态 |
|---|---|---|---|---|
| 1 | 底部 Tab 互切（发现/搜索/资料库） | 同壳、平级 | 遮挡剪辑 / 匹配剪辑（横滑 32%+淡，320/220/170ms） | ✅ 统一 |
| 2 | 抽屉「我的」/ 子页 push | 无视觉联系 | 遮挡剪辑（横滑+淡，主页缩放避让） | ✅ 统一 |
| 3 | Splash → 引导 / 主壳 | 同位换壳 | `MfPageTransitions.fade` | ✅ 统一 |
| 4 | 首页/迷你条/列表行 → 播放页 | 封面锚点（放大进元素内部） | `LgaCoverMorph` + `EXTRA_SHARED_ENTER` | ✅ 统一（签名） |
| 5 | **列表行 → 播放页**（`SongListActivity`，原生） | 封面锚点 | `LgaCoverMorph` | ✅ **本次新增 + 真机验证**（70×70→252×252, 406ms #24） |
| 6 | **播放页 → 歌曲详情** | 封面锚点（圆→圆角矩形） | `LgaCoverMorph` 进入 | ✅ **本次新增 + 真机验证**（圆 r0→24dp, 401ms #15） |
| 7 | **歌曲详情 → 播放页** | 封面锚点 | `LgaCoverMorph` 回程（bridge） | ✅ **本次新增 + 真机验证**（35,-910,1850×490→200,377,252×252 #19） |
| 5b | **歌单详情行 → 播放页**（Compose `GlassPlaylistDetailScreen`） | 封面锚点 | `reportCoverMorphStart` 写 bridge → `LgaCoverMorph` | ✅ **本次新增 + 真机验证**（67×67→252×252, ~400ms #24） |
| 5c | **歌单详情行 → 播放页**（原生 `CustomPlaylistDetailActivity`，行点无 `coverView`） | 封面锚点 | `playSong` 从 RV holder 解析封面 → bridge → `LgaCoverMorph` | ✅ **本次新增 + 对齐**（与 `SongListActivity` 同一解析模式） |
| 8 | 歌单卡 → 歌单详情（`MyPlaylists→CustomPlaylistDetail`） | 详情页**无封面**，无共享锚点 | 遮挡剪辑（push） | ⚠️ 正确：详情页无封面可 morph，保持 push |
| 9 | 播放页 → 评论/歌词卡/跨源/钢琴卷/睡眠定时 | 功能浮层 | `MfPageTransitions.open`（主题默认） | ✅ 可接受 |
| 10 | 沉浸模式进/出 | 同 Activity 内 overlay | 无导航（overlay alpha/translation） | ✅ 不涉及转场 |

---

## 三、本次统一已落地（2026-10-09）

1. **`LgaCoverMorph`**（新文件 `anim/LgaCoverMorph.kt`）：把 `PlayerActivity.runCoverMorph` 抽成**唯一引擎**，支持圆角插值（形态变换：圆→圆角矩形）。`PlayerActivity` 转发调用，行为不变（播放页签名转场零回归）。
2. **关闭 #24**：`SongListActivity.playSong` 在 launch 前把该行封面屏幕矩形写入 `SharedCoverBridge` + `EXTRA_SHARED_ENTER` → 播放页 morph 飞入。
3. **关闭 #15/#19**：`PlayerActivity` 歌曲详情入口写入 bridge；`SongDetailActivity` 新增 `maybePlaySharedCoverEnter()` 接收 morph（圆→24dp 圆角矩形），其 `playSong` 反向写 bridge 让「详情→播放」也连续。
4. **统一令牌**：时长恒 `MfMotion.D_REVEAL`(400ms)，曲线恒 `LgaMotion.decelerate`（= `lga_ease_decelerate`），与播放页签名一致，杜绝「第 N 套平行动效源」。
5. **去掉平行死路**：`MfPageTransitions.sceneOptions()` / `makeSceneTransitionAnimation` / `res/transition/shared_cover.xml` 仅为历史占位，真实 morph 全走 `SharedCoverBridge`+`LgaCoverMorph`（见 `MfPageTransitions.kt` 注释）。
6. **#24 Compose 路径**：`glass/CoverRectHolder.kt` 新增 `reportCoverMorphStart(url, rect): Boolean`——Compose 封面侧在点击行/PlayAll 时把屏幕矩形写入 `SharedCoverBridge`；`glass/GlassPlaylistDetailScreen.kt` 的 `SongRow.onClick` 与 `PlayAllPill` 接入。桥真正消费方仍是 `PlayerActivity.runCoverMorph`（单 Activity 壳不变）。
7. **#24 原生歌单详情对齐**：`CustomPlaylistDetailActivity.playSong` 在 `coverView==null`（行点）时从 `rvXxx.findViewHolderForAdapterPosition` 取 `ivCover` 屏幕矩形，与 `SongListActivity` 同一模式写 bridge，消除「行点飞入无封面」断裂。
8. **详情页「操作」格栅修复**：`res/layout/activity_song_detail.xml` 的 6 个操作按钮原为 `layout_width=0dp` 但 GridLayout 无 `layout_columnWeight` → 整列塌缩不可见；补 `android:layout_columnWeight="1"` 后正常显示（与 morph 无关，但同批验证发现并修）。

---

## 四、缓动 / 时长令牌（严禁就地 new 曲线）

| 用途 | 值 |
|---|---|
| 封面 morph 时长 | `MfMotion.D_REVEAL` = 400ms（不可改短，MD 全屏转场 ≤500ms 上沿） |
| 封面 morph 曲线 | `LgaMotion.decelerate` = `res/interpolator/lga_ease_decelerate` |
| 窗口 push/pop | `res/anim/activity_*.xml`（240ms，统一令牌） |
| 减少动效 | `LgaTransitionController.transitionAnimEnabled()` 为 false 时所有 morph 降级为普通进入 |

---

## 五、后续候选（未本次实施，原因标注）

- **#21 音乐洞察 → 歌曲详情**：洞察页为 Compose（`MusicInsightActivity`），封面锚点需从 Compose 侧上报屏幕矩形，成本高于收益，暂保持 push；待 Compose 封面可定位后再接 bridge。
- **全屏覆盖层下滑解散 `dismissDown()`**：当前播放页下滑解散走手势 translation + `MfPageTransitions.close`，`dismissDown`/`slide_down_fade_out.xml` 为死代码，保留待整体清理。
- **Tab 切换升级为「匹配剪辑」**：当前横滑+淡已满足「壳不变、内容换」，符合 orca 的安静硬切语义，无需改。

---

## 六、真机验证（设备 120332d0 / 1200×1920 MiuiPad / 横屏，2026-10-09）

> 验收口径：包名 `com.melodyflow.app`，`adb -s 120332d0`，`settings put global animator_duration_scale 1`，`lock_landscape.sh` 锁横屏。坐标取自 `logcat -d` 中 `LgaCoverMorph` / bridge 日志与屏幕矩形采样；崩溃判据 `logcat -d | grep FATAL` 为空。

| # | 链路 | 起点矩形 → 终点矩形 | morph 时长 | 结果 |
|---|---|---|---|---|
| #15 | 播放页 → 歌曲详情 | 圆 (r0) → 24dp 圆角矩形 | 401ms | ✅ 连续，圆角插值可见 |
| #19 | 歌曲详情 → 播放页 | (35,-910,1850×490) → (200,377,252×252) | ~400ms | ✅ 回程 bridge 生效 |
| #24 | 列表行（原生 `SongListActivity`）→ 播放页 | 70×70 → 252×252 | 406ms | ✅ 飞入连续 |
| #24 | 列表行（Compose `GlassPlaylistDetailScreen`）→ 播放页 | 67×67 → 252×252 | ~400ms | ✅ `reportCoverMorphStart` 写桥成功 |
| #24 | 首页「继续播放」行 → 播放页 | 63×63 → 252×252 | ~400ms | ✅ 飞入连续 |

**附：本次同批验证修复**
- 详情页「操作」格栅按钮塌缩（GridLayout 缺 `layout_columnWeight`）→ 已修，6 按钮可见可点。
- `CustomPlaylistDetailActivity` 行点 `coverView==null` → 已从 RV holder 解析封面写桥。
- 设备中途自动转竖屏导致 tap 坐标错位 → 用 `lock_landscape.sh` 锁横屏后复验通过。

**构建与 R8**
- Debug：`assembleDebug` 编译 0 FAILED，真机 5 链路全绿，无 `FATAL`。
- Release：`assembleRelease` `RELEASE_EXIT=0`、0 FAILED；产物 arm64-v8a 22.5MB / armeabi-v7a 21.1MB / universal 26.3MB（均在 20–30MB 目标区间）；R8 未打断 morph/bridge 链路（引用类非 util Gson 包，keep 安全）。满足红线 #30（debug 绿 ≠ release 绿，二者皆绿）。
- 同签名 `D:/CODE/melodyflow-debug.jks` → release 可直接覆盖 debug 并保留数据。
