package kr.ac.campusroute.sharing

import com.google.gson.JsonObject
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import org.junit.Assert.*
import org.junit.Test

class SubmissionActionsTest {
    private fun server(block: (HttpServer,String)->Unit) {
        val server=HttpServer.create(InetSocketAddress("127.0.0.1",0),0)
        server.start()
        try { block(server,"http://127.0.0.1:${server.address.port}") } finally { server.stop(0) }
    }
    private fun row(id: String,base: String)=ServerRouteCodec.objectFrom("""{"body":{"client_submission_id":"$id"},"server":"$base","state":"submitted","candidate_id":"c-$id","status":"submitted"}""")
    private fun actions(rows: MutableMap<String,JsonObject>,fallback: (String,RouteServerClient)->String={_,_->error("unexpected fallback")})=
        SubmissionActions({rows.values.map { it.deepCopy() }},{rows.getValue(it).deepCopy()},{rows[it["body"].asJsonObject["client_submission_id"].asString]=it.deepCopy()},fallback)
    @Test fun batchesFiftyCachesUnknownAndSkipsOtherServer()=server { server,base ->
        val sizes=mutableListOf<Int>()
        server.createContext("/v1/candidates/status") { x ->
            assertEquals("POST",x.requestMethod)
            assertEquals("Bearer test",x.requestHeaders.getFirst("Authorization"))
            val ids=ServerRouteCodec.objectFrom(x.requestBody.readBytes().toString(Charsets.UTF_8)).getAsJsonArray("client_submission_ids")
            sizes.add(ids.size())
            val bytes="""{"submissions":[],"unknown":$ids}""".toByteArray()
            x.sendResponseHeaders(200,bytes.size.toLong());x.responseBody.use { it.write(bytes) }
        }
        val rows=(0..50).associate { "$it" to row("$it",base) }.toMutableMap()
        rows["other"]=row("other","http://other")
        actions(rows).refreshStatuses(RouteServerClient(base,"test"))
        assertEquals(listOf(50,1),sizes)
        assertTrue(rows.getValue("0")["server_unknown"].asBoolean)
        assertEquals("submitted",rows.getValue("0")["status"].asString)
        assertFalse(rows.getValue("other").has("checked_ms"))
    }
    @Test fun status404UsesLegacyAndWithdrawalFailurePreservesRecord()=server { server,base ->
        server.createContext("/v1/candidates/status") { it.sendResponseHeaders(404,-1);it.close() }
        server.createContext("/v1/candidates/withdraw") { it.sendResponseHeaders(401,-1);it.close() }
        val rows=mutableMapOf("a" to row("a",base));var calls=0
        val action=actions(rows) { _,_->calls++;"legacy" }
        val client=RouteServerClient(base,"test")
        action.refreshStatuses(client);assertEquals(1,calls)
        val before=rows.getValue("a").toString()
        assertTrue(runCatching { action.withdraw("a",client,"") }.isFailure)
        assertEquals(before,rows.getValue("a").toString())
    }
    @Test fun withdrawalConfirmsBeforeUpdatingAndReturnsPublishedRoute()=server { server,base ->
        server.createContext("/v1/candidates/withdraw") { x ->
            val request=ServerRouteCodec.objectFrom(x.requestBody.readBytes().toString(Charsets.UTF_8))
            assertEquals("a",request["client_submission_id"].asString)
            val bytes="""{"candidate_id":"c-a","status":"withdrawn","deployment_action_required":false,"withdrawn_route_id":"shared-a"}""".toByteArray()
            x.sendResponseHeaders(200,bytes.size.toLong());x.responseBody.use { it.write(bytes) }
        }
        val rows=mutableMapOf("a" to row("a",base));val action=actions(rows);val client=RouteServerClient(base,"test")
        assertEquals("shared-a",action.withdraw("a",client,""))
        assertEquals("withdrawn",rows.getValue("a")["status"].asString)
        assertTrue(runCatching { action.withdraw("a",client,"") }.isFailure)
    }
}
