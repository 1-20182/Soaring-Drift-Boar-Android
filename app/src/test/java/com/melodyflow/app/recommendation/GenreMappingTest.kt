package com.melodyflow.app.recommendation

import org.junit.Assert.*
import org.junit.Test

/**
 * GenreMapping 单测：验证 inferGenre 三分支（精确歌手匹配 → 全量关键词扫描 → null）
 * + getGenresForEventType 兜底默认。
 *
 * 纯 JVM，无 mock，无 Android 依赖。GenreMapping 是 BehaviorReRanker / SimilarityEngine
 * 的共用依赖，inferGenre 逻辑分支多，独立覆盖价值高。
 */
class GenreMappingTest {

    @Test
    fun inferGenre_exactArtistMatch_returnsFirstGenre() {
        // "周杰伦" 在 artistKeywordToGenre 精确匹配，首个风格为「流行」
        assertEquals("流行", GenreMapping.inferGenre("周杰伦", null))
    }

    @Test
    fun inferGenre_keywordScan_returnsMatchingGenre() {
        // 无精确歌手匹配，全量扫描命中「钢琴曲」关键词
        assertEquals("钢琴曲", GenreMapping.inferGenre(null, "钢琴曲集"))
    }

    @Test
    fun inferGenre_noMatch_returnsNull() {
        assertNull(GenreMapping.inferGenre("未知歌手XYZ", "未知专辑ABC"))
    }

    @Test
    fun getGenresForEventType_unknown_returnsCustomDefault() {
        assertEquals(listOf("流行", "推荐"), GenreMapping.getGenresForEventType("unknown"))
    }
}
