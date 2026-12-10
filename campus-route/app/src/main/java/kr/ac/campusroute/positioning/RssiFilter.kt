package kr.ac.campusroute.positioning

import com.example.sensorae.Observation

/**
 * Usable RSSI range, the same as server/knn/train.py (`-104 <= rssi <= 0`), which makes the
 * published model. Same values as tools/ble_positioning.py RSSI_MIN/RSSI_MAX and the shared
 * fixture's `rssi_range` (KnnFixtureTest checks both).
 */
const val BLE_RSSI_MIN = -104
const val BLE_RSSI_MAX = 0

/**
 * The step before A's RssiPattern.from: drop packets whose RSSI is outside
 * [BLE_RSSI_MIN]..[BLE_RSSI_MAX]. A sensor heard only below the range is then absent from the
 * pattern (unreceived), as in the model. A's RssiPattern itself is not changed.
 */
fun keepUsableRssi(observations: List<Observation>): List<Observation> =
    observations.filter { it.rssi in BLE_RSSI_MIN..BLE_RSSI_MAX }
