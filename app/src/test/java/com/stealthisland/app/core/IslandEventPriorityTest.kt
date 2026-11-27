package com.stealthisland.app.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IslandEventPriorityTest {
    @Test
    fun higherPriorityEventCanReplaceLowerPriorityEvent() {
        assertTrue(IslandEventCoordinator.shouldReplace(activePriority = 40, incomingPriority = 60))
    }

    @Test
    fun lowerPriorityEventDoesNotReplaceHigherPriorityEvent() {
        assertFalse(IslandEventCoordinator.shouldReplace(activePriority = 60, incomingPriority = 40))
    }

    @Test
    fun equalPriorityEventCanReplaceCurrentEvent() {
        assertTrue(IslandEventCoordinator.shouldReplace(activePriority = 40, incomingPriority = 40))
    }

    @Test
    fun higherPriorityEventWinsDisplaySelection() {
        val notification = event(id = 1L, priority = IslandEventCoordinator.NOTIFICATION_PRIORITY)
        val call = event(id = 2L, priority = IslandEventCoordinator.CALL_PRIORITY)

        assertTrue(IslandEventCoordinator.preferredEvent(notification, call) === call)
    }

    @Test
    fun equalPrioritySelectionUsesTheLaterEvent() {
        val previous = event(id = 1L, priority = IslandEventCoordinator.NOTIFICATION_PRIORITY)
        val newest = event(id = 2L, priority = IslandEventCoordinator.NOTIFICATION_PRIORITY)

        assertTrue(IslandEventCoordinator.preferredEvent(previous, newest) === newest)
    }

    private fun event(id: Long, priority: Int) = IslandEvent(
        id = id,
        key = "event-$id",
        kind = IslandEventKind.NOTIFICATION,
        source = "Test",
        title = "Test event",
        body = "",
        priority = priority,
        durationMs = 1_000L
    )
}
