# MelodyFlow 迭代实现记录（A1 A2 A3 + C1 C2）

> 日期：2026-08-09 ｜ 基于 `docs/audit/2026-08-09-code-review-and-feature-proposal.md` 的审核结论
> 状态：**已实现并通过 `assembleDebug` 编译/打包验证**（未做真机手测，需设备回归）

---

## A1 · 修正版本号并恢复 3 条失效逻辑

**文件**：`app/build.gradle.kts`

- `versionCode = 1` → `30900`（编码规则 `major*10000+minor*100+patch`，3.9.0 ⇒ 30900）
- `versionName = "1.0"` → `"3.9.0"`

恢复的逻辑（之前因 `versionCode=1` 恒等比较而失效）：

1. `UpdateChecker` 更新提示不再误报（真实 versionName 现在参与比较）
2. `MainActivity` 升级说明弹窗可正常触发
3. `LibraryFragment` 收藏同步引导不再被永久短路

> ⚠️ **需你确认**：`versionCode` 必须 > 历史上已发布 APK 的值。原仓库一直为 1，故 30900 必然更大、可覆盖安装；若你曾用其它编码发布过更高 versionCode，请改为更大值。

---

## A2 · 拔耳机 / 蓝牙断开自动暂停

**文件**：`app/src/main/java/com/melodyflow/app/service/MusicService.kt`

- 新增 `becomingNoisyReceiver`（`BroadcastReceiver`），监听 `AudioManager.ACTION_AUDIO_BECOMING_NOISY`
- 仅在 `mediaPlayer.isPlaying == true` 时调用 `pause()`（与现有 AudioFocus 逻辑解耦，互不干扰）
- `onCreate` 注册、`onDestroy` 注销（带 try-catch 防重复销毁）

覆盖场景：拔有线耳机、断开蓝牙音频 —— 均会切外放继续播的问题已修复。

---

## A3 · debug 签名密码移入 local.properties

**文件**：`app/build.gradle.kts` + `local.properties`（后者已在 `.gitignore`）

- `signingConfigs` 统一从 `local.properties` 读取 `DEBUG_STORE_PASSWORD` / `DEBUG_KEY_ALIAS` / `DEBUG_KEY_PASSWORD`
- 明文密码已从 committed 的 `build.gradle.kts` 移除，仅存于 gitignored 的 `local.properties`
- 已在本机 `local.properties` 写入真实值，debug 构建正常

> ⚠️ **注意**：新克隆仓库若 `local.properties` 缺这三项，debug 构建会失败 —— 属预期的安全行为，补上即可。Release 仍保留兜底默认值。

---

## C1 · 歌词翻译显示

**数据源**：网易云直连 `music.163.com/api/song/lyric?id=…&tv=-1`（已实测返回 `tlyric`，按时间戳的翻译 LRC）
**接口验证**：qijieya 的 `type=tlyric` 不可用（返回 `unknown type`），故走网易云直连。

**改动文件**：

- `model/LyricLine.kt`：新增 `translation: String? = null` 字段
- `util/LyricParser.kt`：新增 `parse(lrc, translationText)` 重载，按毫秒时间戳把翻译对齐到原文字
- `data/MusicApiService.kt`：新增 `NeteaseTranslationWrapper`（tlyric 包裹）
- `data/MusicRepository.kt`：新增 `getLyricTranslation(neteaseId, title, artist)` —— 网易云音源直接取 id；其它音源先用标题+歌手解析出网易云 id 再取翻译
- `adapter/LyricAdapter.kt` + `res/layout/item_lyric.xml`：原文下方显示翻译行（跟随封面色渗透、随字号缩放）
- `ui/PlayerActivity.kt`：歌词加载后按开关取翻译并解析合并
- `ui/SettingsActivity.kt` + `res/layout/activity_settings.xml`：新增「歌词增强 / 显示歌词翻译」开关（默认开，存 `MelodyFlow` pref `show_lyric_translation`）

日/韩语等曲目收益最大；失败/无翻译时静默降级为仅原文。

---

## C2 · LRCLIB 兜底歌词源

**数据源**：`lrclib.net`（免 key 开源歌词库，实测 `get`/`search` 接口可用，返回 `syncedLyrics` 带时间戳 LRC）
**参数**：`artist_name` + `track_name`（实测 `artist`/`track` 返回空，须用 `_name` 命名）

**改动文件**：

- `data/MusicApiService.kt`：新增 `LrclibTrack` 数据类
- `data/MusicRepository.kt`：新增 `getLyricsFromLrclib()`；`getLyrics()` 末尾追加兜底 —— 当 KuGou/QQ/Meting/其它源全部失败时，用标题+歌手取 `syncedLyrics`
- `ui/PlayerActivity.kt` / `ui/LyricCardActivity.kt`：向 `getLyrics()` 传入 `title`/`artist` 以启用兜底

专治「所有音源都搜不到歌词」；仅取带时间戳的 `syncedLyrics`，无则跳过（不强行返回纯文本破坏同步）。

---

## 文件清理（#9）

删除根目录未跟踪的调试/临时产物（共 35 个，均非 git 跟踪）：

- `_verify_*.png` ×28、`_test_cover.png`
- `_w.xml` / `_w2.xml` / `_w3.xml` / `_w5.xml` / `_window.xml`
- `_pptx_build_tmp.py`

保留：`cosmic-background-prototype.html`（参考原型）、`capture-screenshots.ps1`（截图工作流脚本）。

---

## 验证情况

| 步骤 | 结果 |
|---|---|
| `:app:compileDebugKotlin` | ✅ BUILD SUCCESSFUL（仅无关文件的 unused-variable 警告） |
| `:app:assembleDebug` | ✅ 产出 `app-debug.apk`（90 MB），签名与版本号生效 |

修复过程中的环境坑（供参考）：首次编译因残留 Gradle daemon 锁定 `app/build` 下 136 个旧 `.compiler.options` 导致 `clean` 失败；`gradlew --stop` 释放锁后正常。

## 待你真机回归

- [ ] 拔/插耳机、断蓝牙：播放中是否自动暂停
- [ ] 日/韩语曲目：歌词下方是否显示翻译（设置页开关可切换）
- [ ] 一首冷门/无版权曲目：是否经 LRCLIB 兜底显示歌词
- [ ] 设置 → 关于：版本号是否显示 3.9.0
