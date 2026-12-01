package kr.ac.campusroute.sharing

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import kr.ac.campusroute.domain.model.Campus
import kr.ac.campusroute.location.*
import java.util.UUID

/** Raw GPS only. Selected network fallback must never be mislabeled as GPS evidence. */
class RouteRecording(val campus: Campus, val destination: String, val consentAt: Long,
                     val id: String = UUID.randomUUID().toString()) {
    val points=JsonArray()
    private var lastElapsed=Long.MIN_VALUE
    private var lastUtc=consentAt
    private var segment=0
    fun append(fix: MapFix, now: Long): Boolean {
        val accuracy=fix.accuracyMetres ?: return false
        if(points.size()>=5000 || fix.source!="gps" || fix.isMock || fix.approximate || accuracy>50 ||
            now-fix.elapsedRealtimeMs !in 0..5000 || fix.elapsedRealtimeMs<=lastElapsed || fix.measuredAtUtcMs<lastUtc) return false
        val p=projectWgs84(fix.latitude,fix.longitude,campus.originLatitude,campus.originLongitude)
        if(!containsPoint(p,campus.boundary)) return false
        if(points.size()>0 && (fix.elapsedRealtimeMs-lastElapsed>10000 || fix.measuredAtUtcMs-lastUtc>10000)) segment++
        points.add(JsonObject().apply {
            addProperty("utc_ms",fix.measuredAtUtcMs);addProperty("latitude",fix.latitude);addProperty("longitude",fix.longitude)
            addProperty("uncertainty_m",accuracy);addProperty("source","gps");addProperty("status",if(accuracy<=30) "valid" else "uncertain");addProperty("segment",segment)
        })
        lastElapsed=fix.elapsedRealtimeMs;lastUtc=fix.measuredAtUtcMs
        return true
    }
    fun payload(title: String, description: String=""): JsonObject {
        require(title.isNotBlank() && title.length<=100 && description.length<=10000)
        return JsonObject().apply {
            addProperty("client_submission_id",id);addProperty("session_id",id);addProperty("consent",true);addProperty("consent_at_ms",consentAt)
            addProperty("title",title);addProperty("description",description);addProperty("destination_id",destination);addProperty("map_version",campus.version)
            add("evidence_record_ids",JsonArray());add("position_estimates",points.deepCopy())
        }
    }
}
