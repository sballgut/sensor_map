package kr.ac.campusroute.sharing

import com.google.gson.JsonArray
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kr.ac.campusroute.data.repository.readSingleFileCampus
import kr.ac.campusroute.domain.model.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** The check before a route from the server is saved, and the reason given for each refusal. */
class ServerRouteCodecTest {
    private val origin=36.6285 to 127.4565
    private fun geo(x: Double, y: Double)=GeoPoint(origin.first+Math.toDegrees(y/6371008.8),origin.second+Math.toDegrees(x/(6371008.8*Math.cos(Math.toRadians(origin.first)))))
    private fun json(p: GeoPoint)=JsonArray().apply { add(p.latitude); add(p.longitude) }
    // The boundary has a notch from the north between x=40 and x=60, down to y=40.
    private val boundary=listOf(Point(-50.0,-50.0),Point(150.0,-50.0),Point(150.0,150.0),Point(60.0,150.0),Point(60.0,40.0),Point(40.0,40.0),Point(40.0,150.0),Point(-50.0,150.0))
    private fun node(id: String, x: Double, y: Double)=Node(id,Point(x,y),id,geo(x,y).latitude,geo(x,y).longitude)
    private val campus=Campus("v1","test",listOf(node("a",0.0,0.0),node("b",100.0,0.0),node("c",100.0,100.0)),
        listOf(Edge("a","b",100.0),Edge("b","c",100.0,directed=true)),emptyList(),boundary,destinations=listOf(Destination("dest","Goal","c")))

    private fun graph()=JsonObject().apply {
        addProperty("schema_version",1); addProperty("route_id","r-g"); addProperty("title","지도 위 길"); addProperty("kind","graph")
        addProperty("destination_id","dest"); addProperty("map_version","v1"); addProperty("start_label","A 앞"); addProperty("length_m",200.0)
        add("node_ids",JsonArray().apply { add("a"); add("b"); add("c") })
        add("start",json(geo(0.0,0.0))); add("end",json(geo(100.0,100.0))); addProperty("note","")
    }
    private fun line(vararg points: GeoPoint)=JsonArray().apply { points.forEach { add(json(it)) } }
    private fun polyline()=JsonObject().apply {
        addProperty("schema_version",1); addProperty("route_id","r-p"); addProperty("title","샛길"); addProperty("kind","polyline")
        addProperty("destination_id","dest"); add("map_version",JsonNull.INSTANCE); addProperty("start_label","B 앞"); addProperty("length_m",100.0)
        add("polyline",line(geo(100.0,0.0),geo(110.0,50.0),geo(100.0,100.0)))
        add("start",json(geo(100.0,0.0))); add("end",json(geo(100.0,100.0))); addProperty("note","계단 없음")
    }.also { it.addProperty("length_m",2*Math.hypot(10.0,50.0)) }
    private fun reason(body: JsonObject, campus: Campus=this.campus): String {
        val problem=runCatching { ServerRouteCodec.detail(body.toString(),campus) }.exceptionOrNull()
        assertTrue("expected a refusal but got $problem",problem is IllegalArgumentException)
        val message=problem!!.message
        // A reason the user can read, not a bare failed-requirement text.
        assertTrue("no readable reason: $message",message!=null && Regex("[가-힣]").containsMatchIn(message) && !message.startsWith("Failed requirement"))
        return message!!
    }
    private fun JsonObject.with(change: (JsonObject) -> Unit)=deepCopy().also(change)

    @Test fun validGraphAndPolylineAreAccepted() {
        val g=ServerRouteCodec.detail(graph().toString(),campus)
        assertEquals(SharedRoute("r-g","지도 위 길","dest","v1",listOf("a","b","c"),startLabel="A 앞"),g)
        val p=ServerRouteCodec.detail(polyline().toString(),campus)
        assertEquals("",p.mapVersion); assertEquals(emptyList<String>(),p.nodeIds); assertEquals("계단 없음",p.note)
        assertEquals(listOf(geo(100.0,0.0),geo(110.0,50.0),geo(100.0,100.0)),p.polyline)
    }

    @Test fun schemaVersionMustBeTheNumberOne() {
        for(change in listOf<(JsonObject) -> Unit>({ it.addProperty("schema_version",2) },{ it.addProperty("schema_version","1") },{ it.remove("schema_version") }))
            assertTrue(reason(graph().with(change)).contains("schema_version"))
    }
    @Test fun unknownKindIsRefused() {
        assertEquals("지원하지 않는 경로 종류입니다: spline",reason(graph().with { it.addProperty("kind","spline") }))
        assertTrue(reason(graph().with { it.remove("kind") }).contains("kind"))
    }
    @Test fun routeIdAndTitleMustBeNonEmptyAndAtMostOneHundredCharacters() {
        for(key in listOf("route_id","title")) {
            assertTrue(reason(graph().with { it.addProperty(key," ") }).contains(key))
            assertTrue(reason(graph().with { it.addProperty(key,"가".repeat(101)) }).contains("100자"))
            assertTrue(reason(graph().with { it.remove(key) }).contains(key))
            assertEquals("가".repeat(100),ServerRouteCodec.detail(graph().with { it.addProperty(key,"가".repeat(100)) }.toString(),campus).let { if(key=="title") it.title else it.id })
        }
    }
    @Test fun destinationMustBeOnThePhone() {
        assertEquals("지도에 없는 목적지입니다.",reason(graph().with { it.addProperty("destination_id","elsewhere") }))
        assertEquals("지도에 없는 목적지입니다.",reason(polyline().with { it.addProperty("destination_id","elsewhere") }))
    }
    @Test fun graphMayNotCarryAPolylineNorPolylineNodeIds() {
        assertEquals("지도 위 경로(graph)에 좌표선(polyline)이 함께 들어 있습니다.",reason(graph().with { it.add("polyline",line(geo(0.0,0.0),geo(100.0,0.0))) }))
        assertEquals("샛길 포함 경로(polyline)에 지점 목록(node_ids)이 함께 들어 있습니다.",reason(polyline().with { it.add("node_ids",JsonArray().apply { add("a"); add("b") }) }))
        assertTrue(reason(graph().with { it.remove("node_ids") }).contains("node_ids"))
        assertTrue(reason(polyline().with { it.remove("polyline") }).contains("polyline"))
    }
    @Test fun startEndAndLengthMustAgreeWithTheGeometry() {
        assertEquals("시작점·끝점이 경로와 다릅니다.",reason(graph().with { it.add("start",json(geo(2.0,0.0))) }))
        assertEquals("시작점·끝점이 경로와 다릅니다.",reason(polyline().with { it.add("end",json(geo(100.0,98.0))) }))
        assertTrue(reason(graph().with { it.remove("end") }).contains("end"))
        assertTrue(reason(graph().with { it.addProperty("length_m",-1) }).contains("length_m"))
        assertTrue(reason(graph().with { it.addProperty("length_m","200") }).contains("length_m"))
        assertEquals("경로 길이가 맞지 않습니다.",reason(graph().with { it.addProperty("length_m",260.0) }))
        // Less than a metre off still counts as the same point.
        assertNotNull(ServerRouteCodec.detail(graph().with { it.add("start",json(geo(0.5,0.0))) }.toString(),campus))
    }

    @Test fun graphNeedsThePhonesMapVersion() {
        assertEquals("지도 버전이 다릅니다. 지도 묶음을 업데이트한 뒤 다시 받으세요.",reason(graph().with { it.addProperty("map_version","v2") }))
        assertEquals("지도 버전이 다릅니다. 지도 묶음을 업데이트한 뒤 다시 받으세요.",reason(graph(),campus.copy(version="v2")))
    }
    @Test fun graphNodesMustExistBeJoinedInOrderAndEndAtTheDestination() {
        fun ids(vararg values: String): (JsonObject) -> Unit = { body -> body.add("node_ids",JsonArray().apply { values.forEach { add(it) } }) }
        assertEquals("경로 지점은 2~5000개여야 합니다.",reason(graph().with(ids("c"))))
        assertEquals("지도에 없는 경로 지점입니다.",reason(graph().with(ids("a","zz","c"))))
        assertEquals("연결되지 않았거나 통행할 수 없는 경로입니다.",reason(graph().with(ids("a","c"))))
        assertEquals("경로의 마지막 지점이 목적지의 지점이 아닙니다.",reason(graph().with(ids("a","b"))))
        // b -> c is one way; walking it backwards is not the same route.
        val back=campus.copy(destinations=listOf(Destination("dest","Goal","b")))
        assertEquals("연결되지 않았거나 통행할 수 없는 경로입니다.",reason(graph().with(ids("c","b")),back))
        val blocked=campus.copy(edges=listOf(Edge("a","b",100.0,accessible=false),Edge("b","c",100.0)))
        assertEquals("연결되지 않았거나 통행할 수 없는 경로입니다.",reason(graph(),blocked))
    }

    @Test fun polylineNeedsTwoToFiveThousandValidCoordinates() {
        assertEquals("좌표선(polyline)의 좌표는 2~5,000개여야 합니다.",reason(polyline().with { it.add("polyline",line(geo(100.0,100.0))) }))
        assertEquals("좌표선(polyline)의 좌표는 2~5,000개여야 합니다.",reason(polyline().with { it.add("polyline",JsonArray()) }))
        assertEquals("좌표선(polyline)의 좌표는 2~5,000개여야 합니다.",reason(polyline().with { it.add("polyline",line(*Array(5001) { geo(100.0,100.0) })) }))
        assertTrue(reason(polyline().with { it.add("polyline",JsonArray().apply { add(json(geo(100.0,0.0))); add(JsonArray().apply { add(91.0); add(127.0) }) }) }).contains("위도·경도"))
        assertTrue(reason(polyline().with { it.add("polyline",JsonArray().apply { add(json(geo(100.0,0.0))); add(JsonArray().apply { add("36.6"); add(127.0) }) }) }).contains("[위도, 경도]"))
    }
    @Test fun polylineSegmentsMustStayInsideTheCampusNotJustItsPoints() {
        // Both ends are inside, but the straight line between them crosses the notch.
        val across=polyline().with {
            it.add("polyline",line(geo(20.0,100.0),geo(80.0,100.0),geo(100.0,100.0))); it.add("start",json(geo(20.0,100.0))); it.addProperty("length_m",80.0)
        }
        assertEquals("공유 경로가 캠퍼스 경계를 벗어납니다.",reason(across))
        val outside=polyline().with { it.add("polyline",line(geo(100.0,0.0),geo(200.0,50.0),geo(100.0,100.0))) }
        assertEquals("공유 경로가 캠퍼스 경계를 벗어납니다.",reason(outside))
    }
    @Test fun polylineMustEndWithinThirtyMetresOfTheDestinationNode() {
        fun endingAt(y: Double)=polyline().with {
            it.add("polyline",line(geo(100.0,0.0),geo(100.0,y))); it.add("end",json(geo(100.0,y))); it.addProperty("length_m",y)
        }
        assertEquals("경로 끝점이 목적지에서 30m를 넘습니다.",reason(endingAt(69.9)))
        assertNotNull(ServerRouteCodec.detail(endingAt(70.1).toString(),campus))
    }
    @Test fun polylineIsNotTiedToAMapVersion() {
        // Accepted on any version of the map as long as the geometry fits.
        assertNotNull(ServerRouteCodec.detail(polyline().toString(),campus.copy(version="v2")))
        assertTrue(reason(polyline().with { it.addProperty("map_version","v1") }).contains("map_version"))
    }
    @Test fun brokenResponseHasAReadableReason() {
        for(text in listOf("","not json","[]","{\"schema_version\":1,}")) {
            val problem=runCatching { ServerRouteCodec.detail(text,campus) }.exceptionOrNull()
            assertEquals(text,"서버 응답이 올바른 JSON 형식이 아닙니다.",(problem as IllegalArgumentException).message)
        }
    }

    // The two examples in the team's route format, checked against the map packaged in the app.
    private val packaged=readSingleFileCampus(File("src/main/assets/gaesin_campus.json").readBytes())
    private val exampleGraph="""{"schema_version":1,"route_id":"r-0007","title":"학군단 가는 길","kind":"graph","destination_id":"way/452602259",
        "map_version":"gaesin-osm-2026-11-17-v1","node_ids":["6339086685","6339086686"],"start_label":"학군단 북쪽 보행로",
        "start":[36.6272044,127.4615095],"end":[36.6271587,127.4614895],"length_m":5.4,"note":"11/28 현장 확인. 계단 없음"}"""
    private val examplePolyline="""{"schema_version":1,"route_id":"r-0009","title":"과학도서관 뒤 샛길","kind":"polyline","destination_id":"way/452264484",
        "map_version":null,"polyline":[[36.6270295,127.4570512],[36.6274100,127.4579300],[36.6279603,127.4587425]],"start_label":"과학기술도서관 뒤",
        "start":[36.6270295,127.4570512],"end":[36.6279603,127.4587425],"length_m":184.0,"note":"11/28 현장 확인. 계단 없음, 상시 개방"}"""
    private class Memory(var routes: String?=null, var withdrawn: Set<String> = emptySet()): SharedRouteStorage {
        override fun readRoutes()=routes
        override fun writeRoutes(text: String) { routes=text }
        override fun readWithdrawn()=withdrawn
        override fun writeWithdrawn(ids: Set<String>) { withdrawn=ids }
    }
    @Test fun documentedExamplesLoadOnThePackagedMapAndCanBeSaved() {
        val archive=SharedRouteArchive(Memory())
        val polyline=ServerRouteCodec.detail(examplePolyline,packaged)
        archive.save(polyline,packaged)
        archive.save(ServerRouteCodec.detail(exampleGraph,packaged),packaged)
        val stored=archive.entries(packaged).associateBy { it.key }
        assertEquals(setOf("r-0007","r-0009"),stored.keys)
        assertTrue(stored.values.all { it.status==StoredRouteStatus.USABLE })
        val line=stored.getValue("r-0009")
        assertEquals(listOf(GeoPoint(36.6270295,127.4570512),GeoPoint(36.6274100,127.4579300),GeoPoint(36.6279603,127.4587425)),line.shared!!.polyline)
        assertEquals(listOf("shared-0","shared-1","shared-2"),line.route!!.nodes.map { it.id })
        assertEquals(184.0,line.route!!.totalDistance,1.0)
        assertEquals("과학기술도서관 뒤",line.shared!!.startLabel); assertEquals("11/28 현장 확인. 계단 없음, 상시 개방",line.shared!!.note)
        assertEquals(listOf("6339086685","6339086686"),stored.getValue("r-0007").route!!.nodes.map { it.id })
    }

    // Catalog (GET /v1/routes): a summary without geometry.
    private val exampleCatalog="""{"current_map_version":"gaesin-osm-2026-11-17-v1","routes":[{"route_id":"r-0007","title":"학군단 가는 길","kind":"graph",
        "destination_id":"way/452602259","map_version":"gaesin-osm-2026-11-17-v1","start_label":"학군단 북쪽 보행로","start":[36.6272044,127.4615095],
        "length_m":5.4,"created_ms":1795900000000},{"route_id":"r-0009","title":"과학도서관 뒤 샛길","kind":"polyline","destination_id":"way/452264484",
        "map_version":null,"start_label":"과학기술도서관 뒤","start":[36.6270295,127.4570512],"length_m":184.0,"created_ms":1795900000001}],"withdrawn_route_ids":["r-0003"]}"""
    @Test fun documentedCatalogIsRead() {
        val catalog=ServerRouteCodec.catalog(exampleCatalog)
        assertEquals(setOf("r-0003"),catalog.withdrawn)
        assertEquals(listOf(RouteListing("r-0007","학군단 가는 길","graph","way/452602259","gaesin-osm-2026-11-17-v1","학군단 북쪽 보행로",GeoPoint(36.6272044,127.4615095),5.4),
            RouteListing("r-0009","과학도서관 뒤 샛길","polyline","way/452264484",null,"과학기술도서관 뒤",GeoPoint(36.6270295,127.4570512),184.0)),catalog.routes)
    }
    @Test fun brokenCatalogIsRefusedWithAReason() {
        fun catalogReason(change: (JsonObject) -> Unit): String {
            val body=JsonParser.parseString(exampleCatalog).asJsonObject.also(change)
            val problem=runCatching { ServerRouteCodec.catalog(body.toString()) }.exceptionOrNull()
            assertTrue("$problem",problem is IllegalArgumentException && Regex("[가-힣]").containsMatchIn(problem.message!!))
            return problem!!.message!!
        }
        fun JsonObject.row(index: Int)=getAsJsonArray("routes")[index].asJsonObject
        assertTrue(catalogReason { it.remove("routes") }.contains("routes"))
        assertTrue(catalogReason { it.remove("withdrawn_route_ids") }.contains("withdrawn_route_ids"))
        assertEquals("지원하지 않는 경로 종류입니다: spline",catalogReason { it.row(0).addProperty("kind","spline") })
        assertTrue(catalogReason { it.row(0).remove("start") }.contains("start"))
        assertTrue(catalogReason { it.row(1).addProperty("length_m",-1) }.contains("length_m"))
        assertEquals("서버 목록에 같은 경로 ID가 여러 번 있습니다.",catalogReason { it.row(1).addProperty("route_id","r-0007") })
        assertEquals("서버 목록에 철회된 경로가 공개 경로로 함께 들어 있습니다.",catalogReason { it.getAsJsonArray("withdrawn_route_ids").add("r-0009") })
    }
}
