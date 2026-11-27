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
}
