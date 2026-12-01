package kr.ac.campusroute.routing

import kr.ac.campusroute.domain.model.Campus
import kr.ac.campusroute.domain.model.Point
import kr.ac.campusroute.domain.model.Route

data class RouteMatch(val position: Point, val along: Double, val offset: Double)
fun projectSegment(point: Point, a: Point, b: Point): Pair<Point, Double> {
    val dx=b.x-a.x; val dy=b.y-a.y
    val denominator=dx*dx+dy*dy
    val t=if(denominator==0.0) 0.0 else (((point.x-a.x)*dx+(point.y-a.y)*dy)/denominator).coerceIn(0.0,1.0)
    return a.interpolate(b,t) to t
}
fun matchRoute(route: Route, position: Point): RouteMatch {
    var distance=0.0
    var best=RouteMatch(route.nodes.first().position,0.0,position.distance(route.nodes.first().position))
    route.nodes.zipWithNext().forEach { (a,b) ->
        val (point,t)=projectSegment(position,a.position,b.position)
        val offset=point.distance(position)
        if(offset<best.offset) best=RouteMatch(point,distance+a.position.distance(b.position)*t,offset)
        distance+=a.position.distance(b.position)
    }
    return best
}

/** Null hides why planning failed. Kept for existing callers and tests only. */
@Deprecated("Use planFromPosition, which reports why no route was found.", ReplaceWith("planFromPosition(campus, position, destination, planner)"))
fun routeFromPosition(campus: Campus, position: Point, destination: String, planner: RoutePlanner=AStar()): Route? =
    (planFromPosition(campus,position,destination,planner) as? DepartureResult.Found)?.route

/** Arrival requires proximity to the end AND progress near the end, on two distinct good fixes. */
class ArrivalTracker {
    private var lastTimestamp: Long?=null
    private var count=0
    fun update(route: Route, point: Point, match: RouteMatch, accuracy: Double, timestamp: Long): Boolean {
        if(timestamp==lastTimestamp) return count>=GuidanceCriteria.ARRIVAL_CONSECUTIVE_FIXES
        lastTimestamp=timestamp
        val close=accuracy<=GuidanceCriteria.ARRIVAL_MAX_ACCURACY_METRES &&
            point.distance(route.nodes.last().position)<=GuidanceCriteria.ARRIVAL_END_RADIUS_METRES &&
            route.geometricDistance-match.along<=GuidanceCriteria.ARRIVAL_MAX_REMAINING_METRES
        count=if(close) count+1 else 0
        return count>=GuidanceCriteria.ARRIVAL_CONSECUTIVE_FIXES
    }
    fun reset() { count=0; lastTimestamp=null }
}
