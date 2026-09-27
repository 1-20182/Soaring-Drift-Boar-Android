package com.melodyflow.app.data

import android.util.Base64
import android.util.Log
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.nio.charset.StandardCharsets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 网盘（WebDAV）客户端 —— 计划③「从网盘获取音乐并在线播放」的最小可用实现。
 *
 * 设计：完全隔离，不触碰既有 Meting/插件解析链路。仅提供 PROPFIND 目录列举 + Basic 鉴权，
 * 返回的文件直链交由 [MusicService] 的 webdav 分支在线播放（带 Authorization 头）。
 * 支持无鉴权公开 WebDAV（便于自测）与账号密码两种模式。
 */
object WebDavClient {

    private const val TAG = "WebDavClient"

    /** 视为音频文件的扩展名（用于浏览时过滤）。 */
    private val AUDIO_EXT = setOf(
        "mp3", "flac", "wav", "m4a", "aac", "ogg", "opus", "ape", "wma", "mp4", "mka", "tta", "wv", "wavpack"
    )

    private val client = OkHttpClient.Builder()
        .followRedirects(true)
        .build()

    /** 生成 Basic 鉴权头（兼容低版本 Base64）。 */
    fun basicAuth(user: String, pass: String): String {
        val cred = "$user:$pass".toByteArray(StandardCharsets.UTF_8)
        val enc = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            Base64.encodeToString(cred, Base64.NO_WRAP)
        } else {
            android.util.Base64.encodeToString(cred, android.util.Base64.NO_WRAP)
        }
        return "Basic $enc"
    }

    /** 判断文件名是否为音频。 */
    fun isAudio(name: String): Boolean {
        val ext = name.substringAfterLast('.', "").lowercase()
        return ext in AUDIO_EXT
    }

    /**
     * 连接测试：PROPFIND Depth=0 只验可达性与鉴权，不解析响应体。
     * @return Pair(成功?, 错误消息 or null)
     */
    suspend fun test(url: String, auth: String?): Pair<Boolean, String?> = withContext(Dispatchers.IO) {
        val body = """<?xml version="1.0" encoding="utf-8"?>
<d:propfind xmlns:d="DAV:"><d:prop><d:resourcetype/></d:prop></d:propfind>"""
        val req = Request.Builder().url(url)
            .method("PROPFIND", body.toRequestBody("application/xml; charset=utf-8".toMediaType()))
            .header("Depth", "0")
            .apply { if (!auth.isNullOrBlank()) header("Authorization", auth) }
            .build()
        try {
            val resp = client.newCall(req).execute()
            resp.body?.close()
            // 207 Multi-Status 为成功；401/403 鉴权失败；404 地址不存在；405 非 WebDAV 服务
            if (resp.code in 200..299 || resp.code == 207) Pair(true, null)
            else Pair(false, "HTTP ${resp.code}")
        } catch (e: Exception) {
            Pair(false, e.message ?: "网络错误")
        }
    }

    /**
     * 列举目录 [dirHref] 下的子项（Depth=1，不含自身）。
     * @param auth 形如 "Basic xxx" 的鉴权头；公开网盘传 null。
     * @return 子项列表（文件夹在前、文件在后，各自按名称排序）。
     */
    suspend fun listDir(dirHref: String, auth: String?): List<CloudFile> = withContext(Dispatchers.IO) {
        val body = """<?xml version="1.0" encoding="utf-8"?>
<d:propfind xmlns:d="DAV:">
  <d:prop>
    <d:resourcetype/>
    <d:getcontentlength/>
    <d:getcontenttype/>
    <d:displayname/>
  </d:prop>
</d:propfind>""".trimIndent()

        val req = Request.Builder().url(dirHref)
            .method("PROPFIND", body.toRequestBody("application/xml; charset=utf-8".toMediaType()))
            .header("Depth", "1")
            .header("Content-Type", "application/xml; charset=utf-8")
            .header("Accept", "application/xml, text/xml, */*")
            .apply { if (!auth.isNullOrBlank()) header("Authorization", auth) }
            .build()

        val resp = client.newCall(req).execute()
        if (!resp.isSuccessful) {
            resp.body?.close()
            throw WebDavException("PROPFIND 失败 HTTP ${resp.code} @ $dirHref")
        }
        val xml = resp.body?.string().orEmpty()
        parseMultistatus(xml, dirHref)
    }

    /** 把相对/绝对 href 解析为可用于播放/继续列举的绝对 URL。 */
    fun resolveHref(baseDir: String, href: String): String {
        val h = href.trim()
        if (h.startsWith("http://", ignoreCase = true) || h.startsWith("https://", ignoreCase = true)) return h
        // scheme://host（不含末尾路径）——此前用 substringBefore("/") 会把 "https:" 当 host，
        // 服务器返回绝对路径 href（/dav/sub/）时丢掉域名导致 404（单测抓出）
        val idx = baseDir.indexOf("://")
        val schemeHost = if (idx > 0) {
            val pathStart = baseDir.indexOf('/', idx + 3)
            if (pathStart > 0) baseDir.substring(0, pathStart) else baseDir
        } else {
            baseDir.substringBefore("/")
        }
        val path = if (h.startsWith("/")) h else "/" + h
        return schemeHost + path
    }

    /** 单测入口（parseMultistatus 为纯解析函数，惯例走 JVM 单测覆盖） */
    fun parseForTest(xml: String, baseHref: String): List<CloudFile> = parseMultistatus(xml, baseHref)

    private fun parseMultistatus(xml: String, baseHref: String): List<CloudFile> {        val factory = XmlPullParserFactory.newInstance()
        factory.isNamespaceAware = true
        val parser = factory.newPullParser()
        parser.setInput(xml.reader())

        val files = mutableListOf<CloudFile>()
        var curHref: String? = null
        var isDir = false
        var size = 0L
        var contentType = ""
        var displayName = ""

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    when (parser.name) {
                        "response" -> {
                            curHref = null; isDir = false; size = 0L; contentType = ""; displayName = ""
                        }
                        "href" -> curHref = parser.nextText().trim()
                        "collection" -> isDir = true
                        "getcontentlength" -> size = parser.nextText().trim().toLongOrNull() ?: 0L
                        "getcontenttype" -> contentType = parser.nextText().trim()
                        "displayname" -> displayName = parser.nextText().trim()
                    }
                }
                XmlPullParser.END_TAG -> {
                    if (parser.name == "response" && curHref != null) {
                        val href = curHref!!
                        // 跳过目录自身（href 与请求目录相同）
                        val self = href.trimEnd('/') == baseHref.trimEnd('/')
                        if (!self) {
                            val resolved = resolveHref(baseHref, href)
                            val name = displayName.ifBlank {
                                resolved.substringAfterLast('/').trimEnd('/').ifBlank { resolved }
                            }
                            files.add(CloudFile(name = name, href = resolved, isDir = isDir, size = size, contentType = contentType))
                        }
                        curHref = null
                    }
                }
            }
            event = parser.next()
        }
        // 文件夹优先，按名称排序
        return files.sortedWith(compareBy({ !it.isDir }, { it.name.lowercase() }))
    }
}

class WebDavException(message: String) : Exception(message)

data class CloudFile(
    val name: String,
    val href: String,
    val isDir: Boolean,
    val size: Long,
    val contentType: String
) {
    val isAudio: Boolean get() = !isDir && WebDavClient.isAudio(name)
}
