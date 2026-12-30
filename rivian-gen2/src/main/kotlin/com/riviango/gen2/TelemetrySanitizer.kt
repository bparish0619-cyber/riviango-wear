package com.riviango.gen2

/**
 * Clean telemetry snapshot used by the watch UI, Tile, and Watch Face Complications.
 *
 * Unlike RivianGo Wear v1.0.0 (`WearTelemetryCache`), uninitialized state uses `null`
 * instead of fabricated demo values (`85%`, `275 mi`, `12,450 mi`).
 */
data class TelemetrySnapshot(
    val vehicleId: String? = null,
    val powerState: String? = null,
    val batteryLevelPercent: Double? = null,
    val batteryLimitPercent: Int? = null,
    val rangeKm: Double? = null,
    val cabinTempCelsius: Double? = null,
    val targetTempCelsius: Double? = null,
    val isLocked: Boolean? = null,
    val isCharging: Boolean = false,
    val isRearWindowClosed: Boolean? = null,
    val tirePressureFrontLeftBar: Double? = null,
    val tirePressureFrontRightBar: Double? = null,
    val tirePressureRearLeftBar: Double? = null,
    val tirePressureRearRightBar: Double? = null,
    val gpsSpeedMetersPerSecond: Double? = null,
    val lastSyncedEpochMs: Long? = null,
) {
    val hasValidData: Boolean
        get() = batteryLevelPercent != null && lastSyncedEpochMs != null

    companion object {
        val EMPTY = TelemetrySnapshot()
    }
}

/**
 * Sanitizes Gen 2 & R2 vehicle telemetry anomalies reported by the Rivian community:
 *
 * 1. **R2 wakeup 0% / 0 km blip**: On wake transition from `sleep`/`standby`, R2 occasionally
 *    emits a transient `batteryLevel = 0.0` and `distanceToEmpty = 0.0` frame before the BMS
 *    publishes real readings. We preserve the previous healthy values until valid readings arrive.
 * 2. **Parallax tire pressure `0xFF` fill value (6.38 bar)**: Parallax encodes "not available" as
 *    `0xFF * 0.025 = 6.375` (~6.38 bar). Any reading > [MAX_PLAUSIBLE_TIRE_PRESSURE_BAR] (6.0 bar)
 *    or <= 0 is dropped in favor of the last known good value.
 * 3. **Implausible GNSS speed spikes**: Drops position fixes exceeding [MAX_PLAUSIBLE_SPEED_MPS]
 *    (70 m/s ≈ 157 mph).
 */
object TelemetrySanitizer {

    /** 6.0 bar (~87 PSI) sits well above any R1/R2 tire and below the 6.375 bar (0xFF) fill value. */
    const val MAX_PLAUSIBLE_TIRE_PRESSURE_BAR = 6.0

    /** 70 m/s (~157 mph) filters corrupt Parallax GNSS speed bursts. */
    const val MAX_PLAUSIBLE_SPEED_MPS = 70.0

    private val SLEEP_STATES = setOf("sleep", "standby", "sleeping")

    fun merge(
        previous: TelemetrySnapshot,
        incoming: TelemetrySnapshot,
    ): TelemetrySnapshot {
        val isWakeupBlip = isLikelyR2WakeupBlip(previous, incoming)

        val battery = when {
            isWakeupBlip -> previous.batteryLevelPercent
            incoming.batteryLevelPercent != null && incoming.batteryLevelPercent in 0.0..100.0 ->
                incoming.batteryLevelPercent
            else -> previous.batteryLevelPercent
        }

        val rangeKm = when {
            isWakeupBlip -> previous.rangeKm
            incoming.rangeKm != null && incoming.rangeKm >= 0.0 -> incoming.rangeKm
            else -> previous.rangeKm
        }

        return incoming.copy(
            vehicleId = incoming.vehicleId ?: previous.vehicleId,
            powerState = incoming.powerState ?: previous.powerState,
            batteryLevelPercent = battery,
            batteryLimitPercent = incoming.batteryLimitPercent?.takeIf { it in 50..100 }
                ?: previous.batteryLimitPercent,
            rangeKm = rangeKm,
            cabinTempCelsius = incoming.cabinTempCelsius ?: previous.cabinTempCelsius,
            targetTempCelsius = incoming.targetTempCelsius ?: previous.targetTempCelsius,
            isLocked = incoming.isLocked ?: previous.isLocked,
            isRearWindowClosed = incoming.isRearWindowClosed ?: previous.isRearWindowClosed,
            tirePressureFrontLeftBar = sanitizeTireBar(
                incoming.tirePressureFrontLeftBar,
                previous.tirePressureFrontLeftBar,
            ),
            tirePressureFrontRightBar = sanitizeTireBar(
                incoming.tirePressureFrontRightBar,
                previous.tirePressureFrontRightBar,
            ),
            tirePressureRearLeftBar = sanitizeTireBar(
                incoming.tirePressureRearLeftBar,
                previous.tirePressureRearLeftBar,
            ),
            tirePressureRearRightBar = sanitizeTireBar(
                incoming.tirePressureRearRightBar,
                previous.tirePressureRearRightBar,
            ),
            gpsSpeedMetersPerSecond = sanitizeSpeed(
                incoming.gpsSpeedMetersPerSecond,
                previous.gpsSpeedMetersPerSecond,
            ),
            lastSyncedEpochMs = incoming.lastSyncedEpochMs ?: previous.lastSyncedEpochMs,
        )
    }

    fun isPlausibleTirePressureBar(bar: Double?): Boolean =
        bar != null && bar > 0.0 && bar <= MAX_PLAUSIBLE_TIRE_PRESSURE_BAR

    private fun sanitizeTireBar(incoming: Double?, previous: Double?): Double? =
        if (isPlausibleTirePressureBar(incoming)) incoming else previous

    private fun sanitizeSpeed(incoming: Double?, previous: Double?): Double? =
        if (incoming != null && incoming in 0.0..MAX_PLAUSIBLE_SPEED_MPS) incoming else previous

    private fun isLikelyR2WakeupBlip(previous: TelemetrySnapshot, incoming: TelemetrySnapshot): Boolean {
        val prevHealthySoc = (previous.batteryLevelPercent ?: 0.0) > 5.0
        val prevHealthyRange = (previous.rangeKm ?: 0.0) > 10.0
        val incomingZeroSoc = incoming.batteryLevelPercent == 0.0
        val incomingZeroRange = incoming.rangeKm == null || incoming.rangeKm == 0.0
        val wasAsleepOrUnknown = previous.powerState == null ||
            previous.powerState.lowercase() in SLEEP_STATES ||
            incoming.powerState?.lowercase() in SLEEP_STATES

        return prevHealthySoc && prevHealthyRange && incomingZeroSoc && incomingZeroRange && wasAsleepOrUnknown
    }
}
