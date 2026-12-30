package com.riviango.wear.tile

import android.graphics.Color
import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.ColorBuilders.argb
import androidx.wear.protolayout.DimensionBuilders.dp
import androidx.wear.protolayout.DimensionBuilders.expand
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.protolayout.ModifiersBuilders
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.protolayout.TimelineBuilders
import androidx.wear.protolayout.material.CompactChip
import androidx.wear.protolayout.material.Text
import androidx.wear.protolayout.material.Typography
import androidx.wear.protolayout.material.layouts.PrimaryLayout
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.TileBuilders
import androidx.wear.tiles.TileService
import com.google.common.util.concurrent.ListenableFuture
import com.riviango.gen2.VehicleCommandSpec
import com.riviango.wear.MainActivity
import com.riviango.wear.RivianGoWearApp
import com.riviango.wear.data.TileStatusSnapshot
import com.riviango.wear.improvements.ui.TileUnlockGuard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.guava.future
import kotlin.math.roundToInt

/**
 * Non-waking, cache-first Wear OS Tile for Gen 1, Gen 2 (R1T/R1S), and R2.
 *
 * Fixes three critical RivianGo Wear v1.0.0 (`RivianTileService`) flaws:
 * 1. **Zero vampire drain**: Never issues `WAKE_VEHICLE` on tile glance; renders immediately
 *    from [TileStatusSnapshot] with `freshnessIntervalMillis = 15 minutes`.
 * 2. **Accidental sleeve-unlock protection**: Uses [TileUnlockGuard] requiring a 2nd tap
 *    within 5 seconds ("Unlock" -> "Confirm Unlock?") before dispatching `Unlock`.
 * 3. **Accessibility & non-blocking**: Adds TalkBack `contentDescription` to every interactive
 *    element and removes the 2-second blocking `Tasks.await()` main-thread stall.
 */
class RivianStatusTileService : TileService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val unlockGuard = TileUnlockGuard(confirmationWindowMs = 5_000L)

    override fun onTileRequest(
        requestParams: RequestBuilders.TileRequest,
    ): ListenableFuture<TileBuilders.Tile> = serviceScope.future {
        val clickedId = requestParams.currentState.lastClickableId
        val now = System.currentTimeMillis()
        var statusBanner: String? = null

        val app = applicationContext as? RivianGoWearApp
        val snapshot = TileStatusSnapshot.load(applicationContext)
        val activeVehicle = if (snapshot.vehicleId != null) {
            app?.repository?.getVehicleById(snapshot.vehicleId)
        } else {
            app?.repository?.getCachedVehicles()?.firstOrNull()
        }

        when (clickedId) {
            ACTION_UNLOCK -> {
                when (unlockGuard.onUnlockButtonTapped(now)) {
                    TileUnlockGuard.UnlockTapResult.ARMED_AWAITING_CONFIRMATION -> {
                        statusBanner = "Tap again to unlock"
                    }
                    TileUnlockGuard.UnlockTapResult.CONFIRMED_EXECUTE_UNLOCK -> {
                        if (app != null && activeVehicle != null) {
                            val res = app.repository.sendCommand(activeVehicle, VehicleCommandSpec.Unlock)
                            statusBanner = if (res.isSuccess) "Unlocked" else "Unlock failed"
                        } else {
                            statusBanner = "Open app to sign in"
                        }
                    }
                }
            }
            ACTION_LOCK -> {
                unlockGuard.disarm()
                if (app != null && activeVehicle != null) {
                    val res = app.repository.sendCommand(activeVehicle, VehicleCommandSpec.Lock)
                    statusBanner = if (res.isSuccess) "Locked" else "Lock failed"
                } else {
                    statusBanner = "Open app to sign in"
                }
            }
        }

        val isArmed = unlockGuard.isArmed(now)
        val deviceParams = requestParams.deviceConfiguration

        val socLabel = snapshot.batteryPercent?.let { "$it%" } ?: "--%"
        val rangeLabel = snapshot.rangeKm?.let { "${(it * 0.621371).roundToInt()} mi" } ?: "Not synced"
        val lockText = when (snapshot.isLocked) {
            true -> "Locked"
            false -> "Unlocked"
            null -> snapshot.modelBadge
        }

        val primaryText = statusBanner ?: "$socLabel • $rangeLabel"
        val subtitleText = "${snapshot.vehicleName} • $lockText"

        val unlockLabel = if (isArmed) "Confirm?" else "Unlock"
        val unlockBg = if (isArmed) COLOR_COMPASS_YELLOW else COLOR_SURFACE_CARD
        val unlockFg = if (isArmed) COLOR_BG_DARK else COLOR_TEXT_PRIMARY

        val buttonsRow = LayoutElementBuilders.Row.Builder()
            .addContent(
                CompactChip.Builder(
                    applicationContext,
                    "Lock",
                    ModifiersBuilders.Clickable.Builder()
                        .setId(ACTION_LOCK)
                        .setOnClick(ActionBuilders.LoadAction.Builder().build())
                        .build(),
                    deviceParams,
                )
                    .setContentDescription("Lock ${snapshot.vehicleName}")
                    .build(),
            )
            .addContent(
                LayoutElementBuilders.Spacer.Builder().setWidth(dp(6f)).build(),
            )
            .addContent(
                CompactChip.Builder(
                    applicationContext,
                    unlockLabel,
                    ModifiersBuilders.Clickable.Builder()
                        .setId(ACTION_UNLOCK)
                        .setOnClick(ActionBuilders.LoadAction.Builder().build())
                        .build(),
                    deviceParams,
                )
                    .setChipColors(
                        androidx.wear.protolayout.material.ChipColors(
                            argb(unlockBg),
                            argb(unlockFg),
                        ),
                    )
                    .setContentDescription(
                        if (isArmed) "Confirm unlock ${snapshot.vehicleName}"
                        else "Arm unlock ${snapshot.vehicleName}",
                    )
                    .build(),
            )
            .build()

        val openAppAction = ActionBuilders.LaunchAction.Builder()
            .setAndroidActivity(
                ActionBuilders.AndroidActivity.Builder()
                    .setPackageName(packageName)
                    .setClassName(MainActivity::class.java.name)
                    .build(),
            )
            .build()

        val primaryChip = CompactChip.Builder(
            applicationContext,
            "Open App",
            ModifiersBuilders.Clickable.Builder()
                .setId(ACTION_OPEN_APP)
                .setOnClick(openAppAction)
                .build(),
            deviceParams,
        )
            .setContentDescription("Open RivianGo Wear app")
            .build()

        val contentColumn = LayoutElementBuilders.Column.Builder()
            .setWidth(expand())
            .addContent(
                Text.Builder(applicationContext, primaryText)
                    .setTypography(Typography.TYPOGRAPHY_TITLE3)
                    .setColor(argb(if (isArmed) COLOR_COMPASS_YELLOW else COLOR_TEXT_PRIMARY))
                    .build(),
            )
            .addContent(LayoutElementBuilders.Spacer.Builder().setHeight(dp(4f)).build())
            .addContent(
                Text.Builder(applicationContext, subtitleText)
                    .setTypography(Typography.TYPOGRAPHY_CAPTION1)
                    .setColor(argb(COLOR_TEXT_SECONDARY))
                    .build(),
            )
            .addContent(LayoutElementBuilders.Spacer.Builder().setHeight(dp(10f)).build())
            .addContent(buttonsRow)
            .build()

        val layout = PrimaryLayout.Builder(deviceParams)
            .setResponsiveContentInsetEnabled(true)
            .setPrimaryLabelTextContent(
                Text.Builder(applicationContext, "Rivian")
                    .setTypography(Typography.TYPOGRAPHY_CAPTION1)
                    .setColor(argb(COLOR_FOREST_ACCENT))
                    .build(),
            )
            .setContent(contentColumn)
            .setPrimaryChipContent(primaryChip)
            .build()

        TileBuilders.Tile.Builder()
            .setResourcesVersion(RESOURCES_VERSION)
            .setFreshnessIntervalMillis(TILE_FRESHNESS_MS)
            .setTileTimeline(
                TimelineBuilders.Timeline.Builder()
                    .addTimelineEntry(
                        TimelineBuilders.TimelineEntry.Builder()
                            .setLayout(
                                LayoutElementBuilders.Layout.Builder()
                                    .setRoot(layout)
                                    .build(),
                            )
                            .build(),
                    )
                    .build(),
            )
            .build()
    }

    override fun onTileResourcesRequest(
        requestParams: RequestBuilders.ResourcesRequest,
    ): ListenableFuture<ResourceBuilders.Resources> = serviceScope.future {
        ResourceBuilders.Resources.Builder()
            .setVersion(RESOURCES_VERSION)
            .build()
    }

    companion object {
        private const val RESOURCES_VERSION = "2"
        private const val TILE_FRESHNESS_MS = 15L * 60L * 1_000L // 15 min, non-waking
        private const val ACTION_LOCK = "action_lock"
        private const val ACTION_UNLOCK = "action_unlock"
        private const val ACTION_OPEN_APP = "action_open_app"

        private val COLOR_BG_DARK = Color.parseColor("#0B0F12")
        private val COLOR_SURFACE_CARD = Color.parseColor("#1B242B")
        private val COLOR_COMPASS_YELLOW = Color.parseColor("#F2B705")
        private val COLOR_FOREST_ACCENT = Color.parseColor("#4CAF82")
        private val COLOR_TEXT_PRIMARY = Color.parseColor("#F5F7F9")
        private val COLOR_TEXT_SECONDARY = Color.parseColor("#A7B4BE")
    }
}
