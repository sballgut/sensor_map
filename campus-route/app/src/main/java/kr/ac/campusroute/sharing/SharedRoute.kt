package kr.ac.campusroute.sharing

import kr.ac.campusroute.domain.model.*
import kr.ac.campusroute.routing.GuidanceCriteria

data class SharedRoute(val id: String, val title: String, val destinationId: String, val mapVersion: String, val nodeIds: List<String>, val polyline: List<GeoPoint> = emptyList(), val startLabel: String = "", val note: String = "")

/**
 * Received IDs must resolve to this map and traverse existing allowed edges in order.
 * [requireMapVersion] is true for the check before saving. A route already stored is checked without it, so that
 * after a map change it stays usable when its nodes still exist and are joined in order.
 */
fun SharedRoute.resolve(campus: Campus, requireMapVersion: Boolean = true): Route {
    require(id.isNotBlank() && id.length<=100 && title.isNotBlank() && title.length<=100) { "경로 이름 또는 ID가 올바르지 않습니다." }
    if(polyline.isNotEmpty()) {
        require(nodeIds.isEmpty() && polyline.size in 2..5000) { "좌표선 형식이 올바르지 않습니다." }
        val destination=campus.destinations.firstOrNull { it.id==destinationId }
        require(destination!=null) { "지도에 없는 목적지입니다." }
        val nodes=polyline.mapIndexed { i,p -> Node("shared-$i",kr.ac.campusroute.location.projectWgs84(p.latitude,p.longitude,campus.originLatitude,campus.originLongitude),"공유 경로",p.latitude,p.longitude) }
        require(nodes.zipWithNext().all { (a,b) -> segmentWithinCampus(a.position,b.position,campus.boundary) }) { "공유 경로가 캠퍼스 경계를 벗어납니다." }
        require(nodes.last().position.distance(campus.byId.getValue(destination.nodeId).position)<=GuidanceCriteria.SHARED_POLYLINE_END_TO_DESTINATION_METRES) {
            "경로 끝점이 목적지에서 ${GuidanceCriteria.SHARED_POLYLINE_END_TO_DESTINATION_METRES.toInt()}m를 넘습니다."
        }
        val length=nodes.zipWithNext().sumOf { (a,b) -> a.position.distance(b.position) }
        require(length>0) { "이동 거리가 없는 경로입니다." }
        return Route(nodes,length,RouteOrigin.SHARED)
    }
    require(!requireMapVersion || mapVersion==campus.version) { "지도 버전이 다릅니다. 지도 묶음을 업데이트한 뒤 다시 받으세요." }
    require(nodeIds.size in 2..5000) { "경로 지점은 2~5000개여야 합니다." }
    val destination=campus.destinations.firstOrNull { it.id==destinationId }
    require(destination!=null) { "지도에 없는 목적지입니다." }
    require(nodeIds.last()==destination.nodeId) { "경로의 마지막 지점이 목적지의 지점이 아닙니다." }
    val nodes=nodeIds.map { requireNotNull(campus.byId[it]) { "지도에 없는 경로 지점입니다." } }
    var distance=0.0
    nodeIds.zipWithNext().forEach { (a,b) ->
        val edge=campus.edges.filter { it.accessible && (it.from==a && it.to==b || !it.directed && it.from==b && it.to==a) }.minByOrNull { it.distance }
        require(edge!=null) { "연결되지 않았거나 통행할 수 없는 경로입니다." }
        distance+=edge.distance
    }
    return Route(nodes,distance,RouteOrigin.SHARED)
}
