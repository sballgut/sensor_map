package kr.ac.campusroute.routing

/** Agreed guidance and map-bundle thresholds. Use these instead of repeating the numbers. */
object GuidanceCriteria {
    /**
     * Departure has no distance limit: a straight approach joins the nearest walkway. When that walkway
     * does not reach the destination, other walkways at most this much farther than the nearest are tried.
     */
    const val APPROACH_SLACK_METRES = 30.0
    /** At most this many walkways are tried for one departure. */
    const val APPROACH_MAX_CANDIDATES = 8
    /** Closer than this to a walkway counts as standing on it; no approach segment is added. */
    const val ON_WALKWAY_METRES = 0.01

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

    /** Shared routes: within this distance of the shared line, guidance starts at the closest point on it. */
    const val SHARED_ENTRY_MAX_OFFSET_METRES = 30.0
    /** While approaching a shared route, coming within this distance of its start switches to the shared route. */
    const val SHARED_START_SWITCH_METRES = 30.0
    /** The approach ends on a walkway at most this far from the shared start; with none that close, no approach is planned. */
    const val SHARED_START_TO_WALKWAY_METRES = 30.0
    /** A coordinate (polyline) route must end within this distance of its destination's node. */
    const val SHARED_POLYLINE_END_TO_DESTINATION_METRES = 30.0
    /** The most shared routes kept on the phone. */
    const val SHARED_MAX_STORED_ROUTES = 100

    const val BUNDLE_MAX_FILE_BYTES = 20L * 1024 * 1024
    const val BUNDLE_MAX_TOTAL_BYTES = 80L * 1024 * 1024
}
