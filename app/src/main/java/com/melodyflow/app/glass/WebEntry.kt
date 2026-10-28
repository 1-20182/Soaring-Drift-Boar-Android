package com.melodyflow.app.glass

import android.content.Context
import android.content.Intent

/**
 * 全局唯一的前端入口。
 *
 * 背景：Web 前端（[WebPlayerActivity]）上线后，旧 Compose 界面仍散落在若干入口里
 * （新手引导、通知栏点回 App、桌面 alias、深链…）。历史上出现过「用户莫名其妙进回旧界面」，
 * 根因就是这些入口各自写死 `GlassHomeActivity`。
 *
 * 规则（改动入口时务必遵守）：
 *  1. **任何"回 App / 进首页"的意图都必须走这里**，禁止再直接 new 旧 Activity；
 *  2. 旧界面（[GlassHomeActivity] / `PlayerActivity`）内部用 [allowLegacy] 作为保险丝：
 *     没有显式放行就被重定向回 Web，保证用户不可能被留在旧界面；
 *  3. [from] 只用于日志与排查，便于定位是哪个入口漏改。
 */
object WebEntry {

    const val EXTRA_FROM = "web_from"

    /** 旧界面放行开关：仅调试时手动置 true；正常运行恒为 false。 */
    @Volatile
    var allowLegacy: Boolean = false

    /** 进 Web 首页（清栈单例，避免多实例）。 */
    fun homeIntent(ctx: Context, from: String): Intent =
        Intent(ctx, WebPlayerActivity::class.java).apply {
            putExtra(EXTRA_FROM, from)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
        }

    fun home(ctx: Context, from: String) {
        runCatching { ctx.startActivity(homeIntent(ctx, from)) }
            .onFailure { android.util.Log.w("WebEntry", "open web failed from=$from: ${it.message}") }
    }

    /** 判断某个 Activity 是否应当被重定向（旧界面保险丝调用）。 */
    fun shouldRedirect(): Boolean = !allowLegacy
}
