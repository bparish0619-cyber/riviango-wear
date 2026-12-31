package com.riviango.gen2

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.Base64

class Gen2ProtocolAndParallaxTest {

    // Golden vectors computed directly from walthowd/rivian-gen2-key-poc & bretterer/rivian-python-client
    private val testSecret = "00112233445566778899aabbccddeeff00112233445566778899aabbccddeeff".hexToBytes()
    private val testPhoneId = Gen2BleProtocol.uuidToBytes("11111111-2222-3333-4444-555555555555")
    private val testVehicleId = Gen2BleProtocol.uuidToBytes("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")
    private val testPhoneNonce = "0102030405060708090a0b0c0d0e0f10".hexToBytes()
    private val testVehicleNonce = "102030405060708090a0b0c0d0e0f001".hexToBytes()

    @Test
    fun `ECDH and HKDF-SHA256 shared secret matches rivian-python-client for PEM-Base64 and v1 DER-Base64`() {
        val phonePemB64 =
            "LS0tLS1CRUdJTiBQUklWQVRFIEtFWS0tLS0tCk1JR0hBZ0VBTUJNR0J5cUdTTTQ5QWdFR0NDcUdTTTQ5QXdFSEJHMHdhd0lCQVFRZ0VTSXpSRlZtZDRpWkFLcTcKek4zdS94RWlNMFJWWm5lSW1RQ3F1OHpkN3YraFJBTkNBQVJEN0RDUnNsUzZRQWR5dTJ6UHR5UEtoSVRsbFdBSwpvYzVwVFd0cURsd0hvSFA5Tk5na2FXZ0JBZFdqZlZwSkFNNlB6d2RVNHFLUHYvcWZUaTRmT25TcwotLS0tLUVORCBQUklWQVRFIEtFWS0tLS0tCg=="
        val phoneDerB64 =
            "MIGHAgEAMBMGByqGSM49AgEGCCqGSM49AwEHBG0wawIBAQQgESIzRFVmd4iZAKq7zN3u/xEiM0RVZneImQCqu8zd7v+hRANCAARD7DCRslS6QAdyu2zPtyPKhITllWAKoc5pTWtqDlwHoHP9NNgkaWgBAdWjfVpJAM6PzwdU4qKPv/qfTi4fOnSs"
        val vehiclePubHex =
            "04557b119063cf7ca9f131b4c4e36917e9b2c53f9799a2007e7bfec044be1ed54104197a1dc8a7f1430b8778c2904d448c7654b9dbb19d7190e49fe271537ca49e"
        val expectedSecretHex = "37269af1b6dd290c827d9ca889879737ea9bfbe0fae4f9483859b11d107d829a"

        assertEquals(expectedSecretHex, RivianCrypto.deriveSharedSecret(phonePemB64, vehiclePubHex).toHexLower())
        assertEquals(expectedSecretHex, RivianCrypto.deriveSharedSecret(phoneDerB64, vehiclePubHex).toHexLower())
    }

    @Test
    fun `generated keypair round-trips ECDH symmetrically`() {
        val phoneKeys = RivianCrypto.generateKeyPair()
        val vehicleKeys = RivianCrypto.generateKeyPair()

        assertEquals(130, phoneKeys.publicKeyX962Hex.length)
        assertTrue(phoneKeys.publicKeyX962Hex.startsWith("04"))

        val phoneSecret = RivianCrypto.deriveSharedSecret(phoneKeys.privateKeyPemBase64, vehicleKeys.publicKeyX962Hex)
        val vehicleSecret = RivianCrypto.deriveSharedSecret(vehicleKeys.privateKeyDerBase64, phoneKeys.publicKeyX962Hex)
        assertEquals(phoneSecret.toHexLower(), vehicleSecret.toHexLower())
    }

    @Test
    fun `Gen 2 BLE buildAuth1 matches protocol_py byte-for-byte`() {
        val expectedHex =
            "12580a2c0a2a08012a260a240a101111111122223333444455555555555512100102030405060708090a0b0c0d0e0f10100120012a24080112202fe9361349786cf5271ea53194bb918fe6d32dd0592de7f44cb3723c7f013c1d"
        val actual = Gen2BleProtocol.buildAuth1(testSecret, testPhoneId, testPhoneNonce, seq = 1L)
        assertEquals(expectedHex, actual.toHexLower())
    }

    @Test
    fun `Gen 2 BLE buildAuth2 matches protocol_py byte-for-byte`() {
        val expectedHex =
            "12490a1f0a0608032a020a000a1508054a110a0f120d706978656c2d77617463682d3310022a2408011220f342570fccd3951c2550e4c5afd2d67b04d0981a587d28148163bff71d92b2fb"
        val actual = Gen2BleProtocol.buildAuth2(
            secret = testSecret,
            phoneIdBytes = testPhoneId,
            phoneNonce = testPhoneNonce,
            vehicleNonce = testVehicleNonce,
            deviceModel = "pixel-watch-3",
            seq = 2L,
        )
        assertEquals(expectedHex, actual.toHexLower())
    }

    @Test
    fun `Gen 2 BLE verifyAuth1Response verifies valid reply and rejects tampered HMAC or wrong vehicle`() {
        val validReply =
            "12560a2c0a2a08022a260a240a10aaaaaaaabbbbccccddddeeeeeeeeeeee1210102030405060708090a0b0c0d0e0f00110072a2408011220fc3250ecf63758acb42514d5511a65b4fd307e8832af665384d97b3b5795851c"
                .hexToBytes()

        val verified = Gen2BleProtocol.verifyAuth1Response(validReply, testSecret, testVehicleId, testPhoneNonce)
        assertEquals(testVehicleNonce.toHexLower(), verified.vehicleNonce.toHexLower())
        assertEquals(7L, verified.sequence)

        // Flip 1 bit in signature
        val tampered = validReply.copyOf()
        tampered[tampered.lastIndex] = (tampered.last().toInt() xor 0x01).toByte()
        assertThrows(IllegalArgumentException::class.java) {
            Gen2BleProtocol.verifyAuth1Response(tampered, testSecret, testVehicleId, testPhoneNonce)
        }

        // Wrong vehicle ID
        val wrongVehicleId = Gen2BleProtocol.uuidToBytes("ffffffff-ffff-ffff-ffff-ffffffffffff")
        assertThrows(IllegalArgumentException::class.java) {
            Gen2BleProtocol.verifyAuth1Response(validReply, testSecret, wrongVehicleId, testPhoneNonce)
        }
    }

    @Test
    fun `Parallax command payloads match upstream Python encoders byte-for-byte across R1T, R1S, and R2`() {
        val cases = listOf(
            Triple(VehicleCommandSpec.Lock, VehicleModel.R2, "body.locks.lock" to ""),
            Triple(VehicleCommandSpec.Unlock, VehicleModel.R2, "body.locks.unlock" to "0801"),
            Triple(VehicleCommandSpec.OpenFrunk, VehicleModel.R2, "body.closures.open" to "0a0105"),
            Triple(VehicleCommandSpec.OpenRearClosure, VehicleModel.R1T, "body.closures.open" to "0a0106"),
            Triple(VehicleCommandSpec.OpenRearClosure, VehicleModel.R1S, "body.closures.open" to "0a0107"),
            Triple(VehicleCommandSpec.OpenRearClosure, VehicleModel.R2, "body.closures.open" to "0a0107"),
            Triple(VehicleCommandSpec.CloseLiftgate, VehicleModel.R2, "body.closures.close" to "0a0107"),
            Triple(VehicleCommandSpec.OpenAllWindows, VehicleModel.R1S, "body.closures.open" to "0a02904e"),
            Triple(VehicleCommandSpec.SetPreconditioningTemp(21.5f), VehicleModel.R2, "comfort.cabin.set_preconditioning_temperature" to "0d0000ac41"),
            Triple(VehicleCommandSpec.SetPreconditioningTemp(0.0f), VehicleModel.R2, "comfort.cabin.set_preconditioning_temperature" to "0d00000000"),
            Triple(VehicleCommandSpec.SetDefrostDefog(true), VehicleModel.R2, "comfort.cabin.set_defrost_defog" to "0803"),
            Triple(VehicleCommandSpec.SetDefrostDefog(false), VehicleModel.R2, "comfort.cabin.set_defrost_defog" to "0804"),
            Triple(
                VehicleCommandSpec.SetCabinSurface(CabinSurface.SEAT_ROW_1_LEFT, ConditioningType.HEAT, ConditioningLevel.LEVEL_3),
                VehicleModel.R2,
                "comfort.cabin.set_cabin_surface" to "0805100318022001",
            ),
            Triple(
                VehicleCommandSpec.SetCabinSurface(CabinSurface.SEAT_ROW_1_LEFT, ConditioningType.HEAT, ConditioningLevel.OFF),
                VehicleModel.R2,
                "comfort.cabin.set_cabin_surface" to "080518012001",
            ),
            Triple(
                VehicleCommandSpec.SetCabinSurface(CabinSurface.SEAT_ROW_1_RIGHT, ConditioningType.VENT, ConditioningLevel.LEVEL_2),
                VehicleModel.R1S,
                "comfort.cabin.set_cabin_surface" to "0807100218022002",
            ),
            Triple(
                VehicleCommandSpec.SetCabinSurface(CabinSurface.STEERING_WHEEL, ConditioningType.HEAT, ConditioningLevel.LEVEL_1),
                VehicleModel.R2,
                "comfort.cabin.set_cabin_surface" to "0801100118022001",
            ),
            Triple(VehicleCommandSpec.SetChargeLimit(80), VehicleModel.R2, "charging.energy.set_charge_limit" to "0850"),
            Triple(VehicleCommandSpec.SetPetMode(true), VehicleModel.R2, "comfort.cabin.set_pet_mode" to "0801"),
            Triple(VehicleCommandSpec.SetPetMode(false), VehicleModel.R2, "comfort.cabin.set_pet_mode" to "0802"),
            Triple(VehicleCommandSpec.SetClimateHold(true), VehicleModel.R2, "comfort.cabin.set_climate_hold" to "0801"),
        )

        for ((spec, model, expected) in cases) {
            val encoded = ParallaxCommandEncoder.encodePayload(spec, model)
            assertEquals(expected.first, encoded.rvm, "RVM mismatch for $spec on $model")
            assertEquals(expected.second, encoded.payload.toHexLower(), "Payload mismatch for $spec on $model")
        }
    }

    @Test
    fun `Parallax signed Envelope matches rivian-python-client Base64 byte-for-byte`() {
        val expectedB64 =
            "UkkSRwoRYm9keS5sb2Nrcy51bmxvY2sQAxoQEjRWeJq83vASNFZ4mrze8CICCAEqCwjAj8nKBhDAqdM6Og0wMS05LTEyMzQ1Njc4YgsIwI/JygYQwKnTOoIBEBI0VniavN7wEjRWeJq83vCKATgKJAgBEiDzR4x7HVgT1nPYPZ3xQbT4ZC6YHSIyQoBbZbKRwDuV3hIQaWRlbnRpdHktYWJjLTEyMw=="

        val signed = ParallaxCommandEncoder.encodeSignedEnvelope(
            vehicleId = "01-9-12345678",
            rvm = ParallaxCommandEncoder.RVM_UNLOCK,
            payload = ParallaxCommandEncoder.encodeUnlock(all = true),
            identityId = "identity-abc-123",
            secret = testSecret,
            commandId = "12345678-9abc-def0-1234-56789abcdef0",
            timestampMs = 1767000000123L,
        )

        assertEquals(expectedB64, signed.parallaxPayloadB64)
    }

    @Test
    fun `Parallax decodeCommandState parses complete success and error states`() {
        val cmdId = "12345678-9abc-def0-1234-56789abcdef0"
        val cmdBytes = Gen2BleProtocol.uuidToBytes(cmdId)

        // Complete + Success
        val resultMsg = ProtoWire.fieldVarint(1, 1) // RESPONSE_STATUS_SUCCESS
        val stateBytes = ProtoWire.concat(
            ProtoWire.fieldBytes(1, cmdBytes),
            ProtoWire.fieldString(2, "body.locks.unlock"),
            ProtoWire.fieldVarint(3, 4), // COMPLETE
            ProtoWire.fieldBytes(5, resultMsg),
        )
        val decoded = ParallaxCommandEncoder.decodeCommandState(Base64.getEncoder().encodeToString(stateBytes))
        assertNotNull(decoded)
        assertEquals(cmdId, decoded!!.commandId)
        assertEquals("body.locks.unlock", decoded.rvm)
        assertEquals(ParallaxProgress.COMPLETE, decoded.progress)
        assertEquals(ParallaxResponseStatus.SUCCESS, decoded.status)
        assertTrue(decoded.isTerminalSuccess)
        assertFalse(decoded.isTerminalFailure)

        // Operation error
        val opErr = ProtoWire.concat(
            ProtoWire.fieldVarint(1, 42),
            ProtoWire.fieldString(2, "Vehicle busy"),
        )
        val errBytes = ProtoWire.concat(
            ProtoWire.fieldBytes(1, cmdBytes),
            ProtoWire.fieldString(2, "body.closures.open"),
            ProtoWire.fieldVarint(3, 4),
            ProtoWire.fieldBytes(4, opErr),
        )
        val decodedErr = ParallaxCommandEncoder.decodeCommandState(Base64.getEncoder().encodeToString(errBytes))
        assertNotNull(decodedErr)
        assertTrue(decodedErr!!.isTerminalFailure)
        assertEquals(42, decodedErr.error?.code)
        assertEquals("Vehicle busy", decodedErr.error?.message)

        assertNull(ParallaxCommandEncoder.decodeCommandState("not-valid-base64!!!"))
    }

    @Test
    fun `CommandRouter routes Gen 1 legacy, Gen 2 R1T, Gen 2 R1S, and R2 properly`() {
        val r2Record = VehicleKeyRecord(
            vehicleId = "01-r2-001",
            model = VehicleModel.R2,
            modelYear = 2026,
            vasVehicleId = "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee",
            vasPhoneId = "11111111-2222-3333-4444-555555555555",
            identityId = "id-r2",
            supportedFeatures = mapOf(
                SupportedFeatureFlags.PVS_BD_CMD to "AVAILABLE",
                SupportedFeatureFlags.PVS_COMF_CMD to "AVAILABLE",
                SupportedFeatureFlags.PVS_ENRG_CMD to "AVAILABLE",
                SupportedFeatureFlags.PVS_SEC_CMD to "AVAILABLE",
                SupportedFeatureFlags.LIFTGATE_CMD to "AVAILABLE",
                // R2 omits WINDOWS_CMD and SIDE_BIN_NXT_ACT
            ),
        )

        // R2 unlock -> Parallax
        val unlock = CommandRouter.route(VehicleCommandSpec.Unlock, r2Record, testSecret)
        assertTrue(unlock is RoutedCommand.Parallax)
        assertEquals("body.locks.unlock", (unlock as RoutedCommand.Parallax).rvm)

        // R2 windows -> Unsupported (no WINDOWS_CMD)
        val windows = CommandRouter.route(VehicleCommandSpec.OpenAllWindows, r2Record, testSecret)
        assertTrue(windows is RoutedCommand.Unsupported)

        // R2 gear tunnel -> Unsupported
        val bin = CommandRouter.route(VehicleCommandSpec.ReleaseLeftSideBin, r2Record, testSecret)
        assertTrue(bin is RoutedCommand.Unsupported)

        // R2 explicit WAKE_VEHICLE -> Unsupported (Parallax sets requiresWakeup=true)
        val wake = CommandRouter.route(VehicleCommandSpec.WakeVehicle, r2Record, testSecret)
        assertTrue(wake is RoutedCommand.Unsupported)

        // Gen 1 R1T -> Legacy sendVehicleCommand
        val gen1R1T = VehicleKeyRecord(
            vehicleId = "01-r1t-gen1",
            model = VehicleModel.R1T,
            modelYear = 2023,
            vasPhoneId = "11111111-2222-3333-4444-555555555555",
            identityId = "id-gen1",
            supportedFeatures = mapOf(
                SupportedFeatureFlags.TAILGATE_CMD to "AVAILABLE",
                SupportedFeatureFlags.SIDE_BIN_NXT_ACT to "AVAILABLE",
                SupportedFeatureFlags.WINDOWS_CMD to "AVAILABLE",
            ),
        )
        val gen1Lock = CommandRouter.route(VehicleCommandSpec.Lock, gen1R1T, testSecret, timestampMs = 1700000000000L)
        assertTrue(gen1Lock is RoutedCommand.Legacy)
        assertEquals("LOCK_ALL_CLOSURES_FEEDBACK", (gen1Lock as RoutedCommand.Legacy).command)

        // Gen 1 R1T CloseLiftgate -> Unsupported (manual tailgate)
        val closeLiftgate = CommandRouter.route(VehicleCommandSpec.CloseLiftgate, gen1R1T, testSecret)
        assertTrue(closeLiftgate is RoutedCommand.Unsupported)
    }

    @Test
    fun `TelemetrySanitizer filters R2 wakeup 0 percent blip and 6_38 bar tire fill value`() {
        val healthy = TelemetrySnapshot(
            vehicleId = "01-r2-001",
            powerState = "sleep",
            batteryLevelPercent = 76.5,
            rangeKm = 390.0,
            tirePressureFrontLeftBar = 3.3,
            tirePressureFrontRightBar = 3.3,
            tirePressureRearLeftBar = 3.3,
            tirePressureRearRightBar = 3.3,
            gpsSpeedMetersPerSecond = 0.0,
            lastSyncedEpochMs = 1000L,
        )

        val blipped = TelemetrySnapshot(
            vehicleId = "01-r2-001",
            powerState = "standby",
            batteryLevelPercent = 0.0,
            rangeKm = 0.0,
            tirePressureFrontLeftBar = 6.38, // 0xFF fill value!
            tirePressureFrontRightBar = 6.38,
            tirePressureRearLeftBar = 6.38,
            tirePressureRearRightBar = 6.38,
            gpsSpeedMetersPerSecond = 120.0, // impossible speed spike
            lastSyncedEpochMs = 2000L,
        )

        val merged = TelemetrySanitizer.merge(healthy, blipped)
        assertEquals(76.5, merged.batteryLevelPercent)
        assertEquals(390.0, merged.rangeKm)
        assertEquals(3.3, merged.tirePressureFrontLeftBar)
        assertEquals(3.3, merged.tirePressureRearRightBar)
        assertEquals(0.0, merged.gpsSpeedMetersPerSecond)
        assertFalse(TelemetrySnapshot.EMPTY.hasValidData)
    }

    @Test
    fun `Gen 1 BLE nonce challenge payload and vehicle ID verification match ble_py`() {
        assertEquals("52495356-454e-534f-5253-455256494345", Gen2BleProtocol.GEN1_PHONE_KEY_SERVICE_UUID)
        assertEquals("aa49565a-4d4f-424b-4559-5f5752495445", Gen2BleProtocol.GEN1_CHAR_PHONE_ID_UUID)
        assertEquals("e020a15d-e730-4b2c-908b-51daf9d41e19", Gen2BleProtocol.GEN1_CHAR_NONCE_UUID)
        assertEquals("5249565f-4d4f-424b-4559-5f5752495445", Gen2BleProtocol.GEN1_CHAR_ACTIVE_ENTRY_UUID)
        assertEquals("Rivian Phone Key", Gen2BleProtocol.GEN1_LOCAL_NAME)

        val payload = Gen2BleProtocol.buildGen1NoncePayload(testSecret, testPhoneNonce)
        assertEquals(48, payload.size)
        assertEquals(testPhoneNonce.toHexLower(), payload.copyOfRange(0, 16).toHexLower())
        val expectedMac = RivianCrypto.hmacSha256(testSecret, testPhoneNonce)
        assertEquals(expectedMac.toHexLower(), payload.copyOfRange(16, 48).toHexLower())

        assertTrue(Gen2BleProtocol.verifyGen1VehicleIdResponse(testVehicleId, testVehicleId))
        assertFalse(Gen2BleProtocol.verifyGen1VehicleIdResponse(testPhoneId, testVehicleId))
        assertFalse(Gen2BleProtocol.verifyGen1VehicleIdResponse(ByteArray(8), testVehicleId))
    }

    @Test
    fun `GET_VEHICLE_STATE_QUERY omits Parallax-only and subscription-only fields`() {
        val forbiddenOnGraphQlQuery = listOf(
            "windowRearClosed",
            "tirePressureFrontLeft",
            "tirePressureFrontRight",
            "tirePressureRearLeft",
            "tirePressureRearRight",
            "activeDriverName",
        )
        for (field in forbiddenOnGraphQlQuery) {
            assertFalse(
                RivianGraphQLQueries.GET_VEHICLE_STATE_QUERY.contains(field),
                "GET_VEHICLE_STATE_QUERY must not contain non-queryable field: $field",
            )
            assertFalse(
                RivianGraphQLQueries.MINIMAL_VEHICLE_STATE_QUERY.contains(field),
                "MINIMAL_VEHICLE_STATE_QUERY must not contain non-queryable field: $field",
            )
        }
        assertTrue(RivianGraphQLQueries.MINIMAL_VEHICLE_STATE_QUERY.contains("batteryLevel"))
        assertTrue(RivianGraphQLQueries.MINIMAL_VEHICLE_STATE_QUERY.contains("distanceToEmpty"))
    }
}
