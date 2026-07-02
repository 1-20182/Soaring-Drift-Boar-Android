package com.melodyflow.app.ai

import android.content.Context
import com.melodyflow.app.util.Logger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest

/**
 * ponytail: 用 OkHttp + Coroutine + StateFlow 实现的最小可用下载管理器。
 *
 * 故意省略的复杂度（YAGNI）：
 * - 不用 WorkManager：模型下载是用户主动触发的前台操作，不需要后台保活。
 *   升级路径：若需要断网恢复，改用 WorkManager + setForeground 即可，不影响接口。
 * - 不用 Room 持久化：进程重启后从 .part 文件大小恢复，足够可靠。
 *   升级路径：若需要多设备同步或更精细的状态，加 model_download 表即可。
 * - SHA256 校验降级为大小校验：ModelCatalog 中的 sha256 字段当前是
 *   PLACEHOLDER_FILL_AT_RELEASE，校验无意义；待 release 填值后启用。
 *
 * 天花板：
 * - 全局协程作用域，单进程内单例；进程被杀则所有活跃下载停止（.part 保留可续传）。
 * - 同一 modelId 同时只允许一个活跃下载（接口约束）。
 */
class SimpleModelDownloadManager(
    context: Context
) : ModelDownloadManager {

    private val appContext = context.applicationContext
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
        .readTimeout(60, java.util.concurrent.TimeUnit.SECONDS)
        .build()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** modelId → 活跃下载 Job。null 表示无活跃任务。 */
    private val jobs = mutableMapOf<String, Job>()

    /** modelId → 状态。启动时从 .part 文件大小恢复。 */
    private val states = mutableMapOf<String, MutableStateFlow<DownloadState>>()

    /** 聚合状态：所有可下载模型的当前状态快照。 */
    private val allStatesFlow = MutableStateFlow<Map<String, DownloadState>>(emptyMap())

    private val modelsDir: File by lazy {
        File(appContext.getExternalFilesDir(null), "models").apply { mkdirs() }
    }

    init {
        // 从 .part / .gguf 文件大小恢复状态，并订阅变化以更新聚合 Flow
        ModelCatalog.downloadable.forEach { meta ->
            val state = recoverState(meta)
            val flow = MutableStateFlow(state)
            states[meta.id] = flow
            scope.launch {
                flow.collect { newstate ->
                    allStatesFlow.update {
                        it + (meta.id to newstate)
                    }
                }
            }
        }
    }

    private fun recoverState(meta: ModelMetadata): DownloadState {
        val finalFile = File(modelsDir, "${meta.id}.gguf")
        if (finalFile.exists() && finalFile.length() == meta.sizeBytes) {
            return DownloadState.Completed(finalFile.absolutePath, finalFile.length())
        }
        val partFile = File(modelsDir, "${meta.id}.gguf.part")
        if (partFile.exists() && partFile.length() > 0) {
            return DownloadState.Paused(partFile.length(), meta.sizeBytes)
        }
        return DownloadState.Idle
    }

    override fun download(modelId: String): Flow<DownloadState> {
        val meta = ModelCatalog.byId(modelId)
            ?: throw IllegalArgumentException("Unknown modelId: $modelId")

        val stateFlow = states.getOrPut(modelId) {
            MutableStateFlow(DownloadState.Idle)
        }

        // 已下载完成：直接 emit Completed
        val current = stateFlow.value
        if (current is DownloadState.Completed) {
            scope.launch { stateFlow.emit(current) }
            return stateFlow.asStateFlow()
        }

        // 已在下载中：返回现有 Flow，不重复启动
        val existingJob = jobs[modelId]
        if (existingJob != null && existingJob.isActive) {
            return stateFlow.asStateFlow()
        }

        jobs[modelId] = scope.launch {
            runDownload(meta, stateFlow)
        }
        return stateFlow.asStateFlow()
    }

    private suspend fun runDownload(
        meta: ModelMetadata,
        stateFlow: MutableStateFlow<DownloadState>
    ) {
        val url = meta.downloadUrl ?: run {
            stateFlow.value = DownloadState.Failed(
                reason = "No downloadUrl",
                userMessage = "模型无下载地址"
            )
            return
        }
        val partFile = File(modelsDir, "${meta.id}.gguf.part")
        val finalFile = File(modelsDir, "${meta.id}.gguf")

        try {
            while (true) {
                val existingBytes = if (partFile.exists()) partFile.length() else 0L

                // 已下载字节数 ≥ 目标：直接进入校验流程
                if (existingBytes >= meta.sizeBytes) break

                val req = Request.Builder()
                    .url(url)
                    .apply {
                        if (existingBytes > 0) {
                            header("Range", "bytes=$existingBytes-")
                        }
                    }
                    .build()

                Logger.d(TAG, "下载 ${meta.id} 从 offset=$existingBytes")

                val resp = client.newCall(req).execute()
                if (!resp.isSuccessful) {
                    stateFlow.value = DownloadState.Failed(
                        reason = "HTTP ${resp.code}",
                        userMessage = "服务器返回 ${resp.code}"
                    )
                    resp.close()
                    return
                }

                val body = resp.body ?: run {
                    stateFlow.value = DownloadState.Failed(
                        reason = "Empty body",
                        userMessage = "无响应体"
                    )
                    resp.close()
                    return
                }

                // 206 = 服务器支持 Range 续传；200 = 不支持，需从头覆盖
                val startOffset = if (resp.code == 206) existingBytes else 0L

                val totalBytes = meta.sizeBytes
                val raf = RandomAccessFile(partFile, "rw")
                raf.seek(startOffset)
                try {
                    val source = body.byteStream()
                    val buffer = ByteArray(8 * 1024)
                    var lastEmitMs = System.currentTimeMillis()
                    var lastEmitBytes = startOffset

                    while (true) {
                        val read = source.read(buffer)
                        if (read < 0) break
                        raf.write(buffer, 0, read)

                        val downloaded = raf.filePointer
                        val now = System.currentTimeMillis()
                        if (now - lastEmitMs >= 500) {
                            val deltaBytes = downloaded - lastEmitBytes
                            val deltaMs = now - lastEmitMs
                            val speedBps = if (deltaMs > 0)
                                deltaBytes * 1000 / deltaMs else 0
                            stateFlow.value = DownloadState.Downloading(
                                downloadedBytes = downloaded,
                                totalBytes = totalBytes,
                                speedBps = speedBps
                            )
                            lastEmitMs = now
                            lastEmitBytes = downloaded
                        }
                    }
                } finally {
                    raf.close()
                    body.close()
                    resp.close()
                }

                // 循环出口：若文件已完整则跳出，否则继续 Range 续传
                if (partFile.length() >= meta.sizeBytes) break
            }

            // SHA256 校验阶段
            stateFlow.value = DownloadState.Verifying(partFile.length())
            if (!verifyFile(partFile, meta)) {
                stateFlow.value = DownloadState.Failed(
                    reason = "SHA256 mismatch (or size mismatch)",
                    userMessage = "文件校验失败，请重新下载"
                )
                partFile.delete()
                return
            }

            // 原子重命名 .part → .gguf
            if (finalFile.exists()) finalFile.delete()
            if (!partFile.renameTo(finalFile)) {
                stateFlow.value = DownloadState.Failed(
                    reason = "Rename failed",
                    userMessage = "文件重命名失败"
                )
                return
            }

            stateFlow.value = DownloadState.Completed(
                filePath = finalFile.absolutePath,
                sizeBytes = finalFile.length()
            )
            Logger.d(TAG, "下载完成: ${meta.id}")
        } catch (e: kotlinx.coroutines.CancellationException) {
            // pause 或 cancel：保留 .part 用于续传
            val downloadedBytes = if (partFile.exists()) partFile.length() else 0L
            // cancel() 会先把状态置为 Cancelled，pause() 不会
            if (stateFlow.value !is DownloadState.Cancelled) {
                stateFlow.value = DownloadState.Paused(downloadedBytes, meta.sizeBytes)
            }
            throw e
        } catch (e: Exception) {
            Logger.e(TAG, "下载失败: ${meta.id}", e)
            stateFlow.value = DownloadState.Failed(
                reason = e.message ?: "Unknown",
                userMessage = "下载失败：${e.message ?: "未知错误"}"
            )
            // 失败保留 .part，用户可手动恢复
        }
    }

    /**
     * ponytail: 当前阶段 SHA256 字段是 PLACEHOLDER_FILL_AT_RELEASE，
     * 无法做真实校验，降级为大小校验。release 填值后改为真实校验。
     */
    private fun verifyFile(file: File, meta: ModelMetadata): Boolean {
        if (file.length() != meta.sizeBytes) {
            Logger.w(TAG, "大小不匹配: ${file.length()} != ${meta.sizeBytes}")
            return false
        }
        val sha = meta.sha256
        if (sha == null || sha.startsWith("PLACEHOLDER")) {
            Logger.w(TAG, "SHA256 未填值，跳过校验：${meta.id}")
            return true
        }
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        if (!actual.equals(sha, ignoreCase = true)) {
            Logger.w(TAG, "SHA256 不匹配: 期望=$sha 实际=$actual")
            return false
        }
        return true
    }

    override suspend fun pause(modelId: String) {
        jobs[modelId]?.cancel()
        jobs.remove(modelId)
        // 状态在 CancellationException 处理中更新为 Paused
    }

    override suspend fun cancel(modelId: String) {
        jobs[modelId]?.cancel()
        jobs.remove(modelId)
        val partFile = File(modelsDir, "$modelId.gguf.part")
        if (partFile.exists()) partFile.delete()
        states[modelId]?.value = DownloadState.Cancelled
        states[modelId]?.value = DownloadState.Idle
    }

    override suspend fun deleteDownloaded(modelId: String) {
        jobs[modelId]?.cancel()
        jobs.remove(modelId)
        File(modelsDir, "$modelId.gguf").delete()
        File(modelsDir, "$modelId.gguf.part").delete()
        states[modelId]?.value = DownloadState.Idle
    }

    override fun getState(modelId: String): StateFlow<DownloadState> {
        return states.getOrPut(modelId) { MutableStateFlow(DownloadState.Idle) }
            .asStateFlow()
    }

    override fun getAllStates(): StateFlow<Map<String, DownloadState>> =
        allStatesFlow.asStateFlow()

    override suspend fun isDownloadedAndValid(modelId: String): Boolean {
        val meta = ModelCatalog.byId(modelId) ?: return false
        val file = File(modelsDir, "$modelId.gguf")
        return file.exists() && file.length() == meta.sizeBytes
    }

    override suspend fun getDownloadedFilePath(modelId: String): String? {
        val file = File(modelsDir, "$modelId.gguf")
        return if (file.exists()) file.absolutePath else null
    }

    override suspend fun preflightCheck(modelId: String): PreflightResult {
        val meta = ModelCatalog.byId(modelId)
            ?: return PreflightResult(false, emptyList())
        val blockers = mutableListOf<PreflightBlocker>()

        val stat = android.os.StatFs(modelsDir.path)
        val availableBytes = stat.availableBytes
        if (availableBytes < meta.sizeBytes) {
            blockers.add(
                PreflightBlocker.InsufficientStorage(
                    requiredMb = (meta.sizeBytes / 1024 / 1024).toInt(),
                    availableMb = (availableBytes / 1024 / 1024).toInt()
                )
            )
        }

        val am = appContext.getSystemService(Context.ACTIVITY_SERVICE)
                as android.app.ActivityManager
        val mem = android.app.ActivityManager.MemoryInfo()
        am.getMemoryInfo(mem)
        val totalRamMb = (mem.totalMem / 1024 / 1024).toInt()
        if (totalRamMb < meta.requiredRamMb) {
            blockers.add(
                PreflightBlocker.InsufficientRam(meta.requiredRamMb, totalRamMb)
            )
        }

        val deviceAbis = android.os.Build.SUPPORTED_ABIS.toList()
        val requiredAbis = meta.supportedAbis
        if (requiredAbis != null && deviceAbis.intersect(requiredAbis.toSet()).isEmpty()) {
            blockers.add(PreflightBlocker.UnsupportedAbi(deviceAbis, requiredAbis))
        }

        return PreflightResult(blockers.isEmpty(), blockers)
    }

    companion object {
        private const val TAG = "ModelDownloadManager"

        @Volatile
        private var instance: SimpleModelDownloadManager? = null

        fun getInstance(context: Context): SimpleModelDownloadManager {
            return instance ?: synchronized(this) {
                instance ?: SimpleModelDownloadManager(context.applicationContext).also {
                    instance = it
                }
            }
        }
    }
}
