package com.riviango.wear.improvements.device

import android.content.Context
import android.hardware.input.InputManager
import android.os.Build
import android.view.InputDevice
import android.view.ViewConfiguration
import androidx.core.view.ViewConfigurationCompat
import kotlin.math.abs

/**
 * OEM watch family classification used to tune BLE scan budgets, GATT retry delays,
 * and rotary input feel across the Wear OS ecosystem.
 */
enum class WatchOemFamily {
    SAMSUNG_GALAXY_WATCH,
    GOOGLE_PIXEL_WATCH,
    ONEPLUS_DUAL_CHIP,
    MOBVOI_TICWATCH,
    XIAOMI_WATCH,
    GENERIC_WEAR_OS,
}

/**
 * Hardware-verified rotary input configuration.
 */
data class RotaryHardwareProfile(
    val hasRotaryEncoder: Boolean,
    val scrollFactorPx: Float,
    /** Recommended pixel delta to trigger one discrete step (e.g. +1% charge limit or +1°F). */
    val discreteStepThresholdPx: Float,
)

/**
 * OEM-specific BLE & UI tuning recommendations.
 */
data class WatchTuningProfile(
    val oemFamily: WatchOemFamily,
    val rotary: RotaryHardwareProfile,
    /** Initial scan duration before backing off to preserve watch battery. */
    val bleScanTimeoutMs: Long,
    /** Delay after closing a GATT 133 connection before retrying. */
    val gatt133RetryBaseDelayMs: Long,
    /** Maximum concurrent GATT retries before surfacing an actionable error. */
    val maxGattRetries: Int,
    /** Prefer SCAN_MODE_BALANCED on dual-chip watches (OnePlus Watch 2/3/4) to avoid RTOS throttling. */
    val preferBalancedScanMode: Boolean,
    /** Minimum readable font size in sp for 40mm–41mm round displays. */
    val minBodyTextSp: Float,
)

/**
 * Replaces RivianGo Wear v1.0.0's broken `WearTelemetryCache.isGalaxyWatchWithBezel()` heuristic
 * (which checked `SM-R` / `"Watch"` and misclassified Galaxy Watch 7/8/Ultra `SM-L*` and missed
 * Pixel Watch 1–5, OnePlus Watch 3/4, and TicWatch Pro 5 crowns).
 */
object WearDeviceCapabilities {

    private const val DEFAULT_SCROLL_FACTOR_PX = 64f
    private const val MIN_ACCESSIBLE_BODY_SP = 12f

    fun detectOemFamily(
        manufacturer: String = Build.MANUFACTURER,
        model: String = Build.MODEL,
    ): WatchOemFamily {
        val mfg = manufacturer.trim().lowercase()
        val mdl = model.trim().lowercase()
        return when {
            mfg.contains("samsung") -> WatchOemFamily.SAMSUNG_GALAXY_WATCH
            mfg.contains("google") || mdl.contains("pixel watch") -> WatchOemFamily.GOOGLE_PIXEL_WATCH
            mfg.contains("oneplus") || mdl.startsWith("opwwe") -> WatchOemFamily.ONEPLUS_DUAL_CHIP
            mfg.contains("mobvoi") || mdl.contains("ticwatch") -> WatchOemFamily.MOBVOI_TICWATCH
            mfg.contains("xiaomi") -> WatchOemFamily.XIAOMI_WATCH
            else -> WatchOemFamily.GENERIC_WEAR_OS
        }
    }

    /**
     * Queries Android's [InputManager] for an actual [InputDevice.SOURCE_ROTARY_ENCODER]
     * and reads [ViewConfigurationCompat.getScaledVerticalScrollFactor] instead of guessing
     * from `Build.MODEL`.
     */
    fun detectRotaryHardware(context: Context): RotaryHardwareProfile {
        val inputManager = context.getSystemService(Context.INPUT_SERVICE) as? InputManager
        var hasRotary = false
        var bestScrollFactor = DEFAULT_SCROLL_FACTOR_PX

        val vc = ViewConfiguration.get(context)
        val systemScrollFactor = ViewConfigurationCompat.getScaledVerticalScrollFactor(vc, context)
        if (systemScrollFactor > 0f) {
            bestScrollFactor = systemScrollFactor
        }

        if (inputManager != null) {
            for (deviceId in inputManager.inputDeviceIds) {
                val device = inputManager.getInputDevice(deviceId) ?: continue
                if ((device.sources and InputDevice.SOURCE_ROTARY_ENCODER) != 0) {
                    hasRotary = true
                    break
                }
            }
        }

        // Normalize discrete detent step to ~75% of one scaled scroll factor, clamped safely
        val threshold = (bestScrollFactor * 0.75f).coerceIn(24f, 96f)
        return RotaryHardwareProfile(
            hasRotaryEncoder = hasRotary,
            scrollFactorPx = bestScrollFactor,
            discreteStepThresholdPx = threshold,
        )
    }

    fun buildTuningProfile(
        oemFamily: WatchOemFamily,
        rotary: RotaryHardwareProfile,
    ): WatchTuningProfile = when (oemFamily) {
        WatchOemFamily.ONEPLUS_DUAL_CHIP -> WatchTuningProfile(
            oemFamily = oemFamily,
            rotary = rotary,
            bleScanTimeoutMs = 20_000L,
            gatt133RetryBaseDelayMs = 1_000L,
            maxGattRetries = 3,
            preferBalancedScanMode = true, // avoids Snapdragon W5 + BES2800 RTOS offload aggression
            minBodyTextSp = MIN_ACCESSIBLE_BODY_SP,
        )
        WatchOemFamily.SAMSUNG_GALAXY_WATCH -> WatchTuningProfile(
            oemFamily = oemFamily,
            rotary = rotary,
            bleScanTimeoutMs = 18_000L,
            gatt133RetryBaseDelayMs = 700L,
            maxGattRetries = 3,
            preferBalancedScanMode = false,
            minBodyTextSp = MIN_ACCESSIBLE_BODY_SP,
        )
        WatchOemFamily.GOOGLE_PIXEL_WATCH -> WatchTuningProfile(
            oemFamily = oemFamily,
            rotary = rotary,
            bleScanTimeoutMs = 15_000L,
            gatt133RetryBaseDelayMs = 600L,
            maxGattRetries = 3,
            preferBalancedScanMode = false,
            minBodyTextSp = MIN_ACCESSIBLE_BODY_SP,
        )
        else -> WatchTuningProfile(
            oemFamily = oemFamily,
            rotary = rotary,
            bleScanTimeoutMs = 18_000L,
            gatt133RetryBaseDelayMs = 800L,
            maxGattRetries = 3,
            preferBalancedScanMode = false,
            minBodyTextSp = MIN_ACCESSIBLE_BODY_SP,
        )
    }

    fun buildTuningProfile(context: Context): WatchTuningProfile =
        buildTuningProfile(detectOemFamily(), detectRotaryHardware(context))

    /**
     * Stateful rotary accumulator replacing hardcoded `48.0f` px logic in v1.0.0's `WearChargingScreen`.
     * Produces consistent discrete +1 / -1 steps across Samsung physical/touch bezels and
     * Pixel Watch / OnePlus Watch / TicWatch crowns.
     */
    class DiscreteRotaryAccumulator(private val stepThresholdPx: Float) {
        private var accumulatedPx = 0f

        init {
            require(stepThresholdPx > 0f) { "stepThresholdPx must be > 0" }
        }

        /**
         * Feeds a raw `verticalScrollPixels` delta and returns the number of discrete detents crossed
         * (positive or negative).
         */
        fun onRotaryDelta(deltaPx: Float): Int {
            accumulatedPx += deltaPx
            if (abs(accumulatedPx) < stepThresholdPx) return 0
            val steps = (accumulatedPx / stepThresholdPx).toInt()
            accumulatedPx -= steps * stepThresholdPx
            return steps
        }

        fun reset() {
            accumulatedPx = 0f
        }
    }
}
