# MelodyFlow 沉浸播放精修验证报告 · v2.5.16 / 31516

- 版本：`2.5.15 / 31515` → `2.5.16 / 31516`（PATCH 一级）
- 设备：`85d56ea6`（zorn / Android 17 / 物理 1440×3200 @600dpi → 384×853dp 窄屏）
- 证据目录：`audit/device-smoke-20261123/immersive-refine-2516/`
- 改动文件：`app/src/main/assets/webmvp/index.html`、`app/src/main/java/com/melodyflow/app/glass/WebPlayerActivity.kt`、`app/src/main/java/com/melodyflow/app/Changelog.kt`、`app/build.gradle.kts`

## 1. 横屏锁定铁证（真机）

**修复前**（`01-before-immersive-portrait.png`）：物理竖屏进沉浸，JS `lockOrientation()` 里 `if (on && isNarrowDevice()) return` 直接跳过 bridge；`dumpsys window` = `ROTATION_0`，仍是竖屏。

**修复后**（同一设备，物理竖屏起步 → 双击封面进沉浸 → 双击退出，logcat 一条完整链路）：

```
11-25 22:52:51.455 I ImmersiveOrientation: immersive=true  requestedOrientation=0
   → adb shell dumpsys window: mCurrentRotation=ROTATION_90   （真转横屏）
11-25 22:53:00.132 I ImmersiveOrientation: immersive=false requestedOrientation=2
   → adb shell dumpsys window: mCurrentRotation=ROTATION_0    （恢复竖屏/跟随系统）
```

| 场景 | 截图 | 结果 |
|---|---|---|
| 物理竖屏 → 进沉浸 | `02-after-immersive-landscape.png` | `ROTATION_0` → `ROTATION_90` ✓ |
| 物理竖屏 → 进 → 退 | `03-after-exit-portrait.png` | `ROTATION_90` → `ROTATION_0`，无残留锁 ✓ |
| 物理横屏 → 进沉浸 | `10-physical-landscape-enter.png` | 保持 `ROTATION_90` ✓，log `immersive=true requestedOrientation=0` |

**关键实现**：
- JS 删掉窄屏跳过分支，所有设备进沉浸都调 bridge。
- Kotlin 用 `SCREEN_ORIENTATION_LANDSCAPE`（值 0）**硬锁**，不再用 `SENSOR_LANDSCAPE`——后者在自动旋转关闭 / MIUI 上会被系统策略覆盖，这正是窄屏真机转不过去的根因。
- 退出恢复 `SCREEN_ORIENTATION_USER`（值 2），成对无残留。
- `configChanges` 已含 orientation/screenSize，Activity 不重建；`onConfigurationChanged` 主动推 `window.__mfImmersiveRelayout()`，保证旋转后立刻是横屏布局（不是竖屏硬塞）。

## 2. 多屏宽自适应（真机截图，全部横屏沉浸态）

| 截图 | CSS 视口 | 观察 |
|---|---|---|
| `04-360dp-immersive.png` | 360×800dp（w800dp 横屏） | 左封面 + 右 Karaoke、24 条频谱、底簇分离，无溢出 ✓ |
| `05-390dp-immersive.png` | 390×844dp | 同上，间距舒展、长歌词不压邻句 ✓ |
| `06-412dp-immersive.png` | 412×915dp | 同上，宽屏留白充足 ✓ |
| `07-tablet-wide-immersive.png` | 1097×686dp（平板/宽屏） | 原横屏构图保持，歌词居中、HUD 4 键 ✓ |

横屏后统一使用 `@media (orientation:landscape) and (max-height:500px)` 紧凑布局：封面/歌词按 vh 重算、顶栏 pill 上移、底簇间距收紧；宽屏不受影响。窄屏（≤600dp）在旋转前的纵向布局也同步修了底簇重叠。

## 3. 精修清单（12 条，逐条落地）

详见 `REFINEMENT-CHECKLIST.md`（含截图归因）。摘要：

| # | 改动 |
|---|---|
| 1 | 横屏锁定改用 `LANDSCAPE` 硬锁，删 JS 窄屏跳过分支 |
| 2 | 新增矮横屏（max-height:500px）紧凑布局 |
| 3 | 重排底部簇：时间 / 进度 / 频谱 / HUD 逐层分离，不再重叠 |
| 4 | 歌词按真实行高反推 unit，三行长句不压下一句 |
| 5 | 补 `#imFav.on` 收藏选中态（暖色描边） |
| 6 | 「换一处」按钮加大（min-height 26px / 11px padding） |
| 7 | 顶栏提示进场 5 秒后淡出（纯 opacity），离场清定时器 |
| 8 | 视频遮罩中段加深，亮风景前歌词仍清晰 |
| 9 | 顶栏/主体纳入 `env(safe-area-inset-*)` 避让刘海/状态栏 |
| 10 | 新增 `__mfImmersiveRelayout`，旋转后频谱条数与歌词几何即时重建 |
| 11 | 窄屏触达尺寸补足（收藏/播放键 42/52px，横屏 38/46px） |
| 12 | 方向锁成对 `LANDSCAPE`↔`USER`，真机走通全链路无残留 |

动效只动 `opacity` / `transform`，无逐帧布局动画；视觉改动克制，符合用户审美红线。

## 4. 回归与不变量

- 频谱：`ImmersiveSpectrum.kt` 仍是真实 ExoPlayer PCM → 1024 点 FFT（汉宁窗 + 分频 AGC），前端 `JSON.parse(bridge.immersiveSpectrum())`，未 mock、未改算法。
- Karaoke：歌词仍居中高亮、current 句 scale + 进度下划线（transform scaleX），旋转后几何从实测算。
- 视频轮换：六处 Mixkit 源随机进入 + 60s 轮换 + 双 video cross-fade 不变；`ImmersivePerf: immersive video playing` 在 22:45:57 / 22:46:27 / 22:46:57 / 22:47:01 多次命中，轮换正常。失败降级 CSS 暮色渐变路径未改动。
- 4 段内联 script `node --check` 全通过。
- 调试代码审计：`imDbg` / `setWebContentsDebuggingEnabled` / `TEMP-TEST-ONLY` / `videoFail` / 旧 `isNarrowDevice` 全仓命中 0。
- `logcat -b crash`：`melodyflow` / FATAL 命中 0；`WebConsole` error/pageerror 命中 0。

## 5. 交付

- **单测**：`:app:testDebugUnitTest` → **133 tests / 0 failures / 0 errors / 0 skipped**（基线不回退）
- **构建**：`:app:assembleRelease` → BUILD SUCCESSFUL
- **签名**：keystore `E:/D-drive-code/CODE/melodyflow-debug.jks`，SHA-1 `83:84:AF:57:B4:B6:27:63:D7:3E:C8:3B:94:2C:2E:8E:B6:84:0C:E9`（与历史一致，覆盖安装 Success，无需卸载）
- **APK**：`app/build/outputs/apk/release/app-release.apk`
  - 大小：5,064,384 B
  - SHA-256：`fcdb9baa796feb1eebe710a7ddaf2ffd305a69e7566f616a9fc6c0de57431085`
- **装机**：`adb -s 85d56ea6 install -r` Success，机内 `versionCode=31516 / versionName=2.5.16`
- **设备状态**：验证结束后已 `wm size reset` / `wm density reset`；`cmd window user-rotation lock 0` 恢复系统自动旋转。
