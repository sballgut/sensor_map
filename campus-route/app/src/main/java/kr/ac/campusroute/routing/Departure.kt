package kr.ac.campusroute.routing

import kr.ac.campusroute.domain.model.*

sealed interface DepartureResult {
    data class Found(val route: Route) : DepartureResult {
        val distanceMetres: Double get() = route.totalDistance
    }
    /** Straight line to the closest walkable point. Bearing in radians: 0 = north, positive = east. */
    data class OffWalkway(val nearest: Point, val distanceMetres: Double, val bearingRadians: Double) : DepartureResult
    data object NoConnectedPath : DepartureResult
    data class InsideBuilding(val building: Building) : DepartureResult
}

data class NearestWalkway(val edge: Edge, val point: Point, val fraction: Double, val distanceMetres: Double)

/** Null only when the map has no accessible edge at all. */
fun nearestWalkway(campus: Campus, position: Point): NearestWalkway? =
    campus.edges.filter { it.accessible }.map { edge ->
        val (point,t)=projectSegment(position,campus.byId.getValue(edge.from).position,campus.byId.getValue(edge.to).position)
        NearestWalkway(edge,point,t,point.distance(position))
    }.minByOrNull { it.distanceMetres }

/**
 * Start on the nearest accessible edge, preserving its direction and cost. No invented connector.
 * [destination] is a node ID. Only the nearest edge is tried, even if it is disconnected.
 */
fun planFromPosition(campus: Campus, position: Point, destination: String, planner: RoutePlanner=AStar()): DepartureResult {
    campus.buildings.firstOrNull { footprintContains(position,it.footprint) }?.let { return DepartureResult.InsideBuilding(it) }
    val nearest=nearestWalkway(campus,position) ?: return DepartureResult.NoConnectedPath
    if(nearest.distanceMetres>GuidanceCriteria.MAX_START_DISTANCE_METRES)
        return DepartureResult.OffWalkway(nearest.point,nearest.distanceMetres,bearing(position,nearest.point))
    val edge=nearest.edge; val t=nearest.fraction
    if(t<.000001) return planFromNode(campus,edge.from,destination,planner)
    if(t>.999999) return planFromNode(campus,edge.to,destination,planner)
    val start=Node("__live_start__",nearest.point,"현재 위치 인근 보행로")
    val additions=buildList {
        add(Edge(start.id,edge.to,edge.distance*(1-t),directed=true))
        if(!edge.directed) add(Edge(start.id,edge.from,edge.distance*t,directed=true))
    }
    val graph=campus.copy(nodes=campus.nodes+start,edges=campus.edges+additions)
    return planFromNode(graph,start.id,destination,planner)
}

/** Departure from a map node the user picked. Unknown node IDs count as not connected. */
fun planFromNode(campus: Campus, start: String, destination: String, planner: RoutePlanner=AStar()): DepartureResult =
    planner.find(campus,start,destination)?.let { DepartureResult.Found(it) } ?: DepartureResult.NoConnectedPath
