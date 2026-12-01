package kr.ac.campusroute.routing

import kr.ac.campusroute.domain.model.Point

/** Source, age and accuracy rule for fixes that may move progress or counts. */
fun isValidFix(source: String, ageMs: Long, accuracyMetres: Double?): Boolean =
    (source==GuidanceCriteria.VALID_FIX_SOURCE || source==GuidanceCriteria.FALLBACK_FIX_SOURCE) && ageMs in 0..GuidanceCriteria.VALID_FIX_MAX_AGE_MS &&
        accuracyMetres!=null && accuracyMetres in 0.0..GuidanceCriteria.VALID_FIX_MAX_ACCURACY_METRES

/** [position] is in map metres; [valid] is decided by the caller with [isValidFix]. */
data class GuidanceFix(val position: Point, val accuracyMetres: Double?, val measuredAtMs: Long, val valid: Boolean) {
    init { require(!valid || accuracyMetres!=null && accuracyMetres.isFinite() && accuracyMetres>=0) }
}

enum class OffRoutePolicy {
    /** Basic routes: signal a new calculation after consecutive off-route fixes. */
    RECALCULATE,
    /** Shared routes: report off route, never signal a new calculation. */
    SHOW_ONLY
}

/** [recalculate] is true only in the update that triggers it, not while [offRoute] stays true. */
data class GuidanceUpdate(val travelledMetres: Double, val remainingMetres: Double, val offRoute: Boolean, val arrived: Boolean, val recalculate: Boolean)

/** Follows a line of map points, which need not be map nodes. Create a new tracker for a new line. */
class GuidanceTracker(line: List<Point>, private val policy: OffRoutePolicy) {
    private val line=line.toList()
    private val length: Double
    private val arrival=ArrivalTracker()
    private var lastMeasuredAtMs: Long?=null
    private var offCount=0
    private var travelled=0.0
    private var offRoute=false
    private var arrived=false
    init {
        require(this.line.isNotEmpty() && this.line.all { it.x.isFinite() && it.y.isFinite() })
        length=this.line.zipWithNext().sumOf { (a,b) -> a.distance(b) }
    }

    /** Invalid, repeated and out-of-order fixes change nothing. Arrival is final. */
    fun update(fix: GuidanceFix): GuidanceUpdate {
        val last=lastMeasuredAtMs
        if(arrived || !fix.valid || last!=null && fix.measuredAtMs<=last) return current()
        lastMeasuredAtMs=fix.measuredAtMs
        val accuracy=fix.accuracyMetres!!
        val match=matchLineContinuously(line,fix.position,travelled.takeIf { last!=null })
        var recalculate=false
        if(match.offset>maxOf(GuidanceCriteria.OFF_ROUTE_MIN_DISTANCE_METRES,accuracy)) {
            offCount++
            if(offCount>=GuidanceCriteria.OFF_ROUTE_CONSECUTIVE_FIXES) {
                offRoute=true
                // Restart the count so a failed calculation is requested again after as many fixes.
                if(policy==OffRoutePolicy.RECALCULATE) { recalculate=true; offCount=0 }
            }
        } else {
            offCount=0; offRoute=false; travelled=match.along
        }
        arrived=arrival.update(line.last(),length,fix.position,match,accuracy,fix.measuredAtMs)
        return current().copy(recalculate=recalculate)
    }

    /** For callers that pause guidance: drops the arrival count, keeps progress and off-route count. */
    fun resetArrivalCount() { if(!arrived) arrival.reset() }

    fun current()=GuidanceUpdate(travelled,(length-travelled).coerceAtLeast(0.0),offRoute,arrived,recalculate=false)
}
