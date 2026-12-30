package com.riviango.wear.improvements.ui

import com.riviango.gen2.CabinSurface
import com.riviango.gen2.CommandCategory
import com.riviango.gen2.VehicleCapabilities
import com.riviango.gen2.VehicleCommandSpec

/**
 * Action descriptor for Wear OS Closures / Seats / Climate screens.
 */
data class WatchClosureAction(
    val id: String,
    val label: String,
    val openCommand: VehicleCommandSpec?,
    val closeCommand: VehicleCommandSpec?,
    val isReadOnlyIndicator: Boolean = false,
)

data class WatchSeatZone(
    val surface: CabinSurface,
    val label: String,
    val supportsHeat: Boolean,
    val supportsVent: Boolean,
)

/**
 * Model- and feature-aware Wear OS UI layout builder for R1T, R1S, and R2.
 *
 * Fixes RivianGo Wear v1.0.0's hardcoded R1T closures screen (which showed Gear Tunnel L/R
 * and Tailgate on R1S/R2, showed Windows Open/Close on R2 where `WINDOWS_CMD` is unsupported,
 * and omitted 3rd-row seats on R1S and Pet Mode / Climate Hold on Parallax vehicles).
 */
object VehicleActionLayoutModel {

    fun closuresFor(caps: VehicleCapabilities): List<WatchClosureAction> {
        val actions = mutableListOf<WatchClosureAction>()

        // All Rivian passenger models (R1T, R1S, R2) have a frunk
        actions.add(
            WatchClosureAction(
                id = "frunk",
                label = "Frunk",
                openCommand = VehicleCommandSpec.OpenFrunk,
                closeCommand = VehicleCommandSpec.CloseFrunk,
            ),
        )

        // Rear closure: R1T has unlatch-only Tailgate; R1S & R2 have powered Open/Close Liftgate
        if (caps.hasTailgate && !caps.hasLiftgate) {
            actions.add(
                WatchClosureAction(
                    id = "tailgate",
                    label = "Tailgate",
                    openCommand = VehicleCommandSpec.OpenRearClosure,
                    closeCommand = null,
                ),
            )
        } else if (caps.hasLiftgate) {
            actions.add(
                WatchClosureAction(
                    id = "liftgate",
                    label = "Liftgate",
                    openCommand = VehicleCommandSpec.OpenRearClosure,
                    closeCommand = VehicleCommandSpec.CloseLiftgate,
                ),
            )
        }

        // Gear Tunnel: R1T only
        if (caps.hasGearTunnel) {
            actions.add(
                WatchClosureAction(
                    id = "gear_tunnel_left",
                    label = "Tunnel Left",
                    openCommand = VehicleCommandSpec.ReleaseLeftSideBin,
                    closeCommand = null,
                ),
            )
            actions.add(
                WatchClosureAction(
                    id = "gear_tunnel_right",
                    label = "Tunnel Right",
                    openCommand = VehicleCommandSpec.ReleaseRightSideBin,
                    closeCommand = null,
                ),
            )
        }

        // Charge port door
        if (caps.supportsChargePortDoor) {
            actions.add(
                WatchClosureAction(
                    id = "charge_port",
                    label = "Charge Port",
                    openCommand = VehicleCommandSpec.OpenChargePort,
                    closeCommand = VehicleCommandSpec.CloseChargePort,
                ),
            )
        }

        // Remote windows: gated on WINDOWS_CMD (hidden on R2 where absent)
        if (caps.supportsRemoteWindows) {
            actions.add(
                WatchClosureAction(
                    id = "windows",
                    label = "Windows",
                    openCommand = VehicleCommandSpec.OpenAllWindows,
                    closeCommand = VehicleCommandSpec.CloseAllWindows,
                ),
            )
        }

        // R2 drop-down rear liftgate glass status badge (read-only indicator)
        if (caps.hasRearDropDownWindow) {
            actions.add(
                WatchClosureAction(
                    id = "rear_glass",
                    label = "Rear Glass",
                    openCommand = null,
                    closeCommand = null,
                    isReadOnlyIndicator = true,
                ),
            )
        }

        return actions
    }

    fun seatZonesFor(caps: VehicleCapabilities): List<WatchSeatZone> {
        val zones = mutableListOf(
            WatchSeatZone(CabinSurface.STEERING_WHEEL, "Steering Wheel", supportsHeat = true, supportsVent = false),
            WatchSeatZone(CabinSurface.SEAT_ROW_1_LEFT, "Driver", supportsHeat = true, supportsVent = true),
            WatchSeatZone(CabinSurface.SEAT_ROW_1_RIGHT, "Passenger", supportsHeat = true, supportsVent = true),
            WatchSeatZone(CabinSurface.SEAT_ROW_2_LEFT, "Rear Left", supportsHeat = true, supportsVent = false),
            WatchSeatZone(CabinSurface.SEAT_ROW_2_RIGHT, "Rear Right", supportsHeat = true, supportsVent = false),
        )
        if (caps.hasThirdRowSeats) {
            zones.add(WatchSeatZone(CabinSurface.SEAT_ROW_3_LEFT, "3rd Row Left", supportsHeat = true, supportsVent = false))
            zones.add(WatchSeatZone(CabinSurface.SEAT_ROW_3_RIGHT, "3rd Row Right", supportsHeat = true, supportsVent = false))
        }
        return zones
    }

    fun supportsPetModeControl(caps: VehicleCapabilities): Boolean =
        caps.usesParallax(CommandCategory.COMFORT)

    fun supportsClimateHoldControl(caps: VehicleCapabilities): Boolean =
        caps.usesParallax(CommandCategory.COMFORT)
}

/**
 * Two-step unlock confirmation guard for Wear OS Tiles to prevent accidental sleeve unlocks.
 *
 * Replaces RivianGo Wear v1.0.0's single-tap `RivianTileService` unlock action and removes
 * vampire-drain `WAKE_VEHICLE` calls on tile glance.
 */
class TileUnlockGuard(private val confirmationWindowMs: Long = 5_000L) {
    private var armedUntilEpochMs: Long = 0L

    enum class UnlockTapResult {
        ARMED_AWAITING_CONFIRMATION,
        CONFIRMED_EXECUTE_UNLOCK,
    }

    fun onUnlockButtonTapped(nowEpochMs: Long): UnlockTapResult {
        return if (nowEpochMs <= armedUntilEpochMs) {
            armedUntilEpochMs = 0L
            UnlockTapResult.CONFIRMED_EXECUTE_UNLOCK
        } else {
            armedUntilEpochMs = nowEpochMs + confirmationWindowMs
            UnlockTapResult.ARMED_AWAITING_CONFIRMATION
        }
    }

    fun isArmed(nowEpochMs: Long): Boolean = nowEpochMs <= armedUntilEpochMs

    fun disarm() {
        armedUntilEpochMs = 0L
    }
}
