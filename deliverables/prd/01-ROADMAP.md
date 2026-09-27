# 新周期路线图与界面挂载总览（设计闭环）

> 生成：2026-08-28 ｜ 依据：00-INDEX + FEAT-B/C/E/F/G/H + UI-B/C/E/F/G/H + design-glass/tokens.css
> 本文是设计文档集的「闭环页」：把散落的 PRD/UI 文档钉到版本与宿主页面上，并勘误令牌不一致。

## 一、版本排期（用户已确认）

| 版本 | 内容 | 状态 |
|------|------|------|
| **v1.7.x（当前版本，versionCode 递增）** | ① 30s 试听/无法获取链接播放链路修复（163api freeTrialInfo 拒收 + Meting 探针 900KB 拦截 + onPrepared 时长兜底 + Preloader 阈值对齐）；② 逻辑审计修复（云同步/重名校验等，见审计报告）；③ 安全审计整改 | 本轮交付 |
| **v1.8.0（下个版本）** | PERF 剩余项（GL 过度绘制 P5 优先）+ **FEAT-B 端侧 BPM 引擎** + **FEAT-C Aura 氛围空间**（P0 双子星） | 设计已闭环（本文档+原型），待 Architect→Engineer |
| **v1.9.0** | **FEAT-E 谐波混音**（依赖 B 的 key 列）+ **FEAT-F 极光壁纸/锁屏**（依赖 C 的 shader 抽象） | P1 |
| **v2.0.0** | **FEAT-G 听歌 DNA** + **FEAT-H 智能整理**（依赖 B/E 的 PCM 管线） | P2 |

> 红线：versionCode 单调递增（当前已发布 30922）；任何安装前先 `dumpsys package` 比对。

## 二、新界面挂载点（红线：不新增底部 Tab，全部归属既有 Tab/二级页）

| 界面 | UI 文档 | 宿主入口 | 遵守红线 |
|------|---------|----------|----------|
| 节奏模式（跑步/专注/助眠） | [UI-B](ui-design/UI-B-Runner-Sleep.md) | 播放器「更多」浮窗 + 我的页「玩法」二级页 | ✅ 无新底部入口 |
| Aura 氛围空间 | [UI-C](ui-design/UI-C-Aura-Immersive.md) | 播放器「更多」浮窗 + 我的页「玩法」二级页 | ✅ 全屏沉浸式独立 Activity |
| 谐波混音队列 | [UI-E](ui-design/UI-E-Harmonic-Queue.md) | 播放队列页右上开关 + 歌单详情页按钮 | ✅ 嵌入既有页 |
| 极光壁纸/音乐锁屏 | [UI-F](ui-design/UI-F-Wallpaper-Picker.md) | 设置→外观 + 我的页「玩法」 | ✅ 嵌入既有页 |
| 听歌 DNA 年轮 | [UI-G](ui-design/UI-G-DNA-Art.md) | 我的页「听歌报告」二级页（与听歌统计/声纹并列） | ✅ 二级页 |
| 本地库智能整理 | [UI-H](ui-design/UI-H-Dedupe.md) | 资料库顶部「智能整理」+ 设置 | ✅ 二级页 |

## 三、设计令牌勘误（以 design-glass 为唯一真源）

| 项 | UI 文档写法 | 正确值（tokens.css） | 处理 |
|----|------------|---------------------|------|
| 品牌紫 | `#6A4FC4`（UI-B/E/G/H） | **`#6750A4`**（`--brand-purple`），按压 `#5A4396`，亮态 `#8B6FE8` | 实现时一律取 tokens.css；原型已按正确值绘制 |
| 命中/强调青 | `#3FD0C0`（UI-B/C） | tokens 无此变量 → 新增 `--aurora-cyan:#3FD0C0` 入 tokens_aurora | Architect 落 token 时补 |
| 沉浸深玻璃 | `rgba(20,16,40,0.42)`（UI-C） | 属 G.2 深态变体的沉浸特例，命名 `--glass-immersive-dark` | 同上 |
| 圆角 | 「12dp 玻璃卡」 | tokens 为 `--radius-sm:12px` | 命名对齐即可 |
| 动效 | 「Choreographer 墙钟驱动」 | `--dur-*`/`--ease-*` + `lga_` 前缀动画 | 一致，照抄 |

> 其余令牌（玻璃五档 G.0-G.4、字号阶梯、间距、阴影）全部沿用 `design-glass/DESIGN-TOKENS.md`，本周期零新增体系。

## 四、闭环状态表

| 交付物 | 状态 |
|--------|------|
| PRD（PERF/B/C/E/F/G/H） | ✅ 已有（00-INDEX 汇总） |
| UI 线框（B/C/E/F/G/H） | ✅ 已有 |
| 版本路线图 + 挂载点（本文档） | ✅ 本轮补齐 |
| 可交互 HTML 设计稿（LGA 语言） | ✅ **设计工作区迁移至项目根目录 [ui-design/](../../ui-design/README.md)**：prototype-v18.html（全 App 11 屏，含既有主界面基线）；上一周期六界面稿留档 [prototype-next.html](ui-design/prototype-next.html) |
| Architect 技术方案 | ✅ **B/C 已成品化（真机验证）**：FEAT-B=扫描后自动 BPM 分析管线（PcmExtractor MediaCodec 解码 + BpmLibraryAnalyzer 批量落库，9/10 首真机分析成功）+ v17 迁移 + 单测；FEAT-C=AuraSpaceActivity 沉浸氛围空间（极光底+FFT 频谱条+三预设+播控+PixelCopy 截图分享，播放器「更多」挂载）+ 单测；FEAT-E=HarmonicSorter 队列排序算法+单测（UI 集成待下轮）。待办：KeyDetector/跑步模式 UI/壁纸服务 |
| QA 验收 | ⏳ 真机 120332d0，按各 PRD 验收标准执行 |

## 五、实现顺序（v1.8.0 派单建议）

1. PERF-P5 GL 过度绘制治理（压 28% 掉帧，B/C 的渲染地基）
2. FEAT-B `BpmAnalyzer` + v17 迁移（bpm/key 双列一次加齐，E 直接复用）
3. FEAT-C `AuraSpaceActivity` + `AuraShaderController` 抽象（F 复用的前提）
4. UI 实现按 [prototype-next.html](ui-design/prototype-next.html) 走查
