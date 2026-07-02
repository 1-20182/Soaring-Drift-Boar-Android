package com.melodyflow.app.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ponytail: 非平凡逻辑的最小自检。
 *
 * 不测 Android/OkHttp 相关代码（成本远超价值，依赖 Context 与网络）。
 * 只测 ModelCatalog 的契约不变量——SimpleModelDownloadManager 依赖这些不变量
 * 决定哪些模型可下载 / 该恢复成什么状态。契约破了，下载流程就静默错乱。
 */
class ModelCatalogTest {

    @Test
    fun `embedded models have no downloadUrl and isEmbedded true`() {
        ModelCatalog.embedded.forEach { meta ->
            assertTrue("内嵌模型 ${meta.id} 必须 isEmbedded=true", meta.isEmbedded)
            assertNull(
                "内嵌模型 ${meta.id} 不应有 downloadUrl",
                meta.downloadUrl
            )
            assertNull(
                "内嵌模型 ${meta.id} 不应有 sha256",
                meta.sha256
            )
        }
    }

    @Test
    fun `downloadable models have downloadUrl and non-zero size`() {
        ModelCatalog.downloadable.forEach { meta ->
            assertFalse("可下载模型 ${meta.id} 不能 isEmbedded", meta.isEmbedded)
            assertNotNull(
                "可下载模型 ${meta.id} 必须有 downloadUrl",
                meta.downloadUrl
            )
            assertTrue(
                "可下载模型 ${meta.id} sizeBytes 必须 > 0",
                meta.sizeBytes > 0
            )
            assertTrue(
                "可下载模型 ${meta.id} requiredRamMb 必须 > 0",
                meta.requiredRamMb > 0
            )
        }
    }

    @Test
    fun `byId returns matching metadata or null`() {
        val expected = ModelCatalog.LLM_QWEN_0_5B_Q4
        assertEquals(expected, ModelCatalog.byId(expected.id))
        assertNull(ModelCatalog.byId("non-existent-model-id"))
    }

    @Test
    fun `defaultLlm is in downloadable list`() {
        assertTrue(
            "defaultLlm 必须在 downloadable 列表里",
            ModelCatalog.downloadable.any { it.id == ModelCatalog.defaultLlm.id }
        )
    }

    @Test
    fun `defaultEmbedding is in embedded list`() {
        assertTrue(
            "defaultEmbedding 必须在 embedded 列表里",
            ModelCatalog.embedded.any { it.id == ModelCatalog.defaultEmbedding.id }
        )
    }
}
