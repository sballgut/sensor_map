package kr.ac.campusroute.sharing

import kr.ac.campusroute.domain.model.*
import kr.ac.campusroute.routing.DepartureResult
import kr.ac.campusroute.routing.planFromPosition
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.hypot

class SharedStartTest {
    // A long walkway w1-w2 runs east-west 20 m south of the shared start; its nodes are 300 m from the start.
    // w2-u leads south to where the user stands in the far cases.
    private val nodes=listOf(Node("w1",Point(-300.0,-20.0),"W1"),Node("w2",Point(300.0,-20.0),"W2"),Node("u",Point(300.0,-300.0),"U"))
    private val edges=listOf(Edge("w1","w2",600.0),Edge("w2","u",280.0))
    private val campus=Campus("v","test",nodes,edges,emptyList())
    /** A shared line from [x],[y] 200 m to the north, as a coordinate route gives it: its points are not map nodes. */
    private fun shared(x: Double=0.0, y: Double=0.0)=Route(listOf(Node("shared-0",Point(x,y),"공유 경로"),Node("shared-1",Point(x,y+200.0),"공유 경로")),200.0,RouteOrigin.SHARED)
    private fun onRoute(position: Point)=decideSharedStart(campus,shared(),position) as SharedStart.OnRoute
    private fun approach(campus: Campus, position: Point, route: Route=shared())=decideSharedStart(campus,route,position) as SharedStart.Approach
    private fun straight(campus: Campus, position: Point, route: Route=shared())=decideSharedStart(campus,route,position) as SharedStart.StraightLine
    private fun assertNear(expected: Point, actual: Point)=assertEquals("$expected but was $actual",0.0,expected.distance(actual),1e-6)
    private fun assertLine(expected: List<Point>, route: Route) {
        assertEquals(expected.size,route.nodes.size)
        expected.zip(route.nodes).forEach { (point,node) -> assertNear(point,node.position) }
    }

    @Test fun atTheStartGuidanceBeginsFromTheBeginning() {
        assertEquals(SharedStart.OnRoute(0.0,false),onRoute(Point(0.0,0.0)))
    }
    @Test fun behindOrBesideTheStartIsNotMidEntry() {
        assertEquals(SharedStart.OnRoute(0.0,false),onRoute(Point(0.0,-25.0)))
        assertEquals(SharedStart.OnRoute(0.0,false),onRoute(Point(12.0,0.0)))
    }
    @Test fun onTheLinePartWayIsMidEntryFromTheClosestPoint() {
        val entry=onRoute(Point(8.0,120.0))
        assertEquals(120.0,entry.alongMetres,.001); assertTrue(entry.midEntry)
        assertTrue(onRoute(Point(0.0,1.0)).midEntry)
    }
    @Test fun thirtyMetresFromTheLineIsStillOnItAndBeyondIsNot() {
        assertTrue(decideSharedStart(campus,shared(),Point(30.0,100.0)) is SharedStart.OnRoute)
        assertFalse(decideSharedStart(campus,shared(),Point(30.01,100.0)) is SharedStart.OnRoute)
    }

    @Test fun farFromTheStartApproachesTheWalkwayPointClosestToIt() {
        // No map node is within 30 m of the start; only the middle of w1-w2 passes 20 m from it.
        val result=approach(campus,Point(300.0,-250.0))
        assertNear(Point(0.0,-20.0),result.target)
        assertNull(campus.byId[result.targetNodeId])
        assertEquals(230.0+300.0,result.departure.distanceMetres,.001)
        assertEquals(RouteOrigin.LOCAL,result.departure.route.origin)
        assertLine(listOf(Point(300.0,-250.0),Point(300.0,-20.0),Point(0.0,-20.0)),result.departure.route)
    }
    @Test fun approachStartsAtTheCurrentPositionEvenFarFromAnyWalkway() {
        val result=approach(campus,Point(100.0,-120.0))
        assertLine(listOf(Point(100.0,-120.0),Point(100.0,-20.0),Point(0.0,-20.0)),result.departure.route)
        assertEquals(100.0,result.departure.approachMetres,.001); assertEquals(200.0,result.departure.distanceMetres,.001)
    }
    @Test fun approachCanBeRecalculatedOnTheReturnedMap() {
        val result=approach(campus,Point(300.0,-250.0))
        val again=planFromPosition(result.campus,Point(-200.0,-25.0),result.targetNodeId) as DepartureResult.Found
        assertNear(result.target,again.route.nodes.last().position)
        assertEquals(5.0+200.0,again.distanceMetres,.001)
        // The original map is untouched.
        assertEquals(3,campus.nodes.size); assertEquals(2,campus.edges.size)
    }
    @Test fun walkwayEndNearTheStartIsUsedAsItIsWithoutATemporaryNode() {
        val result=approach(campus,Point(300.0,-250.0),shared(-300.0,-10.0))
        assertEquals("w1",result.targetNodeId); assertSame(campus,result.campus)
        assertEquals(230.0+600.0,result.departure.distanceMetres,.001)
    }
    @Test fun oneWayWalkwayIsOnlyApproachedInItsDirection() {
        // w1 -> w2 only: from the east the target cannot be reached, from the west it can.
        val oneWay=campus.copy(edges=listOf(Edge("w1","w2",600.0,directed=true),Edge("w2","u",280.0)))
        val blocked=straight(oneWay,Point(300.0,-250.0))
        assertTrue(blocked.walkwayNearStart)
        assertEquals(hypot(300.0,250.0),blocked.distanceMetres,.001); assertEquals(atan2(-300.0,250.0),blocked.bearingRadians,1e-9)
        assertEquals(5.0+200.0,approach(oneWay,Point(-200.0,-25.0)).departure.distanceMetres,.001)
    }
    @Test fun disconnectedWalkwayNextToTheStartIsSkippedForAConnectedOne() {
        // i1-i2 is 5 m from the start but joined to nothing else.
        val island=campus.copy(nodes=nodes+Node("i1",Point(-5.0,5.0),"I1")+Node("i2",Point(5.0,5.0),"I2"),edges=edges+Edge("i1","i2",10.0))
        assertNear(Point(0.0,-20.0),approach(island,Point(300.0,-250.0)).target)
    }

    @Test fun noWalkwayWithinThirtyMetresOfTheStartGivesDistanceAndDirection() {
        val result=straight(campus,Point(300.0,-250.0),shared(0.0,10.01))
        assertFalse(result.walkwayNearStart)
        assertEquals(hypot(300.0,260.01),result.distanceMetres,.001)
        assertEquals(atan2(-300.0,260.01),result.bearingRadians,1e-9)
        // Exactly 30 m still counts as within reach.
        assertTrue(decideSharedStart(campus,shared(0.0,10.0),Point(300.0,-250.0)) is SharedStart.Approach)
    }
    @Test fun walkwayNearTheStartButNoPathToItGivesDistanceAndDirection() {
        val cut=campus.copy(nodes=nodes+Node("i1",Point(-5.0,5.0),"I1")+Node("i2",Point(5.0,5.0),"I2"),edges=listOf(Edge("w2","u",280.0),Edge("i1","i2",10.0)))
        val result=straight(cut,Point(300.0,-250.0))
        assertTrue(result.walkwayNearStart)
        assertEquals(hypot(300.0,250.0),result.distanceMetres,.001)
    }
    @Test fun bearingIsZeroToTheNorthAndPositiveToTheEast() {
        val empty=campus.copy(edges=listOf(Edge("w2","u",280.0)))
        assertEquals(0.0,straight(empty,Point(0.0,-100.0)).bearingRadians,1e-9)
        assertEquals(PI/2,straight(empty,Point(-100.0,0.0)).bearingRadians,1e-9)
        assertEquals(-PI/2,straight(empty,Point(250.0,0.0)).bearingRadians,1e-9)
        assertEquals(PI,Math.abs(straight(empty,Point(40.0,300.0),shared(40.0,0.0)).bearingRadians),1e-9)
    }
}
