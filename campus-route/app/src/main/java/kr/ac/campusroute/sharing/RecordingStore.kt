package kr.ac.campusroute.sharing

import android.content.Context
import android.util.AtomicFile
import com.google.gson.JsonObject
import java.io.File
import java.util.UUID

/** Private, backup-excluded records. User can delete them; no implicit upload. */
class RecordingStore(context: Context) {
    private val dir=File(context.filesDir,"route_recordings").apply { mkdirs() }
    private fun file(id: String): File { require(UUID.fromString(id).toString()==id);return File(dir,"$id.json") }
    @Synchronized fun write(row: JsonObject) {
        val f=AtomicFile(file(row["body"].asJsonObject["client_submission_id"].asString))
        val bytes=row.toString().toByteArray(); require(bytes.size<=4_100_000)
        val out=f.startWrite()
        try { out.write(bytes);f.finishWrite(out) } catch(e: Exception) { f.failWrite(out);throw e }
    }
    fun read(id: String)=ServerRouteCodec.objectFrom(AtomicFile(file(id)).openRead().use { it.readBytes().toString(Charsets.UTF_8) })
    fun all(): List<JsonObject> = dir.listFiles()?.filter { it.extension=="json" }?.sortedByDescending { it.lastModified() }
        ?.mapNotNull { runCatching { read(it.nameWithoutExtension) }.getOrNull() } ?: emptyList()
    fun delete(id: String) { AtomicFile(file(id)).delete() }
    fun create(body: JsonObject)=JsonObject().apply { add("body",body);addProperty("state","recording") }.also(::write)
    fun mark(id: String, state: String) { val row=read(id);row.addProperty("state",state);write(row) }
    fun prepare(id: String, server: String, title: String, description: String): JsonObject {
        val row=read(id);val body=row["body"].asJsonObject
        require(row["status"]?.asString!="withdrawn") { "철회한 제출은 다시 보낼 수 없습니다." }
        require(row["state"].asString!="recording") { "먼저 기록을 종료하세요." }
        require(body.getAsJsonArray("position_estimates").size() in 2..5000) { "GPS 기록점이 두 개 이상 필요합니다." }
        if(row.has("server")) require(row["server"].asString==server) { "처음 제출한 서버로 재전송하세요." }
        else {
            require(title.isNotBlank() && title.length<=100 && description.length<=10000)
            body.addProperty("title",title);body.addProperty("description",description);row.addProperty("server",server)
            row.addProperty("state","queued");write(row)
        }
        return row
    }
    private fun actions()=SubmissionActions(::all,::read,::write,::refreshStatus)
    fun refreshStatuses(client: RouteServerClient, ids: List<String>?=null)=actions().refreshStatuses(client,ids)
    fun withdraw(id: String, client: RouteServerClient, reason: String)=actions().withdraw(id,client,reason)
    fun refreshStatus(id: String, client: RouteServerClient): String {
        val row=read(id)
        require(row.has("server") && row["server"].asString==client.base && row.has("candidate_id")) { "제출한 서버 주소를 사용하세요." }
        // Existing server returns the original ID/current status for an identical immutable request.
        val (candidate,status)=client.submit(row["body"].toString())
        check(candidate==row["candidate_id"].asString) { "서버 제출 번호가 달라 확인을 중단했습니다." }
        row.addProperty("status",status);row.addProperty("state","submitted");row.remove("submission_status");row.addProperty("checked_ms",System.currentTimeMillis());write(row)
        return "서버 제출 상태: $status"
    }
    fun send(id: String, client: RouteServerClient, title: String, description: String): String =
        actions().submit(prepare(id,client.base,title,description),client)
    /** RF-34: waiting and unanswered submissions to this server go out again, then their status is read. */
    fun resendPendingAndRefresh(client: RouteServerClient): String {
        val resent=actions().resendPending(client)
        val checked=refreshStatuses(client)
        return if(resent>0) "대기 중이던 제출 ${resent}건을 다시 보냈습니다. $checked" else checked
    }
}
