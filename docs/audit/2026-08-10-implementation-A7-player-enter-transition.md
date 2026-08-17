# A-7 实现报告 · 播放页进入/退出过渡对称（上升 / 下沉）

> 系列：A 类前端「活力/流畅度」动画补完
> 时间：2026-08-10 约 22:50
> 设备：120332d0（Android 15，Redmi/小米）

## 背景

远程轮次创建了成对的过渡资源 `slide_up_fade_in`（上升淡入）与 `slide_down_fade_out`（下沉淡出）。其中 `slide_down_fade_out` 已被 `PlayerActivity` 的**退出**过渡使用（`overridePendingTransition(0, R.anim.slide_down_fade_out)`，PlayerActivity.kt:1174），但与之配对的 `slide_up_fade_in` **从未被引用**——播放页打开时走的是全局通用的 `activity_enter`。结果是「关播放页会下沉，开播放页却不是上升」，过渡不对称。

本次把 `slide_up_fade_in` 接成 `PlayerActivity` 的**进入**动画，形成「上升打开 / 下沉关闭」的对称过渡，并顺手消费掉这个长期零引用的资源。

## 改动

1. **`app/src/main/res/values/themes.xml`**
   - 新增 `Animation.MelodyFlow.Player`（继承 `Animation.MelodyFlow.Activity`），仅覆盖 `android:activityOpenEnterAnimation = @anim/slide_up_fade_in`（其余进入/退出沿用全局，不影响其它页面）。
   - 新增 `Theme.MelodyFlow.Player`（继承 `Theme.MelodyFlow.NoActionBar`），仅覆盖 `android:windowAnimationStyle` 指向上述动画样式；沉浸式、共享元素封面转场等全部继承，零改动。

2. **`app/src/main/AndroidManifest.xml`**
   - `PlayerActivity` 的 `android:theme` 由 `@style/Theme.MelodyFlow.NoActionBar` 改为 `@style/Theme.MelodyFlow.Player`。

优势：单点主题切换，**所有打开播放页的路径**（首页 mini-player 点击、搜索结果、通知栏、歌单等）自动获得上升进入效果，无需逐个调用点改 `overridePendingTransition`。退出仍由既有 `overridePendingTransition` 的 `slide_down_fade_out` 兜底，二者互不冲突。

## 验证（真机 120332d0）

- `assembleDebug` → **BUILD SUCCESSFUL**（27s，无新增错误/警告）
- APK 安装成功
- 启动 App → 点 mini-player（坐标 600,1734）→ `PlayerActivity` 前台；`logcat` **无** FATAL / `InflateException` / `ResourceNotFoundException`（证明 `Theme.MelodyFlow.Player` 与 `@anim/slide_up_fade_in` 正确解析）
- 返回键 → 回到 `MainActivity`，无崩溃
- 过渡的视觉观感（上升/下沉）无法截图核验（模型不支持读图/视频），但资源引用关系与无崩溃已坐实，逻辑与已使用的退出动画完全对称

## 下轮候选（A 类继续）

剩余零引用动画资源：`scale_up_bounce`（弹出）、`vinyl_spin`（黑胶旋转，VinylDiscView 已用代码旋转，可能冗余）、`scale_down_press`（按压缩，与 `pressScale()` A-6 同质）。或按用户新指令切换方向。
