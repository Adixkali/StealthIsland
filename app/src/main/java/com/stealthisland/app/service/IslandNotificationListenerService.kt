package com.stealthisland.app.service

import android.app.KeyguardManager
import android.app.Notification
import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import androidx.core.graphics.drawable.toBitmap
import com.stealthisland.app.core.IslandEvent
import com.stealthisland.app.core.IslandEventBus
import com.stealthisland.app.core.IslandEventCoordinator
import com.stealthisland.app.core.IslandEventKind
import com.stealthisland.app.core.IslandServiceState
import com.stealthisland.app.core.MediaBridge
import com.stealthisland.app.core.MediaSnapshot
import java.util.LinkedHashMap
import java.util.concurrent.Executors

class IslandNotificationListenerService : NotificationListenerService() {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var mediaSessionManager: MediaSessionManager? = null
    private var activeController: MediaController? = null
    private var activeCallback: MediaController.Callback? = null
    private var pausedExpiry: Runnable? = null
    private val postedNotificationFingerprints = LinkedHashMap<String, Int>()
    private val notificationEventIds = HashMap<String, Long>()
    private val notificationDecorationCache =
        object : LinkedHashMap<String, NotificationDecoration>(32, 0.75f, true) {
            override fun removeEldestEntry(
                eldest: MutableMap.MutableEntry<String, NotificationDecoration>?
            ): Boolean = size > MAX_CACHED_DECORATIONS
        }
    private val decorationExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "StealthIsland-NotificationIcons")
    }
    private var lastArtworkSource: Bitmap? = null
    private var lastScaledArtwork: Bitmap? = null
    @Volatile
    private var serviceDestroyed = false

    private data class NotificationDecoration(
        val source: String,
        val icon: Bitmap?,
        val accent: Int?
    )

    private val sessionsChanged = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
        selectController(controllers.orEmpty())
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        Log.i(TAG, "Notification listener connected")
        try {
            mediaSessionManager = getSystemService(MediaSessionManager::class.java)
            val manager = mediaSessionManager
            if (manager == null) {
                Log.e(TAG, "MediaSessionManager is unavailable")
                clearMediaController()
                return
            }
            val component = ComponentName(this, IslandNotificationListenerService::class.java)
            manager.removeOnActiveSessionsChangedListener(sessionsChanged)
            manager.addOnActiveSessionsChangedListener(sessionsChanged, component, mainHandler)
            selectController(manager.getActiveSessions(component).orEmpty())
        } catch (error: SecurityException) {
            Log.e(TAG, "Notification access was revoked while connecting", error)
            clearMediaController()
        } catch (error: RuntimeException) {
            Log.e(TAG, "Unable to initialize notification and media callbacks", error)
            clearMediaController()
        }
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        Log.w(TAG, "Notification listener disconnected")
        cancelPausedExpiry()
        mediaSessionManager?.let { manager ->
            try {
                manager.removeOnActiveSessionsChangedListener(sessionsChanged)
            } catch (error: RuntimeException) {
                Log.e(TAG, "Unable to unregister active media sessions listener", error)
            }
        }
        mediaSessionManager = null
        clearMediaController()
        try {
            NotificationListenerService.requestRebind(
                ComponentName(this, IslandNotificationListenerService::class.java)
            )
        } catch (error: RuntimeException) {
            Log.e(TAG, "Unable to request notification listener rebind", error)
        }
    }

    override fun onDestroy() {
        serviceDestroyed = true
        mediaSessionManager?.let { manager ->
            try {
                manager.removeOnActiveSessionsChangedListener(sessionsChanged)
            } catch (error: RuntimeException) {
                Log.e(TAG, "Unable to unregister active media sessions listener on destroy", error)
            }
        }
        clearMediaController()
        decorationExecutor.shutdownNow()
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (IslandEventBus.serviceState != IslandServiceState.OVERLAY_ATTACHED) return
        if (sbn.packageName == packageName || IslandEventBus.isNotificationPackageBlocked(this, sbn.packageName)) return

        val notification = sbn.notification
        if ((notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return
        if ((notification.flags and Notification.FLAG_ONGOING_EVENT) != 0 &&
            notification.category != Notification.CATEGORY_CALL
        ) return
        if (notification.category == Notification.CATEGORY_TRANSPORT ||
            notification.category == Notification.CATEGORY_SERVICE) return

        val extras = try {
            notification.extras
        } catch (error: RuntimeException) {
            Log.e(TAG, "Unable to access notification extras for ${sbn.packageName}", error)
            return
        } ?: return
        val title: String
        val body: String
        try {
            title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
            body = (
                extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
                    ?: extras.getCharSequence(Notification.EXTRA_TEXT)
                    ?: extras.getCharSequence(Notification.EXTRA_SUB_TEXT)
                )?.toString()?.trim().orEmpty()
        } catch (error: RuntimeException) {
            Log.e(TAG, "Unable to extract notification fields for ${sbn.packageName}", error)
            return
        }
        if (title.isBlank() && body.isBlank()) return

        val fingerprint = 31 * title.hashCode() + body.hashCode()
        if (postedNotificationFingerprints[sbn.key] == fingerprint) return
        postedNotificationFingerprints[sbn.key] = fingerprint
        if (postedNotificationFingerprints.size > MAX_REMEMBERED_NOTIFICATIONS) {
            val oldestKey = postedNotificationFingerprints.keys.firstOrNull()
            if (oldestKey != null) {
                postedNotificationFingerprints.remove(oldestKey)
                notificationEventIds.remove(oldestKey)
            }
        }
        val eventId = notificationEventIds.getOrPut(sbn.key) { IslandEventBus.nextId() }

        val fallbackLabel = sbn.packageName.substringAfterLast('.')
        val locked = (getSystemService(KEYGUARD_SERVICE) as? KeyguardManager)?.isKeyguardLocked == true
        val priority = when (notification.category) {
            Notification.CATEGORY_CALL -> IslandEventCoordinator.CALL_PRIORITY
            Notification.CATEGORY_ALARM -> IslandEventCoordinator.TIMER_COMPLETION_PRIORITY
            else -> IslandEventCoordinator.NOTIFICATION_PRIORITY
        }
        val remainsUntilRemoved = (notification.flags and Notification.FLAG_ONGOING_EVENT) != 0 &&
            (notification.category == Notification.CATEGORY_CALL ||
                notification.category == Notification.CATEGORY_ALARM)
        IslandEventBus.postTemporary(
            IslandEvent(
                id = eventId,
                key = sbn.key,
                kind = IslandEventKind.NOTIFICATION,
                source = fallbackLabel,
                title = if (locked) "New notification" else title.ifBlank { fallbackLabel }.take(64),
                body = if (locked) "Unlock to view details" else body.take(160),
                priority = priority,
                durationMs = if (remainsUntilRemoved) Long.MAX_VALUE else 4_800L,
                pendingIntent = if (locked) null else notification.contentIntent,
                sourcePackage = sbn.packageName
            )
        )
        loadNotificationDecoration(sbn.packageName, sbn.key)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        postedNotificationFingerprints.remove(sbn.key)
        notificationEventIds.remove(sbn.key)
        IslandEventBus.removeNotification(sbn.key)
    }

    private fun loadNotificationDecoration(packageName: String, notificationKey: String) {
        try {
            decorationExecutor.execute {
                try {
                    val decoration = notificationDecorationCache[packageName]
                        ?: run {
                            val appInfo = packageManager.getApplicationInfo(packageName, 0)
                            val source = packageManager.getApplicationLabel(appInfo).toString()
                                .ifBlank { packageName.substringAfterLast('.') }
                            val icon = packageManager.getApplicationIcon(packageName)
                                .toBitmap(48, 48)
                            NotificationDecoration(source, icon, deriveSubtleAccent(icon))
                                .also { notificationDecorationCache[packageName] = it }
                        }
                    mainHandler.post {
                        if (!serviceDestroyed) {
                            IslandEventBus.updateNotificationDecoration(
                                notificationKey,
                                decoration.source,
                                decoration.icon,
                                decoration.accent
                            )
                        }
                    }
                } catch (error: RuntimeException) {
                    Log.w(TAG, "Unable to load notification decoration for $packageName", error)
                }
            }
        } catch (error: RuntimeException) {
            Log.e(TAG, "Unable to queue notification decoration for $packageName", error)
        }
    }

    private fun selectController(controllers: List<MediaController>) {
        val candidate = try {
            controllers.firstOrNull { controller ->
                controller.playbackState?.state?.let { it in ACTIVE_PLAYBACK_STATES } == true
            } ?: controllers.firstOrNull { controller ->
                val state = controller.playbackState?.state
                state != null && state !in INACTIVE_PLAYBACK_STATES
            } ?: controllers.firstOrNull { controller ->
                controller.playbackState?.state == null
            }
        } catch (error: RuntimeException) {
            Log.e(TAG, "Unable to inspect active media sessions", error)
            null
        }

        if (candidate?.sessionToken == activeController?.sessionToken) {
            candidate?.let(::publishMedia)
            return
        }

        unregisterActiveControllerCallback()
        activeController = candidate
        activeCallback = null
        MediaBridge.setController(candidate)

        if (candidate == null) {
            cancelPausedExpiry()
            IslandEventBus.updateMedia(null)
            return
        }

        val callback = object : MediaController.Callback() {
            override fun onPlaybackStateChanged(state: PlaybackState?) {
                publishMedia(candidate)
            }

            override fun onMetadataChanged(metadata: MediaMetadata?) {
                publishMedia(candidate)
            }

            override fun onSessionDestroyed() {
                if (activeController?.sessionToken == candidate.sessionToken) {
                    clearMediaController()
                }
            }
        }
        activeCallback = callback
        try {
            candidate.registerCallback(callback, mainHandler)
        } catch (error: RuntimeException) {
            Log.e(TAG, "Unable to register callback for active media session", error)
            clearMediaController()
            return
        }
        publishMedia(candidate)
    }

    private fun hasUsableMetadata(metadata: MediaMetadata): Boolean =
        !metadata.getString(MediaMetadata.METADATA_KEY_TITLE).isNullOrBlank() ||
            !metadata.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE).isNullOrBlank()

    private fun deriveSubtleAccent(bitmap: Bitmap): Int? {
        var red = 0L
        var green = 0L
        var blue = 0L
        var samples = 0
        for (x in 0 until bitmap.width step 3) {
            for (y in 0 until bitmap.height step 3) {
                val pixel = bitmap.getPixel(x, y)
                if (Color.alpha(pixel) < 160) continue
                red += Color.red(pixel)
                green += Color.green(pixel)
                blue += Color.blue(pixel)
                samples++
            }
        }
        if (samples == 0) return null
        val neutral = 178
        return Color.rgb(
            ((red / samples) * 0.3f + neutral * 0.7f).toInt(),
            ((green / samples) * 0.3f + neutral * 0.7f).toInt(),
            ((blue / samples) * 0.3f + neutral * 0.7f).toInt()
        )
    }

    private fun unregisterActiveControllerCallback() {
        val controller = activeController
        val callback = activeCallback
        if (controller != null && callback != null) {
            try {
                controller.unregisterCallback(callback)
            } catch (error: RuntimeException) {
                Log.e(TAG, "Unable to unregister previous media session callback", error)
            }
        }
        activeCallback = null
    }

    private fun publishMedia(controller: MediaController) {
        try {
            val metadata = controller.metadata
            val state = controller.playbackState
            val playbackState = state?.state
            if (playbackState != null && playbackState in INACTIVE_PLAYBACK_STATES) {
                IslandEventBus.updateMedia(null)
                MediaBridge.setController(null)
                cancelPausedExpiry()
                return
            }
            if (metadata == null || !hasUsableMetadata(metadata)) {
                IslandEventBus.updateMedia(null)
                MediaBridge.setController(controller)
                return
            }

            MediaBridge.setController(controller)
            val title = metadata.getString(MediaMetadata.METADATA_KEY_TITLE)
                ?.takeIf { it.isNotBlank() }
                ?: metadata.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
                    ?.takeIf { it.isNotBlank() }
                ?: "Unknown track"
            val artist = metadata.getString(MediaMetadata.METADATA_KEY_ARTIST)
                ?: metadata.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
                ?: ""
            val artwork = try {
                val source = metadata.getBitmap(MediaMetadata.METADATA_KEY_ART)
                    ?: metadata.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                if (source === lastArtworkSource) {
                    lastScaledArtwork
                } else {
                    val scaled = if (source != null && (source.width > 160 || source.height > 160)) {
                        val ratio = minOf(160f / source.width, 160f / source.height)
                        android.graphics.Bitmap.createScaledBitmap(
                            source,
                            (source.width * ratio).toInt().coerceAtLeast(1),
                            (source.height * ratio).toInt().coerceAtLeast(1),
                            true
                        )
                    } else {
                        source
                    }
                    lastArtworkSource = source
                    lastScaledArtwork = scaled
                    scaled
                }
            } catch (error: RuntimeException) {
                Log.e(TAG, "Unable to load media artwork", error)
                null
            }
            val isPlaying = playbackState != null && playbackState in ACTIVE_PLAYBACK_STATES
            val duration = metadata.getLong(MediaMetadata.METADATA_KEY_DURATION).coerceAtLeast(0L)
            val position = state?.position?.coerceAtLeast(0L) ?: 0L

            IslandEventBus.updateMedia(
                MediaSnapshot(title, artist, isPlaying, artwork, position, duration)
            )
            if (isPlaying) {
                cancelPausedExpiry()
            } else {
                schedulePausedExpiry(controller.sessionToken.hashCode())
            }
        } catch (error: RuntimeException) {
            Log.e(TAG, "Unable to publish active media session state", error)
            if (activeController?.sessionToken == controller.sessionToken) {
                clearMediaController()
            }
        }
    }

    private fun schedulePausedExpiry(tokenHash: Int) {
        cancelPausedExpiry()
        val task = Runnable {
            if (activeController?.sessionToken?.hashCode() == tokenHash) {
                IslandEventBus.updateMedia(null)
                MediaBridge.setController(null)
            }
        }
        pausedExpiry = task
        mainHandler.postDelayed(task, PAUSED_MEDIA_TIMEOUT_MS)
    }

    private fun cancelPausedExpiry() {
        pausedExpiry?.let(mainHandler::removeCallbacks)
        pausedExpiry = null
    }

    private fun clearMediaController() {
        cancelPausedExpiry()
        unregisterActiveControllerCallback()
        activeController = null
        MediaBridge.setController(null)
        IslandEventBus.updateMedia(null)
    }

    companion object {
        private const val PAUSED_MEDIA_TIMEOUT_MS = 2 * 60 * 1000L
        private const val MAX_REMEMBERED_NOTIFICATIONS = 100
        private const val MAX_CACHED_DECORATIONS = 32
        private const val TAG = "StealthIsland"
        private val ACTIVE_PLAYBACK_STATES = setOf(
            PlaybackState.STATE_PLAYING,
            PlaybackState.STATE_BUFFERING,
            PlaybackState.STATE_CONNECTING
        )
        private val INACTIVE_PLAYBACK_STATES = setOf(
            PlaybackState.STATE_STOPPED,
            PlaybackState.STATE_NONE
        )
    }
}
