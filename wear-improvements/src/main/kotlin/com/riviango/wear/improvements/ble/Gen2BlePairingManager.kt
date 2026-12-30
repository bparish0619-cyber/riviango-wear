package com.riviango.wear.improvements.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.ParcelUuid
import androidx.core.content.ContextCompat
import com.riviango.gen2.Gen2BleProtocol
import com.riviango.gen2.RivianCrypto
import com.riviango.gen2.VehicleKeyRecord
import com.riviango.wear.improvements.device.WatchTuningProfile
import com.riviango.wear.improvements.device.WearDeviceCapabilities
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.security.SecureRandom
import java.util.UUID

/**
 * Dual-generation Wear OS BLE Phone Key pairing manager supporting ALL Rivian platforms:
 * - **Gen 2 R1T / R1S (2025+) & R2**: Advertises `vasVehicleId` 128-bit Service UUID (no local name,
 *   rotating RPA); exposes GATT service `72cddca3-ab00-4e94-bae5-868f93f8c6c0` (Q/R/S/T); uses
 *   mutual HMAC-SHA256 Auth #1 / Auth #2 protobufs, ATT `0x05` -> SMP LE Secure Connections Just
 *   Works bonding on characteristic T, and 4-second post-bond hold.
 * - **Gen 1 R1T / R1S (2022–2024)**: Advertises `"Rivian Phone Key"` / service
 *   `52495356-454e-534f-5253-455256494345`; uses `AA49565A-...` (Phone ID / Vehicle ID),
 *   `E020A15D-...` (16B Nonce + 32B HMAC-SHA256), and `5249565F-...` (Active Entry protected
 *   characteristic triggering SMP bonding), followed by 4-second post-bond hold.
 *
 * Addresses Codex review feedback & Wear OS OEM constraints:
 * 1. Scans with filters matching BOTH Gen 2/R2 (`vasVehicleId` UUID) AND Gen 1 (`GEN1_PHONE_KEY_SERVICE_UUID`
 *    + `GEN1_LOCAL_NAME`) so Gen 1 vehicles are discovered and paired seamlessly.
 * 2. Registers `ACTION_BOND_STATE_CHANGED` with `ContextCompat.RECEIVER_EXPORTED` (Android 14+ safe).
 * 3. Handles GATT 133 (`0x85`) via clean `gatt.close()` + OEM-tuned exponential backoff.
 */
@SuppressLint("MissingPermission")
class Gen2BlePairingManager(
    context: Context,
    private val tuning: WatchTuningProfile = WearDeviceCapabilities.buildTuningProfile(context),
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val secureRandom = SecureRandom()

    sealed interface PairingState {
        data object Idle : PairingState
        data class Scanning(val vasVehicleId: String) : PairingState
        data class Connecting(val attempt: Int, val maxAttempts: Int) : PairingState
        data object HandshakingAuth1 : PairingState
        data object HandshakingAuth2 : PairingState
        data object WaitingForBond : PairingState
        data object FinalizingBond : PairingState
        data class Paired(val detectedGeneration: String) : PairingState
        data class Failed(val reason: String, val gattStatus: Int? = null) : PairingState
    }

    private val _state = MutableStateFlow<PairingState>(PairingState.Idle)
    val state: StateFlow<PairingState> = _state.asStateFlow()

    /**
     * Pairs the watch with a Gen 1 R1, Gen 2 R1T/R1S, or R2 vehicle.
     *
     * Requires the vehicle center display to be in **Settings -> Drivers and Keys -> Add Key / Set Up**
     * and an enrolled watch key (`vasVehicleId`, `vasPhoneId`, `vehiclePublicKeyHex`).
     */
    suspend fun pairVehicle(
        vehicle: VehicleKeyRecord,
        phonePrivateKeyEncoded: String,
        watchDeviceModel: String = sanitizeWatchModel(),
    ): PairingState {
        val vasVehicleId = vehicle.vasVehicleId
            ?: return fail("Missing vasVehicleId; re-fetch vehicles from Rivian API first")
        val vasPhoneId = vehicle.vasPhoneId
            ?: return fail("Missing vasPhoneId; enroll watch key via EnrollPhone first")
        val vehiclePubKeyHex = vehicle.vehiclePublicKeyHex
            ?: return fail("Missing vehiclePublicKey; re-fetch vehicles first")

        val btManager = appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            ?: return fail("Bluetooth service unavailable on this watch")
        val adapter = btManager.adapter
            ?: return fail("Bluetooth adapter unavailable")
        if (!adapter.isEnabled) {
            return fail("Bluetooth is disabled on watch")
        }

        val sharedSecret = try {
            RivianCrypto.deriveSharedSecret(phonePrivateKeyEncoded, vehiclePubKeyHex)
        } catch (e: Exception) {
            return fail("Failed to derive vehicle shared secret: ${e.message}")
        }

        val vehicleIdBytes = try {
            Gen2BleProtocol.uuidToBytes(vasVehicleId)
        } catch (e: Exception) {
            return fail("Invalid vasVehicleId UUID format: ${e.message}")
        }
        val phoneIdBytes = try {
            Gen2BleProtocol.uuidToBytes(vasPhoneId)
        } catch (e: Exception) {
            return fail("Invalid vasPhoneId UUID format: ${e.message}")
        }

        val device = try {
            scanForVehicle(adapter, vasVehicleId)
        } catch (e: Exception) {
            return fail("Vehicle not found over BLE (${e.message}). Ensure vehicle is in Key Setup mode and watch is within 2m.")
        }

        // Retry loop for transient Wear OS GATT 133 / link drops
        var lastError = "Unknown BLE pairing failure"
        var lastStatus: Int? = null
        for (attempt in 1..tuning.maxGattRetries) {
            _state.value = PairingState.Connecting(attempt, tuning.maxGattRetries)
            val result = executeGattPairingSession(
                device = device,
                sharedSecret = sharedSecret,
                phoneIdBytes = phoneIdBytes,
                vehicleIdBytes = vehicleIdBytes,
                watchDeviceModel = watchDeviceModel,
            )
            if (result is PairingState.Paired) {
                _state.value = result
                return result
            }
            if (result is PairingState.Failed) {
                lastError = result.reason
                lastStatus = result.gattStatus
                val isRetryableGatt = result.gattStatus in RETRYABLE_GATT_ERRORS
                if (!isRetryableGatt || attempt == tuning.maxGattRetries) {
                    _state.value = result
                    return result
                }
                delay(tuning.gatt133RetryBaseDelayMs * attempt)
            }
        }
        return fail(lastError, lastStatus)
    }

    /**
     * Scans with hardware BLE filters matching BOTH:
     * 1. Gen 2 R1 & R2 (`vasVehicleId` 128-bit Service UUID, unnamed RPA advertisement)
     * 2. Gen 1 R1 (`GEN1_PHONE_KEY_SERVICE_UUID` and/or local name `"Rivian Phone Key"`)
     */
    private suspend fun scanForVehicle(
        adapter: BluetoothAdapter,
        vasVehicleId: String,
    ): BluetoothDevice {
        val scanner = adapter.bluetoothLeScanner
            ?: throw IllegalStateException("BLE scanner unavailable")
        _state.value = PairingState.Scanning(vasVehicleId)

        val found = CompletableDeferred<BluetoothDevice>()
        val filters = buildScanFilters(vasVehicleId)

        // Dual-chip watches (OnePlus Watch 2/3/4) handle BALANCED more reliably than LOW_LATENCY
        val scanMode = if (tuning.preferBalancedScanMode) {
            ScanSettings.SCAN_MODE_BALANCED
        } else {
            ScanSettings.SCAN_MODE_LOW_LATENCY
        }
        val settings = ScanSettings.Builder()
            .setScanMode(scanMode)
            .setCallbackType(ScanSettings.CALLBACK_TYPE_FIRST_MATCH)
            .setMatchMode(ScanSettings.MATCH_MODE_AGGRESSIVE)
            .build()

        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                if (!found.isCompleted) {
                    found.complete(result.device)
                }
            }

            override fun onScanFailed(errorCode: Int) {
                if (!found.isCompleted) {
                    found.completeExceptionally(IllegalStateException("BLE scan failed with code $errorCode"))
                }
            }
        }

        scanner.startScan(filters, settings, callback)
        return try {
            withTimeout(tuning.bleScanTimeoutMs) { found.await() }
        } finally {
            runCatching { scanner.stopScan(callback) }
        }
    }

    private suspend fun executeGattPairingSession(
        device: BluetoothDevice,
        sharedSecret: ByteArray,
        phoneIdBytes: ByteArray,
        vehicleIdBytes: ByteArray,
        watchDeviceModel: String,
    ): PairingState {
        val completion = CompletableDeferred<PairingState>()
        val phoneNonce = ByteArray(16).also { secureRandom.nextBytes(it) }

        var gattRef: BluetoothGatt? = null
        var pendingBondChar: BluetoothGattCharacteristic? = null
        var pendingBondGeneration = "GEN2_OR_R2"
        var waitingForBond = false

        fun finishAfterPostBondHold(genLabel: String) {
            _state.value = PairingState.FinalizingBond
            scope.launch {
                // Hold encrypted connection so the vehicle commits the bond & updates Rivian cloud
                delay(Gen2BleProtocol.POST_BOND_HOLD_MS)
                if (!completion.isCompleted) {
                    completion.complete(PairingState.Paired(genLabel))
                }
            }
        }

        val bondReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action != BluetoothDevice.ACTION_BOND_STATE_CHANGED) return
                val bondedDevice = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                }
                if (bondedDevice?.address != device.address) return

                val bondState = intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.ERROR)
                when (bondState) {
                    BluetoothDevice.BOND_BONDED -> {
                        if (waitingForBond) {
                            waitingForBond = false
                            val g = gattRef
                            val protectedChar = pendingBondChar
                            if (g != null && protectedChar != null) {
                                enableNotificationsOrIndications(g, protectedChar)
                            } else {
                                finishAfterPostBondHold(pendingBondGeneration)
                            }
                        }
                    }
                    BluetoothDevice.BOND_NONE -> {
                        if (waitingForBond && !completion.isCompleted) {
                            completion.complete(PairingState.Failed("Bluetooth bonding was declined or failed"))
                        }
                    }
                }
            }
        }

        ContextCompat.registerReceiver(
            appContext,
            bondReceiver,
            IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED),
            ContextCompat.RECEIVER_EXPORTED,
        )

        var step = GattStep.CONNECTING
        // Gen 2/R2 characteristics
        var qChar: BluetoothGattCharacteristic? = null
        var rChar: BluetoothGattCharacteristic? = null
        var tChar: BluetoothGattCharacteristic? = null
        // Gen 1 characteristics
        var gen1PhoneIdChar: BluetoothGattCharacteristic? = null
        var gen1NonceChar: BluetoothGattCharacteristic? = null
        var gen1ActiveEntryChar: BluetoothGattCharacteristic? = null

        val gattCallback = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    if (!completion.isCompleted) {
                        completion.complete(PairingState.Failed("GATT connection error ($status)", status))
                    }
                    return
                }
                when (newState) {
                    BluetoothProfile.STATE_CONNECTED -> {
                        // Request larger MTU for protobuf envelopes (auth#2 is ~110 bytes)
                        if (!gatt.requestMtu(REQUESTED_MTU)) {
                            gatt.discoverServices()
                        }
                    }
                    BluetoothProfile.STATE_DISCONNECTED -> {
                        if (!completion.isCompleted) {
                            completion.complete(PairingState.Failed("Vehicle disconnected before pairing finished"))
                        }
                    }
                }
            }

            override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
                gatt.discoverServices()
            }

            override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    completion.complete(PairingState.Failed("Service discovery failed ($status)", status))
                    return
                }

                // 1. Check Gen 2 R1 / R2 Phone Key Service (72cddca3-...)
                val gen2Service = gatt.getService(UUID.fromString(Gen2BleProtocol.GEN2_PHONE_KEY_SERVICE_UUID))
                if (gen2Service != null) {
                    qChar = gen2Service.getCharacteristic(UUID.fromString(Gen2BleProtocol.CHAR_Q_WRITE_UNENCRYPTED))
                    rChar = gen2Service.getCharacteristic(UUID.fromString(Gen2BleProtocol.CHAR_R_NOTIFY_UNENCRYPTED))
                    tChar = gen2Service.getCharacteristic(UUID.fromString(Gen2BleProtocol.CHAR_T_NOTIFY_ENCRYPTED))
                    pendingBondChar = tChar
                    pendingBondGeneration = "GEN2_OR_R2"

                    if (qChar == null || rChar == null || tChar == null) {
                        completion.complete(PairingState.Failed("Gen 2 phone-key service missing Q/R/T characteristics"))
                        return
                    }

                    step = GattStep.GEN2_SUBSCRIBING_R
                    _state.value = PairingState.HandshakingAuth1
                    enableNotificationsOrIndications(gatt, rChar!!)
                    return
                }

                // 2. Check Gen 1 R1 Phone Key characteristics across discovered services
                val pIdUuid = UUID.fromString(Gen2BleProtocol.GEN1_CHAR_PHONE_ID_UUID)
                val nonceUuid = UUID.fromString(Gen2BleProtocol.GEN1_CHAR_NONCE_UUID)
                val activeUuid = UUID.fromString(Gen2BleProtocol.GEN1_CHAR_ACTIVE_ENTRY_UUID)
                for (svc in gatt.services) {
                    svc.getCharacteristic(pIdUuid)?.let { gen1PhoneIdChar = it }
                    svc.getCharacteristic(nonceUuid)?.let { gen1NonceChar = it }
                    svc.getCharacteristic(activeUuid)?.let { gen1ActiveEntryChar = it }
                }
                if (gen1PhoneIdChar != null && gen1NonceChar != null) {
                    pendingBondChar = gen1ActiveEntryChar
                    pendingBondGeneration = "GEN1"
                    step = GattStep.GEN1_SUBSCRIBING_PHONE_ID
                    _state.value = PairingState.HandshakingAuth1
                    enableNotificationsOrIndications(gatt, gen1PhoneIdChar!!)
                    return
                }

                completion.complete(
                    PairingState.Failed(
                        "Rivian phone-key service not advertised. Open Key Setup on vehicle screen and retry.",
                    ),
                )
            }

            override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
                when (step) {
                    // ── Gen 2 / R2 Flow ──
                    GattStep.GEN2_SUBSCRIBING_R -> {
                        if (status != BluetoothGatt.GATT_SUCCESS) {
                            completion.complete(PairingState.Failed("Failed to subscribe to R ($status)", status))
                            return
                        }
                        step = GattStep.GEN2_WRITING_AUTH1
                        val auth1 = Gen2BleProtocol.buildAuth1(sharedSecret, phoneIdBytes, phoneNonce, seq = 1L)
                        writeCharacteristicBytes(gatt, qChar!!, auth1)
                    }
                    GattStep.GEN2_SUBSCRIBING_T -> {
                        if (status == GATT_INSUFFICIENT_AUTHENTICATION || status == GATT_INSUFFICIENT_ENCRYPTION) {
                            waitingForBond = true
                            _state.value = PairingState.WaitingForBond
                            if (device.bondState == BluetoothDevice.BOND_NONE) {
                                device.createBond()
                            }
                            return
                        }
                        if (status != BluetoothGatt.GATT_SUCCESS) {
                            completion.complete(PairingState.Failed("Failed to subscribe to encrypted T ($status)", status))
                            return
                        }
                        step = GattStep.POST_BOND_HOLD
                        finishAfterPostBondHold("GEN2_OR_R2")
                    }

                    // ── Gen 1 Flow ──
                    GattStep.GEN1_SUBSCRIBING_PHONE_ID -> {
                        if (status != BluetoothGatt.GATT_SUCCESS) {
                            completion.complete(PairingState.Failed("Gen 1 subscribe PHONE_ID failed ($status)", status))
                            return
                        }
                        step = GattStep.GEN1_SUBSCRIBING_NONCE
                        enableNotificationsOrIndications(gatt, gen1NonceChar!!)
                    }
                    GattStep.GEN1_SUBSCRIBING_NONCE -> {
                        if (status != BluetoothGatt.GATT_SUCCESS) {
                            completion.complete(PairingState.Failed("Gen 1 subscribe NONCE failed ($status)", status))
                            return
                        }
                        step = GattStep.GEN1_WRITING_PHONE_ID
                        writeCharacteristicBytes(gatt, gen1PhoneIdChar!!, phoneIdBytes)
                    }
                    GattStep.GEN1_SUBSCRIBING_ACTIVE_ENTRY -> {
                        if (status == GATT_INSUFFICIENT_AUTHENTICATION || status == GATT_INSUFFICIENT_ENCRYPTION) {
                            waitingForBond = true
                            _state.value = PairingState.WaitingForBond
                            if (device.bondState == BluetoothDevice.BOND_NONE) {
                                device.createBond()
                            }
                            return
                        }
                        // On Gen 1, once bonded, Active Entry CCCD completion (or bond completion) finishes pairing
                        step = GattStep.POST_BOND_HOLD
                        finishAfterPostBondHold("GEN1")
                    }
                    else -> Unit
                }
            }

            override fun onCharacteristicWrite(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                status: Int,
            ) {
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    completion.complete(PairingState.Failed("Characteristic write failed ($status)", status))
                    return
                }
                if (step == GattStep.GEN2_WRITING_AUTH2) {
                    step = GattStep.GEN2_SUBSCRIBING_T
                    _state.value = PairingState.WaitingForBond
                    // Subscribing to encrypted characteristic T triggers ATT 0x05 -> SMP bonding
                    enableNotificationsOrIndications(gatt, tChar!!)
                }
            }

            override fun onCharacteristicChanged(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                value: ByteArray,
            ) {
                handleNotification(gatt, characteristic, value)
            }

            @Suppress("OVERRIDE_DEPRECATION")
            override fun onCharacteristicChanged(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
            ) {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                    @Suppress("DEPRECATION")
                    val bytes = characteristic.value ?: return
                    handleNotification(gatt, characteristic, bytes)
                }
            }

            private fun handleNotification(
                gatt: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                payload: ByteArray,
            ) {
                when (step) {
                    GattStep.GEN2_WRITING_AUTH1 -> {
                        if (characteristic.uuid != UUID.fromString(Gen2BleProtocol.CHAR_R_NOTIFY_UNENCRYPTED)) return
                        val verified = try {
                            Gen2BleProtocol.verifyAuth1Response(
                                response = payload,
                                secret = sharedSecret,
                                expectedVehicleIdBytes = vehicleIdBytes,
                                phoneNonce = phoneNonce,
                            )
                        } catch (e: Exception) {
                            completion.complete(PairingState.Failed("Vehicle Auth #1 verification failed: ${e.message}"))
                            return
                        }

                        step = GattStep.GEN2_WRITING_AUTH2
                        _state.value = PairingState.HandshakingAuth2
                        val auth2 = Gen2BleProtocol.buildAuth2(
                            secret = sharedSecret,
                            phoneIdBytes = phoneIdBytes,
                            phoneNonce = phoneNonce,
                            vehicleNonce = verified.vehicleNonce,
                            deviceModel = watchDeviceModel,
                            seq = 2L,
                        )
                        writeCharacteristicBytes(gatt, qChar!!, auth2)
                    }

                    GattStep.GEN1_WRITING_PHONE_ID -> {
                        if (characteristic.uuid != UUID.fromString(Gen2BleProtocol.GEN1_CHAR_PHONE_ID_UUID)) return
                        if (!Gen2BleProtocol.verifyGen1VehicleIdResponse(payload, vehicleIdBytes)) {
                            completion.complete(PairingState.Failed("Gen 1 vehicle ID mismatch (wrong vehicle)"))
                            return
                        }
                        step = GattStep.GEN1_WRITING_NONCE
                        _state.value = PairingState.HandshakingAuth2
                        val noncePayload = Gen2BleProtocol.buildGen1NoncePayload(sharedSecret, phoneNonce)
                        writeCharacteristicBytes(gatt, gen1NonceChar!!, noncePayload)
                    }

                    GattStep.GEN1_WRITING_NONCE -> {
                        if (characteristic.uuid != UUID.fromString(Gen2BleProtocol.GEN1_CHAR_NONCE_UUID)) return
                        step = GattStep.GEN1_SUBSCRIBING_ACTIVE_ENTRY
                        _state.value = PairingState.WaitingForBond
                        val activeChar = gen1ActiveEntryChar
                        if (device.bondState != BluetoothDevice.BOND_BONDED) {
                            waitingForBond = true
                            device.createBond()
                        } else if (activeChar != null) {
                            enableNotificationsOrIndications(gatt, activeChar)
                        } else {
                            step = GattStep.POST_BOND_HOLD
                            finishAfterPostBondHold("GEN1")
                        }
                    }

                    else -> Unit
                }
            }
        }

        return try {
            gattRef = device.connectGatt(appContext, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
            withTimeout(PAIRING_SESSION_TIMEOUT_MS) { completion.await() }
        } catch (e: Exception) {
            PairingState.Failed("BLE pairing timed out or interrupted: ${e.message}")
        } finally {
            runCatching { appContext.unregisterReceiver(bondReceiver) }
            runCatching { gattRef?.disconnect() }
            runCatching { gattRef?.close() }
        }
    }

    private fun enableNotificationsOrIndications(
        gatt: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
    ) {
        gatt.setCharacteristicNotification(characteristic, true)
        val cccd = characteristic.getDescriptor(UUID.fromString(Gen2BleProtocol.CCCD_UUID)) ?: return
        val props = characteristic.properties
        val value = if ((props and BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0) {
            BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
        } else {
            BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            gatt.writeDescriptor(cccd, value)
        } else {
            @Suppress("DEPRECATION")
            cccd.value = value
            @Suppress("DEPRECATION")
            gatt.writeDescriptor(cccd)
        }
    }

    private fun writeCharacteristicBytes(
        gatt: BluetoothGatt,
        characteristic: BluetoothGattCharacteristic,
        payload: ByteArray,
    ) {
        val writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            gatt.writeCharacteristic(characteristic, payload, writeType)
        } else {
            characteristic.writeType = writeType
            @Suppress("DEPRECATION")
            characteristic.value = payload
            @Suppress("DEPRECATION")
            gatt.writeCharacteristic(characteristic)
        }
    }

    private fun fail(reason: String, gattStatus: Int? = null): PairingState.Failed {
        val f = PairingState.Failed(reason, gattStatus)
        _state.value = f
        return f
    }

    private enum class GattStep {
        CONNECTING,
        // Gen 2 / R2
        GEN2_SUBSCRIBING_R,
        GEN2_WRITING_AUTH1,
        GEN2_WRITING_AUTH2,
        GEN2_SUBSCRIBING_T,
        // Gen 1
        GEN1_SUBSCRIBING_PHONE_ID,
        GEN1_SUBSCRIBING_NONCE,
        GEN1_WRITING_PHONE_ID,
        GEN1_WRITING_NONCE,
        GEN1_SUBSCRIBING_ACTIVE_ENTRY,
        // Common
        POST_BOND_HOLD,
    }

    companion object {
        private const val REQUESTED_MTU = 247
        private const val PAIRING_SESSION_TIMEOUT_MS = 30_000L
        private const val GATT_INSUFFICIENT_AUTHENTICATION = 0x05
        private const val GATT_INSUFFICIENT_ENCRYPTION = 0x0F
        private val RETRYABLE_GATT_ERRORS = setOf(133, 8, 19, 22, 62)

        /**
         * Builds the dual-generation BLE scan filter list:
         * - Gen 2 R1 & R2: matches `vasVehicleId` 128-bit Service UUID (unnamed RPA)
         * - Gen 1 R1: matches `GEN1_PHONE_KEY_SERVICE_UUID` and `"Rivian Phone Key"` local name
         */
        internal fun buildScanFilters(vasVehicleId: String): List<ScanFilter> = listOf(
            ScanFilter.Builder()
                .setServiceUuid(ParcelUuid(UUID.fromString(vasVehicleId)))
                .build(),
            ScanFilter.Builder()
                .setServiceUuid(ParcelUuid(UUID.fromString(Gen2BleProtocol.GEN1_PHONE_KEY_SERVICE_UUID)))
                .build(),
            ScanFilter.Builder()
                .setDeviceName(Gen2BleProtocol.GEN1_LOCAL_NAME)
                .build(),
        )

        internal fun sanitizeWatchModel(rawModel: String = Build.MODEL): String =
            rawModel.trim().lowercase().replace(Regex("[^a-z0-9._-]"), "-").ifEmpty { "riviango-wear" }
    }
}
