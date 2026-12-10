package com.example.sensorae

import android.content.Context
import android.os.SystemClock
import kotlinx.coroutines.flow.StateFlow
import kr.ac.campusroute.positioning.BlePositionTracker
import kr.ac.campusroute.positioning.BlePositionView
import kr.ac.campusroute.positioning.PositionRecord
import kr.ac.campusroute.positioning.WindowObservation

/**
 * The single TeamBridge listener of the integrated app (docs/INTEGRATION.md 5: one shared adapter;
 * observation windows go to B, heading is the slot for D). Lives in this package only to read the
 * collector's package-private state; android/ is not changed and never calls this class.
 *
 * Threads: TeamBridge calls [onObservationWindow] on CollectionEngine's single inference executor,
 * outside its monitor, so pattern building, model loading and KNN never run on the main thread.
 * Results go back through A's PositionSink, which records them only for a running, consented,
 * non-guidance session. BLE estimates never reach guidance location, route progress or recording.
 */
class BlePositioningBridge internal constructor(
    private val bridge: TeamBridge,
    val tracker: BlePositionTracker,
    private val clockNs: () -> Long,
) : TeamBridge.Listener {

    override fun onObservationWindow(observations: List<Observation>) {
        val record = tracker.onWindow(observations.map { it.toWindow() }, clockNs()) ?: return
        bridge.submitPosition(record.toPositionEstimate())
    }

    /** Slot for D (walking direction). D-2 uses its own heading sensor today, so nothing is forwarded. */
    override fun onHeading(state: HeadingTracker.HeadingState?) = Unit

    companion object {
        private class Installed(val engine: CollectionEngine, val adapter: BlePositioningBridge)

        @Volatile private var installed: Installed? = null

        /** Called once from CampusApplication.onCreate. Builds no scanner and starts no GPS. */
        @JvmStatic
        fun install(context: Context) {
            synchronized(this) {
                if (installed != null) return
                val engine = CollectionEngine.get(context)
                val tracker = BlePositionTracker(
                    isRunning = { engine.running },
                    activeDirectory = { engine.releases.activeDirectory() },
                )
                val adapter = BlePositioningBridge(engine.bridge, tracker) { SystemClock.elapsedRealtimeNanos() }
                engine.bridge.setListener(adapter)
                installed = Installed(engine, adapter)
            }
        }

        /** Raw estimate stream for the comparison layer; null before [install]. */
        @JvmStatic
        fun state(): StateFlow<BlePositionView>? = installed?.adapter?.tracker?.state

        /**
         * Main thread only. Current comparison state, cleared when collection stopped, the session
         * changed or the estimate is older than 15 s.
         */
        @JvmStatic
        fun current(): BlePositionView {
            val current = installed ?: return BlePositionView.Inactive
            val engine = current.engine
            return current.adapter.tracker.currentFor(SystemClock.elapsedRealtimeNanos(), engine.running, engine.sessionId)
        }

        /**
         * Main thread only. True while the collector runs an evaluation session, the only mode
         * where the map shows the BLE comparison (B_TASK.md 3.2). start() writes activeMode before
         * the volatile running flag, so running is read first.
         */
        @JvmStatic
        fun evaluationRunning(): Boolean {
            val engine = installed?.engine ?: return false
            return engine.running && engine.activeMode == "evaluation"
        }

        internal fun Observation.toWindow() =
            WindowObservation(session_id, mode, sensor_id, rssi, utc_ms, elapsed_ns)

        internal fun PositionRecord.toPositionEstimate() = TeamBridge.PositionEstimate().also {
            it.session_id = sessionId
            it.utc_ms = utcMs
            it.elapsed_ns = elapsedNs
            it.latitude = latitude
            it.longitude = longitude
            it.uncertainty_m = uncertaintyM
            it.status = status
            it.model_version = modelVersion
        }
    }
}
