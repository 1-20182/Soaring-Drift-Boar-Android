package com.melodyflow.app.ai

/**
 * AI 模型清单与元数据（v3.0）。
 *
 * 集中描述所有可用端侧模型的静态信息：唯一 ID、显示名、文件大小、下载 URL、
 * SHA256 校验值、所需最低 RAM / ABI 等。供 [ModelManager] 与 [ModelDownloadManager]
 * 做选型、展示、校验、空间预估。
 *
 * **约束**：
 * - 嵌入模型（[isEmbedded] = true）打包进 APK 的 assets/，无需下载，sizeBytes 为资产大小。
 * - LLM 模型（[isEmbedded] = false）按需下载至 `/sdcard/MelodyFlow/models/`。
 * - SHA256 用于下载完成后完整性校验；MLC-LLM 模型为 GGUF 单文件。
 * - 添加新模型时务必同步更新 [MODELS] 与架构设计文档 §2.2 表格。
 */
data class ModelMetadata(
    /** 全局唯一模型 ID，如 "qwen2.5-0.5b-instruct-q4_k_m"。 */
    val id: String,
    /** 用户可读显示名，如 "Qwen2.5-0.5B（中文优化）"。 */
    val displayName: String,
    /** 模型类别：嵌入 / LLM。 */
    val category: ModelCategory,
    /** 模型文件字节数（量化后）。用于下载进度、空间预估。 */
    val sizeBytes: Long,
    /** 是否内嵌于 APK（true = 启动即用，false = 需下载）。 */
    val isEmbedded: Boolean,
    /** 模型文件在 HuggingFace / 自建 CDN 的下载 URL；内嵌模型为 null。 */
    val downloadUrl: String?,
    /** 模型文件 SHA256（小写十六进制串）；用于下载后校验。内嵌模型为 null。 */
    val sha256: String?,
    /** 所需最低设备 RAM（MB）。用于下载前预检，避免低配机盲目下载大模型。 */
    val requiredRamMb: Int,
    /** 所需最低上下文 token 数（用于展示与排序）。 */
    val contextLength: Int,
    /** 嵌入向量维度（仅 [ModelCategory.EMBEDDING] 有效，LLM 为 0）。 */
    val embeddingDim: Int,
    /** 模型量化方式描述，如 "INT8"、"Q4_K_M"、"FP16"。 */
    val quantization: String,
    /** 模型简介（中文，面向用户展示）。 */
    val description: String,
    /** 支持的 ABI 列表（如 arm64-v8a / armeabi-v7a）；null 表示不限。 */
    val supportedAbis: List<String>?
)

/** 模型类别。 */
enum class ModelCategory {
    /** 嵌入模型，用于向量化与语义匹配。 */
    EMBEDDING,

    /** 大语言模型，用于文本生成。 */
    LLM
}

/**
 * 端侧 AI 模型清单（只读）。
 *
 * 阶段 3 实施时若新增模型，仅需在此 object 增条目，无需改动 [ModelManager] / [ModelDownloadManager]。
 *
 * 数值依据 2026-06 调研结论（见架构设计文档 §2）：
 * - BGE-small-zh-v1.5 INT8 量化后 ~30MB，512 维，512 上下文。
 * - Qwen2.5-0.5B-Instruct Q4_K_M ~470MB，32K 上下文，所需 RAM ~2GB。
 * - Qwen2.5-0.5B-Instruct Q8_0 ~630MB，质量更高，所需 RAM ~2.2GB。
 */
object ModelCatalog {

    /** 内嵌嵌入模型（开箱即用，唯一）。 */
    val EMBEDDING_BGE_SMALL_ZH = ModelMetadata(
        id = "bge-small-zh-v1.5-int8",
        displayName = "BGE-small-zh-v1.5（中文嵌入，内嵌）",
        category = ModelCategory.EMBEDDING,
        sizeBytes = 30L * 1024 * 1024,
        isEmbedded = true,
        downloadUrl = null,
        sha256 = null,
        requiredRamMb = 200,
        contextLength = 512,
        embeddingDim = 512,
        quantization = "INT8",
        description = "百川 BGE 中文嵌入模型，INT8 量化，APK 内嵌，启动即用。" +
            "用于歌名/歌手/描述的向量化与语义匹配。",
        supportedAbis = listOf("arm64-v8a", "armeabi-v7a", "x86_64")
    )

    /** 主推 LLM（默认下载项）。 */
    val LLM_QWEN_0_5B_Q4 = ModelMetadata(
        id = "qwen2.5-0.5b-instruct-q4_k_m",
        displayName = "Qwen2.5-0.5B-Instruct（Q4_K_M，推荐）",
        category = ModelCategory.LLM,
        sizeBytes = 470L * 1024 * 1024,
        isEmbedded = false,
        downloadUrl = "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/qwen2.5-0.5b-instruct-q4_k_m.gguf",
        sha256 = "PLACEHOLDER_FILL_AT_RELEASE",
        requiredRamMb = 2048,
        contextLength = 32768,
        embeddingDim = 0,
        quantization = "Q4_K_M",
        description = "阿里通义 Qwen2.5-0.5B 指令微调模型，Q4_K_M 量化，" +
            "中英双语强，支持 JSON 结构化输出，适合离线推荐生成。",
        supportedAbis = listOf("arm64-v8a")
    )

    /** 高质量 LLM（可选下载项）。 */
    val LLM_QWEN_0_5B_Q8 = ModelMetadata(
        id = "qwen2.5-0.5b-instruct-q8_0",
        displayName = "Qwen2.5-0.5B-Instruct（Q8_0，高质量）",
        category = ModelCategory.LLM,
        sizeBytes = 630L * 1024 * 1024,
        isEmbedded = false,
        downloadUrl = "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/qwen2.5-0.5b-instruct-q8_0.gguf",
        sha256 = "PLACEHOLDER_FILL_AT_RELEASE",
        requiredRamMb = 2200,
        contextLength = 32768,
        embeddingDim = 0,
        quantization = "Q8_0",
        description = "Qwen2.5-0.5B Q8_0 高精度量化，质量更优但体积更大，" +
            "适合 RAM ≥ 6GB 的中高端设备。",
        supportedAbis = listOf("arm64-v8a")
    )

    /** 全量清单。 */
    val all: List<ModelMetadata> = listOf(
        EMBEDDING_BGE_SMALL_ZH,
        LLM_QWEN_0_5B_Q4,
        LLM_QWEN_0_5B_Q8
    )

    /** 内嵌模型清单（无需下载）。 */
    val embedded: List<ModelMetadata> = all.filter { it.isEmbedded }

    /** 可下载模型清单（用户按需下载）。 */
    val downloadable: List<ModelMetadata> = all.filter { !it.isEmbedded }

    /** 按 ID 查找。 */
    fun byId(id: String): ModelMetadata? = all.firstOrNull { it.id == id }

    /** 默认 LLM（用户首次进入下载页时的预选项）。 */
    val defaultLlm: ModelMetadata = LLM_QWEN_0_5B_Q4

    /** 唯一内嵌嵌入模型。 */
    val defaultEmbedding: ModelMetadata = EMBEDDING_BGE_SMALL_ZH
}
