package com.melodyflow.app.util

import android.content.Context
import android.util.Base64
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * V27-2 WebDAV 网盘备份接入（真实实现，无第三方库）。
 *
 * 适用坚果云（免费 WebDAV）、Nextcloud / ownCloud / Alist 等任意标准 WebDAV 服务。
 * 仅实现备份所需的最小方法集：PROPFIND / MKCOL / PUT / GET / DELETE。
 * 技术栈红线：只用 HttpURLConnection + 正则解析（不引入任何第三方依赖）。
 *
 * 百度网盘 / 阿里云盘 / 夸克等专有 OAuth 接入需各自开放平台注册 client_id，
 * 暂不支持，UI 保持诚实降级文案。
 */
object WebDavClient {

    // ---------- 账号配置（prefs 持久化） ----------

    private const val PREFS = "melodyflow_settings"
    const val KEY_URL = "webdav_url"
    const val KEY_USER = "webdav_user"
    const val KEY_PASS = "webdav_pass"
    const val KEY_DIR = "webdav_dir"
    private const val DEFAULT_DIR = "悠音流备份"

    data class Config(val url: String, val user: String, val pass: String, val dir: String) {
        val configured: Boolean get() = url.startsWith("http")
    }

    fun load(ctx: Context): Config {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return Config(
            url = p.getString(KEY_URL, "")?.trim() ?: "",
            user = p.getString(KEY_USER, "") ?: "",
            pass = p.getString(KEY_PASS, "") ?: "",
            dir = p.getString(KEY_DIR, null)?.takeIf { it.isNotBlank() } ?: DEFAULT_DIR
        )
    }

    fun save(ctx: Context, c: Config) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_URL, c.url.trim())
            .putString(KEY_USER, c.user.trim())
            .putString(KEY_PASS, c.pass)
            .putString(KEY_DIR, c.dir.trim().ifBlank { DEFAULT_DIR })
            .apply()
    }

    fun clear(ctx: Context) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove(KEY_URL).remove(KEY_USER).remove(KEY_PASS).remove(KEY_DIR).apply()
    }

    /** 规范化：url 去尾部斜杠；dir 去首尾斜杠并逐段 URL 编码（支持中文目录） */
    private fun base(cfg: Config) = cfg.url.trim().trimEnd('/')

    private fun dirPath(cfg: Config): String =
        cfg.dir.split('/').filter { it.isNotBlank() }.joinToString("/") { segment -> encodePath(segment) }

    private fun encodePath(seg: String): String =
        java.net.URLEncoder.encode(seg, "UTF-8").replace("+", "%20")

    private fun dirUrl(cfg: Config) = "${base(cfg)}/${dirPath(cfg)}"

    // ---------- 底层 HTTP ----------

    private class DavResult(val code: Int, val body: String?) {
        val ok: Boolean get() = code in 200..299 || code == 207
    }

    private val STANDARD_METHODS = setOf("GET", "POST", "HEAD", "OPTIONS", "PUT", "DELETE", "TRACE", "PATCH")

    /** 反射强制设置非标准 HTTP method（PROPFIND/MKCOL 等）。沿继承链找 "method" 字段；失败则静默退回 GET 语义 */
    private fun forceMethod(conn: HttpURLConnection, method: String) {
        runCatching {
            var c: Class<*> = conn.javaClass
            while (c != Any::class.java) {
                try {
                    val f = c.getDeclaredField("method")
                    f.isAccessible = true
                    f.set(conn, method)
                    return
                } catch (e: NoSuchFieldException) {
                    c = c.superclass ?: return
                }
            }
        }
    }

    private fun request(cfg: Config, method: String, url: String, body: ByteArray? = null, contentType: String? = null): DavResult {
        var conn: HttpURLConnection? = null
        return try {
            val c = (URL(url).openConnection() as HttpURLConnection).apply {
                // HttpURLConnection 白名单校验 method（PROPFIND/MKCOL 抛 ProtocolException：
                // "Expected one of [OPTIONS, GET, ...]"）。先设合法值，再反射强制改 method。
                if (method !in STANDARD_METHODS) {
                    requestMethod = "GET"
                    forceMethod(this, method)
                } else {
                    requestMethod = method
                }
                connectTimeout = 12000
                readTimeout = 20000
                if (cfg.user.isNotEmpty()) {
                    val auth = Base64.encodeToString("${cfg.user}:${cfg.pass}".toByteArray(), Base64.NO_WRAP)
                    setRequestProperty("Authorization", "Basic $auth")
                }
                setRequestProperty("User-Agent", "MelodyFlow/1.9")
                if (method == "PROPFIND") setRequestProperty("Depth", "1")
                if (body != null) {
                    doOutput = true
                    if (contentType != null) setRequestProperty("Content-Type", contentType)
                    setFixedLengthStreamingMode(body.size)
                }
            }
            if (body != null) c.outputStream.use { it.write(body) }
            val code = c.responseCode
            val stream = if (code in 200..299 || code == 207) c.inputStream else c.errorStream
            val text = stream?.use { it.readBytes().toString(Charsets.UTF_8) }
            DavResult(code, text)
        } catch (e: Exception) {
            DavResult(-1, e.message ?: e.javaClass.simpleName)
        } finally {
            conn?.disconnect()
        }
    }

    // ---------- 高层操作（全部 IO 线程） ----------

    /** 测试连接：PROPFIND 根目录，失败时把常见错误翻译成人话 */
    suspend fun testConnection(cfg: Config): Result<Unit> = withContext(Dispatchers.IO) {
        val r = request(cfg, "PROPFIND", dirUrl(cfg), "<?xml version=\"1.0\"?><D:propfind xmlns:D=\"DAV:\"><D:prop><D:resourcetype/></D:prop></D:propfind>".toByteArray(), "application/xml")
        when {
            r.ok -> Result.success(Unit)
            r.code == -1 -> Result.failure(Exception("无法连接服务器：${r.body}"))
            r.code == 401 -> Result.failure(Exception("账号或密码（应用密码）不正确"))
            r.code == 404 -> {
                // 目录不存在 → 尝试逐级创建（坚果云等支持 MKCOL）
                var cur = base(cfg)
                for (seg in dirPath(cfg).split('/').filter { it.isNotBlank() }) {
                    cur = "$cur/$seg"
                    request(cfg, "MKCOL", cur)
                }
                val re = request(cfg, "PROPFIND", dirUrl(cfg))
                if (re.ok) Result.success(Unit) else Result.failure(Exception("目录不存在且自动创建失败（HTTP ${re.code}）"))
            }
            else -> Result.failure(Exception("服务器返回 HTTP ${r.code}"))
        }
    }

    data class RemoteFile(val name: String, val size: Long, val date: String)

    /** 列远端备份目录（PROPFIND Depth=1，解析 href/length/lastmodified） */
    suspend fun listFiles(cfg: Config): Result<List<RemoteFile>> = withContext(Dispatchers.IO) {
        val r = request(cfg, "PROPFIND", dirUrl(cfg), "<?xml version=\"1.0\"?><D:propfind xmlns:D=\"DAV:\"><D:prop><D:resourcetype/><D:getcontentlength/><D:getlastmodified/></D:prop></D:propfind>".toByteArray(), "application/xml")
        if (!r.ok) return@withContext Result.failure(Exception("列目录失败（HTTP ${r.code}）${r.body?.take(80) ?: ""}"))
        val xml = r.body ?: ""
        val out = mutableListOf<RemoteFile>()
        // 命名空间前缀各家不一（D:/d:/无前缀），用 (?i) + 通配标签抓取
        val responses = Regex("(?is)<[^>]*:response>.*?</[^>]*:response>|(?is)<response>.*?</response>").findAll(xml)
        val dirName = dirPath(cfg).substringAfterLast('/')
        val df = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
        for (m in responses) {
            val block = m.value
            val href = Regex("(?i)<[^>]*:href>(.*?)</[^>]*:href>|(?i)<href>(.*?)</href>").find(block)
                ?.groupValues?.let { g -> g[1].ifBlank { g[2] } } ?: continue
            // 只取目录直接子项；目录本身（resourcetype 含 collection）跳过
            if (Regex("(?i)<[^>]*:collection\\s*/?>").containsMatchIn(block)) continue
            val decoded = try { java.net.URLDecoder.decode(href.substringAfterLast('/'), "UTF-8") } catch (e: Exception) { href.substringAfterLast('/') }
            if (decoded.isBlank() || decoded == dirName) continue
            if (!decoded.endsWith(".json")) continue
            val size = Regex("(?i)<[^>]*:getcontentlength>(\\d+)</").find(block)?.groupValues?.get(1)?.toLong() ?: 0L
            val lm = Regex("(?i)<[^>]*:getlastmodified>(.*?)</").find(block)?.groupValues?.get(1)?.trim()
            val date: String = try {
                lm?.let { SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US).parse(it) }?.let { df.format(it) }
            } catch (e: Exception) {
                null
            } ?: ""
            out.add(RemoteFile(decoded, size, date))
        }
        Result.success(out.sortedByDescending { it.date })
    }

    /** 上传一份备份 JSON 文本（文件名自带时间戳） */
    suspend fun uploadBackup(cfg: Config, json: String): Result<String> = withContext(Dispatchers.IO) {
        val stamp = SimpleDateFormat("yyyy-MM-dd_HHmmss", Locale.getDefault()).format(Date())
        val name = "melodyflow_backup_$stamp.json"
        val url = "${dirUrl(cfg)}/${encodePath(name)}"
        val r = request(cfg, "PUT", url, json.toByteArray(Charsets.UTF_8), "application/json; charset=utf-8")
        if (r.ok) Result.success(name) else Result.failure(Exception("上传失败（HTTP ${r.code}）${r.body?.take(80) ?: ""}"))
    }

    /** 下载远端备份 → 写入本地备份目录，返回本地文件 */
    suspend fun downloadBackup(ctx: Context, cfg: Config, remoteName: String): Result<File> = withContext(Dispatchers.IO) {
        val url = "${dirUrl(cfg)}/${encodePath(remoteName)}"
        val r = request(cfg, "GET", url)
        if (!r.ok || r.body == null) return@withContext Result.failure(Exception("下载失败（HTTP ${r.code}）"))
        val dir = File(android.os.Environment.getExternalStorageDirectory(), "悠音流/悠音流备份").apply { mkdirs() }
        val f = File(dir, remoteName)
        f.writeText(r.body, Charsets.UTF_8)
        Result.success(f)
    }

    /** 删除远端备份 */
    suspend fun deleteBackup(cfg: Config, remoteName: String): Result<Unit> = withContext(Dispatchers.IO) {
        val r = request(cfg, "DELETE", "${dirUrl(cfg)}/${encodePath(remoteName)}")
        if (r.ok) Result.success(Unit) else Result.failure(Exception("删除失败（HTTP ${r.code}）"))
    }

    /** 取本地最新备份 JSON 文本（供上传）；无备份时返回失败 */
    fun latestLocalBackup(): Result<Pair<File, String>> {
        val dir = File(android.os.Environment.getExternalStorageDirectory(), "悠音流/悠音流备份")
        val f = dir.listFiles()?.filter { it.isFile && it.name.endsWith(".json") }?.maxByOrNull { it.lastModified() }
            ?: return Result.failure(Exception("本地还没有备份，请先在设置中生成一次备份"))
        return Result.success(f to f.readText(Charsets.UTF_8))
    }
}
