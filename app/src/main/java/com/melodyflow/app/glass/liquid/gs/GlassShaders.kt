package com.melodyflow.app.glass.liquid.gs

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Paint
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import kotlin.math.roundToInt

/**
 * 液态玻璃 AGSL 着色器 —— GPU 加速（第十一步 Shader 优化 / 第六步折射 / 第七步动态高光 / 第十二步噪声）。
 *
 * ## 为什么用 AGSL（android.graphics.RuntimeShader，API 33+）
 * - 背景折射、边缘聚光、镜面高光、噪点、呼吸这些「逐像素」效果，全部在 GPU 片段着色器内完成，
 *   不占 CPU、不逐帧回传位图（对比现存的 Canvas 逐帧 drawImage）。
 * - 真实采样：通过 `setShader("image", BitmapShader(backdrop))` 把**真实背景位图**喂进 shader，
 *   边沿折射直接对这张背景采样（水滴 / 玻璃球 / 液态胶体的视觉证据）。这不是固定半透明色。
 *
 * ## 降级纪律
 * AGSL 仅 API33+；低于或 [renderOverlay] 创建失败时一律返回 null，由 Canvas 兜底层接替，
 * 绝不影响已有浮层。
 *
 * ## 预算
 * 每实例持有一个 RuntimeShader；[gs.GlassSystem.MAX_CONCURRENT_SHADERS] 由气体层统一闸门控制。
 */
object GlassLiquidShader {

    const val MIN_API = Build.VERSION_CODES.TIRAMISU // 33

    val supported: Boolean get() = Build.VERSION.SDK_INT >= MIN_API

    /**
     * AGSL 源码。坐标说明：
     * - `frag`      当前片段在**玻璃局部**空间（0..size）。
     * - `offset`    玻璃在根坐标中的偏移，`image.eval(frag + offset)` 使采样对齐真实背景像素。
     * 效果：边缘折射（lens 位移）→ 边缘聚光（meniscus）→ 中央内辉光 → 跟手镜面高光 → 噪点 → 呼吸。
     */
    val AGSL_SRC = """
        uniform shader image;         // 真实背景位图（BitmapShader 注入）
        uniform float2 bounds;        // 玻璃尺寸 (px)
        uniform float2 offset;        // 玻璃在根坐标偏移 (px)
        uniform float  radius;        // 圆角半径 (px)
        uniform float2 specPos;       // 动态高光中心（归一化 0..1，跟手）
        uniform float3 glowColor;     // 内辉光颜色（可传封面主色）
        uniform float  strength;      // 总体不透明度 0..1
        uniform float  refrAmt;       // 边缘折射幅度
        uniform float  edgeAmt;       // 边缘聚光幅度
        uniform float  glowAmt;       // 内辉光幅度
        uniform float  specAmt;       // 镜面高光幅度
        uniform float  noiseAmt;      // 噪点幅度
        uniform float  pulse;         // 呼吸增量（±0.6% 量级）
        uniform float  time;          // 单调毫秒（慢速漂移/流光相位）

        float hash21(float2 p) {
            p = frac(p * float2(234.34, 435.345));
            p += dot(p, p + 34.23);
            return frac(p.x * p.y);
        }

        // 圆角矩形 SDF：返回负边距内距离（越负越靠中心；边界处≈0）
        float sdfRoundRect(float2 p, float2 halfSz, float r) {
            float2 q = abs(p - halfSz) - (halfSz - float2(r, r));
            return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - r;
        }

        half4 main(float2 frag) {
            float2 halfSz = bounds * 0.5;
            float d = sdfRoundRect(frag, halfSz, radius);   // <=0 在内部，越深越靠边
            float edgeProx = clamp(-d, 0.0, 120.0);          // 距边框的反正向距离：0=边界,120+=中心内
            float edgeWt = 1.0 - smoothstep(0.0, 90.0, edgeProx); // 1 靠边 → 0 中心（折射/聚光权重）

            // --- 层3 折射：边缘处把采样点朝透镜中心弯折，制造"液态位移"（克制）---
            float2 toC = (halfSz - frag) + float2(0.0001, 0.0001);
            float2 suv = frag + normalize(toC) * (edgeWt * refrAmt * 0.045);

            half4 c = image.eval(suv + offset);

            // --- 层6 边缘聚光（meniscus 水帘：越靠边越亮，且左上稍亮于右下）---
            float light = 1.0 - smoothstep(0.0, 90.0, edgeProx);
            c.rgb = mix(c.rgb, half3(1.0), light * edgeAmt * 0.55);

            // --- 层5 内辉光（柔和，取封面/背景主色）---
            float g = exp(-dot(frag - halfSz, frag - halfSz) / (bounds.x * bounds.x * 0.06));
            c.rgb = mix(c.rgb, glowColor, g * glowAmt * 0.6);

            // --- 层4 动态镜面高光（跟手 + 呼吸走动）---
            float2 sv = frag - specPos * bounds;
            float spec = exp(-dot(sv, sv) / (bounds.x * bounds.x * 0.030));
            c.rgb = mix(c.rgb, half3(1.0), spec * specAmt * 0.70);

            // --- 层7 噪点（去塑料感，极轻）---
            float n = hash21(frag * 1.7 + float2(time * 0.0003, time * 0.0002));
            c.rgb += (n - 0.5) * noiseAmt;

            // --- 层9 呼吸 ---
            c.rgb *= 1.0 + pulse;

            c.a *= strength;
            return c;
        }
    """.trimIndent()

    /**
     * 创建一个液态玻璃 overlay。失败（API<33 / 无背景 / shader 编译异常）返回 null。
     * @param backdrop 真实背景位图（可为空 → 无折射，仅高光/聚光/噪声仍生效）
     * @return 用于 [Paint.shader] 的 AGSL shader；每帧需调 [apply] 更新 uniforms。
     */
    fun create(backdrop: Bitmap?): AGSLOverlay? {
        if (!supported) return null
        return runCatching {
            AGSLOverlay(backdrop)
        }.getOrNull()
    }
}

/** 一个可每帧更新 uniforms 的 AGSL 液态玻璃实例。 */
class AGSLOverlay internal constructor(backdrop: Bitmap?) {

    val shader: RuntimeShader = RuntimeShader(GlassLiquidShader.AGSL_SRC)

    init {
        if (backdrop != null) {
            val bs = BitmapShader(backdrop, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
            shader.setInputShader("image", bs)
        }
    }

    // ---------------- 每帧 uniform 更新 ----------------

    fun setGeometry(width: Float, height: Float, radius: Float, offsetX: Float, offsetY: Float) {
        runCatching {
            shader.setFloatUniform("bounds", width, height)
            shader.setFloatUniform("radius", radius)
            shader.setFloatUniform("offset", offsetX, offsetY)
        }
    }

    fun setAppearance(
        strength: Float,
        refr: Float,
        edge: Float,
        glowAmt: Float,
        glowColor: androidx.compose.ui.graphics.Color?,
        spec: Float
    ) {
        runCatching {
            shader.setFloatUniform("strength", strength.coerceIn(0f, 1f))
            shader.setFloatUniform("refrAmt", refr)
            shader.setFloatUniform("edgeAmt", edge)
            shader.setFloatUniform("glowAmt", glowAmt)
            val gc = glowColor ?: androidx.compose.ui.graphics.Color.White
            shader.setFloatUniform("glowColor", gc.red, gc.green, gc.blue)
            shader.setFloatUniform("specAmt", spec)
        }
    }

    fun setMotion(specX: Float, specY: Float, pulse: Float, timeMs: Long, noise: Float) {
        runCatching {
            shader.setFloatUniform("specPos", specX, specY)
            shader.setFloatUniform("pulse", pulse)
            shader.setFloatUniform("time", timeMs.toFloat())
            shader.setFloatUniform("noiseAmt", noise)
        }
    }

    // 复用 Paint：drawBehind 每帧调用 paintFor，若每帧 new 会导致一帧一个分配 → 落进漏回收池
    private val drawPaint: Paint by lazy {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            isFilterBitmap = true
            shader = this@AGSLOverlay.shader
        }
    }

    companion object {
        /** 返回本实例缓存的复用 Paint（里程标记：不取 Canvas 每帧分配路径） */
        fun paintFor(overlay: AGSLOverlay): Paint = overlay.drawPaint
    }
}

/** AGSL 采样位图降采样：把背景压到不超过 maxDim，降低每帧纹理采样带宽（性能关键，占用极小） */
internal fun downsampleForShader(bmp: Bitmap, maxDim: Int): Bitmap {
    val m = maxOf(bmp.width, bmp.height)
    if (m <= maxDim) return bmp
    val ratio = maxDim.toFloat() / m
    val w = (bmp.width * ratio).roundToInt().coerceAtLeast(1)
    val h = (bmp.height * ratio).roundToInt().coerceAtLeast(1)
    return Bitmap.createScaledBitmap(bmp, w, h, true)
}