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
