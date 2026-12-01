package com.stealthisland.app.core

/** Small, deterministic policy so event priority can be tested independently of Android UI. */
object IslandEventCoordinator {
    const val CALL_PRIORITY = 100
    const val SYSTEM_WARNING_PRIORITY = 90
    const val TIMER_COMPLETION_PRIORITY = 80
    const val NOTIFICATION_PRIORITY = 60
    const val CHARGING_PRIORITY = 40
    const val DEMO_PRIORITY = 80

    fun shouldReplace(activePriority: Int?, incomingPriority: Int): Boolean =
        activePriority == null || incomingPriority >= activePriority

    fun preferredEvent(first: IslandEvent, second: IslandEvent): IslandEvent =
        if (shouldReplace(first.priority, second.priority)) second else first

    /**
     * Resolve the foreground event without allowing battery/charging events to preempt an
     * existing activity. The ordering among every non-charging event is intentionally the same
     * as the previous IslandEventBus.currentEvent implementation.
     */
    fun preferredForegroundEvent(
        events: List<IslandEvent>,
        selectedNotificationKey: String?,
        mediaActive: Boolean,
    ): IslandEvent? {
        val foregroundEvents = events.filter { it.kind != IslandEventKind.CHARGING }
        val notifications = foregroundEvents.filter { it.kind == IslandEventKind.NOTIFICATION }
        val selectedNotification = preferredNotification(
            notifications = notifications,
            selectedKey = selectedNotificationKey,
        )
        val highestOtherEvent = foregroundEvents
            .filter { it.kind != IslandEventKind.NOTIFICATION }
            .maxWithOrNull(compareBy<IslandEvent> { it.priority }.thenBy { it.id })

        val preferredForeground = when {
            selectedNotification == null -> highestOtherEvent
            highestOtherEvent == null -> selectedNotification
            else -> preferredEvent(highestOtherEvent, selectedNotification)
        }
        if (preferredForeground != null) return preferredForeground
        if (mediaActive) return null

        // Charging remains eligible only when there is no media or other foreground owner.
        return events.asSequence()
            .filter { it.kind == IslandEventKind.CHARGING }
            .maxWithOrNull(compareBy<IslandEvent> { it.priority }.thenBy { it.id })
    }

    /** Charging events never interrupt the currently selected notification's reading timer. */
    fun shouldPauseNotificationTimerFor(
        event: IslandEvent,
        selectedNotificationPriority: Int?,
    ): Boolean = event.kind != IslandEventKind.CHARGING &&
        selectedNotificationPriority != null &&
        event.priority > selectedNotificationPriority

    /** Removing a charging event must not restart a notification's already-running timer. */
    fun shouldResetNotificationTimerAfterRemoval(removedEvents: List<IslandEvent>): Boolean =
        removedEvents.isEmpty() || removedEvents.any { it.kind != IslandEventKind.CHARGING }

    /** A new selected queue item receives its normal reading timer after selection changes. */
    fun shouldStartNotificationTimer(previousKey: String?, nextKey: String?): Boolean =
        nextKey != null && previousKey != nextKey

    /** Calls and alarms are source-controlled surfaces; they are never dismissed by a swipe. */
    fun canSwipeDismiss(event: IslandEvent): Boolean =
        event.kind == IslandEventKind.NOTIFICATION &&
            !event.ongoing &&
            event.notificationType != IslandNotificationType.CALL &&
            event.notificationType != IslandNotificationType.ALARM &&
            event.priority < CALL_PRIORITY

    /**
     * Keep urgent notifications (especially calls) ahead of ordinary messages,
     * while still allowing the user to browse notifications of equal/lower priority.
     */
    fun preferredNotification(
        notifications: List<IslandEvent>,
        selectedKey: String?
    ): IslandEvent? {
        if (notifications.isEmpty()) return null
        val selected = notifications.firstOrNull { it.key == selectedKey }
            ?: notifications.last()
        val highestPriority = notifications.maxWithOrNull(
            compareBy<IslandEvent> { it.priority }.thenBy { it.id }
        ) ?: return selected
        return if (highestPriority.priority > selected.priority) highestPriority else selected
    }
}
