package com.riviango.gen2

import java.util.Base64
import java.util.UUID

/**
 * Closure identifiers from Rivian's `body.proto` (`body.closures.open` / `body.closures.close`).
 */
enum class ClosureId(val protoValue: Int) {
    DOOR_FRONT_LEFT(1),
    DOOR_FRONT_RIGHT(2),
    DOOR_REAR_LEFT(3),
    DOOR_REAR_RIGHT(4),
    FRUNK(5),
    TAILGATE(6),
    LIFTGATE(7),
    SIDE_BIN_LEFT(8),
    SIDE_BIN_RIGHT(9),
    CHARGE_PORT(10),
    TONNEAU(11),
    WINDOW_FRONT_LEFT(12),
    WINDOW_FRONT_RIGHT(13),
    WINDOW_REAR_LEFT(14),
    WINDOW_REAR_RIGHT(15),
    WINDOW_REAR(16),
    GROUP_WINDOWS(10_000),
}

/**
 * Cabin surfaces for `comfort.cabin.set_cabin_surface` (`comfort.proto`).
 */
enum class CabinSurface(val protoValue: Int) {
    STEERING_WHEEL(1),
    REAR_GLASS(2),
    FRONT_GLASS(3),
    SIDEVIEW_MIRRORS(4),
    SEAT_ROW_1_LEFT(5),
    SEAT_ROW_1_MIDDLE(6),
    SEAT_ROW_1_RIGHT(7),
    SEAT_ROW_2_LEFT(8),
    SEAT_ROW_2_MIDDLE(9),
    SEAT_ROW_2_RIGHT(10),
    SEAT_ROW_3_LEFT(11),
    SEAT_ROW_3_MIDDLE(12),
    SEAT_ROW_3_RIGHT(13),
    WIPER_AREA(14),
}

enum class ConditioningType(val protoValue: Int) {
    HEAT(1),
    VENT(2),
}

enum class ConditioningLevel(val protoValue: Int) {
    OFF(0),
    LEVEL_1(1),
    LEVEL_2(2),
    LEVEL_3(3),
}

/**
 * High-level remote vehicle commands supported across Gen 1, Gen 2 (R1T/R1S), and R2.
 */
sealed interface VehicleCommandSpec {
    val category: CommandCategory
    val legacyCommandName: String?

    data object Lock : VehicleCommandSpec {
        override val category = CommandCategory.BODY
        override val legacyCommandName = "LOCK_ALL_CLOSURES_FEEDBACK"
    }

    data object Unlock : VehicleCommandSpec {
        override val category = CommandCategory.BODY
        override val legacyCommandName = "UNLOCK_ALL_CLOSURES"
    }

    data object OpenFrunk : VehicleCommandSpec {
        override val category = CommandCategory.BODY
        override val legacyCommandName = "OPEN_FRUNK"
    }

    data object CloseFrunk : VehicleCommandSpec {
        override val category = CommandCategory.BODY
        override val legacyCommandName = "CLOSE_FRUNK"
    }

    /**
     * Opens liftgate on R1S/R2 or unlatches tailgate on R1T.
     */
    data object OpenRearClosure : VehicleCommandSpec {
        override val category = CommandCategory.BODY
        override val legacyCommandName = "OPEN_LIFTGATE_UNLATCH_TAILGATE"
    }

    /** Closes powered liftgate on R1S/R2 (not supported on R1T manual tailgate). */
    data object CloseLiftgate : VehicleCommandSpec {
        override val category = CommandCategory.BODY
        override val legacyCommandName = "CLOSE_LIFTGATE"
    }

    data object ReleaseLeftSideBin : VehicleCommandSpec {
        override val category = CommandCategory.BODY
        override val legacyCommandName = "RELEASE_LEFT_SIDE_BIN"
    }

    data object ReleaseRightSideBin : VehicleCommandSpec {
        override val category = CommandCategory.BODY
        override val legacyCommandName = "RELEASE_RIGHT_SIDE_BIN"
    }

    data object OpenChargePort : VehicleCommandSpec {
        override val category = CommandCategory.BODY
        override val legacyCommandName = "OPEN_CHARGE_PORT_DOOR"
    }

    data object CloseChargePort : VehicleCommandSpec {
        override val category = CommandCategory.BODY
        override val legacyCommandName = "CLOSE_CHARGE_PORT_DOOR"
    }

    data object OpenAllWindows : VehicleCommandSpec {
        override val category = CommandCategory.BODY
        override val legacyCommandName = "OPEN_ALL_WINDOWS"
    }

    data object CloseAllWindows : VehicleCommandSpec {
        override val category = CommandCategory.BODY
        override val legacyCommandName = "CLOSE_ALL_WINDOWS"
    }

    data object PanicOn : VehicleCommandSpec {
        override val category = CommandCategory.SECURITY
        override val legacyCommandName = "PANIC_ON"
    }

    data object PanicOff : VehicleCommandSpec {
        override val category = CommandCategory.SECURITY
        override val legacyCommandName = "PANIC_OFF"
    }

    data object EnableGearGuardVideo : VehicleCommandSpec {
        override val category = CommandCategory.SECURITY
        override val legacyCommandName = "ENABLE_GEAR_GUARD_VIDEO"
    }

    data object DisableGearGuardVideo : VehicleCommandSpec {
        override val category = CommandCategory.SECURITY
        override val legacyCommandName = "DISABLE_GEAR_GUARD_VIDEO"
    }

    data object PreconditioningEnable : VehicleCommandSpec {
        override val category = CommandCategory.COMFORT
        override val legacyCommandName = "VEHICLE_CABIN_PRECONDITION_ENABLE"
    }

    data object PreconditioningDisable : VehicleCommandSpec {
        override val category = CommandCategory.COMFORT
        override val legacyCommandName = "VEHICLE_CABIN_PRECONDITION_DISABLE"
    }

    /** Target temperature in Celsius: 16.0..29.0, or 0.0 (LO) / 63.5 (HI). */
    data class SetPreconditioningTemp(val celsius: Float) : VehicleCommandSpec {
        override val category = CommandCategory.COMFORT
        override val legacyCommandName = "CABIN_PRECONDITIONING_SET_TEMP"
    }

    data class SetDefrostDefog(val enabled: Boolean) : VehicleCommandSpec {
        override val category = CommandCategory.COMFORT
        override val legacyCommandName = "CABIN_HVAC_DEFROST_DEFOG"
    }

    /**
     * Seat heating/ventilation.
     * Uses normalized [ConditioningLevel] (`OFF`, `LEVEL_1`..`LEVEL_3`), mapped automatically to:
     * - Parallax `ConditioningLevel` (0..3) + `CabinSurfaceStatus` (1=OFF, 2=ON)
     * - Legacy `level` param (`0, 2, 3, 4` for seats; `0, 1, 2, 3` for steering wheel)
     */
    data class SetCabinSurface(
        val surface: CabinSurface,
        val type: ConditioningType,
        val level: ConditioningLevel,
    ) : VehicleCommandSpec {
        override val category = CommandCategory.COMFORT
        override val legacyCommandName: String?
            get() = when (surface) {
                CabinSurface.STEERING_WHEEL ->
                    if (type == ConditioningType.HEAT) "CABIN_HVAC_STEERING_HEAT" else null
                CabinSurface.SEAT_ROW_1_LEFT ->
                    if (type == ConditioningType.HEAT) "CABIN_HVAC_LEFT_SEAT_HEAT" else "CABIN_HVAC_LEFT_SEAT_VENT"
                CabinSurface.SEAT_ROW_1_RIGHT ->
                    if (type == ConditioningType.HEAT) "CABIN_HVAC_RIGHT_SEAT_HEAT" else "CABIN_HVAC_RIGHT_SEAT_VENT"
                CabinSurface.SEAT_ROW_2_LEFT ->
                    if (type == ConditioningType.HEAT) "CABIN_HVAC_REAR_LEFT_SEAT_HEAT" else null
                CabinSurface.SEAT_ROW_2_RIGHT ->
                    if (type == ConditioningType.HEAT) "CABIN_HVAC_REAR_RIGHT_SEAT_HEAT" else null
                CabinSurface.SEAT_ROW_3_LEFT ->
                    if (type == ConditioningType.HEAT) "CABIN_HVAC_3RD_ROW_REAR_LEFT_SEAT_HEAT" else null
                CabinSurface.SEAT_ROW_3_RIGHT ->
                    if (type == ConditioningType.HEAT) "CABIN_HVAC_3RD_ROW_REAR_RIGHT_SEAT_HEAT" else null
                else -> null
            }

        fun toLegacyLevel(): Int = when (surface) {
            CabinSurface.STEERING_WHEEL -> level.protoValue // 0, 1, 2, 3
            else -> when (level) {
                ConditioningLevel.OFF -> 0
                ConditioningLevel.LEVEL_1 -> 2
                ConditioningLevel.LEVEL_2 -> 3
                ConditioningLevel.LEVEL_3 -> 4
            }
        }
    }

    /** Parallax-native Pet Comfort toggle (`comfort.cabin.set_pet_mode`). */
    data class SetPetMode(val enabled: Boolean) : VehicleCommandSpec {
        override val category = CommandCategory.COMFORT
        override val legacyCommandName: String? = null
    }

    /** Parallax-native Climate Hold toggle (`comfort.cabin.set_climate_hold`). */
    data class SetClimateHold(val enabled: Boolean) : VehicleCommandSpec {
        override val category = CommandCategory.COMFORT
        override val legacyCommandName: String? = null
    }

    data object StartCharging : VehicleCommandSpec {
        override val category = CommandCategory.ENERGY
        override val legacyCommandName = "START_CHARGING"
    }

    data object StopCharging : VehicleCommandSpec {
        override val category = CommandCategory.ENERGY
        override val legacyCommandName = "STOP_CHARGING"
    }

    /** Charging target SoC limit in percent (50..100). */
    data class SetChargeLimit(val percent: Int) : VehicleCommandSpec {
        override val category = CommandCategory.ENERGY
        override val legacyCommandName = "CHARGING_LIMITS"
    }

    data object InstallOtaNow : VehicleCommandSpec {
        override val category = CommandCategory.OTA
        override val legacyCommandName: String? = null
    }

    // Legacy-only commands (no Parallax equivalent in Rivian's mobile app)
    data object HonkHorn : VehicleCommandSpec {
        override val category = CommandCategory.LEGACY_ONLY
        override val legacyCommandName = "HONK_HORN"
    }

    data object FlashLights : VehicleCommandSpec {
        override val category = CommandCategory.LEGACY_ONLY
        override val legacyCommandName = "FLASH_LIGHTS"
    }

    data object WakeVehicle : VehicleCommandSpec {
        override val category = CommandCategory.LEGACY_ONLY
        override val legacyCommandName = "WAKE_VEHICLE"
    }
}

/**
 * Encoded Parallax RVM target + inner payload bytes before envelope signing.
 */
data class EncodedRvmCommand(
    val category: CommandCategory,
    val rvm: String,
    val payload: ByteArray,
) {
    override fun equals(other: Any?): Boolean =
        this === other || (
            other is EncodedRvmCommand &&
                category == other.category &&
                rvm == other.rvm &&
                payload.contentEquals(other.payload)
            )

    override fun hashCode(): Int {
        var r = category.hashCode()
        r = 31 * r + rvm.hashCode()
        r = 31 * r + payload.contentHashCode()
        return r
    }
}

/**
 * Signed Parallax Envelope ready for `SendRemoteCommand` (`sendParallaxPayload`).
 */
data class SignedParallaxEnvelope(
    val commandId: String,
    val rvm: String,
    val parallaxPayloadB64: String,
    val operationBytes: ByteArray,
    val signatureBytes: ByteArray,
) {
    override fun equals(other: Any?): Boolean =
        this === other || (
            other is SignedParallaxEnvelope &&
                commandId == other.commandId &&
                rvm == other.rvm &&
                parallaxPayloadB64 == other.parallaxPayloadB64 &&
                operationBytes.contentEquals(other.operationBytes) &&
                signatureBytes.contentEquals(other.signatureBytes)
            )

    override fun hashCode(): Int {
        var r = commandId.hashCode()
        r = 31 * r + rvm.hashCode()
        r = 31 * r + parallaxPayloadB64.hashCode()
        r = 31 * r + operationBytes.contentHashCode()
        r = 31 * r + signatureBytes.contentHashCode()
        return r
    }
}

enum class ParallaxProgress(val protoValue: Int, val label: String) {
    UNSPECIFIED(0, "unspecified"),
    WAKING_UP(1, "waking_up"),
    VALIDATING(2, "validating"),
    EXECUTING(3, "executing"),
    COMPLETE(4, "complete");

    companion object {
        fun fromProto(value: Int): ParallaxProgress =
            entries.firstOrNull { it.protoValue == value } ?: UNSPECIFIED
    }
}

enum class ParallaxResponseStatus(val protoValue: Int, val label: String) {
    UNDEFINED(0, "undefined"),
    SUCCESS(1, "success"),
    FAILED(2, "failed"),
    INVALID_REQUEST(3, "invalid_request"),
    NOT_SUPPORTED(4, "not_supported"),
    TIMEOUT(5, "timeout");

    companion object {
        fun fromProto(value: Int): ParallaxResponseStatus =
            entries.firstOrNull { it.protoValue == value } ?: UNDEFINED
    }
}

data class ParallaxCommandError(
    val code: Int,
    val message: String,
)

/**
 * Decoded `vehicleCommandStatePx` progress & completion message.
 */
data class ParallaxCommandState(
    val commandId: String?,
    val rvm: String,
    val progress: ParallaxProgress,
    val status: ParallaxResponseStatus?,
    val error: ParallaxCommandError?,
) {
    val isTerminalSuccess: Boolean
        get() = progress == ParallaxProgress.COMPLETE &&
            status == ParallaxResponseStatus.SUCCESS &&
            error == null

    val isTerminalFailure: Boolean
        get() = error != null ||
            status in setOf(
                ParallaxResponseStatus.FAILED,
                ParallaxResponseStatus.INVALID_REQUEST,
                ParallaxResponseStatus.NOT_SUPPORTED,
            )
}

/**
 * Encoder and state decoder for Rivian Parallax signed remote commands (`sendParallaxPayload`).
 *
 * Wire-compatible with `bretterer/rivian-python-client` (`parallax/command.py`,
 * `parallax/vehicle_command.py`) and `walthowd/rivian-gen2-key-poc` (`parallax.py`).
 */
object ParallaxCommandEncoder {

    // RVM topic strings
    const val RVM_LOCK = "body.locks.lock"
    const val RVM_UNLOCK = "body.locks.unlock"
    const val RVM_OPEN_CLOSURES = "body.closures.open"
    const val RVM_CLOSE_CLOSURES = "body.closures.close"
    const val RVM_ENABLE_PANIC = "security.alarm.enable_panic"
    const val RVM_DISABLE_PANIC = "security.alarm.disable_panic"
    const val RVM_ENABLE_VIDEO = "security.video_monitoring.enable_video_monitoring"
    const val RVM_DISABLE_VIDEO = "security.video_monitoring.disable_video_monitoring"
    const val RVM_ENABLE_PRECONDITIONING = "comfort.cabin.enable_preconditioning"
    const val RVM_DISABLE_PRECONDITIONING = "comfort.cabin.disable_preconditioning"
    const val RVM_SET_PRECONDITIONING_TEMP = "comfort.cabin.set_preconditioning_temperature"
    const val RVM_SET_DEFROST_DEFOG = "comfort.cabin.set_defrost_defog"
    const val RVM_SET_CABIN_SURFACE = "comfort.cabin.set_cabin_surface"
    const val RVM_SET_PET_MODE = "comfort.cabin.set_pet_mode"
    const val RVM_SET_CLIMATE_HOLD = "comfort.cabin.set_climate_hold"
    const val RVM_CLIMATE_HOLD_SETTING = "comfort.cabin.climate_hold_setting"
    const val RVM_START_CHARGING = "charging.energy.start_charging"
    const val RVM_STOP_CHARGING = "charging.energy.stop_charging"
    const val RVM_SET_CHARGE_LIMIT = "charging.energy.set_charge_limit"
    const val RVM_OTA_INSTALL_NOW = "ota.install.install_now"

    private const val PARALLAX_OPERATION_REQUEST = 3L
    private const val DATA_SIGNATURE_TYPE_HMAC_SHA256 = 1L

    private const val CABIN_SURFACE_OFF = 1
    private const val CABIN_SURFACE_ON = 2
    private const val DEFROST_DEFOG_DEFROST = 3
    private const val DEFROST_OFF = 4
    private const val ACTION_ON = 1
    private const val ACTION_OFF = 2

    fun encodeClosures(vararg closures: ClosureId): ByteArray {
        require(closures.isNotEmpty()) { "At least one closure must be specified" }
        val packed = ProtoWire.concat(*closures.map { ProtoWire.encodeVarint(it.protoValue) }.toTypedArray())
        return ProtoWire.fieldBytes(1, packed)
    }

    fun encodeUnlock(all: Boolean = true): ByteArray =
        if (all) ProtoWire.fieldBool(1, true) else ProtoWire.fieldBool(2, true)

    fun encodeTemperature(celsius: Float): ByteArray {
        require((celsius in 16.0f..29.0f) || celsius == 0.0f || celsius == 63.5f) {
            "Temperature must be 16-29 °C (or 0.0/63.5 for LO/HI), got $celsius"
        }
        return ProtoWire.fieldFloat(1, celsius)
    }

    fun encodeDefrostDefog(enabled: Boolean): ByteArray =
        ProtoWire.fieldVarint(1, if (enabled) DEFROST_DEFOG_DEFROST else DEFROST_OFF)

    fun encodeActionRequest(enabled: Boolean): ByteArray =
        ProtoWire.fieldVarint(1, if (enabled) ACTION_ON else ACTION_OFF)

    fun encodeChargeLimit(percent: Int): ByteArray {
        require(percent in 50..100) { "Charge limit must be 50..100%, got $percent" }
        return ProtoWire.fieldVarint(1, percent)
    }

    fun encodeCabinSurface(
        surface: CabinSurface,
        type: ConditioningType,
        level: ConditioningLevel,
    ): ByteArray {
        val status = if (level == ConditioningLevel.OFF) CABIN_SURFACE_OFF else CABIN_SURFACE_ON
        val parts = mutableListOf(ProtoWire.fieldVarint(1, surface.protoValue))
        // Proto3 omits field 2 when level == 0 (CONDITIONING_LEVEL_UNSPECIFIED)
        if (level != ConditioningLevel.OFF) {
            parts.add(ProtoWire.fieldVarint(2, level.protoValue))
        }
        parts.add(ProtoWire.fieldVarint(3, status))
        parts.add(ProtoWire.fieldVarint(4, type.protoValue))
        return ProtoWire.concat(*parts.toTypedArray())
    }

    /**
     * Encodes `comfort.cabin.climate_hold_setting` duration (2–8 hours in 15-minute increments).
     */
    fun encodeClimateHoldDurationMinutes(minutes: Int): ByteArray {
        require(minutes in 120..480 && minutes % 15 == 0) {
            "Climate hold duration must be 120..480 minutes in 15-minute steps, got $minutes"
        }
        return ProtoWire.fieldVarint(1, minutes * 60)
    }

    /**
     * Translates a [VehicleCommandSpec] into its Parallax `(category, rvm, payload)` tuple.
     *
     * @throws IllegalArgumentException if the command has no Parallax equivalent (e.g. Honk/Flash/Wake).
     */
    fun encodePayload(spec: VehicleCommandSpec, model: VehicleModel): EncodedRvmCommand = when (spec) {
        VehicleCommandSpec.Lock -> EncodedRvmCommand(CommandCategory.BODY, RVM_LOCK, ByteArray(0))
        VehicleCommandSpec.Unlock -> EncodedRvmCommand(CommandCategory.BODY, RVM_UNLOCK, encodeUnlock(all = true))
        VehicleCommandSpec.OpenFrunk -> EncodedRvmCommand(CommandCategory.BODY, RVM_OPEN_CLOSURES, encodeClosures(ClosureId.FRUNK))
        VehicleCommandSpec.CloseFrunk -> EncodedRvmCommand(CommandCategory.BODY, RVM_CLOSE_CLOSURES, encodeClosures(ClosureId.FRUNK))
        VehicleCommandSpec.OpenRearClosure -> {
            val target = if (model == VehicleModel.R1T) ClosureId.TAILGATE else ClosureId.LIFTGATE
            EncodedRvmCommand(CommandCategory.BODY, RVM_OPEN_CLOSURES, encodeClosures(target))
        }
        VehicleCommandSpec.CloseLiftgate -> {
            require(model != VehicleModel.R1T) { "R1T tailgate does not support powered close" }
            EncodedRvmCommand(CommandCategory.BODY, RVM_CLOSE_CLOSURES, encodeClosures(ClosureId.LIFTGATE))
        }
        VehicleCommandSpec.ReleaseLeftSideBin ->
            EncodedRvmCommand(CommandCategory.BODY, RVM_OPEN_CLOSURES, encodeClosures(ClosureId.SIDE_BIN_LEFT))
        VehicleCommandSpec.ReleaseRightSideBin ->
            EncodedRvmCommand(CommandCategory.BODY, RVM_OPEN_CLOSURES, encodeClosures(ClosureId.SIDE_BIN_RIGHT))
        VehicleCommandSpec.OpenChargePort ->
            EncodedRvmCommand(CommandCategory.BODY, RVM_OPEN_CLOSURES, encodeClosures(ClosureId.CHARGE_PORT))
        VehicleCommandSpec.CloseChargePort ->
            EncodedRvmCommand(CommandCategory.BODY, RVM_CLOSE_CLOSURES, encodeClosures(ClosureId.CHARGE_PORT))
        VehicleCommandSpec.OpenAllWindows ->
            EncodedRvmCommand(CommandCategory.BODY, RVM_OPEN_CLOSURES, encodeClosures(ClosureId.GROUP_WINDOWS))
        VehicleCommandSpec.CloseAllWindows ->
            EncodedRvmCommand(CommandCategory.BODY, RVM_CLOSE_CLOSURES, encodeClosures(ClosureId.GROUP_WINDOWS))
        VehicleCommandSpec.PanicOn ->
            EncodedRvmCommand(CommandCategory.SECURITY, RVM_ENABLE_PANIC, ByteArray(0))
        VehicleCommandSpec.PanicOff ->
            EncodedRvmCommand(CommandCategory.SECURITY, RVM_DISABLE_PANIC, ByteArray(0))
        VehicleCommandSpec.EnableGearGuardVideo ->
            EncodedRvmCommand(CommandCategory.SECURITY, RVM_ENABLE_VIDEO, ByteArray(0))
        VehicleCommandSpec.DisableGearGuardVideo ->
            EncodedRvmCommand(CommandCategory.SECURITY, RVM_DISABLE_VIDEO, ByteArray(0))
        VehicleCommandSpec.PreconditioningEnable ->
            EncodedRvmCommand(CommandCategory.COMFORT, RVM_ENABLE_PRECONDITIONING, ByteArray(0))
        VehicleCommandSpec.PreconditioningDisable ->
            EncodedRvmCommand(CommandCategory.COMFORT, RVM_DISABLE_PRECONDITIONING, ByteArray(0))
        is VehicleCommandSpec.SetPreconditioningTemp ->
            EncodedRvmCommand(CommandCategory.COMFORT, RVM_SET_PRECONDITIONING_TEMP, encodeTemperature(spec.celsius))
        is VehicleCommandSpec.SetDefrostDefog ->
            EncodedRvmCommand(CommandCategory.COMFORT, RVM_SET_DEFROST_DEFOG, encodeDefrostDefog(spec.enabled))
        is VehicleCommandSpec.SetCabinSurface ->
            EncodedRvmCommand(
                CommandCategory.COMFORT,
                RVM_SET_CABIN_SURFACE,
                encodeCabinSurface(spec.surface, spec.type, spec.level),
            )
        is VehicleCommandSpec.SetPetMode ->
            EncodedRvmCommand(CommandCategory.COMFORT, RVM_SET_PET_MODE, encodeActionRequest(spec.enabled))
        is VehicleCommandSpec.SetClimateHold ->
            EncodedRvmCommand(CommandCategory.COMFORT, RVM_SET_CLIMATE_HOLD, encodeActionRequest(spec.enabled))
        VehicleCommandSpec.StartCharging ->
            EncodedRvmCommand(CommandCategory.ENERGY, RVM_START_CHARGING, ByteArray(0))
        VehicleCommandSpec.StopCharging ->
            EncodedRvmCommand(CommandCategory.ENERGY, RVM_STOP_CHARGING, ByteArray(0))
        is VehicleCommandSpec.SetChargeLimit ->
            EncodedRvmCommand(CommandCategory.ENERGY, RVM_SET_CHARGE_LIMIT, encodeChargeLimit(spec.percent))
        VehicleCommandSpec.InstallOtaNow ->
            EncodedRvmCommand(CommandCategory.OTA, RVM_OTA_INSTALL_NOW, ByteArray(0))
        VehicleCommandSpec.HonkHorn,
        VehicleCommandSpec.FlashLights,
        VehicleCommandSpec.WakeVehicle,
        -> throw IllegalArgumentException("${spec::class.simpleName} has no Parallax equivalent")
    }

    /**
     * Wraps and signs an RVM operation into a Base64-encoded Parallax `Envelope`
     * matching `rivian-python-client/src/rivian/parallax/command.py::encode_command`.
     */
    fun encodeSignedEnvelope(
        vehicleId: String,
        rvm: String,
        payload: ByteArray,
        identityId: String,
        secret: ByteArray,
        commandId: String = UUID.randomUUID().toString(),
        timestampMs: Long = System.currentTimeMillis(),
    ): SignedParallaxEnvelope {
        require(vehicleId.isNotBlank()) { "vehicleId must not be blank" }
        require(rvm.isNotBlank()) { "rvm must not be blank" }
        require(identityId.isNotBlank()) { "identityId must not be blank" }
        require(secret.size == 32) { "secret must be 32 bytes" }
        require(timestampMs >= 0L) { "timestampMs must be non-negative" }

        val commandIdBytes = Gen2BleProtocol.uuidToBytes(commandId)
        val seconds = timestampMs / 1_000L
        val nanos = ((timestampMs % 1_000L) * 1_000_000L).toInt()
        val timestampBytes = encodeTimestamp(seconds, nanos)

        val opParts = mutableListOf(
            ProtoWire.fieldString(1, rvm),
            ProtoWire.fieldVarint(2, PARALLAX_OPERATION_REQUEST),
            ProtoWire.fieldBytes(3, commandIdBytes),
        )
        if (payload.isNotEmpty()) {
            opParts.add(ProtoWire.fieldBytes(4, payload))
        }
        opParts.add(ProtoWire.fieldBytes(5, timestampBytes))
        opParts.add(ProtoWire.fieldString(7, vehicleId))
        val operationBytes = ProtoWire.concat(*opParts.toTypedArray())

        val signatureBytes = RivianCrypto.hmacSha256(secret, operationBytes)
        val compositeBytes = ProtoWire.fieldBytes(2, operationBytes)
        val signatureMsg = ProtoWire.concat(
            ProtoWire.fieldVarint(1, DATA_SIGNATURE_TYPE_HMAC_SHA256),
            ProtoWire.fieldBytes(2, signatureBytes),
        )
        val securityInfo = ProtoWire.concat(
            ProtoWire.fieldBytes(1, signatureMsg),
            ProtoWire.fieldString(2, identityId),
        )

        val envelopeBytes = ProtoWire.concat(
            ProtoWire.fieldBytes(10, compositeBytes),
            ProtoWire.fieldBytes(12, timestampBytes),
            ProtoWire.fieldBytes(16, commandIdBytes),
            ProtoWire.fieldBytes(17, securityInfo),
        )

        return SignedParallaxEnvelope(
            commandId = commandId,
            rvm = rvm,
            parallaxPayloadB64 = Base64.getEncoder().encodeToString(envelopeBytes),
            operationBytes = operationBytes,
            signatureBytes = signatureBytes,
        )
    }

    /**
     * Decodes a Base64 `vehicleCommandStatePx.payload` protobuf message (`CommandState`).
     */
    fun decodeCommandState(base64Payload: String?): ParallaxCommandState? {
        if (base64Payload.isNullOrBlank()) return null
        val raw = try {
            Base64.getDecoder().decode(base64Payload)
        } catch (_: IllegalArgumentException) {
            return null
        }
        if (raw.isEmpty()) return null

        return try {
            val fields = ProtoWire.parseFields(raw)
            val cmdIdRaw = ProtoWire.singleBytes(fields, 1)
            val cmdId = if (cmdIdRaw.size == 16) Gen2BleProtocol.bytesToUuid(cmdIdRaw) else null
            val rvm = ProtoWire.singleString(fields, 2)
            val progress = ParallaxProgress.fromProto(ProtoWire.singleVarint(fields, 3, 0L).toInt())

            var status: ParallaxResponseStatus? = null
            var error: ParallaxCommandError? = null

            val dataField = ProtoWire.singleValue(fields, 5)
            val opErrField = ProtoWire.singleValue(fields, 4)

            if (dataField is ProtoWire.Value.Bytes) {
                val resFields = ProtoWire.parseFields(dataField.value)
                status = ParallaxResponseStatus.fromProto(ProtoWire.singleVarint(resFields, 1, 0L).toInt())
                val errVal = ProtoWire.singleValue(resFields, 2)
                if (errVal is ProtoWire.Value.Bytes) {
                    val errFields = ProtoWire.parseFields(errVal.value)
                    error = ParallaxCommandError(
                        code = ProtoWire.singleVarint(errFields, 1, 0L).toInt(),
                        message = ProtoWire.singleString(errFields, 2),
                    )
                }
            } else if (opErrField is ProtoWire.Value.Bytes) {
                val errFields = ProtoWire.parseFields(opErrField.value)
                error = ParallaxCommandError(
                    code = ProtoWire.singleVarint(errFields, 1, 0L).toInt(),
                    message = ProtoWire.singleString(errFields, 2),
                )
            }

            ParallaxCommandState(
                commandId = cmdId,
                rvm = rvm,
                progress = progress,
                status = status,
                error = error,
            )
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun encodeTimestamp(seconds: Long, nanos: Int): ByteArray {
        val parts = mutableListOf<ByteArray>()
        if (seconds != 0L) parts.add(ProtoWire.fieldVarint(1, seconds))
        if (nanos != 0) parts.add(ProtoWire.fieldVarint(2, nanos))
        return ProtoWire.concat(*parts.toTypedArray())
    }
}
