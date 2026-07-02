package com.melodyflow.app.ui.view

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.sin

/**
 * ponytail: GalaxySurfaceView 粒子选色/半径/rand 纯函数的最小可跑校验。
 * 不测 Canvas runtime，只测纯函数契约。
 */
class GalaxyMathTest {

    @Test
    fun `highlight when twinkle above threshold`() {
        assertEquals(0xFFFFF0B8.toInt(), GalaxySurfaceView.pickParticleColor(0.8f, 0xFF6750A4.toInt()))
    }

    @Test
    fun `tint when twinkle below threshold`() {
        assertEquals(0xFF6750A4.toInt(), GalaxySurfaceView.pickParticleColor(0.5f, 0xFF6750A4.toInt()))
    }

    @Test
    fun `radius clamped to minimum`() {
        assertTrue(GalaxySurfaceView.particleRadius(0.1f, 0f) >= 0.7f)
    }

    @Test
    fun `radius scales with twinkle`() {
        assertTrue(GalaxySurfaceView.particleRadius(2f, 1f) > GalaxySurfaceView.particleRadius(2f, 0f))
    }

    @Test
    fun `rand matches original JS formula`() {
        val seed = 1.0
        val expected = abs(sin(seed * 3187.917) * 43758.5453) % 1.0
        assertEquals(expected, GalaxySurfaceView.rand(seed), 0.0)
    }

    @Test
    fun `rand in range 0 to 1 for 100 seeds`() {
        for (seed in 1..100) {
            val v = GalaxySurfaceView.rand(seed.toDouble())
            assertTrue("seed=$seed v=$v out of range", v in 0.0..<1.0)
        }
    }

    @Test
    fun `rand differs from GLSL hash`() {
        val glslHash = sin(1.0 * 12.9898) * 43758.5453
        val glslHashFract = glslHash - floor(glslHash)
        assertNotEquals(glslHashFract, GalaxySurfaceView.rand(1.0), 0.001)
    }
}
