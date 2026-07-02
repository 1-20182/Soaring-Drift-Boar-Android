package com.melodyflow.app.ai

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * 模型下载管理器接口（v3.0）。
 *
 * **职责**：负责 LLM 模型文件（GGUF）的断点续传下载、暂停 / 恢复 / 取消、
 * SHA256 完整性校验、本地存储管理。
 *
 * **架构**（详见架构设计文档 §2.3）：
 * - 网络层：复用项目现有 OkHttp 4.12.0，通过 `Range: bytes=N-` 头实现断点续传。
 * - 调度层：WorkManager 2.9.0（已在依赖中）做后台保活，Coroutine 做实际 IO；
 *   参考 arxiv:2604.24636 实践经验，避免 WorkManager 直接驱动推理，仅用于下载保活。
 * - 持久层：下载进度落 Room（新增 `model_download` 表，阶段 3 实施），
 *   存 url / 已下载字节 / expectedSize / expectedSha256，崩溃重启可恢复。
 * - 存储路径：`/sdcard/MelodyFlow/models/{modelId}.gguf`，
 *   `.part` 临时文件用于续传，校验通过后原子重命名。
 *
 * **约束**：
 * - 同一 modelId 同时只允许一个活跃下载任务；重复请求应返回已有 Flow。
 * - 下载完成必须做 SHA256 校验；失败删除文件并 emit [DownloadState.Failed]。
 * - 已下载完成的模型再次调用 [download] 应直接 emit [DownloadState.Completed]。
 * - 实现需通过 `util/Logger.kt` 输出日志，tag 用 "ModelDownloadManager"。
 *
 * **不写实现**：本文件仅定义接口与状态类型，实现类在阶段 3 由
 * `WorkManagerModelDownloadManager` 提供。
 */
interface ModelDownloadManager {

    /**
     * 启动 / 恢复下载指定模型。
     *
     * 若该模型已在下载中，返回当前任务的状态 Flow（不重复启动）。
     * 若已下载完成且 SHA256 校验通过，立即 emit [DownloadState.Completed]。
     *
     * @param modelId 来自 [ModelCatalog] 的 LLM 模型 ID。
     * @return 下载进度 Flow；调用方 collect 即可观察状态变化。
     *         Flow 正常结束表示下载流程终止（Completed / Cancelled / Failed）。
     */
    fun download(modelId: String): Flow<DownloadState>

    /** 暂停指定模型下载（保留已下载字节，可 [download] 恢复）。 */
    suspend fun pause(modelId: String)

    /** 取消指定模型下载并删除已下载的 .part 文件。 */
    suspend fun cancel(modelId: String)

    /** 删除已下载完成的模型文件（包括 .gguf 与任何 .part）。 */
    suspend fun deleteDownloaded(modelId: String)

    /** 当前指定模型的下载状态（持久化恢复后亦准确）。 */
    fun getState(modelId: String): StateFlow<DownloadState>

    /** 所有可下载模型的聚合状态，便于 UI 一屏展示。 */
    fun getAllStates(): StateFlow<Map<String, DownloadState>>

    /**
     * 检查模型文件是否已下载且校验通过。
     * 实现应同时校验文件存在 + 大小匹配 + SHA256 匹配。
     */
    suspend fun isDownloadedAndValid(modelId: String): Boolean

    /**
     * 获取已下载模型文件路径（用于 [ModelManager] 加载）。
     * @return 文件绝对路径；未下载返回 null。
     */
    suspend fun getDownloadedFilePath(modelId: String): String?

    /**
     * 预检：设备是否有足够存储空间、RAM、ABI 兼容性。
     * @return 三元组（可下载, 阻塞原因列表）。空列表表示可下载。
     */
    suspend fun preflightCheck(modelId: String): PreflightResult
}

/**
 * 下载状态机。状态转换：
 * Idle → Downloading ⇄ Paused → Verifying → Completed
 *                          ↘ Failed
 *                          ↘ Cancelled
 *
 * 实现 [StateFlow.value] 应始终为当前真实状态，进程重启后从 Room 恢复。
 */
sealed class DownloadState {
    /** 未开始下载（初始 / 已删除）。 */
    data object Idle : DownloadState()

    /** 下载中。[downloadedBytes] / [totalBytes] 单位字节，[speedBps] 单位字节/秒。 */
    data class Downloading(
        val downloadedBytes: Long,
        val totalBytes: Long,
        val speedBps: Long
    ) : DownloadState()

    /** 已暂停（用户主动或网络中断）。保留 [downloadedBytes] 用于恢复。 */
    data class Paused(val downloadedBytes: Long, val totalBytes: Long) : DownloadState()

    /** 下载完成，正在做 SHA256 校验。 */
    data class Verifying(val downloadedBytes: Long) : DownloadState()

    /** 校验通过，可被 [ModelManager] 加载。[filePath] 为绝对路径。 */
    data class Completed(val filePath: String, val sizeBytes: Long) : DownloadState()

    /** 下载失败。[reason] 用于日志，[userMessage] 用于 UI。 */
    data class Failed(val reason: String, val userMessage: String) : DownloadState()

    /** 用户取消，已清理 .part 文件。 */
    data object Cancelled : DownloadState()
}

/** 下载进度增量事件（用于 [download] Flow 的中间 emit，便于 UI 实时刷新）。 */
data class DownloadProgress(
    val modelId: String,
    val downloadedBytes: Long,
    val totalBytes: Long,
    /** 自上次 emit 起的瞬时速度（字节/秒）。 */
    val speedBps: Long,
    /** 已用时长（毫秒）。 */
    val elapsedMs: Long
) {
    /** 0–1 的进度比例；总大小未知时返回 0。 */
    val ratio: Float get() = if (totalBytes > 0) downloadedBytes.toFloat() / totalBytes else 0f
}

/** 预检结果。 */
data class PreflightResult(
    val canDownload: Boolean,
    val blockers: List<PreflightBlocker>
)

/** 预检阻塞原因。 */
sealed class PreflightBlocker {
    /** 设备剩余存储空间不足。[requiredMb] / [availableMb]。 */
    data class InsufficientStorage(val requiredMb: Int, val availableMb: Int) : PreflightBlocker()

    /** 设备 RAM 低于模型要求。 */
    data class InsufficientRam(val requiredMb: Int, val actualMb: Int) : PreflightBlocker()

    /** 设备 ABI 不在模型支持列表内（如 x86 设备无法跑 arm-only 模型）。 */
    data class UnsupportedAbi(val deviceAbis: List<String>, val requiredAbis: List<String>) : PreflightBlocker()

    /** 网络不可用 / 非 Wi-Fi 且用户设置仅 Wi-Fi 下载。 */
    data class NetworkCondition(val reason: String) : PreflightBlocker()
}
