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
    fun urgentCallRemainsAheadOfNewerOrdinaryNotification() {
        val message = event(id = 1L, priority = IslandEventCoordinator.NOTIFICATION_PRIORITY)
        val call = event(id = 2L, priority = IslandEventCoordinator.CALL_PRIORITY)
        val newerMessage = event(id = 3L, priority = IslandEventCoordinator.NOTIFICATION_PRIORITY)

        val selected = IslandEventCoordinator.preferredNotification(
            notifications = listOf(message, call, newerMessage),
            selectedKey = newerMessage.key
        )

        assertTrue(selected === call)
    }

    @Test
    fun userSelectionIsPreservedWhenNoHigherPriorityNotificationExists() {
        val older = event(id = 1L, priority = IslandEventCoordinator.NOTIFICATION_PRIORITY)
        val selected = event(id = 2L, priority = IslandEventCoordinator.NOTIFICATION_PRIORITY)

        val result = IslandEventCoordinator.preferredNotification(
            notifications = listOf(older, selected),
            selectedKey = older.key
        )

        assertTrue(result === older)
    }

    @Test
    fun equalPrioritySelectionUsesTheLaterEvent() {
        val previous = event(id = 1L, priority = IslandEventCoordinator.NOTIFICATION_PRIORITY)
        val newest = event(id = 2L, priority = IslandEventCoordinator.NOTIFICATION_PRIORITY)

        assertTrue(IslandEventCoordinator.preferredEvent(previous, newest) === newest)
    }


    @Test
    fun ordinaryMessageCanBeSwipeDismissed() {
        val message = event(id = 4L, priority = IslandEventCoordinator.NOTIFICATION_PRIORITY)
        assertTrue(IslandEventCoordinator.canSwipeDismiss(message))
    }

    @Test
    fun callAndAlarmCannotBeSwipeDismissed() {
        val call = event(id = 5L, priority = IslandEventCoordinator.CALL_PRIORITY).copy(
            notificationType = IslandNotificationType.CALL
        )
        val alarm = event(id = 6L, priority = IslandEventCoordinator.TIMER_COMPLETION_PRIORITY).copy(
            notificationType = IslandNotificationType.ALARM
        )
        assertFalse(IslandEventCoordinator.canSwipeDismiss(call))
        assertFalse(IslandEventCoordinator.canSwipeDismiss(alarm))
    }

    @Test
    fun ongoingFileTransferCannotBeSwipeDismissed() {
        val download = event(id = 7L, priority = IslandEventCoordinator.NOTIFICATION_PRIORITY).copy(
            notificationType = IslandNotificationType.FILE,
            ongoing = true
        )
        assertFalse(IslandEventCoordinator.canSwipeDismiss(download))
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
