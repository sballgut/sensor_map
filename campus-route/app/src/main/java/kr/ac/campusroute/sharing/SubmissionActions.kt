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
}
