package com.riviango.gen2

import java.util.UUID

/**
 * Result of routing a [VehicleCommandSpec] for a specific vehicle's capabilities.
 */
sealed interface RoutedCommand {
    /**
     * Send via GraphQL `SendRemoteCommand` (`sendParallaxPayload`).
     * Used on R2 and Gen 2 R1T/R1S whenever the category's `PVS_*_CMD` feature is `AVAILABLE`.
     */
    data class Parallax(
        val vehicleId: String,
        val rvm: String,
        val commandId: String,
        val parallaxPayloadB64: String,
    ) : RoutedCommand {
        val operationName: String get() = "SendRemoteCommand"
    }

    /**
     * Send via legacy GraphQL `sendVehicleCommand` with hex HMAC over `command + timestamp`.
     * Used on Gen 1 R1T/R1S and for categories without `PVS_*_CMD == AVAILABLE`.
     */
    data class Legacy(
        val vehicleId: String,
        val command: String,
        val params: Map<String, Any>,
        val timestampMs: Long,
        val hmacHex: String,
        val phoneId: String,
        val identityId: String,
    ) : RoutedCommand {
        val operationName: String get() = "sendVehicleCommand"
    }

    /**
     * Command is not supported on this vehicle's hardware or protocol generation.
     */
    data class Unsupported(val reason: String) : RoutedCommand
}

/**
 * Automatic per-category command router matching the official Rivian app's `PVS_*_CMD` decision logic.
 *
 * Checks hardware/feature eligibility first (e.g. blocks Gear Tunnel on R1S/R2, blocks CloseLiftgate
 * on R1T, blocks Windows Open/Close on R2 when `WINDOWS_CMD` is absent), then selects either
 * Parallax (`sendParallaxPayload`) or legacy (`sendVehicleCommand`).
 */
object CommandRouter {

    fun route(
        spec: VehicleCommandSpec,
        vehicle: VehicleKeyRecord,
        sharedSecret: ByteArray,
        commandId: String = UUID.randomUUID().toString(),
        timestampMs: Long = System.currentTimeMillis(),
    ): RoutedCommand {
        val caps = vehicle.capabilities
        val unsupportedReason = checkHardwareSupport(spec, caps)
        if (unsupportedReason != null) {
            return RoutedCommand.Unsupported(unsupportedReason)
        }

        val identityId = vehicle.identityId
        if (identityId.isNullOrBlank()) {
            return RoutedCommand.Unsupported("Vehicle phone key is not enrolled (missing identityId)")
        }

        // Route via Parallax if this command's category is enabled via PVS_*_CMD
        if (caps.usesParallax(spec.category)) {
            val encoded = ParallaxCommandEncoder.encodePayload(spec, vehicle.model)
            val signed = ParallaxCommandEncoder.encodeSignedEnvelope(
                vehicleId = vehicle.vehicleId,
                rvm = encoded.rvm,
                payload = encoded.payload,
                identityId = identityId,
                secret = sharedSecret,
                commandId = commandId,
                timestampMs = timestampMs,
            )
            return RoutedCommand.Parallax(
                vehicleId = vehicle.vehicleId,
                rvm = signed.rvm,
                commandId = signed.commandId,
                parallaxPayloadB64 = signed.parallaxPayloadB64,
            )
        }

        // Otherwise fall back to legacy sendVehicleCommand
        val legacyCmd = spec.legacyCommandName
            ?: return RoutedCommand.Unsupported(
                "${spec::class.simpleName} requires Parallax (${spec.category.featureFlag}) which is unavailable on this vehicle",
            )

        val phoneId = vehicle.vasPhoneId
        if (phoneId.isNullOrBlank()) {
            return RoutedCommand.Unsupported("Legacy command requires vasPhoneId")
        }

        val legacyParams = buildLegacyParams(spec)
        val hmacHex = RivianCrypto.signLegacyCommand(legacyCmd, timestampMs, sharedSecret)
        return RoutedCommand.Legacy(
            vehicleId = vehicle.vehicleId,
            command = legacyCmd,
            params = legacyParams,
            timestampMs = timestampMs,
            hmacHex = hmacHex,
            phoneId = phoneId,
            identityId = identityId,
        )
    }

    private fun checkHardwareSupport(spec: VehicleCommandSpec, caps: VehicleCapabilities): String? = when (spec) {
        VehicleCommandSpec.CloseLiftgate ->
            if (!caps.hasLiftgate) "${caps.model.displayName} does not have a powered liftgate" else null
        VehicleCommandSpec.ReleaseLeftSideBin,
        VehicleCommandSpec.ReleaseRightSideBin,
        -> if (!caps.hasGearTunnel) "${caps.model.displayName} does not have a Gear Tunnel" else null
        VehicleCommandSpec.OpenAllWindows,
        VehicleCommandSpec.CloseAllWindows,
        -> if (!caps.supportsRemoteWindows) "Remote window control is not supported on ${caps.model.displayName}" else null
        VehicleCommandSpec.HonkHorn,
        VehicleCommandSpec.FlashLights,
        -> if (!caps.supportsHonkAndFlash) "Honk/Flash is not available on this Parallax-only vehicle" else null
        VehicleCommandSpec.WakeVehicle ->
            if (!caps.requiresExplicitWakeCommand) {
                "Explicit WAKE_VEHICLE is not needed on Parallax vehicles (commands wake automatically)"
            } else {
                null
            }
        is VehicleCommandSpec.SetCabinSurface -> {
            if ((spec.surface == CabinSurface.SEAT_ROW_3_LEFT || spec.surface == CabinSurface.SEAT_ROW_3_RIGHT) &&
                !caps.hasThirdRowSeats
            ) {
                "${caps.model.displayName} does not have 3rd-row seats"
            } else {
                null
            }
        }
        else -> null
    }

    private fun buildLegacyParams(spec: VehicleCommandSpec): Map<String, Any> = when (spec) {
        is VehicleCommandSpec.SetPreconditioningTemp -> mapOf("HVAC_set_temp" to spec.celsius)
        is VehicleCommandSpec.SetDefrostDefog -> mapOf("level" to if (spec.enabled) 1 else 0)
        is VehicleCommandSpec.SetCabinSurface -> mapOf("level" to spec.toLegacyLevel())
        is VehicleCommandSpec.SetChargeLimit -> mapOf("SOC_limit" to spec.percent)
        else -> emptyMap()
    }
}
