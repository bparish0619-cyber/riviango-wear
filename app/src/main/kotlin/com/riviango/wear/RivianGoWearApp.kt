package com.riviango.wear

import android.app.Application
import com.riviango.wear.data.RivianApiClient
import com.riviango.wear.data.RivianWearRepository
import com.riviango.wear.improvements.ble.Gen2BlePairingManager
import com.riviango.wear.improvements.device.WatchTuningProfile
import com.riviango.wear.improvements.device.WearDeviceCapabilities
import com.riviango.wear.improvements.storage.SecureMultiVehicleStore

/**
 * Application-scoped dependency graph.
 *
 * Ensures a single shared [okhttp3.OkHttpClient], [SecureMultiVehicleStore], and
 * [RivianWearRepository] across the Compose UI, TileService, and Complications,
 * fixing v1.0.0's per-screen OkHttpClient thread/connection leaks.
 */
class RivianGoWearApp : Application() {

    lateinit var tuningProfile: WatchTuningProfile
        private set

    lateinit var secureStore: SecureMultiVehicleStore
        private set

    lateinit var apiClient: RivianApiClient
        private set

    lateinit var blePairingManager: Gen2BlePairingManager
        private set

    lateinit var repository: RivianWearRepository
        private set

    override fun onCreate() {
        super.onCreate()
        tuningProfile = WearDeviceCapabilities.buildTuningProfile(this)
        secureStore = SecureMultiVehicleStore(this)
        apiClient = RivianApiClient()
        blePairingManager = Gen2BlePairingManager(this, tuningProfile)
        repository = RivianWearRepository(
            context = this,
            apiClient = apiClient,
            secureStore = secureStore,
            blePairingManager = blePairingManager,
        )
    }
}
