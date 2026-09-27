# MelodyFlow v1.9.1（versionCode 30977）—— 歌单墙封面缩小

**日期**：2026-09-10  
**验证设备**：120332d0（MiuiPad，API 35）

## 完成内容

用户反馈首页「歌单墙」2×2 卡片里的封面/唱片显示太大，要求缩小一半多一点。

- 仅修改 `GlassHomeScreen.kt` 中 `PlaylistWall` 的封面调用：
  - 原来：`ChartCover` 占满整张卡片宽度（`fillMaxWidth().aspectRatio(1f)`）。
  - 现在：外包 `Box(contentAlignment = Center)`，封面宽度缩到卡片宽度的 **46%**（约原来一半小一点，即「缩小一半多一点」），保持 1:1 比例居中显示。
- 未改动通用 `PlaylistCard`，避免影响搜索页「热门歌单」等其他入口。

## 关键文件变更

- `app/src/main/java/com/melodyflow/app/glass/GlassHomeScreen.kt`
  - `PlaylistWall` 的 `PlaylistCard` `cover` lambda 改为 46% 宽 + 居中。
- `app/build.gradle.kts`
  - `versionCode 30976 → 30977`，`versionName "1.9.0" → "1.9.1"`。

## 验证结果

- `adb install -r` 成功，versionCode 升级到 30977，无 DOWNGRADE。
- 首页滚动到「歌单墙」：四张卡片封面均为居中小方块，卡片内留白更通透。
- `logcat` 0 FATAL / AndroidRuntime 异常。

## 截图交付物

- `deliverables/mf_wall_30977.png`：歌单墙封面缩小后的真机效果。
