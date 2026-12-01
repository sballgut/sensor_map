package kr.ac.campusroute.sharing

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import kr.ac.campusroute.domain.model.*
import kr.ac.campusroute.location.MapFix
import org.junit.Assert.*
import org.junit.Test

class ServerSharingTest {
    private val origin=36.6285 to 127.4565
    private fun geo(x: Double,y: Double)=GeoPoint(origin.first+Math.toDegrees(y/6371008.8),origin.second+Math.toDegrees(x/(6371008.8*Math.cos(Math.toRadians(origin.first)))))
    private val boundary=listOf(Point(-200.0,-200.0),Point(400.0,-200.0),Point(400.0,200.0),Point(-200.0,200.0))
    private val campus=Campus("v","test",listOf(Node("a",Point(0.0,0.0),"a"),Node("b",Point(100.0,0.0),"b")),listOf(Edge("a","b",100.0)),emptyList(),boundary,destinations=listOf(Destination("d","goal","b")))
    private fun detail(): JsonObject {
        fun json(p: GeoPoint)=JsonArray().apply { add(p.latitude);add(p.longitude) }
        return JsonObject().apply {
            addProperty("schema_version",1);addProperty("route_id","r-1");addProperty("title","path");addProperty("kind","polyline")
            addProperty("destination_id","d");add("map_version",com.google.gson.JsonNull.INSTANCE);addProperty("start_label","start");addProperty("length_m",100.0)
            add("polyline",JsonArray().apply { add(json(geo(0.0,0.0)));add(json(geo(50.0,0.0)));add(json(geo(100.0,0.0))) })
            add("start",json(geo(0.0,0.0)));add("end",json(geo(100.0,0.0)))
        }
    }
    @Test fun deployedServerResponseLoadsAgainstPackagedMap() {
        val map=java.io.File("src/main/assets/gaesin_campus.json").readBytes()
        val campus=kr.ac.campusroute.data.repository.readSingleFileCampus(map)
        val text=javaClass.getResourceAsStream("/server-route-contract.json")!!.bufferedReader().use { it.readText() }
        val shared=ServerRouteCodec.detail(text,campus)
        assertEquals(listOf("6339086685","6339086686"),shared.resolve(campus).nodes.map { it.id })
    }
    @Test fun receivedGeometryPreservesOrderAndSharedOrigin() {
        val r=ServerRouteCodec.detail(detail().toString(),campus).resolve(campus)
        assertEquals(RouteOrigin.SHARED,r.origin);assertEquals(3,r.nodes.size)
        assertEquals(50.0,r.nodes[1].position.x,.001)
    }
    @Test fun concaveBoundaryRejectsCrossingNotch() {
        val shape=listOf(Point(0.0,0.0),Point(100.0,0.0),Point(100.0,100.0),Point(60.0,100.0),Point(60.0,40.0),Point(40.0,40.0),Point(40.0,100.0),Point(0.0,100.0))
        assertFalse(segmentWithinCampus(Point(20.0,80.0),Point(80.0,80.0),shape))
        assertTrue(segmentWithinCampus(Point(20.0,20.0),Point(80.0,20.0),shape))
    }
    @Test(expected=IllegalArgumentException::class) fun rejectsWrongEndpoint() {
        val d=detail();d.add("end",JsonArray().apply { add(36.0);add(127.0) });ServerRouteCodec.detail(d.toString(),campus)
    }
    @Test(expected=IllegalArgumentException::class) fun rejectsWrongLength() {
        val d=detail();d.addProperty("length_m",500.0);ServerRouteCodec.detail(d.toString(),campus)
    }
    @Test fun recordsOnlyPostConsentGpsAndSplitsGaps() {
        val r=RouteRecording(campus,"d",1000)
        fun fix(time: Long,source: String="gps",accuracy: Double=5.0)=MapFix(origin.first,origin.second,accuracy,time,time,source=source)
        assertFalse(r.append(fix(500),500));assertFalse(r.append(fix(1500,"network"),1500));assertFalse(r.append(fix(1500,accuracy=51.0),1500))
        assertFalse(r.append(fix(1500).copy(isMock=true),1500))
        assertTrue(r.append(fix(2000),2000));assertFalse(r.append(fix(2000),2000))
        assertTrue(r.append(fix(15000,accuracy=40.0),15000))
        val body=r.payload("test")
        assertEquals(1,body.getAsJsonArray("position_estimates")[1].asJsonObject["segment"].asInt)
        assertEquals("uncertain",body.getAsJsonArray("position_estimates")[1].asJsonObject["status"].asString)
        assertEquals(body["client_submission_id"],r.payload("test")["client_submission_id"])
    }
    @Test fun invalidAckNeverConfirms() {
        for(s in listOf("{}","{\"candidate_id\":\"\",\"status\":\"submitted\"}","{\"candidate_id\":\"c\",\"status\":\"ok\"}")) {
            assertTrue(runCatching { RouteServerClient.confirmed(s) }.isFailure)
        }
    }
    @Test fun httpSubmissionNeedsHealthAndRealAckAndRejectsRedirect() {
        val server=HttpServer.create(InetSocketAddress("127.0.0.1",0),0)
        var payload=""
        server.createContext("/health") { x -> val b="{\"candidate_submission_idempotency\":true}".toByteArray();x.sendResponseHeaders(200,b.size.toLong());x.responseBody.use { it.write(b) } }
        server.createContext("/v1/candidates") { x ->
            assertEquals("Bearer app-test",x.requestHeaders.getFirst("Authorization"));payload=x.requestBody.readBytes().toString(Charsets.UTF_8)
            val b="{\"candidate_id\":\"c-test\",\"status\":\"submitted\"}".toByteArray();x.sendResponseHeaders(200,b.size.toLong());x.responseBody.use { it.write(b) }
        }
        server.createContext("/redirect") { x -> x.responseHeaders.add("Location","http://127.0.0.1:1/");x.sendResponseHeaders(302,-1);x.close() }
        server.start()
        try {
            val client=RouteServerClient("http://127.0.0.1:${server.address.port}","app-test")
            assertEquals("c-test",client.submit("{\"same\":1}").first);assertEquals("{\"same\":1}",payload)
            val error=runCatching { client.request("/redirect") }.exceptionOrNull()
            assertTrue(error is RouteServerException && error.status==302)
        } finally { server.stop(0) }
    }
}
