package kr.ac.campusroute.positioning

import com.example.sensorae.SensorIdentity

/** One BLE packet as the collector saw it. Only sensor ID, RSSI and time; no GPS. */
data class BleReading(val sensorId: String?, val rssi: Int, val elapsedNs: Long)

data class PatternSensor(val sensorId: String, val rssiMedian: Double, val count: Int, val ageMs: Long)

/** Per-sensor summary of the last window. Unreceived sensors are omitted, never filled in. */
data class RssiPattern(val windowEndMs: Long, val sensors: List<PatternSensor>)

const val PATTERN_WINDOW_MS = 10_000L

/**
 * Same meaning as RssiPattern.java (aa548b5) and tools/ble_positioning.py `build_pattern`:
 * window `endMs - windowMs <= elapsed_ms <= endMs` (both ends included), `elapsed_ms = elapsedNs / 1_000_000`,
 * IDs normalized by [SensorIdentity.normalize] (unknown names dropped), median of an even count is the mean
 * of the two middle values (no rounding), `ageMs = endMs - latest elapsed_ms`. Sensors sorted by canonical ID.
 */
fun buildRssiPattern(readings: Iterable<BleReading>, endMs: Long, windowMs: Long = PATTERN_WINDOW_MS): RssiPattern {
    val groups = sortedMapOf<String, MutableList<Pair<Int, Long>>>()
    for (reading in readings) {
        val sensor = SensorIdentity.normalize(reading.sensorId) ?: continue
        val at = reading.elapsedNs / 1_000_000L
        val age = endMs - at
        if (age in 0..windowMs) groups.getOrPut(sensor) { mutableListOf() }.add(reading.rssi to at)
    }
    val sensors = groups.map { (sensor, rows) ->
        PatternSensor(sensor, median(rows.map { it.first.toDouble() }), rows.size, endMs - rows.maxOf { it.second })
    }
    return RssiPattern(endMs, sensors)
}

internal fun median(values: List<Double>): Double {
    require(values.isNotEmpty()) { "median of empty list" }
    val ordered = values.sorted()
    val count = ordered.size
    return (ordered[(count - 1) / 2] + ordered[count / 2]) / 2.0
}
