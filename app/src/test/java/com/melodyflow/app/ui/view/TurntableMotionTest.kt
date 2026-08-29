package com.melodyflow.app.ui.view

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * TurntableMotion 状态机单测（移植自 Codex 版，包路径适配本项目）。
 */
class TurntableMotionTest {
    @Test
    fun `starts spinning when playback starts`() {
        val state = TurntableMotion.next(
            wasPlaying = false,
            isPlaying = true,
            trackChanged = false,
        )

        assertEquals(TurntablePhase.SPINNING, state.phase)
        assertTrue(state.animatePlatter)
    }

    @Test
    fun `decelerates instead of stopping abruptly when playback pauses`() {
        val state = TurntableMotion.next(
            wasPlaying = true,
            isPlaying = false,
            trackChanged = false,
        )

        assertEquals(TurntablePhase.DECELERATING, state.phase)
        assertTrue(state.animatePlatter)
    }

    @Test
    fun `crossfades the sleeve when the track changes`() {
        val state = TurntableMotion.next(
            wasPlaying = true,
            isPlaying = true,
            trackChanged = true,
        )

        assertEquals(TurntablePhase.CHANGING_TRACK, state.phase)
        assertTrue(state.animateTrackTransition)
    }

    @Test
    fun `reduced motion keeps state but suppresses decorative movement`() {
        val state = TurntableMotion.next(
            wasPlaying = false,
            isPlaying = true,
            trackChanged = false,
            reduceMotion = true,
        )

        assertEquals(TurntablePhase.SPINNING, state.phase)
        assertFalse(state.animatePlatter)
        assertFalse(state.animateTrackTransition)
    }

    @Test
    fun `remains idle when no track transition or playback is active`() {
        val state = TurntableMotion.next(
            wasPlaying = false,
            isPlaying = false,
            trackChanged = false,
        )

        assertEquals(TurntablePhase.IDLE, state.phase)
        assertFalse(state.animatePlatter)
        assertFalse(state.animateTrackTransition)
    }

    @Test
    fun `pcm pulse is restrained and clamped`() {
        assertEquals(1f, TurntableMotion.vinylPulseScale(-1f, false))
        assertEquals(1.012f, TurntableMotion.vinylPulseScale(1f, false), 0.0001f)
        assertEquals(1.012f, TurntableMotion.vinylPulseScale(4f, false), 0.0001f)
    }

    @Test
    fun `reduced motion disables pcm pulse`() {
        assertEquals(1f, TurntableMotion.vinylPulseScale(1f, true))
    }
}
