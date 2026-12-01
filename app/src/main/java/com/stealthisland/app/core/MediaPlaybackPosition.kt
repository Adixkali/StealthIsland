package com.stealthisland.app.core

/** Estimates the current playhead from the last platform PlaybackState snapshot. */
internal fun estimatePlaybackPositionMs(
    positionMs: Long,
    positionUpdateTimeMs: Long,
    nowElapsedRealtimeMs: Long,
    playbackSpeed: Float,
    durationMs: Long
): Long {
    val basePosition = positionMs.coerceAtLeast(0L)
    if (durationMs <= 0L || playbackSpeed == 0f || positionUpdateTimeMs <= 0L) {
        return if (durationMs > 0L) basePosition.coerceAtMost(durationMs) else basePosition
    }

    val elapsedMs = (nowElapsedRealtimeMs - positionUpdateTimeMs).coerceAtLeast(0L)
    val safeSpeed = playbackSpeed.takeIf { it.isFinite() } ?: 0f
    val projected = basePosition.toDouble() + elapsedMs.toDouble() * safeSpeed.toDouble()
    return if (durationMs > 0L) {
        projected.coerceIn(0.0, durationMs.toDouble()).toLong()
    } else {
        projected.coerceAtLeast(0.0).toLong()
    }
}
