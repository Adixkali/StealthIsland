package com.stealthisland.app.core

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.setValue
import java.util.concurrent.atomic.AtomicLong

/**
 * Process-local state shared by the notification listener, overlay service and Compose UI.
 * Notification content remains in memory only; preferences store presentation choices and app
 * package filters, never message text, images, or sender data.
 */
object IslandEventBus {
    private val ids = AtomicLong(0L)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val activeEvents = mutableStateListOf<IslandEvent>()
    private val expiryTasks = mutableMapOf<Long, Runnable>()
    private var selectedNotificationKey by mutableStateOf<String?>(null)

    var notificationPreferences by mutableStateOf(NotificationPreferences())
        private set

    val currentEvent: IslandEvent?
        get() {
            val notifications = activeEvents.filter { it.kind == IslandEventKind.NOTIFICATION }
            val selectedNotification = IslandEventCoordinator.preferredNotification(
                notifications = notifications,
                selectedKey = selectedNotificationKey
            )
            val highestOtherEvent = activeEvents
                .filter { it.kind != IslandEventKind.NOTIFICATION }
                .maxWithOrNull(compareBy<IslandEvent> { it.priority }.thenBy { it.id })
            return when {
                selectedNotification == null -> highestOtherEvent
                highestOtherEvent == null -> selectedNotification
                else -> IslandEventCoordinator.preferredEvent(highestOtherEvent, selectedNotification)
            }
        }

    val activeNotificationCount: Int
        get() = activeEvents.count { it.kind == IslandEventKind.NOTIFICATION }

    val queuedNotifications: List<IslandEvent>
        get() = orderedNotifications()

    var batteryState by mutableStateOf(BatteryState.UNKNOWN)
        private set

    var media by mutableStateOf<MediaSnapshot?>(null)
        private set

    // Live music visualizer state is shared with the Apocalypse media surface.
    var audioReactiveFrame by mutableStateOf(AudioReactiveFrame.EMPTY)
        private set

    var audioReactiveStatus by mutableStateOf(AudioReactiveStatus.OFF)
        private set

    var serviceState by mutableStateOf(IslandServiceState.STOPPED)
        private set

    val serviceActive: Boolean
        get() = serviceState == IslandServiceState.OVERLAY_ATTACHED

    var displayOn by mutableStateOf(true)
        private set

    var topOffsetDp by mutableIntStateOf(4)
        private set

    /** Detected punch-hole radius in dp; used by the camera-origin morph. */
    var cameraRadiusDp by mutableFloatStateOf(7f)
        private set

    fun initialize(context: Context) {
        val preferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        topOffsetDp = preferences.getInt(KEY_TOP_OFFSET, 4).coerceIn(0, 24)
        notificationPreferences = loadNotificationPreferences(preferences)
        // Keep the existing audio-reactive engine alive alongside notification preferences.
        AudioReactiveEngine.initialize(context.applicationContext)
    }

    fun updateNotificationPreferences(context: Context, updated: NotificationPreferences) {
        val previousQueueBehavior = notificationPreferences.queueBehavior
        val safe = updated.copy(durationSeconds = updated.durationSeconds.coerceIn(2, 10))
        notificationPreferences = safe
        if (safe.queueBehavior != previousQueueBehavior) {
            val preferredKey = chooseNextNotification(preferredPackage = null)?.key
            if (preferredKey != selectedNotificationKey) setSelectedNotification(preferredKey)
        }
        val disabledEvents = activeEvents.filter { event ->
            if (event.kind != IslandEventKind.NOTIFICATION) false else when (event.notificationType) {
                IslandNotificationType.CALL -> !safe.callsEnabled
                IslandNotificationType.ALARM -> !safe.alarmsEnabled
                IslandNotificationType.MESSAGE, IslandNotificationType.GROUPED_MESSAGE -> !safe.messagesEnabled
                IslandNotificationType.SYSTEM -> !safe.systemAlertsEnabled
                else -> !safe.appNotificationsEnabled
            }
        }.map { it.id }
        disabledEvents.forEach(::clearEvent)
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString(KEY_DISPLAY_STYLE, safe.displayStyle.name)
            .putInt(KEY_DURATION_SECONDS, safe.durationSeconds)
            .putString(KEY_QUEUE_BEHAVIOR, safe.queueBehavior.name)
            .putString(KEY_PRIVACY_MODE, safe.privacyMode.name)
            .putString(KEY_ANIMATION_STYLE, safe.animationStyle.name)
            .putBoolean(KEY_CALLS_ENABLED, safe.callsEnabled)
            .putBoolean(KEY_ALARMS_ENABLED, safe.alarmsEnabled)
            .putBoolean(KEY_MESSAGES_ENABLED, safe.messagesEnabled)
            .putBoolean(KEY_APPS_ENABLED, safe.appNotificationsEnabled)
            .putBoolean(KEY_SYSTEM_ENABLED, safe.systemAlertsEnabled)
            .apply()
        // A duration change applies to the currently visible notification from this moment.
        rescheduleSelectedNotification()
    }

    private fun loadNotificationPreferences(prefs: android.content.SharedPreferences): NotificationPreferences {
        fun <T : Enum<T>> enumValue(key: String, fallback: T, values: Array<T>): T {
            val raw = prefs.getString(key, null) ?: return fallback
            return values.firstOrNull { it.name == raw } ?: fallback
        }
        return NotificationPreferences(
            displayStyle = enumValue(KEY_DISPLAY_STYLE, NotificationDisplayStyle.COMPACT, NotificationDisplayStyle.entries.toTypedArray()),
            durationSeconds = prefs.getInt(KEY_DURATION_SECONDS, 5).coerceIn(2, 10),
            queueBehavior = enumValue(KEY_QUEUE_BEHAVIOR, NotificationQueueBehavior.ARRIVAL_ORDER, NotificationQueueBehavior.entries.toTypedArray()),
            privacyMode = enumValue(KEY_PRIVACY_MODE, NotificationPrivacyMode.FULL_PREVIEW, NotificationPrivacyMode.entries.toTypedArray()),
            animationStyle = enumValue(KEY_ANIMATION_STYLE, NotificationAnimationStyle.LIQUID_MORPH, NotificationAnimationStyle.entries.toTypedArray()),
            callsEnabled = prefs.getBoolean(KEY_CALLS_ENABLED, true),
            alarmsEnabled = prefs.getBoolean(KEY_ALARMS_ENABLED, true),
            messagesEnabled = prefs.getBoolean(KEY_MESSAGES_ENABLED, true),
            appNotificationsEnabled = prefs.getBoolean(KEY_APPS_ENABLED, true),
            systemAlertsEnabled = prefs.getBoolean(KEY_SYSTEM_ENABLED, true)
        )
    }

    fun updateServiceState(state: IslandServiceState) {
        serviceState = state
    }

    fun updateDisplayOn(isOn: Boolean) {
        displayOn = isOn
    }

    fun updateCameraRadius(radiusPx: Float?, density: Float) {
        cameraRadiusDp = if (radiusPx != null && radiusPx > 0f && density > 0f) {
            (radiusPx / density).coerceIn(3f, 18f)
        } else {
            7f
        }
    }

    fun isNotificationPackageBlocked(context: Context, packageName: String): Boolean {
        return getNotificationBlacklist(context).contains(packageName)
    }

    fun getNotificationBlacklist(context: Context): Set<String> {
        return try {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getStringSet(KEY_NOTIFICATION_BLACKLIST, emptySet())
                .orEmpty()
                .toSet()
        } catch (error: RuntimeException) {
            Log.e(TAG, "Unable to load notification blacklist preferences", error)
            emptySet()
        }
    }

    fun setNotificationBlacklist(context: Context, packageNames: Set<String>) {
        val safePackageNames = packageNames.toSet()
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putStringSet(KEY_NOTIFICATION_BLACKLIST, safePackageNames)
            .apply()
        activeEvents
            .filter { it.kind == IslandEventKind.NOTIFICATION && it.sourcePackage in safePackageNames }
            .map { it.id }
            .forEach(::clearEvent)
    }

    fun nextId(): Long = ids.incrementAndGet()

    fun setTopOffset(context: Context, value: Int) {
        val safeValue = value.coerceIn(0, 24)
        topOffsetDp = safeValue
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_TOP_OFFSET, safeValue)
            .apply()
    }

    /** Add a notification to the in-memory queue. Only the selected item receives a reading timer. */
    fun postTemporary(event: IslandEvent) {
        val previousSelection = selectedNotificationKey
        removeEventByKey(event.key, reschedule = false)
        activeEvents.add(event)
        if (event.kind == IslandEventKind.NOTIFICATION) {
            val selected = activeEvents.firstOrNull { it.key == previousSelection }
            val nextKey = when {
                selected == null -> chooseNextNotification(preferredPackage = null)?.key
                event.priority > selected.priority -> event.key // Calls and critical alerts preempt the ordinary queue.
                else -> previousSelection
            }
            if (nextKey != selectedNotificationKey) setSelectedNotification(nextKey)
            trimNotificationQueue()
        } else {
            val selected = activeEvents.firstOrNull { it.kind == IslandEventKind.NOTIFICATION && it.key == selectedNotificationKey }
            if (selected != null && event.priority > selected.priority) pauseSelectedNotificationTimer()
            if (event.durationMs != Long.MAX_VALUE) scheduleExpiry(event.id, event.durationMs)
        }
    }

    fun clearEvent(id: Long? = null) {
        val oldSelection = selectedNotificationKey
        val removed = if (id == null) {
            activeEvents.toList().also { activeEvents.clear() }
        } else {
            activeEvents.filter { it.id == id }.also { matches ->
                activeEvents.removeAll(matches.toSet())
            }
        }
        removed.forEach { event ->
            expiryTasks.remove(event.id)?.let(mainHandler::removeCallbacks)
        }
        if (id == null) {
            selectedNotificationKey = null
            return
        }
        if (removed.any { it.kind == IslandEventKind.NOTIFICATION && it.key == oldSelection }) {
            val previousPackage = removed.firstOrNull { it.key == oldSelection }?.sourcePackage
            setSelectedNotification(chooseNextNotification(previousPackage)?.key)
        } else if (activeEvents.none { it.kind == IslandEventKind.NOTIFICATION && it.key == selectedNotificationKey }) {
            setSelectedNotification(chooseNextNotification(null)?.key)
        } else {
            // A higher-priority non-notification event may have temporarily covered the queue.
            rescheduleSelectedNotification()
        }
    }

    fun removeNotification(key: String) {
        removeEventByKey(key)
    }

    fun updateNotificationDecoration(
        key: String,
        source: String,
        sourceIcon: android.graphics.Bitmap?,
        sourceAccentArgb: Int?
    ) {
        val index = activeEvents.indexOfLast {
            it.kind == IslandEventKind.NOTIFICATION && it.key == key
        }
        if (index < 0) return

        val event = activeEvents[index]
        if (event.source == source && event.sourceIcon === sourceIcon && event.sourceAccentArgb == sourceAccentArgb) return
        activeEvents[index] = event.copy(source = source, sourceIcon = sourceIcon, sourceAccentArgb = sourceAccentArgb)
    }

    fun notificationsFromSamePackage(packageName: String?): List<IslandEvent> {
        if (packageName.isNullOrBlank()) return emptyList()
        return orderedNotifications().filter { it.sourcePackage == packageName }
    }

    /** Related previews follow Android's native group key first, then the user's app grouping choice. */
    fun relatedNotifications(event: IslandEvent): List<IslandEvent> {
        val notifications = orderedNotifications()
        val appGroupingEnabled = notificationPreferences.queueBehavior == NotificationQueueBehavior.GROUP_BY_APP ||
            notificationPreferences.queueBehavior == NotificationQueueBehavior.SMART_GROUPING
        return when {
            appGroupingEnabled && !event.sourcePackage.isNullOrBlank() ->
                notifications.filter { it.sourcePackage == event.sourcePackage }
            !event.groupKey.isNullOrBlank() ->
                notifications.filter { it.sourcePackage == event.sourcePackage && it.groupKey == event.groupKey }
            else -> listOf(event)
        }
    }

    fun browseNotifications(direction: Int) {
        val notifications = orderedNotifications()
        if (notifications.size < 2) return
        val currentIndex = notifications.indexOfFirst { it.key == selectedNotificationKey }
            .let { if (it < 0) notifications.lastIndex else it }
        val nextIndex = (currentIndex + direction).mod(notifications.size)
        setSelectedNotification(notifications[nextIndex].key)
    }

    fun selectNotification(key: String) {
        if (activeEvents.none { it.kind == IslandEventKind.NOTIFICATION && it.key == key }) return
        setSelectedNotification(key)
    }

    fun dismissSelectedNotification(): Boolean {
        val selected = activeEvents.firstOrNull {
            it.kind == IslandEventKind.NOTIFICATION && it.key == selectedNotificationKey
        } ?: return false
        // Urgent and ongoing events are source-controlled; ordinary alerts can be swiped away.
        if (!IslandEventCoordinator.canSwipeDismiss(selected)) return false
        clearEvent(selected.id)
        return true
    }

    fun updateBatteryState(state: BatteryState) {
        if (batteryState != state) batteryState = state
    }

    fun updateMedia(snapshot: MediaSnapshot?) {
        media = snapshot
        AudioReactiveEngine.onMediaChanged(snapshot?.isPlaying == true)
    }

    /** Apply a late-loaded artwork bitmap only while the same media item is still active. */
    fun updateMediaArtwork(mediaKey: String, artwork: android.graphics.Bitmap) {
        val current = media ?: return
        if (current.mediaKey != mediaKey || current.artwork === artwork) return
        media = current.copy(artwork = artwork)
    }

    fun updateAudioReactiveFrame(frame: AudioReactiveFrame) {
        audioReactiveFrame = frame
    }

    fun updateAudioReactiveStatus(status: AudioReactiveStatus) {
        audioReactiveStatus = status
    }

    /** Apply asynchronous artwork colours only while the matching bitmap remains active. */
    fun updateMediaPalette(artwork: android.graphics.Bitmap, accentArgb: Int, ambientArgb: Int) {
        val current = media ?: return
        if (current.artwork !== artwork) return
        if (current.accentArgb == accentArgb && current.ambientArgb == ambientArgb) return
        media = current.copy(accentArgb = accentArgb, ambientArgb = ambientArgb)
    }

    fun clearAll() {
        clearEvent()
        updateMedia(null)
    }

    private fun trimNotificationQueue() {
        while (activeEvents.count { it.kind == IslandEventKind.NOTIFICATION } > MAX_QUEUED_NOTIFICATIONS) {
            val oldestWaiting = activeEvents
                .filter { it.kind == IslandEventKind.NOTIFICATION && it.key != selectedNotificationKey }
                .minByOrNull { it.id }
                ?: break
            activeEvents.remove(oldestWaiting)
            expiryTasks.remove(oldestWaiting.id)?.let(mainHandler::removeCallbacks)
            Log.w(TAG, "Notification queue limit reached; discarded oldest waiting item from ${oldestWaiting.source}")
        }
    }

    private fun scheduleExpiry(id: Long, durationMs: Long) {
        expiryTasks.remove(id)?.let(mainHandler::removeCallbacks)
        val expiry = Runnable { clearEvent(id) }
        expiryTasks[id] = expiry
        mainHandler.postDelayed(expiry, durationMs.coerceAtLeast(1L))
    }

    private fun setSelectedNotification(key: String?) {
        if (selectedNotificationKey == key) return
        pauseSelectedNotificationTimer()
        selectedNotificationKey = key
        rescheduleSelectedNotification()
    }

    private fun pauseSelectedNotificationTimer() {
        val current = activeEvents.firstOrNull { it.kind == IslandEventKind.NOTIFICATION && it.key == selectedNotificationKey }
            ?: return
        expiryTasks.remove(current.id)?.let(mainHandler::removeCallbacks)
    }

    private fun rescheduleSelectedNotification() {
        val current = activeEvents.firstOrNull { it.kind == IslandEventKind.NOTIFICATION && it.key == selectedNotificationKey }
            ?: return
        expiryTasks.remove(current.id)?.let(mainHandler::removeCallbacks)
        if (current.durationMs == Long.MAX_VALUE) return
        val duration = notificationPreferences.durationMs
        scheduleExpiry(current.id, duration)
    }

    private fun orderedNotifications(): List<IslandEvent> {
        val items = activeEvents.filter { it.kind == IslandEventKind.NOTIFICATION }
        return when (notificationPreferences.queueBehavior) {
            NotificationQueueBehavior.ARRIVAL_ORDER -> items.sortedBy { it.id }
            NotificationQueueBehavior.PRIORITY_FIRST -> items.sortedWith(compareByDescending<IslandEvent> { it.priority }.thenBy { it.id })
            NotificationQueueBehavior.GROUP_BY_APP, NotificationQueueBehavior.SMART_GROUPING -> {
                val selectedPackage = items.firstOrNull { it.key == selectedNotificationKey }?.sourcePackage
                items.sortedWith(compareBy<IslandEvent> { if (selectedPackage != null && it.sourcePackage == selectedPackage) 0 else 1 }.thenByDescending { it.priority }.thenBy { it.id })
            }
        }
    }

    private fun chooseNextNotification(preferredPackage: String?): IslandEvent? {
        val items = activeEvents.filter { it.kind == IslandEventKind.NOTIFICATION }
        if (items.isEmpty()) return null
        return when (notificationPreferences.queueBehavior) {
            NotificationQueueBehavior.ARRIVAL_ORDER -> items.minByOrNull { it.id }
            NotificationQueueBehavior.PRIORITY_FIRST -> items.sortedWith(compareByDescending<IslandEvent> { it.priority }.thenBy { it.id }).firstOrNull()
            NotificationQueueBehavior.GROUP_BY_APP, NotificationQueueBehavior.SMART_GROUPING -> {
                val samePackage = items.filter { preferredPackage != null && it.sourcePackage == preferredPackage }
                (samePackage.ifEmpty { items }).minByOrNull { it.id }
            }
        }
    }

    private fun removeEventByKey(key: String, reschedule: Boolean = true) {
        val matching = activeEvents.filter { it.key == key }
        if (matching.isEmpty()) return
        val wasSelected = matching.any { it.key == selectedNotificationKey }
        matching.forEach { event ->
            activeEvents.remove(event)
            expiryTasks.remove(event.id)?.let(mainHandler::removeCallbacks)
        }
        if (wasSelected) {
            setSelectedNotification(chooseNextNotification(null)?.key)
        } else if (reschedule) {
            rescheduleSelectedNotification()
        }
    }

    private const val MAX_QUEUED_NOTIFICATIONS = 24
    private const val PREFS_NAME = "stealth_island_preferences"
    private const val KEY_TOP_OFFSET = "top_offset_dp"
    private const val KEY_NOTIFICATION_BLACKLIST = "notification_blacklist"
    private const val KEY_DISPLAY_STYLE = "notification_display_style"
    private const val KEY_DURATION_SECONDS = "notification_duration_seconds"
    private const val KEY_QUEUE_BEHAVIOR = "notification_queue_behavior"
    private const val KEY_PRIVACY_MODE = "notification_privacy_mode"
    private const val KEY_ANIMATION_STYLE = "notification_animation_style"
    private const val KEY_CALLS_ENABLED = "notification_calls_enabled"
    private const val KEY_ALARMS_ENABLED = "notification_alarms_enabled"
    private const val KEY_MESSAGES_ENABLED = "notification_messages_enabled"
    private const val KEY_APPS_ENABLED = "notification_apps_enabled"
    private const val KEY_SYSTEM_ENABLED = "notification_system_enabled"
    private const val TAG = "StealthIsland"
}
