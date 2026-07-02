package com.melodyflow.app.ai

/**
 * 端侧语义嵌入模型接口（v3.0）。
 *
 * **职责**：将文本（歌名 / 歌手 / 专辑 / 用户描述）映射为定长稠密向量，
 * 用于相似度计算、语义匹配、向量化召回等任务。
 *
 * **实现要求**：
 * - 基于 ONNX Runtime Android，模型文件内嵌于 APK（assets/），启动即用、无需下载。
 * - 推理必须在后台线程（IO / 自建 Dispatcher）执行，禁止阻塞主线程。
 * - 线程安全：同一实例可被多协程并发调用，实现内部需自行加锁或复用 session。
 * - 批量接口 [embedBatch] 应尽量复用 ONNX batch 维度，减少 tokenize/inference 次数。
 *
 * **参考选型**（详见架构设计文档 §2.1）：
 * - BGE-small-zh-v1.5（INT8 量化，~30MB，512 维）
 * - 备选：m3e-small / GTE-small-zh
 *
 * **不写实现**：本文件仅定义接口契约，实现类在阶段 3 由 `OnnxEmbeddingModel` 提供。
 */
interface EmbeddingModel {

    /**
     * 对单条文本计算嵌入向量。
     *
     * @param text 待嵌入文本（歌名、歌手、用户自然语言描述等），不可为空字符串。
     * @return 定长浮点向量，维度由 [getDimension] 给出；归一化到单位球面（L2 norm = 1）。
     *         若文本为空或 tokenize 失败，返回全零向量（维度正确）。
     */
    suspend fun embed(text: String): FloatArray

    /**
     * 批量计算嵌入向量。实现应优先使用 ONNX batch 推理以降低单条平均延迟。
     *
     * @param texts 文本列表，长度建议 ≤ 32（受移动端内存与 ONNX batch 上限约束）。
     * @return 与输入等长、同序的向量列表；每条向量语义同 [embed]。
     *         若 texts 为空，返回空列表。
     */
    suspend fun embedBatch(texts: List<String>): List<FloatArray>

    /**
     * 嵌入向量维度。用于下游构建 ANN 索引、余弦相似度矩阵等。
     * 例如 BGE-small-zh-v1.5 返回 512。
     */
    fun getDimension(): Int

    /**
     * 模型唯一标识，用于日志、缓存 key、模型清单匹配。
     * 例如 "bge-small-zh-v1.5-int8"。
     */
    fun getModelName(): String

    /**
     * 模型上下文 token 上限。超过此长度的输入需由实现自行截断。
     * BGE-small-zh-v1.5 为 512。
     */
    fun getMaxTokenLength(): Int
}
