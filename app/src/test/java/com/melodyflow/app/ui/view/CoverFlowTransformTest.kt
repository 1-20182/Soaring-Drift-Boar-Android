package com.melodyflow.app.ui.view

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ponytail: cover-flow 变换纯函数自检 — 抓符号错与对称性破坏（非平凡逻辑留一个可运行 check）。
 */
class CoverFlowTransformTest {

    @Test
    fun center_isUprightFullSize() {
        val (rot, scale, alpha) = coverFlowTransform(0f)
        assertEquals(0f, rot, 1e-4f)
        assertEquals(1f, scale, 1e-4f)
        assertEquals(1f, alpha, 1e-4f)
    }

    @Test
    fun sides_areSymmetricFan() {
        val (rotPos, _, _) = coverFlowTransform(1f)
        val (rotNeg, _, _) = coverFlowTransform(-1f)
        assertEquals(rotPos, -rotNeg, 1e-4f)
        assertEquals(35f, kotlin.math.abs(rotPos), 1e-4f)
    }

    @Test
    fun scaleDecreases_monotonicallyAwayFromCenter() {
        val s0 = coverFlowTransform(0f).second
        val sHalf = coverFlowTransform(0.5f).second
        val s1 = coverFlowTransform(1f).second
        assertTrue("s0=$s0 should be > sHalf=$sHalf", s0 > sHalf)
        assertTrue("sHalf=$sHalf should be > s1=$s1", sHalf > s1)
    }

    @Test
    fun alphaDecreases_awayFromCenter() {
        val a0 = coverFlowTransform(0f).third
        val a1 = coverFlowTransform(1f).third
        assertTrue("a0=$a0 should be > a1=$a1", a0 > a1)
    }

    @Test
    fun clampsBeyondOne() {
        val t2 = coverFlowTransform(2f)
        val t1 = coverFlowTransform(1f)
        assertEquals(t1.first, t2.first, 1e-4f)
        assertEquals(t1.second, t2.second, 1e-4f)
    }
}
