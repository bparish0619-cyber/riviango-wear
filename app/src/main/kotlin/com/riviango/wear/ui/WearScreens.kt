package com.riviango.wear.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.CompactChip
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.PositionIndicator
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.Switch
import androidx.wear.compose.material.Text
import androidx.wear.compose.material.TimeText
import androidx.wear.compose.material.ToggleChip
import com.riviango.gen2.ConditioningLevel
import com.riviango.gen2.ConditioningType
import com.riviango.gen2.VehicleCommandSpec
import com.riviango.wear.improvements.ble.Gen2BlePairingManager
import com.riviango.wear.improvements.ui.VehicleActionLayoutModel
import kotlin.math.roundToInt

object WearRoutes {
    const val LOGIN = "login"
    const val DASHBOARD = "dashboard"
    const val CLIMATE = "climate"
    const val CLOSURES = "closures"
    const val SEATS = "seats"
    const val CHARGING = "charging"
    const val WATCH_KEY = "watch_key"
    const val SETTINGS = "settings"
}

@Composable
fun LoginScreen(viewModel: RivianWearViewModel) {
    val state by viewModel.uiState.collectAsState()
    val listState = rememberScalingLazyListState()
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var otpCode by remember { mutableStateOf("") }

    Scaffold(
        timeText = { TimeText() },
        positionIndicator = { PositionIndicator(scalingLazyListState = listState) },
    ) {
        ScalingLazyColumn(
            modifier = Modifier.fillMaxSize(),
            state = listState,
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            item {
                Text(
                    text = "RivianGo Wear v2",
                    style = MaterialTheme.typography.title2,
                    color = RivianColors.CompassYellow,
                )
            }
            item {
                Text(
                    text = "Gen 1 • Gen 2 R1 • R2",
                    style = MaterialTheme.typography.caption1,
                )
            }
            item { StatusBanner(state.statusMessage) }

            if (state.mfaOtpToken != null) {
                item {
                    WatchTextField(
                        value = otpCode,
                        onValueChange = { otpCode = it },
                        placeholder = "6-digit MFA code",
                    )
                }
                item {
                    Chip(
                        onClick = { viewModel.submitMfa(otpCode) },
                        label = { Text("Verify MFA") },
                        colors = ChipDefaults.primaryChipColors(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            } else {
                item {
                    WatchTextField(
                        value = email,
                        onValueChange = { email = it },
                        placeholder = "Rivian email",
                    )
                }
                item {
                    WatchTextField(
                        value = password,
                        onValueChange = { password = it },
                        placeholder = "Password",
                        isPassword = true,
                    )
                }
                item {
                    Chip(
                        onClick = { viewModel.signIn(email, password) },
                        label = { Text(if (state.isLoading) "Signing in..." else "Sign In") },
                        colors = ChipDefaults.primaryChipColors(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                item {
                    Chip(
                        onClick = { viewModel.enterDemoMode() },
                        label = { Text("Demo (R2 / R1S / R1T)") },
                        secondaryLabel = { Text("Preview Gen 2 & R2 UI") },
                        colors = ChipDefaults.secondaryChipColors(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@Composable
fun DashboardScreen(
    viewModel: RivianWearViewModel,
    onNavigate: (String) -> Unit,
) {
    val state by viewModel.uiState.collectAsState()
    val listState = rememberScalingLazyListState()
    val vehicle = state.activeVehicle
    val caps = vehicle?.capabilities
    val telemetry = state.telemetry

    val socText = telemetry.batteryLevelPercent?.let { "${it.roundToInt()}%" } ?: "--%"
    val rangeText = telemetry.rangeKm?.let { km ->
        if (state.useImperialUnits) "${(km * 0.621371).roundToInt()} mi" else "${km.roundToInt()} km"
    } ?: "Not synced"
    val lockLabel = when (telemetry.isLocked) {
        true -> "Locked"
        false -> "Unlocked"
        null -> "Unknown"
    }

    Scaffold(
        timeText = { TimeText() },
        positionIndicator = { PositionIndicator(scalingLazyListState = listState) },
    ) {
        ScalingLazyColumn(
            modifier = Modifier.fillMaxSize(),
            state = listState,
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            item {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = vehicle?.safeDisplayName ?: "Rivian",
                        style = MaterialTheme.typography.title2,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val genText = buildString {
                        append(caps?.generation?.name ?: "GEN2")
                        if (caps?.usesAnyParallaxCommands == true) append(" • Parallax")
                    }
                    Text(
                        text = genText,
                        style = MaterialTheme.typography.caption1,
                        color = RivianColors.ForestGreen,
                    )
                }
            }

            item {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = socText,
                        style = MaterialTheme.typography.display1,
                        color = RivianColors.CompassYellow,
                    )
                    Text(
                        text = "$rangeText • $lockLabel",
                        style = MaterialTheme.typography.body2,
                    )
                }
            }

            item { StatusBanner(state.statusMessage) }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                ) {
                    CompactChip(
                        onClick = { viewModel.sendCommand(VehicleCommandSpec.Lock, "Lock") },
                        label = { Text("Lock") },
                        colors = ChipDefaults.secondaryChipColors(),
                        modifier = Modifier.semantics { contentDescription = "Lock vehicle" },
                    )
                    Spacer(Modifier.width(8.dp))
                    CompactChip(
                        onClick = { viewModel.sendCommand(VehicleCommandSpec.Unlock, "Unlock") },
                        label = { Text("Unlock") },
                        colors = ChipDefaults.primaryChipColors(),
                        modifier = Modifier.semantics { contentDescription = "Unlock vehicle" },
                    )
                }
            }

            if (state.vehicles.size > 1) {
                item {
                    Chip(
                        onClick = { viewModel.selectNextVehicle() },
                        label = { Text("Switch Vehicle") },
                        secondaryLabel = { Text("${state.selectedVehicleIndex + 1} of ${state.vehicles.size}") },
                        colors = ChipDefaults.secondaryChipColors(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            item {
                Chip(
                    onClick = { onNavigate(WearRoutes.CLIMATE) },
                    label = { Text("Climate") },
                    secondaryLabel = { Text(formatTemp(state.targetTempC, state.useImperialUnits)) },
                    colors = ChipDefaults.secondaryChipColors(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            item {
                Chip(
                    onClick = { onNavigate(WearRoutes.CLOSURES) },
                    label = { Text("Closures") },
                    secondaryLabel = {
                        Text(
                            when {
                                caps?.hasGearTunnel == true -> "Frunk, Tailgate, Tunnel"
                                caps?.hasRearDropDownWindow == true -> "Frunk, Liftgate, Rear Glass"
                                else -> "Frunk, Liftgate, Port"
                            },
                        )
                    },
                    colors = ChipDefaults.secondaryChipColors(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            item {
                Chip(
                    onClick = { onNavigate(WearRoutes.SEATS) },
                    label = { Text("Seats & Wheel") },
                    secondaryLabel = { Text(if (caps?.hasThirdRowSeats == true) "3 Rows + Wheel" else "2 Rows + Wheel") },
                    colors = ChipDefaults.secondaryChipColors(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            item {
                Chip(
                    onClick = { onNavigate(WearRoutes.CHARGING) },
                    label = { Text("Charging") },
                    secondaryLabel = { Text("Limit ${state.chargeLimitPct}%") },
                    colors = ChipDefaults.secondaryChipColors(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            item {
                Chip(
                    onClick = { onNavigate(WearRoutes.WATCH_KEY) },
                    label = { Text("Watch Key (BLE)") },
                    secondaryLabel = { Text(if (vehicle?.isPaired == true) "Paired" else "Setup Gen 2 / R2 Key") },
                    colors = ChipDefaults.secondaryChipColors(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            item {
                Chip(
                    onClick = { viewModel.refreshAll() },
                    label = { Text(if (state.isLoading) "Refreshing..." else "Refresh Status") },
                    colors = ChipDefaults.secondaryChipColors(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            item {
                Chip(
                    onClick = { onNavigate(WearRoutes.SETTINGS) },
                    label = { Text("Settings") },
                    colors = ChipDefaults.secondaryChipColors(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
fun ClimateScreen(viewModel: RivianWearViewModel) {
    val state by viewModel.uiState.collectAsState()
    val listState = rememberScalingLazyListState()
    val caps = state.activeVehicle?.capabilities
    val threshold = viewModel.tuningProfile.rotary.discreteStepThresholdPx

    Scaffold(
        timeText = { TimeText() },
        positionIndicator = { PositionIndicator(scalingLazyListState = listState) },
    ) {
        ScalingLazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .onAdaptiveRotarySteps(threshold) { steps ->
                    viewModel.adjustTargetTemp(steps * 0.5f)
                },
            state = listState,
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            item { Text("Climate", style = MaterialTheme.typography.title2) }
            item {
                Text(
                    text = formatTemp(state.targetTempC, state.useImperialUnits),
                    style = MaterialTheme.typography.display1,
                    color = RivianColors.CompassYellow,
                )
            }
            item {
                Row(horizontalArrangement = Arrangement.Center) {
                    CompactChip(
                        onClick = { viewModel.adjustTargetTemp(-0.5f) },
                        label = { Text("-") },
                    )
                    Spacer(Modifier.width(6.dp))
                    CompactChip(
                        onClick = { viewModel.commitTargetTemp() },
                        label = { Text("Set") },
                        colors = ChipDefaults.primaryChipColors(),
                    )
                    Spacer(Modifier.width(6.dp))
                    CompactChip(
                        onClick = { viewModel.adjustTargetTemp(0.5f) },
                        label = { Text("+") },
                    )
                }
            }
            item { StatusBanner(state.statusMessage) }

            item {
                ToggleChip(
                    checked = state.preconditioningActive,
                    onCheckedChange = { on ->
                        viewModel.sendCommand(
                            if (on) VehicleCommandSpec.PreconditioningEnable else VehicleCommandSpec.PreconditioningDisable,
                            if (on) "Climate On" else "Climate Off",
                        )
                    },
                    label = { Text("Cabin Climate") },
                    toggleControl = { Switch(checked = state.preconditioningActive) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            item {
                ToggleChip(
                    checked = state.defrostActive,
                    onCheckedChange = { on ->
                        viewModel.sendCommand(VehicleCommandSpec.SetDefrostDefog(on), if (on) "Defrost On" else "Defrost Off")
                    },
                    label = { Text("Defrost / Defog") },
                    toggleControl = { Switch(checked = state.defrostActive) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (caps != null && VehicleActionLayoutModel.supportsPetModeControl(caps)) {
                item {
                    ToggleChip(
                        checked = state.petModeActive,
                        onCheckedChange = { on ->
                            viewModel.sendCommand(VehicleCommandSpec.SetPetMode(on), if (on) "Pet Comfort On" else "Pet Comfort Off")
                        },
                        label = { Text("Pet Comfort") },
                        toggleControl = { Switch(checked = state.petModeActive) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            if (caps != null && VehicleActionLayoutModel.supportsClimateHoldControl(caps)) {
                item {
                    ToggleChip(
                        checked = state.climateHoldActive,
                        onCheckedChange = { on ->
                            viewModel.sendCommand(VehicleCommandSpec.SetClimateHold(on), if (on) "Climate Hold On" else "Climate Hold Off")
                        },
                        label = { Text("Climate Hold") },
                        toggleControl = { Switch(checked = state.climateHoldActive) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@Composable
fun ClosuresScreen(viewModel: RivianWearViewModel) {
    val state by viewModel.uiState.collectAsState()
    val listState = rememberScalingLazyListState()
    val caps = state.activeVehicle?.capabilities
    val actions = remember(caps) {
        caps?.let { VehicleActionLayoutModel.closuresFor(it) } ?: emptyList()
    }

    Scaffold(
        timeText = { TimeText() },
        positionIndicator = { PositionIndicator(scalingLazyListState = listState) },
    ) {
        ScalingLazyColumn(
            modifier = Modifier.fillMaxSize(),
            state = listState,
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            item {
                Text(
                    text = "${state.activeVehicle?.model?.displayName ?: "Rivian"} Closures",
                    style = MaterialTheme.typography.title3,
                )
            }
            item { StatusBanner(state.statusMessage) }

            items(actions, key = { it.id }) { action ->
                val openCmd = action.openCommand
                val closeCmd = action.closeCommand
                if (action.isReadOnlyIndicator) {
                    val rearGlassState = when (state.telemetry.isRearWindowClosed) {
                        true -> "Closed"
                        false -> "Open"
                        null -> "Unknown"
                    }
                    Chip(
                        onClick = { viewModel.refreshAll() },
                        label = { Text(action.label) },
                        secondaryLabel = { Text("R2 Rear Glass: $rearGlassState") },
                        colors = ChipDefaults.secondaryChipColors(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else if (openCmd != null && closeCmd != null) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(action.label, style = MaterialTheme.typography.caption1)
                        Spacer(Modifier.height(2.dp))
                        Row(horizontalArrangement = Arrangement.Center) {
                            CompactChip(
                                onClick = { viewModel.sendCommand(openCmd, "Open ${action.label}") },
                                label = { Text("Open") },
                                colors = ChipDefaults.primaryChipColors(),
                            )
                            Spacer(Modifier.width(6.dp))
                            CompactChip(
                                onClick = { viewModel.sendCommand(closeCmd, "Close ${action.label}") },
                                label = { Text("Close") },
                                colors = ChipDefaults.secondaryChipColors(),
                            )
                        }
                    }
                } else if (openCmd != null) {
                    Chip(
                        onClick = { viewModel.sendCommand(openCmd, "Release ${action.label}") },
                        label = { Text("Release ${action.label}") },
                        colors = ChipDefaults.secondaryChipColors(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@Composable
fun SeatsScreen(viewModel: RivianWearViewModel) {
    val state by viewModel.uiState.collectAsState()
    val listState = rememberScalingLazyListState()
    val caps = state.activeVehicle?.capabilities
    val zones = remember(caps) {
        caps?.let { VehicleActionLayoutModel.seatZonesFor(it) } ?: emptyList()
    }

    Scaffold(
        timeText = { TimeText() },
        positionIndicator = { PositionIndicator(scalingLazyListState = listState) },
    ) {
        ScalingLazyColumn(
            modifier = Modifier.fillMaxSize(),
            state = listState,
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            item { Text("Seats & Wheel", style = MaterialTheme.typography.title2) }
            item { StatusBanner(state.statusMessage) }

            items(zones, key = { it.surface.name }) { zone ->
                val heatLevel = state.seatHeatLevels[zone.surface] ?: ConditioningLevel.OFF
                Chip(
                    onClick = { viewModel.cycleSeatConditioning(zone.surface, ConditioningType.HEAT) },
                    label = { Text("${zone.label} Heat") },
                    secondaryLabel = { Text(formatConditioningLevel(heatLevel)) },
                    colors = if (heatLevel != ConditioningLevel.OFF) ChipDefaults.primaryChipColors() else ChipDefaults.secondaryChipColors(),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (zone.supportsVent) {
                    val ventLevel = state.seatVentLevels[zone.surface] ?: ConditioningLevel.OFF
                    Spacer(Modifier.height(4.dp))
                    Chip(
                        onClick = { viewModel.cycleSeatConditioning(zone.surface, ConditioningType.VENT) },
                        label = { Text("${zone.label} Vent") },
                        secondaryLabel = { Text(formatConditioningLevel(ventLevel)) },
                        colors = ChipDefaults.secondaryChipColors(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@Composable
fun ChargingScreen(viewModel: RivianWearViewModel) {
    val state by viewModel.uiState.collectAsState()
    val listState = rememberScalingLazyListState()
    val threshold = viewModel.tuningProfile.rotary.discreteStepThresholdPx

    Scaffold(
        timeText = { TimeText() },
        positionIndicator = { PositionIndicator(scalingLazyListState = listState) },
    ) {
        ScalingLazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .onAdaptiveRotarySteps(threshold) { steps ->
                    viewModel.adjustChargeLimit(steps * 5)
                },
            state = listState,
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            item { Text("Charging Limit", style = MaterialTheme.typography.title3) }
            item {
                Text(
                    text = "${state.chargeLimitPct}%",
                    style = MaterialTheme.typography.display1,
                    color = RivianColors.CompassYellow,
                )
            }
            item {
                Row(horizontalArrangement = Arrangement.Center) {
                    CompactChip(onClick = { viewModel.adjustChargeLimit(-5) }, label = { Text("-5%") })
                    Spacer(Modifier.width(6.dp))
                    CompactChip(
                        onClick = { viewModel.commitChargeLimit() },
                        label = { Text("Apply") },
                        colors = ChipDefaults.primaryChipColors(),
                    )
                    Spacer(Modifier.width(6.dp))
                    CompactChip(onClick = { viewModel.adjustChargeLimit(5) }, label = { Text("+5%") })
                }
            }
            item { StatusBanner(state.statusMessage) }

            item {
                Chip(
                    onClick = {
                        val charging = state.telemetry.isCharging
                        viewModel.sendCommand(
                            if (charging) VehicleCommandSpec.StopCharging else VehicleCommandSpec.StartCharging,
                            if (charging) "Stop Charging" else "Start Charging",
                        )
                    },
                    label = { Text(if (state.telemetry.isCharging) "Stop Charging" else "Start Charging") },
                    colors = ChipDefaults.secondaryChipColors(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            item {
                Chip(
                    onClick = { viewModel.sendCommand(VehicleCommandSpec.OpenChargePort, "Open Charge Port") },
                    label = { Text("Open Charge Port") },
                    colors = ChipDefaults.secondaryChipColors(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
fun WatchKeyScreen(
    viewModel: RivianWearViewModel,
    onRequestBlePermissions: () -> Unit,
) {
    val state by viewModel.uiState.collectAsState()
    val pairing by viewModel.blePairingState.collectAsState()
    val listState = rememberScalingLazyListState()
    val vehicle = state.activeVehicle

    val pairingLabel = when (val p = pairing) {
        Gen2BlePairingManager.PairingState.Idle -> "Ready"
        is Gen2BlePairingManager.PairingState.Scanning -> "Scanning VAS UUID..."
        is Gen2BlePairingManager.PairingState.Connecting -> "Connecting (${p.attempt}/${p.maxAttempts})..."
        Gen2BlePairingManager.PairingState.HandshakingAuth1 -> "Auth #1 (HMAC)..."
        Gen2BlePairingManager.PairingState.HandshakingAuth2 -> "Auth #2 (ClientInfo)..."
        Gen2BlePairingManager.PairingState.WaitingForBond -> "SMP Bonding..."
        Gen2BlePairingManager.PairingState.FinalizingBond -> "Finalizing (4s hold)..."
        is Gen2BlePairingManager.PairingState.Paired -> "Paired (${p.detectedGeneration})"
        is Gen2BlePairingManager.PairingState.Failed -> "Failed: ${p.reason}"
    }

    Scaffold(
        timeText = { TimeText() },
        positionIndicator = { PositionIndicator(scalingLazyListState = listState) },
    ) {
        ScalingLazyColumn(
            modifier = Modifier.fillMaxSize(),
            state = listState,
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            item { Text("Gen 2 / R2 Key", style = MaterialTheme.typography.title2) }
            item {
                Text(
                    text = pairingLabel,
                    style = MaterialTheme.typography.caption1,
                    color = RivianColors.CompassYellow,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 8.dp),
                )
            }
            item { StatusBanner(state.statusMessage) }

            item {
                Chip(
                    onClick = { viewModel.enrollWatchKey() },
                    label = { Text("1. Enroll Cloud Key") },
                    secondaryLabel = { Text(if (vehicle?.vasPhoneId != null) "Enrolled" else "Register P-256 key") },
                    colors = ChipDefaults.secondaryChipColors(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            item {
                Chip(
                    onClick = {
                        onRequestBlePermissions()
                        viewModel.startBlePairing()
                    },
                    label = { Text("2. Pair BLE Key") },
                    secondaryLabel = { Text("Open Key Setup in vehicle") },
                    colors = ChipDefaults.primaryChipColors(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
fun SettingsScreen(viewModel: RivianWearViewModel) {
    val state by viewModel.uiState.collectAsState()
    val listState = rememberScalingLazyListState()
    val tuning = viewModel.tuningProfile

    Scaffold(
        timeText = { TimeText() },
        positionIndicator = { PositionIndicator(scalingLazyListState = listState) },
    ) {
        ScalingLazyColumn(
            modifier = Modifier.fillMaxSize(),
            state = listState,
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            item { Text("Settings", style = MaterialTheme.typography.title2) }
            item {
                Chip(
                    onClick = { viewModel.toggleUnits() },
                    label = { Text("Units") },
                    secondaryLabel = { Text(if (state.useImperialUnits) "Miles / °F" else "Kilometers / °C") },
                    colors = ChipDefaults.secondaryChipColors(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            item {
                Chip(
                    onClick = {},
                    label = { Text("Watch Profile") },
                    secondaryLabel = {
                        Text(
                            "${tuning.oemFamily.name} • Rotary=${tuning.rotary.hasRotaryEncoder} (${tuning.rotary.discreteStepThresholdPx.roundToInt()}px)",
                        )
                    },
                    colors = ChipDefaults.secondaryChipColors(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            item {
                Chip(
                    onClick = { viewModel.signOut() },
                    label = { Text("Sign Out") },
                    secondaryLabel = { Text("Clears Keystore tokens") },
                    colors = ChipDefaults.chipColors(backgroundColor = RivianColors.AlertCoral),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

private fun formatTemp(celsius: Float, imperial: Boolean): String =
    if (imperial) "${(celsius * 9f / 5f + 32f).roundToInt()}°F"
    else "${"%.1f".format(celsius)}°C"

private fun formatConditioningLevel(level: ConditioningLevel): String = when (level) {
    ConditioningLevel.OFF -> "Off"
    ConditioningLevel.LEVEL_1 -> "Low (1)"
    ConditioningLevel.LEVEL_2 -> "Med (2)"
    ConditioningLevel.LEVEL_3 -> "High (3)"
}
