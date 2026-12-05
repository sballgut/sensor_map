package kr.ac.campusroute.routing

import kr.ac.campusroute.domain.model.Point
import org.junit.Assert.*
import org.junit.Test

class GuidanceTrackerTest {
    private val line=listOf(Point(0.0,0.0),Point(100.0,0.0),Point(100.0,100.0))
    private fun tracker(policy: OffRoutePolicy=OffRoutePolicy.RECALCULATE, line: List<Point> = this.line)=GuidanceTracker(line,policy)
    private fun fix(x: Double, y: Double, time: Long, accuracy: Double=5.0, valid: Boolean=true)=GuidanceFix(Point(x,y),accuracy,time,valid)
    private fun onLine(time: Long)=fix(50.0,3.0,time)
    private fun offLine(time: Long)=fix(50.0,-40.0,time)
    private fun atEnd(time: Long)=fix(100.0,95.0,time)

    @Test fun returningOnSameLineKeepsOrderedProgress() {
        val t=tracker(OffRoutePolicy.SHOW_ONLY,listOf(Point(0.0,0.0),Point(100.0,0.0),Point(0.0,0.0)))
        t.update(fix(0.0,0.0,1));t.update(fix(50.0,0.0,2));t.update(fix(100.0,0.0,3))
        assertEquals(150.0,t.update(fix(50.0,0.0,4)).travelledMetres,.001)
        assertFalse(t.update(fix(0.0,0.0,5)).arrived)
        assertTrue(t.update(fix(0.0,0.0,6)).arrived)
    }
    @Test fun progressIsMeasuredAlongAPlainPointLine() {
        val update=tracker().update(fix(97.0,30.0,1))
        assertEquals(130.0,update.travelledMetres,.001); assertEquals(70.0,update.remainingMetres,.001)
        assertFalse(update.offRoute); assertFalse(update.arrived)
    }
    @Test fun beforeAnyFixNothingIsTravelled() {
        assertEquals(GuidanceUpdate(0.0,200.0,false,false,false),tracker().current())
    }
    @Test fun walkingBackReducesProgress() {
        val tracker=tracker(); tracker.update(fix(80.0,0.0,1))
        assertEquals(60.0,tracker.update(fix(60.0,0.0,2)).travelledMetres,.001)
    }

    @Test fun arrivesOnSecondConsecutiveFix() {
        val tracker=tracker()
        assertFalse(tracker.update(atEnd(1)).arrived); assertTrue(tracker.update(atEnd(2)).arrived)
    }
    @Test fun leavingTheEndRestartsArrivalCount() {
        val tracker=tracker(); tracker.update(atEnd(1)); tracker.update(onLine(2))
        assertFalse(tracker.update(atEnd(3)).arrived); assertTrue(tracker.update(atEnd(4)).arrived)
    }
    @Test fun validButTooInaccurateForArrivalRestartsItsCount() {
        val tracker=tracker(); tracker.update(atEnd(1)); tracker.update(fix(100.0,95.0,2,accuracy=25.0))
        assertFalse(tracker.update(atEnd(3)).arrived); assertTrue(tracker.update(atEnd(4)).arrived)
    }
    @Test fun arrivalLimitsAreInclusive() {
        fun arrives(fix: (Long) -> GuidanceFix)=tracker().let { it.update(fix(1)); it.update(fix(2)).arrived }
        assertTrue(arrives { fix(100.0,85.0,it,accuracy=20.0) })
        assertFalse(arrives { fix(100.0,84.9,it,accuracy=20.0) })
        assertFalse(arrives { fix(100.0,85.0,it,accuracy=20.1) })
    }
    @Test fun nearEndOfLineButFarInRemainingDistanceDoesNotArrive() {
        // The line passes 10 m from its own end long before finishing.
        val bend=listOf(Point(0.0,0.0),Point(100.0,0.0),Point(100.0,10.0),Point(0.0,10.0))
        val tracker=tracker(line=bend)
        assertFalse(tracker.update(fix(0.0,0.0,1)).arrived); assertFalse(tracker.update(fix(1.0,0.0,2)).arrived)
    }
    @Test fun arrivalIsFinal() {
        val tracker=tracker(); tracker.update(atEnd(1)); tracker.update(atEnd(2))
        (3L..6L).forEach { val update=tracker.update(offLine(it)); assertTrue(update.arrived); assertFalse(update.offRoute); assertFalse(update.recalculate) }
    }
    @Test fun singlePointLineArrivesWithoutSegments() {
        val tracker=tracker(line=listOf(Point(5.0,5.0)))
        tracker.update(fix(6.0,5.0,1)); val update=tracker.update(fix(6.0,5.0,2))
        assertTrue(update.arrived); assertEquals(0.0,update.remainingMetres,0.0)
    }

    @Test fun thirdConsecutiveOffRouteFixSignalsRecalculationOnce() {
        val tracker=tracker(); tracker.update(onLine(1))
        listOf(2L,3L).forEach { val update=tracker.update(offLine(it)); assertFalse(update.offRoute); assertFalse(update.recalculate) }
        val third=tracker.update(offLine(4))
        assertTrue(third.offRoute); assertTrue(third.recalculate)
        val fourth=tracker.update(offLine(5))
        assertTrue(fourth.offRoute); assertFalse(fourth.recalculate)
    }
    @Test fun signalRepeatsAfterThreeMoreOffRouteFixes() {
        val tracker=tracker()
        assertEquals(listOf(3L,6L,9L),(1L..9L).filter { tracker.update(offLine(it)).recalculate })
    }
    @Test fun returningToTheLineClearsOffRouteAndItsCount() {
        val tracker=tracker(); listOf(1L,2L).forEach { tracker.update(offLine(it)) }
        tracker.update(onLine(3))
        listOf(4L,5L).forEach { assertFalse(tracker.update(offLine(it)).recalculate) }
        assertTrue(tracker.update(offLine(6)).recalculate)
        assertFalse(tracker.update(onLine(7)).offRoute)
    }
    @Test fun offRouteFixDoesNotMoveProgress() {
        val tracker=tracker(); tracker.update(fix(50.0,0.0,1))
        assertEquals(50.0,tracker.update(fix(90.0,-40.0,2)).travelledMetres,.001)
    }
    @Test fun offRouteDistanceIsLargerOfTwentyMetresAndAccuracy() {
        fun signals(offset: Double, accuracy: Double)=tracker().let { t -> (1L..3L).any { t.update(fix(50.0,-offset,it,accuracy)).recalculate } }
        assertFalse(signals(20.0,5.0)); assertTrue(signals(20.1,5.0))
        assertFalse(signals(28.0,28.0)); assertTrue(signals(28.1,28.0))
    }
    @Test fun showOnlyReportsOffRouteButNeverSignals() {
        val tracker=tracker(OffRoutePolicy.SHOW_ONLY)
        val updates=(1L..9L).map { tracker.update(offLine(it)) }
        assertTrue(updates.none { it.recalculate })
        assertEquals(listOf(false,false)+List(7) { true },updates.map { it.offRoute })
        assertFalse(tracker.update(onLine(10)).offRoute)
        val arrival=tracker(OffRoutePolicy.SHOW_ONLY); arrival.update(atEnd(1)); assertTrue(arrival.update(atEnd(2)).arrived)
    }

    @Test fun invalidFixNeitherRaisesNorResetsOffRouteCount() {
        val tracker=tracker(); tracker.update(offLine(1)); tracker.update(offLine(2))
        tracker.update(offLine(3).copy(valid=false)); tracker.update(onLine(4).copy(valid=false))
        assertFalse(tracker.current().offRoute)
        assertTrue(tracker.update(offLine(5)).recalculate)
    }
    @Test fun invalidFixNeitherRaisesNorResetsArrivalCount() {
        val tracker=tracker(); tracker.update(atEnd(1))
        assertFalse(tracker.update(atEnd(2).copy(valid=false)).arrived)
        tracker.update(onLine(3).copy(valid=false,accuracyMetres=null))
        assertTrue(tracker.update(atEnd(4)).arrived)
    }
    @Test fun invalidFixDoesNotMoveProgress() {
        val tracker=tracker(); tracker.update(fix(50.0,0.0,1))
        assertEquals(50.0,tracker.update(fix(80.0,0.0,2,valid=false)).travelledMetres,.001)
    }
    @Test fun sameMeasurementTimeCountsOnce() {
        val off=tracker(); repeat(5) { assertFalse(off.update(offLine(1)).recalculate) }
        off.update(offLine(2)); assertTrue(off.update(offLine(3)).recalculate)
        assertFalse(off.update(offLine(3)).recalculate)
        val end=tracker(); repeat(5) { assertFalse(end.update(atEnd(1)).arrived) }
        assertTrue(end.update(atEnd(2)).arrived)
    }
    @Test fun olderMeasurementIsIgnored() {
        val tracker=tracker(); tracker.update(offLine(10)); tracker.update(offLine(11))
        tracker.update(onLine(5))
        assertTrue(tracker.update(offLine(12)).recalculate)
    }
    @Test fun invalidFixDoesNotUseUpItsMeasurementTime() {
        val tracker=tracker(); tracker.update(atEnd(1).copy(valid=false)); tracker.update(atEnd(1))
        assertTrue(tracker.update(atEnd(2)).arrived)
    }
    @Test fun pausingDropsArrivalCountButKeepsOffRouteCount() {
        val end=tracker(); end.update(atEnd(1)); end.resetArrivalCount()
        assertFalse(end.update(atEnd(2)).arrived); assertTrue(end.update(atEnd(3)).arrived)
        val off=tracker(); off.update(offLine(1)); off.update(offLine(2)); off.resetArrivalCount()
        assertTrue(off.update(offLine(3)).recalculate)
    }

    @Test fun validFixRule() {
        assertTrue(isValidFix("gps",0,30.0)); assertTrue(isValidFix("gps",5000,0.0))
        assertTrue(isValidFix("network",0,5.0)); assertFalse(isValidFix("passive",0,5.0)); assertFalse(isValidFix("network",5001,5.0)); assertFalse(isValidFix("network",0,30.1)); assertFalse(isValidFix("gps",5001,5.0))
        assertFalse(isValidFix("gps",-1,5.0)); assertFalse(isValidFix("gps",0,30.1))
        assertFalse(isValidFix("gps",0,null)); assertFalse(isValidFix("gps",0,Double.NaN))
    }
    @Test(expected=IllegalArgumentException::class) fun emptyLineIsRejected() { tracker(line=emptyList()) }
    @Test(expected=IllegalArgumentException::class) fun validFixNeedsAccuracy() { GuidanceFix(Point(0.0,0.0),null,1,true) }
}
