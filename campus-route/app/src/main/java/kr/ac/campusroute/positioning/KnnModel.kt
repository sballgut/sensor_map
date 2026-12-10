package kr.ac.campusroute.positioning

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser

class Fingerprint(val latitude: Double, val longitude: Double, val rssi: DoubleArray)

/** KNN model file (`model.json`). k, missing_rssi and max_distance_db always come from the file. */
class KnnModel(
    val modelVersion: String?,
    val k: Int,
    val missingRssi: Double,
    val maxDistanceDb: Double,
    val sensorOrder: List<String>,
    val fingerprints: List<Fingerprint>,
)

/** Parses `model.json`; same structure checks as tools/ble_positioning.py `KnnModel.from_dict`. */
fun parseKnnModel(json: String): KnnModel {
    val root = try { JsonParser.parseString(json) } catch (e: RuntimeException) {
        throw IllegalArgumentException("model is not valid JSON", e)
    }
    require(root.isJsonObject) { "model must be a JSON object" }
    return readKnnModel(root.asJsonObject)
}

fun readKnnModel(value: JsonObject): KnnModel {
    require(value.stringOrNull("type") == "knn") { "type must be knn" }
    val kValue = value.numberOrNull("k")
    require(kValue != null && kValue >= 1.0 && kValue == Math.floor(kValue) && kValue <= Int.MAX_VALUE) {
        "k must be an integer of at least 1"
    }
    val orderElement = value.get("sensor_order")
    require(orderElement != null && orderElement.isJsonArray) { "sensor_order must be a list of strings" }
    val order = orderElement.asJsonArray.map {
        require(it.isJsonPrimitive && it.asJsonPrimitive.isString) { "sensor_order must be a list of strings" }
        it.asString
    }
    val rows = value.get("fingerprints")
    require(rows != null && rows.isJsonArray) { "fingerprints must be a list" }
    val fingerprints = rows.asJsonArray.mapIndexed { index, row ->
        val rssi = if (row.isJsonObject) row.asJsonObject.get("rssi") else null
        require(rssi != null && rssi.isJsonArray && rssi.asJsonArray.size() == order.size) {
            "fingerprint at index $index rssi length differs from sensor_order"
        }
        val values = rssi.asJsonArray.map { requireNumber(it, "fingerprint at index $index rssi") }.toDoubleArray()
        val obj = row.asJsonObject
        Fingerprint(obj.requireNumber("lat"), obj.requireNumber("lon"), values)
    }
    return KnnModel(
        modelVersion = value.stringOrNull("model_version"),
        k = kValue.toInt(),
        missingRssi = value.requireNumber("missing_rssi"),
        maxDistanceDb = value.requireNumber("max_distance_db"),
        sensorOrder = order,
        fingerprints = fingerprints,
    )
}

private fun JsonObject.stringOrNull(key: String): String? {
    val item = get(key) ?: return null
    return if (item.isJsonPrimitive && item.asJsonPrimitive.isString) item.asString else null
}

private fun JsonObject.numberOrNull(key: String): Double? {
    val item = get(key) ?: return null
    return if (item.isJsonPrimitive && item.asJsonPrimitive.isNumber) item.asDouble else null
}

private fun JsonObject.requireNumber(key: String): Double = requireNumber(get(key), key)

private fun requireNumber(item: JsonElement?, name: String): Double {
    require(item != null && item.isJsonPrimitive && item.asJsonPrimitive.isNumber) { "$name must be a number" }
    return item.asDouble
}
