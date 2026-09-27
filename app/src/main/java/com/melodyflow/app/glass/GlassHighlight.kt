package com.melodyflow.app.glass

import com.kyant.backdrop.highlight.HighlightStyle

/**
 * 玻璃面高光样式登记表（kyant `Highlight.style` 的取值面）。
 *
 * ## 为什么必须分圆/方两种
 * `HighlightStyle.Default` 是 **45° 定向高光**：亮度取边沿法线与光向的对齐度
 * （shader：`intensity = pow(abs(dot(grad, normal)), falloff)`）。
 *
 * - 对**矩形直边**这是对的：一条边的法线恒定 → 整条边亮度均匀，表现为「上/右亮、下/左暗」，
 *   与真实受光一致。
 * - 对**正圆 / 大圆角**，边沿法线绕一周旋转，`|cos(θ − 45°)|` 在圆周上会出现
 *   **两个满亮点 + 两个零点**（135°/315° 处亮度归零）。观感上「球」变成贴了两片高光贴纸，
 *   边光断成两截 —— 这是圆形玻璃控件最明显的假。
 *
 * `HighlightStyle.Ambient` 走环境光 shader（`t = step(0, d)` 后再按 `blurRadius` 柔化），
 * 没有随角度旋转的零点，圆周上是一条连续明暗过渡，才是球形玻璃该有的边光。
 *
 * ## 依据（非本项目自创）
 * kyant 官方 catalog 正是这么分的：胶囊滑杆手柄
 * （`AndroidLiquidGlass/app/src/commonMain/kotlin/com/kyant/backdrop/catalog/components/LiquidSlider.kt:178`）
 * 与开关（`.../LiquidToggle.kt:169`）都显式换成 `Highlight.Ambient`，
 * 而矩形面板仍用 `HighlightStyle.Default`（`.../destinations/ControlCenterContent.kt:100`）。
 *
 * ## intensity 为什么取 0.5 而非默认 0.38
 * 最终亮度 = `style.color.alpha` × `Highlight.alpha`
 * （见 `HighlightNode.draw`：paint 取 `style.color`，GraphicsLayer 取 `highlight.alpha`）。
 * `HighlightStyle.Default.color` 为 `White(alpha = 0.5f)`，故 Ambient 取 0.5 可保证
 * **换样式只改方向性、不改整体亮度**；用默认 0.38 会让玻璃面整体暗一档。
 *
 * 用法：圆形/近圆玻璃控件调用 `KTGlassSurface(..., highlightStyle = GlassHighlightRound)`。
 */
internal val GlassHighlightRound: HighlightStyle = HighlightStyle.Ambient(intensity = 0.5f)
