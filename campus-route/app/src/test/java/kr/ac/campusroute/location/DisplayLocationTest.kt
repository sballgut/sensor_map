package kr.ac.campusroute.location

import org.junit.Assert.*
import org.junit.Test

class DisplayLocationTest {
    private val fix=MapFix(36.6,127.4,5.0,0,1000,source="gps")
    @Test fun boundariesAndMarkerExpiry() {
        val input=MapLocationState(LocationCondition.VALID,fix)
        assertEquals(LocationCondition.VALID,displayLocation(input,6000).condition)
        assertEquals(LocationCondition.STALE,displayLocation(input,6001).condition)
        assertNotNull(displayLocation(input,11000).fix)
        assertNull(displayLocation(input,11001).fix)
        assertEquals(LocationCondition.UNAVAILABLE,displayLocation(input,11001).condition)
        assertEquals(LocationCondition.VALID,input.condition)
    }
    @Test fun oldAcceptedFixUsesItsOwnTimestampAndReasonsSurvive() {
        val input=MapLocationState(LocationCondition.UNCERTAIN,fix,0)
        assertNull(displayLocation(input,12000).fix)
        assertEquals(LocationCondition.UNCERTAIN,displayLocation(input.copy(fix=fix.copy(accuracyMetres=31.0)),1001).condition)
        assertEquals(LocationCondition.DISABLED,displayLocation(input.copy(condition=LocationCondition.DISABLED),12000).condition)
        assertNull(displayLocation(input.copy(condition=LocationCondition.DISABLED),1001).fix)
    }
}
