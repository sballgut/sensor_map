package kr.ac.campusroute.sharing
import com.google.gson.JsonObject

/** No location uploads except the explicit legacy status fallback. */
class SubmissionActions(private val all: () -> List<JsonObject>, private val read: (String) -> JsonObject,
    private val write: (JsonObject) -> Unit, private val refreshStatus: (String, RouteServerClient) -> String) {
    fun refreshStatuses(client: RouteServerClient, ids: List<String>?=null): String {
        val eligible=all().filter { it["server"]?.asString==client.base && (it.has("candidate_id") || it["state"]?.asString=="unknown") }
            .map { it["body"].asJsonObject["client_submission_id"].asString }.filter { ids==null || it in ids }
        for(batch in eligible.chunked(50)) {
            val body=JsonObject().apply { add("client_submission_ids",com.google.gson.JsonArray().apply { batch.forEach { add(it) } }) }
            val response=try { ServerRouteCodec.objectFrom(client.request("/v1/candidates/status",body.toString())) }
            catch(e: RouteServerException) {
                if(e.status!=404) throw e
                eligible.forEach { if(read(it).has("candidate_id") && read(it)["status"]?.asString!="withdrawn") refreshStatus(it,client) }
                return "이 서버는 상태만 확인할 수 있습니다. 공개 여부·사유는 아직 지원하지 않습니다."
            }
            val found=response.getAsJsonArray("submissions") ?: error("제출 상태 응답 형식 오류")
            val unknown=response.getAsJsonArray("unknown") ?: error("제출 상태 응답 형식 오류")
            val changes=mutableListOf<JsonObject>()
            for(element in found) {
                val value=element.asJsonObject
                val id=value["client_submission_id"].asString
                require(id in batch)
                val row=read(id)
                val (candidate,status)=RouteServerClient.confirmed(value.toString())
                require(!row.has("candidate_id") || row["candidate_id"].asString==candidate)
                require(row["status"]?.asString!="withdrawn" || status=="withdrawn")
                row.addProperty("candidate_id",candidate);row.addProperty("status",status);row.addProperty("state","submitted")
                row.add("submission_status",value);row.addProperty("server_unknown",false);row.addProperty("checked_ms",System.currentTimeMillis())
                changes.add(row)
            }
            for(element in unknown) {
                val id=element.asString;require(id in batch)
                val row=read(id);row.addProperty("server_unknown",true);row.addProperty("checked_ms",System.currentTimeMillis());changes.add(row)
            }
            require(changes.map { it["body"].asJsonObject["client_submission_id"].asString }.toSet().size==batch.size && changes.size==batch.size) { "일부 제출 상태가 누락되었습니다." }
            changes.forEach(write)
        }
        return "내 제출 상태를 확인했습니다."
    }
    /**
     * Sends one record the user chose to submit. The stored body goes out unchanged, so a repeat carries the same
     * client_submission_id, title and description and the server keeps a single submission.
     */
    fun submit(row: JsonObject, client: RouteServerClient): String {
        if(row.has("candidate_id")) return "이미 제출한 기록입니다."
        require(row["state"].asString!="rejected") { "형식 거부된 기록은 자동으로 재전송하지 않습니다." }
        row.addProperty("state","unknown");write(row)
        try {
            val (candidate,status)=client.submit(row["body"].toString())
            row.addProperty("candidate_id",candidate);row.addProperty("status",status);row.addProperty("state","submitted");write(row)
            return "서버 제출 완료 · 관리자 공개 대기"
        } catch(e: RouteServerException) {
            row.addProperty("state",when(e.status) { 400,409,413 -> "rejected"; 401,404 -> "queued"; else -> "unknown" });write(row);throw e
        }
    }
    /**
     * RF-34: sends again what the user already chose to submit to this server and the server has not confirmed
     * (waiting, or sent with no answer seen). Records never submitted, refused for their content, withdrawn or
     * submitted to another server are left alone. Never throws: a record that cannot be sent keeps its state, and
     * the rest are not tried once the server cannot be reached or refuses the token. Returns how many were confirmed.
     */
    fun resendPending(client: RouteServerClient): Int {
        val pending=all().filter {
            it["server"]?.asString==client.base && it["state"]?.asString in RESENDABLE && !it.has("candidate_id") && it["status"]?.asString!="withdrawn"
        }.map { it["body"].asJsonObject["client_submission_id"].asString }
        var confirmed=0
        for(id in pending) {
            val before=read(id)["state"].asString
            try { submit(read(id),client);confirmed++ }
            catch(e: Exception) {
                // Only a refusal of the content is final. Anything else leaves the record as it was, to be tried again.
                val refused=e is RouteServerException && e.status in listOf(400,409,413)
                if(!refused) runCatching { read(id).also { it.addProperty("state",before);write(it) } }
                if(e !is RouteServerException || e.status==401) break
            }
        }
        return confirmed
    }
    fun withdraw(id: String, client: RouteServerClient, reason: String): String? {
        val row=read(id)
        require(row["server"]?.asString==client.base && row.has("candidate_id") && row["status"]?.asString!="withdrawn") { "처음 제출한 서버에서 철회해 주세요." }
        require(reason.length<=2000)
        val body=JsonObject().apply { addProperty("client_submission_id",id);if(reason.isNotBlank()) addProperty("reason",reason) }
        val response=ServerRouteCodec.objectFrom(client.request("/v1/candidates/withdraw",body.toString()))
        val (candidate,status)=RouteServerClient.confirmed(response.toString())
        require(candidate==row["candidate_id"].asString && status=="withdrawn") { "철회 응답을 확인할 수 없습니다." }
        val routeId=response["withdrawn_route_id"]?.takeUnless { it.isJsonNull }?.asString
        row.addProperty("status","withdrawn");row.addProperty("checked_ms",System.currentTimeMillis());row.remove("submission_status");row.addProperty("server_unknown",false)
        write(row)
        return routeId
    }
    private companion object { val RESENDABLE=setOf("queued","unknown") }
}
