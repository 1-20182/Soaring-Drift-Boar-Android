package com.melodyflow.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * 钉死网易云官方 `v3/song/detail` 的 `c` 参数格式。
 *
 * 回归背景（2026-10-28）：这里曾经传**裸 id 数组** `[123,456]`，官方一律回
 * `{"msg":"参数错误!","code":400}`（curl 实测），导致「按 id 批量补封面」
 * （covers()）与 enrichAlbumData 长期 100% 空转 —— 列表封面补不上、或几十秒才来几张。
 * 正确格式是**对象数组** `[{"id":123},{"id":456}]`。
 */
class NeteaseDetailParamTest {

    @Test
    fun `builds object array, not bare id array`() {
        val param = MusicRepository.officialDetailIdsParam(listOf("123", "456"))
        assertEquals("[{\"id\":123},{\"id\":456}]", param)
        // 旧实现是 [123,456]，官方回 400 —— 这条断言专门防回归
        assertNotEquals("[123,456]", param)
    }

    @Test
    fun `single id`() {
        assertEquals("[{\"id\":7}]", MusicRepository.officialDetailIdsParam(listOf("7")))
    }

    @Test
    fun `empty list is empty array`() {
        assertEquals("[]", MusicRepository.officialDetailIdsParam(emptyList()))
    }
}
