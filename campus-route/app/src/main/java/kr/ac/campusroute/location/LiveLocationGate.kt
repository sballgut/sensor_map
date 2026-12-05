package kr.ac.campusroute.location

/** One accepted measurement for map, avatar, camera and progress. Never extrapolates movement. */
class LiveLocationGate(private val originLatitude: Double, private val originLongitude: Double) {
    private var accepted: MapFix? = null
    private val lastSeen = mutableMapOf<String, Long>()
    private var switchCandidate: MapFix? = null
    private var displayed = MapLocationState(LocationCondition.PERMISSION_REQUIRED)
    fun update(input: MapLocationState): MapLocationState {
        if(input.condition==LocationCondition.PERMISSION_REQUIRED) {
            accepted=null; lastSeen.clear(); switchCandidate=null; displayed=input.copy(fix=null); return displayed
        }
        val fix=input.fix
        if(!input.canFollow || fix==null || (fix.accuracyMetres ?: Double.MAX_VALUE)>30) {
            switchCandidate=null
            displayed=input.copy(condition=if(input.canFollow) LocationCondition.UNCERTAIN else input.condition,fix=accepted)
            return displayed
        }
        if(fix.elapsedRealtimeMs <= (lastSeen[fix.source] ?: Long.MIN_VALUE)) return displayed
        lastSeen[fix.source]=fix.elapsedRealtimeMs
        val previous=accepted
        if(previous!=null) {
            val seconds=(fix.elapsedRealtimeMs-previous.elapsedRealtimeMs)/1000.0
            val point=projectWgs84(fix.latitude,fix.longitude,originLatitude,originLongitude)
            val old=projectWgs84(previous.latitude,previous.longitude,originLatitude,originLongitude)
            val switching = previous.source != fix.source
            val far = point.distance(old)>maxOf(40.0, maxOf(0.0,seconds)*6)
            if (switching && far) {
                // Two fresh, mutually consistent fixes allow recovery from a displaced network position.
                val candidate=switchCandidate
                val confirmed=candidate!=null && candidate.source==fix.source &&
                    fix.elapsedRealtimeMs-candidate.elapsedRealtimeMs in 1..5000 &&
                    point.distance(projectWgs84(candidate.latitude,candidate.longitude,originLatitude,originLongitude))<=20
                switchCandidate=fix
                if (!confirmed) {
                    displayed=input.copy(condition=LocationCondition.UNCERTAIN,fix=previous)
                    return displayed
                }
            } else if (!switching && (seconds<=0 || far)) {
                switchCandidate=null
                displayed=input.copy(condition=LocationCondition.UNCERTAIN,fix=previous)
                return displayed
            }
        }
        switchCandidate=null
        accepted=fix; displayed=input
        return displayed
    }
}
