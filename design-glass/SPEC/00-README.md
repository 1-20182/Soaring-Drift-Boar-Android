# 总览与落地原则（README）

本文是 MelodyFlow 设计稿落地规格的总纲。**精确要求拆在分册**：页面 `01-PAGES.md`、动画 `02-ANIMATIONS.md`、令牌 `03-TOKENS.md`、架构 `04-ARCHITECTURE.md`，导航见 `INDEX.md`。

---

## 1. 设计目标
一个音乐聚合 App（悠音流 / MelodyFlow），视觉语言 = **Apple Liquid Glass 白玻璃卡浮在粉金（或冷色）渐变背景上**，播放器用视频背景做沉浸。强调「柔和、轻盈、有呼吸感」的转场（圆形扩散 + 水波纹 + 列表焦点放大）。

## 2. 视觉语言三句话
- 背景：粉金渐变（`--app-bg`）铺满，所有主屏与二级页共享，可 8 套预设替换。
- 卡片：白玻璃（62% 白 + 26px 模糊 + 白描边），圆角 18–26，浮在暖色底上。
- 强调色：品牌紫 `#6750A4`，仅用于播放键/选中态/开关/封面取色，不抢戏。

## 3. 已验证事实（来自 `verify-all-pages.js`）
- 9/9 二级页进入后背景 = `linear-gradient`（吃 `--app-bg`），无白色破面。
- 真实点击路由通过；多层钻取（艺人→歌曲详情）渐变仍在。
- 0 JS 报错。截图见 `design-glass/references/v11-*.png`。

## 4. 真机工程现状（可复用，勿重写）
- 转场：`LgaTransitionController`（圆形扩散 + `spawnRipple` 水波纹）。
- 频谱：`BeatAnalyzer` + `LgaEqBarsView`（真实 FFT，无录音权限）。
- 背景：`BackgroundManager`（需扩展三停 180deg + 存 preset id）。
- 音源：`MusicSource.SEALED_SOURCES`（开关集合）。
- 列表转场：`SongAdapter.onItemViewClick` 传 cover → `LgaTransitionController.launch`。

## 5. 落地优先级
1. 骨架 + 背景（4 主屏 + Splash + 播放器 + `--app-bg` 三停渐变）。
2. 转场系统（A1/A3/A5 进入 + A4/A6 关闭，复用 `LgaTransitionController`）。
3. 二级页注册表（9 kind 渲染）。
4. 焦点放大 A8 + 扇形 A9（用户点名设计）。
5. 设置背景预设（8 套 + preset id 持久化）。

## 6. 内容红线（对外文案）
- 不点名具体平台；统称「音乐平台 / 开放音源 / 第三方音源」。
- 音源开关仅做聚合，**不宣称破解 VIP**。
- 首页 20 条问候 + 8 条副文案不可删改。
- 禁用 AI 味 emoji + 英文 kicker。
