package com.riviango.wear.data

import android.content.Context
import android.os.Build
import com.riviango.gen2.CommandRouter
import com.riviango.gen2.RivianCrypto
import com.riviango.gen2.TelemetrySanitizer
import com.riviango.gen2.TelemetrySnapshot
import com.riviango.gen2.VehicleCommandSpec
import com.riviango.gen2.VehicleKeyRecord
import com.riviango.gen2.VehicleModel
import com.riviango.wear.improvements.ble.Gen2BlePairingManager
import com.riviango.wear.improvements.complication.RivianBatteryComplicationService
import com.riviango.wear.improvements.storage.SecureMultiVehicleStore
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject

/**
 * Lightweight cache shared by the app and [com.riviango.wear.tile.RivianStatusTileService]
 * so the Wear OS Tile renders instantaneously without waking the vehicle.
 */
data class TileStatusSnapshot(
    val vehicleId: String?,
    val vehicleName: String,
    val modelBadge: String,
    val batteryPercent: Int?,
    val rangeKm: Double?,
    val isLocked: Boolean?,
    val isCharging: Boolean,
    val lastSyncedEpochMs: Long?,
) {
    companion object {
        private const val PREFS = "riviango_tile_cache_v2"

        fun save(context: Context, vehicle: VehicleKeyRecord, telemetry: TelemetrySnapshot) {
            val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            prefs.edit()
                .putString("vehicle_id", vehicle.vehicleId)
                .putString("name", vehicle.safeDisplayName)
                .putString("badge", vehicle.capabilities.generation.name)
                .putInt("soc", telemetry.batteryLevelPercent?.toInt() ?: -1)
                .putFloat("range_km", (telemetry.rangeKm ?: -1.0).toFloat())
                .putInt(
                    "locked",
                    when (telemetry.isLocked) {
                        true -> 1
                        false -> 0
                        null -> -1
                    },
                )
                .putBoolean("charging", telemetry.isCharging)
                .putLong("synced_ms", telemetry.lastSyncedEpochMs ?: -1L)
                .apply()
        }

        fun load(context: Context): TileStatusSnapshot {
            val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val soc = prefs.getInt("soc", -1)
            val range = prefs.getFloat("range_km", -1f)
            val locked = prefs.getInt("locked", -1)
            val synced = prefs.getLong("synced_ms", -1L)
            return TileStatusSnapshot(
                vehicleId = prefs.getString("vehicle_id", null)?.takeIf { it.isNotBlank() },
                vehicleName = prefs.getString("name", "Rivian") ?: "Rivian",
                modelBadge = prefs.getString("badge", "GEN2") ?: "GEN2",
                batteryPercent = soc.takeIf { it >= 0 },
                rangeKm = range.takeIf { it >= 0f }?.toDouble(),
                isLocked = when (locked) {
                    1 -> true
                    0 -> false
                    else -> null
                },
                isCharging = prefs.getBoolean("charging", false),
                lastSyncedEpochMs = synced.takeIf { it > 0L },
            )
        }

        fun clear(context: Context) {
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().clear().apply()
        }
    }
}

/**
 * Coordinates encrypted multi-vehicle storage, Rivian GraphQL syncing, automatic
 * Gen 1 / Gen 2 / R2 command routing, and Gen 1 / Gen 2 / R2 BLE phone-key pairing.
 */
class RivianWearRepository(
    private val context: Context,
    private val apiClient: RivianApiClient,
    private val secureStore: SecureMultiVehicleStore,
    private val blePairingManager: Gen2BlePairingManager,
) {
    private val telemetryByVehicle = HashMap<String, TelemetrySnapshot>()
    private var currentUserId: String? = null

    val blePairingState: StateFlow<Gen2BlePairingManager.PairingState>
        get() = blePairingManager.state

    init {
        apiClient.userSessionToken = secureStore.getSessionToken()
    }

    fun hasSavedSession(): Boolean = !secureStore.getSessionToken().isNullOrBlank()

    fun getCachedVehicles(): List<VehicleKeyRecord> = secureStore.loadAllVehicleRecords().values.toList()

    fun getVehicleById(vehicleId: String): VehicleKeyRecord? = secureStore.getVehicleRecord(vehicleId)

    /**
     * Synchronizes Tile and Watch Face Complication caches to the newly selected [vehicle]
     * so Tile actions and displayed telemetry never drift across vehicles.
     */
    fun syncActiveVehicleCaches(vehicle: VehicleKeyRecord): TelemetrySnapshot {
        val snap = telemetryByVehicle[vehicle.vehicleId] ?: TelemetrySnapshot.EMPTY
        TileStatusSnapshot.save(context, vehicle, snap)
        RivianBatteryComplicationService.updateCache(context, snap)
        return snap
    }

    suspend fun login(email: String, password: String): RivianApiClient.LoginResult {
        val result = apiClient.login(email, password)
        if (result is RivianApiClient.LoginResult.Authenticated) {
            secureStore.saveSessionToken(result.userSessionToken)
        }
        return result
    }

    suspend fun submitOtp(email: String, otpCode: String, otpToken: String): RivianApiClient.LoginResult {
        val result = apiClient.loginWithOtp(email, otpCode, otpToken)
        if (result is RivianApiClient.LoginResult.Authenticated) {
            secureStore.saveSessionToken(result.userSessionToken)
        }
        return result
    }

    /**
     * Fetches all vehicles, preserves `vas.vasVehicleId` + `vehiclePublicKey` + `supportedFeatures`
     * per vehicle (fixing v1.0.0's single-vehicle overwrite and dropped `vasVehicleId` bugs).
     */
    suspend fun refreshVehicles(): Result<List<VehicleKeyRecord>> = runCatching {
        val json = apiClient.fetchUserAndVehicles()
        val user = json.optJSONObject("data")?.optJSONObject("currentUser")
            ?: error("Unable to read currentUser from Rivian API")
        currentUserId = user.optString("id").takeIf { it.isNotBlank() }

        // Map enrolled phones by vehicleId so each vehicle gets its matching vasPhoneId & identityId
        val enrolledByVehicle = HashMap<String, Pair<String?, String?>>()
        val enrolledPhones = user.optJSONArray("enrolledPhones")
        if (enrolledPhones != null) {
            for (i in 0 until enrolledPhones.length()) {
                val entry = enrolledPhones.optJSONObject(i) ?: continue
                val vasPhoneId = entry.optJSONObject("vas")?.optString("vasPhoneId")?.takeIf { it.isNotBlank() }
                val enrolledList = entry.optJSONArray("enrolled") ?: continue
                for (j in 0 until enrolledList.length()) {
                    val e = enrolledList.optJSONObject(j) ?: continue
                    val vId = e.optString("vehicleId").takeIf { it.isNotBlank() } ?: continue
                    val identityId = e.optString("identityId").takeIf { it.isNotBlank() }
                    val deviceName = e.optString("deviceName")
                    // Prefer our watch's own enrollment if multiple phones are enrolled
                    if (!enrolledByVehicle.containsKey(vId) || deviceName.contains("RivianGo", ignoreCase = true)) {
                        enrolledByVehicle[vId] = vasPhoneId to identityId
                    }
                }
            }
        }

        val vehiclesArr = user.optJSONArray("vehicles") ?: return@runCatching emptyList()
        val records = mutableListOf<VehicleKeyRecord>()
        for (i in 0 until vehiclesArr.length()) {
            val v = vehiclesArr.optJSONObject(i) ?: continue
            val id = v.optString("id").takeIf { it.isNotBlank() } ?: continue
            val vin = v.optString("vin").takeIf { it.isNotBlank() }
            val nickname = v.optString("name").takeIf { it.isNotBlank() }
            val vas = v.optJSONObject("vas")
            val vasVehicleId = vas?.optString("vasVehicleId")?.takeIf { it.isNotBlank() }
            val vehiclePubKey = vas?.optString("vehiclePublicKey")?.takeIf { it.isNotBlank() }

            val vehicleNode = v.optJSONObject("vehicle")
            val model = VehicleModel.fromApiString(vehicleNode?.optString("model"))
            val modelYear = vehicleNode?.optInt("modelYear", -1)?.takeIf { it > 2000 }

            val features = LinkedHashMap<String, String>()
            val featArr = vehicleNode?.optJSONObject("vehicleState")?.optJSONArray("supportedFeatures")
            if (featArr != null) {
                for (f in 0 until featArr.length()) {
                    val item = featArr.optJSONObject(f) ?: continue
                    val fName = item.optString("name")
                    val fStatus = item.optString("status")
                    if (fName.isNotBlank()) features[fName] = fStatus
                }
            }

            val existing = secureStore.getVehicleRecord(id)
            val enrolled = enrolledByVehicle[id]
            val record = VehicleKeyRecord(
                vehicleId = id,
                vin = vin ?: existing?.vin,
                nickname = nickname ?: existing?.nickname,
                model = if (model != VehicleModel.UNKNOWN) model else (existing?.model ?: VehicleModel.UNKNOWN),
                modelYear = modelYear ?: existing?.modelYear,
                vasVehicleId = vasVehicleId ?: existing?.vasVehicleId,
                vehiclePublicKeyHex = vehiclePubKey ?: existing?.vehiclePublicKeyHex,
                vasPhoneId = enrolled?.first ?: existing?.vasPhoneId,
                identityId = enrolled?.second ?: existing?.identityId,
                isPaired = existing?.isPaired ?: false,
                supportedFeatures = if (features.isNotEmpty()) features else (existing?.supportedFeatures ?: emptyMap()),
            )
            secureStore.saveVehicleRecord(record)
            records.add(record)
        }
        records
    }

    suspend fun refreshVehicleState(vehicle: VehicleKeyRecord): Result<TelemetrySnapshot> = runCatching {
        var resp = apiClient.fetchVehicleState(vehicle.vehicleId, minimal = false)
        var state = resp.optJSONObject("data")?.optJSONObject("vehicleState")

        // If Rivian rejected a peripheral field on this firmware/model, fall back to core fields
        if (state == null) {
            val fallbackResp = apiClient.fetchVehicleState(vehicle.vehicleId, minimal = true)
            val fallbackState = fallbackResp.optJSONObject("data")?.optJSONObject("vehicleState")
            if (fallbackState != null) {
                resp = fallbackResp
                state = fallbackState
            }
        }

        if (state == null) {
            val gqlErr = resp.optJSONArray("errors")
                ?.optJSONObject(0)
                ?.optString("message")
                ?.takeIf { it.isNotBlank() }
            error(gqlErr ?: "Missing vehicleState in response")
        }

        val doorFL = state.optNestedString("doorFrontLeftLocked")
        val doorFR = state.optNestedString("doorFrontRightLocked")
        val allLocked = when {
            doorFL == null && doorFR == null -> null
            else -> doorFL.equals("locked", ignoreCase = true) && doorFR.equals("locked", ignoreCase = true)
        }
        val chargerState = state.optNestedString("chargerState")
        val isCharging = chargerState?.contains("charging_active", ignoreCase = true) == true ||
            chargerState?.equals("charging", ignoreCase = true) == true

        val incoming = TelemetrySnapshot(
            vehicleId = vehicle.vehicleId,
            powerState = state.optNestedString("powerState"),
            batteryLevelPercent = state.optNestedDouble("batteryLevel"),
            batteryLimitPercent = state.optNestedDouble("batteryLimit")?.toInt(),
            rangeKm = state.optNestedDouble("distanceToEmpty"),
            cabinTempCelsius = state.optNestedDouble("cabinClimateInteriorTemperature"),
            targetTempCelsius = state.optNestedDouble("cabinClimateDriverTemperature"),
            isLocked = allLocked,
            isCharging = isCharging,
            lastSyncedEpochMs = System.currentTimeMillis(),
        )

        val previous = telemetryByVehicle[vehicle.vehicleId] ?: TelemetrySnapshot.EMPTY
        val sanitized = TelemetrySanitizer.merge(previous, incoming)
        telemetryByVehicle[vehicle.vehicleId] = sanitized

        // Update Watch Face Complication & non-waking Tile caches
        RivianBatteryComplicationService.updateCache(context, sanitized)
        TileStatusSnapshot.save(context, vehicle, sanitized)
        sanitized
    }

    suspend fun sendCommand(vehicle: VehicleKeyRecord, spec: VehicleCommandSpec): Result<String> {
        val privKey = secureStore.getPrivateKeyForVehicle(vehicle.vehicleId)
            ?: return Result.failure(IllegalStateException("Watch key not enrolled for ${vehicle.safeDisplayName}. Open Watch Key to pair."))
        val vehPubKey = vehicle.vehiclePublicKeyHex
            ?: return Result.failure(IllegalStateException("Missing vehicle public key. Refresh vehicles first."))

        val secret = try {
            RivianCrypto.deriveSharedSecret(privKey, vehPubKey)
        } catch (e: Exception) {
            return Result.failure(IllegalStateException("Failed to derive shared secret: ${e.message}"))
        }

        val routed = CommandRouter.route(spec = spec, vehicle = vehicle, sharedSecret = secret)
        return apiClient.sendRoutedCommand(routed)
    }

    suspend fun enrollWatchKey(vehicle: VehicleKeyRecord): Result<VehicleKeyRecord> = runCatching {
        val userId = currentUserId ?: run {
            refreshVehicles().getOrThrow()
            currentUserId ?: error("Unable to resolve Rivian user ID")
        }

        val keyMaterial = RivianCrypto.generateKeyPair()
        val watchName = "RivianGo Wear (${Build.MODEL})"
        val ok = apiClient.enrollPhone(
            userId = userId,
            vehicleId = vehicle.vehicleId,
            deviceName = watchName,
            publicKeyHex = keyMaterial.publicKeyX962Hex,
        )
        check(ok) { "Rivian rejected EnrollPhone request (check vehicle key slot limit)" }

        // Persist per-vehicle private key only after Rivian confirms enrollment so other vehicles stay untouched
        secureStore.savePrivateKeyForVehicle(vehicle.vehicleId, keyMaterial.privateKeyPemBase64)

        // Re-fetch so Rivian's assigned vasPhoneId & identityId are persisted
        val refreshed = refreshVehicles().getOrThrow()
        refreshed.firstOrNull { it.vehicleId == vehicle.vehicleId } ?: vehicle
    }

    suspend fun pairWatchOverBle(vehicle: VehicleKeyRecord): Gen2BlePairingManager.PairingState {
        val privKey = secureStore.getPrivateKeyForVehicle(vehicle.vehicleId)
            ?: return Gen2BlePairingManager.PairingState.Failed("Enroll watch key for ${vehicle.safeDisplayName} first before BLE pairing")
        val result = blePairingManager.pairVehicle(vehicle, privKey)
        if (result is Gen2BlePairingManager.PairingState.Paired) {
            secureStore.saveVehicleRecord(vehicle.copy(isPaired = true))
        }
        return result
    }

    fun signOut() {
        apiClient.userSessionToken = null
        apiClient.csrfToken = null
        apiClient.appSessionToken = null
        telemetryByVehicle.clear()
        secureStore.clearAll()
        TileStatusSnapshot.clear(context)
        RivianBatteryComplicationService.clearCache(context)
    }

    private fun JSONObject.optNestedString(key: String): String? {
        val node = optJSONObject(key) ?: return null
        if (node.isNull("value")) return null
        return node.optString("value").takeIf { it.isNotBlank() && it != "null" }
    }

    private fun JSONObject.optNestedDouble(key: String): Double? {
        val node = optJSONObject(key) ?: return null
        if (node.isNull("value")) return null
        val v = node.optDouble("value", Double.NaN)
        return v.takeIf { !it.isNaN() }
    }
}
