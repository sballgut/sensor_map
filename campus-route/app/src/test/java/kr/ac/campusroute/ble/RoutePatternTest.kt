package kr.ac.campusroute.ble

import com.example.sensorae.SensorIdentity
import kr.ac.campusroute.domain.model.*
import org.junit.Assert.*
import org.junit.Test

class RoutePatternTest {
    private val route = Route(listOf(Node("a", Point(0.0,0.0),"a"), Node("b", Point(200.0,0.0),"b")), 200.0)
    private val signal = mapOf("sensor 01" to -60.0, "sensor 02" to -70.0)
    private fun pattern(x: Double, y: Double = 0.0, values: Map<String,Double> = signal) = SignalPattern(Point(x,y),values)
    @Test fun threeIndependentWindowsRequiredAndSilenceResets() {
        val c=RoutePatternChecker(route,listOf(pattern(20.0)))
        repeat(2) { assertEquals(PatternVerdict.CHECKING,c.evaluate(signal,20.0).verdict) }
        assertEquals(PatternVerdict.MATCH,c.evaluate(signal,20.0).verdict)
        assertEquals(PatternVerdict.UNKNOWN,c.evaluate(emptyMap(),20.0).verdict)
        assertEquals(PatternVerdict.CHECKING,c.evaluate(signal,20.0).verdict)
    }
    @Test fun singleSensorAndMissingGpsCannotConfirm() {
        val c=RoutePatternChecker(route,listOf(pattern(20.0)))
        repeat(4) { assertEquals(PatternVerdict.UNKNOWN,c.evaluate(mapOf("sensor 01" to -60.0),20.0).verdict) }
        assertEquals(PatternVerdict.UNKNOWN,c.evaluate(signal,null).verdict)
    }
    @Test fun ambiguousLocationsCannotConfirm() {
        val c=RoutePatternChecker(route,listOf(pattern(20.0),pattern(150.0)))
        repeat(4) { assertEquals(PatternVerdict.UNKNOWN,c.evaluate(signal,20.0).verdict) }
    }
    @Test fun offRouteCompetingEvidenceRequestsCheckNotGpsMutation() {
        val c=RoutePatternChecker(route,listOf(pattern(20.0,values=mapOf("sensor 01" to -90.0,"sensor 02" to -90.0)),pattern(20.0,80.0)))
        repeat(2) { assertEquals(PatternVerdict.CHECKING,c.evaluate(signal,20.0).verdict) }
        assertEquals(PatternVerdict.DIFFERENT,c.evaluate(signal,20.0).verdict)
        assertEquals(200.0,route.totalDistance,0.0)
    }
    @Test fun absentCoverageCannotProduceMismatch() {
        val c=RoutePatternChecker(route,listOf(pattern(150.0)))
        assertEquals(PatternVerdict.UNKNOWN,c.evaluate(signal,0.0).verdict)
    }
    @Test fun backwardsOrJumpedSequenceIsUnknown() {
        val a=mapOf("sensor 01" to -40.0,"sensor 02" to -50.0)
        val c=RoutePatternChecker(route,listOf(pattern(20.0),pattern(100.0,values=a)))
        c.evaluate(a,100.0)
        assertEquals(PatternVerdict.UNKNOWN,c.evaluate(signal,20.0).verdict)
        c.evaluate(signal,20.0)
        assertEquals(PatternVerdict.UNKNOWN,c.evaluate(a,100.0).verdict)
    }
    @Test fun radioWindowsRejectOldDuplicateAndSinglePackets() {
        val w=SignalWindow()
        w.add("a",-60,1000,1000);w.add("a",-80,1000,1000)
        assertTrue(w.finish(2000).isEmpty())
        w.add("a",-60,3000,3000);w.add("a",-70,4000,4000);w.add("a",-80,5000,5000)
        assertEquals(-70.0,w.finish(6000)["a"]!!,0.0)
        assertTrue(w.finish(7000).isEmpty())
        w.add("a",-60,1000,10000);w.add("a",127,10000,10000)
        assertTrue(w.finish(11000).isEmpty())
    }
    @Test fun lateBatchCannotReusePreviousWindowPackets() {
        val w=SignalWindow()
        w.add("a",-60,6000,6000);w.add("a",-60,7000,7000);w.add("a",-60,8000,8000)
        assertEquals(1,w.finish(9000).size)
        w.add("a",-60,7000,9500);w.add("a",-60,8000,9500);w.add("a",-60,9000,9500)
        assertTrue(w.finish(10000).isEmpty())
    }
    @Test fun noCloseSignalMatchStaysUnknown() {
        val c=RoutePatternChecker(route,listOf(pattern(20.0)))
        repeat(4) { assertEquals(PatternVerdict.UNKNOWN,c.evaluate(mapOf("sensor 01" to -100.0,"sensor 02" to -100.0),20.0).verdict) }
    }
    @Test fun sourceSensorAliasesMatchTrainingIds() {
        assertEquals("sensor 07",SensorIdentity.normalize("opensrc1"))
        assertEquals("sensor 33",SensorIdentity.normalize("opensrc5"))
        assertEquals("sensor 04",SensorIdentity.normalize("SENSOR #4"))
        assertNull(SensorIdentity.normalize("sensor 35"))
        assertNull(SensorIdentity.normalize("headphones"))
    }
}
