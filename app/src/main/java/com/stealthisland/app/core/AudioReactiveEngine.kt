package com.stealthisland.app.core

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.audiofx.Visualizer
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Optional, on-device output-mix visualizer. It never opens a microphone recorder and never stores
 * or transmits audio. Android still requires RECORD_AUDIO for Visualizer, including session 0.
 */
object AudioReactiveEngine {
    private const val PREFS_NAME = "stealth_island_preferences"
    private const val KEY_AUDIO_REACTIVE_ENABLED = "audio_reactive_enabled"
    private const val MAX_CAPTURE_SIZE = 1_024
    private const val PREFERRED_CAPTURE_RATE_MILLIHZ = 60_000
    private const val TAG = "StealthIslandAudio"

    private val mainHandler = Handler(Looper.getMainLooper())
    private val lock = Any()
    private val publishPending = AtomicBoolean(false)

    @Volatile private var appContext: Context? = null
    @Volatile private var enabled = false
    @Volatile private var overlayActive = false
    @Volatile private var screenOn = true
    @Volatile private var mediaPlaying = false

    private var visualizer: Visualizer? = null
    @Volatile private var generation = 0
    private var smoothedBands = FloatArray(AudioReactiveAnalyzer.BAND_COUNT)
    private var smoothedWaveform = FloatArray(AudioReactiveAnalyzer.WAVEFORM_SAMPLE_COUNT)
    @Volatile private var latestBands = smoothedBands
    @Volatile private var latestWaveform = smoothedWaveform
    private var lastUpdateNanos = 0L

    fun initialize(context: Context) {
        val applicationContext = context.applicationContext
        appContext = applicationContext
        enabled = applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_AUDIO_REACTIVE_ENABLED, false)
        reconcile()
    }

    fun isEnabled(): Boolean = enabled

    fun hasPermission(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    fun setEnabled(context: Context, value: Boolean) {
        val applicationContext = context.applicationContext
        appContext = applicationContext
        applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_AUDIO_REACTIVE_ENABLED, value)
            .apply()
        enabled = value
        reconcile()
    }

    fun onPermissionChanged(context: Context) {
        appContext = context.applicationContext
        reconcile()
    }

    fun setOverlayActive(active: Boolean) {
        overlayActive = active
        reconcile()
    }

    fun setScreenOn(isOn: Boolean) {
        screenOn = isOn
        reconcile()
    }

    fun onMediaChanged(isPlaying: Boolean) {
        mediaPlaying = isPlaying
        reconcile()
    }

    private fun reconcile() {
        val context = appContext ?: return
        val shouldRun = enabled && hasPermission(context) && overlayActive && screenOn && mediaPlaying
        synchronized(lock) {
            if (!shouldRun) {
                stopLocked()
                val status = when {
                    !enabled -> AudioReactiveStatus.OFF
                    !hasPermission(context) -> AudioReactiveStatus.PERMISSION_REQUIRED
                    !overlayActive -> AudioReactiveStatus.WAITING_FOR_ISLAND
                    !screenOn -> AudioReactiveStatus.PAUSED_FOR_SCREEN
                    else -> AudioReactiveStatus.WAITING_FOR_PLAYBACK
                }
                IslandEventBus.updateAudioReactiveStatus(status)
                return
            }
            if (visualizer != null) return
            startLocked()
        }
    }

    private fun startLocked() {
        if (appContext == null) return
        val callbackGeneration = ++generation
        var effect: Visualizer? = null
        try {
            val range = Visualizer.getCaptureSizeRange()
            val captureSize = chooseCaptureSize(range)
            val instance = Visualizer(0)
            effect = instance
            check(instance.setCaptureSize(captureSize) == Visualizer.SUCCESS) {
                "Visualizer rejected capture size $captureSize"
            }
            runCatching { instance.setScalingMode(Visualizer.SCALING_MODE_NORMALIZED) }

            val maxRate = Visualizer.getMaxCaptureRate().coerceAtLeast(1)
            val captureRate = minOf(maxRate, PREFERRED_CAPTURE_RATE_MILLIHZ)
            val listener = object : Visualizer.OnDataCaptureListener {
                override fun onWaveFormDataCapture(
                    visualizer: Visualizer?, waveform: ByteArray?, samplingRate: Int
                ) {
                    if (callbackGeneration != generation || waveform == null) return
                    val envelope = AudioReactiveAnalyzer.waveformEnvelope(waveform)
                    if (callbackGeneration != generation) return
                    latestWaveform = envelope
                    publishFrame(callbackGeneration)
                }

                override fun onFftDataCapture(
                    visualizer: Visualizer?, fft: ByteArray?, samplingRate: Int
                ) {
                    if (callbackGeneration != generation || fft == null) return
                    val bands = AudioReactiveAnalyzer.fftBands(fft, samplingRate)
                    if (callbackGeneration != generation) return
                    latestBands = bands
                    publishFrame(callbackGeneration)
                }
            }
            check(instance.setDataCaptureListener(listener, captureRate, true, true) == Visualizer.SUCCESS) {
                "Visualizer data callback could not be registered"
            }
            check(instance.setEnabled(true) == Visualizer.SUCCESS) {
                "Output-mix Visualizer could not be enabled"
            }
            visualizer = instance
            lastUpdateNanos = System.nanoTime()
            IslandEventBus.updateAudioReactiveStatus(AudioReactiveStatus.ACTIVE)
            Log.i(TAG, "Output-mix Visualizer active; captureSize=$captureSize rate=$captureRate")
        } catch (error: Exception) {
            visualizer = null
            runCatching { effect?.setDataCaptureListener(null, 0, false, false) }
            runCatching { effect?.setEnabled(false) }
            runCatching { effect?.release() }
            resetSignal()
            IslandEventBus.updateAudioReactiveStatus(AudioReactiveStatus.UNAVAILABLE)
            Log.w(TAG, "Output-mix Visualizer is unavailable on this device", error)
        }
    }

    private fun chooseCaptureSize(range: IntArray): Int {
        require(range.size >= 2) { "Visualizer returned an invalid capture-size range" }
        val minimum = range[0].coerceAtLeast(1)
        val maximum = minOf(range[1], MAX_CAPTURE_SIZE)
        var size = Integer.highestOneBit(maximum)
        while (size < minimum && size < range[1]) size = size shl 1
        require(size >= minimum && size <= range[1]) { "No supported power-of-two capture size" }
        return size
    }

    private fun publishFrame(callbackGeneration: Int) {
        if (callbackGeneration != generation) return
        if (!publishPending.compareAndSet(false, true)) return
        mainHandler.post {
            publishPending.set(false)
            if (callbackGeneration != generation || visualizer == null) return@post
            val now = System.nanoTime()
            val deltaMs = if (lastUpdateNanos == 0L) 33L else (now - lastUpdateNanos) / 1_000_000L
            lastUpdateNanos = now
            smoothedBands = AudioReactiveAnalyzer.smooth(smoothedBands, latestBands, deltaMs)
            smoothedWaveform = AudioReactiveAnalyzer.smooth(smoothedWaveform, latestWaveform, deltaMs)
            IslandEventBus.updateAudioReactiveFrame(
                AudioReactiveFrame(
                    bands = smoothedBands.toList(),
                    waveform = smoothedWaveform.toList(),
                    hasSignal = smoothedBands.any { it > 0.025f } || smoothedWaveform.any { it > 0.025f }
                )
            )
        }
    }

    private fun stopLocked() {
        generation++
        val old = visualizer
        visualizer = null
        if (old != null) {
            runCatching { old.setDataCaptureListener(null, 0, false, false) }
            runCatching { old.setEnabled(false) }
            runCatching { old.release() }
        }
        resetSignal()
    }

    private fun resetSignal() {
        smoothedBands = FloatArray(AudioReactiveAnalyzer.BAND_COUNT)
        smoothedWaveform = FloatArray(AudioReactiveAnalyzer.WAVEFORM_SAMPLE_COUNT)
        latestBands = smoothedBands
        latestWaveform = smoothedWaveform
        lastUpdateNanos = 0L
        val resetGeneration = generation
        mainHandler.post {
            // A queued reset from a previous playback must not erase a newly-started frame.
            if (resetGeneration == generation && visualizer == null) {
                IslandEventBus.updateAudioReactiveFrame(AudioReactiveFrame.EMPTY)
            }
        }
    }
}
