package com.stealthisland.app.core

import org.junit.Assert.assertEquals
import org.junit.Test

class MediaPlaybackPositionTest {
    @Test
    fun advancesPositionUsingElapsedRealtimeAndPlaybackSpeed() {
        val position = estimatePlaybackPositionMs(
            positionMs = 12_000L,
            positionUpdateTimeMs = 5_000L,
            nowElapsedRealtimeMs = 8_000L,
            playbackSpeed = 1f,
            durationMs = 90_000L
        )
        assertEquals(15_000L, position)
    }

    @Test
    fun respectsPlaybackSpeed() {
        val position = estimatePlaybackPositionMs(
            positionMs = 10_000L,
            positionUpdateTimeMs = 1_000L,
            nowElapsedRealtimeMs = 3_000L,
            playbackSpeed = 1.5f,
            durationMs = 60_000L
        )
        assertEquals(13_000L, position)
    }

    @Test
    fun doesNotAdvanceWhenPaused() {
        val position = estimatePlaybackPositionMs(
            positionMs = 10_000L,
            positionUpdateTimeMs = 1_000L,
            nowElapsedRealtimeMs = 10_000L,
            playbackSpeed = 0f,
            durationMs = 60_000L
        )
        assertEquals(10_000L, position)
    }

    @Test
    fun clampsAtTrackDuration() {
        val position = estimatePlaybackPositionMs(
            positionMs = 59_000L,
            positionUpdateTimeMs = 1_000L,
            nowElapsedRealtimeMs = 5_000L,
            playbackSpeed = 1f,
            durationMs = 60_000L
        )
        assertEquals(60_000L, position)
    }
}
