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
    private fun JsonObject.word(key: String, max: Int=100): String {
        val v=get(key); require(v?.isJsonPrimitive==true && v.asJsonPrimitive.isString) { "$key 형식 오류" }
        return v.asString.also { require(it.isNotBlank() && it.length<=max) { "$key 길이 오류" } }
    }
    private fun point(v: JsonElement): GeoPoint {
        require(v.isJsonArray && v.asJsonArray.size()==2)
        val a=v.asJsonArray
        require(a.all { it.isJsonPrimitive && it.asJsonPrimitive.isNumber })
        return GeoPoint(a[0].asDouble,a[1].asDouble).also { require(it.latitude in -90.0..90.0 && it.longitude in -180.0..180.0) }
    }
    fun catalog(text: String): RouteCatalog {
        val o=objectFrom(text); val list=o.getAsJsonArray("routes"); require(list.size()<=5000)
        val rows=list.map { e -> val r=e.asJsonObject
            val kind=r.word("kind"); require(kind in listOf("graph","polyline"))
            val length=r["length_m"].asDouble; require(length.isFinite() && length>=0)
            RouteListing(r.word("route_id"),r.word("title"),kind,r.word("destination_id",256),
                r["map_version"]?.takeUnless { it.isJsonNull }?.asString,r.word("start_label"),point(r["start"]),length)
        }
        require(rows.map { it.id }.distinct().size==rows.size)
        val withdrawn=o.getAsJsonArray("withdrawn_route_ids").map { it.asString }.toSet()
        require(withdrawn.none { id -> rows.any { it.id==id } })
        return RouteCatalog(rows,withdrawn)
    }
    fun detail(text: String, campus: Campus): SharedRoute {
        val o=objectFrom(text); require(o["schema_version"].asInt==1)
        val kind=o.word("kind"); require(kind in listOf("graph","polyline"))
        val nodes=if(kind=="graph") { require(!o.has("polyline")); o.getAsJsonArray("node_ids").map { it.asString } } else emptyList()
        val line=if(kind=="polyline") { require(!o.has("node_ids")); o.getAsJsonArray("polyline").map(::point) } else emptyList()
        val route=SharedRoute(o.word("route_id"),o.word("title"),o.word("destination_id",256),
            o["map_version"]?.takeUnless { it.isJsonNull }?.asString ?: "",nodes,line,o.word("start_label"),o["note"]?.asString ?: "")
        require(route.note.length<=2000)
        if(kind=="polyline") require(!o.has("map_version") || o["map_version"].isJsonNull)
        val resolved=route.resolve(campus)
        val start=point(o["start"]); val end=point(o["end"])
        fun local(p: GeoPoint)=projectWgs84(p.latitude,p.longitude,campus.originLatitude,campus.originLongitude)
        require(local(start).distance(resolved.nodes.first().position)<1 && local(end).distance(resolved.nodes.last().position)<1) { "시작점·끝점이 경로와 다릅니다." }
        val length=o["length_m"].asDouble
        require(length.isFinite() && length>=0 && abs(length-resolved.totalDistance)<=maxOf(2.0,resolved.totalDistance*.01)) { "경로 길이가 맞지 않습니다." }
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
