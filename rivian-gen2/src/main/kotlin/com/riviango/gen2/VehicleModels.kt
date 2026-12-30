package com.riviango.gen2

/**
 * Rivian vehicle model classification supporting R1T, R1S, R2, and EDV.
 */
enum class VehicleModel(val apiCode: String, val displayName: String) {
    R1T("R1T", "Rivian R1T"),
    R1S("R1S", "Rivian R1S"),
    R2("R2", "Rivian R2"),
    EDV("EDV", "Rivian EDV"),
    UNKNOWN("UNKNOWN", "Rivian");

    companion object {
        fun fromApiString(raw: String?): VehicleModel {
            val normalized = raw?.trim()?.uppercase() ?: return UNKNOWN
            return when {
                normalized.startsWith("R1T") -> R1T
                normalized.startsWith("R1S") -> R1S
                normalized.startsWith("R2") -> R2
                normalized.startsWith("EDV") || normalized.startsWith("RCV") -> EDV
                else -> UNKNOWN
            }
        }
    }
}

/**
 * Vehicle electrical/software generation.
 *
 * - [GEN1]: 2022–2024 R1T/R1S using legacy `sendVehicleCommand` and Gen 1 BLE pairing.
 * - [GEN2]: 2025+ R1T/R1S using Gen 2 BLE Phone Key (`72cddca3-...`) and optionally Parallax commands.
 * - [R2]: 2026+ R2 platform using Gen 2/R2 BLE Phone Key and Parallax (`PVS_*_CMD`) commands.
 */
enum class VehicleGeneration {
    GEN1,
    GEN2,
    R2,
    UNKNOWN,
}

/**
 * Command transport category mapped to Rivian `supportedFeatures` flags.
 */
enum class CommandCategory(val featureFlag: String?) {
    BODY(SupportedFeatureFlags.PVS_BD_CMD),
    SECURITY(SupportedFeatureFlags.PVS_SEC_CMD),
    COMFORT(SupportedFeatureFlags.PVS_COMF_CMD),
    ENERGY(SupportedFeatureFlags.PVS_ENRG_CMD),
    OTA(SupportedFeatureFlags.PVS_OTA_CMD),
    LEGACY_ONLY(null),
}

/**
 * Known Rivian `vehicleState.supportedFeatures[].name` feature flag keys.
 */
object SupportedFeatureFlags {
    const val STATUS_AVAILABLE = "AVAILABLE"

    // Parallax per-category command flags
    const val PVS_BD_CMD = "PVS_BD_CMD"
    const val PVS_SEC_CMD = "PVS_SEC_CMD"
    const val PVS_COMF_CMD = "PVS_COMF_CMD"
    const val PVS_ENRG_CMD = "PVS_ENRG_CMD"
    const val PVS_OTA_CMD = "PVS_OTA_CMD"

    // Closure & hardware capability flags
    const val LIFTGATE_CMD = "LIFTGATE_CMD"
    const val TAILGATE_CMD = "TAILGATE_CMD"
    const val SIDE_BIN_NXT_ACT = "SIDE_BIN_NXT_ACT"
    const val TONNEAU_CMD = "TONNEAU_CMD"
    const val WINDOWS_CMD = "WINDOWS_CMD"
    const val CHARG_PORT_DOOR_COMMAND = "CHARG_PORT_DOOR_COMMAND"
    const val HONK_AND_FLASH_COMMAND = "HONK_AND_FLASH_COMMAND"
    const val SCHED_DPRT = "SCHED_DPRT"
    const val PET_MODE = "PET_MODE"
    const val CLIMATE_HOLD = "CLIMATE_HOLD"
}

/**
 * Derived per-vehicle capability matrix built from `model`, `modelYear`, and `supportedFeatures`.
 *
 * Prevents R1T-hardcoded UI/commands from leaking onto R1S and R2 (e.g., Gear Tunnel on R1S/R2,
 * Tailgate vs Liftgate, R2 missing remote window open/close, R1S 3rd-row seats).
 */
data class VehicleCapabilities(
    val model: VehicleModel,
    val modelYear: Int?,
    val supportedFeatures: Map<String, String>,
) {
    fun isFeatureAvailable(flag: String): Boolean =
        supportedFeatures[flag]?.equals(SupportedFeatureFlags.STATUS_AVAILABLE, ignoreCase = true) == true

    fun hasFeatureMetadata(): Boolean = supportedFeatures.isNotEmpty()

    fun usesParallax(category: CommandCategory): Boolean {
        val flag = category.featureFlag ?: return false
        return isFeatureAvailable(flag)
    }

    val usesAnyParallaxCommands: Boolean
        get() = listOf(
            CommandCategory.BODY,
            CommandCategory.SECURITY,
            CommandCategory.COMFORT,
            CommandCategory.ENERGY,
            CommandCategory.OTA,
        ).any(::usesParallax)

    val generation: VehicleGeneration
        get() = when {
            model == VehicleModel.R2 -> VehicleGeneration.R2
            usesAnyParallaxCommands -> VehicleGeneration.GEN2
            modelYear != null && modelYear >= 2025 && (model == VehicleModel.R1T || model == VehicleModel.R1S) ->
                VehicleGeneration.GEN2
            modelYear != null && modelYear in 2021..2024 && (model == VehicleModel.R1T || model == VehicleModel.R1S) ->
                VehicleGeneration.GEN1
            else -> VehicleGeneration.UNKNOWN
        }

    /** True for R1T tailgate (unlatch-only). */
    val hasTailgate: Boolean
        get() = model == VehicleModel.R1T || isFeatureAvailable(SupportedFeatureFlags.TAILGATE_CMD)

    /** True for R1S and R2 powered liftgate (open + close). */
    val hasLiftgate: Boolean
        get() = when {
            isFeatureAvailable(SupportedFeatureFlags.LIFTGATE_CMD) -> true
            model == VehicleModel.R1S || model == VehicleModel.R2 -> true
            else -> false
        }

    /** True only on R1T (Gear Tunnel left & right side bins). */
    val hasGearTunnel: Boolean
        get() = model == VehicleModel.R1T || isFeatureAvailable(SupportedFeatureFlags.SIDE_BIN_NXT_ACT)

    /** True on R1T equipped with powered tonneau cover. */
    val hasPoweredTonneau: Boolean
        get() = isFeatureAvailable(SupportedFeatureFlags.TONNEAU_CMD)

    /** True on R2 (drop-down rear liftgate glass telemetry `windowRearClosed`). */
    val hasRearDropDownWindow: Boolean
        get() = model == VehicleModel.R2

    /**
     * Remote window open/close (`OPEN_ALL_WINDOWS` / `CLOSE_ALL_WINDOWS`).
     * R2 vehicles do not advertise `WINDOWS_CMD`; honor explicit feature flag when present.
     */
    val supportsRemoteWindows: Boolean
        get() = when {
            hasFeatureMetadata() -> isFeatureAvailable(SupportedFeatureFlags.WINDOWS_CMD)
            model == VehicleModel.R2 -> false
            else -> true
        }

    val supportsChargePortDoor: Boolean
        get() = if (hasFeatureMetadata()) {
            isFeatureAvailable(SupportedFeatureFlags.CHARG_PORT_DOOR_COMMAND) ||
                usesParallax(CommandCategory.BODY)
        } else {
            true
        }

    /** R1S has 3rd-row heated seats; R1T and R2 are 2-row vehicles. */
    val hasThirdRowSeats: Boolean
        get() = model == VehicleModel.R1S

    /** Honk & Flash stay legacy-only (`HONK_AND_FLASH_COMMAND`); absent on Parallax-only R2s. */
    val supportsHonkAndFlash: Boolean
        get() = when {
            hasFeatureMetadata() && supportedFeatures.containsKey(SupportedFeatureFlags.HONK_AND_FLASH_COMMAND) ->
                isFeatureAvailable(SupportedFeatureFlags.HONK_AND_FLASH_COMMAND)
            model == VehicleModel.R2 && usesParallax(CommandCategory.BODY) -> false
            else -> true
        }

    /**
     * Legacy `WAKE_VEHICLE` is not needed (and may be unsupported) on Parallax-only vehicles
     * because `sendParallaxPayload` automatically sets `requiresWakeup: true`.
     */
    val requiresExplicitWakeCommand: Boolean
        get() = !usesAnyParallaxCommands
}

/**
 * Per-vehicle phone key enrollment & metadata record.
 *
 * Fixes RivianGo Wear v1.0.0 bugs where:
 * 1. `vas.vasVehicleId` was queried by GraphQL but discarded instead of persisted.
 * 2. Multi-vehicle accounts overwrote the single stored `vehiclePublicKey` with the last vehicle.
 */
data class VehicleKeyRecord(
    val vehicleId: String,
    val vin: String? = null,
    val nickname: String? = null,
    val model: VehicleModel = VehicleModel.UNKNOWN,
    val modelYear: Int? = null,
    /** 128-bit UUID advertised over BLE by Gen 2 R1 and R2 (`vas.vasVehicleId`). */
    val vasVehicleId: String? = null,
    /** Vehicle uncompressed P-256 public key hex (`vas.vehiclePublicKey`). */
    val vehiclePublicKeyHex: String? = null,
    /** Enrolled phone's 128-bit UUID (`enrolledPhones[].vas.vasPhoneId`). */
    val vasPhoneId: String? = null,
    /** Enrolled phone's identity ID (`enrolledPhones[].vas.publicKey` / `mappedIdentityId`). */
    val identityId: String? = null,
    val isPaired: Boolean = false,
    val supportedFeatures: Map<String, String> = emptyMap(),
) {
    val capabilities: VehicleCapabilities
        get() = VehicleCapabilities(
            model = model,
            modelYear = modelYear,
            supportedFeatures = supportedFeatures,
        )

    /** Safe display name (handles R2 vehicles that return null nickname from API). */
    val safeDisplayName: String
        get() = nickname?.takeIf { it.isNotBlank() } ?: model.displayName
}
