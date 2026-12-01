package com.stealthisland.app.core

import org.junit.Assert.assertEquals
import org.junit.Test

class BatteryStateTest {
    @Test
    fun androidCriticalCapacitySignalTakesPrecedence() {
        assertEquals(
            BatterySeverity.CRITICAL,
            BatterySeverityResolver.resolve(
                BatteryCapacitySignal.CRITICAL, 42, false, BatterySeverity.NORMAL
            )
        )
    }

    @Test
    fun androidLowCapacitySignalMapsToLow() {
        assertEquals(
            BatterySeverity.LOW,
            BatterySeverityResolver.resolve(
                BatteryCapacitySignal.LOW, 4, false, BatterySeverity.NORMAL
            )
        )
    }

    @Test
    fun androidNormalCapacitySignalClearsFallbackCritical() {
        assertEquals(
            BatterySeverity.NORMAL,
            BatterySeverityResolver.resolve(
                BatteryCapacitySignal.NORMAL, 4, true, BatterySeverity.CRITICAL
            )
        )
    }

    @Test
    fun fallbackEntersCriticalAtFivePercent() {
        assertEquals(
            BatterySeverity.CRITICAL,
            BatterySeverityResolver.resolve(null, 5, false, BatterySeverity.NORMAL)
        )
    }

    @Test
    fun fallbackHoldsCriticalUntilSevenPercent() {
        assertEquals(
            BatterySeverity.CRITICAL,
            BatterySeverityResolver.resolve(null, 6, false, BatterySeverity.CRITICAL)
        )
        assertEquals(
            BatterySeverity.NORMAL,
            BatterySeverityResolver.resolve(null, 7, false, BatterySeverity.CRITICAL)
        )
    }

    @Test
    fun fallbackUsesSystemLowBroadcastForLowSeverity() {
        assertEquals(
            BatterySeverity.LOW,
            BatterySeverityResolver.resolve(null, 18, true, BatterySeverity.NORMAL)
        )
    }

    @Test
    fun fallbackRetainsCriticalWhenPercentageTemporarilyUnavailable() {
        assertEquals(
            BatterySeverity.CRITICAL,
            BatterySeverityResolver.resolve(null, null, false, BatterySeverity.CRITICAL)
        )
    }

    @Test
    fun unknownPercentageWithoutSystemSignalRemainsUnknown() {
        assertEquals(
            BatterySeverity.UNKNOWN,
            BatterySeverityResolver.resolve(null, null, false, BatterySeverity.UNKNOWN)
        )
    }
}
