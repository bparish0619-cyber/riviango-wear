package com.riviango.wear.improvements

import com.riviango.gen2.SupportedFeatureFlags
import com.riviango.gen2.VehicleCapabilities
import com.riviango.gen2.VehicleKeyRecord
import com.riviango.gen2.VehicleModel
import com.riviango.wear.improvements.ble.Gen2BlePairingManager
import com.riviango.wear.improvements.device.WatchOemFamily
import com.riviango.wear.improvements.device.WearDeviceCapabilities
import com.riviango.wear.improvements.ui.TileUnlockGuard
import com.riviango.wear.improvements.ui.VehicleActionLayoutModel
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class WearImprovementsTest {

    @Test
    fun `OEM family detection accurately classifies major Wear OS watches`() {
        assertEquals(WatchOemFamily.SAMSUNG_GALAXY_WATCH, WearDeviceCapabilities.detectOemFamily("samsung", "SM-L705U"))
        assertEquals(WatchOemFamily.SAMSUNG_GALAXY_WATCH, WearDeviceCapabilities.detectOemFamily("samsung", "SM-R960"))
        assertEquals(WatchOemFamily.GOOGLE_PIXEL_WATCH, WearDeviceCapabilities.detectOemFamily("Google", "Pixel Watch 3"))
        assertEquals(WatchOemFamily.ONEPLUS_DUAL_CHIP, WearDeviceCapabilities.detectOemFamily("OnePlus", "OPWWE231"))
        assertEquals(WatchOemFamily.MOBVOI_TICWATCH, WearDeviceCapabilities.detectOemFamily("Mobvoi", "TicWatch Pro 5"))
        assertEquals(WatchOemFamily.XIAOMI_WATCH, WearDeviceCapabilities.detectOemFamily("Xiaomi", "Xiaomi Watch 2 Pro"))
    }

    @Test
    fun `DiscreteRotaryAccumulator produces deterministic steps across watch scroll factors`() {
        val acc = WearDeviceCapabilities.DiscreteRotaryAccumulator(stepThresholdPx = 36f)
        assertEquals(0, acc.onRotaryDelta(20f))
        assertEquals(1, acc.onRotaryDelta(20f)) // total 40 -> 1 step, remainder 4
        assertEquals(0, acc.onRotaryDelta(20f)) // total 24 -> 0
        assertEquals(1, acc.onRotaryDelta(15f)) // total 39 -> 1 step, remainder 3
        assertEquals(-2, acc.onRotaryDelta(-80f)) // total -77 -> -2 steps
        acc.reset()
        assertEquals(0, acc.onRotaryDelta(10f))
    }

    @Test
    fun `VehicleActionLayoutModel adapts closures and seats for R1T, R1S, and R2`() {
        val r1tCaps = VehicleCapabilities(
            model = VehicleModel.R1T,
            modelYear = 2025,
            supportedFeatures = mapOf(
                SupportedFeatureFlags.TAILGATE_CMD to "AVAILABLE",
                SupportedFeatureFlags.SIDE_BIN_NXT_ACT to "AVAILABLE",
                SupportedFeatureFlags.WINDOWS_CMD to "AVAILABLE",
                SupportedFeatureFlags.CHARG_PORT_DOOR_COMMAND to "AVAILABLE",
            ),
        )
        val r1tClosures = VehicleActionLayoutModel.closuresFor(r1tCaps).map { it.id }
        assertTrue(r1tClosures.containsAll(listOf("frunk", "tailgate", "gear_tunnel_left", "gear_tunnel_right", "charge_port", "windows")))
        assertFalse(r1tClosures.contains("liftgate"))
        assertEquals(5, VehicleActionLayoutModel.seatZonesFor(r1tCaps).size) // wheel + 4 seats

        val r1sCaps = VehicleCapabilities(
            model = VehicleModel.R1S,
            modelYear = 2025,
            supportedFeatures = mapOf(
                SupportedFeatureFlags.LIFTGATE_CMD to "AVAILABLE",
                SupportedFeatureFlags.WINDOWS_CMD to "AVAILABLE",
                SupportedFeatureFlags.CHARG_PORT_DOOR_COMMAND to "AVAILABLE",
            ),
        )
        val r1sClosures = VehicleActionLayoutModel.closuresFor(r1sCaps).map { it.id }
        assertTrue(r1sClosures.containsAll(listOf("frunk", "liftgate", "charge_port", "windows")))
        assertFalse(r1sClosures.contains("gear_tunnel_left"))
        assertEquals(7, VehicleActionLayoutModel.seatZonesFor(r1sCaps).size) // wheel + 6 seats (incl 3rd row)

        val r2Caps = VehicleCapabilities(
            model = VehicleModel.R2,
            modelYear = 2026,
            supportedFeatures = mapOf(
                SupportedFeatureFlags.PVS_BD_CMD to "AVAILABLE",
                SupportedFeatureFlags.PVS_COMF_CMD to "AVAILABLE",
                SupportedFeatureFlags.LIFTGATE_CMD to "AVAILABLE",
            ),
        )
        val r2Closures = VehicleActionLayoutModel.closuresFor(r2Caps)
        val r2Ids = r2Closures.map { it.id }
        assertTrue(r2Ids.containsAll(listOf("frunk", "liftgate", "charge_port", "rear_glass")))
        assertFalse(r2Ids.contains("windows"))
        assertFalse(r2Ids.contains("gear_tunnel_left"))
        assertTrue(r2Closures.first { it.id == "rear_glass" }.isReadOnlyIndicator)
        assertTrue(VehicleActionLayoutModel.supportsPetModeControl(r2Caps))
        assertTrue(VehicleActionLayoutModel.supportsClimateHoldControl(r2Caps))
        assertEquals(5, VehicleActionLayoutModel.seatZonesFor(r2Caps).size)
    }

    @Test
    fun `TileUnlockGuard enforces two-step confirmation window`() {
        val guard = TileUnlockGuard(confirmationWindowMs = 5_000L)
        assertEquals(TileUnlockGuard.UnlockTapResult.ARMED_AWAITING_CONFIRMATION, guard.onUnlockButtonTapped(10_000L))
        assertTrue(guard.isArmed(14_000L))
        assertEquals(TileUnlockGuard.UnlockTapResult.CONFIRMED_EXECUTE_UNLOCK, guard.onUnlockButtonTapped(14_500L))
        assertFalse(guard.isArmed(14_600L))

        // Expired window re-arms instead of unlocking
        assertEquals(TileUnlockGuard.UnlockTapResult.ARMED_AWAITING_CONFIRMATION, guard.onUnlockButtonTapped(20_000L))
        assertEquals(TileUnlockGuard.UnlockTapResult.ARMED_AWAITING_CONFIRMATION, guard.onUnlockButtonTapped(26_000L))
    }

    @Test
    fun `sanitizeWatchModel produces valid lowercase ASCII BLE ClientInfo model`() {
        assertEquals("pixel-watch-3", Gen2BlePairingManager.sanitizeWatchModel("Pixel Watch 3"))
        assertEquals("sm-l705u", Gen2BlePairingManager.sanitizeWatchModel("SM-L705U"))
        assertEquals("riviango-wear", Gen2BlePairingManager.sanitizeWatchModel("   "))
    }

    @Test
    fun `VehicleKeyRecord safeDisplayName handles R2 null nickname`() {
        val r2 = VehicleKeyRecord(vehicleId = "01-r2", nickname = null, model = VehicleModel.R2)
        assertEquals("Rivian R2", r2.safeDisplayName)
        val named = r2.copy(nickname = "Granite")
        assertEquals("Granite", named.safeDisplayName)
    }

    @Test
    fun `SecureMultiVehicleStore per-vehicle key map preserves distinct keys per vehicleId`() {
        val keys = mapOf(
            "01-r1t-gen1" to "key-for-r1t",
            "01-r2-2026" to "key-for-r2",
        )
        val json = com.riviango.wear.improvements.storage.SecureMultiVehicleStore.serializeStringMapJson(keys)
        val restored = com.riviango.wear.improvements.storage.SecureMultiVehicleStore.parseStringMapJson(json)
        assertEquals("key-for-r1t", restored["01-r1t-gen1"])
        assertEquals("key-for-r2", restored["01-r2-2026"])
    }
}
