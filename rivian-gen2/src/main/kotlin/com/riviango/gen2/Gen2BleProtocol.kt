package com.riviango.gen2

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

/**
 * Rivian Gen 2 (2025+ R1T/R1S) & R2 BLE Phone Key authentication protocol.
 *
 * Pure, zero-I/O protocol message builders and verifier matching the over-the-air
 * capture verified in `walthowd/rivian-gen2-key-poc` (`protocol.py`) and
 * `bretterer/rivian-python-client` (`pairing.py`).
 *
 * Wire format on GATT characteristic Q (write) / R (notify):
 * ```
 * Envelope {
 *   2: Signed {
 *     1: message_list (bytes)
 *     2: seq (uint32)
 *     3: excludes_phone_nonce (bool, optional)
 *     4: excludes_vehicle_nonce (bool, optional)
 *     5: Signature { 1: 1 (HMAC-SHA256), 2: mac (32 bytes) }
 *   }
 * }
 * mac = HMAC-SHA256(secret, message_list || uint32_le(seq) || sender_id(16) || phone_nonce(16) || [vehicle_nonce(16)])
 * ```
 */
object Gen2BleProtocol {

    // ── Gen 2 R1 & R2 Phone Key GATT UUIDs ───────────────────────────────
    /** Phone-key GATT service present while the vehicle is in Key Setup or bonded. */
    const val GEN2_PHONE_KEY_SERVICE_UUID = "72cddca3-ab00-4e94-bae5-868f93f8c6c0"

    /** Write (unencrypted): phone -> vehicle auth#1 and auth#2. */
    const val CHAR_Q_WRITE_UNENCRYPTED = "0823da14-040b-4914-bf7c-450afa2850da"

    /** Notify/Indicate (unencrypted): vehicle -> phone auth#1 reply. */
    const val CHAR_R_NOTIFY_UNENCRYPTED = "29919a3c-a697-4a6f-bd3b-d14860cc9bce"

    /** Write (encrypted link only). */
    const val CHAR_S_WRITE_ENCRYPTED = "9a69aeff-e3fe-4e79-bb7d-5ae12272fd14"

    /** Notify/Indicate (encrypted link only): subscribing triggers ATT 0x05 -> SMP LESC Just Works bond. */
    const val CHAR_T_NOTIFY_ENCRYPTED = "5eaa65c0-57ee-4cf4-a3d5-a4aae20cbb0b"

    /** Standard Bluetooth Client Characteristic Configuration Descriptor (CCCD). */
    const val CCCD_UUID = "00002902-0000-1000-8000-00805f9b34fb"

    // ── Gen 1 R1 Legacy Phone Key GATT UUIDs (verified against ble.py & v1.0.0 APK) ──
    const val GEN1_LOCAL_NAME = "Rivian Phone Key"
    const val GEN1_PHONE_KEY_SERVICE_UUID = "52495356-454e-534f-5253-455256494345"
    const val GEN1_CHAR_PHONE_ID_UUID = "aa49565a-4d4f-424b-4559-5f5752495445"
    const val GEN1_CHAR_NONCE_UUID = "e020a15d-e730-4b2c-908b-51daf9d41e19"
    const val GEN1_CHAR_ACTIVE_ENTRY_UUID = "5249565f-4d4f-424b-4559-5f5752495445"

    /** Hold time after bonding & subscribing to T so vehicle commits bond + reports isPaired=true. */
    const val POST_BOND_HOLD_MS = 4_000L

    private const val SIGNATURE_TYPE_HMAC_SHA256 = 1L
    private const val NONCE_SIZE = 16
    private const val UUID_BYTES_SIZE = 16
    private const val MAC_SIZE = 32

    data class VehicleAuth1Response(
        val vehicleNonce: ByteArray,
        val sequence: Long,
        val receivedVehicleId: ByteArray?,
    ) {
        override fun equals(other: Any?): Boolean =
            this === other || (
                other is VehicleAuth1Response &&
                    vehicleNonce.contentEquals(other.vehicleNonce) &&
                    sequence == other.sequence &&
                    ((receivedVehicleId == null && other.receivedVehicleId == null) ||
                        (receivedVehicleId != null && other.receivedVehicleId != null &&
                            receivedVehicleId.contentEquals(other.receivedVehicleId)))
                )

        override fun hashCode(): Int {
            var res = vehicleNonce.contentHashCode()
            res = 31 * res + sequence.hashCode()
            res = 31 * res + (receivedVehicleId?.contentHashCode() ?: 0)
            return res
        }
    }

    /**
     * Converts a canonical UUID string (`xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx`) to 16 big-endian bytes.
     */
    fun uuidToBytes(uuidString: String): ByteArray {
        val u = UUID.fromString(uuidString.trim())
        return ByteBuffer.allocate(UUID_BYTES_SIZE)
            .order(ByteOrder.BIG_ENDIAN)
            .putLong(u.mostSignificantBits)
            .putLong(u.leastSignificantBits)
            .array()
    }

    fun bytesToUuid(bytes: ByteArray): String {
        require(bytes.size == UUID_BYTES_SIZE) { "UUID must be 16 bytes, got ${bytes.size}" }
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        return UUID(buf.long, buf.long).toString()
    }

    /**
     * Auth #1 (phone -> vehicle on characteristic Q):
     * Transaction 1, `Credentials { 1: phone_id, 2: phone_nonce }`.
     * Signed with `excludes_vehicle_nonce = true` (field 4 = 1).
     */
    fun buildAuth1(
        secret: ByteArray,
        phoneIdBytes: ByteArray,
        phoneNonce: ByteArray,
        seq: Long = 1L,
    ): ByteArray {
        require(secret.size == 32) { "Shared secret must be 32 bytes" }
        require(phoneIdBytes.size == UUID_BYTES_SIZE) { "phoneIdBytes must be 16 bytes" }
        require(phoneNonce.size == NONCE_SIZE) { "phoneNonce must be 16 bytes" }
        require(seq in 0L..0xFFFFFFFFL) { "seq must fit in uint32: $seq" }

        val credentials = ProtoWire.concat(
            ProtoWire.fieldBytes(1, phoneIdBytes),
            ProtoWire.fieldBytes(2, phoneNonce),
        )
        val message = ProtoWire.concat(
            ProtoWire.fieldVarint(1, 1L),
            ProtoWire.fieldBytes(5, ProtoWire.fieldBytes(1, credentials)),
        )
        val messageList = ProtoWire.fieldBytes(1, message)
        val mac = computeMac(secret, messageList, seq, phoneIdBytes, phoneNonce)
        return wrapSignedEnvelope(messageList, seq, mac, excludesVehicleNonce = true)
    }

    /**
     * Verifies the vehicle's Auth #1 notification reply on characteristic R.
     *
     * Checks:
     * - `receivedVehicleId` matches `expectedVehicleIdBytes` (when present)
     * - `vehicleNonce` is 16 bytes
     * - `excludes_phone_nonce` (field 3) and `excludes_vehicle_nonce` (field 4) are NOT set
     * - HMAC-SHA256 matches `computeMac(secret, messageList, seq, expectedVehicleIdBytes, phoneNonce, vehicleNonce)`
     */
    fun verifyAuth1Response(
        response: ByteArray,
        secret: ByteArray,
        expectedVehicleIdBytes: ByteArray,
        phoneNonce: ByteArray,
    ): VehicleAuth1Response {
        require(secret.size == 32) { "Shared secret must be 32 bytes" }
        require(expectedVehicleIdBytes.size == UUID_BYTES_SIZE) { "expectedVehicleIdBytes must be 16 bytes" }
        require(phoneNonce.size == NONCE_SIZE) { "phoneNonce must be 16 bytes" }

        val envelope = ProtoWire.parseFields(response)
        val signedBytes = ProtoWire.singleBytes(envelope, 2)
        val signed = ProtoWire.parseFields(signedBytes)

        val messageList = ProtoWire.singleBytes(signed, 1)
        val messages = ProtoWire.parseFields(messageList)[1]
            ?: throw IllegalArgumentException("missing signed auth message")
        require(messages.isNotEmpty()) { "missing signed auth message" }

        val firstMsgBytes = (messages[0] as? ProtoWire.Value.Bytes)?.value
            ?: throw IllegalArgumentException("invalid auth message wire type")
        val firstMsg = ProtoWire.parseFields(firstMsgBytes)
        val auth = ProtoWire.parseFields(ProtoWire.singleBytes(firstMsg, 5))
        val credentials = ProtoWire.parseFields(ProtoWire.singleBytes(auth, 1))

        val receivedId = ProtoWire.singleBytes(credentials, 1)
        val vehicleNonce = ProtoWire.singleBytes(credentials, 2)

        if (receivedId.isNotEmpty() && !receivedId.contentEquals(expectedVehicleIdBytes)) {
            throw IllegalArgumentException("vehicle ID mismatch during Gen 2 BLE handshake")
        }
        require(vehicleNonce.size == NONCE_SIZE) {
            "vehicle nonce must be 16 bytes, got ${vehicleNonce.size}"
        }

        val seq = ProtoWire.singleVarint(signed, 2, 0L)
        require(seq in 0L..0xFFFFFFFFL) { "invalid vehicle sequence: $seq" }

        val signature = ProtoWire.parseFields(ProtoWire.singleBytes(signed, 5))
        val sigType = ProtoWire.singleVarint(signature, 1, -1L)
        val mac = ProtoWire.singleBytes(signature, 2)
        require(sigType == SIGNATURE_TYPE_HMAC_SHA256 && mac.size == MAC_SIZE) {
            "missing or unsupported HMAC-SHA256 signature"
        }

        val excludesPhoneNonce = ProtoWire.singleVarint(signed, 3, 0L)
        val excludesVehicleNonce = ProtoWire.singleVarint(signed, 4, 0L)
        require(excludesPhoneNonce == 0L && excludesVehicleNonce == 0L) {
            "vehicle signature omits a session nonce; refusing potential replay"
        }

        val expectedMac = computeMac(
            secret = secret,
            messageList = messageList,
            seq = seq,
            senderId = expectedVehicleIdBytes,
            phoneNonce,
            vehicleNonce,
        )
        require(RivianCrypto.constantTimeEquals(mac, expectedMac)) {
            "vehicle HMAC verification failed (key/vehicle mismatch)"
        }

        return VehicleAuth1Response(
            vehicleNonce = vehicleNonce,
            sequence = seq,
            receivedVehicleId = receivedId.takeIf { it.isNotEmpty() },
        )
    }

    /**
     * Auth #2 (phone -> vehicle on characteristic Q):
     * - Transaction 3: empty `Auth { Credentials {} }`
     * - Transaction 5: `ClientInfo { Device { 2: deviceModel } }`
     * Signed over BOTH `phoneNonce` and `vehicleNonce`.
     */
    fun buildAuth2(
        secret: ByteArray,
        phoneIdBytes: ByteArray,
        phoneNonce: ByteArray,
        vehicleNonce: ByteArray,
        deviceModel: String = "riviango-wear",
        seq: Long = 2L,
    ): ByteArray {
        require(secret.size == 32) { "Shared secret must be 32 bytes" }
        require(phoneIdBytes.size == UUID_BYTES_SIZE) { "phoneIdBytes must be 16 bytes" }
        require(phoneNonce.size == NONCE_SIZE) { "phoneNonce must be 16 bytes" }
        require(vehicleNonce.size == NONCE_SIZE) { "vehicleNonce must be 16 bytes" }
        require(seq in 0L..0xFFFFFFFFL) { "seq must fit in uint32: $seq" }

        val messageEmptyAuth = ProtoWire.concat(
            ProtoWire.fieldVarint(1, 3L),
            ProtoWire.fieldBytes(5, ProtoWire.fieldBytes(1, ByteArray(0))),
        )
        val modelBytes = deviceModel.toByteArray(Charsets.UTF_8)
        val clientInfo = if (modelBytes.isNotEmpty()) {
            ProtoWire.fieldBytes(1, ProtoWire.fieldBytes(2, modelBytes))
        } else {
            ProtoWire.fieldBytes(1, ByteArray(0))
        }
        val messageClient = ProtoWire.concat(
            ProtoWire.fieldVarint(1, 5L),
            ProtoWire.fieldBytes(9, clientInfo),
        )
        val messageList = ProtoWire.concat(
            ProtoWire.fieldBytes(1, messageEmptyAuth),
            ProtoWire.fieldBytes(1, messageClient),
        )
        val mac = computeMac(secret, messageList, seq, phoneIdBytes, phoneNonce, vehicleNonce)
        return wrapSignedEnvelope(messageList, seq, mac, excludesVehicleNonce = false)
    }

    /**
     * Gen 1 BLE nonce challenge payload (`PHONE_NONCE_VEHICLE_NONCE_UUID`):
     * `phoneNonce (16B) || HMAC-SHA256(secret, phoneNonce) (32B)`.
     */
    fun buildGen1NoncePayload(secret: ByteArray, phoneNonce: ByteArray): ByteArray {
        require(secret.size == 32) { "Shared secret must be 32 bytes" }
        require(phoneNonce.size == NONCE_SIZE) { "phoneNonce must be 16 bytes" }
        val mac = RivianCrypto.hmacSha256(secret, phoneNonce)
        return ProtoWire.concat(phoneNonce, mac)
    }

    /**
     * Verifies the Gen 1 BLE vehicle ID notification on `PHONE_ID_VEHICLE_ID_UUID`.
     */
    fun verifyGen1VehicleIdResponse(receivedBytes: ByteArray, expectedVehicleIdBytes: ByteArray): Boolean {
        require(expectedVehicleIdBytes.size == UUID_BYTES_SIZE) { "expectedVehicleIdBytes must be 16 bytes" }
        return receivedBytes.size == UUID_BYTES_SIZE &&
            RivianCrypto.constantTimeEquals(receivedBytes, expectedVehicleIdBytes)
    }

    internal fun computeMac(
        secret: ByteArray,
        messageList: ByteArray,
        seq: Long,
        senderId: ByteArray,
        vararg nonces: ByteArray,
    ): ByteArray {
        val seqLe = ByteBuffer.allocate(4)
            .order(ByteOrder.LITTLE_ENDIAN)
            .putInt(seq.toInt())
            .array()
        val parts = ArrayList<ByteArray>(3 + nonces.size)
        parts.add(messageList)
        parts.add(seqLe)
        parts.add(senderId)
        for (nonce in nonces) parts.add(nonce)
        return RivianCrypto.hmacSha256(secret, ProtoWire.concat(*parts.toTypedArray()))
    }

    private fun wrapSignedEnvelope(
        messageList: ByteArray,
        seq: Long,
        mac: ByteArray,
        excludesVehicleNonce: Boolean,
    ): ByteArray {
        val signature = ProtoWire.concat(
            ProtoWire.fieldVarint(1, SIGNATURE_TYPE_HMAC_SHA256),
            ProtoWire.fieldBytes(2, mac),
        )
        val body = if (excludesVehicleNonce) {
            ProtoWire.concat(
                ProtoWire.fieldBytes(1, messageList),
                ProtoWire.fieldVarint(2, seq),
                ProtoWire.fieldVarint(4, 1L),
                ProtoWire.fieldBytes(5, signature),
            )
        } else {
            ProtoWire.concat(
                ProtoWire.fieldBytes(1, messageList),
                ProtoWire.fieldVarint(2, seq),
                ProtoWire.fieldBytes(5, signature),
            )
        }
        return ProtoWire.fieldBytes(2, body)
    }
}
