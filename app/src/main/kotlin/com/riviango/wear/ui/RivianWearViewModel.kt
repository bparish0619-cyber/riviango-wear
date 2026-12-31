package com.riviango.wear.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.riviango.gen2.CabinSurface
import com.riviango.gen2.ConditioningLevel
import com.riviango.gen2.ConditioningType
import com.riviango.gen2.SupportedFeatureFlags
import com.riviango.gen2.TelemetrySnapshot
import com.riviango.gen2.VehicleCommandSpec
import com.riviango.gen2.VehicleKeyRecord
import com.riviango.gen2.VehicleModel
import com.riviango.wear.data.RivianApiClient
import com.riviango.wear.data.RivianWearRepository
import com.riviango.wear.improvements.ble.Gen2BlePairingManager
import com.riviango.wear.improvements.device.WatchTuningProfile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class WearUiState(
    val isAuthenticated: Boolean = false,
    val isDemoMode: Boolean = false,
    val mfaEmail: String? = null,
    val mfaOtpToken: String? = null,
    val isLoading: Boolean = false,
    val statusMessage: String? = null,
    val vehicles: List<VehicleKeyRecord> = emptyList(),
    val selectedVehicleIndex: Int = 0,
    val telemetry: TelemetrySnapshot = TelemetrySnapshot.EMPTY,
    val targetTempC: Float = 21.0f,
    val chargeLimitPct: Int = 80,
    val preconditioningActive: Boolean = false,
    val defrostActive: Boolean = false,
    val petModeActive: Boolean = false,
    val climateHoldActive: Boolean = false,
    val seatHeatLevels: Map<CabinSurface, ConditioningLevel> = emptyMap(),
    val seatVentLevels: Map<CabinSurface, ConditioningLevel> = emptyMap(),
    val useImperialUnits: Boolean = true,
) {
    val activeVehicle: VehicleKeyRecord?
        get() = vehicles.getOrNull(selectedVehicleIndex)
}

class RivianWearViewModel(
    private val repository: RivianWearRepository,
    val tuningProfile: WatchTuningProfile,
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        WearUiState(
            isAuthenticated = repository.hasSavedSession(),
            vehicles = repository.getCachedVehicles(),
        ),
    )
    val uiState: StateFlow<WearUiState> = _uiState.asStateFlow()

    val blePairingState: StateFlow<Gen2BlePairingManager.PairingState>
        get() = repository.blePairingState

    init {
        if (repository.hasSavedSession()) {
            refreshAll()
        }
    }

    fun signIn(email: String, password: String) {
        if (email.isBlank() || password.isBlank()) {
            setStatus("Enter email and password")
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, statusMessage = "Signing in...") }
            when (val res = repository.login(email.trim(), password)) {
                is RivianApiClient.LoginResult.Authenticated -> {
                    _uiState.update {
                        it.copy(
                            isAuthenticated = true,
                            isDemoMode = false,
                            mfaEmail = null,
                            mfaOtpToken = null,
                            isLoading = false,
                            statusMessage = "Signed in",
                        )
                    }
                    refreshAll()
                }
                is RivianApiClient.LoginResult.MfaRequired -> {
                    _uiState.update {
                        it.copy(
                            mfaEmail = email.trim(),
                            mfaOtpToken = res.otpToken,
                            isLoading = false,
                            statusMessage = "Enter 6-digit MFA code",
                        )
                    }
                }
                is RivianApiClient.LoginResult.Failed -> {
                    _uiState.update { it.copy(isLoading = false, statusMessage = res.message) }
                }
            }
        }
    }

    fun submitMfa(otpCode: String) {
        val email = _uiState.value.mfaEmail ?: return
        val otpToken = _uiState.value.mfaOtpToken ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, statusMessage = "Verifying OTP...") }
            when (val res = repository.submitOtp(email, otpCode.trim(), otpToken)) {
                is RivianApiClient.LoginResult.Authenticated -> {
                    _uiState.update {
                        it.copy(
                            isAuthenticated = true,
                            isDemoMode = false,
                            mfaEmail = null,
                            mfaOtpToken = null,
                            isLoading = false,
                            statusMessage = "Signed in",
                        )
                    }
                    refreshAll()
                }
                is RivianApiClient.LoginResult.Failed -> {
                    _uiState.update { it.copy(isLoading = false, statusMessage = res.message) }
                }
                is RivianApiClient.LoginResult.MfaRequired -> {
                    _uiState.update { it.copy(isLoading = false, statusMessage = "MFA code required") }
                }
            }
        }
    }

    /**
     * Launches an interactive multi-vehicle Demo Mode featuring an R2, Gen 2 R1S, and Gen 2 R1T
     * so users can test watch layouts, rotary controls, and Parallax capability gating without signing in.
     */
    fun enterDemoMode() {
        val demoVehicles = listOf(
            VehicleKeyRecord(
                vehicleId = "demo-r2-2026",
                nickname = "Granite R2",
                model = VehicleModel.R2,
                modelYear = 2026,
                vasVehicleId = "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee",
                isPaired = true,
                supportedFeatures = mapOf(
                    SupportedFeatureFlags.PVS_BD_CMD to "AVAILABLE",
                    SupportedFeatureFlags.PVS_COMF_CMD to "AVAILABLE",
                    SupportedFeatureFlags.PVS_ENRG_CMD to "AVAILABLE",
                    SupportedFeatureFlags.PVS_SEC_CMD to "AVAILABLE",
                    SupportedFeatureFlags.LIFTGATE_CMD to "AVAILABLE",
                ),
            ),
            VehicleKeyRecord(
                vehicleId = "demo-r1s-gen2",
                nickname = "Forest R1S",
                model = VehicleModel.R1S,
                modelYear = 2026,
                vasVehicleId = "bbbbbbbb-cccc-dddd-eeee-ffffffffffff",
                isPaired = true,
                supportedFeatures = mapOf(
                    SupportedFeatureFlags.PVS_BD_CMD to "AVAILABLE",
                    SupportedFeatureFlags.PVS_COMF_CMD to "AVAILABLE",
                    SupportedFeatureFlags.PVS_ENRG_CMD to "AVAILABLE",
                    SupportedFeatureFlags.LIFTGATE_CMD to "AVAILABLE",
                    SupportedFeatureFlags.WINDOWS_CMD to "AVAILABLE",
                ),
            ),
            VehicleKeyRecord(
                vehicleId = "demo-r1t-gen2",
                nickname = "Canyon R1T",
                model = VehicleModel.R1T,
                modelYear = 2025,
                vasVehicleId = "cccccccc-dddd-eeee-ffff-111111111111",
                isPaired = true,
                supportedFeatures = mapOf(
                    SupportedFeatureFlags.PVS_BD_CMD to "AVAILABLE",
                    SupportedFeatureFlags.PVS_COMF_CMD to "AVAILABLE",
                    SupportedFeatureFlags.TAILGATE_CMD to "AVAILABLE",
                    SupportedFeatureFlags.SIDE_BIN_NXT_ACT to "AVAILABLE",
                    SupportedFeatureFlags.WINDOWS_CMD to "AVAILABLE",
                ),
            ),
        )
        _uiState.value = WearUiState(
            isAuthenticated = true,
            isDemoMode = true,
            vehicles = demoVehicles,
            selectedVehicleIndex = 0,
            telemetry = TelemetrySnapshot(
                vehicleId = "demo-r2-2026",
                powerState = "standby",
                batteryLevelPercent = 78.0,
                batteryLimitPercent = 80,
                rangeKm = 408.0,
                cabinTempCelsius = 21.5,
                targetTempCelsius = 21.0,
                isLocked = true,
                isCharging = false,
                isRearWindowClosed = true,
                lastSyncedEpochMs = System.currentTimeMillis(),
            ),
            targetTempC = 21.0f,
            chargeLimitPct = 80,
            statusMessage = "Demo Mode (R2 / R1S / R1T)",
        )
    }

    fun refreshAll() {
        if (_uiState.value.isDemoMode) {
            setStatus("Demo state refreshed")
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            val vehiclesRes = repository.refreshVehicles()
            vehiclesRes.onSuccess { list ->
                val idx = _uiState.value.selectedVehicleIndex.coerceIn(0, (list.size - 1).coerceAtLeast(0))
                _uiState.update { it.copy(vehicles = list, selectedVehicleIndex = idx) }
                list.getOrNull(idx)?.let { refreshTelemetry(it) }
            }.onFailure { err ->
                _uiState.update { it.copy(isLoading = false, statusMessage = err.message ?: "Sync failed") }
            }
        }
    }

    fun selectNextVehicle() {
        val list = _uiState.value.vehicles
        if (list.size <= 1) return
        val nextIdx = (_uiState.value.selectedVehicleIndex + 1) % list.size
        val nextVehicle = list[nextIdx]
        val cachedTelemetry = if (!_uiState.value.isDemoMode) {
            repository.syncActiveVehicleCaches(nextVehicle)
        } else {
            _uiState.value.telemetry.copy(vehicleId = nextVehicle.vehicleId)
        }
        _uiState.update {
            it.copy(
                selectedVehicleIndex = nextIdx,
                telemetry = cachedTelemetry,
                statusMessage = "Switched to ${nextVehicle.safeDisplayName}",
            )
        }
        if (!_uiState.value.isDemoMode) {
            viewModelScope.launch { refreshTelemetry(nextVehicle) }
        }
    }

    fun sendCommand(spec: VehicleCommandSpec, label: String) {
        val vehicle = _uiState.value.activeVehicle ?: run {
            setStatus("No vehicle selected")
            return
        }
        if (_uiState.value.isDemoMode) {
            applyLocalCommandFeedback(spec, "$label (Demo ${vehicle.capabilities.generation.name})")
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, statusMessage = "Sending $label...") }
            val res = repository.sendCommand(vehicle, spec)
            res.onSuccess {
                applyLocalCommandFeedback(spec, "$label sent")
                refreshTelemetry(vehicle)
            }.onFailure { err ->
                _uiState.update { it.copy(isLoading = false, statusMessage = err.message ?: "$label failed") }
            }
        }
    }

    fun adjustTargetTemp(deltaC: Float) {
        val clamped = (_uiState.value.targetTempC + deltaC).coerceIn(16.0f, 29.0f)
        _uiState.update { it.copy(targetTempC = clamped) }
    }

    fun commitTargetTemp() {
        sendCommand(VehicleCommandSpec.SetPreconditioningTemp(_uiState.value.targetTempC), "Set Temp")
    }

    fun adjustChargeLimit(deltaPct: Int) {
        val clamped = ((_uiState.value.chargeLimitPct + deltaPct).coerceIn(50, 100) / 5) * 5
        _uiState.update { it.copy(chargeLimitPct = clamped) }
    }

    fun commitChargeLimit() {
        sendCommand(VehicleCommandSpec.SetChargeLimit(_uiState.value.chargeLimitPct), "Charge Limit ${_uiState.value.chargeLimitPct}%")
    }

    fun cycleSeatConditioning(surface: CabinSurface, type: ConditioningType) {
        val currentMap = if (type == ConditioningType.HEAT) _uiState.value.seatHeatLevels else _uiState.value.seatVentLevels
        val current = currentMap[surface] ?: ConditioningLevel.OFF
        val next = when (current) {
            ConditioningLevel.OFF -> ConditioningLevel.LEVEL_1
            ConditioningLevel.LEVEL_1 -> ConditioningLevel.LEVEL_2
            ConditioningLevel.LEVEL_2 -> ConditioningLevel.LEVEL_3
            ConditioningLevel.LEVEL_3 -> ConditioningLevel.OFF
        }
        _uiState.update { state ->
            if (type == ConditioningType.HEAT) {
                state.copy(seatHeatLevels = state.seatHeatLevels + (surface to next))
            } else {
                state.copy(seatVentLevels = state.seatVentLevels + (surface to next))
            }
        }
        sendCommand(
            VehicleCommandSpec.SetCabinSurface(surface, type, next),
            "${surface.name.lowercase()} ${type.name.lowercase()} ${next.name.lowercase()}",
        )
    }

    fun enrollWatchKey() {
        val vehicle = _uiState.value.activeVehicle ?: return
        if (_uiState.value.isDemoMode) {
            setStatus("Demo mode: key already enrolled")
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, statusMessage = "Enrolling watch key...") }
            repository.enrollWatchKey(vehicle)
                .onSuccess { updated ->
                    _uiState.update { state ->
                        val updatedList = state.vehicles.map { if (it.vehicleId == updated.vehicleId) updated else it }
                        state.copy(
                            isLoading = false,
                            vehicles = updatedList,
                            statusMessage = "Key enrolled! Put vehicle in Key Setup & tap Pair BLE.",
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update { it.copy(isLoading = false, statusMessage = err.message ?: "Enroll failed") }
                }
        }
    }

    fun startBlePairing() {
        val vehicle = _uiState.value.activeVehicle ?: return
        if (_uiState.value.isDemoMode) {
            setStatus("Demo mode: Gen 2/R2 BLE pairing simulated")
            return
        }
        viewModelScope.launch {
            val result = repository.pairWatchOverBle(vehicle)
            when (result) {
                is Gen2BlePairingManager.PairingState.Paired ->
                    setStatus("Paired (${result.detectedGeneration})!")
                is Gen2BlePairingManager.PairingState.Failed ->
                    setStatus(result.reason)
                else -> Unit
            }
        }
    }

    fun toggleUnits() {
        _uiState.update { it.copy(useImperialUnits = !it.useImperialUnits) }
    }

    fun signOut() {
        repository.signOut()
        _uiState.value = WearUiState(isAuthenticated = false)
    }

    private suspend fun refreshTelemetry(vehicle: VehicleKeyRecord) {
        repository.refreshVehicleState(vehicle)
            .onSuccess { snap ->
                _uiState.update { state ->
                    state.copy(
                        isLoading = false,
                        statusMessage = null,
                        telemetry = snap,
                        targetTempC = snap.targetTempCelsius?.toFloat()?.coerceIn(16f, 29f) ?: state.targetTempC,
                        chargeLimitPct = snap.batteryLimitPercent ?: state.chargeLimitPct,
                    )
                }
            }
            .onFailure { err ->
                _uiState.update { it.copy(isLoading = false, statusMessage = err.message ?: "Telemetry error") }
            }
    }

    private fun applyLocalCommandFeedback(spec: VehicleCommandSpec, msg: String) {
        _uiState.update { state ->
            when (spec) {
                VehicleCommandSpec.Lock -> state.copy(
                    isLoading = false,
                    telemetry = state.telemetry.copy(isLocked = true),
                    statusMessage = msg,
                )
                VehicleCommandSpec.Unlock -> state.copy(
                    isLoading = false,
                    telemetry = state.telemetry.copy(isLocked = false),
                    statusMessage = msg,
                )
                VehicleCommandSpec.PreconditioningEnable -> state.copy(
                    isLoading = false,
                    preconditioningActive = true,
                    statusMessage = msg,
                )
                VehicleCommandSpec.PreconditioningDisable -> state.copy(
                    isLoading = false,
                    preconditioningActive = false,
                    statusMessage = msg,
                )
                is VehicleCommandSpec.SetDefrostDefog -> state.copy(
                    isLoading = false,
                    defrostActive = spec.enabled,
                    statusMessage = msg,
                )
                is VehicleCommandSpec.SetPetMode -> state.copy(
                    isLoading = false,
                    petModeActive = spec.enabled,
                    statusMessage = msg,
                )
                is VehicleCommandSpec.SetClimateHold -> state.copy(
                    isLoading = false,
                    climateHoldActive = spec.enabled,
                    statusMessage = msg,
                )
                VehicleCommandSpec.StartCharging -> state.copy(
                    isLoading = false,
                    telemetry = state.telemetry.copy(isCharging = true),
                    statusMessage = msg,
                )
                VehicleCommandSpec.StopCharging -> state.copy(
                    isLoading = false,
                    telemetry = state.telemetry.copy(isCharging = false),
                    statusMessage = msg,
                )
                else -> state.copy(isLoading = false, statusMessage = msg)
            }
        }
    }

    private fun setStatus(msg: String) {
        _uiState.update { it.copy(statusMessage = msg) }
    }

    class Factory(
        private val repository: RivianWearRepository,
        private val tuningProfile: WatchTuningProfile,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            RivianWearViewModel(repository, tuningProfile) as T
    }
}
