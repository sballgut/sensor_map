package kr.ac.campusroute.location

/**
 * Display only: never changes the positioning or guidance gate.
 *
 * Once the position cannot be confirmed (more than 10 s old, or location switched off or paused) the current fix is
 * removed as before, and the last accepted one is handed over separately as [MapLocationState.lastKnown] so the
 * screens can show where and when the phone was last located (RF-11). Without any accepted fix there is none.
 */
fun displayLocation(input: MapLocationState, now: Long): MapLocationState {
    if(input.condition==LocationCondition.PERMISSION_REQUIRED) return input.copy(fix=null,lastKnown=null)
    if(input.condition in setOf(LocationCondition.DISABLED,LocationCondition.WAITING,LocationCondition.PAUSED)) return input.copy(fix=null,lastKnown=input.fix)
    val fix=input.fix ?: return MapLocationState(LocationCondition.UNAVAILABLE)
    val age=now-fix.elapsedRealtimeMs
    if(age<0 || age>10000) return MapLocationState(LocationCondition.UNAVAILABLE,lastKnown=fix)
    return input.copy(condition=if(age>5000) LocationCondition.STALE else if(fix.approximate || fix.accuracyMetres==null || fix.accuracyMetres>30) LocationCondition.UNCERTAIN else input.condition,ageSeconds=age/1000)
}
