package com.stealthisland.app.core

import org.junit.Assert.assertEquals
import org.junit.Test

class NotificationPreferencesTest {
    @Test
    fun defaultNotificationPresentationUsesFiveSeconds() {
        assertEquals(5_000L, NotificationPreferences().durationMs)
    }

    @Test
    fun notificationDurationIsClampedToTwoThroughTenSeconds() {
        assertEquals(2_000L, NotificationPreferences(durationSeconds = 0).durationMs)
        assertEquals(2_000L, NotificationPreferences(durationSeconds = 1).durationMs)
        assertEquals(10_000L, NotificationPreferences(durationSeconds = 11).durationMs)
        assertEquals(10_000L, NotificationPreferences(durationSeconds = 60).durationMs)
    }
}
