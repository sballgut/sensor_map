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

    private fun model(campus: Campus=this.campus, planner: RoutePlanner=AStar(), dispatcher: CoroutineDispatcher=UnconfinedTestDispatcher(),
                      withdrawn: () -> Set<String> = { emptySet() })=
        CampusViewModel(campus,planner,{ now },dispatcher,withdrawn)
    /** One fix every 30 s so the location gate accepts the distances used here. */
    private fun CampusViewModel.at(x: Double, y: Double, source: String="gps", accuracy: Double=5.0, ageMs: Long=0): CampusState {
        val radius=6371008.8
        val latitude=campus.originLatitude+Math.toDegrees(y/radius)
        val longitude=campus.originLongitude+Math.toDegrees(x/(radius*Math.cos(Math.toRadians(campus.originLatitude))))
        now+=30_000+ageMs
        updateLocation(MapLocationState(LocationCondition.VALID,MapFix(latitude,longitude,accuracy,now-ageMs,now-ageMs,source=source)))
        return state.value
    }
    private fun assertNear(expected: Point, actual: Point) = assertEquals(0.0,expected.distance(actual),.001)
    private fun navigating(model: CampusViewModel=model(), x: Double=50.0, y: Double=0.0): CampusViewModel {
        model.select("goal"); model.at(x,y); model.start()
        assertTrue(model.state.value.navigating)
        return model
    }

    @Test fun manualDeparturePreviewsWithoutLocationAndGuidanceReplansFromRealFix() {
        val model=model();model.select("goal");model.previewFromDeparture("far")
        assertEquals("far",model.state.value.manualDepartureId)
        assertNotNull(model.state.value.route)
        assertFalse(model.state.value.navigating)
        model.start()
        assertFalse(model.state.value.navigating)
        model.at(50.0,0.0)
        assertEquals("far",model.state.value.manualDepartureId)
        model.start()
        assertTrue(model.state.value.navigating)
        assertNull(model.state.value.manualDepartureId)
        assertEquals(250.0,model.state.value.route!!.totalDistance,.01)
    }
    @Test fun previewLeavesReleaseUnlockedAndOrdinaryNavigationLocksUntilEnd() {
        val owners = mutableSetOf<Any>()
        val model = CampusViewModel(campus, nowElapsedMs={now}, planningDispatcher=UnconfinedTestDispatcher(),
            setGuidanceActive={ owner, active -> if (active) owners.add(owner) else owners.remove(owner); Unit })
        model.select("goal"); model.at(50.0,0.0); model.requestStart()
        assertTrue(owners.isEmpty())
        model.start()
        assertTrue(model in owners)
        model.toggleMap()
        assertTrue(model in owners)
        model.end()
        assertTrue(owners.isEmpty())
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
        assertNear(Point(62.0,-95.0),state.route!!.nodes.first().position)
        assertEquals(5.0+338.0,state.route.totalDistance,.01)
        assertEquals(RouteOrigin.LOCAL,state.route.origin)
        assertEquals(25.0,model.at(82.0,-100.0).travelled,.01)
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
    @Test fun farOffRouteRecalculatesFromCurrentPosition() {
        val model=navigating(); val first=model.state.value.route
        repeat(3) { model.at(60.0,60.0) }
        val state=model.state.value
        assertNotSame(first,state.route); assertTrue(state.navigating); assertFalse(state.offRoute); assertNull(state.message)
        assertNear(Point(60.0,60.0),state.route!!.nodes.first().position)
        assertEquals(60.0+240.0,state.route.totalDistance,.01)
    }
    @Test fun standingTwentyFiveMetresFromWalkwayKeepsOneRoute() {
        // Starting between the off-route limit (20 m) and the old start limit (30 m) used to replan every third fix.
        val model=model(); model.select("goal"); model.at(60.0,25.0); model.start()
        val first=model.state.value.route
        repeat(9) { val state=model.at(60.0,25.0); assertSame(first,state.route); assertFalse(state.offRoute) }
    }
    @Test fun disconnectedStreetKeepsRouteAndSaysSo() {
        val model=navigating(); val first=model.state.value.route
        listOf(150.0,300.0,395.0).forEach { model.at(60.0,it) }
        val state=model.state.value
        assertSame(first,state.route); assertTrue(state.offRoute)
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
        // The approach starts at the measured position inside the building and joins the walkway in a straight line.
        assertNear(Point(150.0,-150.0),model.state.value.route!!.nodes[0].position)
        assertNear(Point(150.0,-100.0),model.state.value.route!!.nodes[1].position)
        model.at(150.0,-100.0);model.at(20.0,0.0)
        assertFalse(model.state.value.sharedApproach)
        assertEquals(listOf("a","b"),model.state.value.route!!.nodes.map { it.id })
    }
    @Test fun selectedIndoorBuildingDoesNotBlockNormalDeparture() {
        val model=model(campus.copy(buildings=listOf(buildingAt(150.0,50.0))))
        model.select("goal");model.at(150.0,50.0);model.selectIndoorBuilding("B");model.start()
        assertTrue(model.state.value.navigating)
    }

    @Test fun departureFarFromWalkwayStartsAtCurrentPosition() {
        val model=model(); model.select("goal"); model.at(60.0,50.0); model.start()
        val state=model.state.value
        assertTrue(state.navigating); assertNull(state.message)
        assertNear(Point(60.0,50.0),state.route!!.nodes.first().position)
        assertEquals(50.0+240.0,state.route.totalDistance,.01)
    }
    @Test fun approachThroughBuildingWarnsUntilWalkwayIsReached() {
        val wall=listOf(Point(50.0,10.0),Point(70.0,10.0),Point(70.0,40.0),Point(50.0,40.0))
        val model=model(campus.copy(buildings=listOf(Building("벽",Point(60.0,25.0),20.0,30.0,9.0,wall,"w"))))
        model.select("goal"); model.at(60.0,50.0); model.start()
        assertTrue(model.state.value.navigating); assertTrue(model.state.value.message!!.contains("건물"))
        assertTrue(model.at(61.0,48.0).message!!.contains("건물"))
        assertNull(model.at(80.0,0.0).message)
    }
    @Test fun departureWithoutConnectedPathSaysSo() {
        val model=model(); model.select("goal"); model.at(60.0,395.0); model.start()
        assertFalse(model.state.value.navigating)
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
    private val sharedAB=SharedRoute("s","shared","goal","v",listOf("a","b"))
    @Test fun withdrawnSharedRouteDoesNotStartAndGivesTheReason() {
        val model=model(withdrawn={ setOf("s") }); model.at(5.0,0.0)
        val reason=model.startShared(sharedAB)
        assertFalse(model.state.value.navigating); assertNull(model.state.value.route)
        assertTrue(reason!!.contains("철회")); assertEquals(reason,model.state.value.message)
        // The same line under an ID that was not withdrawn starts.
        assertNull(model.startShared(sharedAB.copy(id="t")))
        assertTrue(model.state.value.navigating)
    }
    @Test fun withdrawalIsReadAtEveryStartAndWinsOverLocationProblems() {
        val withdrawn=mutableSetOf<String>()
        val model=model(withdrawn={ withdrawn })
        // No position yet: the refusal is about the position.
        assertFalse(model.startShared(sharedAB)!!.contains("철회"))
        withdrawn+="s"
        assertTrue(model.startShared(sharedAB)!!.contains("철회"))
        model.at(5.0,0.0)
        assertTrue(model.startShared(sharedAB)!!.contains("철회"))
        assertFalse(model.state.value.navigating)
    }
    @Test fun sharedRouteThatNoLongerFitsTheMapDoesNotStartAndGivesTheReason() {
        val model=model(); model.at(5.0,0.0)
        // Saved on an earlier map; node "gone" and the walkway b -> x do not exist on this one.
        for(broken in listOf(sharedAB.copy(mapVersion="old",nodeIds=listOf("gone","b")),sharedAB.copy(mapVersion="old",destinationId="far",nodeIds=listOf("b","x")))) {
            val reason=model.startShared(broken)
            assertFalse(model.state.value.navigating); assertNull(model.state.value.route)
            assertTrue(reason!!.startsWith("지도 변경으로 사용할 수 없습니다.")); assertEquals(reason,model.state.value.message)
        }
    }
    @Test fun storedRouteFromAnEarlierMapVersionStartsWhenItStillFitsTheMap() {
        val model=model(); model.at(5.0,0.0)
        assertNull(model.startShared(sharedAB.copy(mapVersion="earlier-version")))
        assertTrue(model.state.value.navigating)
        assertEquals(listOf("a","b"),model.state.value.route!!.nodes.map { it.id })
    }
    @Test fun refusedSharedStartLeavesRunningGuidanceAlone() {
        val model=navigating(model(withdrawn={ setOf("s") })); val first=model.state.value.route
        assertNotNull(model.startShared(sharedAB))
        assertTrue(model.state.value.navigating); assertSame(first,model.state.value.route)
    }

    // Route lists order by distance only from a position that is valid for guidance; otherwise they show none.
    @Test fun validPositionIsOnlyGivenForAFreshAccurateFix() {
        val model=model()
        assertNull(model.validPosition())
        model.at(50.0,0.0)
        val here=model.validPosition()!!
        assertNear(Point(50.0,0.0),projectWgs84(here.latitude,here.longitude,campus.originLatitude,campus.originLongitude))
        now+=6_000
        assertNull(model.validPosition())
        assertNull(model().also { it.at(50.0,0.0,accuracy=45.0) }.validPosition())
    }

    // How shared guidance begins (start decision): on the line, approach first, or straight line only.
    @Test fun startingAtTheSharedStartIsNotMidEntry() {
        for(position in listOf(Point(0.0,0.0),Point(-12.0,0.0))) {
            val model=model(); model.at(position.x,position.y); model.startShared(sharedAB)
            val state=model.state.value
            assertTrue(state.navigating); assertFalse(state.sharedApproach); assertFalse(state.sharedMidEntry)
            assertEquals(0.0,state.travelled,.01); assertEquals(RouteOrigin.SHARED,state.route!!.origin)
        }
    }
    @Test fun joiningTheSharedLinePartWayIsFlaggedAsMidEntryUntilGuidanceEnds() {
        val model=model(); model.at(150.0,0.0); model.startShared(sharedAB)
        assertTrue(model.state.value.sharedMidEntry); assertFalse(model.state.value.sharedApproach)
        assertEquals(150.0,model.state.value.travelled,.01)
        assertTrue(model.at(180.0,0.0).sharedMidEntry)
        model.end()
        assertFalse(model.state.value.sharedMidEntry)
    }
    @Test fun farFromTheSharedStartApproachesFirstThenFlagsWhereTheLineWasJoined() {
        // 180 m from the start: approach. Joining 20 m along the line is a mid entry; joining at the start is not.
        for((entry,midEntry) in listOf(Point(20.0,0.0) to true,Point(-5.0,8.0) to false)) {
            val model=model(); model.at(150.0,-100.0); model.startShared(sharedAB)
            assertTrue(model.state.value.sharedApproach); assertFalse(model.state.value.sharedMidEntry)
            assertEquals(RouteOrigin.LOCAL,model.state.value.route!!.origin)
            model.at(60.0,-40.0)
            val state=model.at(entry.x,entry.y)
            assertFalse(state.sharedApproach); assertEquals(midEntry,state.sharedMidEntry)
            assertEquals(listOf("a","b"),state.route!!.nodes.map { it.id })
        }
    }
    @Test fun basicRouteAfterSharedGuidanceIsNotMidEntry() {
        val model=model(); model.at(150.0,0.0); model.startShared(sharedAB)
        model.start()
        assertEquals(RouteOrigin.LOCAL,model.state.value.route!!.origin); assertFalse(model.state.value.sharedMidEntry)
    }

    // A walkway passes 20 m south of the coordinate route's start, but its nodes are 300 m away.
    private val passing=Campus("v","passing",listOf(Node("w1",Point(-300.0,-20.0),"W1"),Node("w2",Point(300.0,-20.0),"W2"),Node("u",Point(300.0,-300.0),"U"),Node("g",Point(0.0,210.0),"G")),
        listOf(Edge("w1","w2",600.0),Edge("w2","u",280.0)),emptyList(),boundary,destinations=listOf(Destination("top","Top","g")))
    private fun geo(x: Double, y: Double)=kr.ac.campusroute.sharing.GeoPoint(campus.originLatitude+Math.toDegrees(y/6371008.8),
        campus.originLongitude+Math.toDegrees(x/(6371008.8*Math.cos(Math.toRadians(campus.originLatitude)))))
    private val shortcut=SharedRoute("p","샛길","top","",emptyList(),listOf(geo(0.0,0.0),geo(0.0,200.0)))
    @Test fun approachEndsOnTheWalkwayPointNearestTheStartAndIsRecalculatedTowardsIt() {
        val model=model(passing); model.at(300.0,-250.0)
        assertNull(model.startShared(shortcut))
        var state=model.state.value
        assertTrue(state.navigating); assertTrue(state.sharedApproach); assertEquals("top",state.destination)
        assertNear(Point(0.0,-20.0),state.route!!.nodes.last().position)
        assertEquals(230.0+300.0,state.route!!.totalDistance,.01)
        // Leaving the approach recalculates it, still towards the same walkway point.
        val first=state.route
        listOf(-150.0,-152.0,-154.0).forEach { model.at(200.0,it) }
        state=model.state.value
        assertNotSame(first,state.route); assertTrue(state.sharedApproach); assertFalse(state.offRoute)
        assertNear(Point(200.0,-154.0),state.route!!.nodes.first().position)
        assertNear(Point(0.0,-20.0),state.route!!.nodes.last().position)
        // Within reach of the shared start the stored line takes over unchanged.
        model.at(120.0,-60.0)
        state=model.at(10.0,-15.0)
        assertFalse(state.sharedApproach); assertEquals(RouteOrigin.SHARED,state.route!!.origin)
        assertEquals(listOf("shared-0","shared-1"),state.route!!.nodes.map { it.id })
        assertNear(Point(0.0,200.0),state.route!!.nodes.last().position)
    }
    @Test fun sharedApproachThroughABuildingUsesTheBasicRouteNotice() {
        val wall=listOf(Point(80.0,-90.0),Point(120.0,-90.0),Point(120.0,-50.0),Point(80.0,-50.0))
        val model=model(passing.copy(buildings=listOf(Building("벽",Point(100.0,-70.0),40.0,40.0,9.0,wall,"w"))))
        model.at(100.0,-120.0); model.startShared(shortcut)
        assertTrue(model.state.value.sharedApproach)
        assertTrue(model.state.value.message!!.startsWith("보행로까지 곧장 가는 방향에 건물이 있습니다."))
    }
    @Test fun withoutAnyApproachOnlyStraightDistanceAndDirectionAreGiven() {
        // No walkway comes within 30 m of the shared start.
        val model=model(passing.copy(edges=listOf(Edge("w2","u",280.0)))); model.at(300.0,-250.0)
        assertNull(model.startShared(shortcut))
        var state=model.state.value
        assertFalse(state.navigating); assertFalse(state.planning); assertNull(state.route)
        val line=state.sharedStraightLine!!
        assertFalse(line.walkwayNearStart)
        assertEquals(Math.hypot(300.0,250.0),line.distanceMetres,.01)
        assertEquals(Math.atan2(-300.0,250.0),line.bearingRadians,1e-6)
        assertEquals("연결된 보행로 없음 · 공유 시작점까지 북서쪽 직선 391m",state.message)
        model.clearMessage(); state=model.state.value
        assertNull(state.sharedStraightLine); assertNull(state.message)
    }
    @Test fun walkwayNearTheStartThatCannotBeReachedAlsoGivesDistanceAndDirection() {
        // The only walkway near the start is one-way towards the east, so it cannot be reached from w2.
        val model=model(passing.copy(edges=listOf(Edge("w1","w2",600.0,directed=true),Edge("w2","u",280.0)))); model.at(300.0,-250.0)
        model.startShared(shortcut)
        val state=model.state.value
        assertFalse(state.navigating); assertTrue(state.sharedStraightLine!!.walkwayNearStart)
        assertEquals("공유 시작점까지 북서쪽 직선 391m · 접근 경로를 찾지 못했습니다.",state.message)
    }
    @Test fun departureStillAcceptsNetworkFix() {
        val model=model(); model.select("goal"); model.at(50.0,0.0,source="network"); model.start()
        assertTrue(model.state.value.navigating)
    }
}
