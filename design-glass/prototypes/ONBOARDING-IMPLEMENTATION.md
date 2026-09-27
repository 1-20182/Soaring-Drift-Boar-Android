# 悠音流 MelodyFlow · 首次启动引导（Onboarding）落地实施规范

> 唯一交互真源：`design-glass/prototypes/onboarding-prototype.html`
> 唯一设计令牌真源：`design-glass/tokens.css` / `design-glass/DESIGN-TOKENS.md`
> 本文件读者：负责把本引导流程落地到 Android 真机的程序员 / AI
>
> 落地前请先打开原型在浏览器里把所有路径点一遍：
> <http://127.0.0.1:8090/design-glass/prototypes/onboarding-prototype.html>
> 支持 `?state=first|update|returning` × `?step=welcome|terms|profile|login|home` × `?agreed=1` 直跳任意状态。

---

## 0. 一句话定义

> 当且仅当用户**第一次打开 App** 或**App 版本号变化**或**用户在设置里手动重新显示欢迎页**时，展示一个 4 步引导流程（欢迎 → 条款 → 个性化 → 登录/进入），引导结束后进入主页 `MainActivity`；引导期间所有数据只走本地 `SharedPreferences` / `DataStore`，不发起任何网络请求。

---

## 1. 何时显示（必须实现的状态判定函数）

```kotlin
fun shouldShowOnboarding(): Boolean {
    if (prefs.getString("mf-onboard-reset", "0") == "1") return true
    val saved = prefs.getString("mf-onboard-version", null)
    return saved != BuildConfig.VERSION_NAME  // 当前 versionName = "1.2.0"
}
```

判定含义：

| `mf-onboard-reset` | `mf-onboard-version` | 含义 | 文案分支 |
|---|---|---|---|
| `1` | 任意 | 用户在设置里点了「重新显示欢迎页」 | **首次启动** 文案 |
| 任意 | `null`（未存过） | 全新安装 | **首次启动** |
| `0` | `≠` 当前 versionName | App 升级 | **版本更新** |
| `0` | `==` 当前 versionName | 已引导过、本次未升级 | **不显示** |

### 引导结束时

```kotlin
prefs.edit {
    putString("mf-onboard-version", BuildConfig.VERSION_NAME)  // 写 "1.2.0"
    putString("mf-onboard-reset", "0")
    putString("mf-nickname", nickname.ifBlank { "神秘听众" })
    obGender?.let { putString("mf-gender", it) }   // 可空
}
```

---

## 2. 4 步流程（每步都必须实现）

### 通用规格（4 步共享）

- **页面外层**：全屏 `Fragment`（建议 `OnboardingActivity` + `ViewPager2` + 4 个 `Fragment`；也可用 4 个 Activity 但 ViewPager2 翻页动效更顺）
- **状态栏**：沉浸式透明 + 文字深色（背景是浅色粉金渐变）
- **底部安全区**：44dp inset for gesture bar
- **步骤指示器**：4 个圆点 + 当前为拉长的紫渐变胶囊（34×8dp），底部居中，距底约 30dp
- **转场动画**：每步入场用 `cubic-bezier(.16,1,.3,1)` 540ms 的 `translateY(28→0) + opacity(0→1) + scale(.96→1)`，出场反向
- **`prefers-reduced-motion`**：所有 `*` 动画 duration 强制 `.001ms`（原型里已实现），落地用 `Settings.Global.ANIMATOR_DURATION_SCALE` 或自维护的 `reducedMotion` 开关

### 步骤 0 · 欢迎

**目标**：让用户感觉这是个有人味的产品，不是冷冰冰的工具。

**UI 结构**（从上到下）：
1. 顶部装饰区（占 35% 屏高，可放品牌字符号 / 几颗漂浮球）
2. 大标题 `ob-title`：38sp / 900 字重 / 深紫渐变（`#3D2E66` → `#6750A4`）
3. 副标题 `ob-sub`：15sp / 500 / `--text-secondary` / 最多 2 行
4. 启动按钮 `obStartBtn`：单按钮居中（不是按钮行！），文案从 `START_LABELS` 池中随机
5. 底部小字 `obVersion`：点一下会 toast「v1.2.0 · 内部代号：粉红泡泡 🫧」

**三态文案**（按 `shouldShowOnboarding` 决定的分支决定展示）：

| 状态 | 标题 | 副标题 |
|---|---|---|
| 首次启动 | 欢迎来到悠音流 | 一个简单听歌的地方，不用太严肃。 |
| 版本更新 | 悠音流更新了 | 换了几样东西，顺便再看看规矩。 |
| 日常回归 | 又见面了 | 今天打算听点什么？ |

**启动按钮 `START_LABELS` 池**（每次进入欢迎页时随机选一个展示）：
`走着` / `开整` / `启动` / `冲` / `来都来了` / `上车` / `开听`

**「先跳过」彩蛋**（底部极小字 `obWelcomeSkip`，第一次点 → 挽留，第二次放行）：
- 第 1 次点 → toast「别急嘛，好戏才刚开始 🎈」+ 按钮文案改为「真要跳过？ →」
- 第 2 次点 → toast「行吧放行 🚪」+ 直接 `finishOnboarding()`（不写 `mf-onboard-version`，下次还会展示）

**点击「启动按钮」行为**：
- 若 `savedVersion == APP_VERSION`（即日常回归态）→ 直接 `finishOnboarding()`
- 否则 → `nextOb()` 进入步骤 1

### 步骤 1 · 条款（服务条款 / 隐私政策 / 更新日志）

**目标**：让用户一次性把 3 份文档看完 + 表达同意，不要分 3 个页面打断。

**UI 结构**（从上到下）：
1. 标题 `ob-title`：「规矩先摆这儿」38sp
2. 副标题 `ob-sub`：「服务条款、隐私政策、这次改了啥，一次性看完」15sp
3. 玻璃卡 `ob-card`（圆角 26、宽 324、玻璃模糊 28+saturate 180），内含：
   - 三个 Tab `ob-tab`：「服务条款」「隐私政策」「更新日志」，当前 tab 白底紫字 + 阴影
   - 滚动区 `ob-scroll`（高度 flex:1，最大 380-标题-勾选-按钮后剩余空间，3px 细滚动条），Tab 切换时内容淡入 180ms
4. 同意勾选 `ob-check`（圆角 16 紫调底，`#6750A4 .07` → `.14` 渐变）
   - 文字：「我看完了，同意 *（没看完也勾吧，大家都这样）*」
   - **未勾选** = 白底浅紫；**已勾选** = 紫调玻璃底 + 边框 1px 紫 + 勾选框 scale 1.12 弹一下
5. **按钮行 `ob-btn-row`** ← 本次重做的重点，详见 §3

**条款 Tab 内容（占位文案，真机接入时由后端/法务提供）**：
- 服务条款：先说好 / 别拿它干侵权的事，听歌归听歌 / 登录是走官方授权，我们不存你密码 / 会缓存一些歌，省得每次重新加载 / 不同意的话，理论上可以卸载
- 隐私政策：（同上结构，待补）
- 更新日志：v1.2.0 改了啥（接入实际 changelog）

**点击「下一步」行为**：
- 若 `obAgree.checked == false` → toast「规矩得先勾上 😏」+ 锁图标 shake 一次，return
- 否则 → `nextOb()` 进入步骤 2

### 步骤 2 · 个性化（称呼 + 多元化性别）

**目标**：让用户感觉这产品不端着，称呼随便填，性别标签开心就好。

**UI 结构**（从上到下）：
1. 标题：「怎么称呼你？」38sp
2. 副标题：「随便填，空着我们就瞎喊一个」15sp
3. 输入框 `ob-input-wrap`（圆角 20、高 60、宽 300 居中、浮动 label + 右侧骰子按钮）
   - 右侧骰子 SVG 按钮，点击随机一个称呼填入 + 重新触发 focus 蓝光
4. 实时预览 `ob-preview`：「之后喊你：**<昵称>**」+ 闪烁光标，input 每次输入实时更新；空值时显示「神秘听众」
5. 子标题：「你是哪路好汉？」17sp
6. Chip 网格 `ob-chips`（flex-wrap:wrap，gap 9，居中，最宽 330）：14 个 chip，3-4 列排布
7. 反馈条 `ob-feedback`（居中 13sp）：点击 chip 后显示 `GENDER_FEEDBACK[obGender]`，加 `.flash` 0.4s 高亮
8. **按钮行**：← 返回（次要） + 下一步 →（主要），结构同 §3

**14 个 chip（`GENDER_LABEL`，顺序固定）**：

| `data-g` | emoji | 标签 | 选中后反馈 |
|---|---|---|---|
| `male` | 👦 | 爷们儿 | 行，爷们儿，走着。 |
| `female` | 👧 | 姐们儿 | 收到，姐们儿。 |
| `nb` | 🌈 | 非二元 | 好，标签不重要，听歌重要。 |
| `catgirl` | 🐱 | 猫娘 | 喵。欢迎加入猫科。 |
| `femboy` | 🎀 | 男娘 | 可爱就完事了。 |
| `grandpa` | 👴 | 俺爷爷 | 俺爷爷好，给您请安了。 |
| `alien` | 👽 | 外星人 | 外星同胞你好，地球歌也不错吧。 |
| `robot` | 🤖 | 机器人 | 已接收指令：开始播放。哔。 |
| `dog` | 🐶 | 修勾 | 修勾修勾！一起听歌！ |
| `fish` | 🐟 | 锦鲤 | 锦鲤附体，今年必听好歌。 |
| `unicorn` | 🦄 | 神兽 | 神兽降临，凡间音乐也凑合。 |
| `fairy` | 🧚 | 小仙女 | 小仙女下凡，请上座。 |
| `mystery` | 🎭 | 保密 | 身份保密，神秘感拉满。 |
| `pass` | 🤐 | 不方便说 | 没事，音乐面前不问这个。 |

**26 个随机称呼 `RANDOM_NICKS`**（骰子按钮从池中随机选）：
> 俺爷爷 / 宝子 / 尊贵的用户陛下 / 老铁 / 靓仔 / 老妹儿 / 神秘听众 / 路人甲 / 头号粉丝 / 大聪明 / 小机灵 / 无名氏 / 隔壁听歌的 / 某网友 / 在逃公主 / 退堂鼓表演艺术家 / 脆皮打工人 / 精神股东 / 干饭人 / 尾款人 / 退堂鼓十级学者 / 人形播放器 / 歌单收藏家 / 网易云病患者 / 村口大喇叭 / DJ 痿

**Chip 选中动效**：
- chip 本身：背景渐变紫 + scale 1.05 + 阴影抬升 200ms
- emoji `span.tag`：`chipBob` 2.6s 错相位轻晃（每个 chip 延迟 `i*0.13s`）
- 粒子爆发 `createParticles`：以 chip 圆心为原点，10 颗粒子（5 色循环：`#A78BFA` / `#F0A6C0` / `#FFD9A0` / `#7CE0B0` / `#9AD0F0`），径向飞 34-68px，scale 1→0，opacity 1→0，560ms `cubic-bezier(.22,1,.36,1)`

**点击「下一步」行为**：
- 直接 `nextOb()`（不强制选 chip，称呼和性别都允许空 / 默认「神秘听众」+ 性别 null）
- 进入步骤 3 时把 nickname + gender 写入内存变量

### 步骤 3 · 登录 / 进入

**目标**：把登录做成"加分项"而不是"门槛"，不登录也能用。

**UI 结构**（从上到下）：
1. Logo `ob-logo` 74×74 圆角 24（与启动页同一 SVG），点击会 wiggle + 3 次连点触发彩蛋
2. 标题 `ob-title`：「**<昵称>**，差不多行了」38sp（昵称空时显示「神秘听众」）
3. 副标题：「登录能同步歌单，不登录也能直接听」15sp
4. 3 个 Provider 卡片 `ob-provider`（圆角 18，玻璃 + hover 抬升）：
   - 网易云音乐 / red 渐变圆头像「网」/ 「扫码或手机号，把歌单带过来」/ 右箭头
   - QQ 音乐 / green 渐变圆头像「Q」/ 「授权一下，解锁 QQ 曲库」/ 右箭头
   - 手机号 / 深色圆头像 + 电话 SVG / 「验证码登录，最省事的方式」/ 右箭头
5. 跳过按钮 `obSkipLogin`：「不登了，直接进」（小字、居中、ghost 风格）
6. **按钮行**：← 返回（次要，独占一行，居中）

**点击「跳过」彩蛋**（同欢迎页跳过模式）：
- 第 1 次点 → toast「急啥，再看看嘛 😏」+ 整个按钮 `.shake` 左右摇一次
- 第 2 次点 → toast「行吧放行 🚪」+ `finishOnboarding()`

**点击 Provider**：
- 真机落时调 `LOGGED_IN = true` + 触发 `MusicService` 内的登录管道（参考 `AGENTS.md` 网易云/QQ 登录模块）
- 当前原型是占位：toast「正在连 **<provider 名>** …（演示）」
- 登录成功 / 失败均写回 `LOGGED_IN` 状态，但**不要**因此打断引导流程，让用户先看到主页

**点击「← 返回」** → `prevOb()` 回步骤 2

### 步骤 4 · 完成进入主页

**目标**：庆祝一下，让用户觉得"被接住了"。

**完成动作**（`finishOnboarding()` 顺序）：
1. 延迟 200ms → 触发 `confettiBurst()`：40 片彩带从屏幕中央爆开（随机色 + 随机角度 + 800-1200ms 飞行 + 落地后消失）
2. 延迟 120ms 二次触发（叠加爆点）
3. 延迟 350ms → 隐藏 onboarding（fade out 300ms）
4. 写本地存储（见 §1）
5. `startActivity(MainActivity)` + `finish()`

---

## 3. ⚠️ 按钮行重做规范（本次 v3 改动，落地必须照搬）

**这是用户本次明确指出的"不好看"的地方，原来的设计：**
- 两个按钮等宽 `flex:1`
- "下一步"在禁用态用了 muddy 灰渐变 `#B9B2C8 → #A39CB4` + opacity .45
- "下一步"文字"先勾一下/下一步"在窄按钮里**会被强制换行成两行**（原 bug）

**重做后规范（落地必须 1:1 实现）：**

### 3.1 容器 `.ob-btn-row`

```css
.ob-btn-row{
  display:flex;
  align-items:center;
  gap:10px;
  margin-top:24px;     /* 比原 28 略小，更贴 card */
}
```

### 3.2 主要按钮 `.ob-btn.primary`（"下一步"/"开始"）

```css
.ob-btn-row .ob-btn.primary{
  flex:1;                 /* 占满剩余空间 */
  min-width:0;            /* 防止 flex 子项不被收缩到 0 */
  padding:15px 22px;      /* 比 standalone 模式左右内边距小 */
  height:52px;
  border-radius:26px;
  font-size:15.5px;
  white-space:nowrap;     /* ⚠️ 关键：禁止文字换行（修了原 bug） */
  justify-content:center;
}
```

启用态（默认 `.ob-btn` 样式沿用）：
- `background:linear-gradient(120deg,var(--brand-2),var(--brand))`（#A78BFA → #6750A4）
- `color:#fff` / `box-shadow:0 14px 30px rgba(103,80,164,.4)`
- hover：box-shadow 加深 + `::after` shine 动画（白光斜扫 0.8s）
- active：scale 0.94

**禁用态（`ob-btn:disabled`，不是灰色！是 on-brand 浅紫！）**：
```css
.ob-btn:disabled{
  cursor:not-allowed;
  transform:none!important;
  background:linear-gradient(120deg,rgba(103,80,164,.32),rgba(142,120,200,.32));
  color:rgba(255,255,255,.92);
  box-shadow:0 4px 14px rgba(103,80,164,.16);
  letter-spacing:.6px;
}
.ob-btn:disabled::after{display:none}   /* 禁用时不流光 */
```

**唤醒动画（从禁用 → 启用时触发）**：
```css
.ob-btn.is-ready{animation:btnWake .55s cubic-bezier(.34,1.56,.64,1)}
@keyframes btnWake{
  0%   {transform:scale(1)}
  40%  {transform:scale(1.045);box-shadow:0 22px 46px rgba(103,80,164,.55)}
  100% {transform:scale(1)}
}
```
- JS 在 `setTermsNextState(checked)` 内做：移除 `.is-ready` → 强制 reflow（`void el.offsetWidth`）→ 加 `.is-ready` → 600ms 后移除

**HTML 结构（必须用 span 包裹图标和文字，方便 JS 切换）**：
```html
<button class="ob-btn primary" id="obTermsNext" disabled>
  <span class="prefix" aria-hidden="true">🔒</span>
  <span class="lbl">先勾一下</span>
  <span class="suffix" aria-hidden="true"></span>
</button>
```

**JS 切换逻辑**（必须实现 `setTermsNextState(checked)`）：
| checked | prefix | lbl | suffix | 按钮 disabled |
|---|---|---|---|---|
| `false` | `🔒` | `先勾一下` | （空） | `true` |
| `true` | `✓` | `下一步` | `→` | `false`，触发 `is-ready` 唤醒动画 |

**前/后缀 span 样式**：
```css
.ob-btn .prefix{font-size:13px;line-height:1;display:inline-block;
  transform-origin:center;transition:transform .25s cubic-bezier(.34,1.56,.64,1)}
.ob-btn:disabled .prefix{animation:lockShake 2.4s ease-in-out infinite}  /* 锁轻微左右摇，提示"没勾不能点" */
@keyframes lockShake{0%,90%,100%{transform:rotate(0)}94%{transform:rotate(-10deg)}97%{transform:rotate(10deg)}}
.ob-btn .suffix{font-size:16px;line-height:1;font-weight:800;margin-left:2px;
  display:inline-block;transition:transform .2s var(--ease)}
.ob-btn:hover:not(:disabled) .suffix{transform:translateX(3px)}   /* 启用态 hover 时箭头滑出 */
```

### 3.3 次要按钮 `.ob-btn.secondary`（"← 返回"）

```css
.ob-btn-row .ob-btn.secondary{
  flex:0 0 auto;           /* ⚠️ 不要 flex:1，让主按钮拿到空间 */
  padding:0 16px;
  height:44px;
  border-radius:22px;
  background:rgba(255,255,255,.82);
  color:var(--text-2);
  font-size:13.5px;
  font-weight:700;
  border:1px solid rgba(255,255,255,.85);
  box-shadow:0 4px 14px rgba(27,24,34,.08);
  gap:5px;
  letter-spacing:.2px;
}
.ob-btn-row .ob-btn.secondary:hover{
  background:#fff;color:var(--text);
  box-shadow:0 8px 20px rgba(27,24,34,.12);
  transform:translateY(-1px);
}
.ob-btn-row .ob-btn.secondary:active{transform:scale(.95)!important}
.ob-btn-row .ob-btn.secondary .arr{
  font-size:16px;line-height:1;display:inline-block;
  transition:transform .22s cubic-bezier(.34,1.56,.64,1);
  font-weight:800;
}
.ob-btn-row .ob-btn.secondary:hover .arr{transform:translateX(-4px)}  /* hover 时 ← 向左探出 */
```

**HTML**（必须用 span 包裹箭头，方便动画）：
```html
<button class="ob-btn secondary" id="obTermsBack">
  <span class="arr">←</span><span>返回</span>
</button>
```

### 3.4 配套升级：勾选框 `.ob-check`

```css
.ob-check{
  /* ... 原有 ... */
  transition:transform .15s var(--ease),background .2s,box-shadow .25s;
}
.ob-check.is-checked{                                          /* 新增 */
  background:linear-gradient(120deg,rgba(103,80,164,.14),rgba(142,120,200,.14));
  box-shadow:inset 0 0 0 1px rgba(103,80,164,.25);
}
.ob-check input{
  /* ... 原有 ... */
  transition:transform .2s cubic-bezier(.34,1.56,.64,1);
}
.ob-check input:checked{transform:scale(1.12)}                  /* 勾上时弹一下 */
```

JS 在 `obAgree.change` 内同步切换 `.is-checked` class（不是改原生 `:checked` 伪类）：

```js
function setTermsNextState(checked){
  // ... 切换 prefix/lbl/suffix ...
  obAgree.closest('.ob-check')?.classList.toggle('is-checked', checked);
  // ... 唤醒动画 ...
}
```

### 3.5 为什么这么改（给落地者的 design rationale）

| 原设计问题 | 改后方案 |
|---|---|
| 两个按钮等宽，挤压主按钮文字空间 | 主 `flex:1` + 次 `flex:0 0 auto`，主按钮拿满空间 |
| "先勾一下"在窄按钮内换行 | 主按钮加 `white-space:nowrap` + 容器加 `min-width:0` |
| 禁用态 muddy 灰与品牌调性冲突 | 改成 on-brand 浅紫（`rgba(103,80,164,.32)`），仍有"禁用"语义但不丑 |
| 用户看不出"我还没勾所以点不动" | 🔒 图标持续轻微摇晃作为 affordance |
| 勾选后无确认反馈 | 勾选框 scale 1.12 弹 + 卡片底色变紫 + 主按钮唤醒动画三件套 |
| 返回按钮没生命感 | hover 时 ← 箭头向左探出 4px + 整按钮抬升 1px |
| 启用态 hover 没动效 | → 箭头向右滑 3px |

---

## 4. 视觉与动效令牌（从原型抠出来，与 tokens.css 对齐）

### 4.1 颜色

```css
:root{
  --app-bg:linear-gradient(160deg,#FBE6C6 0%,#F7CADB 36%,#E6CBEE 70%,#DBC9F1 100%);
  --brand:#6750A4;        /* 品牌紫主色 */
  --brand-2:#A78BFA;      /* 渐变亮端 */
  --brand-3:#C9A7FA;      /* 浅紫 */
  --brand-soft:#F4F1FB;   /* 极浅紫 */
  --text:#1B1822;
  --text-2:#5C5A66;
  --text-3:#9A97A6;
  --hair:rgba(27,24,34,.08);
  --hair-2:rgba(27,24,34,.14);
  --glass-bg:rgba(255,255,255,.55);
  --glass-brd:rgba(255,255,255,.7);
  --glass-sh:0 1px 2px rgba(27,24,34,.05),0 18px 44px rgba(60,38,96,.14);
}
```

> 真机落用 `tokens.css` 里的 `lga_` 前缀名（`lga_brand_purple` / `lga_glass_neutral_regular` / `lga_text_primary` 等），**不要另起一套**。

### 4.2 圆角

| 元素 | 圆角 | dp |
|---|---|---|
| 步骤指示器（当前） | 999px（胶囊） | 4 高 / 17 宽 |
| 卡片 `ob-card` | 26 | 26 |
| 输入框 | 20 | 20 |
| 勾选框 | 16 | 16 |
| 主要按钮 | 26（行内）/ 30（独立） | 26/30 |
| 次要按钮 | 22 | 22 |
| Chip | 999px（药丸） | 21 高 |
| Provider 卡 | 18 | 18 |
| Logo | 24 | 24 |

### 4.3 字体

- iOS：`-apple-system, "PingFang SC"`
- Android：`"Source Han Sans CN"` / `system-ui` / `sans-serif`
- Windows：`"Microsoft YaHei"`
- 不要用自定义 web 字体（落地要保证体积）

### 4.4 动效时长与缓动

| 动效 | duration | easing |
|---|---|---|
| 步骤翻页 | 540ms | `cubic-bezier(.16,1,.3,1)` (emphasized decelerate) |
| 按钮按下回弹 | 180ms | `cubic-bezier(.34,1.56,.64,1)` (spring) |
| Chip 选中 | 200ms | `cubic-bezier(.34,1.56,.64,1)` |
| Card 淡入 | 180ms | `var(--ease)` |
| 锁摇晃 | 2.4s loop | `ease-in-out` |
| 按钮 wake-up | 550ms | `cubic-bezier(.34,1.56,.64,1)` |
| 球体浮动 | 12-19s loop（错位） | `cubic-bezier(.45,0,.55,1)` |
| 渐变背景流动 | 18s loop | `ease-in-out` |
| 粒子爆发 | 560ms | `cubic-bezier(.22,1,.36,1)` |
| 彩带 | 800-1200ms | `cubic-bezier(.22,1,.36,1)` |
| Logo wiggle | 600ms | `cubic-bezier(.34,1.56,.64,1)` |
| Shine 流光 | 800ms | `ease` |

> 真机端**必须**实现 `LgaMotion.reducedMotion()` 开关（参考已有 `LgaMotion`），不与系统 `ANIMATOR_DURATION_SCALE` 耦合。

### 4.5 沉浸式背景（6 个柔光球 + 渐变 + 顶光 + 底影）

- 球体 1：紫 `rgba(167,139,250,.95)` / 260×260 / left -80 / 13s
- 球体 2：粉 `rgba(245,150,190,.95)` / 210×210 / right -60 / 16s -2s delay
- 球体 3：金 `rgba(255,210,150,.95)` / 170×170 / left 8% / 19s -5s delay
- 球体 4：青 `rgba(120,224,190,.9)` / 120×120 / right 10% / 12s -7s delay
- 球体 5：白 `rgba(255,255,255,.9)` / 90×90 / left 44% / 15s -9s delay
- 球体 6：浅紫 `rgba(201,167,250,.9)` / 60×60 / right 30% / 14s -4s delay
- 全部 `filter:blur(48px); mix-blend-mode:screen; opacity:.55; will-change:transform`
- 顶层 radial overlay：顶部白 55% + 底部紫 22%

> 桌面端还要做 `mousemove` 视差（球体层 `transform: translate(mx*8, my*8)`，8px 限幅）。

---

## 5. 彩蛋清单（落地必须保留，不可悄悄删）

| # | 触发条件 | 反应 |
|---|---|---|
| 1 | 欢迎页「先跳过」点 1 次 | toast「别急嘛，好戏才刚开始 🎈」+ 按钮文案改为「真要跳过？ →」 |
| 2 | 欢迎页「先跳过」点 2 次 | toast「行吧放行 🚪」+ 直接 finish |
| 3 | 登录页「不登了，直接进」点 1 次 | toast「急啥，再看看嘛 😏」+ 按钮 `.shake` 左右摇 1 次 |
| 4 | 登录页「不登了，直接进」点 2 次 | toast「行吧放行 🚪」+ 直接 finish |
| 5 | 登录页 logo 连点 3 次（800ms 内） | toast「你发现啦！🎉 机密：开发小哥也爱听歌」+ 彩带爆 1 次 |
| 6 | 欢迎页底部「v1.2.0」点 1 次 | toast「v1.2.0 · 内部代号：粉红泡泡 🫧」 |
| 7 | 步骤 1 勾选框未勾点「下一步」 | toast「规矩得先勾上 😏」+ 锁图标 shake 1 次（已含在 `lockShake` 持续动画里，靠 disabled 态自动出现） |
| 8 | 性别 chip 任一选中 | 10 颗粒子从 chip 中心放射爆开 + emoji 轻晃 + 反馈条淡入 |
| 9 | 随机昵称骰子按钮点 1 次 | 输入框 value 替换为池中随机一个 + 焦点蓝光闪 1 次 |
| 10 | 完成引导 | 40 片彩带从中央爆开（双次叠加 120ms） |

---

## 6. 真机落地建议（给 Android 工程师的工程结构）

### 6.1 推荐文件结构

```
ui/onboarding/
├── OnboardingActivity.kt          # 单 Activity 容器
├── OnboardingViewModel.kt         # 持有 obNickname / obGender / obIndex 状态
├── fragments/
│   ├── WelcomeFragment.kt         # 步骤 0
│   ├── TermsFragment.kt           # 步骤 1
│   ├── ProfileFragment.kt         # 步骤 2
│   └── LoginFragment.kt           # 步骤 3
├── widgets/
│   ├── ObStepDotsView.kt          # 4 点指示器
│   ├── ObOrbsView.kt              # 6 球体浮动
│   ├── ObConfettiView.kt          # 彩带
│   ├── ObParticleView.kt          # chip 粒子
│   └── ObBtnRowView.kt            # ⚠️ 本次重做的按钮行组件，独立 View
├── data/
│   ├── OnboardingRepository.kt    # 封装 SharedPreferences 读写
│   ├── NicknamePool.kt            # RANDOM_NICKS 26 项
│   ├── GenderLabel.kt             # GENDER_LABEL / GENDER_FEEDBACK
│   └── WelcomeCopy.kt             # 3 态文案
└── anim/
    ├── ob_step_enter.xml          # translateY+scale+alpha
    ├── ob_step_exit.xml
    ├── ob_btn_wakeup.xml          # ⚠️ scale 1→1.045→1
    ├── ob_lock_shake.xml          # ⚠️ rotate -10↔10
    └── ob_btn_arr_slide.xml       # translateX 0→3
```

### 6.2 状态持久化（建议用 `DataStore`，原型用 `SharedPreferences` 即可）

```kotlin
object OnboardingKeys {
    val ONBOARD_VERSION = stringPreferencesKey("mf-onboard-version")
    val ONBOARD_RESET   = stringPreferencesKey("mf-onboard-reset")
    val NICKNAME        = stringPreferencesKey("mf-nickname")
    val GENDER          = stringPreferencesKey("mf-gender")
}
```

### 6.3 翻页容器选择

- **推荐 `ViewPager2` + `FragmentStateAdapter`**：自带 4 页滑动 + 翻页回调
- 关闭用户滑动（`viewPager.isUserInputEnabled = false`），只走按钮翻页
- 翻页动效用 `setPageTransformer`，核心是 `translationY + scale + alpha`，540ms `FastOutSlowInInterpolator` 升级版

### 6.4 必须做的无障碍

- 所有按钮加 `android:contentDescription`
- Chip 用 `Role.RadioButton` + `checkable` 行为（外加 `accessibilityLiveRegion` 让反馈条被 TalkBack 朗读）
- 勾选框用原生 `CheckBox`，别自定义（保持系统一致性）
- 字体支持系统字号缩放：所有 `sp`，不要写死 `px`

### 6.5 真机动画签名级验收（QA SOP）

- **必跑** `adb shell settings put global animator_duration_scale 1` 再录屏
- 验收项：
  - 翻页是否有 540ms 流畅过渡（无卡顿 / 无掉帧）
  - 勾选后主按钮是否触发 `btnWake` 唤醒
  - 锁图标在禁用态是否持续轻微摇晃
  - 6 球体是否错位浮动（不统一同步）
  - chip 选中粒子是否 10 颗全部飞到位
  - 彩带是否从中央 360° 飞出 + 自然落地消失
  - 减动效模式（`prefers-reduced-motion`）下所有持续动画应停

---

## 7. 落地红线（违反任何一条，QA 必须打回）

1. **不得去掉 `white-space:nowrap` + `min-width:0`** —— 否则"先勾一下"会再次换行，原 bug 复发
2. **不得把禁用态改回 muddy 灰** —— 必须用 on-brand 浅紫
3. **不得让两个按钮 `flex:1` 等宽** —— 次按钮必须是 `flex:0 0 auto` 紧凑药丸
4. **不得去掉 `🔒` / `✓` / `→` 三个 span 切换逻辑** —— 必须用 `setTermsNextState` 统一管理
5. **不得去掉勾选唤醒动画 `btnWake`** —— 没了它按钮从禁用变启用的反馈会断
6. **不得把「← 返回」的箭头删了** —— 没了它次按钮的 hover 探出动效会断
7. **不得改写 `lockShake` 持续动画为瞬时** —— "没勾不能点"的 affordance 靠它持续提醒
8. **不得去掉 `mf-onboard-version` 版本号写入** —— 否则每次打开都展示引导
9. **不得去掉 `mf-onboard-reset` 重置开关** —— 设置页「重新显示欢迎页」依赖它
10. **不得在引导期间发起任何网络请求** —— 包括但不限于：登录、获取配置、上报埋点
11. **不得让 nickname 空时阻塞** —— 必须给「神秘听众」默认值
12. **不得让 gender 必选** —— 用户可以跳过（写 null），不要 disabled 下一步
13. **不得用 emoji 替代关键文字** —— 比如按钮文字不能是"→"，必须"返回"/"下一步"
14. **不得在 terms 页用第二张 Activity / 第二页承载 3 个 tab** —— 必须单页 tab 切换，避免流程割裂
15. **不得让 confetti 阻塞 UI 线程** —— 用 `View.animate()` 或 `Choreographer` 帧驱动

---

## 8. 验收清单（QA 必走）

### 8.1 状态机
- [ ] 全新安装：展示引导（首次启动态）
- [ ] 装好后 kill 重开：不展示引导（直进主页）
- [ ] 改 versionName 为 1.2.1 重装：展示引导（版本更新态）
- [ ] 设置页点「重新显示欢迎页」：下次启动展示引导
- [ ] 引导中途按 Home 退出再回：恢复当前步骤（不丢状态）

### 8.2 视觉
- [ ] 4 步转场顺滑，无白屏
- [ ] 主按钮在窄屏（<=360dp）也不换行
- [ ] 禁用态是浅紫不是灰
- [ ] 勾选后按钮弹一下 + 卡片底色变紫
- [ ] 6 球体错位浮动
- [ ] 5 种 chip 选中粒子色都有出现

### 8.3 文案
- [ ] 全部 26 个随机称呼都能抽到
- [ ] 全部 14 个 gender 反馈语都能看到
- [ ] 3 种欢迎态文案按状态正确显示
- [ ] toast 文案与 §5 彩蛋清单 1:1 一致

### 8.4 性能
- [ ] 4 步翻页 frame time < 16.6ms (60fps)
- [ ] confetti 不掉帧
- [ ] 切到后台 30s 再回不丢状态
- [ ] 减动效模式下持续动画全停

### 8.5 设备覆盖
- [ ] 120332d0 (MiuiPad 1200×1920) ✓
- [ ] 1080×2400 全面屏 ✓
- [ ] 720×1280 小屏 ✓
- [ ] 横屏表现可接受（不强求，竖屏优先）

---

## 9. 一句话总结给落地者

> 别忘了引导是用户**第一天**对你的印象。状态机 4 步、按钮 1 行重做、彩蛋 10 处、令牌跟 `tokens.css` 走、文案别 AI 化、减动效必须支持。落地前先打开原型把所有路径点一遍再动手。
