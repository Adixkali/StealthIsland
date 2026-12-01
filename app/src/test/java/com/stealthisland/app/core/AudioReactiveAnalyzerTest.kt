package com.stealthisland.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioReactiveAnalyzerTest {
    @Test
    fun silentWaveformProducesNoBars() {
        val silence = ByteArray(1_024) { 128.toByte() }
        val envelope = AudioReactiveAnalyzer.waveformEnvelope(silence)

        assertEquals(AudioReactiveAnalyzer.WAVEFORM_SAMPLE_COUNT, envelope.size)
        assertTrue(envelope.all { it == 0f })
    }

    @Test
    fun quietWaveformIsAmplifiedIntoVisibleEnergy() {
        val quietSignal = ByteArray(1_024) { 134.toByte() }
        val envelope = AudioReactiveAnalyzer.waveformEnvelope(quietSignal)

        assertTrue(envelope.any { it > 0.2f })
        assertTrue(envelope.all { it in 0f..1f })
    }

    @Test
    fun fftProducesSevenBoundedFrequencyBands() {
        val fft = ByteArray(1_024)
        // Place a small complex magnitude in a mid-frequency bin.
        fft[42] = 12
        fft[43] = 8

        val bands = AudioReactiveAnalyzer.fftBands(fft, 48_000_000)

        assertEquals(AudioReactiveAnalyzer.BAND_COUNT, bands.size)
        assertTrue(bands.any { it > 0f })
        assertTrue(bands.all { it in 0f..1f })
    }

    @Test
    fun attackIsFasterThanRelease() {
        val attack = AudioReactiveAnalyzer.smooth(
            previous = floatArrayOf(0f),
            target = floatArrayOf(1f),
            deltaMs = 25L
        ).single()
        val release = AudioReactiveAnalyzer.smooth(
            previous = floatArrayOf(1f),
            target = floatArrayOf(0f),
            deltaMs = 25L
        ).single()

        assertTrue("Attack should rise rapidly", attack > 0.6f)
        assertTrue("Release should decay more slowly", release > 0.7f)
    }

    @Test
    fun fftSilenceRemainsSilent() {
        val bands = AudioReactiveAnalyzer.fftBands(ByteArray(1_024), 48_000_000)
        assertTrue(bands.all { it == 0f })
    }
}
