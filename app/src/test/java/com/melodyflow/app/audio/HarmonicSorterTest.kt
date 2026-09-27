package com.melodyflow.app.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** HarmonicSorter 单测：Camelot 兼容规则 + 排序行为（PRD FEAT-E 验收）。 */
class HarmonicSorterTest {

    @Test fun `same code is green`() {
        assertEquals(HarmonicSorter.Compat.GREEN, HarmonicSorter.compat("8A", "8A"))
        assertEquals(HarmonicSorter.Compat.GREEN, HarmonicSorter.compat("8a", "8A"))
    }

    @Test fun `adjacent fifths same letter is green`() {
        assertEquals(HarmonicSorter.Compat.GREEN, HarmonicSorter.compat("8A", "7A"))
        assertEquals(HarmonicSorter.Compat.GREEN, HarmonicSorter.compat("8A", "9A"))
        // 轮盘回绕：1A ↔ 12A
        assertEquals(HarmonicSorter.Compat.GREEN, HarmonicSorter.compat("1A", "12A"))
    }

    @Test fun `same number different letter is yellow`() {
        assertEquals(HarmonicSorter.Compat.YELLOW, HarmonicSorter.compat("8A", "8B"))
    }

    @Test fun `far keys are red`() {
        assertEquals(HarmonicSorter.Compat.RED, HarmonicSorter.compat("8A", "3B"))
        assertEquals(HarmonicSorter.Compat.RED, HarmonicSorter.compat("8A", null))
        assertEquals(HarmonicSorter.Compat.RED, HarmonicSorter.compat(null, null))
        assertEquals(HarmonicSorter.Compat.RED, HarmonicSorter.compat("garbage", "8A"))
    }

    @Test fun `sort keeps compatible adjacency`() {
        val tracks = listOf(
            HarmonicSorter.Track("a", 128, "8A"),
            HarmonicSorter.Track("b", 126, "9A"),   // a±1 → green
            HarmonicSorter.Track("c", 130, "3B"),   // 远 → red
            HarmonicSorter.Track("d", 127, "8B")    // a 相对大小调 → yellow
        )
        val order = HarmonicSorter.sortOrder(tracks)
        assertEquals(setOf("a", "b", "c", "d"), order.toSet())
        // 从 8A 出发：紧邻两个应是兼容的（b/d 任意顺序），红色 c 必然最后
        assertEquals("c", order.last())
        val k = tracks.associate { it.id to it.key }
        val adj = HarmonicSorter.compat(k[order[0]], k[order[1]])
        assertTrue("first hop should be compatible, was $adj", adj != HarmonicSorter.Compat.RED)
    }

    @Test fun `short list unchanged`() {
        assertEquals(listOf("x"), HarmonicSorter.sortOrder(listOf(HarmonicSorter.Track("x", 120, null))))
        assertEquals(2, HarmonicSorter.sortOrder(listOf(
            HarmonicSorter.Track("x", 120, "8A"),
            HarmonicSorter.Track("y", 122, "9A")
        )).size)
    }
}
