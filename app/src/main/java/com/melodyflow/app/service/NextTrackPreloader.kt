package com.melodyflow.app.service

import android.content.Context
import android.util.Log
import com.melodyflow.app.model.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * 下一首歌预缓存器 —— 让切歌真正做到「零等待连续播放」。
 *
 * 传统预加载只预取播放 URL，切歌时仍要走 MediaPlayer 网络首包 + 缓冲，
 * 弱网下依然会出现 1~3 秒静默。本类在当前曲还没播完时，把下一首的
 * **音频字节整段落盘**，切歌时直接以本地文件喂给 MediaPlayer，
 * prepare 几乎瞬时完成。
 *
 * 三级预取内容：
 *  1. 播放 URL（免解析）
 *  2. 音频字节 → 本地 .mp3（免网络缓冲，核心）
 *  3. 封面 / 歌词（免切歌瞬间白屏）
 *
 * 落盘目录使用 App 内部 cacheDir，与用户「已缓存歌曲」库隔离，
 * 系统清理缓存时可安全回收，不污染 CacheManager 的持久缓存。
 */
class NextTrackPreloader(context: Context) {

    companion object {
        private const val TAG = "NextTrackPreloader"

        /** 剩余时长小于该阈值即开始预取（毫秒）。取 90s 更早铺下一首，给弱网留足下载窗口。 */
        const val TRIGGER_REMAINING_MS = 90_000L

        /** 或者播放进度超过该比例即开始预取，兼顾短曲（<2 分钟）。25% 进度即铺，比旧 45% 更早。 */
        const val TRIGGER_PROGRESS_RATIO = 0.25f

        /** 预取文件保留个数上限（LRU）。 */
        private const val MAX_ENTRIES = 4

        /** 预取目录总容量上限。 */
        private const val MAX_BYTES = 96L * 1024 * 1024

        /** 单文件容量上限，超出视为非音频/异常流，放弃落盘。 */
        private const val MAX_SINGLE_BYTES = 48L * 1024 * 1024

        /** 判定为完整曲目的最短字节数，低于此值多半是试听片段或错误页。
         *  与 MusicRepository.TRIAL_CLIP_MAX_BYTES 对齐：30s 试听 @128k≈480KB、@192k≈720KB，
         *  旧值 128KB 拦不住任何试听片段。 */
        private const val MIN_VALID_BYTES = 900L * 1024

        /** 已知真实短曲（时长 1..150s）的放行阈值——<900KB 的合法短文件（OST 插曲等）
         *  不再被误判为试听残片而反复重下。 */
        private const val SHORT_SONG_MIN_BYTES = 128L * 1024
        private const val SHORT_SONG_MAX_DURATION_MS = 150_000L
    }

    private val appContext = context.applicationContext

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val dir: File by lazy {
        File(appContext.cacheDir, "preload_audio").apply { if (!exists()) mkdirs() }
    }

    /** songId → 已完整落盘的音频文件 */
    private val readyFiles = ConcurrentHashMap<String, File>()

    /** songId → 已解析的播放 URL 候选 */
    private val readyUrls = ConcurrentHashMap<String, List<String>>()

    /** songId → 已落盘的封面本地路径 */
    private val readyCovers = ConcurrentHashMap<String, String>()

    /** songId → 已落盘的歌词文本 */
    private val readyLyrics = ConcurrentHashMap<String, String>()

    /** 正在预取的 songId，防重复触发 */
    private val inFlight = ConcurrentHashMap<String, Job>()

    @Volatile
    private var lastPlannedId: String? = null

    // ---------------------------------------------------------------
    // 触发判定
    // ---------------------------------------------------------------

    /**
     * 是否到达预取时机。position/duration 单位毫秒。
     * 满足「剩余 < 90s」或「进度 > 25%」任一即可，短曲也能提前铺好。
     */
    fun shouldTrigger(positionMs: Int, durationMs: Int): Boolean {
        if (durationMs <= 0) return false
        val remaining = durationMs - positionMs
        if (remaining <= 0) return false
        if (remaining < TRIGGER_REMAINING_MS) return true
        return positionMs.toFloat() / durationMs >= TRIGGER_PROGRESS_RATIO
    }

    /** 已经为该曲规划过预取则返回 true，避免每秒重复排程。 */
    fun isPlanned(songId: String): Boolean = lastPlannedId == songId

    // ---------------------------------------------------------------
    // 预取
    // ---------------------------------------------------------------

    /**
     * 为 [song] 排一次预取。
     *
     * @param resolveUrls 解析播放 URL 的挂起函数，由 MusicService 注入
     *                    （不同音源解析路径不同，preloader 不关心细节）
     * @param existingLocalPath 已有本地/缓存路径，非空则只补封面歌词，不重复下载
     */
    fun plan(
        song: Song,
        existingLocalPath: String?,
        resolveUrls: suspend () -> List<String>
    ) {
        lastPlannedId = song.id
        if (readyFiles.containsKey(song.id)) return
        if (inFlight.containsKey(song.id)) return

        val job = scope.launch {
            try {
                prefetchArtwork(song)

                if (!existingLocalPath.isNullOrBlank() && File(existingLocalPath).exists()) {
                    Log.d(TAG, "已有本地文件，跳过音频预取: ${song.name}")
                    return@launch
                }

                val urls = resolveUrls().filter { it.isNotBlank() }
                if (urls.isEmpty()) {
                    Log.w(TAG, "预取失败：无可用链接 ${song.name}")
                    return@launch
                }
                readyUrls[song.id] = urls

                val file = downloadFirstPlayable(song, urls)
                if (file != null) {
                    readyFiles[song.id] = file
                    Log.i(TAG, "预缓存完成 ${song.name} → ${file.length() / 1024}KB")
                    trim()
                }
            } catch (e: Exception) {
                Log.w(TAG, "预取异常 ${song.name}: ${e.message}")
            } finally {
                inFlight.remove(song.id)
            }
        }
        inFlight[song.id] = job
    }

    private fun downloadFirstPlayable(song: Song, urls: List<String>): File? {
        // 已知真实短曲降低验收阈值，避免 <900KB 的合法短文件被判残片反复重下
        val minBytes = if (song.duration in 1..SHORT_SONG_MAX_DURATION_MS) SHORT_SONG_MIN_BYTES else MIN_VALID_BYTES
        for (url in urls) {
            if (!url.startsWith("http")) continue
            val f = downloadToFile(song.id, url, minBytes)
            if (f != null) {
                acceptedMinBytes[song.id] = minBytes
                return f
            }
        }
        return null
    }

    private fun downloadToFile(songId: String, url: String, minBytes: Long = MIN_VALID_BYTES): File? {
        val target = File(dir, "$songId.mp3")
        val part = File(dir, "$songId.part")
        try {
            if (part.exists()) part.delete()
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 13) MelodyFlow")
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    Log.w(TAG, "预取 HTTP ${response.code}")
                    return null
                }
                val contentType = response.header("Content-Type").orEmpty()
                if (contentType.contains("json", true) || contentType.contains("html", true)) {
                    Log.w(TAG, "预取返回非音频内容: $contentType")
                    return null
                }
                val length = response.body?.contentLength() ?: -1L
                if (length > MAX_SINGLE_BYTES) {
                    Log.w(TAG, "预取体积过大(${length})，放弃")
                    return null
                }
                val body = response.body ?: return null
                var total = 0L
                body.byteStream().use { input ->
                    FileOutputStream(part).use { output ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            total += read
                            if (total > MAX_SINGLE_BYTES) {
                                Log.w(TAG, "预取流超限，中断")
                                part.delete()
                                return null
                            }
                        }
                        output.flush()
                    }
                }
                if (total < minBytes) {
                    Log.w(TAG, "预取体积过小(${total} < $minBytes)，判为无效片段")
                    part.delete()
                    return null
                }
            }
            if (target.exists()) target.delete()
            return if (part.renameTo(target)) target else null
        } catch (e: Exception) {
            Log.w(TAG, "预取下载失败: ${e.message}")
            runCatching { part.delete() }
            return null
        }
    }

    /** 封面 + 歌词预取，切歌瞬间不白屏。 */
    private suspend fun prefetchArtwork(song: Song) = withContext(Dispatchers.IO) {
        val cover = song.getCoverUrl()
        if (cover.startsWith("https://") && !readyCovers.containsKey(song.id)) {
            runCatching {
                val f = File(dir, "${song.id}_cover.jpg")
                client.newCall(Request.Builder().url(cover).build()).execute().use { r ->
                    val body = r.body
                    if (r.isSuccessful && body != null) {
                        FileOutputStream(f).use { out -> out.write(body.bytes()) }
                        readyCovers[song.id] = f.absolutePath
                    }
                }
            }
        }
        val lrc = song.lrc
        if (!lrc.isNullOrBlank() && lrc.startsWith("http") && !readyLyrics.containsKey(song.id)) {
            runCatching {
                client.newCall(Request.Builder().url(lrc).build()).execute().use { r ->
                    val text = r.body?.string()
                    if (r.isSuccessful && !text.isNullOrBlank()) readyLyrics[song.id] = text
                }
            }
        }
    }

    // ---------------------------------------------------------------
    // 消费
    // ---------------------------------------------------------------

    /** songId → 该曲预取文件验收时采用的最小字节数（已知短曲为 128KB，其余 900KB） */
    private val acceptedMinBytes = ConcurrentHashMap<String, Long>()

    /**
     * 取出已预缓存的本地音频路径；取出后即从表中移除（一次性消费），
     * 文件本身保留到 [trim] 淘汰，避免用户立刻回退上一首时又要重下。
     */
    fun takeAudioPath(songId: String): String? {
        val f = readyFiles[songId] ?: return null
        val minBytes = acceptedMinBytes[songId] ?: MIN_VALID_BYTES
        if (!f.exists() || f.length() < minBytes) {
            readyFiles.remove(songId)
            acceptedMinBytes.remove(songId)
            return null
        }
        f.setLastModified(System.currentTimeMillis())
        return f.absolutePath
    }

    /** 取出预解析的 URL 候选（音频未下完时的次优路径）。 */
    fun takeUrls(songId: String): List<String>? = readyUrls.remove(songId)

    fun coverPath(songId: String): String? = readyCovers[songId]

    fun lyricsText(songId: String): String? = readyLyrics[songId]

    /** 是否已具备秒播条件。 */
    fun isAudioReady(songId: String): Boolean =
        readyFiles[songId]?.let { it.exists() && it.length() >= MIN_VALID_BYTES } == true

    // ---------------------------------------------------------------
    // 维护
    // ---------------------------------------------------------------

    /** 播放列表变化时取消未完成任务，避免为已被移除的歌下载。 */
    fun cancelPending() {
        inFlight.values.forEach { it.cancel() }
        inFlight.clear()
        lastPlannedId = null
    }

    /** LRU 淘汰：按最后访问时间保留最近 [MAX_ENTRIES] 个且总量不超 [MAX_BYTES]。 */
    private fun trim() {
        runCatching {
            val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".mp3") }
                ?.sortedByDescending { it.lastModified() } ?: return
            var bytes = 0L
            val kept = HashSet<String>()
            files.forEachIndexed { index, f ->
                val id = f.nameWithoutExtension
                if (index >= MAX_ENTRIES || bytes > MAX_BYTES) {
                    readyFiles.remove(id)
                    // ponytail: 连带清掉该曲封面/歌词预取产物，避免磁盘与 map 随会话无限累积
                    runCatching { File(dir, "${id}_cover.jpg").delete() }
                    runCatching { File(dir, "$id.lrc").delete() }
                    f.delete()
                } else {
                    kept.add(id)
                    bytes += f.length()
                }
            }
            // 同步裁掉不再保留曲目的预取数据（readyUrls/readyCovers/readyLyrics 未被消费，仅占内存）
            readyUrls.keys.retainAll(kept)
            readyCovers.keys.retainAll(kept)
            readyLyrics.keys.retainAll(kept)
            acceptedMinBytes.keys.retainAll(kept)
        }
    }

    fun clearAll() {
        cancelPending()
        readyFiles.clear()
        readyUrls.clear()
        readyCovers.clear()
        readyLyrics.clear()
        runCatching { dir.listFiles()?.forEach { it.delete() } }
    }

    /** 当前预缓存占用字节数，供设置页「存储管理」展示。 */
    fun usedBytes(): Long =
        runCatching { dir.listFiles()?.sumOf { it.length() } ?: 0L }.getOrDefault(0L)
}
