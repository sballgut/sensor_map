package kr.ac.campusroute.sharing

import com.google.gson.*
import kr.ac.campusroute.data.repository.parseJsonObject
import kr.ac.campusroute.domain.model.*
import kr.ac.campusroute.location.*
import kr.ac.campusroute.routing.boundaryDistance
import kotlin.math.abs

data class GeoPoint(val latitude: Double, val longitude: Double)
data class RouteListing(val id: String, val title: String, val kind: String, val destinationId: String,
    val mapVersion: String?, val startLabel: String, val start: GeoPoint, val length: Double)
data class RouteCatalog(val routes: List<RouteListing>, val withdrawn: Set<String>)

object ServerRouteCodec {
    fun objectFrom(text: String): JsonObject {
        require(text.toByteArray().size <= 4_000_000) { "서버 응답이 너무 큽니다." }
        return parseJsonObject(text.toByteArray())
    }
    // Every refusal carries a reason the user can read; the screens show the message as it is.
    private fun invalid(reason: String): Nothing = throw IllegalArgumentException(reason)
    private fun read(text: String): JsonObject =
        try { objectFrom(text) } catch(_: JsonParseException) { invalid("서버 응답이 올바른 JSON 형식이 아닙니다.") }
    private fun JsonObject.word(key: String, label: String, max: Int=100): String {
        val v=get(key) as? JsonPrimitive
        if(v==null || !v.isString) invalid("$label($key)이 없거나 글자가 아닙니다.")
        if(v.asString.isBlank() || v.asString.length>max) invalid("$label($key)은 비어 있지 않은 ${max}자 이하여야 합니다.")
        return v.asString
    }
    /** Null when the field is absent or JSON null. */
    private fun JsonObject.optionalWord(key: String, label: String): String? {
        val v=get(key)
        if(v==null || v.isJsonNull) return null
        return (v as? JsonPrimitive)?.asString ?: invalid("$label($key) 형식이 올바르지 않습니다.")
    }
    private fun JsonObject.list(key: String, label: String): JsonArray = get(key) as? JsonArray ?: invalid("$label($key)이 없거나 목록이 아닙니다.")
    private fun JsonObject.kind(): String = word("kind","경로 종류").also {
        if(it!="graph" && it!="polyline") invalid("지원하지 않는 경로 종류입니다: $it")
    }
    private fun JsonObject.length(): Double {
        val v=(get("length_m") as? JsonPrimitive)?.takeIf { it.isNumber }?.asDouble
        if(v==null || !v.isFinite() || v<0) invalid("경로 길이(length_m)는 0 이상의 수여야 합니다.")
        return v
    }
    private fun point(v: JsonElement?, label: String): GeoPoint {
        val a=(v as? JsonArray)?.takeIf { it.size()==2 && it.all { n -> n is JsonPrimitive && n.isNumber } }
            ?: invalid("$label 좌표는 [위도, 경도] 두 숫자여야 합니다.")
        val p=GeoPoint(a[0].asDouble,a[1].asDouble)
        if(p.latitude !in -90.0..90.0 || p.longitude !in -180.0..180.0) invalid("$label 좌표의 위도·경도가 범위를 벗어났습니다.")
        return p
    }
    fun catalog(text: String): RouteCatalog {
        val o=read(text); val list=o.list("routes","공개 경로 목록")
        if(list.size()>5000) invalid("서버 목록이 너무 큽니다. 최대 5,000개입니다.")
        val rows=list.map { e -> val r=e as? JsonObject ?: invalid("서버 목록의 경로 항목 형식이 올바르지 않습니다.")
            RouteListing(r.word("route_id","경로 ID"),r.word("title","경로 이름"),r.kind(),r.word("destination_id","목적지 ID",256),
                r.optionalWord("map_version","지도 버전"),r.word("start_label","출발 위치 설명"),point(r["start"],"시작점(start)"),r.length())
        }
        if(rows.map { it.id }.distinct().size!=rows.size) invalid("서버 목록에 같은 경로 ID가 여러 번 있습니다.")
        val withdrawn=o.list("withdrawn_route_ids","철회 목록").map { (it as? JsonPrimitive)?.asString ?: invalid("철회 목록(withdrawn_route_ids) 형식이 올바르지 않습니다.") }.toSet()
        if(withdrawn.any { id -> rows.any { it.id==id } }) invalid("서버 목록에 철회된 경로가 공개 경로로 함께 들어 있습니다.")
        return RouteCatalog(rows,withdrawn)
    }
    /** The check before saving. Throws IllegalArgumentException with the reason when the route must not be saved. */
    fun detail(text: String, campus: Campus): SharedRoute {
        val o=read(text)
        val version=o.get("schema_version") as? JsonPrimitive
        if(version==null || !version.isNumber || version.asDouble!=1.0) invalid("지원하지 않는 경로 형식입니다. schema_version은 1이어야 합니다.")
        val kind=o.kind()
        val nodes=if(kind=="graph") {
            if(o.has("polyline")) invalid("지도 위 경로(graph)에 좌표선(polyline)이 함께 들어 있습니다.")
            o.list("node_ids","지점 목록").map { (it as? JsonPrimitive)?.asString ?: invalid("지점 목록(node_ids)의 항목 형식이 올바르지 않습니다.") }
        } else emptyList()
        val line=if(kind=="polyline") {
            if(o.has("node_ids")) invalid("샛길 포함 경로(polyline)에 지점 목록(node_ids)이 함께 들어 있습니다.")
            o.list("polyline","좌표선").map { point(it,"좌표선(polyline)") }
        } else emptyList()
        if(kind=="polyline" && line.size !in 2..5000) invalid("좌표선(polyline)의 좌표는 2~5,000개여야 합니다.")
        val route=SharedRoute(o.word("route_id","경로 ID"),o.word("title","경로 이름"),o.word("destination_id","목적지 ID",256),
            o.optionalWord("map_version","지도 버전") ?: "",nodes,line,o.word("start_label","출발 위치 설명"),o.optionalWord("note","메모") ?: "")
        if(route.note.length>2000) invalid("메모(note)는 2,000자 이하여야 합니다.")
        // The server sends no map version for a coordinate route; one that claims a version is not what it says it is.
        if(kind=="polyline" && o.has("map_version") && !o["map_version"].isJsonNull) invalid("샛길 포함 경로(polyline)에는 지도 버전(map_version)이 없어야 합니다.")
        val resolved=route.resolve(campus)
        val start=point(o["start"],"시작점(start)"); val end=point(o["end"],"끝점(end)")
        fun local(p: GeoPoint)=projectWgs84(p.latitude,p.longitude,campus.originLatitude,campus.originLongitude)
        require(local(start).distance(resolved.nodes.first().position)<1 && local(end).distance(resolved.nodes.last().position)<1) { "시작점·끝점이 경로와 다릅니다." }
        val length=o.length()
        require(abs(length-resolved.totalDistance)<=maxOf(2.0,resolved.totalDistance*.01)) { "경로 길이가 맞지 않습니다." }
        return route
    }
}

/** Split at every boundary crossing, including concave notches; endpoints alone are insufficient. */
fun segmentWithinCampus(a: Point, b: Point, polygon: List<Point>): Boolean {
    if(polygon.size<3) return false
    fun inside(p: Point)=containsPoint(p,polygon) || boundaryDistance(p,polygon)<1e-5
    if(!inside(a) || !inside(b)) return false
    val dx=b.x-a.x; val dy=b.y-a.y
    if(dx==0.0 && dy==0.0) return true
    fun cross(x: Double,y: Double,u: Double,v: Double)=x*v-y*u
    val cuts=mutableListOf(0.0,1.0)
    polygon.indices.forEach { i ->
        val p=polygon[i]; val q=polygon[(i+1)%polygon.size]; val ex=q.x-p.x; val ey=q.y-p.y
        val denom=cross(dx,dy,ex,ey)
        if(abs(denom)>1e-10) {
            val t=cross(p.x-a.x,p.y-a.y,ex,ey)/denom
            val u=cross(p.x-a.x,p.y-a.y,dx,dy)/denom
            if(t in 0.0..1.0 && u in 0.0..1.0) cuts.add(t)
        } else if(abs(cross(dx,dy,p.x-a.x,p.y-a.y))<1e-8) {
            listOf(p,q).forEach { r -> val t=if(abs(dx)>=abs(dy)) (r.x-a.x)/dx else (r.y-a.y)/dy
                if(t in 0.0..1.0) cuts.add(t) }
        }
    }
    return cuts.sorted().zipWithNext().all { (l,r) -> inside(a.interpolate(b,(l+r)/2)) }
}
