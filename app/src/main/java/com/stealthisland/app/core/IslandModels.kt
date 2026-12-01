package com.stealthisland.app.core

import android.app.PendingIntent
import android.app.RemoteInput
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
    val senderAvatar: Bitmap? = null,
    val sourceAccentArgb: Int? = null,
    val notificationType: IslandNotificationType = IslandNotificationType.MESSAGE,
    val senderName: String = title,
    val postedAtMs: Long = System.currentTimeMillis(),
    val groupKey: String? = null,
    val imagePreview: Bitmap? = null,
    val fileName: String = "",
    val fileProgress: Int = 0,
    val fileProgressMax: Int = 0,
    val fileProgressIndeterminate: Boolean = false,
    val actions: List<IslandNotificationAction> = emptyList(),
    val deleteIntent: PendingIntent? = null,
    val ongoing: Boolean = false
)

data class IslandNotificationAction(
    val title: String,
    val pendingIntent: PendingIntent,
    val remoteInputs: List<RemoteInput> = emptyList(),
    val semanticAction: Int = 0
) {
    val supportsInlineReply: Boolean get() = remoteInputs.isNotEmpty()
}

enum class IslandNotificationType {
    MESSAGE,
    GROUPED_MESSAGE,
    IMAGE,
    FILE,
    CALL,
    ALARM,
    SYSTEM
}

enum class NotificationDisplayStyle { COMPACT, EXPANDED, MINIMAL }
enum class NotificationQueueBehavior { ARRIVAL_ORDER, PRIORITY_FIRST, GROUP_BY_APP, SMART_GROUPING }
enum class NotificationPrivacyMode { FULL_PREVIEW, HIDE_CONTENT, APP_ONLY, HIDE_SENDER }
enum class NotificationAnimationStyle { SMOOTH_SLIDE, LIQUID_MORPH, FADE, SPRING, MINIMAL }

/** Launchable application surfaced in the notification customization centre. */
data class NotificationAppOption(
    val packageName: String,
    val label: String
)

data class NotificationPreferences(
    val displayStyle: NotificationDisplayStyle = NotificationDisplayStyle.COMPACT,
    val durationSeconds: Int = 5,
    val queueBehavior: NotificationQueueBehavior = NotificationQueueBehavior.ARRIVAL_ORDER,
    val privacyMode: NotificationPrivacyMode = NotificationPrivacyMode.FULL_PREVIEW,
    val animationStyle: NotificationAnimationStyle = NotificationAnimationStyle.LIQUID_MORPH,
    val callsEnabled: Boolean = true,
    val alarmsEnabled: Boolean = true,
    val messagesEnabled: Boolean = true,
    val appNotificationsEnabled: Boolean = true,
    val systemAlertsEnabled: Boolean = true
) {
    val durationMs: Long get() = durationSeconds.coerceIn(2, 10) * 1_000L
}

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

data class MediaSessionAction(
    val actionId: String,
    val title: String
)

data class MediaQueueItem(
    val queueId: Long,
    val title: String,
    val artist: String = "",
    val mediaId: String = "",
    val artwork: Bitmap? = null,
    val isCurrent: Boolean = false
)

data class MediaSnapshot(
    val title: String,
    val artist: String,
    val isPlaying: Boolean,
    val artwork: Bitmap? = null,
    /** Album title supplied by the active media session, when available. */
    val album: String = "",
    /** Human-readable source application label, for example YouTube or Spotify. */
    val sourceAppName: String = "",
    /** Stable in-process identity used to reject late artwork loads from an older track. */
    val mediaKey: String = "",
    /** Album-art-derived foreground accent; updated asynchronously after metadata arrives. */
    val accentArgb: Int = 0xFFC77B8A.toInt(),
    /** Dark album-art-derived tint used only as a restrained surface ambience. */
    val ambientArgb: Int = 0xFF28151E.toInt(),
    /** Optional lyrics supplied by a media session using the conventional custom key. */
    val lyrics: String = "",
    /** Queue snapshots are read-only; actions are sent back through the owning media session. */
    val queueTitle: String = "",
    val queueItems: List<MediaQueueItem> = emptyList(),
    val activeQueueItemId: Long = -1L,
    /** Optional actions exposed by the source session; absent actions stay unavailable in the UI. */
    val repeatAction: MediaSessionAction? = null,
    val shuffleAction: MediaSessionAction? = null,
    val canTogglePlayback: Boolean = false,
    val canSkipPrevious: Boolean = false,
    val canSkipNext: Boolean = false,
    val canSeek: Boolean = false,
    val canSkipToQueueItem: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    /** Elapsed-realtime timestamp at which positionMs was reported by the player. */
    val positionUpdateTimeMs: Long = 0L,
    /** Playback rate; 1f is normal speed and 0f is paused. */
    val playbackSpeed: Float = 1f
)

/** Latest compact audio-analysis frame consumed by the Compose music card. */
data class AudioReactiveFrame(
    val bands: List<Float>,
    val waveform: List<Float>,
    val hasSignal: Boolean
) {
    companion object {
        val EMPTY = AudioReactiveFrame(
            bands = List(7) { 0f },
            waveform = List(36) { 0f },
            hasSignal = false
        )
    }
}

enum class AudioReactiveStatus {
    OFF,
    PERMISSION_REQUIRED,
    WAITING_FOR_ISLAND,
    WAITING_FOR_PLAYBACK,
    PAUSED_FOR_SCREEN,
    ACTIVE,
    UNAVAILABLE
}
