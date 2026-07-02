package com.melodyflow.app.ai

import kotlinx.coroutines.flow.Flow

/**
 * 端侧大语言模型接口（v3.0）。
 *
 * **职责**：在设备本地完成文本生成任务，用于离线场景下的推荐理由生成、
 * 歌单文案撰写、JSON 结构化输出（与现有 `AIService` 对齐）等。
 *
 * **实现要求**：
 * - 默认实现基于 MLC-LLM Android（Kotlin SDK），模型文件按需下载至
 *   `/sdcard/MelodyFlow/models/`，不在 APK 内嵌。
 * - 推理必须在后台线程执行；首次加载需 1–5 秒（mmap 权重 + KV cache 预热）。
 * - 流式接口 [streamGenerate] 必须支持背压，每个 token / token 组合作为一个 Flow emit。
 * - 实现应支持取消（Coroutine cancellation），取消时立即停止生成并释放资源。
 * - 生成失败（OOM / 模型损坏 / 上下文超限）应抛出 [LLMInferenceException]。
 *
 * **参考选型**（详见架构设计文档 §2.2）：
 * - 主选：Qwen2.5-0.5B-Instruct（Q4_K_M，~470MB，32K 上下文，~14 tok/s @ 中端机）
 * - 备选：Qwen2.5-1.5B-Instruct（Q4，~1.0GB，更高精度但更慢）
 *
 * **不写实现**：本文件仅定义接口契约，实现类在阶段 3 由 `MlcLlmModel` 提供。
 */
interface LLMModel {

    /**
     * 一次性生成（阻塞至全部 token 完成）。
     *
     * @param prompt 完整提示词（含 system / user 等结构由调用方组装）。
     * @param maxTokens 生成上限 token 数，默认 512；超过则截断。
     * @param temperature 采样温度 [0.0, 2.0]；0 表示贪心解码，建议推荐场景用 0.3–0.7。
     * @return 完整生成文本（不含 prompt）。
     */
    suspend fun generate(
        prompt: String,
        maxTokens: Int = 512,
        temperature: Float = 0.7f
    ): String

    /**
     * 流式生成：每生成一个 token 组合（实现可选择按 token 或按词）emit 一次。
     *
     * 调用方应在协程中 collect 此 Flow，并在用户取消时通过取消协程停止生成。
     *
     * @param prompt 完整提示词。
     * @param maxTokens 生成上限 token 数。
     * @param temperature 采样温度。
     * @return 自首次响应起逐段 emit 的文本流；Flow 结束即代表生成完成。
     */
    fun streamGenerate(
        prompt: String,
        maxTokens: Int = 512,
        temperature: Float = 0.7f
    ): Flow<String>

    /** 模型唯一标识，如 "qwen2.5-0.5b-instruct-q4_k_m"。 */
    fun getModelName(): String

    /** 模型最大上下文 token 数（含 prompt + 生成）。Qwen2.5-0.5B 为 32768。 */
    fun getContextLength(): Int

    /**
     * 模型是否已完成加载、可立即推理。
     * 加载中或加载失败返回 false；调用方应据此决定是否走降级路径。
     */
    fun isReady(): Boolean

    /**
     * 估算当前已使用的上下文 token 数（prompt + 已生成）。
     * 用于调用方判断是否接近 [getContextLength] 上限，决定是否截断历史。
     */
    fun estimateUsedTokens(): Int
}

/**
 * LLM 推理异常基类。所有实现自定义异常应继承此类。
 */
open class LLMInferenceException(
    message: String,
    cause: Throwable? = null
) : Exception(message, cause)

/** 模型文件损坏或 SHA256 校验失败。 */
class LLMModelCorruptedException(modelId: String) :
    LLMInferenceException("Model $modelId corrupted or SHA256 mismatch")

/** 上下文超限。 */
class LLMContextOverflowException(used: Int, max: Int) :
    LLMInferenceException("Context overflow: used=$used, max=$max")

/** 内存不足（OOM），常见于低 RAM 设备加载过大模型。 */
class LLMMemoryException(modelId: String, requiredMb: Int) :
    LLMInferenceException("OOM loading $modelId, required ${requiredMb}MB")
