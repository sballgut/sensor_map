package kr.ac.campusroute.data.repository

import android.content.res.AssetManager
import kr.ac.campusroute.domain.model.Campus
import java.io.File
import java.io.IOException

interface CampusRepository { fun load(): Campus }

class AssetCampusRepository(private val assets: AssetManager) : CampusRepository {
    override fun load(): Campus = readSingleFileCampus(assets.open("gaesin_campus.json").use { it.readBytes() })
}

/** An installed bundle that passes the check, otherwise [fallback]. [installed] is null when nothing is installed. */
class BundleCampusRepository(private val installed: () -> File?, private val fallback: CampusRepository, private val installerNames: Boolean = false) : CampusRepository {
    override fun load(): Campus {
        val directory=installed() ?: return fallback.load()
        return try { loadBundle(directory, installerNames) } catch(_: IOException) { fallback.load() }
    }
}
