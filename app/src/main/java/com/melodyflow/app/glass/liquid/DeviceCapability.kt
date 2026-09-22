package com.melodyflow.app.glass.liquid

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.content.getSystemService

/**
 * 设备渲染能力分级 —— 决定「玻璃」走哪条渲染路径。
 *
 * ## 为什么必须在 App 启动时就检测（而不是挂载后再判断）
 * 分级结果一旦在 Compose 树里延迟判断,某些子节点会先以「高端路径」进入合成,
 * 随后再降级 —— 这一来一回会产生一次额外的 graphics layer 分配/回收。
 * 因此:[init] 在 Application.onCreate 调一次,Compose 侧只读缓存值,永不再算。
 *
 * ## 三档语义
 * | 档位     | 语义                          | 渲染路径                                   |
 * |----------|-------------------------------|--------------------------------------------|
 * | FULL     | 高端: API31+ 且内存充足        | Haze → RenderEffect 真背景模糊 + 饱和度     |
 * | FROSTED  | 中端: API31+ 但内存吃紧        | 同上,但模糊半径压到 [FROSTED_MAX_BLUR_DP]   |
 * | FLAT     | 低端/无障碍: 见 [detect]       | 完全绕过模糊,纯色底 + 边缘高光,零离屏分配   |
 */
enum class GlassTier(
    val label: String,
    /** 该档是否允许使用背景模糊 */
    val supportsBlur: Boolean
) {
    FULL("完整液态玻璃", supportsBlur = true),
    FROSTED("磨砂降级", supportsBlur = true),
    FLAT("平面降级", supportsBlur = false),
}

object DeviceCapability {

    private const val TAG = "DeviceCapability"

    // ================= 可调阈值（集中在此,避免散落在业务里）=================

    /** 「高端」判定: 物理内存 ≥ 4GB（用户约定的分界线）。 */
    private const val HIGH_END_RAM_BYTES = 4L * 1024 * 1024 * 1024

    /** 「高端」判定: 单进程可用堆 ≥ 192MB。低于此值即使机型新也不堪 THEN 模糊之重。 */
    private const val HIGH_END_MEM_CLASS_MB = 192

    /** RenderEffect（真背景模糊）的最小系统版本: Android 12 / API 31。 */
    private const val RENDER_EFFECT_MIN_API = Build.VERSION_CODES.S

    /** 平面降级默认的最大模糊半径(dp),任何档位都不得超过。 */
    const val MAX_BLUR_DP = 20f

    /** 中端档的上限: 低端设备使用的模糊半径。 */
    const val FROSTED_MAX_BLUR_DP = 8f

    // ================= 状态 =================

    /** 关键路径只读缓存,避免每次 Composable 重组都去读 Settings/ActivityManager。 */
    @Volatile
    private var cached: GlassTier? = null

    /** 调试/客服兜底用: 手动钉死档位,优先级高于自动检测。 */
    @Volatile
    var manualOverride: GlassTier? = null

    /**
     * 启动期一次性检测。建议在 Application.onCreate 调用。
     */
    fun init(context: Context) {
        cached = detect(context)
    }

    /** 读取当前档位。未 [init] 过则返回此刻检测结果并缓存。 */
    fun current(context: Context): GlassTier {
        manualOverride?.let { return it }
        cached?.let { return it }
        val t = detect(context)
        cached = t
        return t
    }

    // ================= 检测逻辑 =================

    /**
     * 能力检测。判定优先级: 无障碍 > 低内存 > 系统版本 > 物理内存。
     *
     * 注意: 冲突维度是 **Kotlin/Compose API 与 GPU 能力**,与 minSdk 无关;
     * minSdk 保持不变即可 —— 低端机走 [GlassTier.FLAT] 分支,不需要任何系统 API。
     */
    fun detect(context: Context): GlassTier {
        // 手动/客服兜底钩子:设置 → 外观 或 adb 显式写入 tier_override 时优先。
        // 默认 null → 完全等价未写之前。这也是玻璃档位"可随时调整"的兑现入口。
        readTierOverride(context)?.let { override ->
            Log.i(TAG, "tier: override -> $override")
            return override
        }
        return detectAuto(context).also { t ->
            Log.i(
                TAG,
                "tier: auto -> ${t.name} (api=${Build.VERSION.SDK_INT}, " +
                    "memClass=${context.getSystemService<ActivityManager>()?.memoryClass}MB, " +
                    "lowRam=${context.getSystemService<ActivityManager>()?.isLowRamDevice})"
            )
        }
    }

    /**
     * 自动检测主体。伽档处理逻辑见 [detect] 的注释;与性能无关的可观测日志已外置。
     */
    private fun detectAuto(context: Context): GlassTier {
        val am = context.getSystemService<ActivityManager>()
        return when {
            // ① 无障碍优先: 「降低透明度 / 提高对比度」一旦开启,直接给不透明背景。
            isReduceTransparencyEnabled(context) || isHighContrastEnabled(context) -> GlassTier.FLAT

            // ② 系统声明的低内存设备（Android Go 等）,连离屏缓冲都可能 OOM。
            am != null && isLowRamDevice(am) -> GlassTier.FLAT

            // ③ 系统版本不足以支持 RenderEffect → 零 GPU 开销的平面分支。
            Build.VERSION.SDK_INT < RENDER_EFFECT_MIN_API -> GlassTier.FLAT

            // ④ API 够,但内存吃紧 → 磨砂降级:同一条 RenderEffect 路径,只收紧模糊半径。
            else -> {
                val totalRam = totalRamBytes(am)
                val memoryClassMb = am?.memoryClass ?: HIGH_END_MEM_CLASS_MB
                val roomy = totalRam >= HIGH_END_RAM_BYTES && memoryClassMb >= HIGH_END_MEM_CLASS_MB
                if (roomy) GlassTier.FULL else GlassTier.FROSTED
            }
        }
    }

    /** 读取设置/测试写入的档位覆写;未写或值非法返回 null(走自动检测)。 */
    private fun readTierOverride(context: Context): GlassTier? {
        val name = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_TIER_OVERRIDE, null) ?: return null
        return runCatching { GlassTier.valueOf(name) }.getOrNull()
    }

    // ================= 版本感知的检测记录 =================

    const val PREFS = "mf_glass_capability"
    private const val KEY_VERSION = "detected_version"
    private const val KEY_TIER = "tier"
    private const val KEY_TIER_OVERRIDE = "tier_override"

    /**
     * 新装 / 版本更新后返回 true —— 用于「自动弹出并引导用户检测（可跳过）」。
     * 每个版本只打扰一次;版本号不同才再问。
     */
    fun needsDetection(context: Context, versionCode: Int): Boolean {
        val sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return sp.getInt(KEY_VERSION, -1) != versionCode
    }

    /** 真正跑一次检测并落盘 */
    fun runDetection(context: Context, versionCode: Int): GlassTier {
        val t = detect(context)
        cached = t
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_VERSION, versionCode)
            .putString(KEY_TIER, t.name)
            .apply()
        return t
    }

    /** 用户选择「跳过」:按当前档位直接落盘,本版本不再提示 */
    fun skipDetection(context: Context, versionCode: Int) {
        val t = current(context)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_VERSION, versionCode)
            .putString(KEY_TIER, t.name)
            .apply()
    }

    /** 详情页展示用的一句话说明 */
    fun describe(context: Context): String {
        val t = current(context)
        val ramGb = totalRamBytes(context.getSystemService()) / (1024f * 1024 * 1024)
        return "档位 ${t.label} · API ${Build.VERSION.SDK_INT} · 内存 %.1fGB".format(ramGb)
    }

    // ================= 无障碍开关探测 =================

    /**
     * 「降低透明度」在各 ROM 上没有统一常量,常见 key 如下,逐个尝试读取。
     * 读取失败静默忽略 —— 宁可少降级一次,也不能因为 Settings 权限问题崩在启动路径。
     */
    fun isReduceTransparencyEnabled(context: Context): Boolean {
        val resolver = context.contentResolver ?: return false
        val keys = arrayOf(
            "reduce_transparency",                 // 原生/部分 AOSP ROM
            "accessibility_reduce_transparency",   // 部分厂商实现
            "display_transparency_disable"         // 早期 MIUI 候选
        )
        for (k in keys) {
            val on = runCatching {
                Settings.Secure.getString(resolver, k)?.toBooleanStrictOrNull()
                    ?: Settings.Global.getString(resolver, k)?.toBooleanStrictOrNull()
            }.getOrNull()
            if (on == true) return true
        }
        return false
    }

    private fun isHighContrastEnabled(context: Context): Boolean {
        val resolver = context.contentResolver ?: return false
        return runCatching {
            Settings.Secure.getInt(resolver, "high_text_contrast_enabled", 0) == 1
        }.getOrDefault(false)
    }

    @Suppress("DEPRECATION") // isLowRamDevice 无替代 API
    private fun isLowRamDevice(am: ActivityManager): Boolean =
        runCatching { am.isLowRamDevice }.getOrDefault(false)

    private fun totalRamBytes(am: ActivityManager?): Long {
        if (am == null) return 0L
        return runCatching {
            val mi = ActivityManager.MemoryInfo()
            am.getMemoryInfo(mi)
            mi.totalMem
        }.getOrDefault(0L)
    }
}
