package com.stealthisland.app.core

import android.media.session.MediaController
import android.media.session.PlaybackState
import android.util.Log

/** Holds only the active media controller supplied by our enabled notification listener. */
object MediaBridge {
    @Volatile
    private var controller: MediaController? = null

    fun setController(value: MediaController?) {
        controller = value
    }

    fun togglePlayback() {
        val active = controller ?: return
        try {
            val state = active.playbackState?.state
            if (state == PlaybackState.STATE_PLAYING || state == PlaybackState.STATE_BUFFERING) {
                active.transportControls.pause()
            } else {
                active.transportControls.play()
            }
        } catch (error: RuntimeException) {
            reportControllerFailure(active, "toggle playback", error)
        }
    }

    fun skipNext() {
        val active = controller ?: return
        try {
            active.transportControls.skipToNext()
        } catch (error: RuntimeException) {
            reportControllerFailure(active, "skip to next", error)
        }
    }

    fun skipPrevious() {
        val active = controller ?: return
        try {
            active.transportControls.skipToPrevious()
        } catch (error: RuntimeException) {
            reportControllerFailure(active, "skip to previous", error)
        }
    }

    fun seekTo(positionMs: Long) {
        val active = controller ?: return
        try {
            active.transportControls.seekTo(positionMs.coerceAtLeast(0L))
        } catch (error: RuntimeException) {
            reportControllerFailure(active, "seek active media session", error)
        }
    }

    private fun reportControllerFailure(
        failedController: MediaController,
        action: String,
        error: RuntimeException
    ) {
        Log.e(TAG, "Unable to $action on active media session", error)
        if (controller === failedController) {
            controller = null
            IslandEventBus.updateMedia(null)
        }
    }

    private const val TAG = "StealthIsland"
}
