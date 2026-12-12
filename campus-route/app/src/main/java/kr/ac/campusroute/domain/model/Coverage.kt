package kr.ac.campusroute.domain.model

/** BLE reception zone of map.json `coverage` (B_TASK.md 2.6). Places in no zone are unsurveyed. */
enum class CoverageLevel(val json: String) {
    AVAILABLE("available"), UNSTABLE("unstable"), NONE("none");

    companion object {
        fun fromJson(value: String?): CoverageLevel? = entries.firstOrNull { it.json == value }
    }
}

/** WGS84 degrees as written in map.json; converted to local metres only when drawn. */
data class LatLon(val latitude: Double, val longitude: Double)

/** One coverage shape: the outline is a closed ring given without repeating the first point. */
data class CoverageZone(val level: CoverageLevel, val outline: List<LatLon>) {
    init { require(outline.size >= 3) { "coverage outline needs at least 3 points" } }
}
