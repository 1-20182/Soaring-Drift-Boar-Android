# 第 7 轮提案落地 · H2 + H1 + H3 + H4（资源与运行时修复）

日期：2026-08-10 08:20–08:35
用户指令：「按你推荐的来」→ 一次性落地 `H2 H1 H3 H4`
基线：`29d624e`（仍无新提交，24+ 项未提交）

---

## 一、改动清单

### H1 [高] 重压全线默认背景视频（纯资源替换）

`app/src/main/res/raw/bg_scenery_1.mp4` / `bg_scenery_2.mp4`

| 项 | 修复前 | 修复后 |
|---|---|---|
| 分辨率 | 2160×3840（4K） | **540×960** |
| 帧率 | 60 fps | **24 fps** |
| H.264 Profile/Level | Main / **L5.2**（超中端硬解上限） | **High / L3.1**（全 SoC 可硬解） |
| 音轨 | 1 条（违规） | **0 条（符合 AGENTS.md 规范）** |
| 体积 | 16.02 MB + 39.14 MB = 55.16 MB | **0.24 MB + 1.15 MB = 1.39 MB** |

命令（套用 AGENTS.md 自有流水线）：

```bash
ffmpeg -i bg_scenery_1.mp4 -vf "scale=540:960:flags=lanczos" -r 24 \
  -c:v libx264 -profile:v high -crf 28 -an -movflags +faststart out.mp4
```

原片已备份至 `app/src/main/res/raw/_scenery_backup/bg_scenery_{1,2}.orig.mp4`（可回滚）。

### H2 [高·崩溃级] 设置页图标选择器改 Glide 采样加载

`app/src/main/java/com/melodyflow/app/ui/SettingsActivity.kt`（setupIconPicker）

- **修复前**：对 14 个 `drawable-nodpi` 下 1920×1920 PNG 裸调 `setImageResource` →
  BitmapFactory 按原始像素解码 `1920×1920×4B = 14.06MB/张 × 14 ≈ 197MB` 位图，
  主线程同步解码，打开设置页即可能 OOM/ANR。
- **修复后**：改走文件内已引入的 Glide：

```kotlin
val resId = resources.getIdentifier(icon.drawableName, "drawable", pkg)
// ...
if (resId != 0) {
    com.bumptech.glide.Glide.with(this@SettingsActivity)
        .load(resId)
        .override(iconSize, iconSize)   // 按 56dp 显示尺寸采样
        .into(iv)
}
```

- 位图内存：约 **197 MB → 4.5 MB**（14 × 56dp² 单屏约 0.1MB/张，Glide 边滚边加载）
- 解码从主线程移出（Glide 后台线程）。

### H3 [中] MediaPlayer 补 AudioAttributes（音频焦点双保险）

`app/src/main/java/com/melodyflow/app/ui/view/VideoBackgroundView.kt`

- 主修复由 H1 完成（`-an` 去音轨，ffprobe 已验证 0 音轨）。
- 双保险：创建 MediaPlayer 时显式声明：

```kotlin
setAudioAttributes(
    AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_UNKNOWN)
        .setContentType(AudioAttributes.CONTENT_TYPE_UNKNOWN)
        .build()
)
```

不再默认落 `STREAM_MUSIC`，消除对音乐播放主音频流焦点/音量路由的干扰面。

### H4 [中] 消除 Preparing 状态 start() 竞态崩溃

`app/src/main/java/com/melodyflow/app/ui/view/VideoBackgroundView.kt`

- 新增 `@Volatile isPrepared` 标志：`prepareAsync` 前置 false，`onPrepared` 回调置 true。
- `onActivityResume()` / `setPlaying()` 仅在 `isPrepared` 时 `start()`，
  prepare 未完成时交给 onPrepared 回调（`wantPlaying` 已在 setPlaying 中更新）。
- 所有 `start()/pause()/stop()` 均包 `try-catch (IllegalStateException)` 兜底。
- 切歌重建播放器（`switchBackgroundForSong → setVideoUri → startVideo`）的竞态窗口关闭。

---

## 二、验证

### 编译

```bash
./gradlew.bat :app:assembleDebug --rerun-tasks
# BUILD SUCCESSFUL in 1m 5s · 40 tasks executed · 0 error（仅既有 deprecation 警告）
```

> 过程注记：第一次普通构建被 Gradle 增量缓存欺骗（全部 UP-TO-DATE），且当时的 APK
> 是打包中断的残留产物——文件 91.67MB 但 zip 条目合计仅 ~35MB，有 ~51MB 幽灵数据。
> `--rerun-tasks` 强制完整重建后产物干净，测量结果以重建后为准。

### 产物体积

| 指标 | 修复前 | 修复后 | 变化 |
|---|---|---|---|
| APK 总大小 | 91.67 MB | **36.74 MB** | **−54.9 MB（−60%）** |
| APK 内 scenery 视频 | 55.16 MB | **1.39 MB** | −53.8 MB |

APK 内 4 个背景视频实测：mingchao 0.69/1.58 MB（未动），scenery 0.22/1.10 MB（新）。

> 注：第 7 轮审计预估「→22MB」包含了未勾选的 H5（personas 死资源 1.55MB）与 H6
> （`isShrinkResources`），本轮到 36.74MB 是仅含 H1–H4 的准确值。

---

## 三、未涉及（仍在待勾选池）

- **H5**：`assets/personas` 4 个 `(1)` 副本 1.55MB 死资源删除
- **H6**：release 补 `isShrinkResources = true`
- 其余跨轮次累积：`C2修复 / R4 R6 R7 / F3 F4 / G0-G5 / J1-J6 / K1-K6 / L1-L7 / M1-M4 / B C3 D E`

## 四、待办

- 真机回归（设备 `85d56ea6` 或 `120332d0`）：
  1. 打开设置页 → 图标选择器（原 OOM 路径）
  2. 播放非鸣潮歌曲 → scenery 视频背景正常循环、无音轨、切歌不崩
  3. 播放页退后台再回前台（onActivityResume 竞态路径）
