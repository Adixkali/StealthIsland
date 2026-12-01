package com.stealthisland.app.core

import android.media.session.MediaController
import android.media.session.PlaybackState
import android.os.Bundle
import android.util.Log

/**
 * Holds only the active media controller supplied by our enabled notification listener.
 *
 * Every transport request is checked against the active session's advertised actions. A stale
 * UI click or a player that has removed an action therefore becomes a safe no-op instead of a
 * misleading command or a Binder exception.
 */
object MediaBridge {
    @Volatile
    private var controller: MediaController? = null

    fun setController(value: MediaController?) {
        controller = value
    }

    fun togglePlayback() {
        val active = controller ?: return
        try {
            val playback = active.playbackState ?: return
            val isPlaying = playback.state == PlaybackState.STATE_PLAYING ||
                playback.state == PlaybackState.STATE_BUFFERING ||
                playback.state == PlaybackState.STATE_FAST_FORWARDING ||
                playback.state == PlaybackState.STATE_REWINDING
            val requiredActions = if (isPlaying) {
                PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE
            } else {
                PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PLAY_PAUSE
            }
            if (!supports(playback.actions, requiredActions)) return

            if (isPlaying) active.transportControls.pause()
            else active.transportControls.play()
        } catch (error: RuntimeException) {
            reportControllerFailure(active, "toggle playback", error)
        }
    }

    fun skipNext() = performSupported(
        "skip to next",
        PlaybackState.ACTION_SKIP_TO_NEXT
    ) { it.transportControls.skipToNext() }

    fun skipPrevious() = performSupported(
        "skip to previous",
        PlaybackState.ACTION_SKIP_TO_PREVIOUS
    ) { it.transportControls.skipToPrevious() }

    fun skipToQueueItem(queueId: Long) {
        if (queueId < 0L) return
        performSupported(
            "skip to queue item",
            PlaybackState.ACTION_SKIP_TO_QUEUE_ITEM
        ) { it.transportControls.skipToQueueItem(queueId) }
    }

    fun seekTo(positionMs: Long) {
        performSupported(
            "seek active media session",
            PlaybackState.ACTION_SEEK_TO
        ) { it.transportControls.seekTo(positionMs.coerceAtLeast(0L)) }
    }

    /** Invoke only custom actions explicitly advertised by the active player. */
    fun sendCustomAction(actionId: String) {
        if (actionId.isBlank()) return
        val active = controller ?: return
        try {
            val isAdvertised = active.playbackState?.customActions
                ?.any { it.action == actionId } == true
            if (!isAdvertised) return
            active.transportControls.sendCustomAction(actionId, Bundle.EMPTY)
        } catch (error: RuntimeException) {
            reportControllerFailure(active, "send media action $actionId", error)
        }
    }

    private inline fun performSupported(
        action: String,
        requiredActions: Long,
        operation: (MediaController) -> Unit
    ) {
        val active = controller ?: return
        try {
            val actions = active.playbackState?.actions ?: return
            if (!supports(actions, requiredActions)) return
            operation(active)
        } catch (error: RuntimeException) {
            reportControllerFailure(active, action, error)
        }
    }

    private fun supports(advertisedActions: Long, requiredActions: Long): Boolean =
        (advertisedActions and requiredActions) != 0L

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
