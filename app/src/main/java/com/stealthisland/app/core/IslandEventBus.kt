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
 * No notification content is persisted or transmitted off-device.
 */
object IslandEventBus {
    private val ids = AtomicLong(0L)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val activeEvents = mutableStateListOf<IslandEvent>()
    private val expiryTasks = mutableMapOf<Long, Runnable>()
    private var selectedNotificationKey by mutableStateOf<String?>(null)

    val currentEvent: IslandEvent?
        get() {
            val selectedNotification = activeEvents
                .filter { it.kind == IslandEventKind.NOTIFICATION }
                .firstOrNull { it.key == selectedNotificationKey }
                ?: activeEvents.lastOrNull { it.kind == IslandEventKind.NOTIFICATION }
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

    var media by mutableStateOf<MediaSnapshot?>(null)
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
            .map { it.sourcePackage }
            .filterNotNull()
            .distinct()
            .forEach(::removeNotificationPackage)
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

    fun postTemporary(event: IslandEvent) {
        removeEventByKey(event.key)
        activeEvents.add(event)
        if (event.kind == IslandEventKind.NOTIFICATION) selectedNotificationKey = event.key
        if (event.durationMs != Long.MAX_VALUE) {
            val expiry = Runnable { clearEvent(event.id) }
            expiryTasks[event.id] = expiry
            mainHandler.postDelayed(expiry, event.durationMs.coerceAtLeast(1L))
        }
    }

    fun clearEvent(id: Long? = null) {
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
        if (activeEvents.none {
                it.kind == IslandEventKind.NOTIFICATION && it.key == selectedNotificationKey
            }
        ) {
            selectedNotificationKey = null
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
        if (event.source == source &&
            event.sourceIcon === sourceIcon &&
            event.sourceAccentArgb == sourceAccentArgb
        ) return
        activeEvents[index] = event.copy(
            source = source,
            sourceIcon = sourceIcon,
            sourceAccentArgb = sourceAccentArgb
        )
    }

    fun browseNotifications(direction: Int) {
        val notifications = activeEvents.filter { it.kind == IslandEventKind.NOTIFICATION }
        if (notifications.size < 2) return
        val currentIndex = notifications.indexOfFirst { it.key == selectedNotificationKey }
            .let { if (it < 0) notifications.lastIndex else it }
        val nextIndex = (currentIndex + direction).mod(notifications.size)
        selectedNotificationKey = notifications[nextIndex].key
    }

    fun updateMedia(snapshot: MediaSnapshot?) {
        media = snapshot
    }

    fun clearAll() {
        clearEvent()
        media = null
    }

    private fun removeEventByKey(key: String) {
        activeEvents.filter { it.key == key }.map { it.id }.forEach(::clearEvent)
    }

    private fun removeNotificationPackage(packageName: String) {
        activeEvents
            .filter { it.kind == IslandEventKind.NOTIFICATION && it.sourcePackage == packageName }
            .map { it.id }
            .forEach(::clearEvent)
    }

    private const val PREFS_NAME = "stealth_island_preferences"
    private const val KEY_TOP_OFFSET = "top_offset_dp"
    private const val KEY_NOTIFICATION_BLACKLIST = "notification_blacklist"
    private const val TAG = "StealthIsland"
}
