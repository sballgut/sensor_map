package kr.ac.campusroute.routing

/** Agreed guidance and map-bundle thresholds. Use these instead of repeating the numbers. */
object GuidanceCriteria {
    /** Farther than this from every walkable edge, no route is calculated. */
    const val MAX_START_DISTANCE_METRES = 30.0

    const val ARRIVAL_MAX_ACCURACY_METRES = 20.0
    const val ARRIVAL_END_RADIUS_METRES = 15.0
    const val ARRIVAL_MAX_REMAINING_METRES = 20.0
    const val ARRIVAL_CONSECUTIVE_FIXES = 2

    /** Off route means farther than max(this, the fix's accuracy radius) from the line. */
    const val OFF_ROUTE_MIN_DISTANCE_METRES = 20.0
    const val OFF_ROUTE_CONSECUTIVE_FIXES = 3

    /** A valid fix comes from this provider, within this age and accuracy radius (inclusive). */
    const val VALID_FIX_SOURCE = "gps"
    // PreferredLocation selects network only when no usable GPS is available.
    const val FALLBACK_FIX_SOURCE = "network"
    const val VALID_FIX_MAX_AGE_MS = 5_000L
    const val VALID_FIX_MAX_ACCURACY_METRES = 30.0

    const val BUNDLE_MAX_FILE_BYTES = 20L * 1024 * 1024
    const val BUNDLE_MAX_TOTAL_BYTES = 80L * 1024 * 1024
}
