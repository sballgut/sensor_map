package kr.ac.campusroute

import android.app.Application
import com.example.sensorae.BlePositioningBridge
import com.example.sensorae.ReleaseInstaller
import kr.ac.campusroute.data.repository.AssetCampusRepository
import kr.ac.campusroute.data.repository.BundleCampusRepository
import kr.ac.campusroute.data.repository.StartupMapUpdate
import kr.ac.campusroute.data.repository.configuredTeamServer
import kr.ac.campusroute.data.repository.loadBundle
import java.io.File

class CampusApplication : Application(), ReleaseInstaller.BundleValidator {
    val releases by lazy { ReleaseInstaller.get(this) }

    /** RF-26: the once-per-start check for a newer map bundle. Only the stored server address is used. */
    val mapUpdate by lazy {
        StartupMapUpdate(
            server = {
                val collection = getSharedPreferences("ae", MODE_PRIVATE)
                configuredTeamServer(
                    getSharedPreferences("route_server", MODE_PRIVATE).getString("url", null),
                    { url -> runCatching { kr.ac.campusroute.sharing.ServerTokenStore(this).has(url) }.getOrDefault(false) },
                    collection.getString("server_url", null), collection.getString("server_token", null))
            },
            // Same check as the other server calls: Android 17 and later need the local-network permission.
            permitted = { android.os.Build.VERSION.SDK_INT < 37 ||
                checkSelfPermission("android.permission.ACCESS_LOCAL_NETWORK") == android.content.pm.PackageManager.PERMISSION_GRANTED },
            currentVersion = { releases.currentVersion() },
            availableVersion = { releases.availableVersion(it, MAP_CHECK_TIMEOUT_MS) },
            install = { releases.install(it) },
            guidanceActive = { releases.guidanceActive() })
    }

    override fun onCreate() {
        super.onCreate()
        // B: BLE KNN on collection/evaluation windows only; never feeds guidance location.
        BlePositioningBridge.install(this)
    }

    override fun validateBundle(directory: File) {
        loadBundle(directory, installerNames = true)
    }

    fun campus(directory: File?) =
        BundleCampusRepository({ directory }, AssetCampusRepository(assets), installerNames = true).load()

    private companion object { const val MAP_CHECK_TIMEOUT_MS = 4000 }
}
