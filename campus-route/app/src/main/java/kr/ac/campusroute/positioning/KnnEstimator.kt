package kr.ac.campusroute.positioning

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Earth radius for BLE positioning (B_TASK.md 2.4). Not the map projection radius (6,371,008.8). */
const val BLE_EARTH_RADIUS_M = 6_371_000.0
private const val MIN_UNCERTAINTY_M = 10.0
private const val MAX_VALID_UNCERTAINTY_M = 50.0

/** Map origin (`map.json` origin) for the local metre frame. */
data class GeoOrigin(val latitude: Double, val longitude: Double)

/** Local metres: x east, y north. */
fun toLocal(latitude: Double, longitude: Double, origin: GeoOrigin): Pair<Double, Double> {
    val phi0 = Math.toRadians(origin.latitude)
    val x = BLE_EARTH_RADIUS_M * cos(phi0) * Math.toRadians(longitude - origin.longitude)
    val y = BLE_EARTH_RADIUS_M * Math.toRadians(latitude - origin.latitude)
    return x to y
}

fun fromLocal(x: Double, y: Double, origin: GeoOrigin): Pair<Double, Double> {
    val phi0 = Math.toRadians(origin.latitude)
    val latitude = origin.latitude + Math.toDegrees(y / BLE_EARTH_RADIUS_M)
    val longitude = origin.longitude + Math.toDegrees(x / (BLE_EARTH_RADIUS_M * cos(phi0)))
    return latitude to longitude
}

fun haversineM(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    val phi1 = Math.toRadians(lat1)
    val phi2 = Math.toRadians(lat2)
    val dPhi = phi2 - phi1
    val dLambda = Math.toRadians(lon2 - lon1)
    val a = sin(dPhi / 2).let { it * it } + cos(phi1) * cos(phi2) * sin(dLambda / 2).let { it * it }
    return 2 * BLE_EARTH_RADIUS_M * asin(min(1.0, sqrt(a)))
}

enum class BleStatus(val wire: String) { VALID("valid"), UNCERTAIN("uncertain"), UNKNOWN("unknown") }

/** KNN result. Coordinates and uncertainty are null for UNKNOWN. Debug lists help tests and reports. */
data class BleEstimate(
    val status: BleStatus,
    val latitude: Double?,
    val longitude: Double?,
    val uncertaintyM: Double?,
    val modelVersion: String?,
    val receivedCount: Int,
    val ignoredSensorCount: Int,
    /** One per fingerprint; null when no sensor was compared. Empty when nothing was received. */
    val distancesDb: List<Double?> = emptyList(),
    /** Chosen fingerprint indices, nearest first. */
    val neighbors: List<Int> = emptyList(),
)

/**
 * KNN rules of B_TASK.md 2.4, same as tools/ble_positioning.py `estimate`.
 * [readings] is the RSSI pattern as canonical sensor ID -> `rssi_median` (sensors received in the
 * window only; built from A's RssiPattern by the tracker). Sensor ID and RSSI are the only input.
 * Returns null ("model missing") when there is no model or it has no fingerprints.
 * An input sensor is received when it is in the pattern (whatever its value); a fingerprint value
 * equal to `missing_rssi` is unreceived.
 */
fun estimateKnn(model: KnnModel?, readings: Map<String, Double>, origin: GeoOrigin): BleEstimate? {
    if (model == null || model.fingerprints.isEmpty()) return null
    val order = model.sensorOrder
    val received = BooleanArray(order.size) { order[it] in readings }
    val vector = DoubleArray(order.size) { if (received[it]) readings.getValue(order[it]) else model.missingRssi }
    val receivedCount = received.count { it }
    val orderSet = order.toSet()
    val ignored = readings.keys.count { it !in orderSet }

    fun unknown(distances: List<Double?> = emptyList()) =
        BleEstimate(BleStatus.UNKNOWN, null, null, null, model.modelVersion, receivedCount, ignored, distances)

    if (receivedCount == 0) return unknown()

    val distances = model.fingerprints.map { fingerprint ->
        var total = 0.0
        var compared = 0
        for (index in order.indices) {
            val value = fingerprint.rssi[index]
            if (received[index] || value != model.missingRssi) {
                val diff = vector[index] - value
                total += diff * diff
                compared++
            }
        }
        if (compared > 0) sqrt(total / compared) else null
    }

    val chosen = distances.withIndex()
        .mapNotNull { (index, distance) -> if (distance != null && distance <= model.maxDistanceDb) index to distance else null }
        .sortedWith(compareBy<Pair<Int, Double>> { it.second }.thenBy { it.first })
        .take(model.k)
    if (chosen.isEmpty()) return unknown(distances)

    var weightSum = 0.0
    var sx = 0.0
    var sy = 0.0
    for ((index, distance) in chosen) {
        val fingerprint = model.fingerprints[index]
        val (x, y) = toLocal(fingerprint.latitude, fingerprint.longitude, origin)
        val weight = 1.0 / (distance + 1.0)
        weightSum += weight
        sx += weight * x
        sy += weight * y
    }
    val (latitude, longitude) = fromLocal(sx / weightSum, sy / weightSum, origin)
    val spread = chosen.maxOf { (index, _) ->
        val fingerprint = model.fingerprints[index]
        haversineM(latitude, longitude, fingerprint.latitude, fingerprint.longitude)
    }
    val uncertainty = max(spread, MIN_UNCERTAINTY_M)
    val status = if (receivedCount == 1 || uncertainty > MAX_VALID_UNCERTAINTY_M) BleStatus.UNCERTAIN else BleStatus.VALID
    return BleEstimate(status, latitude, longitude, uncertainty, model.modelVersion, receivedCount, ignored,
        distances, chosen.map { it.first })
}
