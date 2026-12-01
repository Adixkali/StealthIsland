package com.stealthisland.app.service

import android.app.Notification
import android.app.Person
import android.app.RemoteInput
import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.Icon
import android.graphics.Color
import android.net.Uri
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import androidx.core.graphics.drawable.toBitmap
import androidx.palette.graphics.Palette
import com.stealthisland.app.core.IslandEvent
import com.stealthisland.app.core.IslandEventBus
import com.stealthisland.app.core.IslandEventCoordinator
import com.stealthisland.app.core.IslandEventKind
import com.stealthisland.app.core.IslandNotificationAction
import com.stealthisland.app.core.IslandNotificationType
import com.stealthisland.app.core.IslandServiceState
import com.stealthisland.app.core.MediaBridge
import com.stealthisland.app.core.MediaSnapshot
import com.stealthisland.app.core.MediaQueueItem
import com.stealthisland.app.core.MediaSessionAction
import java.util.LinkedHashMap
import java.util.concurrent.Executors

class IslandNotificationListenerService : NotificationListenerService() {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var mediaSessionManager: MediaSessionManager? = null
    private var activeController: MediaController? = null
    private var knownControllers: List<MediaController> = emptyList()
    private val controllerCallbacks = LinkedHashMap<MediaSession.Token, Pair<MediaController, MediaController.Callback>>()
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
        Thread(runnable, "StealthIsland-Decorations")
    }
    private var lastArtworkSource: Bitmap? = null
    private var lastScaledArtwork: Bitmap? = null
    private var lastMediaPaletteArtwork: Bitmap? = null
    private var lastMediaPaletteAccent: Int? = null
    private var lastMediaPaletteAmbient: Int? = null
    private var mediaPaletteInFlightArtwork: Bitmap? = null
    private val pendingArtworkKeys = mutableSetOf<String>()
    private val mediaArtworkCache = object : LinkedHashMap<String, Bitmap>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?): Boolean = size > 8
    }
    // MediaStyle notifications often carry the cover image even when the session metadata
    // omits METADATA_KEY_ART. Keep a small, package-keyed fallback cache for that case.
    private val notificationMediaArtworkByPackage =
        object : LinkedHashMap<String, Bitmap>(8, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?): Boolean = size > 8
        }
    private val mediaAppLabelCache = HashMap<String, String>()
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
            refreshActiveMediaNotificationArtwork()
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
        pendingArtworkKeys.clear()
        mediaArtworkCache.clear()
        notificationMediaArtworkByPackage.clear()
        decorationExecutor.shutdownNow()
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName == packageName) return

        val notification = sbn.notification
        if ((notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return

        val extras = try {
            notification.extras
        } catch (error: RuntimeException) {
            Log.e(TAG, "Unable to access notification extras for ${sbn.packageName}", error)
            return
        } ?: return

        // Media artwork is useful even when the overlay has not attached yet. Cache it first,
        // refresh the matching session, and only then apply ordinary notification filters.
        if (isMediaPlaybackNotification(notification, extras)) {
            cacheMediaNotificationArtwork(notification, sbn.packageName)
            activeController
                ?.takeIf { it.packageName == sbn.packageName }
                ?.let(::publishMedia)
            adoptMediaControllerFromNotification(notification, sbn.packageName)
            return
        }

        if (IslandEventBus.serviceState != IslandServiceState.OVERLAY_ATTACHED) return
        if (IslandEventBus.isNotificationPackageBlocked(this, sbn.packageName)) return

        val locked = (getSystemService(KEYGUARD_SERVICE) as? android.app.KeyguardManager)
            ?.isKeyguardLocked == true
        val isCall = isCallNotification(notification, extras)
        if (isCall) {
            Log.d(
                TAG,
                "Call notification received: package=${sbn.packageName}, " +
                    "category=${notification.category}, ongoing=${notification.flags and Notification.FLAG_ONGOING_EVENT != 0}"
            )
        }

        // Some dialers and calling apps mark their CallStyle notification as ongoing
        // or use a non-CALL category. Keep recognized calls instead of filtering them.
        // Defer ongoing filtering until the rich payload is classified, so file transfers
        // and alarm surfaces are not discarded before their type/progress can be inspected.
        val title: String
        val body: String
        val messageSender: String
        try {
            val notificationTitle = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
            val latestMessage = extractLatestMessagingStyleMessage(extras)
            val rawBody = (
                extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
                    ?: extras.getCharSequence(Notification.EXTRA_TEXT)
                    ?: extras.getCharSequence(Notification.EXTRA_SUB_TEXT)
                )?.toString()?.trim().orEmpty()
            title = if (isCall) callPersonName(extras).ifBlank { notificationTitle } else notificationTitle
            body = latestMessage?.text?.takeIf { it.isNotBlank() } ?: rawBody
            messageSender = if (isCall) title else latestMessage?.sender.orEmpty()
        } catch (error: RuntimeException) {
            Log.e(TAG, "Unable to extract notification fields for ${sbn.packageName}", error)
            return
        }
        if (title.isBlank() && body.isBlank() && messageSender.isBlank() && !isCall && notification.category != Notification.CATEGORY_ALARM) return

        val fallbackLabel = sbn.packageName.substringAfterLast('.')
        val displayTitle = title.ifBlank {
            when {
                isCall -> "Incoming call"
                notification.category == Notification.CATEGORY_ALARM -> "Alarm"
                messageSender.isNotBlank() -> messageSender
                else -> fallbackLabel
            }
        }.take(96)
        val displayBody = body.ifBlank { if (isCall) "Incoming call" else "" }
        val displaySender = messageSender.ifBlank { displayTitle }.take(96)
        if (displayTitle.isBlank() && displayBody.isBlank()) return

        val imagePreview = extractNotificationPicture(extras)
        val senderAvatar = if (isCall) callPersonAvatar(extras) else null
        val progress = extras.getInt("android.progress", 0).coerceAtLeast(0)
        val progressMax = extras.getInt("android.progressMax", 0).coerceAtLeast(0)
        val progressIndeterminate = extras.getBoolean("android.progressIndeterminate", false)
        val notificationType = when {
            isCall -> IslandNotificationType.CALL
            notification.category == Notification.CATEGORY_ALARM -> IslandNotificationType.ALARM
            imagePreview != null -> IslandNotificationType.IMAGE
            progressMax > 0 || progressIndeterminate || isLikelyFileNotification(displayTitle, displayBody) -> IslandNotificationType.FILE
            notification.category == Notification.CATEGORY_MESSAGE || extras.containsKey(Notification.EXTRA_MESSAGES) ->
                if (!sbn.groupKey.isNullOrBlank()) IslandNotificationType.GROUPED_MESSAGE else IslandNotificationType.MESSAGE
            notification.category == Notification.CATEGORY_ERROR || notification.category == Notification.CATEGORY_SYSTEM -> IslandNotificationType.SYSTEM
            else -> IslandNotificationType.MESSAGE
        }
        val prefs = IslandEventBus.notificationPreferences
        val categoryEnabled = when (notificationType) {
            IslandNotificationType.CALL -> prefs.callsEnabled
            IslandNotificationType.ALARM -> prefs.alarmsEnabled
            IslandNotificationType.MESSAGE, IslandNotificationType.GROUPED_MESSAGE -> prefs.messagesEnabled
            IslandNotificationType.SYSTEM -> prefs.systemAlertsEnabled
            else -> prefs.appNotificationsEnabled
        }
        if (!categoryEnabled) return

        val isOngoingNotification = (notification.flags and Notification.FLAG_ONGOING_EVENT) != 0
        val isOngoingFileTransfer = notificationType == IslandNotificationType.FILE &&
            isOngoingNotification && (progressMax > 0 || progressIndeterminate)
        if (notification.category == Notification.CATEGORY_SERVICE && !isCall && notificationType !in setOf(
                IslandNotificationType.ALARM,
                IslandNotificationType.SYSTEM,
                IslandNotificationType.FILE
            )
        ) return
        if (isOngoingNotification && !isCall && notificationType !in setOf(
                IslandNotificationType.ALARM,
                IslandNotificationType.SYSTEM,
                IslandNotificationType.FILE
            )
        ) return

        // Include mutable rich-notification fields so progress-only updates and action changes
        // replace the visible event instead of being mistaken for duplicate posts.
        val actionFingerprint = notification.actions.orEmpty().joinToString("|") { action ->
            val semanticAction = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) action.semanticAction else 0
            "${action.title}:$semanticAction:${action.remoteInputs?.joinToString { it.resultKey }}"
        }.hashCode()
        val fingerprint = listOf(
            displayTitle.hashCode(),
            displaySender.hashCode(),
            displayBody.hashCode(),
            imagePreview?.generationId ?: 0,
            notificationType.ordinal,
            progress,
            progressMax,
            progressIndeterminate.hashCode(),
            sbn.groupKey.orEmpty().hashCode(),
            notification.number,
            actionFingerprint
        ).hashCode()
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

        val priority = when {
            isCall -> IslandEventCoordinator.CALL_PRIORITY
            notificationType == IslandNotificationType.ALARM -> IslandEventCoordinator.TIMER_COMPLETION_PRIORITY
            notificationType == IslandNotificationType.SYSTEM -> IslandEventCoordinator.SYSTEM_WARNING_PRIORITY
            else -> IslandEventCoordinator.NOTIFICATION_PRIORITY
        }
        // Calls and alarms stay visible until their source updates/removes them or the user
        // invokes an explicit source action (Answer/Decline, Stop/Snooze).
        val remainsUntilRemoved = isCall || notificationType == IslandNotificationType.ALARM || isOngoingFileTransfer
        val actionModels = notification.actions.orEmpty().mapNotNull { action ->
            val label = action.title?.toString()?.trim().orEmpty()
            val pendingIntent = action.actionIntent ?: return@mapNotNull null
            if (label.isBlank()) return@mapNotNull null
            IslandNotificationAction(
                title = label.take(24),
                pendingIntent = pendingIntent,
                remoteInputs = action.remoteInputs?.toList().orEmpty(),
                semanticAction = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) action.semanticAction else 0
            )
        }.take(3)
        val event = IslandEvent(
            id = eventId,
            key = sbn.key,
            kind = IslandEventKind.NOTIFICATION,
            source = fallbackLabel,
            title = displayTitle,
            body = displayBody.take(320),
            priority = priority,
            durationMs = if (remainsUntilRemoved) Long.MAX_VALUE else prefs.durationMs,
            pendingIntent = notification.contentIntent,
            sourcePackage = sbn.packageName,
            senderAvatar = if (locked) null else senderAvatar,
            notificationType = notificationType,
            senderName = displaySender,
            postedAtMs = sbn.postTime,
            groupKey = sbn.groupKey,
            imagePreview = imagePreview,
            fileName = if (notificationType == IslandNotificationType.FILE) displayTitle else "",
            fileProgress = progress,
            fileProgressMax = progressMax,
            fileProgressIndeterminate = progressIndeterminate,
            actions = actionModels,
            deleteIntent = notification.deleteIntent,
            ongoing = isOngoingNotification || isCall || notificationType == IslandNotificationType.ALARM ||
                isOngoingFileTransfer
        )
        IslandEventBus.postTemporary(event)
        loadNotificationDecoration(sbn.packageName, sbn.key)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        postedNotificationFingerprints.remove(sbn.key)
        notificationEventIds.remove(sbn.key)
        IslandEventBus.removeNotification(sbn.key)
    }

    private fun scaleNotificationPicture(bitmap: Bitmap): Bitmap {
        val maxDimension = maxOf(bitmap.width, bitmap.height)
        if (maxDimension <= 640) return bitmap
        val scale = 640f / maxDimension.toFloat()
        val width = (bitmap.width * scale).toInt().coerceAtLeast(1)
        val height = (bitmap.height * scale).toInt().coerceAtLeast(1)
        return runCatching { Bitmap.createScaledBitmap(bitmap, width, height, true) }.getOrDefault(bitmap)
    }

    private fun isLikelyFileNotification(title: String, body: String): Boolean {
        val text = "$title $body".lowercase()
        val extensions = listOf(".pdf", ".zip", ".rar", ".7z", ".docx", ".xlsx", ".pptx", ".apk", ".mp3", ".mp4", ".jpg", ".png")
        return extensions.any { text.contains(it) } ||
            text.contains("download complete") || text.contains("file received") ||
            text.contains("downloading") || text.contains("downloaded")
    }

    @Suppress("DEPRECATION")
    private fun extractNotificationPicture(extras: android.os.Bundle): Bitmap? {
        val keys = listOf("android.picture", "android.largeIcon.big", "android.pictureIcon")
        for (key in keys) {
            val bitmap = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    extras.getParcelable(key, Bitmap::class.java)
                } else {
                    extras.getParcelable<Bitmap>(key)
                }
            }.getOrNull()
            if (bitmap != null && !bitmap.isRecycled) return scaleNotificationPicture(bitmap)
            val icon = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    extras.getParcelable(key, Icon::class.java)
                } else {
                    extras.getParcelable<Icon>(key)
                }
            }.getOrNull()
            if (icon != null) {
                val decoded = runCatching { icon.loadDrawable(this)?.toBitmap(480, 480) }.getOrNull()
                if (decoded != null) return scaleNotificationPicture(decoded)
            }
        }
        return null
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

    /**
     * Keep callbacks registered for every active session, not only the session
     * currently shown by the island. A second player can already be in the
     * session list while paused and later start playing without changing the
     * list itself. Observing every controller lets us detect that transition.
     */
    private fun selectController(controllers: List<MediaController>) {
        knownControllers = controllers.toList()
        val wantedTokens = knownControllers.mapTo(mutableSetOf()) { it.sessionToken }

        controllerCallbacks.keys.filterNot { it in wantedTokens }.toList().forEach { token ->
            unregisterControllerCallback(token)
        }

        knownControllers.forEach { controller ->
            val token = controller.sessionToken
            if (controllerCallbacks.containsKey(token)) return@forEach

            val callback = object : MediaController.Callback() {
                override fun onPlaybackStateChanged(state: PlaybackState?) {
                    Log.d(
                        TAG,
                        "Media session state changed: package=${controller.packageName}, state=${state?.state}"
                    )
                    reconcileActiveController()
                }

                override fun onMetadataChanged(metadata: MediaMetadata?) {
                    reconcileActiveController()
                }

                override fun onSessionDestroyed() {
                    knownControllers = knownControllers.filterNot { it.sessionToken == token }
                    unregisterControllerCallback(token)
                    reconcileActiveController()
                }
            }

            try {
                controller.registerCallback(callback, mainHandler)
                controllerCallbacks[token] = controller to callback
            } catch (error: RuntimeException) {
                Log.e(TAG, "Unable to register callback for media session ${controller.packageName}", error)
            }
        }

        Log.d(
            TAG,
            "Active media sessions: " + knownControllers.joinToString { controller ->
                val state = runCatching { controller.playbackState?.state }.getOrNull()
                val hasMetadata = runCatching { hasUsableMetadata(controller.metadata) }.getOrDefault(false)
                "${controller.packageName}(state=$state, metadata=$hasMetadata)"
            }
        )
        reconcileActiveController()
    }

    private fun reconcileActiveController() {
        // Android returns sessions in priority order. Inspect each controller
        // independently so one stale/broken session cannot hide a healthy player.
        val candidate = knownControllers.firstOrNull { controller ->
            runCatching { controller.playbackState?.state?.let { it in ACTIVE_PLAYBACK_STATES } == true }
                .getOrDefault(false)
        } ?: knownControllers.firstOrNull { controller ->
            runCatching {
                val state = controller.playbackState?.state
                state != null && state !in INACTIVE_PLAYBACK_STATES &&
                    hasUsableMetadata(controller.metadata)
            }.getOrDefault(false)
        } ?: knownControllers.firstOrNull { controller ->
            runCatching {
                controller.playbackState?.state == null && hasUsableMetadata(controller.metadata)
            }.getOrDefault(false)
        }

        if (candidate == null && activeController == null) {
            MediaBridge.setController(null)
            IslandEventBus.updateMedia(null)
            return
        }
        if (candidate != null && candidate.sessionToken == activeController?.sessionToken) {
            activeController = candidate
            MediaBridge.setController(candidate)
            publishMedia(candidate)
            return
        }

        cancelPausedExpiry()
        activeController = candidate
        MediaBridge.setController(candidate)
        if (candidate == null) {
            IslandEventBus.updateMedia(null)
            return
        }
        Log.i(TAG, "Selected media session: ${candidate.packageName}")
        publishMedia(candidate)
    }

    private fun unregisterControllerCallback(token: MediaSession.Token) {
        val (controller, callback) = controllerCallbacks.remove(token) ?: return
        try {
            controller.unregisterCallback(callback)
        } catch (error: RuntimeException) {
            Log.e(TAG, "Unable to unregister media callback for ${controller.packageName}", error)
        }
    }

    private fun unregisterAllControllerCallbacks() {
        controllerCallbacks.keys.toList().forEach(::unregisterControllerCallback)
    }

    private data class MessagingNotificationContent(
        val sender: String,
        val text: String
    )

    @Suppress("DEPRECATION")
    private fun extractLatestMessagingStyleMessage(extras: android.os.Bundle): MessagingNotificationContent? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val parcelables = runCatching {
            extras.getParcelableArray(Notification.EXTRA_MESSAGES)
        }.getOrNull() ?: return null
        val latest = runCatching {
            Notification.MessagingStyle.Message.getMessagesFromBundleArray(parcelables).lastOrNull()
        }.getOrNull() ?: return null
        val sender = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            latest.senderPerson?.name?.toString().orEmpty()
        } else {
            latest.sender?.toString().orEmpty()
        }
        return MessagingNotificationContent(
            sender = sender.trim(),
            text = latest.text?.toString()?.trim().orEmpty()
        )
    }

    private fun isCallNotification(notification: Notification, extras: android.os.Bundle): Boolean {
        if (notification.category == Notification.CATEGORY_CALL) return true

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val hasCallPerson = runCatching { extras.containsKey(Notification.EXTRA_CALL_PERSON) }
                .getOrDefault(false)
            if (hasCallPerson) return true

            // Notification.isStyle() is hidden from the public Android SDK.
            // The public EXTRA_TEMPLATE field carries the style class name.
            val usesCallStyle = runCatching {
                extras.getString(Notification.EXTRA_TEMPLATE) == Notification.CallStyle::class.java.name
            }.getOrDefault(false)
            if (usesCallStyle) return true
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val callType = runCatching {
                extras.getInt(Notification.EXTRA_CALL_TYPE, Notification.CallStyle.CALL_TYPE_UNKNOWN)
            }.getOrDefault(Notification.CallStyle.CALL_TYPE_UNKNOWN)
            return callType == Notification.CallStyle.CALL_TYPE_INCOMING ||
                callType == Notification.CallStyle.CALL_TYPE_ONGOING ||
                callType == Notification.CallStyle.CALL_TYPE_SCREENING
        }
        return false
    }

    @Suppress("DEPRECATION")
    private fun callPersonAvatar(extras: android.os.Bundle): Bitmap? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        return runCatching {
            val person = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                extras.getParcelable(Notification.EXTRA_CALL_PERSON, Person::class.java)
            } else {
                extras.getParcelable<Person>(Notification.EXTRA_CALL_PERSON)
            }
            person?.icon?.loadDrawable(this)?.toBitmap(128, 128)
        }.getOrNull()
    }

    @Suppress("DEPRECATION")
    private fun callPersonName(extras: android.os.Bundle): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return ""
        return runCatching {
            val person = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                extras.getParcelable(Notification.EXTRA_CALL_PERSON, Person::class.java)
            } else {
                extras.getParcelable<Person>(Notification.EXTRA_CALL_PERSON)
            }
            person?.name?.toString().orEmpty()
        }.getOrDefault("")
    }

    private fun isMediaStyleNotification(notification: Notification): Boolean =
        runCatching {
            notification.extras.getString(Notification.EXTRA_TEMPLATE) ==
                Notification.MediaStyle::class.java.name
        }.getOrDefault(false)

    private fun isMediaPlaybackNotification(
        notification: Notification,
        extras: android.os.Bundle
    ): Boolean =
        notification.category == Notification.CATEGORY_TRANSPORT ||
            extras.containsKey(Notification.EXTRA_MEDIA_SESSION) ||
            isMediaStyleNotification(notification)

    /**
     * NotificationListenerService may connect after the player's media notification was posted.
     * Scan the active set so existing artwork is available before the first island render.
     */
    private fun refreshActiveMediaNotificationArtwork() {
        val notifications = runCatching { activeNotifications?.toList().orEmpty() }
            .onFailure { error ->
                Log.w(TAG, "Unable to inspect active notifications for media artwork", error)
            }
            .getOrDefault(emptyList())

        val activeSessionPackages = knownControllers.mapTo(mutableSetOf()) { it.packageName }
        var mediaNotificationCount = 0
        notifications.forEach { sbn ->
            if (sbn.packageName == packageName) return@forEach
            val notification = sbn.notification ?: return@forEach
            val extras = runCatching { notification.extras }.getOrNull() ?: return@forEach
            if (isMediaPlaybackNotification(notification, extras)) {
                mediaNotificationCount++
                cacheMediaNotificationArtwork(notification, sbn.packageName)
            } else if (sbn.packageName in activeSessionPackages) {
                val template = runCatching { extras.getString(Notification.EXTRA_TEMPLATE) }.getOrNull()
                Log.d(
                    TAG,
                    "Active-session notification not classified as media: package=${sbn.packageName}, " +
                        "category=${notification.category}, template=$template, " +
                        "hasSessionToken=${extras.containsKey(Notification.EXTRA_MEDIA_SESSION)}, " +
                        "extras=${runCatching { extras.keySet().sorted().joinToString() }.getOrDefault("unavailable")}"
                )
            }
        }
        Log.d(TAG, "Scanned active media notifications: count=$mediaNotificationCount")
        activeController?.let(::publishMedia)
    }

    @Suppress("DEPRECATION")
    private fun adoptMediaControllerFromNotification(notification: Notification, packageName: String) {
        val extras = runCatching { notification.extras }.getOrNull() ?: return
        val token = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                extras.getParcelable(Notification.EXTRA_MEDIA_SESSION, MediaSession.Token::class.java)
            } else {
                extras.getParcelable<MediaSession.Token>(Notification.EXTRA_MEDIA_SESSION)
            }
        }.getOrNull() ?: return

        val controller = runCatching { MediaController(this, token) }.getOrElse { error ->
            Log.w(TAG, "Unable to create media controller from $packageName notification", error)
            return
        }
        val state = runCatching { controller.playbackState?.state }.getOrNull()
        val hasMetadata = runCatching { hasUsableMetadata(controller.metadata) }.getOrDefault(false)
        Log.d(TAG, "Media notification fallback: package=$packageName, state=$state, metadata=$hasMetadata")

        if ((state !in ACTIVE_PLAYBACK_STATES && !hasMetadata) || state in INACTIVE_PLAYBACK_STATES) return

        val currentIsPlaying = runCatching {
            activeController?.playbackState?.state in ACTIVE_PLAYBACK_STATES
        }.getOrDefault(false)
        val fallbackIsPlaying = state in ACTIVE_PLAYBACK_STATES
        if (currentIsPlaying && !fallbackIsPlaying && activeController?.sessionToken != token) return

        val existingIndex = knownControllers.indexOfFirst { it.sessionToken == token }
        val updatedControllers = if (existingIndex >= 0) {
            // Refresh the controller instance without disturbing Android's session priority order.
            knownControllers.toMutableList().apply { set(existingIndex, controller) }
        } else if (fallbackIsPlaying) {
            listOf(controller) + knownControllers
        } else {
            knownControllers + controller
        }
        selectController(updatedControllers)
    }

    private fun hasUsableMetadata(metadata: MediaMetadata?): Boolean {
        if (metadata == null) return false
        return !metadata.getString(MediaMetadata.METADATA_KEY_TITLE).isNullOrBlank() ||
            !metadata.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE).isNullOrBlank()
    }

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
            val album = metadata.getString(MediaMetadata.METADATA_KEY_ALBUM).orEmpty()
            val mediaId = metadata.getString(MediaMetadata.METADATA_KEY_MEDIA_ID).orEmpty()
            val mediaKey = listOf(controller.packageName, mediaId, title, artist, album).joinToString("|")
            val sourceAppName = resolveMediaAppLabel(controller.packageName)
            val artwork = try {
                val source = metadata.getBitmap(MediaMetadata.METADATA_KEY_ART)
                    ?: metadata.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                    ?: metadata.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
                    ?: metadata.description?.iconBitmap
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
            val artworkUri = metadata.getString(MediaMetadata.METADATA_KEY_ART_URI)
                ?: metadata.getString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI)
                ?: metadata.getString(MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI)
                ?: metadata.description?.iconUri?.toString()
            // Once a URI artwork has been decoded, keep using the cached bitmap on later
            // playback-state callbacks instead of briefly reverting the card to its placeholder.
            val cachedUriArtwork = mediaArtworkCache[mediaKey]
            val notificationArtwork = notificationMediaArtworkByPackage[controller.packageName]
            val resolvedArtwork = artwork ?: cachedUriArtwork ?: notificationArtwork
            if (resolvedArtwork == null) {
                val uriScheme = artworkUri?.let { runCatching { Uri.parse(it).scheme }.getOrNull() } ?: "none"
                Log.w(
                    TAG,
                    "No media artwork resolved: package=${controller.packageName}, " +
                        "uriScheme=$uriScheme, metadataBitmap=${artwork != null}, " +
                        "notificationFallback=${notificationArtwork != null}"
                )
            } else {
                val source = when {
                    artwork != null -> "session-bitmap"
                    cachedUriArtwork != null -> "cached-uri"
                    else -> "notification"
                }
                Log.d(TAG, "Media artwork resolved: package=${controller.packageName}, source=$source")
            }
            val isPlaying = playbackState != null && playbackState in ACTIVE_PLAYBACK_STATES
            val duration = metadata.getLong(MediaMetadata.METADATA_KEY_DURATION).coerceAtLeast(0L)
            val position = state?.position?.coerceAtLeast(0L) ?: 0L
            // PlaybackState positions are snapshots, not a continuously updated clock.
            // Preserve the player's elapsed-realtime anchor and playback speed so the UI
            // can advance the playhead smoothly without polling MediaController over Binder.
            val positionUpdateTime = state?.lastPositionUpdateTime
                ?.takeIf { it > 0L }
                ?: SystemClock.elapsedRealtime()
            val playbackSpeed = state?.playbackSpeed ?: if (isPlaying) 1f else 0f
            // Lyrics are not part of the standard MediaMetadata contract. A few players publish
            // them under this conventional custom key; only consume them when actually present.
            val lyrics = runCatching {
                metadata.getString("android.media.metadata.LYRICS").orEmpty()
            }.getOrDefault("")
            val queueItems = runCatching {
                controller.queue.orEmpty().take(24).mapNotNull { item ->
                    val description = item.description ?: return@mapNotNull null
                    val queueTitle = description.title?.toString().orEmpty()
                    if (queueTitle.isBlank()) return@mapNotNull null
                    MediaQueueItem(
                        queueId = item.queueId,
                        title = queueTitle,
                        artist = description.subtitle?.toString()
                            ?: description.description?.toString().orEmpty(),
                        mediaId = description.mediaId.orEmpty(),
                        artwork = scaleQueueArtwork(description.iconBitmap),
                        isCurrent = item.queueId == (state?.activeQueueItemId ?: -1L)
                    )
                }
            }.onFailure { error ->
                Log.d(TAG, "Active media session did not expose a readable queue", error)
            }.getOrDefault(emptyList())
            val queueTitle = runCatching { controller.queueTitle?.toString().orEmpty() }.getOrDefault("")
            // Framework MediaController exposes the session's custom actions, not the
            // MediaSessionCompat repeat/shuffle mode properties. Only surface controls the
            // source player explicitly advertises; never pretend an unsupported toggle works.
            val customActions = state?.customActions.orEmpty()
            val repeatAction = customActions.firstOrNull { action ->
                val identity = "${action.action} ${action.name}".lowercase(java.util.Locale.ROOT)
                identity.contains("repeat") || identity.contains("loop")
            }?.let { MediaSessionAction(it.action, it.name.toString()) }
            val shuffleAction = customActions.firstOrNull { action ->
                val identity = "${action.action} ${action.name}".lowercase(java.util.Locale.ROOT)
                identity.contains("shuffle") || identity.contains("random")
            }?.let { MediaSessionAction(it.action, it.name.toString()) }
            val advertisedActions = state?.actions ?: 0L
            val canTogglePlayback = if (isPlaying) {
                (advertisedActions and (
                    PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE
                )) != 0L
            } else {
                (advertisedActions and (
                    PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PLAY_PAUSE
                )) != 0L
            }
            val canSkipPrevious =
                (advertisedActions and PlaybackState.ACTION_SKIP_TO_PREVIOUS) != 0L
            val canSkipNext =
                (advertisedActions and PlaybackState.ACTION_SKIP_TO_NEXT) != 0L
            val canSeek =
                (advertisedActions and PlaybackState.ACTION_SEEK_TO) != 0L
            val canSkipToQueueItem =
                (advertisedActions and PlaybackState.ACTION_SKIP_TO_QUEUE_ITEM) != 0L

            IslandEventBus.updateMedia(
                MediaSnapshot(
                    title = title,
                    artist = artist,
                    isPlaying = isPlaying,
                    artwork = resolvedArtwork,
                    album = album,
                    sourceAppName = sourceAppName,
                    mediaKey = mediaKey,
                    lyrics = lyrics,
                    queueTitle = queueTitle,
                    queueItems = queueItems,
                    activeQueueItemId = state?.activeQueueItemId ?: -1L,
                    repeatAction = repeatAction,
                    shuffleAction = shuffleAction,
                    canTogglePlayback = canTogglePlayback,
                    canSkipPrevious = canSkipPrevious,
                    canSkipNext = canSkipNext,
                    canSeek = canSeek,
                    canSkipToQueueItem = canSkipToQueueItem,
                    positionMs = position,
                    durationMs = duration,
                    positionUpdateTimeMs = positionUpdateTime,
                    playbackSpeed = playbackSpeed
                )
            )
            resolvedArtwork?.let(::requestMediaPalette)
            // A notification large icon may only be the app logo. Still try a media-session
            // artwork URI in the background and replace that temporary fallback if it decodes.
            if (artwork == null && cachedUriArtwork == null && !artworkUri.isNullOrBlank()) {
                requestMediaArtwork(artworkUri, mediaKey)
            }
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

    /**
     * MediaStyle notifications can expose cover art through EXTRA_PICTURE or their large icon
     * even when the underlying MediaSession publishes no artwork bitmap. This remains local-only:
     * no network permission or remote artwork download is used.
     */
    @Suppress("DEPRECATION")
    private fun notificationExtraBitmap(extras: android.os.Bundle, key: String): Bitmap? {
        return runCatching {
            when (val value = extras.get(key)) {
                is Bitmap -> value
                is Icon -> value.loadDrawable(this)?.toBitmap(256, 256)
                else -> null
            }
        }.getOrNull()
    }

    /**
     * MediaStyle notifications can carry cover art as a Bitmap or an Icon. Prefer the expanded
     * picture/large-icon fields before the regular large icon, which some apps use as their app logo.
     * All processing is local; no network access is performed.
     */
    @Suppress("DEPRECATION")
    private fun cacheMediaNotificationArtwork(notification: Notification, packageName: String) {
        val extras = runCatching { notification.extras }.getOrNull() ?: return
        val candidates = listOf(
            "notification-picture" to notificationExtraBitmap(extras, Notification.EXTRA_PICTURE),
            "notification-picture-icon" to if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                notificationExtraBitmap(extras, Notification.EXTRA_PICTURE_ICON)
            } else {
                null
            },
            "notification-large-icon-big" to notificationExtraBitmap(extras, Notification.EXTRA_LARGE_ICON_BIG),
            "notification-large-icon" to notificationExtraBitmap(extras, Notification.EXTRA_LARGE_ICON),
            "notification-icon" to runCatching {
                notification.getLargeIcon()?.loadDrawable(this)?.toBitmap(256, 256)
            }.getOrNull()
        )
        val selected = candidates.firstOrNull { it.second != null }
        val artwork = selected?.second

        if (artwork == null || artwork.isRecycled || artwork.width <= 1 || artwork.height <= 1) {
            // Do not accidentally show a previous track's cover after a notification update.
            notificationMediaArtworkByPackage.remove(packageName)
            Log.d(
                TAG,
                "Media notification has no image artwork: package=$packageName, " +
                    "extras=${runCatching { extras.keySet().sorted().joinToString() }.getOrDefault("unavailable")}"
            )
            return
        }

        val maxDimension = 256
        val scaled = if (artwork.width <= maxDimension && artwork.height <= maxDimension) {
            artwork
        } else {
            val ratio = minOf(maxDimension.toFloat() / artwork.width, maxDimension.toFloat() / artwork.height)
            runCatching {
                Bitmap.createScaledBitmap(
                    artwork,
                    (artwork.width * ratio).toInt().coerceAtLeast(1),
                    (artwork.height * ratio).toInt().coerceAtLeast(1),
                    true
                )
            }.getOrNull() ?: artwork
        }
        notificationMediaArtworkByPackage[packageName] = scaled
        Log.i(
            TAG,
            "Cached media-notification artwork: package=$packageName, source=${selected?.first}, " +
                "size=${scaled.width}x${scaled.height}"
        )
    }

    private fun resolveMediaAppLabel(packageName: String): String {
        mediaAppLabelCache[packageName]?.let { return it }
        val label = runCatching {
            @Suppress("DEPRECATION")
            val appInfo = packageManager.getApplicationInfo(packageName, 0)
            appInfo.loadLabel(packageManager).toString().takeIf { it.isNotBlank() }
        }.getOrNull() ?: packageName.substringAfterLast('.')
        mediaAppLabelCache[packageName] = label
        return label
    }

    /**
     * Several players publish artwork as a content URI instead of a Bitmap. Load it away from
     * the main thread, bound decoded dimensions, and ignore late results from previous tracks.
     */
    private fun requestMediaArtwork(uriValue: String, mediaKey: String) {
        mediaArtworkCache[mediaKey]?.let { cached ->
            IslandEventBus.updateMediaArtwork(mediaKey, cached)
            requestMediaPalette(cached)
            return
        }
        if (!pendingArtworkKeys.add(mediaKey)) return

        try {
            decorationExecutor.execute {
                var decoded: Bitmap? = null
                try {
                    val uri = Uri.parse(uriValue)
                    if (uri.scheme == "content" || uri.scheme == "android.resource" || uri.scheme == "file") {
                        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        contentResolver.openInputStream(uri)?.use { input ->
                            BitmapFactory.decodeStream(input, null, bounds)
                        }
                        if (bounds.outWidth > 0 && bounds.outHeight > 0) {
                            var sampleSize = 1
                            while (bounds.outWidth / sampleSize > 320 ||
                                bounds.outHeight / sampleSize > 320
                            ) {
                                sampleSize *= 2
                            }
                            val options = BitmapFactory.Options().apply {
                                inSampleSize = sampleSize
                                inPreferredConfig = Bitmap.Config.ARGB_8888
                            }
                            val sampled = contentResolver.openInputStream(uri)?.use { input ->
                                BitmapFactory.decodeStream(input, null, options)
                            }
                            if (sampled != null) {
                                decoded = if (sampled.width <= 160 && sampled.height <= 160) {
                                    sampled
                                } else {
                                    val scale = minOf(160f / sampled.width, 160f / sampled.height)
                                    Bitmap.createScaledBitmap(
                                        sampled,
                                        (sampled.width * scale).toInt().coerceAtLeast(1),
                                        (sampled.height * scale).toInt().coerceAtLeast(1),
                                        true
                                    ).also { scaled -> if (scaled !== sampled) sampled.recycle() }
                                }
                            }
                        }
                    } else {
                        Log.w(
                            TAG,
                            "Media artwork URI is not local; skipping fetch: scheme=${uri.scheme ?: "none"}"
                        )
                    }
                } catch (error: Exception) {
                    Log.w(TAG, "Unable to load media artwork URI for $mediaKey", error)
                }

                mainHandler.post {
                    pendingArtworkKeys.remove(mediaKey)
                    val bitmap = decoded ?: return@post
                    if (serviceDestroyed) return@post
                    mediaArtworkCache[mediaKey] = bitmap
                    IslandEventBus.updateMediaArtwork(mediaKey, bitmap)
                    requestMediaPalette(bitmap)
                }
            }
        } catch (error: RuntimeException) {
            pendingArtworkKeys.remove(mediaKey)
            Log.w(TAG, "Unable to queue media artwork URI load", error)
        }
    }

    /**
     * Extract a restrained album palette away from the UI thread. A single artwork bitmap is
     * cached because media-session callbacks can publish playback-position changes frequently.
     */
    private fun requestMediaPalette(artwork: Bitmap) {
        val cachedAccent = lastMediaPaletteAccent
        val cachedAmbient = lastMediaPaletteAmbient
        if (artwork === lastMediaPaletteArtwork && cachedAccent != null && cachedAmbient != null) {
            IslandEventBus.updateMediaPalette(artwork, cachedAccent, cachedAmbient)
            return
        }
        if (artwork === mediaPaletteInFlightArtwork) return
        mediaPaletteInFlightArtwork = artwork

        try {
            decorationExecutor.execute {
                try {
                    val palette = Palette.from(artwork)
                        .maximumColorCount(18)
                        .generate()
                    val rawAccent = palette.vibrantSwatch?.rgb
                        ?: palette.lightVibrantSwatch?.rgb
                        ?: palette.mutedSwatch?.rgb
                        ?: palette.dominantSwatch?.rgb
                        ?: 0xFFC77B8A.toInt()
                    // Lift genuinely coloured covers so the accent survives against graphite,
                    // but leave near-monochrome artwork neutral instead of inventing a hue.
                    val hsv = FloatArray(3)
                    Color.colorToHSV(rawAccent, hsv)
                    val accent = if (hsv[1] >= 0.12f) {
                        hsv[1] = hsv[1].coerceAtLeast(0.48f).coerceAtMost(0.86f)
                        hsv[2] = hsv[2].coerceAtLeast(0.60f).coerceAtMost(0.88f)
                        Color.HSVToColor(hsv)
                    } else {
                        rawAccent
                    }
                    val ambient = palette.darkVibrantSwatch?.rgb
                        ?: palette.darkMutedSwatch?.rgb
                        ?: palette.mutedSwatch?.rgb
                        ?: 0xFF28151E.toInt()

                    mainHandler.post {
                        if (mediaPaletteInFlightArtwork === artwork) {
                            mediaPaletteInFlightArtwork = null
                        }
                        if (!serviceDestroyed) {
                            lastMediaPaletteArtwork = artwork
                            lastMediaPaletteAccent = accent
                            lastMediaPaletteAmbient = ambient
                            IslandEventBus.updateMediaPalette(artwork, accent, ambient)
                        }
                    }
                } catch (error: RuntimeException) {
                    mainHandler.post {
                        if (mediaPaletteInFlightArtwork === artwork) {
                            mediaPaletteInFlightArtwork = null
                        }
                    }
                    Log.w(TAG, "Unable to extract colors from media artwork", error)
                }
            }
        } catch (error: RuntimeException) {
            if (mediaPaletteInFlightArtwork === artwork) {
                mediaPaletteInFlightArtwork = null
            }
            Log.w(TAG, "Unable to queue media artwork palette extraction", error)
        }
    }

    private fun scaleQueueArtwork(source: Bitmap?): Bitmap? {
        if (source == null || source.isRecycled) return null
        if (source.width <= 96 && source.height <= 96) return source
        val scale = minOf(96f / source.width, 96f / source.height)
        return runCatching {
            Bitmap.createScaledBitmap(
                source,
                (source.width * scale).toInt().coerceAtLeast(1),
                (source.height * scale).toInt().coerceAtLeast(1),
                true
            )
        }.getOrNull()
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
        unregisterAllControllerCallbacks()
        knownControllers = emptyList()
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
