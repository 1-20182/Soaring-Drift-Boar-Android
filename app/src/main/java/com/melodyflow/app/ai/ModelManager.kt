package com.melodyflow.app.ai

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * 端侧 AI 模型生命周期管理器接口（v3.0）。
 *
 * **职责**：作为整个 AI 子系统的统一入口，负责
 * - 嵌入模型（[EmbeddingModel]）的初始化与单例持有；
 * - LLM 模型（[LLMModel]）的懒加载、卸载、内存压力释放；
 * - 与 [ModelDownloadManager] 协同完成 LLM 下载状态查询；
 * - 维护模型运行状态（未加载 / 加载中 / 就绪 / 错误）的 [StateFlow]。
 *
 * **生命周期约定**：
 * - 嵌入模型：APK 内嵌，[MelodyFlowApp.onCreate] 中调用 [initialize]，
 *   加载完成即可用，全进程单例。
 * - LLM 模型：按需加载。首次 [getLLMModel] 时 mmap 权重；进入后台 / 内存告警
 *   时调用 [releaseLLM] 释放；下次访问重新加载。
 * - 进程重启后 LLM 状态恢复为 UNLOADED，需重新 [getLLMModel] 触发加载。
 *
 * **线程安全**：所有方法线程安全，可在任意协程调用。
 *
 * **不写实现**：本文件仅定义接口契约与状态类型，实现类在阶段 3 由
 * `DefaultModelManager` 提供。
 */
interface ModelManager {

    /**
     * 初始化 AI 子系统。
     *
     * 必须在 [MelodyFlowApp.onCreate] 中调用，且应在后台协程执行：
     * - 加载 assets 中的 ONNX 嵌入模型到内存；
     * - 校验已下载 LLM 文件完整性（不加载权重）；
     * - 从 Room 恢复下载状态；
     * - 设置 [managerState] 为 READY 或 ERROR。
     *
     * 重复调用幂等。
     */
    suspend fun initialize()

    /** 嵌入模型单例。必须在 [initialize] 完成后调用，否则抛出 IllegalStateException。 */
    fun getEmbeddingModel(): EmbeddingModel

    /**
     * 获取已加载的 LLM 实例。
     *
     * - 若 LLM 已就绪，立即返回。
     * - 若 LLM 已下载但未加载，触发后台加载（mmap 权重），首次调用会阻塞 1–5 秒。
     * - 若 LLM 未下载或加载失败，返回 null。调用方应据此降级到云端 API 或纯嵌入路径。
     *
     * @param modelId 指定加载哪个 LLM；null 表示使用 [ModelCatalog.defaultLlm]。
     * @return 已就绪的 LLM 实例；不可用时返回 null。
     */
    suspend fun getLLMModel(modelId: String? = null): LLMModel?

    /** LLM 是否已下载且 SHA256 校验通过（不代表已加载到内存）。 */
    fun isLLMDownloaded(modelId: String? = null): Boolean

    /** 当前 LLM 加载状态 Flow，UI 可观察显示「加载中 / 就绪 / 未下载」。 */
    fun getLLMLoadState(modelId: String? = null): StateFlow<LLMLoadState>

    /** 模型管理器整体状态。 */
    val managerState: StateFlow<ManagerState>

    /**
     * 释放 LLM 占用的原生内存（不删除文件）。
     * 适用于进入后台、内存告警、用户切换模型等场景。
     * 下次 [getLLMModel] 会重新加载。
     */
    suspend fun releaseLLM(modelId: String? = null)

    /**
     * 删除已下载的 LLM（含权重与 .part 临时文件），并释放内存。
     * 内部委托给 [ModelDownloadManager.deleteDownloaded]。
     */
    suspend fun deleteLLM(modelId: String? = null)

    /**
     * 启动 LLM 下载。委托给 [ModelDownloadManager.download]。
     * 返回的 Flow 同时被 [getLLMLoadState] 反映为 DOWNLOADING。
     */
    fun downloadLLM(modelId: String = ModelCatalog.defaultLlm.id): Flow<DownloadState>

    /** 拿到底层下载管理器（供 UI 直接观察下载状态、做预检等）。 */
    fun getDownloadManager(): ModelDownloadManager
}

/**
 * ModelManager 整体状态。
 */
sealed class ManagerState {
    /** 初始 / 未初始化。 */
    data object Idle : ManagerState()

    /** 初始化中（加载嵌入模型 / 校验 LLM 文件）。 */
    data object Initializing : ManagerState()

    /** 就绪：嵌入模型可用；LLM 状态由 [getLLMLoadState] 单独反映。 */
    data object Ready : ManagerState()

    /** 初始化失败（如嵌入模型资产损坏）。[reason] 用于日志。 */
    data class Error(val reason: String) : ManagerState()
}

/**
 * 单个 LLM 的加载状态。
 */
sealed class LLMLoadState {
    /** 未下载。用户需先 [ModelManager.downloadLLM]。 */
    data object NotDownloaded : LLMLoadState()

    /** 下载中。[progress] 0–1。 */
    data class Downloading(val progress: Float) : LLMLoadState()

    /** 已下载但未加载到内存。 */
    data object DownloadedNotLoaded : LLMLoadState()

    /** 加载中（mmap 权重 + KV cache 预热）。 */
    data object Loading : LLMLoadState()

    /** 就绪：可立即推理。 */
    data object Ready : LLMLoadState()

    /** 加载或推理出错。[reason] 用于日志，[userMessage] 用于 UI。 */
    data class Error(val reason: String, val userMessage: String) : LLMLoadState()
}

/**
 * ModelManager 全局持有者（伴生对象元数据）。
 *
 * 提供 AI 子系统的单例获取入口。阶段 3 实施时由 `MelodyFlowApp` 在 onCreate 中
 * 创建 `DefaultModelManager` 并赋值给 [instance]；其余模块通过 [instance] 访问。
 *
 * 在阶段 1（本任务）仅定义契约，不写实现；阶段 3 实施时移除 `// TODO` 并接入。
 */
object ModelManagerHolder {

    @Volatile
    private var _instance: ModelManager? = null

    /** 全局单例。由 Application 在 onCreate 中赋值，未初始化时为 null。 */
    val instance: ModelManager? get() = _instance

    /** 标记 Application 是否已初始化 AI 子系统。 */
    val isInitialized: Boolean get() = _instance != null

    /**
     * 由 Application 调用注入实现。阶段 3 实施时启用。
     * 阶段 1 暂不调用，保持 null，确保不引入对未实现类的依赖。
     */
    fun init(manager: ModelManager) {
        _instance = manager
    }

    /** 测试用：重置单例。 */
    fun reset() {
        _instance = null
    }
}
