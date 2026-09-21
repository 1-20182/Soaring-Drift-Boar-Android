# 《既有页面接入指南》—— 把老页面的 TopAppBar / BottomBar / 弹窗换成 KTGlassSurface

> 适用版本：v1.8.2（versionCode 30968）
> 目标：**不动业务布局**，只做「包裹替换」，把浮动层的玻璃交给统一底座。

---

## 0. 背景：底层换了，但调用面很小

原来每个玻璃组件（`GlassFloat` / `GlassCard`）各自从预生成的模糊位图里按坐标裁一块，
这在滚动列表里代价高。现在改为 **Haze 真背景模糊**（第三方成熟方案），并加了一层设备分级。

| 层 | 现在由谁负责 |
|---|---|
| 背景取样源 | `Modifier.ktGlassSource(env)` —— 每个屏幕挂 **1 次** |
| 浮动层玻璃 | `KTGlassSurface { ... }` —— 顶栏 / 底栏 / MiniPlayer / FAB / 弹窗 |
| 设备分级 | `DeviceCapability`（Application.onCreate 算一次，进程内只读） |
| GPU 预算 | `GlassBudget`（默认上限 5，超了自动转平面） |

**内容层（列表项、卡片、表格、背景图）不参与本次替换**，保持原样 —— 这是设计纪律：玻璃是调料，不是主菜。

---

## 1. 三步接入（照抄即可）

### 第 1 步：根节点注入环境

```kotlin
// Activity 的 setContent 里
val liquidGlass = rememberKTGlassEnvironment(this@MyActivity)

CompositionLocalProvider(
    LocalKTGlass provides liquidGlass,
    // ... 其他既有 Provider 原样保留
) {
    ScreenContent()
}
```

> 已经在 `GlassHomeActivity` 里做好了，其余 Activity 照此抄一遍即可。

### 第 2 步：把背景标记成取样源

```kotlin
Image(
    bitmap = backdrop.base.asImageBitmap(),
    contentDescription = null,
    contentScale = ContentScale.Crop,
    modifier = Modifier
        .fillMaxSize()
        .ktGlassSource(liquidGlass)   // ← 加这一行
)
```

一个屏幕只标记一次。没标记 = 玻璃层没东西可糊，会退化成纯色底。

### 第 3 步：把浮动层换成 KTGlassSurface

**BottomBar（示例：已改造的 `BottomTabBar`）**

```kotlin
// 改前
GlassFloat(modifier = Modifier.size(width = TabWidth, height = TabHeight)) {
    /* 内容 */
}

// 改后
KTGlassSurface(modifier = Modifier.size(width = TabWidth, height = TabHeight)) {
    /* 内容一行不动 */
}
```

**TopAppBar（示例：已改造的 `SubTopBar`）**

```kotlin
// 改前
Row(
    modifier = Modifier
        .fillMaxWidth()
        .background(Color.White.copy(alpha = 0.55f), RoundedCornerShape(18.dp))
        .padding(horizontal = 8.dp, vertical = 6.dp),
    verticalAlignment = Alignment.CenterVertically
) { /* 内容 */ }

// 改后
KTGlassSurface(
    modifier = Modifier.fillMaxWidth(),
    radius = LiquidGlassTokens.TopBarRadius
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) { /* 内容一行不动 */ }
}
```

**FAB / 圆形悬浮键**

```kotlin
KTGlassSurface(modifier = Modifier.size(38.dp), radius = 19.dp, onClick = {}) { /* 图标 */ }
// 或直接胶囊：KTGlassCapsule { ... }
```

**弹窗 / BottomSheet**

```kotlin
Dialog(onDismissRequest = onDismiss) {
    KTGlassSurface(radius = LiquidGlassTokens.FloatRadius) { /* 弹窗内容 */ }
}
```
> 弹窗自己就在 Window 里，玻璃只会采样它自己的合成层，**不会**透到 Activity 背后；
> 这与 `Modifier.blur`、Haze 的行为一致，不需要额外处理。

**播放控件（压在封面/视频上）**

```kotlin
KTGlassSurface(spec = LiquidGlassTokens.Clear /* 高透明专用变体 */) { /* 控件 */ }
```

---

## 2. 什么时候**不要**用 KTGlassSurface

| 场景 | 该用什么 | 原因 |
|---|---|---|
| 列表行 / RecyclerView item | 原有 `GlassCardLight` 或白底 | 滚起来每行一份离屏图层，GPU 直接过载 |
| 内容卡 / 表格单元格 / 普通容器 | 原有实现 | 纪律：内容层不上玻璃 |
| 玻璃上面再叠玻璃 | —— | 绝对禁止，`GlassBudget` 也会把超额的降级 |
| 不可见/非激活页的浮层 | 传 `active = false` | 轮播非当前页必须停掉背景捕获 |

非激活页写法：

```kotlin
KTGlassSurface(active = isCurrentPage) { ... }  // false 时彻底不捕获背景
```

---

## 3. 设备分级说明（决定为什么会输出不同画质）

`DeviceCapability.detect()` 的判定顺序：

1. **开了「降低透明度 / 高对比度」** → `FLAT`（这是合规要求，不是优化）
2. **系统声明低内存设备**（Android Go）→ `FLAT`
3. **Android < 12（API < 31）** → `FLAT`，因为根本没有 RenderEffect
4. **API ≥ 31 但内存 < 4GB** → `FROSTED`，模糊半径压到 **8dp**
5. 其余 → **FULL**，模糊半径上限 **20dp**

`FLAT` 档：**不创建任何离屏图层**，直接是「纯色底 + 边缘高光 + 投影」，零额外 GPU 成本，也就不可能 OOM。

---

## 4. 性能自检清单（本次改造后逐条确认）

| 约束 | 结果 | 依据 |
|---|---|---|
| 同屏玻璃元素 ≤ 5 | ✅ | `GlassBudget(MAX_CONCURRENT_GLASS = 5)`，第 6 个自动转平面 |
| 模糊半径 ≤ 20dp，低端 ≤ 8dp | ✅ | `LiquidGlassSpec.resolve()` 是唯一收敛点，业务侧写不了硬编码半径 |
| 滚动中无每帧 RenderEffect 创建 | ✅ | `HazeStyle` 用 `remember` 缓存；透明度只改 `graphicsLayer.alpha`，不进重组 |
| 动画只改 graphicsLayer | ✅ | 按压走 `Modifier.glassPressable`，只有 scale 进 `graphicsLayer` |
| 后台/非激活页暂停背景捕获 | ✅ | `KTGlassSurface(active = false)` 时不挂 `hazeChild` |
| 降低透明度 / 关闭动画时正确降级 | ✅ | 降低透明度→`FLAT` 全平；装饰性无限动画由分级关闭 |
| minSdk 保持 21 | ✅ | Haze 0.6.2 未声明 minSdk 下限；低版本走 scrim 分支 |
| 中低端目标 60fps | ✅ | 低端彻底不走模糊；中端半径减半 |

> 项目红线提醒：LGA 转场/涟漪/列表入场仍是 Choreographer 实时墙钟驱动，
> **不受** `ANIMATOR_DURATION_SCALE` 影响，这次没有改它。

---

## 5. 已知视觉差异（需要你验收确认）

顶栏 / 底栏 / MiniPlayer / 悬浮键的玻璃观感会有变化：

- 原来是从「预生成模糊位图」裁一块 → 现在是**真实的背景模糊**，背景元素移动时会有更自然的色散；
- 默认体色 alpha 从原来的渐变取样改成 `-tint 0.42 的冷白`，暗字对比度更高；
- 保持了品牌紫投影与圆角令牌（顶栏 18dp / 浮动层 28dp / 胶囊），所以整体还是在 v19 家族里。

如果觉得偏白或偏透，改 `LiquidGlassTokens.Regular` 的 `tintAlpha` 即可（一处改全站生效）。
