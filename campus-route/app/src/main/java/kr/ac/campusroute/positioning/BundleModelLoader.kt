package kr.ac.campusroute.positioning

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.File

/** Same limit as ReleaseInstaller.MAX_ASSET_BYTES; an installed asset is never larger. */
const val MAX_MODEL_FILE_BYTES = 20L * 1024 * 1024

/** Result of reading the KNN model of one installed bundle. Never throws to the caller. */
sealed interface LoadedModel {
    /** Installed bundle version (directory name), or null when nothing is installed. */
    val version: String?

    data class Ready(override val version: String, val model: KnnModel, val origin: GeoOrigin) : LoadedModel

    /** "Model missing": no estimate is made and nothing is submitted. */
    data class Missing(override val version: String?, val reason: String) : LoadedModel
}

/**
 * Reads `model` and `map` (installer names, no extension) from an installed release directory.
 * The app bundle check only covers type/k/list shapes, so a bundle can be installed and still be
 * rejected by [parseKnnModel] (for example without `missing_rssi`). Every such failure becomes
 * [LoadedModel.Missing] instead of an exception, so the collector keeps running.
 */
fun loadInstalledModel(directory: File?, maxBytes: Long = MAX_MODEL_FILE_BYTES): LoadedModel {
    if (directory == null) return LoadedModel.Missing(null, "설치된 지도 묶음 없음")
    val version = directory.name
    return try {
        val model = parseKnnModel(readLimited(File(directory, "model"), "model", maxBytes))
        if (model.fingerprints.isEmpty()) return LoadedModel.Missing(version, "model 지문 0개")
        val origin = readOrigin(readLimited(File(directory, "map"), "map", maxBytes))
        LoadedModel.Ready(version, model, origin)
    } catch (error: ModelFileException) {
        LoadedModel.Missing(version, error.message ?: "model 읽기 실패")
    } catch (error: IllegalArgumentException) {
        LoadedModel.Missing(version, "model 형식 오류 · ${error.message}")
    } catch (error: Exception) {
        // IOException, SecurityException, Gson runtime errors: still "model missing", never a crash.
        LoadedModel.Missing(version, "model 읽기 실패 · ${error.javaClass.simpleName}")
    }
}

private class ModelFileException(message: String) : Exception(message)

private fun readLimited(file: File, name: String, maxBytes: Long): String {
    if (!file.isFile) throw ModelFileException("$name 파일 없음")
    if (file.length() > maxBytes) throw ModelFileException("$name 파일이 크기 상한을 넘음")
    return file.readText(Charsets.UTF_8)
}

/** `map.json` origin; the local metre frame of B_TASK.md 2.4 is centred here. */
internal fun readOrigin(mapJson: String): GeoOrigin {
    val root = try { JsonParser.parseString(mapJson) } catch (e: RuntimeException) {
        throw IllegalArgumentException("map is not valid JSON", e)
    }
    require(root.isJsonObject) { "map must be a JSON object" }
    val origin = root.asJsonObject.get("origin")
    require(origin != null && origin.isJsonObject) { "map origin is missing" }
    val latitude = origin.asJsonObject.finiteNumber("latitude")
    val longitude = origin.asJsonObject.finiteNumber("longitude")
    require(latitude != null && kotlin.math.abs(latitude) < 90.0) { "map origin latitude is invalid" }
    require(longitude != null && kotlin.math.abs(longitude) <= 180.0) { "map origin longitude is invalid" }
    return GeoOrigin(latitude, longitude)
}

private fun JsonObject.finiteNumber(key: String): Double? {
    val item = get(key) ?: return null
    if (!item.isJsonPrimitive || !item.asJsonPrimitive.isNumber) return null
    return item.asDouble.takeIf { it.isFinite() }
}
