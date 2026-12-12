package kr.ac.campusroute.ui.map

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.example.sensorae.BlePositioningBridge
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kr.ac.campusroute.location.LocationCondition
import kr.ac.campusroute.location.MapLocationState
import kr.ac.campusroute.positioning.BlePositionView
import kr.ac.campusroute.positioning.BleStatus
import kr.ac.campusroute.positioning.haversineM
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

/*
 * The only UI file that reads the BLE positioning code (BleIsolationTest allow list). Everything
 * past this file sees BleComparison, which carries no positioning or guidance location type.
 */

/** A GPS fix and a BLE window end further apart than this are not compared (user decision). */
const val BLE_GPS_MAX_TIME_GAP_MS = 5_000L

private const val EVALUATION_MODE = "evaluation"

/**
 * Comparison state for the map, or null when evaluation is not running. Re-read every second while
 * the screen is resumed: TeamBridge goes quiet after a stop, so expiry is only noticed by reading.
 */
@Composable
fun rememberBleComparison(): BleComparison? {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var value by remember { mutableStateOf(readBleComparison()) }
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            BlePositioningBridge.state()?.let { updates -> launch { updates.collect { value = readBleComparison() } } }
            while (true) {
                value = readBleComparison()
                delay(1_000)
            }
        }
    }
    return value
}

/** Main thread only (BlePositioningBridge.current). */
private fun readBleComparison(): BleComparison? =
    toBleComparison(BlePositioningBridge.evaluationRunning(), BlePositioningBridge.current())

/** Evaluation mode only (B_TASK.md 3.2). Collection, guidance and a stopped collector show nothing. */
internal fun toBleComparison(evaluationRunning: Boolean, view: BlePositionView): BleComparison? {
    if (!evaluationRunning) return null
    return when (view) {
        BlePositionView.Inactive -> BleComparison.NoEstimate("최근 15초 추정 없음")
        is BlePositionView.ModelMissing ->
            if (view.mode == EVALUATION_MODE) BleComparison.NoEstimate("모델 없음 (${view.reason})")
            else BleComparison.NoEstimate("최근 15초 추정 없음")
        is BlePositionView.Estimated -> {
            val estimate = view.estimate
            val latitude = estimate.latitude
            val longitude = estimate.longitude
            val range = estimate.uncertaintyM
            when {
                view.mode != EVALUATION_MODE -> BleComparison.NoEstimate("최근 15초 추정 없음")
                estimate.status == BleStatus.UNKNOWN || latitude == null || longitude == null || range == null ->
                    BleComparison.NoEstimate("맞는 지문 없음")
                else -> BleComparison.Marker(
                    latitude, longitude, range,
                    uncertainReason = if (estimate.status != BleStatus.UNCERTAIN) null
                    else if (estimate.receivedCount == 1) "수신 센서 1개" else "범위 ${ceil(range).toInt()}m",
                    windowEndElapsedMs = view.elapsedNs / 1_000_000L,
                )
            }
        }
    }
}

/** Distance in metres when the GPS fix may be compared; otherwise only [reason]. */
data class BleGpsReadout(val distanceM: Double?, val reason: String?)

/**
 * Compares with the GPS shown on the map (the same display state as the blue dot). A number is given
 * only for a VALID, provider "gps", non-mock fix measured within [BLE_GPS_MAX_TIME_GAP_MS] of the BLE
 * window end; otherwise the number is hidden and the reason shown (user decision).
 */
fun bleGpsReadout(marker: BleComparison.Marker, gps: MapLocationState): BleGpsReadout {
    val fix = gps.fix
    val reason = when {
        fix == null -> "GPS 없음"
        gps.condition == LocationCondition.STALE -> "GPS 오래됨"
        gps.condition == LocationCondition.UNCERTAIN -> "GPS 불확실" + when {
            fix.approximate -> " (대략적 위치)"
            fix.accuracyMetres == null -> " (정확도 없음)"
            else -> " (±${ceil(fix.accuracyMetres).toInt()}m)"
        }
        gps.condition != LocationCondition.VALID -> "GPS 없음"
        fix.isMock -> "GPS 출처 아님 (Mock)"
        fix.source != "gps" -> "GPS 출처 아님 (${fix.source})"
        abs(fix.elapsedRealtimeMs - marker.windowEndElapsedMs) > BLE_GPS_MAX_TIME_GAP_MS ->
            "측정 시각 차 ${ceil(abs(fix.elapsedRealtimeMs - marker.windowEndElapsedMs) / 1000.0).toInt()}초"
        else -> null
    }
    if (reason != null || fix == null) return BleGpsReadout(null, reason ?: "GPS 없음")
    return BleGpsReadout(haversineM(fix.latitude, fix.longitude, marker.latitude, marker.longitude), null)
}

/** Text of the comparison card, below its "● GPS  ◇ BLE" key. */
fun bleComparisonLines(comparison: BleComparison, gps: MapLocationState): List<String> = when (comparison) {
    is BleComparison.NoEstimate -> listOf("BLE 추정 없음 · ${comparison.reason}")
    is BleComparison.Marker -> {
        val readout = bleGpsReadout(comparison, gps)
        listOf(
            comparison.uncertainReason?.let { "BLE 불확실 · $it" }
                ?: "BLE 추정 · 범위 ${ceil(comparison.rangeM).toInt()}m",
            readout.distanceM?.let { distance ->
                val accuracy = gps.fix?.accuracyMetres?.let { " · GPS ±${ceil(it).toInt()}m" }.orEmpty()
                "BLE–GPS 차이 약 ${distance.roundToInt()}m$accuracy${if (comparison.uncertain) " (BLE 불확실)" else ""}"
            } ?: "거리 표시 안 함 · ${readout.reason}",
            "화면 비교값 · 평가 오차 아님",
        )
    }
}
