package kr.ac.campusroute

import android.app.Application
import com.example.sensorae.ReleaseInstaller
import kr.ac.campusroute.data.repository.AssetCampusRepository
import kr.ac.campusroute.data.repository.BundleCampusRepository
import kr.ac.campusroute.data.repository.loadBundle
import java.io.File

class CampusApplication : Application(), ReleaseInstaller.BundleValidator {
    val releases by lazy { ReleaseInstaller.get(this) }

    override fun validateBundle(directory: File) {
        loadBundle(directory, installerNames = true)
    }

    fun campus(directory: File?) =
        BundleCampusRepository({ directory }, AssetCampusRepository(assets), installerNames = true).load()
}
