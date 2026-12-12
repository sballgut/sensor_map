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

/** RF-11 is display only: the last known position never moves guidance, arrival or the off-route check. */
@OptIn(ExperimentalCoroutinesApi::class)
class LastKnownNotGuidanceTest {
    private val nodes=listOf(Node("a",Point(0.0,0.0),"A"),Node("b",Point(300.0,0.0),"B"))
    private val boundary=listOf(Point(-400.0,-400.0),Point(700.0,-400.0),Point(700.0,600.0),Point(-400.0,600.0))
    private val campus=Campus("v","test",nodes,listOf(Edge("a","b",300.0)),emptyList(),boundary,destinations=listOf(Destination("goal","Goal","b")))
    private var now=0L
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

    @Test fun whatTheScreenShowsAsLastPositionLeavesGuidanceWhereItWas() {
        val model=CampusViewModel(campus,nowElapsedMs={ now },planningDispatcher=UnconfinedTestDispatcher())
        model.select("goal");model.at(50.0,0.0);model.start()
        assertEquals(40.0,model.at(90.0,0.0).travelled,.01)
        val before=model.state.value

        // The phone stops reporting. Twelve seconds later the screens are given the last position to draw.
        now+=12_000
        model.updateLocation(MapLocationState(LocationCondition.DISABLED))
        val shown=displayLocation(model.state.value.location,now)
        assertNull(shown.fix)
        assertEquals(before.location.fix,shown.lastKnown)

        val after=model.state.value
        assertEquals(before.travelled,after.travelled,0.0)
        assertSame(before.route,after.route)
        assertTrue(after.navigating)
        assertFalse(after.arrived)
        assertFalse(after.offRoute)
        assertFalse("guidance has no usable position",after.location.canFollow)
    }
    @Test fun aLastPositionAtTheDestinationOrFarOffTheRouteChangesNothing() {
        val model=CampusViewModel(campus,nowElapsedMs={ now },planningDispatcher=UnconfinedTestDispatcher())
        model.select("goal");model.at(50.0,0.0);model.start()
        assertEquals(40.0,model.at(90.0,0.0).travelled,.01)
        val before=model.state.value
        // Even a display state carrying a last position right on the destination, or 200 m off the route,
        // handed to the model by mistake: it is not a fix, so nothing is judged from it.
        for(last in listOf(fixAt(300.0,0.0,now+1000),fixAt(150.0,-200.0,now+2000))) repeat(4) {
            now+=1000
            model.updateLocation(MapLocationState(LocationCondition.UNAVAILABLE,lastKnown=last))
            val state=model.state.value
            assertEquals(before.travelled,state.travelled,0.0)
            assertSame(before.route,state.route)
            assertFalse(state.arrived)
            assertFalse(state.offRoute)
            assertEquals("the kept fix is still the accepted measurement",before.location.fix,state.location.fix)
        }
        // A real fix afterwards is followed as usual.
        assertEquals(70.0,model.at(120.0,0.0).travelled,.01)
    }
}
