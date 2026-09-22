package com.melodyflow.app.ui.view

import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

/**
 * CoverRingView.computeBands 的频段分离自检：
 * 440Hz（低频）正弦 argmax 须落在低段，12kHz（高频）须落在高段，且二者显著分离。
 */
class CoverRingBandsTest {

    private fun sine(freqHz: Double, sr: Int = 44100, n: Int = 2048): ShortArray {
        return ShortArray(n) { (sin(2.0 * PI * freqHz * it / sr) * 12000).toInt().toShort() }
    }

    private fun argmax(v: FloatArray): Int {
        var bi = 0
        var bm = v[0]
        for (i in 1 until v.size) if (v[i] > bm) { bm = v[i]; bi = i }
        return bi
    }

    @Test
    fun lowTonePeaksLowBand_highTonePeaksHighBand() {
        val low = argmax(CoverRingView.computeBands(sine(440.0), 40))
        val high = argmax(CoverRingView.computeBands(sine(12000.0), 40))
        assertTrue("440Hz should peak in low band, got band $low", low < 15)
        assertTrue("12kHz should peak in high band, got band $high", high > 30)
        assertTrue("bands must be separated (low=$low high=$high)", high - low > 15)
    }

    @Test
    fun emptyInputIsSilent() {
        val v = CoverRingView.computeBands(ShortArray(0), 40)
        assertTrue(v.all { it == 0f })
    }
}