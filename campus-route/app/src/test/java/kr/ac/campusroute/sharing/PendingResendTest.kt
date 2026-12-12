package kr.ac.campusroute.sharing

import com.google.gson.JsonObject
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.net.ServerSocket
import org.junit.Assert.*
import org.junit.Test

/** RF-34: submissions kept on the phone go out again when the server is reachable, and stay one submission. */
class PendingResendTest {
    /** Stand-in for the team server: one candidate per client_submission_id, the same answer for a repeat. */
    private class TeamServer(val idempotent: Boolean=true) {
        val candidates=linkedMapOf<String,String>()
        val received=mutableListOf<String>()
        /** Status to answer with instead of 200, by client_submission_id. */
        val refuse=mutableMapOf<String,Int>()
        /** Keep the submission but answer 503 once, as when the reply is lost. */
        val loseAnswerOnce=mutableSetOf<String>()
        val http: HttpServer=HttpServer.create(InetSocketAddress("127.0.0.1",0),0)
        val base get()="http://127.0.0.1:${http.address.port}"
        private fun HttpExchange.reply(text: String) { val bytes=text.toByteArray();sendResponseHeaders(200,bytes.size.toLong());responseBody.use { it.write(bytes) } }
        init {
            http.createContext("/health") { it.reply("""{"status":"ok","candidate_submission_idempotency":$idempotent}""") }
            http.createContext("/v1/candidates") { x ->
                assertEquals("Bearer test",x.requestHeaders.getFirst("Authorization"))
                val text=x.requestBody.readBytes().toString(Charsets.UTF_8)
                val id=ServerRouteCodec.objectFrom(text)["client_submission_id"].asString
                received.add(text)
                val status=refuse[id]
                if(status!=null) { x.sendResponseHeaders(status,-1);x.close();return@createContext }
                val candidate=candidates.getOrPut(id) { "candidate-${candidates.size+1}" }
                if(loseAnswerOnce.remove(id)) { x.sendResponseHeaders(503,-1);x.close();return@createContext }
                x.reply("""{"candidate_id":"$candidate","status":"submitted"}""")
            }
            http.start()
        }
    }
    private fun server(server: TeamServer=TeamServer(), block: (TeamServer) -> Unit) { try { block(server) } finally { server.http.stop(0) } }

    private fun row(id: String, base: String?, state: String, extra: String="")=ServerRouteCodec.objectFrom(
        """{"body":{"client_submission_id":"$id","title":"길 $id","description":"설명 $id","position_estimates":[1,2]},"state":"$state"${if(base!=null) ""","server":"$base"""" else ""}$extra}""")
    private fun actions(rows: MutableMap<String,JsonObject>)=
        SubmissionActions({ rows.values.map { it.deepCopy() } },{ rows.getValue(it).deepCopy() },{ rows[it["body"].asJsonObject["client_submission_id"].asString]=it.deepCopy() },{ _,_ -> error("unexpected") })
    private fun rowsOf(vararg rows: JsonObject)=rows.associateBy { it["body"].asJsonObject["client_submission_id"].asString }.toMutableMap()

    @Test fun waitingAndUnansweredRecordsAreSentAgainWithTheSameIdAndContent()=server { team ->
        val rows=rowsOf(row("waiting",team.base,"queued"),row("unanswered",team.base,"unknown"))
        val stored=rows.mapValues { it.value["body"].toString() }
        assertEquals(2,actions(rows).resendPending(RouteServerClient(team.base,"test")))
        assertEquals(setOf("waiting","unanswered"),team.candidates.keys)
        // The request is the stored body itself: same submission ID, same title and description, nothing asked again.
        assertEquals(stored.values.toSet(),team.received.toSet())
        for(id in listOf("waiting","unanswered")) {
            assertEquals("submitted",rows.getValue(id)["state"].asString)
            assertEquals(team.candidates.getValue(id),rows.getValue(id)["candidate_id"].asString)
            assertEquals(stored.getValue(id),rows.getValue(id)["body"].toString())
        }
    }
    @Test fun recordsTheUserDidNotSubmitOrThatMustNotGoAgainAreLeftAlone()=server { team ->
        val rows=rowsOf(
            row("recording",null,"recording"),
            row("not-submitted",null,"ready"),
            row("refused",team.base,"rejected"),
            row("withdrawn",team.base,"submitted",""","candidate_id":"c-w","status":"withdrawn""""),
            row("withdrawn-unanswered",team.base,"unknown",""","status":"withdrawn""""),
            row("elsewhere","http://other.test:8080","queued"),
            row("elsewhere-unanswered","http://other.test:8080","unknown"),
            row("done",team.base,"submitted",""","candidate_id":"c-d","status":"submitted""""))
        val before=rows.mapValues { it.value.toString() }
        assertEquals(0,actions(rows).resendPending(RouteServerClient(team.base,"test")))
        assertTrue("nothing reached the server",team.received.isEmpty())
        assertEquals(before,rows.mapValues { it.value.toString() })
    }
    @Test fun sendingTheSameRecordTwiceLeavesOneSubmissionOnTheServer()=server { team ->
        val rows=rowsOf(row("a",team.base,"queued"))
        val client=RouteServerClient(team.base,"test")
        team.loseAnswerOnce.add("a")
        // The server took the submission but the answer never arrived: the record stays as it was.
        assertEquals(0,actions(rows).resendPending(client))
        assertEquals("queued",rows.getValue("a")["state"].asString)
        assertFalse(rows.getValue("a").has("candidate_id"))
        assertEquals(1,team.candidates.size)
        // Sent again with the same ID and content, the server returns the submission it already has.
        assertEquals(1,actions(rows).resendPending(client))
        assertEquals(2,team.received.size)
        assertEquals(team.received[0],team.received[1])
        assertEquals(1,team.candidates.size)
        assertEquals("candidate-1",rows.getValue("a")["candidate_id"].asString)
        assertEquals("submitted",rows.getValue("a")["state"].asString)
        // Once confirmed it is not sent a third time.
        assertEquals(0,actions(rows).resendPending(client))
        assertEquals(2,team.received.size)
    }
    @Test fun unreachableServerChangesNothingAndDoesNotFail() {
        val closed=ServerSocket(0,1,java.net.InetAddress.getByName("127.0.0.1")).use { it.localPort }
        val base="http://127.0.0.1:$closed"
        val rows=rowsOf(row("waiting",base,"queued"),row("unanswered",base,"unknown"))
        val before=rows.mapValues { it.value.toString() }
        assertEquals(0,actions(rows).resendPending(RouteServerClient(base,"test")))
        assertEquals(before,rows.mapValues { it.value.toString() })
    }
    @Test fun refusedTokenKeepsEveryRecordAndStopsAfterTheFirst()=server { team ->
        val rows=rowsOf(row("a",team.base,"unknown"),row("b",team.base,"queued"))
        team.refuse["a"]=401;team.refuse["b"]=401
        val before=rows.mapValues { it.value.toString() }
        assertEquals(0,actions(rows).resendPending(RouteServerClient(team.base,"test")))
        assertEquals(1,team.received.size)
        assertEquals(before,rows.mapValues { it.value.toString() })
    }
    @Test fun contentRefusedByTheServerIsMarkedAndNotSentAgainWhileTheOthersStillGo()=server { team ->
        val rows=rowsOf(row("bad",team.base,"queued"),row("good",team.base,"queued"))
        team.refuse["bad"]=400
        val client=RouteServerClient(team.base,"test")
        assertEquals(1,actions(rows).resendPending(client))
        assertEquals("rejected",rows.getValue("bad")["state"].asString)
        assertEquals("submitted",rows.getValue("good")["state"].asString)
        val sent=team.received.size
        assertEquals(0,actions(rows).resendPending(client))
        assertEquals(sent,team.received.size)
    }
    @Test fun serverWithoutDuplicateProtectionReceivesNothing()=server(TeamServer(idempotent=false)) { team ->
        val rows=rowsOf(row("a",team.base,"queued"),row("b",team.base,"unknown"))
        val before=rows.mapValues { it.value.toString() }
        assertEquals(0,actions(rows).resendPending(RouteServerClient(team.base,"test")))
        assertTrue(team.received.isEmpty())
        assertEquals(before,rows.mapValues { it.value.toString() })
    }
    @Test fun firstSubmissionStillFollowsTheExistingRules()=server { team ->
        // The button path goes through the same code: an unanswered first attempt is kept as "응답 미확인".
        val rows=rowsOf(row("a",team.base,"queued"))
        team.loseAnswerOnce.add("a")
        val client=RouteServerClient(team.base,"test")
        assertEquals(503,(runCatching { actions(rows).submit(rows.getValue("a").deepCopy(),client) }.exceptionOrNull() as RouteServerException).status)
        assertEquals("unknown",rows.getValue("a")["state"].asString)
        assertEquals("서버 제출 완료 · 관리자 공개 대기",actions(rows).submit(rows.getValue("a").deepCopy(),client))
        assertEquals("이미 제출한 기록입니다.",actions(rows).submit(rows.getValue("a").deepCopy(),client))
        assertEquals(1,team.candidates.size)
    }
}
