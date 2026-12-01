package kr.ac.campusroute.routing

import kr.ac.campusroute.domain.model.*

sealed interface DepartureResult {
    /**
     * The route starts at the current position. Its first segment is a straight approach of [approachMetres]
     * to a walkway (0 when standing on one), which is not a mapped path. [approachCrossesBuilding] is true when
     * every usable approach passes through a building outline, so the straight line cannot be walked as drawn.
     */
    data class Found(val route: Route, val approachMetres: Double, val approachCrossesBuilding: Boolean = false) : DepartureResult {
        val distanceMetres: Double get() = route.totalDistance
    }
    data object NoConnectedPath : DepartureResult
    data class InsideBuilding(val building: Building) : DepartureResult
}

data class NearestWalkway(val edge: Edge, val point: Point, val fraction: Double, val distanceMetres: Double)
/** A walkway to join from the current position; [crossesBuilding] refers to the straight approach. */
data class WalkwayApproach(val walkway: NearestWalkway, val crossesBuilding: Boolean)

private const val LIVE_START="__live_start__"
private const val LIVE_ENTRY="__live_entry__"

private fun walkways(campus: Campus, position: Point): List<NearestWalkway> =
    campus.edges.filter { it.accessible }.map { edge ->
        val (point,t)=projectSegment(position,campus.byId.getValue(edge.from).position,campus.byId.getValue(edge.to).position)
        NearestWalkway(edge,point,t,point.distance(position))
    }.sortedBy { it.distanceMetres }

/** Null only when the map has no accessible edge at all. */
fun nearestWalkway(campus: Campus, position: Point): NearestWalkway? = walkways(campus,position).firstOrNull()

/**
 * Walkways in the order a departure tries them: within [GuidanceCriteria.APPROACH_SLACK_METRES] of the nearest one,
 * approaches that stay outside building outlines first, each group nearest first.
 */
fun approachCandidates(campus: Campus, position: Point): List<WalkwayApproach> {
    val all=walkways(campus,position)
    val nearest=all.firstOrNull() ?: return emptyList()
    val near=all.takeWhile { it.distanceMetres<=nearest.distanceMetres+GuidanceCriteria.APPROACH_SLACK_METRES }.map { walkway ->
        WalkwayApproach(walkway,walkway.distanceMetres>=GuidanceCriteria.ON_WALKWAY_METRES &&
            campus.buildings.any { segmentEntersFootprint(position,walkway.point,it.footprint) })
    }
    return (near.filterNot { it.crossesBuilding }+near.filter { it.crossesBuilding }).take(GuidanceCriteria.APPROACH_MAX_CANDIDATES)
}

/**
 * Route from the current position with no distance limit. A straight approach joins a walkway, then the walkway's
 * direction and cost are kept. The next candidate is tried only when a walkway does not reach [destination].
 * [destination] is a node ID.
 */
fun planFromPosition(campus: Campus, position: Point, destination: String, planner: RoutePlanner=AStar()): DepartureResult {
    campus.buildings.firstOrNull { footprintContains(position,it.footprint) }?.let { return DepartureResult.InsideBuilding(it) }
    for(candidate in approachCandidates(campus,position)) {
        val route=routeVia(campus,position,candidate.walkway,destination,planner) ?: continue
        val approach=if(candidate.walkway.distanceMetres<GuidanceCriteria.ON_WALKWAY_METRES) 0.0 else candidate.walkway.distanceMetres
        return DepartureResult.Found(route,approach,candidate.crossesBuilding)
    }
    return DepartureResult.NoConnectedPath
}

private fun routeVia(campus: Campus, position: Point, walkway: NearestWalkway, destination: String, planner: RoutePlanner): Route? {
    val edge=walkway.edge; val t=walkway.fraction
    val nodes=mutableListOf<Node>(); val edges=mutableListOf<Edge>()
    val entry=when {
        t<.000001 -> edge.from
        t>.999999 -> edge.to
        else -> LIVE_ENTRY.also {
            nodes+=Node(it,walkway.point,"현재 위치 인근 보행로")
            edges+=Edge(it,edge.to,edge.distance*(1-t),directed=true)
            if(!edge.directed) edges+=Edge(it,edge.from,edge.distance*t,directed=true)
        }
    }
    val start=if(walkway.distanceMetres<GuidanceCriteria.ON_WALKWAY_METRES) entry else LIVE_START.also {
        nodes+=Node(it,position,"현재 위치")
        edges+=Edge(it,entry,walkway.distanceMetres,directed=true)
    }
    val graph=if(nodes.isEmpty()) campus else campus.copy(nodes=campus.nodes+nodes,edges=campus.edges+edges)
    return planner.find(graph,start,destination)
}

/** Departure from a map node the user picked. Unknown node IDs count as not connected. */
fun planFromNode(campus: Campus, start: String, destination: String, planner: RoutePlanner=AStar()): DepartureResult =
    planner.find(campus,start,destination)?.let { DepartureResult.Found(it,0.0) } ?: DepartureResult.NoConnectedPath
