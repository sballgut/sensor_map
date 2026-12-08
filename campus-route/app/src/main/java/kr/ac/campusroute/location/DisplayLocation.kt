package kr.ac.campusroute.location

/** Display only: never changes the positioning or guidance gate. */
fun displayLocation(input: MapLocationState, now: Long): MapLocationState {
    if(input.condition in setOf(LocationCondition.PERMISSION_REQUIRED,LocationCondition.DISABLED,LocationCondition.WAITING,LocationCondition.PAUSED)) return input.copy(fix=null)
    val fix=input.fix ?: return MapLocationState(LocationCondition.UNAVAILABLE)
    val age=now-fix.elapsedRealtimeMs
    if(age<0 || age>10000) return MapLocationState(LocationCondition.UNAVAILABLE)
    return input.copy(condition=if(age>5000) LocationCondition.STALE else if(fix.approximate || fix.accuracyMetres==null || fix.accuracyMetres>30) LocationCondition.UNCERTAIN else input.condition,ageSeconds=age/1000)
}
