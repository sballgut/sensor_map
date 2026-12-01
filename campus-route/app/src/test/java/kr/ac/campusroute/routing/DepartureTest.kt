package kr.ac.campusroute.routing

import kr.ac.campusroute.domain.model.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.PI

class DepartureTest {
    // a-b-c is a straight street; a-d-c is a longer detour; x-y is a separate street.
    private val nodes=listOf(
        Node("a",Point(0.0,0.0),"A"),Node("b",Point(100.0,0.0),"B"),Node("c",Point(200.0,0.0),"C"),
        Node("d",Point(100.0,150.0),"D"),Node("x",Point(0.0,-200.0),"X"),Node("y",Point(100.0,-200.0),"Y"))
    private val edges=listOf(Edge("a","b",100.0),Edge("b","c",100.0),Edge("a","d",190.0),Edge("d","c",190.0),Edge("x","y",100.0))
    private fun campus(edges: List<Edge> = this.edges, buildings: List<Building> = emptyList())=Campus("v","test",nodes,edges,buildings)
    private fun found(result: DepartureResult)=result as DepartureResult.Found
    private fun off(result: DepartureResult)=result as DepartureResult.OffWalkway

    @Test fun knownPairsHaveShortestDistance() {
        val expected=mapOf(("a" to "c") to 200.0,("d" to "b") to 290.0,("c" to "a") to 200.0,("x" to "y") to 100.0,("a" to "a") to 0.0)
        expected.forEach { (pair,metres) -> assertEquals(pair.toString(),metres,found(planFromNode(campus(),pair.first,pair.second)).distanceMetres,.001) }
        assertEquals(listOf("a","b","c"),found(planFromNode(campus(),"a","c")).route.nodes.map { it.id })
    }
    @Test fun startsPartWayAlongNearestEdge() {
        val result=found(planFromPosition(campus(),Point(60.0,-5.0),"c"))
        assertEquals(Point(60.0,0.0),result.route.nodes.first().position)
        assertEquals(140.0,result.distanceMetres,.001)
    }
    @Test fun fiftyMetresAwayReportsNearestPointDistanceAndDirection() {
        val result=off(planFromPosition(campus(),Point(60.0,-50.0),"c"))
        assertEquals(Point(60.0,0.0),result.nearest)
        assertEquals(50.0,result.distanceMetres,.001)
        assertEquals(0.0,result.bearingRadians,.001)
    }
    @Test fun directionPointsEastAndWestTowardWalkwayEnds() {
        assertEquals(PI/2,off(planFromPosition(campus(),Point(-50.0,0.0),"c")).bearingRadians,.001)
        val east=off(planFromPosition(campus(),Point(250.0,0.0),"a"))
        assertEquals(-PI/2,east.bearingRadians,.001); assertEquals(Point(200.0,0.0),east.nearest)
    }
    @Test fun thirtyMetresIsStillAllowedAndBeyondIsNot() {
        assertTrue(planFromPosition(campus(),Point(60.0,-30.0),"c") is DepartureResult.Found)
        assertTrue(planFromPosition(campus(),Point(60.0,-30.01),"c") is DepartureResult.OffWalkway)
    }
    @Test fun disconnectedDestinationIsDistinctFromOffWalkway() {
        assertEquals(DepartureResult.NoConnectedPath,planFromPosition(campus(),Point(60.0,5.0),"x"))
        assertEquals(DepartureResult.NoConnectedPath,planFromNode(campus(),"a","x"))
    }
    @Test fun onlyNearestEdgeIsTriedEvenWhenDisconnected() {
        val moved=nodes.map { when(it.id) { "x" -> it.copy(position=Point(0.0,-20.0)); "y" -> it.copy(position=Point(100.0,-20.0)); else -> it } }
        val near=campus().copy(nodes=moved)
        assertEquals(DepartureResult.NoConnectedPath,planFromPosition(near,Point(60.0,-15.0),"c"))
        assertTrue(planFromPosition(near,Point(60.0,-5.0),"c") is DepartureResult.Found)
    }
    @Test fun oneWayEdgeCannotBeWalkedBackwards() {
        val oneWay=campus(listOf(Edge("a","b",100.0,directed=true)))
        assertEquals(DepartureResult.NoConnectedPath,planFromPosition(oneWay,Point(60.0,0.0),"a"))
        assertEquals(40.0,found(planFromPosition(oneWay,Point(60.0,0.0),"b")).distanceMetres,.001)
        assertEquals(DepartureResult.NoConnectedPath,planFromNode(oneWay,"b","a"))
    }
    @Test fun blockedEdgeIsNotAWalkway() {
        val blocked=campus(listOf(Edge("a","b",100.0,accessible=false),Edge("x","y",100.0)))
        assertEquals(200.0,off(planFromPosition(blocked,Point(60.0,0.0),"y")).distanceMetres,.001)
        assertNull(nearestWalkway(campus(listOf(Edge("a","b",100.0,accessible=false))),Point(60.0,0.0)))
        assertEquals(DepartureResult.NoConnectedPath,planFromPosition(campus(emptyList()),Point(60.0,0.0),"c"))
    }
    @Test fun insideBuildingPlansFromWalkwayWithoutInventingIndoorConnector() {
        fun square(x: Double,y: Double)=Building("B",Point(x,y),20.0,20.0,10.0,listOf(Point(x-10,y-10),Point(x+10,y-10),Point(x+10,y+10),Point(x-10,y+10)),"b1")
        for(position in listOf(Point(60.0,15.0),Point(60.0,-90.0))) {
            val building=square(position.x,position.y)
            val result=found(planFromPosition(campus(buildings=listOf(building)),position,"c"))
            assertEquals(Point(60.0,0.0),result.route.nodes.first().position)
        }
    }
    @Test fun unknownNodesAreNotConnected() {
        assertEquals(DepartureResult.NoConnectedPath,planFromNode(campus(),"missing","c"))
        assertEquals(DepartureResult.NoConnectedPath,planFromNode(campus(),"a","missing"))
    }
}
