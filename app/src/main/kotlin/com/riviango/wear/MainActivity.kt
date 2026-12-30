package com.riviango.wear

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.ViewModelProvider
import androidx.wear.compose.navigation.SwipeDismissableNavHost
import androidx.wear.compose.navigation.composable
import androidx.wear.compose.navigation.rememberSwipeDismissableNavController
import com.riviango.wear.ui.ChargingScreen
import com.riviango.wear.ui.ClimateScreen
import com.riviango.wear.ui.ClosuresScreen
import com.riviango.wear.ui.DashboardScreen
import com.riviango.wear.ui.LoginScreen
import com.riviango.wear.ui.RivianWearTheme
import com.riviango.wear.ui.RivianWearViewModel
import com.riviango.wear.ui.SeatsScreen
import com.riviango.wear.ui.SettingsScreen
import com.riviango.wear.ui.WatchKeyScreen
import com.riviango.wear.ui.WearRoutes

/**
 * Main Wear OS entry point hosting the swipe-dismissable Compose navigation graph.
 *
 * Requests only the minimal runtime BLE permissions required for the watch's Android API level
 * (no location permission on Wear OS 3.5+ / API 31+).
 */
class MainActivity : ComponentActivity() {

    private val blePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { /* Permissions handled gracefully by Gen2BlePairingManager */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val app = application as RivianGoWearApp
        val viewModel = ViewModelProvider(
            this,
            RivianWearViewModel.Factory(app.repository, app.tuningProfile),
        )[RivianWearViewModel::class.java]

        setContent {
            RivianWearTheme {
                val uiState by viewModel.uiState.collectAsState()
                val navController = rememberSwipeDismissableNavController()
                val startDestination = if (uiState.isAuthenticated) WearRoutes.DASHBOARD else WearRoutes.LOGIN

                LaunchedEffect(uiState.isAuthenticated) {
                    val target = if (uiState.isAuthenticated) WearRoutes.DASHBOARD else WearRoutes.LOGIN
                    if (navController.currentDestination?.route != target) {
                        navController.navigate(target) {
                            popUpTo(0) { inclusive = true }
                        }
                    }
                }

                SwipeDismissableNavHost(
                    navController = navController,
                    startDestination = startDestination,
                ) {
                    composable(WearRoutes.LOGIN) {
                        LoginScreen(viewModel = viewModel)
                    }
                    composable(WearRoutes.DASHBOARD) {
                        DashboardScreen(
                            viewModel = viewModel,
                            onNavigate = { route -> navController.navigate(route) },
                        )
                    }
                    composable(WearRoutes.CLIMATE) {
                        ClimateScreen(viewModel = viewModel)
                    }
                    composable(WearRoutes.CLOSURES) {
                        ClosuresScreen(viewModel = viewModel)
                    }
                    composable(WearRoutes.SEATS) {
                        SeatsScreen(viewModel = viewModel)
                    }
                    composable(WearRoutes.CHARGING) {
                        ChargingScreen(viewModel = viewModel)
                    }
                    composable(WearRoutes.WATCH_KEY) {
                        WatchKeyScreen(
                            viewModel = viewModel,
                            onRequestBlePermissions = ::requestMinimalBlePermissions,
                        )
                    }
                    composable(WearRoutes.SETTINGS) {
                        SettingsScreen(viewModel = viewModel)
                    }
                }
            }
        }
    }

    private fun requestMinimalBlePermissions() {
        val perms = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT,
            )
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        blePermissionLauncher.launch(perms)
    }
}
