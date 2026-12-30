package com.riviango.wear.improvements.complication

import android.content.Context
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.data.RangedValueComplicationData
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import androidx.wear.watchface.complications.datasource.ComplicationRequest
import androidx.wear.watchface.complications.datasource.SuspendingComplicationDataSourceService
import com.riviango.gen2.TelemetrySnapshot
import kotlin.math.roundToInt

/**
 * Non-waking Watch Face Complication data source displaying cached Rivian battery SoC
 * and range (`RANGED_VALUE` arc gauge and `SHORT_TEXT` slot).
 *
 * Strictly cache-first: never issues `WAKE_VEHICLE` on complication refresh so vehicle
 * 12V/HV battery sleep cycles are preserved on Gen 1, Gen 2 R1, and R2.
 */
class RivianBatteryComplicationService : SuspendingComplicationDataSourceService() {

    override fun getPreviewData(type: ComplicationType): ComplicationData? {
        return buildComplicationData(
            type = type,
            snapshot = TelemetrySnapshot(
                batteryLevelPercent = 78.0,
                rangeKm = 385.0,
                isCharging = false,
                lastSyncedEpochMs = 1L,
            ),
            useMiles = true,
        )
    }

    override suspend fun onComplicationRequest(request: ComplicationRequest): ComplicationData? {
        val snapshot = readCachedSnapshot(applicationContext)
        return buildComplicationData(
            type = request.complicationType,
            snapshot = snapshot,
            useMiles = true,
        )
    }

    companion object {
        private const val CACHE_PREFS = "riviango_complication_cache"
        private const val KEY_SOC = "soc_pct"
        private const val KEY_RANGE_KM = "range_km"
        private const val KEY_CHARGING = "charging"
        private const val KEY_SYNCED_MS = "synced_ms"

        fun updateCache(context: Context, snapshot: TelemetrySnapshot) {
            val soc = snapshot.batteryLevelPercent
            if (soc == null) {
                clearCache(context)
                return
            }
            context.applicationContext.getSharedPreferences(CACHE_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putFloat(KEY_SOC, soc.toFloat())
                .putFloat(KEY_RANGE_KM, (snapshot.rangeKm ?: -1.0).toFloat())
                .putBoolean(KEY_CHARGING, snapshot.isCharging)
                .putLong(KEY_SYNCED_MS, snapshot.lastSyncedEpochMs ?: System.currentTimeMillis())
                .apply()
        }

        fun clearCache(context: Context) {
            context.applicationContext.getSharedPreferences(CACHE_PREFS, Context.MODE_PRIVATE)
                .edit()
                .clear()
                .apply()
        }

        private fun readCachedSnapshot(context: Context): TelemetrySnapshot {
            val prefs = context.getSharedPreferences(CACHE_PREFS, Context.MODE_PRIVATE)
            val synced = prefs.getLong(KEY_SYNCED_MS, -1L)
            if (synced <= 0L) return TelemetrySnapshot.EMPTY
            val soc = prefs.getFloat(KEY_SOC, -1f)
            val rangeKm = prefs.getFloat(KEY_RANGE_KM, -1f)
            return TelemetrySnapshot(
                batteryLevelPercent = if (soc >= 0f) soc.toDouble() else null,
                rangeKm = if (rangeKm >= 0f) rangeKm.toDouble() else null,
                isCharging = prefs.getBoolean(KEY_CHARGING, false),
                lastSyncedEpochMs = synced,
            )
        }

        internal fun buildComplicationData(
            type: ComplicationType,
            snapshot: TelemetrySnapshot,
            useMiles: Boolean,
        ): ComplicationData? {
            val soc = snapshot.batteryLevelPercent?.coerceIn(0.0, 100.0)
            val socInt = soc?.roundToInt()
            val textLabel = if (socInt != null) "$socInt%" else "--%"
            val rangeText = snapshot.rangeKm?.let { km ->
                if (useMiles) "${(km * 0.621371).roundToInt()} mi" else "${km.roundToInt()} km"
            } ?: "Rivian"
            val a11yDescription = if (socInt != null) {
                "Rivian battery $socInt percent, range $rangeText"
            } else {
                "Rivian battery not synced"
            }

            return when (type) {
                ComplicationType.RANGED_VALUE -> RangedValueComplicationData.Builder(
                    value = (soc ?: 0.0).toFloat(),
                    min = 0f,
                    max = 100f,
                    contentDescription = PlainComplicationText.Builder(a11yDescription).build(),
                )
                    .setText(PlainComplicationText.Builder(textLabel).build())
                    .setTitle(PlainComplicationText.Builder(rangeText).build())
                    .build()

                ComplicationType.SHORT_TEXT -> ShortTextComplicationData.Builder(
                    text = PlainComplicationText.Builder(textLabel).build(),
                    contentDescription = PlainComplicationText.Builder(a11yDescription).build(),
                )
                    .setTitle(PlainComplicationText.Builder(rangeText).build())
                    .build()

                else -> null
            }
        }
    }
}
