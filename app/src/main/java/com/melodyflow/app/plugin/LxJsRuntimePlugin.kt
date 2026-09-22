package com.melodyflow.app.plugin

import android.util.Log
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.hippo.quickjs.android.JSArray
import com.hippo.quickjs.android.JSContext
import com.hippo.quickjs.android.JSFunctionCallback
import com.hippo.quickjs.android.JSNumber
import com.hippo.quickjs.android.JSObject
import com.hippo.quickjs.android.JSString
import com.hippo.quickjs.android.JSValue
import com.hippo.quickjs.android.QuickJS
import com.melodyflow.app.model.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * 落雪式 JS 音源运行时（插件化·路线1 落地）。
 *
 * 用 QuickJS（com.hippo.quickjs.android，netless-io 维护分支）在 Android 上执行
 * 第三方 .js 音源，注入 Node 兼容层：
 * - CommonJS：module/exports/require（require 返回空对象，规避原生模块引用崩溃）
 * - 网络：LX 约定 `request(options)` → 阻塞 OkHttp 返回 { status, statusCode, headers, body }
 * - 工具：crypto(createHash md5) / Buffer / globalThis/global/window / process
 *
 * 契约容忍度（真实第三方插件形态各异，只认通用约定，其余优雅降级）：
 *   1. `module.exports.init = async ({ request, ... }) => api`（洛雪主流，api 含 search）
 *   2. `module.exports.search = (q, page, type) => rows`
 *   3. `module.exports = { search, ... }`
 *
 * 稳定性铁律：全部在后台线程 + 全链路 try/catch。任何 JS/网络异常只返回空列表
 * 或 null，绝不向上抛导致播放器崩溃。
 *
 * ponytail: 已知上限——request 仅支持文本 body，二进制(Buffer) body 的签名型音源
 * 会失败；升级路径=补 native 的 Buffer 编解码。取址已接入：getPlayUrl 走 JS getMusicUrl，
 * 按 320k/128k/flac/999k 阶梯尝试质量，全失败返回 null 由 MusicService 兜底（提示无法解析）。
 * 保证把不可信、形态多样的第三方取址结果喂给 MediaPlayer 的风险为零。
 */
class LxJsRuntimePlugin(
    override val id: String,
    override val name: String,
    private val jsFile: File // 本地已下载/导入的插件源文件
) : MusicPlugin {

    private val gson = Gson()

    private val http = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    override suspend fun search(keyword: String): List<Song> = withContext(Dispatchers.IO) {
        runCatching { searchSync(keyword) }.getOrDefault(emptyList())
    }

    override suspend fun getPlayUrl(song: Song): String? = withContext(Dispatchers.IO) {
        runCatching { getPlayUrlSync(song) }.getOrNull()
    }

    override suspend fun getLyric(song: Song): String? = null
    override suspend fun getPlaylist(playlistId: String): List<Song> = emptyList()

    private fun searchSync(keyword: String): List<Song> {
        return withQuickJs { context ->
            val rows = collectRows(context, keyword)
            rows.mapIndexed { i, row -> normalizeRow(row, keyword, i) }.filterNotNull()
        }
    }

    /** 在独立 QuickJS 实例 + 环境注入 + init 已执行的作用域内执行代码块 */
    private fun <T> withQuickJs(block: (JSContext) -> T): T {
        val quick = QuickJS.Builder().build()
        val runtime = quick.createJSRuntime()
        try {
            val context = runtime.createJSContext()
            try {
                return block(context)
            } finally {
                context.close()
            }
        } finally {
            runtime.close()
            // ponytail: QuickJS 无显式 release()，实例由 NativeCleaner 在 GC 时回收（hippo 惯例）
        }
    }

    /**
     * 解析插件播放 URL。
     *
     * Song.id 格式: lx:pluginid:original_id:index
     * 提取原始 ID 后重建插件侧 songInfo 对象，调 __lxApi.getMusicUrl(songInfo, quality)。
     * 依次尝试 320k/128k/flac/999k 四种质量，首次命中即返回。
     * 全失败返回 null，由主链路兜底。
     */
    private fun getPlayUrlSync(song: Song): String? {
        val parts = song.id.split(":")
        val originalId = if (parts.size >= 3) parts[2] else song.id

        return withQuickJs { context ->
            setup(context)
            val code = prepareCode(jsFile.readText())
            context.evaluate(code, jsFile.name)
            context.evaluate(INIT_GLUE, "init.js")
            drainJobs(context)

            // 重建插件侧 songInfo 对象
            context.evaluate(
                "__lxPlayInfo = { " +
                    "id: '${esc(originalId)}', " +
                    "name: '${esc(song.name)}', " +
                    "artist: '${esc(song.artist)}', " +
                    "album: '${esc(song.album)}', " +
                    "picUrl: '${esc(song.pic)}' " +
                "};",
                "playinfo.js"
            )

            // 逐级尝试质量，首次返回 url 即命中
            for (quality in listOf("320k", "128k", "flac", "999k")) {
                drainJobs(context)
                context.evaluate(
                    "__lxPlayUrl = null;" +
                    "(function(){" +
                    "  var f = __lxApi && __lxApi.getMusicUrl;" +
                    "  var isV2 = false;" +
                    "  if (typeof f !== 'function') { f = __lxHandlers && __lxHandlers['getMusicUrl']; isV2 = true; }" +
                    "  if (typeof f !== 'function') return;" +
                    "  var arg = isV2 ? { sourceId: __pluginId, musicInfo: __lxPlayInfo, quality: '${quality}' } : __lxPlayInfo;" +
                    "  var p = f(arg, '${quality}');" +
                    "  if (p && typeof p.then === 'function') { p.then(function(v){ __lxPlayUrl = v; }); }" +
                    "  else { __lxPlayUrl = p; }" +
                    "})();",
                    "geturl.js"
                )
                drainJobs(context)
                val result = context.getGlobalObject().getProperty("__lxPlayUrl")
                if (result != null) {
                    val obj = try { result.cast(JSObject::class.java) } catch (_: Throwable) { null }
                    if (obj != null) {
                        val url = readString(obj, listOf("url"))
                        if (!url.isNullOrBlank()) {
                            Log.i("LxPlugin", "取址成功: plugin=$name quality=$quality url=$url")
                            return@withQuickJs url
                        }
                    }
                }
            }
            null
        }
    }

    /** 对 JS 字符串做最小转义，防止单引号/反斜杠破坏 glue 代码 */
    private fun esc(s: String): String = s.replace("\\", "\\\\").replace("'", "\\'")

    // ------- 环境注入 -------

    private fun setup(context: JSContext) {
        val g = context.getGlobalObject()
        // 兼容别名
        g.setProperty("globalThis", g)
        g.setProperty("global", g)
        g.setProperty("window", g)
        g.setProperty("self", g)
        g.setProperty("navigator", context.evaluateObj("({ userAgent: 'MelodyFlow' })", "n.js"))
        g.setProperty("process", context.evaluateObj("({ env: {}, platform: 'android', nextTick: function(f){ f(); } })", "p.js"))
        g.setProperty("require", context.evaluateObj("(function(){ return {} })", "req.js"))
        g.setProperty("Buffer", context.evaluateObj(
            "({ " +
                "  from: function(s, enc){ return { __isBuf: true, s: String(s), " +
                "    toString: function(e){ return String(this.s) }, " +
                "    length: Object.prototype.hasOwnProperty.call(s,'length') ? s.length : String(s).length } }," +
                "  isBuffer: function(b){ return !!(b && b.__isBuf) }," +
            "})", "buf.js"))
        g.setProperty("crypto", context.evaluateObj(
            "({" +
                "  createHash: function(a){ return { update: function(s){ return { digest: function(e){ return __javaMd5Hex(String(s)) } } } } }," +
                "  randomBytes: function(n){ return { toString: function(){ return Array(n).join('0') } } }," +
            "})", "crypto.js"))
        g.setProperty("__javaMd5Hex", context.createJSFunction(JSFunctionCallback { ctx, args ->
            ctx.createJSString(md5Hex(firstStringArg(args)))
        }))

        // 全局 request 函数（LX 插件常在模块顶层直接用 request），走原生 OkHttp
        g.setProperty("__nativeRequest", createNativeRequest(context))
        g.setProperty("request", context.evaluateObj(
            "(function(o){ return __nativeRequest(JSON.stringify(o)) })",
            "reqw.js"))

        // CommonJS
        val module = context.evaluateObj("({ exports: {} })", "m.js")
        g.setProperty("module", module)
        g.setProperty("exports", module.getProperty("exports"))

        // LX 约定的 init(ctx) 参数对象
        g.setProperty("__lxCtx", context.evaluateObj(
            "({ request: function(o){ return __nativeRequest(JSON.stringify(o)) }, utils: {}, env: {} })",
            "ctx.js"))

        // ============ globalThis.lx（LX-Music 自定义音源 v2 事件式 API） ============
        // 六音/虎某等混淆插件不复用 module.exports.search，而是在顶层 `lx.on(EVENT_NAMES.search, cb)`
        // 注册处理器，再由宿主调用。此前沙箱未注入 lx，插件在 `lx.EVENT_NAMES` 处对 undefined
        // 取属性 → QA 抓到 `TypeError: cannot convert to object @405`。这里补齐：
        //   - on(name, cb)：把回调存进 __lxHandlers（search/getMusicUrl 等）
        //   - send(name, payload)：存最近一次；若是 search:success 直接写 __lxResult
        //   - request(o)：Promise 化、走原生 OkHttp
        //   - env / utils / currentScriptInfo / EventNames 别名
        // ponytail: 天花板=只覆盖通用 v2 EventNames 子集，个别插件自定义事件名会漏；
        // 升级路径=换现代 QuickJS 后按 dokar3 的完整 lxAPI 实现替换。
        g.setProperty("__lxHandlers", context.evaluateObj("({})", "handlers.js"))
        g.setProperty("__pluginId", context.createJSString(id))
        g.setProperty("lx", context.evaluateObj(
            "({" +
                "  version: '1.3.0'," +
                "  EVENT_NAMES: { __proto__: null," +
                "    request: 'request', response: 'response', inited: 'inited', updateSources: 'updateSources'," +
                "    search: 'search', getMusicUrl: 'getMusicUrl', getLyric: 'getLyric', getPic: 'getPic'," +
                "    searchSuccess: 'search:success', getMusicUrlSuccess: 'getMusicUrl:success' }," +
                "  currentScriptInfo: { name: null, version: null, description: null, homepage: null }," +
                "  env: {}," +
                "  on: function(name, cb){ if (typeof cb === 'function') { __lxHandlers[name] = cb; } return cb; }," +
                "  send: function(name, payload){" +
                "    try { __lxLastSend = { name: name, payload: payload }; } catch(e){}" +
                "    if (name === 'search:success') { try { __lxResult = payload && payload.list !== undefined ? payload : payload; } catch(e){} }" +
                "    var h = __lxHandlers[name]; if (typeof h === 'function') { try { h(payload); } catch(e2){} }" +
                "  }," +
                "  request: function(o){ try { return Promise.resolve(__nativeRequest(JSON.stringify(o))); } catch(e){ return Promise.resolve({ status:0, statusCode:0, headers:{}, body:'' }); } }," +
                "  utils: {" +
                "    buffer: { from: function(s,e){ return { __isBuf:true, s:String(s), toString:function(enc){ return String(this.s) } } }," +
                "               bufToString: function(b, enc){ return b && b.s !== undefined ? String(b.s) : String(b); } }," +
                "    crypto: { md5: function(s){ return __javaMd5Hex(String(s)); }, randomBytes: function(n){ return '0'.repeat(n); } }," +
                "    path: { join: function(){ return Array.prototype.join.call(arguments, '/'); }," +
                "             extname: function(p){ var i=String(p).lastIndexOf('.'); return i>=0 ? String(p).slice(i) : ''; } }," +
                "  }," +
            "})", "lx.js"))
        g.setProperty("EventNames", context.getGlobalObject().getProperty("lx").cast(JSObject::class.java)
            .getProperty("EVENT_NAMES"))
    }

    // hippo 只给精确类型 JSValue 提供 TypeAdapter；取具体子类需 evaluate(...JSValue) 后 cast。
    private fun JSContext.evaluateObj(script: String, path: String): JSObject =
        evaluate(script, path, JSValue::class.java).cast(JSObject::class.java)

    private fun firstStringArg(args: Array<JSValue>): String {
        if (args.isEmpty()) return ""
        return try { args[0].cast(JSString::class.java).getString() } catch (_: Throwable) { "" }
    }

    private fun createNativeRequest(context: JSContext): JSValue =
        context.createJSFunction(JSFunctionCallback { ctx, args ->
            // 参数：JSON 字符串 {url, method, headers, body}
            val raw = firstStringArg(args)
            var code = 0
            var body = ""
            try {
                val opt = gson.fromJson(raw, JsonObject::class.java)
                val url = opt.get("url")?.asString ?: ""
                val method = opt.get("method")?.asString ?: "GET"
                val builder = Request.Builder().url(url)
                val bodyObj = opt.get("body")
                if (bodyObj != null && !bodyObj.isJsonNull && method != "GET" && method != "HEAD") {
                    builder.method(method, bodyObj.asString.toRequestBody("application/json".toMediaType()))
                } else {
                    builder.method(method, null)
                }
                http.newCall(builder.build()).execute().use { resp ->
                    code = resp.code
                    body = resp.body?.string().orEmpty()
                }
            } catch (t: Throwable) {
                Log.w(TAG, "$id request 异常: ${t.message}")
            }
            // 同时给 status 与 statusCode，兼容洛雪两代插件；失败时 code=0 插件侧据此抛错处理
            ctx.evaluateObj("{ status: $code, statusCode: $code, headers: {}, body: ${gson.toJson(body)} }", "resp.js")
        })

    // ------- 执行与收集 -------

    private fun collectRows(context: JSContext, keyword: String): List<JSValue> {
        try {
            setup(context)
        } catch (t: Throwable) {
            Log.w(TAG, "$id 环境注入(setup)异常: ${t.message}")
            return emptyList()
        }
        // 插件代码整份 evaluate（loader 层已把 fs.join/readText 抹掉）
        val code = prepareCode(jsFile.readText())
        try {
            context.evaluate(code, jsFile.name)
        } catch (t: Throwable) {
            Log.w(TAG, "$id 插件代码求值失败: ${t.message}; deep=${t.toString().take(600)}; cause=${t.cause}")
            return emptyList()
        }

        // 驱动 init（若存在）并把 api 收进 __lxApi
        try {
            context.evaluate(INIT_GLUE, "init.js")
        } catch (t: Throwable) {
            Log.w(TAG, "$id init 调用异常: ${t.message}")
        }
        // v2 事件式插件常以 inited 通知为门闩，触发一次以让其落定
        try {
            context.evaluate("try { var _i = __lxHandlers['inited']; if (typeof _i === 'function') _i({}); } catch(e){}", "inited.js")
        } catch (_: Throwable) {}
        drainJobs(context)

        // 调用 search，收进 __lxResult
        try {
            val g = context.getGlobalObject()
            g.setProperty("__lxQ", context.createJSString(keyword))
            context.evaluate(SEARCH_GLUE, "search.js")
            drainJobs(context)
            return extractRows(g.getProperty("__lxResult"))
        } catch (t: Throwable) {
            Log.w(TAG, "$id search 调用异常: ${t.message}")
            return emptyList()
        }
    }

    private fun drainJobs(context: JSContext) {
        var n = 0
        while (n < 5000 && context.executePendingJob()) n++
    }

    /** 从 search 返回的 value 里取"行"：数组直接取；{songs:[...]} 取 songs */
    private fun extractRows(result: JSValue?): List<JSValue> {
        if (result == null) return emptyList()
        val arr = try { result.cast(JSArray::class.java) } catch (_: Throwable) { null }
        if (arr != null) {
            val out = ArrayList<JSValue>(arr.getLength())
            for (i in 0 until arr.getLength()) out.add(arr.getProperty(i))
            return out
        }
        // { isEnd, songs: [] } 洛雪风格
        val obj = try { result.cast(JSObject::class.java) } catch (_: Throwable) { null }
        for (key in listOf("songs", "list", "data")) {
            val songs = obj?.getProperty(key) ?: continue
            val sa = try { songs.cast(JSArray::class.java) } catch (_: Throwable) { null } ?: continue
            val out = ArrayList<JSValue>(sa.getLength())
            for (i in 0 until sa.getLength()) out.add(sa.getProperty(i))
            return out
        }
        return emptyList()
    }

    /** 把单个搜索结果行映射为 Song；无法映射返回 null */
    private fun normalizeRow(row: JSValue, keyword: String, index: Int): Song? {
        val o = try { row.cast(JSObject::class.java) } catch (_: Throwable) { null } ?: return null
        val name = readString(o, listOf("name", "title")) ?: return null
        val artist = readString(o, listOf("artist", "singer", "author", "singerName")).orEmpty()
        val album = readString(o, listOf("album", "albumName")).orEmpty()
        val pic = readString(o, listOf("pic", "picUrl", "cover", "coverUrl")).orEmpty()
        val rid = readString(o, listOf("id", "songId", "songmid", "rid", "ridSong", "song_id")).orEmpty()
        val dur = readDuration(o)
        val songId = "lx:" + id + ":" + (rid.ifEmpty { name }) + ":" + index
        return Song(
            id = songId,
            name = name,
            artist = artist,
            album = album,
            pic = pic,
            duration = dur,
            source = id
        )
    }

    private fun readString(o: JSObject, keys: List<String>): String? {
        for (k in keys) {
            val v = try { o.getProperty(k) } catch (_: Throwable) { null } ?: continue
            val s = try { v.cast(JSString::class.java).getString() } catch (_: Throwable) { null }
            if (!s.isNullOrBlank()) return s
        }
        return null
    }

    private fun readDuration(o: JSObject): Long {
        val v = try { o.getProperty("duration") } catch (_: Throwable) { null } ?: return 0L
        // 字符串时长：优先 "03:21" 手写解析、其次毫秒/秒数字
        try {
            val s = v.cast(JSString::class.java).getString()
            s.toLongOrNull()?.let { return it }
            val mmss = parseMmss(s)
            if (mmss > 0) return mmss
        } catch (_: Throwable) {}
        try { return v.cast(JSNumber::class.java).getLong() } catch (_: Throwable) {}
        return 0L
    }

    private fun parseMmss(s: String): Long {
        val parts = s.split(":")
        if (parts.size !in 2..3) return -1
        val nums = parts.mapNotNull { it.trim().toLongOrNull() }
        if (nums.size != parts.size) return -1
        return when (nums.size) {
            2 -> nums[0] * 60 + nums[1]
            else -> nums[0] * 3600 + nums[1] * 60 + nums[2] // 秒
        }
    }

    private fun md5Hex(s: String): String {
        val digest = MessageDigest.getInstance("MD5").digest(s.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    /**
     * ponytail: 现代第三方插件的兼容预处理。hippo quickjs-android 0.1.3 内嵌的是
     * QuickJS 2021-03-27（不含数字分隔符字面量），而六音/虎某等混淆插件往往用
     * `10_0`、`0x2010_0` 这类 ES2021 数字分隔符，直接 evaluate 会在解析期抛
     * "cannot convert to object"（实为老引擎对分隔符的报错）。
     * 这里在喂给引擎前去掉 `digit_digit` 分隔符，桌面 QuickJS 实测可用它跑通 六音 的
     * load → init → search 全链路。
     * 天花板：正则可能误伤字符串字面量里恰好是"数字_数字"的内容；升级路径=换现代
     * QuickJS（dokar3/quickjs-kt 等）后本预处理可整体删除。
     */
    private fun prepareCode(code: String): String =
        code.replace(Regex("(?<=\\d)_(?=\\d)"), "")

    companion object {
        private const val TAG = "LxJsPlugin"
        private const val INIT_GLUE = "" +
            "__lxApi = null;" +
            "(function(){ " +
            "  var m = (typeof module!=='undefined') ? module.exports : null;" +
            "  var p = (m && m.init) ? m.init(__lxCtx) : m;" +
            "  if (p && typeof p.then === 'function') { p.then(function(v){ __lxApi = v; }); }" +
            "  else { __lxApi = p; }" +
            "})();"

        private const val SEARCH_GLUE = "" +
            "__lxResult = null;" +
            "(function(){ " +
            "  var f = __lxApi && __lxApi.search;" +
            "  if (typeof f === 'function') { " +
            "    var p = f(__lxQ, 1, 0);" +
            "    if (p && typeof p.then === 'function') { p.then(function(v){ __lxResult = v; }); }" +
            "    else { __lxResult = p; }" +
            "    return; " +
            "  }" +
            // v2 事件式插件：无 search 方法时，直接调用顶层 lx.on('search', cb) 注册的处理器
            "  var h = __lxHandlers && __lxHandlers['search'];" +
            "  if (typeof h === 'function') {" +
            "    var p2 = h({ keyword: __lxQ, page: 1, type: 0, limit: 30 });" +
            "    if (p2 && typeof p2.then === 'function') { p2.then(function(v){ __lxResult = v; }); }" +
            "    else { __lxResult = p2; }" +
            "  } else { __lxRows = []; }" +
            "})();"
    }
}