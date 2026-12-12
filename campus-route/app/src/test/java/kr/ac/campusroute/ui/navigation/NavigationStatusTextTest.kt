package kr.ac.campusroute.ui.navigation

import com.google.gson.JsonObject
import org.junit.Assert.*
import org.junit.Test

/** RF-20, RF-24: what the guidance screen's status line counts as waiting and as failed, and how it says so. */
class NavigationStatusTextTest {
    private val none=QueueCounts(0,0)
    private fun recording(state: String?, server: Boolean=true)=JsonObject().apply {
        if(state!=null) addProperty("state",state)
        if(server) addProperty("server","http://10.0.0.2:8080")
    }

    @Test fun scanWindowSamplesWaitingForTheServerAreCountedAsWaiting() {
        assertEquals(QueueCounts(7,0),transferCounts(QueueCounts(7,0),none,emptyList()))
        assertEquals(QueueCounts(12,0),transferCounts(QueueCounts(7,0),QueueCounts(5,0),emptyList()))
        assertEquals(QueueCounts(5,0),transferCounts(none,QueueCounts(5,0),emptyList()))
    }
    @Test fun refusedItemsAreNotWaitingAndAreCountedApart() {
        // 3 observations and 2 window samples were refused; they are not sent again, so they are not waiting.
        val counts=transferCounts(QueueCounts(10,3),QueueCounts(4,2),emptyList())
        assertEquals(14,counts.pending)
        assertEquals(5,counts.failed)
        assertEquals(QueueCounts(0,3),transferCounts(QueueCounts(0,3),none,emptyList()))
        assertEquals(QueueCounts(0,2),transferCounts(none,QueueCounts(0,2),emptyList()))
    }
    @Test fun onlyRecordingsStillOwedToAServerAreWaiting() {
        val rows=listOf(recording("queued"),recording("unknown"),
            recording("rejected"),      // refused for its format: shown on the records screen, not here
            recording("submitted"),     // answered
            recording("recording"),     // still being recorded
            recording(null),            // kept on the phone, never sent
            recording("queued",server=false))
        assertEquals(QueueCounts(2,0),transferCounts(none,none,rows))
        assertEquals(QueueCounts(13,4),transferCounts(QueueCounts(6,1),QueueCounts(5,3),rows))
    }
    @Test fun theLineShowsWaitingAndShowsFailedOnlyWhenThereIsAny() {
        assertEquals("서버 연결됨 · 전송 대기 12건",navigationStatusText(ServerReach.CONNECTED,QueueCounts(12,0)))
        assertEquals("서버 연결 불가 · 전송 대기 40건 · 전송 실패 3건",navigationStatusText(ServerReach.UNREACHABLE,QueueCounts(40,3)))
        assertEquals("서버 연결됨 · 전송 대기 0건",navigationStatusText(ServerReach.CONNECTED,none))
        assertEquals("서버 연결됨 · 전송 대기 0건 · 전송 실패 1건",navigationStatusText(ServerReach.CONNECTED,QueueCounts(0,1)))
        for(reach in ServerReach.values()) for(pending in listOf(0,1,250)) {
            assertFalse(navigationStatusText(reach,QueueCounts(pending,0)).contains("전송 실패"))
            val both=navigationStatusText(reach,QueueCounts(pending,9))
            assertTrue(both.endsWith(" · 전송 대기 ${pending}건 · 전송 실패 9건"))
        }
    }
    @Test fun countsThatCannotBeReadAreSaidSoWithoutAFailedPart() {
        assertEquals("인터넷 없음 · 전송 대기 확인 불가",navigationStatusText(ServerReach.OFFLINE,null))
    }
    @Test fun theFourServerWordingsAreUnchanged() {
        assertEquals("서버 미설정",serverReach(configured=false,reachable=false,online=true).label)
        assertEquals("서버 미설정",serverReach(configured=false,reachable=false,online=false).label)
        assertEquals("서버 연결됨",serverReach(configured=true,reachable=true,online=true).label)
        // The team server sits on a VPN: reaching it counts even when Android reports no validated internet.
        assertEquals("서버 연결됨",serverReach(configured=true,reachable=true,online=false).label)
        assertEquals("인터넷 없음",serverReach(configured=true,reachable=false,online=false).label)
        assertEquals("서버 연결 불가",serverReach(configured=true,reachable=false,online=true).label)
        assertEquals(listOf("서버 미설정","서버 연결됨","인터넷 없음","서버 연결 불가"),ServerReach.values().map { it.label })
        for(reach in ServerReach.values()) assertTrue(navigationStatusText(reach,QueueCounts(1,0)).startsWith(reach.label+" · "))
    }
}
