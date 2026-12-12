package kr.ac.campusroute.location

import kr.ac.campusroute.ui.map.lastFixClock
import kr.ac.campusroute.ui.map.locationMessage
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.TimeZone

/** RF-11: once the position cannot be confirmed, the last one and its time stay on the screen, for display only. */
class LastKnownLocationTest {
    private val seoul=TimeZone.getTimeZone("Asia/Seoul")
    /** 2026-12-01 14:03:21 in Seoul. */
    private val measuredAt=1796101401000L
    private val fix=MapFix(36.6285,127.4565,5.0,measuredAt,1000,source="gps")
    private val valid=MapLocationState(LocationCondition.VALID,fix)

    @Test fun afterMoreThanTenSecondsTheLastPositionAndItsTimeRemain() {
        val shown=displayLocation(valid,11_001)
        assertEquals(LocationCondition.UNAVAILABLE,shown.condition)
        assertNull("it is not a current position",shown.fix)
        assertEquals(fix,shown.lastKnown)
        assertEquals(measuredAt,shown.lastKnown!!.measuredAtUtcMs)
        assertFalse(shown.canFollow)
        assertEquals("위치 확인 불가 · 마지막 위치 14:03:21",locationMessage(shown,zone=seoul))
        // It stays where it was however long the position is missing.
        assertEquals(fix,displayLocation(valid,3_600_000).lastKnown)
    }
    @Test fun whileThePositionIsStillShownThereIsNoSeparateLastPosition() {
        for(now in listOf(1000L,6000L,6001L,11_000L)) {
            val shown=displayLocation(valid,now)
            assertNotNull(shown.fix)
            assertNull("at $now ms",shown.lastKnown)
        }
        assertFalse(locationMessage(displayLocation(valid,11_000),zone=seoul).contains("마지막 위치"))
    }
    @Test fun itRemainsWhenLocationIsSwitchedOffPausedOrWaitingAgain() {
        val gate=LiveLocationGate(36.6285,127.4565)
        gate.update(valid)
        val expected=mapOf(
            LocationCondition.DISABLED to "기기 위치 서비스 꺼짐 · 위치 확인 불가 · 마지막 위치 14:03:21",
            LocationCondition.PAUSED to "위치 갱신 일시 중지 · 마지막 위치 14:03:21",
            LocationCondition.WAITING to "현재 위치 수신 대기 · 마지막 위치 14:03:21")
        for((condition,text) in expected) {
            // What the app keeps when the phone stops reporting: the gate holds the last accepted fix.
            val kept=gate.update(MapLocationState(condition))
            val shown=displayLocation(kept,1500)
            assertEquals(condition,shown.condition)
            assertNull(shown.fix)
            assertEquals(fix,shown.lastKnown)
            assertFalse(shown.canFollow)
            assertEquals(text,locationMessage(shown,zone=seoul))
        }
    }
    @Test fun withoutAnyFixThereIsNoLastPositionAndTheTextSaysSo() {
        val expected=mapOf(
            LocationCondition.UNAVAILABLE to "위치 확인 불가 · 현재 위치 없음",
            LocationCondition.DISABLED to "기기 위치 서비스 꺼짐 · 실시간 위치 아님",
            LocationCondition.PAUSED to "위치 갱신 일시 중지 · 실시간 위치 아님",
            LocationCondition.WAITING to "현재 위치 수신 대기 · 실외에서 잠시 기다려 주세요")
        val gate=LiveLocationGate(36.6285,127.4565)
        for((condition,text) in expected) {
            val shown=displayLocation(gate.update(MapLocationState(condition)),50_000)
            assertNull(shown.fix)
            assertNull(shown.lastKnown)
            assertEquals(text,locationMessage(shown,zone=seoul))
        }
        // A state that reports itself valid but carries no fix is "cannot be confirmed" with nothing to draw.
        val empty=displayLocation(MapLocationState(LocationCondition.VALID),50_000)
        assertEquals(LocationCondition.UNAVAILABLE,empty.condition)
        assertNull(empty.lastKnown)
    }
    @Test fun withdrawnPermissionShowsNoPositionAtAll() {
        val gate=LiveLocationGate(36.6285,127.4565)
        gate.update(valid)
        val shown=displayLocation(gate.update(MapLocationState(LocationCondition.PERMISSION_REQUIRED)),1500)
        assertNull(shown.fix)
        assertNull(shown.lastKnown)
        assertNull(displayLocation(MapLocationState(LocationCondition.PERMISSION_REQUIRED,fix),1500).lastKnown)
    }
    @Test fun theClockIsTheMeasurementTimeInTheGivenZone() {
        assertEquals("14:03:21",lastFixClock(measuredAt,seoul))
        assertEquals("05:03:21",lastFixClock(measuredAt,TimeZone.getTimeZone("UTC")))
    }

    /**
     * Only the display code may read the last known position. Location choice, the gate, guidance, routing, the
     * recording service and the shared-route code must not mention it, so it cannot become a current position.
     */
    @Test fun onlyDisplayCodeReadsTheLastKnownPosition() {
        val app=File("..").canonicalFile
        val root=File(app,"app/src/main/java")
        assertTrue(root.isDirectory)
        val allowed=setOf(
            "kr/ac/campusroute/location/MapLocation.kt",        // the field
            "kr/ac/campusroute/location/DisplayLocation.kt",    // the only place that fills it
            "kr/ac/campusroute/ui/map/CampusMapPanel.kt",       // 2D marker and status text
            "kr/ac/campusroute/ui/map/CampusOverview.kt",       // 3D overview marker
            "kr/ac/campusroute/ui/map/RoutePreviewScreen.kt",   // status text on the route preview
            "kr/ac/campusroute/ui/navigation/NavigationScreen.kt", // 3D guidance marker
            "kr/ac/campusroute/rendering/CampusRenderer.kt")    // how the 3D marker is drawn
        // Android's own getLastKnownLocation in the location feed is a different thing and is not matched.
        val mention=Regex("""\blastKnown\b|MarkerLastKnown""")
        val readers=root.walkTopDown().filter { it.isFile && it.extension=="kt" }
            .filter { mention.containsMatchIn(it.readText(Charsets.UTF_8)) }
            .map { it.relativeTo(root).invariantSeparatorsPath }.toSet()
        assertEquals(allowed,readers)
        // The guidance screen draws it but hands nothing back to the model from it.
        val navigation=File(root,"kr/ac/campusroute/ui/navigation/NavigationScreen.kt").readText(Charsets.UTF_8)
        assertFalse(Regex("""model\.\w+\([^)]*lastKnown""").containsMatchIn(navigation))
    }
}
