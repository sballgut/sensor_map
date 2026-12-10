package kr.ac.campusroute.positioning

import com.example.sensorae.Observation
import com.example.sensorae.RssiPattern
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/** Modes where BLE positioning runs (B_TASK.md 3.1). Guidance never estimates. */
val ESTIMATED_MODES: Set<String> = setOf("collection", "evaluation")

/** A comparison estimate older than this is no longer shown ("BLE 추정 없음"). */
const val ESTIMATE_EXPIRY_NS = 15_000_000_000L

/**
 * Screen state for the comparison display only. It is deliberately not a location type of the
 * guidance code (MapLocationState), so it cannot be fed to location policy, route progress or
 * recording.
 */
sealed interface BlePositionView {
    data object Inactive : BlePositionView

    data class ModelMissing(val sessionId: String, val mode: String, val reason: String) : BlePositionView

    data class Estimated(
        val sessionId: String,
        val mode: String,
        val utcMs: Long,
        val elapsedNs: Long,
        val estimate: BleEstimate,
        /** Tracker clock when this estimate was made; used for expiry only. */
        val computedAtNs: Long,
    ) : BlePositionView
}

/** Android-free copy of TeamBridge.PositionEstimate. Coordinates/uncertainty null when unknown. */
data class PositionRecord(
    val sessionId: String,
    val utcMs: Long,
    val elapsedNs: Long,
    val latitude: Double?,
    val longitude: Double?,
    val uncertaintyM: Double?,
    val status: String,
    /** `model_version` of model.json; null when the file has none (never invented). */
    val modelVersion: String?,
)

/**
 * Runs BLE KNN on collector windows. [onWindow] is called only from the collector's single
 * inference thread; [currentFor] from the main thread. State writes from [currentFor] use
 * compare-and-set so a newer estimate is never overwritten by a stale clear.
 */
class BlePositionTracker(
    private val isRunning: () -> Boolean,
    private val activeDirectory: () -> File?,
    private val loadModel: (File?) -> LoadedModel = { loadInstalledModel(it) },
) {
    private val mutable = MutableStateFlow<BlePositionView>(BlePositionView.Inactive)
    val state: StateFlow<BlePositionView> = mutable.asStateFlow()

    // Installed release directories are immutable, so the parsed model is cached by directory.
    private var cachedDirectory: File? = null
    private var cached: LoadedModel? = null

    /**
     * Returns the record to submit through TeamBridge, or null when nothing is estimated
     * (not running, not a collection/evaluation window, or model missing).
     */
    fun onWindow(observations: List<Observation>, nowNs: Long): PositionRecord? {
        val last = latest(observations)
        val sessionId = last?.session_id
        val mode = last?.mode
        if (last == null || sessionId.isNullOrEmpty() || mode == null || mode !in ESTIMATED_MODES || !isRunning()) {
            mutable.value = BlePositionView.Inactive
            return null
        }
        if (!sameSession(mutable.value, sessionId, mode)) mutable.value = BlePositionView.Inactive
        val loaded = modelFor(activeDirectory())
        val window = observations.filter { it.session_id == sessionId && it.mode == mode }
        // Drop RSSI outside the model's range (server/knn/train.py), then A's pattern (B_TASK.md 2.2).
        // The window still ends at the newest observation of the window, whatever its RSSI.
        val pattern = RssiPattern.from(keepUsableRssi(window), last.elapsed_ns / 1_000_000L)
        val ready = loaded as? LoadedModel.Ready
        val estimate = ready?.let { estimateKnn(it.model, pattern.medians(), it.origin) }
        if (!isRunning()) {
            // Collection stopped while this window was being computed.
            mutable.value = BlePositionView.Inactive
            return null
        }
        if (ready == null || estimate == null) {
            val reason = (loaded as? LoadedModel.Missing)?.reason ?: "model 지문 0개"
            mutable.value = BlePositionView.ModelMissing(sessionId, mode, reason)
            return null
        }
        mutable.value = BlePositionView.Estimated(sessionId, mode, last.utc_ms, last.elapsed_ns, estimate, nowNs)
        return PositionRecord(
            sessionId = sessionId,
            utcMs = last.utc_ms,
            elapsedNs = last.elapsed_ns,
            latitude = estimate.latitude,
            longitude = estimate.longitude,
            uncertaintyM = estimate.uncertaintyM,
            status = estimate.status.wire,
            modelVersion = ready.model.modelVersion,
        )
    }

    /**
     * State to show now. Clears (to [BlePositionView.Inactive]) when collection is stopped, the
     * session changed, or the last estimate is older than [ESTIMATE_EXPIRY_NS]. TeamBridge stops
     * calling back after a stop, so this check is what removes the last estimate from the screen.
     */
    fun currentFor(nowNs: Long, running: Boolean, sessionId: String?): BlePositionView {
        val value = mutable.value
        val keep = when (value) {
            BlePositionView.Inactive -> true
            is BlePositionView.ModelMissing -> running && value.sessionId == sessionId
            is BlePositionView.Estimated ->
                running && value.sessionId == sessionId && nowNs - value.computedAtNs in 0..ESTIMATE_EXPIRY_NS
        }
        if (keep) return value
        mutable.compareAndSet(value, BlePositionView.Inactive)
        return BlePositionView.Inactive
    }

    private fun modelFor(directory: File?): LoadedModel {
        val previous = cached
        if (previous != null && directory == cachedDirectory) return previous
        val loaded = loadModel(directory)
        cachedDirectory = directory
        cached = loaded
        return loaded
    }

    private companion object {
        /** KNN input: sensor ID -> `rssi_median` only (no count, age or any GPS field). */
        fun RssiPattern.medians(): Map<String, Double> =
            sensors.associateTo(LinkedHashMap()) { it.sensor_id to it.rssi_median }

        /** Newest observation by elapsed time; on a tie the later one in the list (the window end). */
        fun latest(observations: List<Observation>): Observation? {
            var best: Observation? = null
            for (item in observations) if (best == null || item.elapsed_ns >= best.elapsed_ns) best = item
            return best
        }

        fun sameSession(value: BlePositionView, sessionId: String, mode: String) = when (value) {
            BlePositionView.Inactive -> true
            is BlePositionView.ModelMissing -> value.sessionId == sessionId && value.mode == mode
            is BlePositionView.Estimated -> value.sessionId == sessionId && value.mode == mode
        }
    }
}
