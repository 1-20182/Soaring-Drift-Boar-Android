package com.melodyflow.app.ai

import com.melodyflow.app.recommendation.RecommendationMode
import com.melodyflow.app.recommendation.RecommendationResult
import kotlinx.coroutines.flow.Flow

/**
 * 智能路由接口（v3.0）。
 *
 * **职责**：根据网络状态、用户偏好、任务类型与模型可用性，在三路 AI 后端间动态决策：
 * 1. **云端 API**（[RecommendationSource.CLOUD_LLM]）：现有 `AIService`，主路径，速度快、质量高、需联网。
 * 2. **ONNX 内嵌**（[RecommendationSource.ONNX_EMBEDDING]）：内嵌嵌入模型 + 元数据召回，
 *    离线可用、零延迟、零流量，适合简单相似度与离线降级。
 * 3. **本地 LLM**（[RecommendationSource.LOCAL_LLM]）：下载的 Qwen2.5-0.5B 等，
 *    离线可用、质量高于纯嵌入、延迟与内存高于云端。
 *
 * **决策因子**（详见架构设计文档 §3）：
 * - 网络状态：无网 → 强制端侧（ONNX 或 LOCAL_LLM）。
 * - 用户偏好（[UserPreference]）：FAST（云端优先）/ DATA_SAVER（端侧优先）/ BEST_QUALITY（云端→本地→嵌入）。
 * - 任务类型（[TaskType]）：
 *     - SEMANTIC_MATCH（语义匹配）→ ONNX 嵌入余弦相似度。
 *     - SIMPLE_SIMILARITY（简单相似度，如同歌手/同专辑）→ ONNX 元数据，零 LLM 调用。
 *     - RECOMMENDATION_GENERATION（推荐生成，需理由 / 歌单文案）→ 云端 LLM 优先，
 *       离线降级到 LOCAL_LLM，再降级到 ONNX + 模板理由。
 * - LLM 是否已下载：影响 LOCAL_LLM 是否可选。
 *
 * **输出**：[Flow]<[RoutedRecommendation]>，每条结果标注来源 [RecommendationSource]，
 *   便于 UI 展示「来源标签」（如「☁️ 云端」「📱 本地」「🔌 离线」）与统计。
 *
 * **不写实现**：本文件仅定义接口契约，实现类在阶段 3 由 `DefaultSmartRouter` 提供。
 */
interface SmartRouter {

    /**
     * 路由推荐请求。返回流式结果（推荐歌曲列表逐条 emit 或一次性 emit）。
     *
     * @param request 推荐请求（含用户历史、收藏、用户输入、场景模式等）。
     * @return 路由后的推荐流；每条 [RoutedRecommendation] 携带来源标签。
     *         Flow 结束表示本次推荐流程终止。
     */
    fun recommend(request: RecommendationRequest): Flow<RoutedRecommendation>

    /**
     * 询问当前会选用哪个来源（不实际执行推理）。
     * 用于 UI 提前展示「将使用云端 / 本地」标签。
     */
    suspend fun previewSource(request: RecommendationRequest): RecommendationSource

    /**
     * 用户偏好变更时调用，路由器内部缓存。
     * 实现应通过 [StateFlow] 暴露偏好，UI 双向绑定。
     */
    fun setUserPreference(pref: UserPreference)

    /** 当前用户偏好。 */
    val userPreference: kotlinx.coroutines.flow.StateFlow<UserPreference>

    /**
     * 网络状态变更通知（由 ConnectivityMonitor 调用）。
     * 路由器据此切换主路径。
     */
    fun onNetworkStateChanged(isOnline: Boolean, isWifi: Boolean, isMetered: Boolean)
}

/**
 * 路由后的推荐结果。
 *
 * 包装现有的 [RecommendationResult]，新增来源标签与延迟统计，
 * 便于 UI 展示来源徽章、埋点分析。
 */
data class RoutedRecommendation(
    /** 原始推荐结果（与 recommendation 包兼容）。 */
    val result: RecommendationResult,
    /** 实际使用的后端来源。 */
    val source: RecommendationSource,
    /** 端到端延迟（毫秒），从请求到本条 emit。 */
    val latencyMs: Long,
    /** 是否经过降级（如云端失败回退到本地）。 */
    val fellBack: Boolean,
    /** 降级原因（仅 [fellBack] = true 时有值），用于日志。 */
    val fallbackReason: String? = null
)

/**
 * 推荐来源。
 */
enum class RecommendationSource(val displayLabel: String) {
    /** 云端 LLM API（OpenAI / Anthropic / 讯飞 / Gemini）。 */
    CLOUD_LLM("云端"),

    /** 本地下载的 LLM（Qwen2.5-0.5B 等）。 */
    LOCAL_LLM("本地"),

    /** 内嵌 ONNX 嵌入模型 + 元数据召回（离线兜底）。 */
    ONNX_EMBEDDING("离线"),

    /** 模板/规则降级（无 AI 可用时的最末兜底，如季节/节日规则）。 */
    RULE_FALLBACK("规则")
}

/**
 * 路由请求参数。
 *
 * 与现有 `AIService.getRecommendations` 的 `AIRecommendationRequest` 对齐，
 * 但补充了 [taskType] 与 [mode] 两个路由决策维度。
 */
data class RecommendationRequest(
    /** 用户输入的自然语言需求（可空）。 */
    val userPrompt: String? = null,
    /** 期望返回的推荐数量。 */
    val limit: Int = 10,
    /** 推荐场景模式（每日 / 相似 / 电台）。 */
    val mode: RecommendationMode = RecommendationMode.DAILY,
    /** 任务类型，影响路由决策。 */
    val taskType: TaskType = TaskType.RECOMMENDATION_GENERATION,
    /** 是否允许使用移动数据（云端路径）。false 时仅 Wi-Fi 下走云端。 */
    val allowMeteredNetwork: Boolean = true,
    /** 是否允许下载额外的本地 LLM（若用户偏好端侧但 LLM 未下载，是否触发下载提示）。 */
    val allowDownloadPrompt: Boolean = false
)

/**
 * 任务类型。决定路由到嵌入 / 本地 LLM / 云端 LLM。
 */
enum class TaskType {
    /** 推荐生成：需 LLM 产出歌单 + 理由。优先云端 → 本地 LLM → ONNX+模板。 */
    RECOMMENDATION_GENERATION,

    /** 语义匹配：将用户描述与曲库做向量相似度召回。优先 ONNX 嵌入。 */
    SEMANTIC_MATCH,

    /** 简单相似度：同歌手 / 同专辑 / 同流派。纯元数据，零 AI 调用。 */
    SIMPLE_SIMILARITY,

    /** 歌单文案润色：对已有歌单生成介绍文本。优先云端 → 本地 LLM。 */
    PLAYLIST_COPYWRITING
}

/**
 * 用户偏好（设置页可调）。
 */
enum class UserPreference(val displayName: String, val description: String) {
    /** 快速：优先云端 API，体验最佳，消耗流量。 */
    FAST("快速", "云端优先，最佳体验，消耗流量"),

    /** 省流量：优先端侧（ONNX + 本地 LLM），云端仅作降级。 */
    DATA_SAVER("省流量", "端侧优先，云端仅降级，节省流量"),

    /** 最佳体验：云端 → 本地 LLM → ONNX 依次尝试，质量最高。 */
    BEST_QUALITY("最佳体验", "云端 → 本地 → 嵌入，依次尝试")
}
