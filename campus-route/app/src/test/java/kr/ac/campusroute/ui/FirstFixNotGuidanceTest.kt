package kr.ac.campusroute.ui

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import kr.ac.campusroute.domain.model.*
import kr.ac.campusroute.location.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/**
 * RF-51 changes what the screens show before the first position, not what guidance receives: the model keeps the
 * state the location gate gave it, the map, the search choice and a hand-picked departure stay usable, and guidance
 * starts and advances only from a real position.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class FirstFixNotGuidanceTest {
    private val nodes=listOf(Node("a",Point(0.0,0.0),"A"),Node("b",Point(300.0,0.0),"B"),Node("x",Point(0.0,-100.0),"X"),Node("y",Point(300.0,-100.0),"Y"))
    private val boundary=listOf(Point(-400.0,-400.0),Point(700.0,-400.0),Point(700.0,600.0),Point(-400.0,600.0))
    private val campus=Campus("v","test",nodes,listOf(Edge("a","b",300.0),Edge("x","y",300.0),Edge("y","b",100.0)),emptyList(),boundary,
        destinations=listOf(Destination("goal","Goal","b"),Destination("far","Far","x")))
    private var now=500_000L
    @Before fun setMain() { Dispatchers.setMain(UnconfinedTestDispatcher()) }
    @After fun resetMain() { Dispatchers.resetMain() }

    private fun fixAt(x: Double, y: Double, time: Long): MapFix {
        val radius=6371008.8
        val latitude=campus.originLatitude+Math.toDegrees(y/radius)
        val longitude=campus.originLongitude+Math.toDegrees(x/(radius*Math.cos(Math.toRadians(campus.originLatitude))))
        return MapFix(latitude,longitude,5.0,time,time,source="gps")
    }
    private fun CampusViewModel.at(x: Double, y: Double): CampusState {
        now+=30_000
        updateLocation(MapLocationState(LocationCondition.VALID,fixAt(x,y,now)))
        return state.value
    }

    @Test fun onlyAnOldPositionLeavesGuidanceWithoutOneWhileTheScreenWaits() {
        val model=CampusViewModel(campus,nowElapsedMs={ now },planningDispatcher=UnconfinedTestDispatcher())
        // The phone hands over a position measured five minutes ago, right on the route, and nothing newer.
        val cached=MapLocationState(LocationCondition.STALE,fixAt(50.0,0.0,now-300_000),300)
        repeat(3) { now+=1000; model.updateLocation(cached) }

        val held=model.state.value.location
        assertEquals("the model keeps what the gate reported, not the display wording",LocationCondition.STALE,held.condition)
        assertNull(held.fix)
        assertFalse(held.canFollow)
        val shown=displayLocation(held,now)
        assertEquals(LocationCondition.WAITING,shown.condition)
        assertNull(shown.fix)
        assertNull(shown.lastKnown)
        assertEquals("showing it changed nothing in the model",held,model.state.value.location)

        // The map, the destination choice and a hand-picked departure are usable meanwhile.
        model.select("goal")
        assertEquals("goal",model.state.value.destination)
        model.previewFromDeparture("far")
        assertEquals("far",model.state.value.manualDepartureId)
        assertNotNull(model.state.value.route)
        // Guidance does not start from the old position.
        model.start()
        assertFalse(model.state.value.navigating)
        assertEquals(0.0,model.state.value.travelled,0.0)
    }
    @Test fun guidanceStartsAndAdvancesFromRealPositionsExactlyAsBefore() {
        val model=CampusViewModel(campus,nowElapsedMs={ now },planningDispatcher=UnconfinedTestDispatcher())
        model.updateLocation(MapLocationState(LocationCondition.STALE,fixAt(250.0,0.0,now-300_000),300))
        model.select("goal")
        model.at(50.0,0.0);model.start()
        assertTrue(model.state.value.navigating)
        assertEquals(250.0,model.state.value.route!!.totalDistance,.01)
        assertEquals(40.0,model.at(90.0,0.0).travelled,.01)
        // The feed falls back to "old" again: progress stays where the last real position put it.
        now+=12_000
        model.updateLocation(MapLocationState(LocationCondition.STALE,model.state.value.location.fix,12))
        assertEquals(40.0,model.state.value.travelled,.01)
        assertFalse(model.state.value.arrived)
        assertFalse(model.state.value.offRoute)
        // After a position was received the screen keeps the last one instead of waiting again.
        val shown=displayLocation(model.state.value.location,now)
        assertEquals(LocationCondition.UNAVAILABLE,shown.condition)
        assertNotNull(shown.lastKnown)
        assertEquals(70.0,model.at(120.0,0.0).travelled,.01)
    }
}
