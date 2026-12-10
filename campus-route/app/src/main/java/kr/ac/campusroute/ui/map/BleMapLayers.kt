package kr.ac.campusroute.ui.map

/**
 * What the comparison layer shows (B_TASK.md 3.2). Display only: it is deliberately not a
 * location type of the guidance code (MapFix / MapLocationState), so it cannot be fed to location
 * policy, route progress or recording. Built only by BleComparisonSource.kt.
 */
sealed interface BleComparison {
    /** Evaluation is running but there is nothing to draw; [reason] is shown after "BLE 추정 없음". */
    data class NoEstimate(val reason: String) : BleComparison

    /** A BLE estimate for the map. [uncertainReason] is non-null for an uncertain estimate. */
    data class Marker(
        val latitude: Double,
        val longitude: Double,
        val rangeM: Double,
        val uncertainReason: String?,
        /** Collector clock (elapsedRealtime, ms) of the window end the estimate was made for. */
        val windowEndElapsedMs: Long,
    ) : BleComparison {
        val uncertain: Boolean get() = uncertainReason != null
    }
}

/**
 * BLE layers of the 2D map: the reception-zone overlay (B_TASK.md 3.3, off by default) and the
 * comparison display. Only the home and route-preview maps pass [enabled] layers; guidance and the
 * other map screens keep [Off] and never show either.
 */
data class BleMapLayers(
    val enabled: Boolean,
    val coverageVisible: Boolean,
    val onCoverageToggle: () -> Unit,
    /** null: evaluation is not running, so nothing is shown. */
    val comparison: BleComparison?,
) {
    val coverageOn: Boolean get() = enabled && coverageVisible

    companion object {
        val Off = BleMapLayers(enabled = false, coverageVisible = false, onCoverageToggle = {}, comparison = null)
    }
}
