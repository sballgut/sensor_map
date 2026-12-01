package kr.ac.campusroute.sharing

import kr.ac.campusroute.domain.model.Campus
import kr.ac.campusroute.domain.model.Node
import kr.ac.campusroute.domain.model.Point
import kr.ac.campusroute.domain.model.Route
import kr.ac.campusroute.routing.AStar
import kr.ac.campusroute.routing.DepartureResult
import kr.ac.campusroute.routing.GuidanceCriteria
import kr.ac.campusroute.routing.NearestWalkway
import kr.ac.campusroute.routing.RoutePlanner
import kr.ac.campusroute.routing.approachCandidates
import kr.ac.campusroute.routing.bearing
import kr.ac.campusroute.routing.matchRoute
import kr.ac.campusroute.routing.planFromPosition

/** How guidance on a shared route begins from the current position. */
sealed interface SharedStart {
    /**
     * The position is within reach of the line: guidance starts at the closest point on it, [alongMetres] from
     * the start. [midEntry] means that point is not the start, so only the rest of the route is guided.
     */
    data class OnRoute(val alongMetres: Double, val midEntry: Boolean) : SharedStart

    /**
     * Too far from the line: [departure] is a basic route to [target], the point on a walkway closest to the
     * shared start. Recalculate it on [campus] towards [targetNodeId]; [campus] is the map with [target] added
     * when it lies part-way along a walkway.
     */
    data class Approach(val departure: DepartureResult.Found, val campus: Campus, val targetNodeId: String, val target: Point) : SharedStart

    /**
     * No approach can be planned: only the straight line to the shared start is known. Bearing in radians,
     * 0 = north, positive = east. [walkwayNearStart] is false when no walkway comes within reach of the start,
     * true when one does but no path leads to it.
     */
    data class StraightLine(val distanceMetres: Double, val bearingRadians: Double, val walkwayNearStart: Boolean) : SharedStart
}

/** True when the closest point on a shared line, [alongMetres] from its start, is not the start itself. */
fun isMidEntry(alongMetres: Double): Boolean = alongMetres>0.0

/**
 * Decides between starting on the line, approaching the start first, or showing only distance and direction.
 * [route] is the resolved shared route and [position] the valid current position, both in map metres.
 * The shared line itself is never recalculated here.
 */
fun decideSharedStart(campus: Campus, route: Route, position: Point, planner: RoutePlanner = AStar()): SharedStart {
    val match=matchRoute(route,position)
    if(match.offset<=GuidanceCriteria.SHARED_ENTRY_MAX_OFFSET_METRES) return SharedStart.OnRoute(match.along,isMidEntry(match.along))
    val start=route.nodes.first().position
    val walkways=approachCandidates(campus,start).map { it.walkway }
        .filter { it.distanceMetres<=GuidanceCriteria.SHARED_START_TO_WALKWAY_METRES }
    for(walkway in walkways) {
        val (graph,targetId)=withTarget(campus,walkway)
        val found=planFromPosition(graph,position,targetId,planner) as? DepartureResult.Found ?: continue
        return SharedStart.Approach(found,graph,targetId,graph.byId.getValue(targetId).position)
    }
    return SharedStart.StraightLine(position.distance(start),bearing(position,start),walkways.isNotEmpty())
}

private const val APPROACH_TARGET="__shared_approach_target__"

/**
 * The departure calculation ends at a node, so a target part-way along a walkway becomes a temporary node that
 * splits that walkway in two. Direction, accessibility and cost per metre of the walkway are kept.
 */
private fun withTarget(campus: Campus, walkway: NearestWalkway): Pair<Campus,String> {
    val edge=walkway.edge; val t=walkway.fraction
    if(t<.000001) return campus to edge.from
    if(t>.999999) return campus to edge.to
    val node=Node(APPROACH_TARGET,walkway.point,"공유 경로 시작점 인근 보행로")
    val halves=listOf(edge.copy(to=node.id,distance=edge.distance*t),edge.copy(from=node.id,distance=edge.distance*(1-t)))
    return campus.copy(nodes=campus.nodes+node,edges=campus.edges.filterNot { it===edge }+halves) to node.id
}
