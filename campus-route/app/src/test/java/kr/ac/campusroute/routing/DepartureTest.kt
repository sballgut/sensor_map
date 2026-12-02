package kr.ac.campusroute.routing

import kr.ac.campusroute.domain.model.*
import org.junit.Assert.*
import org.junit.Test

class DepartureTest {
    // a-b-c is a straight street; a-d-c is a longer detour; x-y is a separate street.
    private val nodes=listOf(
        Node("a",Point(0.0,0.0),"A"),Node("b",Point(100.0,0.0),"B"),Node("c",Point(200.0,0.0),"C"),
        Node("d",Point(100.0,150.0),"D"),Node("x",Point(0.0,-200.0),"X"),Node("y",Point(100.0,-200.0),"Y"))
    private val edges=listOf(Edge("a","b",100.0),Edge("b","c",100.0),Edge("a","d",190.0),Edge("d","c",190.0),Edge("x","y",100.0))
    private fun campus(edges: List<Edge> = this.edges, buildings: List<Building> = emptyList())=Campus("v","test",nodes,edges,buildings)
    private fun found(result: DepartureResult)=result as DepartureResult.Found
    private fun box(minX: Double, minY: Double, maxX: Double, maxY: Double, id: String="b1")=
        Building(id,Point((minX+maxX)/2,(minY+maxY)/2),maxX-minX,maxY-minY,10.0,listOf(Point(minX,minY),Point(maxX,minY),Point(maxX,maxY),Point(minX,maxY)),id)

    @Test fun knownPairsHaveShortestDistance() {
        val expected=mapOf(("a" to "c") to 200.0,("d" to "b") to 290.0,("c" to "a") to 200.0,("x" to "y") to 100.0,("a" to "a") to 0.0)
        expected.forEach { (pair,metres) -> assertEquals(pair.toString(),metres,found(planFromNode(campus(),pair.first,pair.second)).distanceMetres,.001) }
        assertEquals(listOf("a","b","c"),found(planFromNode(campus(),"a","c")).route.nodes.map { it.id })
    }
    @Test fun startsAtCurrentPositionAndJoinsNearestEdgePartWay() {
        val result=found(planFromPosition(campus(),Point(60.0,-5.0),"c"))
        assertEquals(listOf(Point(60.0,-5.0),Point(60.0,0.0)),result.route.nodes.take(2).map { it.position })
        assertEquals(5.0,result.approachMetres,.001); assertEquals(145.0,result.distanceMetres,.001)
        assertFalse(result.approachCrossesBuilding)
    }
    @Test fun standingOnWalkwayAddsNoApproach() {
        val result=found(planFromPosition(campus(),Point(60.0,0.0),"c"))
        assertEquals(Point(60.0,0.0),result.route.nodes.first().position)
        assertEquals(0.0,result.approachMetres,0.0); assertEquals(140.0,result.distanceMetres,.001)
    }
    @Test fun fiftyMetresAwayStillPlansWithStraightApproach() {
        val result=found(planFromPosition(campus(),Point(60.0,-50.0),"c"))
        assertEquals(Point(60.0,-50.0),result.route.nodes.first().position); assertEquals(Point(60.0,0.0),result.route.nodes[1].position)
        assertEquals(50.0,result.approachMetres,.001); assertEquals(190.0,result.distanceMetres,.001)
    }
    @Test fun noDistanceLimit() {
        val result=found(planFromPosition(campus(),Point(250.0,0.0),"a"))
        assertEquals(50.0,result.approachMetres,.001); assertEquals(250.0,result.distanceMetres,.001)
        assertEquals("c",result.route.nodes[1].id)
    }
    @Test fun disconnectedDestinationHasNoPath() {
        assertEquals(DepartureResult.NoConnectedPath,planFromPosition(campus(),Point(60.0,5.0),"x"))
        assertEquals(DepartureResult.NoConnectedPath,planFromNode(campus(),"a","x"))
    }
    private fun nearDisconnected(y: Double)=campus().copy(nodes=nodes.map { when(it.id) { "x" -> it.copy(position=Point(0.0,y)); "y" -> it.copy(position=Point(100.0,y)); else -> it } })
    @Test fun disconnectedNearestWalkwayFallsBackToNextWithinSlack() {
        // x-y is 5 m away but not connected to c; a-b is 15 m away.
        val result=found(planFromPosition(nearDisconnected(-20.0),Point(60.0,-15.0),"c"))
        assertEquals(Point(60.0,0.0),result.route.nodes[1].position); assertEquals(155.0,result.distanceMetres,.001)
    }
    @Test fun walkwaysBeyondSlackAreNotTried() {
        // x-y is 5 m away, a-b 55 m: more than 30 m farther than the nearest.
        assertEquals(DepartureResult.NoConnectedPath,planFromPosition(nearDisconnected(-50.0),Point(60.0,-55.0),"c"))
    }
    @Test fun oneWayEdgeCannotBeWalkedBackwards() {
        val oneWay=campus(listOf(Edge("a","b",100.0,directed=true)))
        assertEquals(DepartureResult.NoConnectedPath,planFromPosition(oneWay,Point(60.0,0.0),"a"))
        assertEquals(40.0,found(planFromPosition(oneWay,Point(60.0,0.0),"b")).distanceMetres,.001)
        assertEquals(50.0,found(planFromPosition(oneWay,Point(60.0,10.0),"b")).distanceMetres,.001)
        assertEquals(DepartureResult.NoConnectedPath,planFromNode(oneWay,"b","a"))
    }
    @Test fun blockedEdgeIsNotAWalkway() {
        val blocked=campus(listOf(Edge("a","b",100.0,accessible=false),Edge("x","y",100.0)))
        val result=found(planFromPosition(blocked,Point(60.0,0.0),"y"))
        assertEquals(200.0,result.approachMetres,.001); assertEquals(240.0,result.distanceMetres,.001)
        assertNull(nearestWalkway(campus(listOf(Edge("a","b",100.0,accessible=false))),Point(60.0,0.0)))
        assertEquals(DepartureResult.NoConnectedPath,planFromPosition(campus(emptyList()),Point(60.0,0.0),"c"))
    }
    @Test fun insideBuildingIsNotBlockedAndStartsWithStraightApproach() {
        for(position in listOf(Point(60.0,15.0),Point(60.0,-90.0))) {
            val building=box(position.x-10,position.y-10,position.x+10,position.y+10)
            val result=found(planFromPosition(campus(buildings=listOf(building)),position,"c"))
            assertEquals(listOf(position,Point(60.0,0.0)),result.route.nodes.take(2).map { it.position })
            assertTrue(result.approachCrossesBuilding)
        }
    }

    // Two parallel streets joined at the east end: north p1-p2 (y=0), south q1-q2 (y=-70).
    private val parallel=Campus("v","parallel",listOf(Node("p1",Point(0.0,0.0),"P1"),Node("p2",Point(200.0,0.0),"P2"),
        Node("q1",Point(0.0,-70.0),"Q1"),Node("q2",Point(200.0,-70.0),"Q2")),
        listOf(Edge("p1","p2",200.0),Edge("q1","q2",200.0),Edge("p2","q2",70.0)),emptyList())
    private val wall=box(80.0,-20.0,120.0,-5.0)
    @Test fun approachAvoidsBuildingWhenAnotherWalkwayIsWithinSlack() {
        // North street is 30 m away behind a building; south street is 40 m away in the open.
        val result=found(planFromPosition(parallel.copy(buildings=listOf(wall)),Point(100.0,-30.0),"p1"))
        assertFalse(result.approachCrossesBuilding)
        assertEquals(Point(100.0,-70.0),result.route.nodes[1].position)
        assertEquals(40.0+100.0+70.0+200.0,result.distanceMetres,.001)
    }
    @Test fun onlyApproachThroughBuildingIsUsedAndFlagged() {
        val north=parallel.copy(edges=listOf(Edge("p1","p2",200.0)),buildings=listOf(wall))
        val result=found(planFromPosition(north,Point(100.0,-30.0),"p1"))
        assertTrue(result.approachCrossesBuilding)
        assertEquals(130.0,result.distanceMetres,.001)
    }
    @Test fun buildingBesideTheApproachIsNotCrossing() {
        val beside=parallel.copy(edges=listOf(Edge("p1","p2",200.0)),buildings=listOf(box(105.0,-20.0,140.0,-5.0)))
        assertFalse(found(planFromPosition(beside,Point(100.0,-30.0),"p1")).approachCrossesBuilding)
    }
    @Test fun unknownNodesAreNotConnected() {
        assertEquals(DepartureResult.NoConnectedPath,planFromNode(campus(),"missing","c"))
        assertEquals(DepartureResult.NoConnectedPath,planFromNode(campus(),"a","missing"))
    }
}
