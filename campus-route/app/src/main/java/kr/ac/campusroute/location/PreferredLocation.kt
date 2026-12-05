package kr.ac.campusroute.location

/** Keep provider clocks separate: a newer network fix must not discard a delayed GPS fix. */
class PreferredLocation {
    private val fixes = mutableMapOf<String, MapFix>()
    fun clear() = fixes.clear()
    fun accept(fix: MapFix) {
        if (fix.source !in listOf("gps", "network")) return
        if (fix.elapsedRealtimeMs > (fixes[fix.source]?.elapsedRealtimeMs ?: Long.MIN_VALUE)) fixes[fix.source] = fix
    }
    fun select(now: Long, gpsEnabled: Boolean, networkEnabled: Boolean, finePermission: Boolean): MapLocationState? {
        val candidates = listOfNotNull(
            fixes["gps"]?.takeIf { gpsEnabled && finePermission },
            fixes["network"]?.takeIf { networkEnabled }?.let { if (finePermission) it else it.copy(approximate = true) }
        )
        // Reported accuracy plus an age penalty; no averaging of unrelated coordinates.
        // Equal scores retain the GPS-first list order, avoiding arbitrary tie changes.
        val chosen = candidates.filter { usable(it, now) }
            .minByOrNull { it.accuracyMetres!! + (now-it.elapsedRealtimeMs)/1000.0 * AGE_PENALTY_METRES_PER_SECOND }
        if (chosen != null) return MapLocationState(LocationCondition.VALID, chosen, (now-chosen.elapsedRealtimeMs)/1000)
        val last = candidates.filter { it.elapsedRealtimeMs <= now }.maxByOrNull { it.elapsedRealtimeMs } ?: return null
        return MapLocationState(if (now-last.elapsedRealtimeMs > MAX_AGE_MS) LocationCondition.STALE else LocationCondition.UNCERTAIN,
            last, (now-last.elapsedRealtimeMs)/1000)
    }
    companion object {
        const val AGE_PENALTY_METRES_PER_SECOND = 2.0
        const val MAX_AGE_MS = 5000L
        const val MAX_ACCURACY_METRES = 30.0
        fun usable(fix: MapFix, now: Long) = !fix.approximate && fix.accuracyMetres != null &&
            fix.accuracyMetres <= MAX_ACCURACY_METRES && now-fix.elapsedRealtimeMs in 0..MAX_AGE_MS
    }
}
