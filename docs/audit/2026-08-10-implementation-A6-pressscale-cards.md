# A-6 实现报告 · 首页卡片/按钮实时按压回弹

> 系列：A 类前端「活力/流畅度」动画补完（A-4 区块错峰入场、A-5 列表 item 错峰入场之后）
> 时间：2026-08-10 约 22:40
> 设备：120332d0（Android 15，Redmi/小米）

## 背景

远程轮次在首页卡片上留下了一个较弱的反馈动画 `animateViewClick`：点击之后才播放一次「缩到 0.92 → 弹回 1.0」的确认动画；chips 里还内联复制了一份完全相同的缩放代码。而 A-1 已在播放器/ mini-player 的图标按钮上落地了更「活力」的 `pressScale()`——**按下即缩、松开 Overshoot 回弹**的实时按压反馈，且不消费触摸事件（既有 `OnClickListener` 与 Material ripple 照常工作）。

本次把首页交互统一到 `pressScale()`，消除半成品动画、补齐一致的手感。

## 改动（`app/src/main/java/com/melodyflow/app/ui/HomeFragmentV3.kt`）

| 位置 | 改动 |
|------|------|
| `updateGreeting()` | `btnListeningStats` / `btnSoundTrail` / `cardTimeMachine` / `cardMoodRadio`：改为一次性 `pressScale()` 接线，点击监听只保留跳转 |
| `setupChips()` | Chip 改为 `chip.pressScale()`，删除内联的 `it.animate().scaleX(0.92f)...` 确认动画 |
| `setupMosaicClicks()` | 3 个 mosaicCell 改为 `pressScale()`，点击只保留滚动/`performClick` |
| `setupSoundTrailCard()` | `cardListenTogether` 改为 `pressScale()`，点击只保留跳转 |
| 删除 `animateViewClick` | 8 处调用点全部替换后，移除该私有函数（消死代码） |
| import | 新增 `import com.melodyflow.app.util.pressScale` |

`pressScale()` 行为（来自 `util/PressScale.kt`）：`ACTION_DOWN` → `scale 0.88`（90ms）；`ACTION_UP/CANCEL/OUTSIDE` → `scale 1.0`（220ms，`OvershootInterpolator(3f)` 回弹）；`setOnTouchListener` 返回 `false`，因此点击导航与 ripple 完全不受影响。

## 验证

- `./gradlew.bat :app:assembleDebug` → **BUILD SUCCESSFUL**（compileDebugKotlin 6s，仅既有 `!!`/`?.` 风格告警，非本次引入）
- APK 安装到 `120332d0` 成功
- 真机启动 `MainActivity` 前台，`logcat` 无 MelodyFlow 崩溃/异常
- uiautomator dump 确认 `cardTimeMachine` / `cardMoodRadio` / `btnListeningStats` / `btnSoundTrail` / `cardListenTogether` / `cardRadio` 全部可见且 `clickable=true`
- **实机点 `cardTimeMachine`（坐标 308,1317）→ 成功跳 `TimeMachineActivity`**，证明 `pressScale()` 的 touch listener 不拦截点击

## 限制

- 按压回弹的**视觉观感**无法截图核验（当前模型不支持读图），但 `pressScale()` 逻辑与已真机验证过的播放器按钮（A-1）完全一致，行为正确性已由「点击仍正常导航」坐实。

## 下轮候选（A 类继续）

剩余零引用动画资源待接入：`scale_up_bounce` / `vinyl_spin` / `slide_up_fade_in` / `scale_down_press`（`press_scale` 已借 `pressScale()` 间接生效）。或按用户新指令切换方向。
