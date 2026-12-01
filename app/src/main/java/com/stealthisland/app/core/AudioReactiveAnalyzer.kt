package com.stealthisland.app.core

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/** Pure signal processing for the small, local-only audio visualizer. */
internal object AudioReactiveAnalyzer {
    const val BAND_COUNT = 7
    const val WAVEFORM_SAMPLE_COUNT = 36

    /**
     * Convert Android Visualizer's interleaved 8-bit complex FFT into seven logarithmic bands.
     * The output is intentionally high-gain, but clamped to avoid uncontrolled spikes.
     */
    fun fftBands(fft: ByteArray, samplingRateMilliHz: Int): FloatArray {
        if (fft.size < 16 || samplingRateMilliHz <= 0) return FloatArray(BAND_COUNT)

        val sampleRateHz = samplingRateMilliHz / 1_000f
        val binHz = sampleRateHz / fft.size.toFloat()
        val maxHz = min(14_000f, sampleRateHz / 2f).coerceAtLeast(80f)
        val minHz = min(38f, maxHz / 8f).coerceAtLeast(18f)
        val logRange = ln(maxHz / minHz)
        val output = FloatArray(BAND_COUNT)
        val bins = fft.size / 2

        for (band in 0 until BAND_COUNT) {
            val lowHz = minHz * kotlin.math.exp(logRange * band / BAND_COUNT)
            val highHz = minHz * kotlin.math.exp(logRange * (band + 1) / BAND_COUNT)
            val firstBin = max(1, ceil(lowHz / binHz).toInt())
            val lastBin = min(bins - 1, floor(highHz / binHz).toInt())
            if (lastBin < firstBin) continue

            var peak = 0f
            var energy = 0f
            var count = 0
            for (bin in firstBin..lastBin) {
                val real = fft[bin * 2].toInt().toFloat()
                val imaginary = fft[bin * 2 + 1].toInt().toFloat()
                val magnitude = hypot(real, imaginary)
                peak = max(peak, magnitude)
                energy += magnitude * magnitude
                count++
            }

            if (count > 0) {
                val rms = sqrt(energy / count)
                val sensitiveMagnitude = max(peak * 0.78f, rms * 1.20f)
                output[band] = amplify(sensitiveMagnitude, floor = 1.4f, divisor = 23f)
            }
        }
        return output
    }

    /** Reduce a waveform buffer into a compact time-domain envelope for the progress rail. */
    fun waveformEnvelope(waveform: ByteArray): FloatArray {
        if (waveform.isEmpty()) return FloatArray(WAVEFORM_SAMPLE_COUNT)

        val output = FloatArray(WAVEFORM_SAMPLE_COUNT)
        for (segment in 0 until WAVEFORM_SAMPLE_COUNT) {
            val start = segment * waveform.size / WAVEFORM_SAMPLE_COUNT
            val end = max(start + 1, (segment + 1) * waveform.size / WAVEFORM_SAMPLE_COUNT)
                .coerceAtMost(waveform.size)
            var peak = 0f
            var energy = 0f
            var count = 0
            for (index in start until end) {
                val sample = (waveform[index].toInt() and 0xFF) - 128
                val amplitude = kotlin.math.abs(sample).toFloat()
                peak = max(peak, amplitude)
                energy += amplitude * amplitude
                count++
            }
            if (count > 0) {
                val rms = sqrt(energy / count)
                val sensitiveAmplitude = max(peak * 0.58f, rms * 1.18f)
                output[segment] = amplify(sensitiveAmplitude, floor = 1.1f, divisor = 19f)
            }
        }
        return output
    }

    /** Time-based attack/release smoothing; fast attack keeps quiet transients visible. */
    fun smooth(previous: FloatArray, target: FloatArray, deltaMs: Long): FloatArray {
        val count = min(previous.size, target.size)
        val output = FloatArray(target.size)
        val elapsed = deltaMs.coerceIn(1L, 120L).toFloat()
        for (index in 0 until count) {
            val old = previous[index].coerceIn(0f, 1f)
            val next = target[index].coerceIn(0f, 1f)
            val timeConstant = if (next > old) 26f else 138f
            val alpha = 1f - kotlin.math.exp(-elapsed / timeConstant)
            output[index] = (old + (next - old) * alpha).coerceIn(0f, 1f)
        }
        for (index in count until target.size) output[index] = target[index].coerceIn(0f, 1f)
        return output
    }

    private fun amplify(value: Float, floor: Float, divisor: Float): Float {
        val aboveFloor = ((value - floor) / divisor).coerceAtLeast(0f)
        return (aboveFloor.pow(0.62f) * 1.28f).coerceIn(0f, 1f)
    }
}
