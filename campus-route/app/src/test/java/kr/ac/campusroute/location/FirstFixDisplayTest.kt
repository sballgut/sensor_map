package kr.ac.campusroute.location

import kr.ac.campusroute.ui.map.locationMessage
import kr.ac.campusroute.ui.map.previewLocationLine
import org.junit.Assert.*
import org.junit.Test
import java.util.TimeZone

/**
 * RF-51: until a new position is received in this run the screens say "위치 확인 중" and draw nothing, even when the
 * phone hands over an old cached measurement first. States are produced the way the app does it: the provider
 * choice ([PreferredLocation]), then the gate ([LiveLocationGate]), then [displayLocation].
 */
class FirstFixDisplayTest {
    private val seoul=TimeZone.getTimeZone("Asia/Seoul")
    /** 2026-12-01 14:03:21 in Seoul. */
    private val measuredAt=1796101401000L
    private fun fix(elapsedMs: Long, accuracy: Double=5.0, source: String="gps")=MapFix(36.6285,127.4565,accuracy,measuredAt,elapsedMs,source=source)

    /** What the feed reports at [now] after the providers delivered [fixes], as shown on the screens. */
    private class Phone {
        val preferred=PreferredLocation()
        val gate=LiveLocationGate(36.6285,127.4565)
        fun reports(now: Long, vararg fixes: MapFix): MapLocationState {
            fixes.forEach(preferred::accept)
            return gate.update(preferred.select(now,gpsEnabled=true,networkEnabled=true,finePermission=true) ?: MapLocationState(LocationCondition.WAITING))
        }
    }
    private fun assertWaitingWithNothingDrawn(shown: MapLocationState) {
        assertEquals(LocationCondition.WAITING,shown.condition)
        assertNull("no position point",shown.fix)
        assertNull("no last known marker",shown.lastKnown)
        assertFalse(shown.canFollow)
        assertEquals("위치 확인 중 · 실외에서 잠시 기다려 주세요",locationMessage(shown,zone=seoul))
    }

    @Test fun anOldCachedPositionBeforeAnyNewOneStillWaitsAndDrawsNothing() {
        val phone=Phone()
        // Nothing yet.
        assertWaitingWithNothingDrawn(displayLocation(phone.reports(200_000),200_000))
        // The position the phone kept from three minutes ago arrives first.
        val handed=phone.reports(200_000,fix(20_000))
        assertEquals("the feed itself calls it old",LocationCondition.STALE,handed.condition)
        assertWaitingWithNothingDrawn(displayLocation(handed,200_000))
        // It stays so however long only that old position is there.
        assertWaitingWithNothingDrawn(displayLocation(phone.reports(260_000),260_000))
    }
    @Test fun aPositionTooOldOrTooInaccurateToAcceptIsNotAFirstPositionEither() {
        // Measured seven seconds ago: past the five seconds a position may be used.
        val late=Phone()
        assertWaitingWithNothingDrawn(displayLocation(late.reports(207_000,fix(200_000)),207_000))
        // Fresh, but with an 80 m radius.
        val vague=Phone()
        val handed=vague.reports(200_500,fix(200_000,accuracy=80.0,source="network"))
        assertEquals(LocationCondition.UNCERTAIN,handed.condition)
        assertWaitingWithNothingDrawn(displayLocation(handed,200_500))
    }
    @Test fun afterOneNewPositionTheLastOneIsKeptWhenItCanNoLongerBeConfirmed() {
        val phone=Phone()
        assertWaitingWithNothingDrawn(displayLocation(phone.reports(200_000,fix(20_000)),200_000))
        val fresh=fix(300_000)
        val located=displayLocation(phone.reports(300_500,fresh),300_500)
        assertEquals(LocationCondition.VALID,located.condition)
        assertEquals(fresh,located.fix)
        assertNull(located.lastKnown)
        // Up to ten seconds the point stays; after that the last position and its time remain, as before (RF-11).
        assertEquals(fresh,displayLocation(phone.reports(310_000),310_000).fix)
        val lost=displayLocation(phone.reports(310_001),310_001)
        assertEquals(LocationCondition.UNAVAILABLE,lost.condition)
        assertNull(lost.fix)
        assertEquals(fresh,lost.lastKnown)
        assertEquals("위치 확인 불가 · 마지막 위치 14:03:21",locationMessage(lost,zone=seoul))
        assertEquals(fresh,displayLocation(phone.reports(900_000),900_000).lastKnown)
    }
    @Test fun waitingAgainAfterAPositionKeepsItsTimeAndStartsWithTheSameWords() {
        val gate=LiveLocationGate(36.6285,127.4565)
        val fresh=fix(300_000)
        gate.update(MapLocationState(LocationCondition.VALID,fresh))
        // Reception starts again (the feed has nothing yet): the gate still holds the accepted position.
        val shown=displayLocation(gate.update(MapLocationState(LocationCondition.WAITING)),300_500)
        assertEquals(LocationCondition.WAITING,shown.condition)
        assertNull(shown.fix)
        assertEquals(fresh,shown.lastKnown)
        assertEquals("위치 확인 중 · 마지막 위치 14:03:21",locationMessage(shown,zone=seoul))
        for(state in listOf(shown,MapLocationState(LocationCondition.WAITING)))
            assertTrue(locationMessage(state,zone=seoul).startsWith("위치 확인 중"))
    }
    @Test fun whenNoPositionCanArriveItIsNotCalledWaiting() {
        val expected=mapOf(
            LocationCondition.UNAVAILABLE to "위치 확인 불가 · 현재 위치 없음",
            LocationCondition.DISABLED to "기기 위치 서비스 꺼짐 · 실시간 위치 아님",
            LocationCondition.PAUSED to "위치 갱신 일시 중지 · 실시간 위치 아님",
            LocationCondition.PERMISSION_REQUIRED to "위치 권한 필요 · 현재 위치 없음")
        for((condition,text) in expected) {
            val shown=displayLocation(LiveLocationGate(36.6285,127.4565).update(MapLocationState(condition)),200_000)
            assertEquals(condition,shown.condition)
            assertEquals(text,locationMessage(shown,zone=seoul))
        }
    }
    @Test fun theRoutePreviewSaysTheSameWhileWaitingAndNothingWhileThePositionIsShown() {
        val waiting=displayLocation(Phone().reports(200_000,fix(20_000)),200_000)
        assertEquals("위치 확인 중 · 실외에서 잠시 기다려 주세요",previewLocationLine(waiting,zone=seoul))
        val phone=Phone()
        val fresh=fix(300_000)
        assertNull(previewLocationLine(displayLocation(phone.reports(300_500,fresh),300_500),zone=seoul))
        assertEquals("위치 확인 불가 · 마지막 위치 14:03:21",previewLocationLine(displayLocation(phone.reports(320_000),320_000),zone=seoul))
        assertNull(previewLocationLine(MapLocationState(LocationCondition.PERMISSION_REQUIRED),zone=seoul))
    }
}
