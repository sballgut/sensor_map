package kr.ac.campusroute.ui.map

import kr.ac.campusroute.location.LocationCondition
import kr.ac.campusroute.location.MapFix
import kr.ac.campusroute.location.MapLocationState
import kr.ac.campusroute.location.displayLocation
import kr.ac.campusroute.positioning.BleEstimate
import kr.ac.campusroute.positioning.BlePositionView
import kr.ac.campusroute.positioning.BleStatus
import kr.ac.campusroute.positioning.haversineM
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Comparison display rules of B_TASK.md 3.2 and the 2026-12-10 user decisions. SYNTHETIC values. */
class BleComparisonReadoutTest {
    private val windowEndNs = 100_000_000_000L // 100 s on the collector clock
    private val windowEndMs = windowEndNs / 1_000_000L

    private fun estimated(status: BleStatus, received: Int = 3, range: Double? = 12.3, mode: String = "evaluation",
                          lat: Double? = 36.6290417, lon: Double? = 127.4560834) =
        BlePositionView.Estimated("synthetic-session", mode, 1_700_000_000_000L, windowEndNs,
            BleEstimate(status, lat, lon, range, "synthetic-model", received, 0), computedAtNs = 0L)

    private fun marker(status: BleStatus = BleStatus.VALID, received: Int = 3, range: Double = 12.3) =
        toBleComparison(true, estimated(status, received, range)) as BleComparison.Marker

    private fun gps(condition: LocationCondition = LocationCondition.VALID, accuracy: Double? = 8.0, elapsedMs: Long = windowEndMs,
                    source: String = "gps", mock: Boolean = false, approximate: Boolean = false) =
        MapLocationState(condition, MapFix(36.62912, 127.45612, accuracy, 1_700_000_000_000L, elapsedMs,
            approximate = approximate, source = source, isMock = mock), 0)

    @Test fun nothingIsShownOutsideEvaluation() {
        for (view in listOf(BlePositionView.Inactive, BlePositionView.ModelMissing("s", "collection", "x"),
            estimated(BleStatus.VALID), estimated(BleStatus.VALID, mode = "collection"))) {
            assertNull("$view", toBleComparison(false, view))
        }
    }

    @Test fun noEstimateReasons() {
        assertEquals(BleComparison.NoEstimate("최근 15초 추정 없음"), toBleComparison(true, BlePositionView.Inactive))
        assertEquals(BleComparison.NoEstimate("모델 없음 (설치된 지도 묶음 없음)"),
            toBleComparison(true, BlePositionView.ModelMissing("s", "evaluation", "설치된 지도 묶음 없음")))
        assertEquals(BleComparison.NoEstimate("맞는 지문 없음"),
            toBleComparison(true, estimated(BleStatus.UNKNOWN, lat = null, lon = null, range = null)))
        // A leftover collection-mode state is never drawn as an evaluation estimate.
        assertEquals(BleComparison.NoEstimate("최근 15초 추정 없음"), toBleComparison(true, estimated(BleStatus.VALID, mode = "collection")))
        assertEquals(BleComparison.NoEstimate("최근 15초 추정 없음"), toBleComparison(true, BlePositionView.ModelMissing("s", "collection", "x")))
        assertEquals(listOf("BLE 추정 없음 · 맞는 지문 없음"), bleComparisonLines(BleComparison.NoEstimate("맞는 지문 없음"), gps()))
    }

    @Test fun validAndUncertainMarkers() {
        val valid = marker()
        assertNull(valid.uncertainReason)
        assertEquals(windowEndMs, valid.windowEndElapsedMs)
        assertEquals(36.6290417, valid.latitude, 0.0)
        assertEquals("수신 센서 1개", marker(BleStatus.UNCERTAIN, received = 1, range = 10.0).uncertainReason)
        assertEquals("범위 63m", marker(BleStatus.UNCERTAIN, received = 3, range = 62.2).uncertainReason)
    }

    @Test fun distanceOnlyForValidFreshGpsFix() {
        val m = marker()
        val readout = bleGpsReadout(m, gps())
        assertNull(readout.reason)
        assertEquals(haversineM(36.62912, 127.45612, m.latitude, m.longitude), readout.distanceM!!, 1e-9)
        // 5 s apart is still compared, either side; beyond it is not.
        assertTrue(bleGpsReadout(m, gps(elapsedMs = windowEndMs + 5_000)).distanceM != null)
        assertTrue(bleGpsReadout(m, gps(elapsedMs = windowEndMs - 5_000)).distanceM != null)
        assertEquals(BleGpsReadout(null, "측정 시각 차 6초"), bleGpsReadout(m, gps(elapsedMs = windowEndMs + 5_001)))
    }

    @Test fun gpsOutsideTheConditionsHidesTheNumber() {
        val m = marker()
        val cases = mapOf(
            gps(LocationCondition.STALE) to "GPS 오래됨",
            gps(LocationCondition.UNCERTAIN, accuracy = 44.2) to "GPS 불확실 (±45m)",
            gps(LocationCondition.UNCERTAIN, accuracy = null) to "GPS 불확실 (정확도 없음)",
            gps(LocationCondition.UNCERTAIN, approximate = true) to "GPS 불확실 (대략적 위치)",
            gps(source = "network") to "GPS 출처 아님 (network)",
            gps(mock = true) to "GPS 출처 아님 (Mock)",
            MapLocationState(LocationCondition.UNAVAILABLE) to "GPS 없음",
            MapLocationState(LocationCondition.PERMISSION_REQUIRED) to "GPS 없음",
            gps(LocationCondition.PAUSED) to "GPS 없음",
        )
        for ((state, reason) in cases) assertEquals("$state", BleGpsReadout(null, reason), bleGpsReadout(m, state))
    }

    @Test fun displayStateThresholdsApply() {
        // The same display state as the blue dot: over 30 m accuracy or over 5 s old is not compared.
        val m = marker()
        val now = windowEndMs
        fun shown(accuracy: Double, ageMs: Long) = displayLocation(gps(accuracy = accuracy, elapsedMs = now - ageMs), now)
        assertTrue(bleGpsReadout(m, shown(30.0, 5_000)).distanceM != null)
        assertEquals("GPS 불확실 (±31m)", bleGpsReadout(m, shown(31.0, 0)).reason)
        assertEquals("GPS 오래됨", bleGpsReadout(m, shown(8.0, 5_001)).reason)
        assertEquals("GPS 없음", bleGpsReadout(m, shown(8.0, 10_001)).reason)
    }

    @Test fun cardLines() {
        val valid = marker()
        val distance = Math.round(haversineM(36.62912, 127.45612, valid.latitude, valid.longitude))
        assertEquals(listOf("BLE 추정 · 범위 13m", "BLE–GPS 차이 약 ${distance}m · GPS ±8m", "화면 비교값 · 평가 오차 아님"),
            bleComparisonLines(valid, gps()))
        val uncertain = marker(BleStatus.UNCERTAIN, received = 1, range = 10.0)
        assertEquals(listOf("BLE 불확실 · 수신 센서 1개", "BLE–GPS 차이 약 ${distance}m · GPS ±8m (BLE 불확실)", "화면 비교값 · 평가 오차 아님"),
            bleComparisonLines(uncertain, gps()))
        assertEquals("거리 표시 안 함 · GPS 오래됨", bleComparisonLines(valid, gps(LocationCondition.STALE))[1])
    }
}
