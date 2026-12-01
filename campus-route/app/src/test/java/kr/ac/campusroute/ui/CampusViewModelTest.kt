package kr.ac.campusroute.ui

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import kr.ac.campusroute.domain.model.*
import kr.ac.campusroute.location.*
import kr.ac.campusroute.routing.RoutePlanner
import kr.ac.campusroute.routing.AStar
import kr.ac.campusroute.sharing.SharedRoute
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CampusViewModelTest {
    // a-b is a 300 m street; x-y runs parallel 100 m south of it and joins at b.
    private val nodes=listOf(Node("a",Point(0.0,0.0),"A"),Node("b",Point(300.0,0.0),"B"),Node("x",Point(0.0,-100.0),"X"),Node("y",Point(300.0,-100.0),"Y"),
        Node("p",Point(0.0,400.0),"P"),Node("q",Point(300.0,400.0),"Q"))
    private val boundary=listOf(Point(-400.0,-400.0),Point(700.0,-400.0),Point(700.0,600.0),Point(-400.0,600.0))
    private val campus=Campus("v","test",nodes,listOf(Edge("a","b",300.0),Edge("x","y",300.0),Edge("y","b",100.0),Edge("p","q",300.0)),emptyList(),boundary,
        destinations=listOf(Destination("goal","Goal","b"),Destination("far","Far","x")))
    private var now=0L
    @Before fun setMain() { Dispatchers.setMain(UnconfinedTestDispatcher()) }
    @After fun resetMain() { Dispatchers.resetMain() }

    private fun model(campus: Campus=this.campus, planner: RoutePlanner=AStar(), dispatcher: CoroutineDispatcher=UnconfinedTestDispatcher())=
        CampusViewModel(campus,planner,{ now },dispatcher)
    /** One fix every 30 s so the location gate accepts the distances used here. */
    private fun CampusViewModel.at(x: Double, y: Double, source: String="gps", accuracy: Double=5.0, ageMs: Long=0): CampusState {
        val radius=6371008.8
        val latitude=campus.originLatitude+Math.toDegrees(y/radius)
        val longitude=campus.originLongitude+Math.toDegrees(x/(radius*Math.cos(Math.toRadians(campus.originLatitude))))
        now+=30_000+ageMs
        updateLocation(MapLocationState(LocationCondition.VALID,MapFix(latitude,longitude,accuracy,now-ageMs,now-ageMs,source=source)))
        return state.value
    }
    private fun navigating(model: CampusViewModel=model(), x: Double=50.0, y: Double=0.0): CampusViewModel {
        model.select("goal"); model.at(x,y); model.start()
        assertTrue(model.state.value.navigating)
        return model
    }

    @Test fun routePreviewDoesNotStartGuidanceUntilConfirmed() {
        val model=model();model.select("goal");model.at(50.0,0.0);model.requestStart()
        assertTrue(model.state.value.departureDialog)
        assertNotNull(model.state.value.route)
        assertFalse(model.state.value.navigating)
        model.at(70.0,0.0)
        assertEquals(0.0,model.state.value.travelled,.01)
        model.start()
        assertTrue(model.state.value.navigating)
        assertFalse(model.state.value.departureDialog)
        assertEquals(230.0,model.state.value.route!!.totalDistance,.01)
    }
    @Test fun closingPreviewCancelsPendingCalculation() {
        val scheduler=TestCoroutineScheduler()
        val model=model(dispatcher=StandardTestDispatcher(scheduler))
        model.select("goal");model.at(50.0,0.0);model.requestStart();model.dismissDeparture()
        scheduler.advanceUntilIdle()
        assertFalse(model.state.value.departureDialog)
        assertFalse(model.state.value.planning)
        assertFalse(model.state.value.navigating)
        assertNull(model.state.value.route)
    }
    @Test fun previewRecoversWhenFreshLocationArrivesWithoutStartingGuidance() {
        val model=model();model.select("goal");model.at(50.0,0.0,ageMs=6000);model.requestStart()
        assertNull(model.state.value.route)
        model.at(50.0,0.0)
        assertNotNull(model.state.value.route)
        assertFalse(model.state.value.navigating)
        assertTrue(model.state.value.departureDialog)
    }
    @Test fun startFailureKeepsPreviewAndExplainsLocationProblem() {
        val model=model();model.select("goal");model.at(50.0,0.0);model.requestStart()
        model.at(50.0,0.0,ageMs=6000);model.start()
        assertTrue(model.state.value.departureDialog)
        assertFalse(model.state.value.navigating)
        assertNotNull(model.state.value.message)
    }
    @Test fun startAndProgress() {
        val model=navigating()
        assertEquals(250.0,model.state.value.route!!.totalDistance,.01)
        assertEquals(40.0,model.at(90.0,3.0).travelled,.01)
    }
    @Test fun arrivesOnSecondValidFixDespiteInvalidOnesBetween() {
        val model=navigating(); model.at(200.0,0.0)
        assertFalse(model.at(295.0,0.0).arrived)
        model.at(200.0,0.0,source="passive"); model.at(200.0,0.0,ageMs=5_001)
        val arrived=model.at(296.0,0.0)
        assertTrue(arrived.arrived); assertEquals("목적지 인근 보행로에 도착했습니다.",arrived.message)
    }
    @Test fun unknownProviderAndOldFixesDoNotMoveProgress() {
        val model=navigating(); model.at(90.0,0.0)
        assertEquals(40.0,model.at(120.0,0.0,source="passive").travelled,.01)
        assertEquals(40.0,model.at(120.0,0.0,ageMs=5_001).travelled,.01)
        assertEquals(70.0,model.at(120.0,0.0,ageMs=5_000).travelled,.01)
    }
    @Test fun offRouteShowsOnlyAfterThirdFixAndThenFollowsNewRoute() {
        val model=navigating(); val first=model.state.value.route
        listOf(1,2).forEach { _ -> val state=model.at(60.0,-95.0); assertFalse(state.offRoute); assertNull(state.message) }
        val state=model.at(62.0,-95.0)
        assertNotSame(first,state.route); assertTrue(state.navigating); assertFalse(state.offRoute); assertFalse(state.planning)
        assertEquals(Point(62.0,-100.0).x,state.route!!.nodes.first().position.x,.01)
        assertEquals(338.0,state.route.totalDistance,.01)
        assertEquals(RouteOrigin.LOCAL,state.route.origin)
        assertEquals(20.0,model.at(82.0,-100.0).travelled,.01)
    }
    @Test fun unknownProviderNeverTriggersRecalculation() {
        val model=navigating(); val first=model.state.value.route
        repeat(6) { model.at(60.0,-95.0,source="passive") }
        assertSame(first,model.state.value.route); assertFalse(model.state.value.offRoute)
    }
    @Test fun repeatedEmissionOfOneFixCountsOnce() {
        val model=navigating(); model.at(60.0,-95.0)
        repeat(5) { model.updateLocation(model.state.value.location) }
        assertFalse(model.state.value.offRoute)
    }
    @Test fun failedRecalculationKeepsRouteAndRetriesWithinReachOfWalkway() {
        val model=navigating(); val first=model.state.value.route
        repeat(3) { model.at(60.0,60.0) }
        var state=model.state.value
        assertSame(first,state.route); assertTrue(state.navigating); assertTrue(state.offRoute); assertFalse(state.planning)
        assertEquals(60.0,state.offWalkway!!.distanceMetres,.01)
        assertTrue(state.message!!.startsWith("보행로에서 벗어나 있습니다. 남쪽 약 "))
        state=model.at(60.0,45.0)
        assertSame(first,state.route); assertEquals(45.0,state.offWalkway!!.distanceMetres,.01)
        state=model.at(60.0,28.0)
        assertNotSame(first,state.route); assertFalse(state.offRoute); assertNull(state.offWalkway); assertNull(state.message)
    }
    @Test fun returningToRouteStopsWaitingForWalkway() {
        val model=navigating(); val first=model.state.value.route
        repeat(3) { model.at(60.0,60.0) }
        val state=model.at(60.0,10.0)
        assertSame(first,state.route); assertFalse(state.offRoute); assertNull(state.offWalkway); assertNull(state.message)
    }
    @Test fun disconnectedStreetKeepsRouteAndSaysSo() {
        val model=navigating(); val first=model.state.value.route
        listOf(150.0,300.0,395.0).forEach { model.at(60.0,it) }
        val state=model.state.value
        assertSame(first,state.route); assertTrue(state.offRoute); assertNull(state.offWalkway)
        assertEquals("목적지까지 이어진 보행로가 없습니다.",state.message)
    }
    @Test fun returningToRouteWhilePlanningKeepsOldRoute() {
        val scheduler=TestCoroutineScheduler()
        val model=model(dispatcher=StandardTestDispatcher(scheduler))
        model.select("goal"); model.at(50.0,0.0); model.start(); scheduler.advanceUntilIdle()
        val first=model.state.value.route
        repeat(3) { model.at(60.0,-95.0) }
        assertTrue(model.state.value.planning)
        model.at(60.0,0.0); scheduler.advanceUntilIdle()
        assertSame(first,model.state.value.route); assertFalse(model.state.value.planning)
    }
    @Test fun endingGuidanceDiscardsPendingRecalculation() {
        val scheduler=TestCoroutineScheduler()
        val model=model(dispatcher=StandardTestDispatcher(scheduler))
        model.select("goal"); model.at(50.0,0.0); model.start(); scheduler.advanceUntilIdle()
        val first=model.state.value.route
        repeat(3) { model.at(60.0,-95.0) }
        model.end(); scheduler.advanceUntilIdle()
        assertSame(first,model.state.value.route); assertFalse(model.state.value.navigating); assertFalse(model.state.value.planning)
    }
    @Test fun outsideCampusDoesNotRecalculate() {
        val small=campus.copy(boundary=listOf(Point(-50.0,-50.0),Point(400.0,-50.0),Point(400.0,50.0),Point(-50.0,50.0)))
        val model=navigating(model(small)); val first=model.state.value.route
        repeat(3) { model.at(60.0,-95.0) }
        assertSame(first,model.state.value.route); assertTrue(model.state.value.offRoute)
        assertEquals("길찾기는 충북대학교 개신캠퍼스 안에서 사용할 수 있습니다.",model.state.value.message)
    }
    @Test fun sharedRouteShowsOffRouteWithoutRecalculating() {
        val model=model(); model.at(5.0,0.0)
        model.startShared(SharedRoute("s","shared","goal","v",listOf("a","b")))
        val first=model.state.value.route
        repeat(7) { model.at(60.0,-95.0) }
        assertSame(first,model.state.value.route); assertTrue(model.state.value.offRoute)
        assertFalse(model.at(60.0,0.0).offRoute)
    }
    private fun buildingAt(x: Double,y: Double)=Building("B",Point(x,y),40.0,40.0,9.0,
        listOf(Point(x-20,y-20),Point(x+20,y-20),Point(x+20,y+20),Point(x-20,y+20)),"building")
    @Test fun indoorSharedStartAndProgressAreNotBlocked() {
        val model=model(campus.copy(buildings=listOf(buildingAt(100.0,0.0))))
        model.at(90.0,0.0)
        model.startShared(SharedRoute("s","shared","goal","v",listOf("a","b")))
        assertTrue(model.state.value.navigating)
        assertEquals(90.0,model.state.value.travelled,.01)
        assertEquals(105.0,model.at(105.0,0.0).travelled,.01)
        assertEquals(RouteOrigin.SHARED,model.state.value.route!!.origin)
    }
    @Test fun indoorFarFromWalkwayCanApproachAndJoinSharedRoute() {
        val model=model(campus.copy(buildings=listOf(buildingAt(150.0,-150.0))))
        model.at(150.0,-150.0)
        model.startShared(SharedRoute("s","shared","goal","v",listOf("a","b")))
        assertTrue(model.state.value.navigating)
        assertTrue(model.state.value.sharedApproach)
        assertEquals(-100.0,model.state.value.route!!.nodes.first().position.y,.01)
        model.at(150.0,-100.0);model.at(20.0,0.0)
        assertFalse(model.state.value.sharedApproach)
        assertEquals(listOf("a","b"),model.state.value.route!!.nodes.map { it.id })
    }
    @Test fun selectedIndoorBuildingDoesNotBlockNormalDeparture() {
        val model=model(campus.copy(buildings=listOf(buildingAt(150.0,50.0))))
        model.select("goal");model.at(150.0,50.0);model.selectIndoorBuilding("B");model.start()
        assertTrue(model.state.value.navigating)
    }

    @Test fun departureOffWalkwayWaitsAndStartsWithinThirtyMetres() {
        val model=model(); model.select("goal"); model.at(60.0,50.0); model.start()
        var state=model.state.value
        assertFalse(state.navigating); assertEquals(50.0,state.offWalkway!!.distanceMetres,.01); assertTrue(state.message!!.contains("남쪽"))
        state=model.at(60.0,40.0)
        assertFalse(state.navigating); assertEquals(40.0,state.offWalkway!!.distanceMetres,.01)
        state=model.at(60.0,29.0)
        assertTrue(state.navigating); assertNull(state.offWalkway); assertNull(state.message)
    }
    @Test fun leavingMapOrChangingDestinationCancelsWaiting() {
        for(cancel in listOf<(CampusViewModel) -> Unit>({ it.clearMessage() },{ it.select("far") },{ it.requestStart() })) {
            val model=model(); model.select("goal"); model.at(60.0,50.0); model.start(); cancel(model)
            assertFalse(model.at(60.0,10.0).navigating)
        }
    }
    @Test fun departureWithoutConnectedPathSaysSo() {
        val model=model(); model.select("goal"); model.at(60.0,395.0); model.start()
        assertFalse(model.state.value.navigating); assertNull(model.state.value.offWalkway)
        assertEquals("목적지까지 이어진 보행로가 없습니다.",model.state.value.message)
    }
    @Test fun fallbackNetworkMovesProgressAndArrives() {
        val model=navigating()
        assertEquals(40.0,model.at(90.0,0.0,source="network").travelled,.01)
        model.at(200.0,0.0,source="network")
        assertFalse(model.at(295.0,0.0,source="network").arrived)
        assertTrue(model.at(296.0,0.0,source="network").arrived)
    }
    @Test fun fallbackNetworkReplansLocalRoute() {
        val model=navigating(); val first=model.state.value.route
        repeat(3) { model.at(60.0,-95.0,source="network") }
        assertNotSame(first,model.state.value.route)
    }
    @Test fun fallbackNetworkDoesNotReplaceSharedRoute() {
        val model=model(); model.at(5.0,0.0,source="network")
        model.startShared(SharedRoute("s","shared","goal","v",listOf("a","b")))
        val first=model.state.value.route
        repeat(4) { model.at(60.0,-95.0,source="network") }
        assertSame(first,model.state.value.route); assertTrue(model.state.value.offRoute)
    }
    @Test fun staleNetworkCannotStartNavigation() {
        val model=model(); model.select("goal"); model.at(50.0,0.0,source="network",ageMs=5001)
        model.start(); assertFalse(model.state.value.navigating)
    }
    @Test fun sharedCanStartAtMiddleWithoutChangingItsGeometry() {
        val model=model();model.at(150.0,0.0)
        model.startShared(SharedRoute("s","shared","goal","v",listOf("a","b")))
        assertTrue(model.state.value.navigating)
        assertFalse(model.state.value.sharedApproach)
        assertEquals(listOf("a","b"),model.state.value.route!!.nodes.map { it.id })
        assertEquals(150.0,model.state.value.travelled,.01)
    }
    @Test fun approachSwitchesToExactSharedLine() {
        val model=model();model.at(150.0,-100.0)
        model.startShared(SharedRoute("s","shared","goal","v",listOf("a","b")))
        assertTrue(model.state.value.sharedApproach)
        model.at(20.0,0.0)
        assertFalse(model.state.value.sharedApproach)
        assertEquals(RouteOrigin.SHARED,model.state.value.route!!.origin)
        assertEquals(listOf("a","b"),model.state.value.route!!.nodes.map { it.id })
    }
    @Test fun departureStillAcceptsNetworkFix() {
        val model=model(); model.select("goal"); model.at(50.0,0.0,source="network"); model.start()
        assertTrue(model.state.value.navigating)
    }
}
