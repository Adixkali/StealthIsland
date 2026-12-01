package com.stealthisland.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
    fun mediaRetainsOwnershipWhenChargingStartsOrDisconnects() {
        val chargingStarted = event(id = 20L, priority = IslandEventCoordinator.CHARGING_PRIORITY)
            .copy(kind = IslandEventKind.CHARGING, key = "charging-start")
        val chargingDisconnected = chargingStarted.copy(id = 21L, key = "charging-disconnect")

        listOf(chargingStarted, chargingDisconnected).forEach { charging ->
            assertNull(
                IslandEventCoordinator.preferredForegroundEvent(
                    events = listOf(charging),
                    selectedNotificationKey = null,
                    mediaActive = true,
                )
            )
        }
    }

    @Test
    fun mediaRetainsOwnershipDuringLowAndCriticalBatteryEvents() {
        val lowBattery = event(id = 22L, priority = IslandEventCoordinator.SYSTEM_WARNING_PRIORITY)
            .copy(kind = IslandEventKind.CHARGING, key = "low-battery")
        val criticalBattery = lowBattery.copy(id = 23L, key = "critical-battery")

        listOf(lowBattery, criticalBattery).forEach { batteryEvent ->
            assertNull(
                IslandEventCoordinator.preferredForegroundEvent(
                    events = listOf(batteryEvent),
                    selectedNotificationKey = null,
                    mediaActive = true,
                )
            )
        }
    }

    @Test
    fun chargingRemainsEligibleWhenNoOtherForegroundOwnerExists() {
        val charging = event(id = 24L, priority = IslandEventCoordinator.CHARGING_PRIORITY)
            .copy(kind = IslandEventKind.CHARGING)
        assertTrue(
            IslandEventCoordinator.preferredForegroundEvent(
                events = listOf(charging),
                selectedNotificationKey = null,
                mediaActive = false,
            ) === charging
        )
    }

    @Test
    fun callsRetainForegroundPriorityOverChargingEvenWhenChargingHasHigherPriority() {
        val call = event(id = 25L, priority = IslandEventCoordinator.CALL_PRIORITY)
            .copy(notificationType = IslandNotificationType.CALL)
        val criticalBattery = event(id = 26L, priority = IslandEventCoordinator.SYSTEM_WARNING_PRIORITY)
            .copy(kind = IslandEventKind.CHARGING)

        assertTrue(
            IslandEventCoordinator.preferredForegroundEvent(
                events = listOf(criticalBattery, call),
                selectedNotificationKey = call.key,
                mediaActive = true,
            ) === call
        )
    }

    @Test
    fun ordinaryNotificationRetainsOwnershipOverHigherPriorityBatteryWarning() {
        val notification = event(id = 46L, priority = IslandEventCoordinator.NOTIFICATION_PRIORITY)
        val criticalBattery = event(id = 47L, priority = IslandEventCoordinator.SYSTEM_WARNING_PRIORITY)
            .copy(kind = IslandEventKind.CHARGING)

        assertTrue(
            IslandEventCoordinator.preferredForegroundEvent(
                events = listOf(notification, criticalBattery),
                selectedNotificationKey = notification.key,
                mediaActive = false,
            ) === notification
        )
    }

    @Test
    fun urgentNotificationRetainsExistingPrecedenceOverCharging() {
        val ordinary = event(id = 27L, priority = IslandEventCoordinator.NOTIFICATION_PRIORITY)
        val urgent = event(id = 28L, priority = IslandEventCoordinator.SYSTEM_WARNING_PRIORITY)
            .copy(notificationType = IslandNotificationType.SYSTEM)
        val criticalBattery = event(id = 29L, priority = IslandEventCoordinator.SYSTEM_WARNING_PRIORITY)
            .copy(kind = IslandEventKind.CHARGING)

        assertTrue(
            IslandEventCoordinator.preferredForegroundEvent(
                events = listOf(ordinary, urgent, criticalBattery),
                selectedNotificationKey = ordinary.key,
                mediaActive = true,
            ) === urgent
        )
    }

    @Test
    fun alarmRetainsItsExistingPriorityOverCharging() {
        val message = event(id = 39L, priority = IslandEventCoordinator.NOTIFICATION_PRIORITY)
        val alarm = event(id = 40L, priority = IslandEventCoordinator.TIMER_COMPLETION_PRIORITY)
            .copy(notificationType = IslandNotificationType.ALARM)
        val chargingWarning = event(id = 41L, priority = IslandEventCoordinator.SYSTEM_WARNING_PRIORITY)
            .copy(kind = IslandEventKind.CHARGING)

        assertTrue(
            IslandEventCoordinator.preferredForegroundEvent(
                events = listOf(message, alarm, chargingWarning),
                selectedNotificationKey = message.key,
                mediaActive = true,
            ) === alarm
        )
    }

    @Test
    fun nonChargingEventOrderingMatchesThePreviousResolver() {
        val message = event(id = 30L, priority = IslandEventCoordinator.NOTIFICATION_PRIORITY)
        val call = event(id = 31L, priority = IslandEventCoordinator.CALL_PRIORITY)
            .copy(notificationType = IslandNotificationType.CALL)
        val alarm = event(id = 32L, priority = IslandEventCoordinator.TIMER_COMPLETION_PRIORITY)
            .copy(notificationType = IslandNotificationType.ALARM)
        val systemWarning = event(id = 33L, priority = IslandEventCoordinator.SYSTEM_WARNING_PRIORITY)
            .copy(notificationType = IslandNotificationType.SYSTEM)
        val demo = event(id = 34L, priority = IslandEventCoordinator.DEMO_PRIORITY)
            .copy(kind = IslandEventKind.DEMO)
        val events = listOf(message, call, alarm, systemWarning, demo)

        listOf(null, message.key, call.key, alarm.key, systemWarning.key, "missing-selection").forEach { selectedKey ->
            listOf(false, true).forEach { mediaActive ->
            val selectedNotification = IslandEventCoordinator.preferredNotification(
                notifications = events.filter { it.kind == IslandEventKind.NOTIFICATION },
                selectedKey = selectedKey,
            )
            val highestOtherEvent = events
                .filter { it.kind != IslandEventKind.NOTIFICATION }
                .maxWithOrNull(compareBy<IslandEvent> { it.priority }.thenBy { it.id })
            val previousResult = when {
                selectedNotification == null -> highestOtherEvent
                highestOtherEvent == null -> selectedNotification
                else -> IslandEventCoordinator.preferredEvent(highestOtherEvent, selectedNotification)
            }

            assertTrue(
                IslandEventCoordinator.preferredForegroundEvent(
                    events = events,
                    selectedNotificationKey = selectedKey,
                    mediaActive = mediaActive,
                ) === previousResult
            )
            }
        }
    }

    @Test
    fun chargingEventsDoNotPauseSelectedNotificationTimer() {
        val lowBattery = event(id = 33L, priority = IslandEventCoordinator.SYSTEM_WARNING_PRIORITY)
            .copy(kind = IslandEventKind.CHARGING)
        assertFalse(
            IslandEventCoordinator.shouldPauseNotificationTimerFor(
                event = lowBattery,
                selectedNotificationPriority = IslandEventCoordinator.NOTIFICATION_PRIORITY,
            )
        )
    }

    @Test
    fun chargingExpiryDoesNotResetSelectedNotificationTimer() {
        val charging = event(id = 34L, priority = IslandEventCoordinator.CHARGING_PRIORITY)
            .copy(kind = IslandEventKind.CHARGING)
        assertFalse(IslandEventCoordinator.shouldResetNotificationTimerAfterRemoval(listOf(charging)))
    }

    @Test
    fun nonChargingEventExpiryRetainsExistingNotificationTimerResetBehaviour() {
        val call = event(id = 35L, priority = IslandEventCoordinator.CALL_PRIORITY)
            .copy(kind = IslandEventKind.DEMO)
        assertTrue(IslandEventCoordinator.shouldResetNotificationTimerAfterRemoval(listOf(call)))
    }

    @Test
    fun selectedNotificationExpiryAdvancesQueueAndStartsTheNextTimer() {
        val first = event(id = 36L, priority = IslandEventCoordinator.NOTIFICATION_PRIORITY)
        val next = event(id = 37L, priority = IslandEventCoordinator.NOTIFICATION_PRIORITY)
        val charging = event(id = 38L, priority = IslandEventCoordinator.CHARGING_PRIORITY)
            .copy(kind = IslandEventKind.CHARGING)
        val queue = listOf(first, next)

        val selectedBeforeExpiry = IslandEventCoordinator.preferredNotification(queue, first.key)
        assertTrue(selectedBeforeExpiry === first)
        assertFalse(IslandEventCoordinator.shouldResetNotificationTimerAfterRemoval(listOf(charging)))

        val queueAfterExpiry = queue.filterNot { it.id == first.id }
        val selectedAfterExpiry = IslandEventCoordinator.preferredNotification(queueAfterExpiry, null)
        assertTrue(selectedAfterExpiry === next)
        assertTrue(IslandEventCoordinator.shouldStartNotificationTimer(first.key, next.key))
    }

    @Test
    fun chargingLifecycleDoesNotDisturbQueueTimerAcrossSelectionAdvance() {
        val first = event(id = 42L, priority = IslandEventCoordinator.NOTIFICATION_PRIORITY)
        val next = event(id = 43L, priority = IslandEventCoordinator.NOTIFICATION_PRIORITY)
        val chargingStarted = event(id = 44L, priority = IslandEventCoordinator.CHARGING_PRIORITY)
            .copy(kind = IslandEventKind.CHARGING, key = "charging-start")
        val chargingDisconnected = chargingStarted.copy(id = 45L, key = "charging-disconnect")
        var selectedKey: String? = first.key

        assertFalse(IslandEventCoordinator.shouldPauseNotificationTimerFor(chargingStarted, first.priority))
        assertFalse(IslandEventCoordinator.shouldResetNotificationTimerAfterRemoval(listOf(chargingStarted)))
        assertFalse(IslandEventCoordinator.shouldPauseNotificationTimerFor(chargingDisconnected, first.priority))
        assertFalse(IslandEventCoordinator.shouldResetNotificationTimerAfterRemoval(listOf(chargingDisconnected)))
        assertEquals(first.key, selectedKey)

        // When the selected notification itself expires, the existing queue path selects next.
        val remaining = listOf(first, next).filterNot { it.key == selectedKey }
        val nextEvent = IslandEventCoordinator.preferredNotification(remaining, selectedKey = null)
        val previousKey = selectedKey
        selectedKey = nextEvent?.key

        assertEquals(next.key, selectedKey)
        assertTrue(IslandEventCoordinator.shouldStartNotificationTimer(previousKey, selectedKey))
    }

    @Test
    fun selectedNotificationTimerDoesNotRestartForUnchangedQueueSelection() {
        assertFalse(IslandEventCoordinator.shouldStartNotificationTimer("same", "same"))
        assertFalse(IslandEventCoordinator.shouldStartNotificationTimer("previous", null))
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
