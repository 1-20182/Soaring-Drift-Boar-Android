package com.melodyflow.app.data

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.reflect.TypeToken
import com.melodyflow.app.plugin.LxJsRuntimePlugin
import com.melodyflow.app.plugin.PluginRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

// ============================================================
// 落雪插件市场数据模型
// ============================================================

/** 市场清单中的一条插件 */
data class LxMarketItem(val name: String, val url: String, val version: String)

/** 已安装插件（含本地导入） */
data class LxPluginInfo(
    val id: String,
    val name: String,
    val version: String,
    val url: String,    // 空=本地导入
    val enabled: Boolean
)

// ============================================================
// 落雪插件市场 + 本地存储 + 生命周期
// ============================================================

/**
 * 落雪插件市场管理（插件化·路线1 落地）。
 *
 * - 市场拉取：真实清单 https://mf.ikunshare.top/plugins.json（{plugins:[{name,url,version}]}）
 * - 本地存储：filesDir/plugins/<id>/index.js
 * - 安装/卸载/开关：实例化 [LxJsRuntimePlugin] 注册进 [PluginRegistry]，enabled 才注册
 *
 * 根因：这些第三方 .js 音源按 Node 环境编写，能否跑通取决于协议兼容，LxJsRuntimePlugin
 * 全链路兜底，管理本身绝不崩溃。ponytail: 已知上限——市场只接了这一份真实清单，
 * 其余流传源地址难保长期可用，故安装失败会给出明确原因而不是静默吞掉。
 */
object LxPluginManager {
    private const val TAG = "LxPluginMgr"
    private const val PREFS = "lx_plugins"
    private const val KEY_INSTALLED = "installed"

    private val gson = Gson()
    private var context: Context? = null
    private var prefs: SharedPreferences? = null

    private val http = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    fun init(ctx: Context) {
        context = ctx.applicationContext
        prefs = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        // CQ-26: 一次解析复用到注册与日志，避免每个启用插件重复 gson 反序列化
        val enabled = all().filter { it.enabled }
        enabled.forEach { registerInfo(it) }
        Log.i(TAG, "已恢复插件注册: ${enabled.map { "${it.name}(${if (it.enabled) "开" else "关"})" }}")
    }

    fun pluginsDir(): File {
        // CQ-20: 显式非空校验，把 init 前访问的静默 NPE 换成可读异常
        val ctx = context ?: throw IllegalStateException("LxPluginManager.init() 未调用即访问 pluginsDir()")
        return File(ctx.filesDir, "plugins").apply { mkdirs() }
    }

    // ponytail: JS 运行时端到端自检（DEBUG 专用）——内联最小插件，断言能真正跑出歌曲行，
    // 保证 QuickJS 引擎 + 环境注入 + 结果归一化不是"只编译过"。放后台线程，不阻塞主进程启动。
    fun debugRuntimeSelfCheck() {
        Thread({
            val testDir = File(pluginsDir(), "__selftest")
            try {
                runCatching {
                    testDir.mkdirs()
                    val js = "module.exports = { " +
                        "search: function(kw, p, t){ " +
                        "  return [{ name: kw + ' test', artist: 'SC', album: '', id: 'sc0', picUrl: '' }]; " +
                        "} };"
                    val file = File(testDir, "index.js")
                    file.writeText(js)
                    val plugin = LxJsRuntimePlugin("__selftest", "自检", file)
                    val rows = runBlocking { plugin.search("自检") }
                    check(rows.isNotEmpty()) { "JS 运行时未返回任何歌曲" }
                    check(rows[0].name.contains("自检")) { "JS 运行时字段映射异常: ${rows[0].name}" }
                }.onSuccess { Log.i(TAG, "JS 插件运行时自检通过") }
                 .onFailure { Log.e(TAG, "JS 插件运行时自检失败: ${it.message}") }
                // diag(临时): 逐一跑已启用插件，捕获完整异常链，定位"cannot convert to object"的具体构造
                for (info in all().filter { it.enabled }) {
                    val p = PluginRegistry.byId(info.id) ?: continue
                    val o = runCatching { runBlocking { p.search("test") } }
                    val e = o.exceptionOrNull()
                    Log.i(TAG, "DIAG 插件=${info.name} id=${info.id} rows=${o.getOrNull()?.size} " +
                        "err=${e?.message} fullForce=${e?.message?.take(400)}")
                }
            } finally {
                testDir.deleteRecursively() // 自检临时文件，用完即删，不留垃圾
            }
        }, "lx-selftest").start()
    }

    // ------- 市场 -------

    /**
     * 拉取市场清单（多镜像聚合，不抛）。
     *
     * ponytail: 生态扩容——原单地址市场（mf.ikunshare.top）已经常失效/需密码，且容纳量小。
     * 改为「已知稳定基线 + 若干 JSON 镜像 + GitHub 集合仓库目录列举」并行并集，
     * 任一镜像可达即生效，最终按 name 去重（越靠前的镜像优先级越高）。
     * 天花板：集合仓库里个别老 .js 可能跑不通，属容错内；升级路径=扩镜像/维护推荐名单。
     */
    suspend fun fetchMarket(): List<LxMarketItem> = withContext(Dispatchers.IO) {
        val collected = ArrayList<List<LxMarketItem>>()
        collected.add(FALLBACK_PLUGINS) // 已知稳定基线（pdone 8 源）
        for (url in MARKET_JSON_URLS) {
            runCatching { fetchMarketJson(url) }.getOrNull()?.let { r ->
                if (r.isNotEmpty()) collected.add(r)
            }
        }
        for (src in MARKET_REPOS) {
            runCatching { fetchRepoDir(src) }.getOrNull()?.let { r ->
                if (r.isNotEmpty()) collected.add(r)
            }
        }
        val seen = HashSet<String>()
        val merged = ArrayList<LxMarketItem>()
        for (list in collected) for (item in list) {
            val key = item.name.trim().lowercase()
            if (key.isEmpty() || !seen.add(key)) continue
            merged.add(item)
        }
        merged.ifEmpty { FALLBACK_PLUGINS }
    }

    /**
     * 落雪 JSON 市场镜像（预留）。
     * 说明：原 mf.ikunshare.top/plugins.json 现已密码失效，且其中条目是 MusicFree 格式
     * （wy/mg/kg/kw），我们引擎不兼容，故不接入。此处留空扩展位——将来有稳定且为
     * 落雪格式的 JSON 镜像时往列表加 URL 即可。
     */
    private val MARKET_JSON_URLS: List<String> = listOf(
        // "https://example.com/plugins.json",
    )

    /** 落雪格式插件集合仓库（Contents API 根目录列举，实测含 20+ 个 .js）。 */
    private val MARKET_REPOS = listOf(
        GitHubSource("xzh767", "lxmusic-source-all", ""),
    )

    /** 从单一 JSON 镜像拉取并解析市场清单。 */
    private suspend fun fetchMarketJson(url: String): List<LxMarketItem> = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(url).header("User-Agent", "MelodyFlow").build()
        http.newCall(req).execute().use {
            if (!it.isSuccessful) return@withContext emptyList()
            parseMarket(it.body?.string().orEmpty())
        }
    }

    /** 用 GitHub Contents API 列举集合仓库目录下的 .js 插件（走 fetchResource 加速竞速）。 */
    private suspend fun fetchRepoDir(src: GitHubSource): List<LxMarketItem> = withContext(Dispatchers.IO) {
        val path = if (src.dirPath.isBlank()) "" else "/${src.dirPath}"
        val url = "https://api.github.com/repos/${src.owner}/${src.repo}/contents$path"
        // CQ-8: api.github.com 直连国内常被墙，复用 fetchResource 叠加镜像竞速
        val body = fetchResource(url) ?: return@withContext emptyList()
        val arr = runCatching {
            gson.fromJson(body.trimStart('\uFEFF', '\uFFFD', ' '), com.google.gson.JsonArray::class.java)
        }.getOrNull() ?: return@withContext emptyList()
        val out = ArrayList<LxMarketItem>()
        for (e in arr) {
            val o = e.asJsonObject
            if (o.get("type")?.asString != "file") continue
            val name = o.get("name")?.asString ?: continue
            if (!name.endsWith(".js")) continue
            val dl = o.get("download_url")?.asString ?: continue
            val title = name.removeSuffix(".js").trim()
            if (title.isEmpty()) continue
            out.add(LxMarketItem(title, dl, ""))
        }
        out
    }

    /**
     * 市场插件的 README 地址推导。
     * ponytail: 落雪生态的 README 统一放在仓库根（pdone/lx-music-source、xzh767/lxmusic-source-all
     * 均只有根 README.md，各音源子目录无单独 README），故一律返回 {owner}/{repo}/main/README.md。
     */
    fun readmeUrl(item: LxMarketItem): String? {
        val m = Regex("""^https://raw\.githubusercontent\.com/([^/]+)/([^/]+)/main/.+\.js$""")
            .find(item.url) ?: return null
        val (owner, repo) = m.destructured
        return "https://raw.githubusercontent.com/$owner/$repo/main/README.md"
    }

    /**
     * 拉取插件 README 说明（复用 fetchResource 自动加速）。
     * 无 README / 拉取到的是 HTML 404 页时返回 null，由调用方回退到 JS 头部注释。
     */
    suspend fun fetchMarketItemReadme(item: LxMarketItem): String? {
        val url = readmeUrl(item) ?: return null
        val raw = fetchResource(url) ?: return null
        val text = raw.trim()
        // ponytail: GitHub 或镜像对不存在的路径返回 HTML 404 页，绝不能当说明显示
        if (text.isEmpty()) return null
        if (text.startsWith("<!") ||
            text.startsWith("<html", ignoreCase = true) ||
            text.startsWith("<!doctype", ignoreCase = true)) {
            return null
        }
        return text
    }

    private fun parseMarket(raw: String): List<LxMarketItem> {
        // ponytail: 项目约定——Gson + BOM 修剪（163api 类非标 JSON 兼容）
        val body = raw.trimStart('\uFEFF', '\uFFFD', ' ')
        val root = gson.fromJson(body, JsonObject::class.java) ?: return emptyList()
        val plugins = root.get("plugins")?.asJsonArray ?: return emptyList()
        val out = ArrayList<LxMarketItem>()
        for (e in plugins) {
            val o = e.asJsonObject
            val name = o.get("name")?.asString ?: continue
            val url = o.get("url")?.asString ?: continue
            out.add(LxMarketItem(name, url, o.get("version")?.asString ?: ""))
        }
        return out
    }

    // ------- 加速下载（落选插件自动配置加速服务） -------

    /**
     * ponytail: GitHub 加速镜像。直连 raw.githubusercontent.com 在国内经常超时/被墙，
     * 安装与加载说明时叠加镜像前缀并发竞速，取首个可达线路。
     * 两种前缀格式：gh-proxy/gh.idayer 复用整 URL（https://镜像/https://源地址）；
     * ghproxy.net/gh.llkk.cc/ghproxy.cn/ghp.ci 取源地址去掉协议后的 path（官方加速链接格式）。
     * 天花板：镜像站点稀缺时会整体失败；升级路径：接入更多镜像/故障自动切换。
     */
    private fun acceleratedUrls(url: String): List<String> {
        val isGithub = url.startsWith("https://raw.githubusercontent.com/") ||
            url.startsWith("https://github.com/") ||
            url.startsWith("https://api.github.com/")
        if (!isGithub) return listOf(url) // 非 GitHub 地址不做加速
        val path = url.removePrefix("https://")
        val urls = linkedSetOf<String>()
        urls.add(url)                                  // 直连
        urls.add("https://gh-proxy.com/$url")          // 整 URL 前缀
        urls.add("https://gh.idayer.com/$url")
        urls.add("https://ghproxy.net/$path")          // path 前缀（官方加速链接格式）
        urls.add("https://gh.llkk.cc/$path")
        urls.add("https://ghproxy.cn/$path")
        urls.add("https://ghp.ci/$path")
        return urls.toList()
    }

    /**
     * 并发竞速下载插件资源（直连 + 加速镜像），返回第一个成功且非空的正文。
     * 无敌手返回 null（调用方给明确失败提示）。供安装与「加载说明」共用。
     */
    suspend fun fetchResource(url: String): String? = withContext(Dispatchers.IO) {
        val candidates = acceleratedUrls(url)
        coroutineScope {
            val winner = CompletableDeferred<String?>()
            val remaining = AtomicInteger(candidates.size)
            // CQ-5: 首胜即早退——记录 Call，winner 一出现 cancel 其余（http timeout / 慢镜像不再拖满），父 scope 立刻返回
            val calls = ArrayList<okhttp3.Call>(candidates.size)
            for (u in candidates) {
                val req = Request.Builder().url(u).header("User-Agent", "MelodyFlow").build()
                val call = http.newCall(req)
                calls.add(call)
                launch(Dispatchers.IO) {
                    var ok = false
                    try {
                        val body = call.execute().use { resp ->
                            if (resp.isSuccessful) resp.body?.string() else null
                        }
                        if (!body.isNullOrEmpty()) {
                            ok = true
                            winner.complete(body)
                        }
                    } catch (_: Exception) { }
                    if (!ok && remaining.decrementAndGet() <= 0) winner.complete(null)
                }
            }
            val result = winner.await()
            calls.forEach { it.cancel() }  // 胜者 call 已闭合，cancel 无害
            result
        }
    }

    // ------- 安装 / 导入 ----

    /** 从市场安装：下载 .js 落盘并注册 */
    suspend fun installFromMarket(item: LxMarketItem): InstallResult = withContext(Dispatchers.IO) {
        runCatching {
            val id = uniqueId(slug(item.url), item.name)
            val code = fetchResource(item.url)
                ?: return@withContext InstallResult.fail("下载失败（直连与加速线路均不可达）")
            if (!code.contains("exports") && !code.contains("init")) {
                return@withContext InstallResult.fail("非插件内容（缺少 exports/init）")
            }
            val file = File(pluginsDir(), "$id/index.js").apply { parentFile?.mkdirs() }
            file.writeText(code)
            saveInfo(LxPluginInfo(id, item.name, item.version, item.url, true))
            register(id)
            InstallResult.ok(id, item.name)
        }.getOrElse { InstallResult.fail(it.message ?: "未知错误") }
    }

    /** 本地导入：直接写入 .js */
    suspend fun importLocal(name: String, js: String): InstallResult = withContext(Dispatchers.IO) {
        runCatching {
            val id = uniqueId(slug(name) + "-local", name)
            if (!js.contains("exports") && !js.contains("init")) {
                return@withContext InstallResult.fail("非插件内容（缺少 exports/init）")
            }
            val file = File(pluginsDir(), "$id/index.js").apply { parentFile?.mkdirs() }
            file.writeText(js)
            saveInfo(LxPluginInfo(id, name, "local", "", true))
            register(id)
            InstallResult.ok(id, name)
        }.getOrElse { InstallResult.fail(it.message ?: "未知错误") }
    }

    // ------- 卸载 / 开关 ----

    fun uninstall(id: String) {
        PluginRegistry.unregister(id)
        File(pluginsDir(), id).deleteRecursively()
        all().filter { it.id != id }.let { saveAll(it) }
    }

    fun setEnabled(id: String, enabled: Boolean) {
        val all = all().toMutableList()
        val idx = all.indexOfFirst { it.id == id }
        if (idx < 0) return
        all[idx] = all[idx].copy(enabled = enabled)
        saveAll(all)
        if (enabled) register(id) else PluginRegistry.unregister(id)
    }

    fun all(): List<LxPluginInfo> {
        val json = prefs?.getString(KEY_INSTALLED, null) ?: return emptyList()
        return try {
            gson.fromJson<List<LxPluginInfo>>(
                json.trimStart('\uFEFF', '\uFFFD', ' '),
                object : TypeToken<List<LxPluginInfo>>() {}.type
            ) ?: emptyList()
        } catch (t: Throwable) {
            emptyList()
        }
    }

    fun issueById(id: String): LxPluginInfo? = all().firstOrNull { it.id == id }

    private fun register(id: String) {
        val info = issueById(id) ?: return
        registerInfo(info)
    }

    private fun registerInfo(info: LxPluginInfo) {
        val file = File(pluginsDir(), "${info.id}/index.js")
        if (!file.exists()) return
        PluginRegistry.register(LxJsRuntimePlugin(info.id, info.name, file))
    }

    private fun saveInfo(info: LxPluginInfo) {
        val list = all().filter { it.id != info.id }.toMutableList().also { it.add(info) }
        saveAll(list)
    }

    private fun saveAll(list: List<LxPluginInfo>) {
        prefs?.edit()?.putString(KEY_INSTALLED, gson.toJson(list))?.apply()
    }

    private fun slug(url: String): String {
        // 取 URL 最后一段去 .js/.mjs，再归并仅保留 [a-z0-9-]
        val seg = url.substringAfterLast('/').substringBeforeLast('.').lowercase()
        return seg.filter { it.isLetterOrDigit() || it == '-' }
    }

    private fun uniqueId(base: String, name: String): String {
        val used = all().map { it.id }.toSet()
        if (base.isNotBlank() && base !in used) return base
        if (base.isBlank()) return "lx${name.hashCode().and(0x7fffffff)}"
        var n = 1
        while ("$base-$n" in used) n++
        return "$base-$n"
    }

    // ponytail: pdone 社区维护的落雪音源列表（https://github.com/pdone/lx-music-source）
    // 作为稳定基线，与其他镜像（JSON/集合仓库）并集后按名去重。
    private val FALLBACK_PLUGINS = listOf(
        LxMarketItem("SixYin", "https://raw.githubusercontent.com/pdone/lx-music-source/main/sixyin/latest.js", "2025-11"),
        LxMarketItem("Huibq", "https://raw.githubusercontent.com/pdone/lx-music-source/main/huibq/latest.js", "2026-01"),
        LxMarketItem("Flower", "https://raw.githubusercontent.com/pdone/lx-music-source/main/flower/latest.js", "2025-04"),
        LxMarketItem("LX", "https://raw.githubusercontent.com/pdone/lx-music-source/main/lx/latest.js", "2025-11"),
        LxMarketItem("ikun", "https://raw.githubusercontent.com/pdone/lx-music-source/main/ikun/latest.js", "2026-01"),
        LxMarketItem("Grass", "https://raw.githubusercontent.com/pdone/lx-music-source/main/grass/latest.js", "2025-04"),
        LxMarketItem("JuheApi", "https://raw.githubusercontent.com/pdone/lx-music-source/main/juhe/latest.js", "2025-11"),
        LxMarketItem("QDY", "https://raw.githubusercontent.com/pdone/lx-music-source/main/qdy/latest.js", "2026-02"),
    )
}

/** 一个落雪格式插件集合仓库（通过 GitHub Contents API 列举目录里的 .js）。 */
private data class GitHubSource(val owner: String, val repo: String, val dirPath: String)

/** 安装/导入结果（UI 提示用） */
data class InstallResult(val ok: Boolean, val id: String = "", val name: String = "", val error: String = "") {
    companion object {
        fun ok(id: String, name: String) = InstallResult(true, id, name)
        fun fail(msg: String) = InstallResult(false, error = msg)
    }
}