package com.stealthisland.app.core

/** Battery charging lifecycle, kept separate from foreground island activity ownership. */
enum class BatteryChargeState {
    CHARGING,
    CONNECTED_NOT_CHARGING,
    DISCONNECTED,
    FULL,
    UNKNOWN
}

/** Fast charging is intentionally UNKNOWN unless a reliable documented source is available. */
enum class BatteryChargeSpeed {
    NORMAL,
    FAST,
    UNKNOWN
}

enum class BatterySeverity {
    NORMAL,
    LOW,
    CRITICAL,
    UNKNOWN
}

enum class BatteryPowerSource {
    AC,
    USB,
    WIRELESS,
    DOCK
}

/** Normalized Android capacity-level signals. Null means unavailable or unsupported. */
enum class BatteryCapacitySignal {
    NORMAL,
    LOW,
    CRITICAL
}

data class BatteryState(
    val percentage: Int? = null,
    val chargeState: BatteryChargeState = BatteryChargeState.UNKNOWN,
    val isPlugged: Boolean? = null,
    val chargingSpeed: BatteryChargeSpeed = BatteryChargeSpeed.UNKNOWN,
    val severity: BatterySeverity = BatterySeverity.UNKNOWN,
    val powerSource: BatteryPowerSource? = null,
    val estimatedChargeTimeRemainingMs: Long? = null,
    val batterySaverEnabled: Boolean? = null,
) {
    companion object {
        val UNKNOWN = BatteryState()
    }
}

/**
 * Resolves severity from Android's capacity-level signal when available. On devices that do not
 * expose that signal, critical is entered at <=5% and held until >=7% (hysteresis). ACTION_BATTERY_LOW
 * is represented by [systemLow]; it is not treated as proof of imminent shutdown.
 */
internal object BatterySeverityResolver {
    const val CRITICAL_ENTER_PERCENT = 5
    const val CRITICAL_EXIT_PERCENT = 7

    fun resolve(
        capacitySignal: BatteryCapacitySignal?,
        percentage: Int?,
        systemLow: Boolean,
        previous: BatterySeverity,
    ): BatterySeverity {
        capacitySignal?.let { signal ->
            return when (signal) {
                BatteryCapacitySignal.CRITICAL -> BatterySeverity.CRITICAL
                BatteryCapacitySignal.LOW -> BatterySeverity.LOW
                BatteryCapacitySignal.NORMAL -> BatterySeverity.NORMAL
            }
        }

        val safePercentage = percentage?.coerceIn(0, 100)
        if (previous == BatterySeverity.CRITICAL &&
            (safePercentage == null || safePercentage < CRITICAL_EXIT_PERCENT)
        ) {
            return BatterySeverity.CRITICAL
        }
        if (safePercentage == null && previous == BatterySeverity.LOW) {
            return BatterySeverity.LOW
        }
        if (safePercentage != null && safePercentage <= CRITICAL_ENTER_PERCENT) {
            return BatterySeverity.CRITICAL
        }
        if (systemLow) return BatterySeverity.LOW
        return if (safePercentage == null) BatterySeverity.UNKNOWN else BatterySeverity.NORMAL
    }
}
