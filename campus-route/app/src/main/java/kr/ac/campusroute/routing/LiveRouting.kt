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
fun matchRoute(route: Route, position: Point): RouteMatch = matchLine(route.nodes.map { it.position },position)
/** Closest point on the whole line; on a tie the earlier part wins. */
fun matchLine(line: List<Point>, position: Point): RouteMatch {
    var distance=0.0
    var best=RouteMatch(line.first(),0.0,position.distance(line.first()))
    line.zipWithNext().forEach { (a,b) ->
        val (point,t)=projectSegment(position,a,b)
        val offset=point.distance(position)
        if(offset<best.offset) best=RouteMatch(point,distance+a.distance(b)*t,offset)
        distance+=a.distance(b)
    }
    return best
}

/** Resolve overlapping/crossing segments using the last progress, retaining the original point order. */
fun matchLineContinuously(line: List<Point>, position: Point, previousAlong: Double?): RouteMatch {
    if(previousAlong==null || line.size<2) return matchLine(line,position)
    var along=0.0
    val matches=line.zipWithNext().map { (a,b) ->
        val (point,t)=projectSegment(position,a,b)
        RouteMatch(point,along+a.distance(b)*t,point.distance(position)).also { along+=a.distance(b) }
    }
    val offset=matches.minOf { it.offset }
    return matches.filter { it.offset<=offset+0.0001 }.minWith(compareBy<RouteMatch> { kotlin.math.abs(it.along-previousAlong) }
        .thenBy { if(it.along<previousAlong) 1 else 0 })
}

/** Null hides why planning failed. Kept for existing callers and tests only. */
@Deprecated("Use planFromPosition, which reports why no route was found.", ReplaceWith("planFromPosition(campus, position, destination, planner)"))
fun routeFromPosition(campus: Campus, position: Point, destination: String, planner: RoutePlanner=AStar()): Route? =
    (planFromPosition(campus,position,destination,planner) as? DepartureResult.Found)?.route

/** Arrival requires proximity to the end AND progress near the end, on two distinct good fixes. */
class ArrivalTracker {
    private var lastTimestamp: Long?=null
    private var count=0
    fun update(route: Route, point: Point, match: RouteMatch, accuracy: Double, timestamp: Long): Boolean =
        update(route.nodes.last().position,route.geometricDistance,point,match,accuracy,timestamp)
    fun update(end: Point, length: Double, point: Point, match: RouteMatch, accuracy: Double, timestamp: Long): Boolean {
        if(timestamp==lastTimestamp) return count>=GuidanceCriteria.ARRIVAL_CONSECUTIVE_FIXES
        lastTimestamp=timestamp
        val close=accuracy<=GuidanceCriteria.ARRIVAL_MAX_ACCURACY_METRES &&
            point.distance(end)<=GuidanceCriteria.ARRIVAL_END_RADIUS_METRES &&
            length-match.along<=GuidanceCriteria.ARRIVAL_MAX_REMAINING_METRES
        count=if(close) count+1 else 0
        return count>=GuidanceCriteria.ARRIVAL_CONSECUTIVE_FIXES
    }
    fun reset() { count=0; lastTimestamp=null }
}
