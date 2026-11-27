package com.stealthisland.app.core

import android.app.PendingIntent
import android.graphics.Bitmap

/** A short-lived item that temporarily takes visual priority over media. */
data class IslandEvent(
    val id: Long,
    val key: String,
    val kind: IslandEventKind,
    val source: String,
    val title: String,
    val body: String,
    val priority: Int,
    val durationMs: Long,
    val pendingIntent: PendingIntent? = null,
    val sourcePackage: String? = null,
    val sourceIcon: Bitmap? = null,
    val sourceAccentArgb: Int? = null
)

enum class IslandEventKind {
    NOTIFICATION,
    CHARGING,
    DEMO
}

enum class IslandServiceState {
    STOPPED,
    STARTING,
    RUNNING,
    OVERLAY_ATTACHED,
    FAILED
}

data class MediaSnapshot(
    val title: String,
    val artist: String,
    val isPlaying: Boolean,
    val artwork: Bitmap? = null,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L
)
