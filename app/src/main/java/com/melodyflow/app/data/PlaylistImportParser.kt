package com.melodyflow.app.data

import com.google.gson.JsonElement
import com.google.gson.JsonParser
import com.melodyflow.app.model.MusicSource

/**
 * 歌单导入 · 纯解析层（2026-11-17，v2.5.6）。
 *
 * 职责：把「用户粘贴的链接 / 上传的歌单文件文本」解析成结构化曲目清单。
 * **不碰网络、不碰 Android API**——全部是纯 JVM 逻辑，`PlaylistImportParserTest` 直接单测钉死。
 *
 * 支持矩阵（只声明做过的，不发明协议）：
 * - 平台链接：网易云（music.163.com/playlist?id= / #/playlist?id=）、QQ 音乐（3 种分享格式）、
 *   酷狗（2 种分享格式）；网易云短链 163cn.tv 标记为 [LinkParseResult.ShortLink]，
 *   由 `MusicRepository.resolvePlaylistLink` 运行时跟随 302 后重解析。
 *   酷我 / 咪咕 / B站 / Spotify / Apple Music 等识别为「不支持」并明确提示——不假装支持。
 * - 文件格式：M3U / M3U8（#EXTM3U / #PLAYLIST / #EXTINF + 资源行）、
 *   JSON（字符串数组 / {name,artist,album} 对象数组 / 网易云官方导出形态 playlist.tracks、
 *   result.tracks、songs）、TXT（每行「歌手 - 歌名」或纯歌名）。
 * - 去重：同批次内按「歌名+歌手」（直链按 URL）保留首条、保序，重复计数返回。
 * - 降级：空内容 / 网页 HTML / 畸形 JSON / 全是链接行 / 超上限，都返回明确错误码与中文提示。
 */
object PlaylistImportParser {

    /** 单次导入的曲目上限：防一次粘贴把数据库写爆，超出部分计入 skippedLines 并提示。 */
    const val MAX_TRACKS = 2000

    /** 文件导入文本大小上限（字符）。JS 侧同步卡 2MB 文件，这里按字符兜底。 */
    const val MAX_TEXT_CHARS = 4_000_000

    // ============================================================
    // 数据模型
    // ============================================================

    /** 一条待导入曲目。[url] 仅 M3U 的资源行非空（http 直链或本地路径）。 */
    data class ParsedTrack(
        val name: String,
        val artist: String = "",
        val album: String = "",
        val url: String = ""
    ) {
        val isDirectUrl: Boolean get() = url.isNotBlank()
    }

    /** 文件 / 文本解析结果。 */
    sealed class TextResult {
        data class Ok(
            val format: String,             // "m3u" | "json" | "text"
            val playlistTitle: String,      // #PLAYLIST / JSON 里的歌单名；取不到为空
            val tracks: List<ParsedTrack>,  // 已去重、保序
            val duplicatesRemoved: Int,
            val skippedLines: Int           // 空行 / 无法识别行 / 超上限被丢弃的行
        ) : TextResult()

        data class Fail(val code: String, val message: String) : TextResult()
    }

    /** 链接解析结果。 */
    sealed class LinkParseResult {
        /** 识别出平台 + 歌单 id。 */
        data class Platform(val source: MusicSource, val id: String) : LinkParseResult()

        /** 网易云短链（163cn.tv）：需运行时跟随 302 后重解析。 */
        data class ShortLink(val url: String) : LinkParseResult()

        /** 任意 ?id=数字 的兜底（与旧 parsePlaylistUrl 行为一致）：按当前音源处理。 */
        data class FallbackId(val id: String) : LinkParseResult()

        /** 是链接，但平台/类型不支持。 */
        object UnsupportedPlatform : LinkParseResult()

        /** 输入里没有可识别的 URL。 */
        object NotALink : LinkParseResult()
    }

    // ============================================================
    // 链接解析
    // ============================================================

    private val URL_IN_TEXT = Regex("""https?://[^\s，。、；"'<>【】]+""")

    fun parseLink(input: String): LinkParseResult {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return LinkParseResult.NotALink
        val url = URL_IN_TEXT.find(trimmed)?.value ?: return LinkParseResult.NotALink

        // 网易云短链（分享卡片给的就是这种）：标记后由运行时跟随 302 再解析
        if (Regex("""^https?://(www\.)?(163cn\.tv|t\.163cn\.tv)/""").containsMatchIn(url)) {
            return LinkParseResult.ShortLink(url)
        }

        // QQ 音乐：i.y.qq.com 分享卡 / ryqq 路径型 / m 站 detail（沿用 MusicRepository 旧正则）
        Regex("""i\.y\.qq\.com/n2/m/share/details/taoge\.html[^\s]*[?&]id=(\d+)""").find(url)
            ?.let { return LinkParseResult.Platform(MusicSource.QQ, it.groupValues[1]) }
        Regex("""y\.qq\.com/n/ryqq/playlist/(\d+)""").find(url)
            ?.let { return LinkParseResult.Platform(MusicSource.QQ, it.groupValues[1]) }
        Regex("""y\.qq\.com/n/m/detail/taoge/index\.html[^\s]*[?&]id=(\d+)""").find(url)
            ?.let { return LinkParseResult.Platform(MusicSource.QQ, it.groupValues[1]) }

        // 网易云：music.163.com/playlist?id= 或 #/playlist?id=
        Regex("""music\.163\.com/(?:#/)?playlist[^\s]*[?&]id=(\d+)""").find(url)
            ?.let { return LinkParseResult.Platform(MusicSource.NETEASE, it.groupValues[1]) }

        // 酷狗：yy/special/single/{id}.html 或 m.kugou.com/plist/list/{id}
        Regex("""kugou\.com/yy/special/single/(\d+)\.html""").find(url)
            ?.let { return LinkParseResult.Platform(MusicSource.KUGOU, it.groupValues[1]) }
        Regex("""m\.kugou\.com/plist/list/(\d+)""").find(url)
            ?.let { return LinkParseResult.Platform(MusicSource.KUGOU, it.groupValues[1]) }

        // 已知但不支持歌单直连导入的平台 / 类型 → 明确提示，不假装支持
        val host = runCatching { java.net.URI(url).host?.lowercase() ?: "" }.getOrDefault("")
        if (host.isNotEmpty()) {
            val knownHosts = listOf(
                "kuwo.cn", "migu.cn", "bilibili.com", "b23.tv",
                "music.apple.com", "open.spotify.com", "tidal.com", "deezer.com",
                "y.qq.com", "music.163.com", "kugou.com"
            )
            if (knownHosts.any { host == it || host.endsWith(".$it") }) {
                return LinkParseResult.UnsupportedPlatform
            }
        }

        // 兜底：任意 ?id=数字 的链接（与旧 parsePlaylistUrl 一致），按当前音源处理
        Regex("""[?&]id=(\d+)""").find(url)?.let {
            return LinkParseResult.FallbackId(it.groupValues[1])
        }
        return LinkParseResult.UnsupportedPlatform
    }

    // ============================================================
    // 文件 / 文本解析
    // ============================================================

    fun parseText(text: String): TextResult {
        val t = text.trim()
        if (t.isEmpty()) return TextResult.Fail("empty", "内容是空的，先粘贴或选择一个歌单文件")
        if (t.length > MAX_TEXT_CHARS) {
            return TextResult.Fail("too_large", "文件太大（超过 400 万字符），请拆分后再导入")
        }
        val head = t.substring(0, minOf(4000, t.length)).lowercase()
        return when {
            head.startsWith("[") || head.startsWith("{") -> parseJsonText(t)
            head.contains("<!doctype html") || head.startsWith("<html") ->
                TextResult.Fail("unsupported", "这是一个网页，不是歌单文件；请粘贴歌单分享链接或另存为 M3U / TXT")
            head.contains("#extm3u") || head.contains("#extinf") || head.contains("#playlist:") ||
                t.lineSequence().firstOrNull()?.startsWith("#") == true -> parseM3u(t)
            else -> parseTxt(t)
        }
    }

    /**
     * M3U / M3U8：
     *   #EXTM3U
     *   #PLAYLIST:歌单名
     *   #EXTINF:221,歌手 - 歌名
     *   资源行（http 直链 / 本地路径）
     * 无 EXTINF 的资源行也收（名字从 URL 文件名推导），保证「本地文件歌单」不丢行。
     */
    fun parseM3u(text: String): TextResult {
        var title = ""
        var pendingName: String? = null
        var pendingArtist = ""
        val raw = ArrayList<ParsedTrack>()
        var skipped = 0

        for (rawLine in text.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            if (line.startsWith("#")) {
                val lower = line.lowercase()
                when {
                    lower.startsWith("#playlisting:") || lower.startsWith("#playlist:") -> {
                        title = line.substringAfter(':').trim()
                        pendingName = null
                    }
                    lower.startsWith("#extinf:") -> {
                        val meta = line.substringAfter(':').substringAfter(',').trim()
                        if (meta.isEmpty()) {
                            pendingName = null
                            pendingArtist = ""
                        } else {
                            val (artist, name) = splitArtistTitle(meta)
                            pendingName = name
                            pendingArtist = artist
                        }
                    }
                    else -> { /* #EXTM3U 与其他扩展标记：忽略 */ }
                }
                continue
            }
            // 资源行
            if (line.startsWith("<")) { skipped++; continue }   // 混进来的 HTML
            val name = pendingName ?: deriveNameFromUrl(line)
            raw.add(ParsedTrack(name = name, artist = pendingArtist, url = line))
            pendingName = null
            pendingArtist = ""
            if (raw.size > MAX_TRACKS) break
        }
        if (raw.isEmpty()) {
            return TextResult.Fail("empty", "M3U 里没有可导入的曲目行")
        }
        return finish("m3u", title, raw, skipped)
    }

    /**
     * JSON：兼容三类已验证的形态（其余不发明）——
     * ① 字符串数组：["晴天 - 周杰伦", "七里香"]
     * ② 对象数组：[{name/title/song, artist/singer(s)/artists, album/albumName}, ...]
     * ③ 网易云官方导出形态：{playlist:{name, tracks:[{name, ar:[{name}], al:{name}}]}}、
     *    {result:{tracks:[{name, artists:[{name}], album:{name}}]}}、{songs:[...同 ar/al 形态]}、
     *    以及顶层直接带 tracks/songs/list/items 数组的一般形态。
     */
    fun parseJsonText(text: String): TextResult {
        val element: JsonElement = try {
            JsonParser.parseString(text)
        } catch (e: Exception) {
            return TextResult.Fail("bad_json", "JSON 解析失败：${e.message?.take(120) ?: "格式不合法"}")
        }
        var title = ""
        val raw = ArrayList<ParsedTrack>()
        var skipped = 0

        fun collect(arr: JsonElement?): Boolean {
            if (arr == null || !arr.isJsonArray) return false
            for (item in arr.asJsonArray) {
                if (raw.size >= MAX_TRACKS) { skipped++; continue }
                when {
                    item.isJsonPrimitive && item.asJsonPrimitive.isString -> {
                        val (artist, name) = splitArtistTitle(item.asString.trim())
                        if (name.isEmpty()) skipped++ else raw.add(ParsedTrack(name, artist))
                    }
                    item.isJsonObject -> {
                        val o = item.asJsonObject
                        val name = firstString(o, "name", "title", "song", "songName")
                        if (name.isNullOrBlank()) { skipped++; continue }
                        val artist = firstString(o, "artist", "singer", "artistName")
                            ?: joinStrings(o, "ar", "artists", "singers", "singer")
                            ?: ""
                        val album = firstString(o, "album", "albumName")
                            ?: nestedString(o, "al", "album", "name")
                            ?: ""
                        raw.add(ParsedTrack(name.trim(), artist.trim(), album.trim()))
                    }
                    else -> skipped++
                }
            }
            return raw.isNotEmpty()
        }

        if (element.isJsonArray) {
            collect(element)
        } else if (element.isJsonObject) {
            val root = element.asJsonObject
            title = firstString(root, "name", "title") ?: ""
            val candidates = listOf("playlist", "result", "data", "tracks", "songs", "list", "items")
            for (key in candidates) {
                val v = root.get(key) ?: continue
                if (v.isJsonArray) { if (collect(v)) break } 
                else if (v.isJsonObject) {
                    val o = v.asJsonObject
                    if (title.isEmpty()) title = firstString(o, "name", "title") ?: ""
                    if (title.isNullOrBlank()) title = firstString(o, "name", "title") ?: ""
                    val inner = listOf("tracks", "songs", "list", "items").firstNotNullOfOrNull { o.get(it) }
                    if (inner != null && collect(inner)) break
                }
            }
        }
        if (raw.isEmpty()) {
            return TextResult.Fail(
                "bad_json",
                "JSON 里没有认出曲目清单（需要数组，或带 tracks / songs / playlist.tracks 的对象）"
            )
        }
        return finish("json", title, raw, skipped)
    }

    /**
     * 纯文本：每行一首，「歌手 - 歌名」或纯歌名。行首的「1.」「1、」「-」序号会剥掉；
     * URL 行不认（提示走 M3U）。
     */
    fun parseTxt(text: String): TextResult {
        val raw = ArrayList<ParsedTrack>()
        var skipped = 0
        var urlLines = 0
        for (rawLine in text.lineSequence()) {
            val line = stripListPrefix(rawLine.trim())
            if (line.isEmpty()) continue
            if (line.startsWith("http://") || line.startsWith("https://")) { urlLines++; skipped++; continue }
            val (artist, name) = splitArtistTitle(line)
            if (name.isEmpty()) { skipped++; continue }
            raw.add(ParsedTrack(name, artist))
            if (raw.size > MAX_TRACKS) break
        }
        if (raw.isEmpty()) {
            return if (urlLines > 0) {
                TextResult.Fail("unsupported", "内容全是链接：直链歌单请保存成 M3U 文件再导入")
            } else {
                TextResult.Fail("empty", "没有认出任何歌名（每行写「歌手 - 歌名」或纯歌名）")
            }
        }
        return finish("text", "", raw, skipped)
    }

    // ============================================================
    // 工具
    // ============================================================

    /** 直链曲目的稳定 id（SHA-256 前 24 位十六进制；同一 URL 恒定，重启后仍能对上缓存/历史）。 */
    fun directIdFor(url: String): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest(url.toByteArray(Charsets.UTF_8))
        return "direct_" + digest.joinToString("") { "%02x".format(it) }.take(24)
    }

    /** "歌手 - 歌名" 拆分（首个 " - " / " — " / " – " 处切；无分隔符视为纯歌名）。 */
    fun splitArtistTitle(line: String): Pair<String, String> {
        val s = stripListPrefix(line.trim())
        if (s.isEmpty()) return "" to ""
        for (sep in listOf(" - ", " — ", " – ")) {
            val idx = s.indexOf(sep)
            if (idx in 1 until s.length - sep.length) {
                return s.substring(0, idx).trim() to s.substring(idx + sep.length).trim()
            }
        }
        return "" to s
    }

    /** 剥掉行首的「1.」「1、」「01）」「-」「、」等列表序号 / 项目符号。 */
    fun stripListPrefix(line: String): String {
        var s = line.trim()
        while (true) {
            val m = Regex("""^(\d{1,4}\s*[.、)）·:：]\s*|[.、·]\s*|[-–—*•]\s+)(.*)$""").find(s) ?: break
            val rest = m.groupValues[2].trim()
            if (rest.isEmpty()) break
            s = rest
        }
        return s
    }

    /** 从 URL / 本地路径推导曲名（去扩展名与 query），用于无 EXTINF 的资源行。 */
    fun deriveNameFromUrl(urlOrPath: String): String {
        val noQuery = urlOrPath.substringBefore('?').substringBefore('#')
        val last = noQuery.substringAfterLast('/').substringAfterLast('\\')
        val name = last.substringBeforeLast('.')
        return if (name.isBlank()) urlOrPath else name
    }

    /** 去重 + 收尾：同「歌名|歌手」保留首条（直链按 URL），保序。 */
    private fun finish(format: String, title: String, raw: List<ParsedTrack>, skipped: Int): TextResult {
        val seen = HashSet<String>(raw.size)
        val out = ArrayList<ParsedTrack>(raw.size)
        var dup = 0
        for (t in raw) {
            val key = if (t.isDirectUrl) t.url.lowercase() else (t.name + "|" + t.artist).lowercase()
            if (!seen.add(key)) { dup++; continue }
            out.add(t)
        }
        return TextResult.Ok(format, title, out, dup, skipped)
    }

    private fun firstString(o: com.google.gson.JsonObject, vararg keys: String): String? {
        for (k in keys) {
            val v = o.get(k) ?: continue
            if (v.isJsonPrimitive && v.asJsonPrimitive.isString) {
                val s = v.asString.trim()
                if (s.isNotEmpty()) return s
            }
        }
        return null
    }

    /** 网易云 ar:[{name}] / QQ singer:[{name}] 等对象数组里的名字拼接。 */
    private fun joinStrings(o: com.google.gson.JsonObject, vararg keys: String): String? {
        for (k in keys) {
            val v = o.get(k) ?: continue
            if (v.isJsonArray) {
                val names = v.asJsonArray.mapNotNull { e ->
                    if (e.isJsonObject) firstString(e.asJsonObject, "name", "title") 
                    else if (e.isJsonPrimitive) e.asString.trim().takeIf { it.isNotEmpty() }
                    else null
                }
                if (names.isNotEmpty()) return names.joinToString(" / ")
            }
        }
        return null
    }

    /** al:{name} / album:{name} 等嵌套取名。 */
    private fun nestedString(o: com.google.gson.JsonObject, outerKey: String, altOuter: String, nameKey: String): String? {
        for (k in listOf(outerKey, altOuter)) {
            val v = o.get(k) ?: continue
            if (v.isJsonObject) {
                val s = firstString(v.asJsonObject, nameKey)
                if (!s.isNullOrBlank()) return s
            }
        }
        return null
    }
}
