# 沉浸播放精修清单（2.5.15 → 2.5.16）· 真机截图归因

设备：`85d56ea6`（zorn / Android 17 / 1440×3200 @600dpi → 384×853dp，窄屏）
归因依据：`audit/device-smoke-20261123/narrow-layout/*.png`、`immersive-refine-2516/01-before-immersive-portrait.png` 与源码走查。

| # | 现象（截图/代码证据） | 精修动作 | 优先级 |
|---|---|---|---|
| 1 | **竖屏进沉浸不转横屏**：`01-before-immersive-portrait.png` 仍为竖屏；`dumpsys window` = `ROTATION_0`。JS `lockOrientation()` 里 `if (on && isNarrowDevice()) return` 直接跳过 bridge；且 bridge 用 `SENSOR_LANDSCAPE`，MIUI/自动旋转关闭时可能被系统覆盖 | 删掉窄屏跳过分支；Kotlin 改 `SCREEN_ORIENTATION_LANDSCAPE` 硬锁（不依赖传感器），退出恢复 `USER`；`onConfigurationChanged` 主动通知前端重排 | P0 |
| 2 | **横屏后仍是窄屏遗留布局**：横屏时 CSS 宽度 >600，旧代码没有针对「矮横屏」(384dp 高) 的排版，封面/歌词/HUD 按高屏间距排，底部簇会压到内容 | 新增 `@media (orientation:landscape) and (max-height:500px)` 紧凑横屏布局：上 pill 上移、padding/gap 收紧、封面与歌词按 vh 重算 | P0 |
| 3 | **时间文字与播放键重叠**：`01/02/03` 截图中 `1:21 / 3:24` 压在播放键上沿（HUD bottom 26 + 键高54=80；time bottom 72 → 区间重叠） | 重排底部簇：HUD → 时间 → 进度 → 频谱 逐层拉开，基线与紧凑横屏各一套数值，互不重叠 | P0 |
| 4 | **长歌词换行后压住邻句**：`01/02` 中当前句三行「…成为一 / 位信仰者 信仰者)」直接盖住下一句「Third things third」 | `layoutLyrics()` 读一次各句实际 `offsetHeight`，按最长行高反推 `unit`，相邻句位移随真实行高放大（只读一次，不在定时器里） | P0 |
| 5 | **收藏按钮无选中态**：JS 只 toggle `.on`，全仓无对应 CSS；♡ 恒为轮廓 | 补 `#imFav.on` 暖色描边 + ♥ 实心字形 | P1 |
| 6 | **风景「换一处」按钮触达过小**：padding 3px×9px、字号10px → 实际高约16px，远小于 44dp 建议 | 提到 min-height 26px + 11px 左右 padding，视觉克制但可点 | P1 |
| 7 | **顶栏提示常驻占视线**：`双击收起 · 左右滑切歌` 进沉浸后一直亮，静止画面里是最抢眼的文字块 | 进场 5 秒后淡出（只动 opacity），再进沉浸重置；不影响提示首次可见 | P1 |
| 8 | **视频遮罩中部偏透**：亮风景（海上落日）前邻句歌词对比度不足 | `.im-video-dim` 中段加深，顶部/底部略收，保证歌词可读但不发闷 | P1 |
| 9 | **横屏刘海/安全区未纳入排布**：顶栏 pill 固定 top:18px，横屏时被侧边状态栏/挖孔挤占 | 顶栏与主体加 `env(safe-area-inset-*)` 兜底；原生侧保持 insets 处理不变 | P1 |
| 10 | **频谱条数/歌词几何在旋转后重建滞后**：原 `resize` 160ms + `orientationchange` 320ms 双重防抖，旋转瞬间仍是旧档位 | 新增 `window.__mfImmersiveRelayout` 钩子，`onConfigurationChanged` 延迟 120ms 主动触发立即重排 | P2 |
| 11 | **窄屏 HUD 主键 40px 低于触达基线**：`01/02` 收藏键视觉偏小 | 窄屏 min 42px、播放键 50px 保持；紧凑横屏 min 38/46px | P2 |
| 12 | **退出沉浸方向锁残留风险**：`SENSOR_LANDSCAPE` 若被 ROM 覆盖，退出 `USER` 可能不回竖屏 | 成对 `LANDSCAPE`↔`USER`，真机走「竖进→横→退→竖」全链路验证无残留 | P1 |

动效约束：所有新增/调整的过渡只涉及 `opacity` / `transform`，无 width/height/top/left 逐帧动画。
