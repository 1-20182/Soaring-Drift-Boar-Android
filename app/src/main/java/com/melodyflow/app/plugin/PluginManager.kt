package com.melodyflow.app.plugin

import android.content.Context
import android.util.Log
import com.melodyflow.app.data.MusicRepository
import com.melodyflow.app.model.MusicSource

/**
 * 插件管理器（插件化入口）。
 *
 * 职责：
 * - [init]：App 启动时注册内置插件（路线3 规格化的落地）。
 * - [pluginForSource]：内置源按 server 取插件，供源选择/播放分发复用。
 * - 路线2（自定义源成独立可切换插件）与路线1（落雪式 JS 插件）为后续阶段。
 *
 * 只增不改：本类只向 PluginRegistry 增补实例，不触碰 MusicRepository 主链路。
 */
object PluginManager {
    private const val TAG = "PluginManager"

    fun init(context: Context) {
        val repo = MusicRepository.getInstance(context)
        register(MetingPlugin(repo, "netease", "网易云音乐", MusicSource.NETEASE))
        register(MetingPlugin(repo, "tencent", "QQ音乐", MusicSource.QQ))
        Log.i(TAG, "已注册内置插件: ${PluginRegistry.all().map { it.id }}")

        // ponytail: 落雪 JS 插件（路线1）——初始化市场管理并按需恢复已启用插件注册
        com.melodyflow.app.data.LxPluginManager.init(context)

        // ponytail: 一次性 DEBUG 自检——插件契约回归的最小可运行检查。
        // 若将来搜索/取址/歌词/歌单任一能力映射被误改，这里会立刻暴露。
        if (com.melodyflow.app.BuildConfig.DEBUG) {
            selfCheck()
            // ponytail: JS 运行时端到端自检（内联插件，后台线程执行，详见 LxPluginManager）
            com.melodyflow.app.data.LxPluginManager.debugRuntimeSelfCheck()
        }
    }

    /** 内置源按 server 取插件；未知返回 null */
    fun pluginForSource(source: MusicSource): MusicPlugin? = PluginRegistry.byId(source.server)

    private fun register(plugin: MusicPlugin) {
        PluginRegistry.register(plugin)
    }

    private fun selfCheck() {
        val missing = setOf("netease", "tencent") - PluginRegistry.all().map { it.id }.toSet()
        check(missing.isEmpty()) { "插件注册表缺内置源: $missing" }
        // ponytail: 仅校验两个内置源为完整 MetingPlugin；JS 插件（LxJsRuntimePlugin）类型不同，不在此断言
        check(PluginRegistry.byId("netease") is MetingPlugin) { "内置源 netease 应为 MetingPlugin" }
        check(PluginRegistry.byId("tencent") is MetingPlugin) { "内置源 tencent 应为 MetingPlugin" }
        Log.i(TAG, "插件自检通过: ${PluginRegistry.all().map { "${it.id}:${it.name}" }}")
    }
}