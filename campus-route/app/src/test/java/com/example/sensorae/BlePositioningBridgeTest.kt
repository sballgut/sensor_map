package com.example.sensorae

import kr.ac.campusroute.positioning.BlePositionTracker
import kr.ac.campusroute.positioning.BlePositionView
import kr.ac.campusroute.positioning.MAX_MODEL_FILE_BYTES
import kr.ac.campusroute.positioning.haversineM
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** End to end through the real TeamBridge with SYNTHETIC observations and the shared fixture model. */
class BlePositioningBridgeTest {
    @get:Rule val folder = TemporaryFolder()

    private var running = true
    private val submitted = mutableListOf<TeamBridge.PositionEstimate>()

    private fun connected(): Pair<TeamBridge, BlePositioningBridge> {
        val release = File(folder.root, "synthetic-v1").apply { mkdirs() }
        File("../../tools/fixtures/knn_cases.synthetic.json").readText(Charsets.UTF_8).let {
            val model = com.google.gson.JsonParser.parseString(it).asJsonObject
                .getAsJsonObject("models").getAsJsonObject("spec_example")
            File(release, "model").writeText(model.toString())
        }
        File("../data/bundle/map.json").copyTo(File(release, "map"))
        val bridge = TeamBridge()
        val adapter = BlePositioningBridge(bridge, BlePositionTracker({ running }, { release })) { 0L }
        bridge.setListener(adapter)
        bridge.setPositionSink { submitted += it }
        return bridge to adapter
    }

    private fun observation(sensor: String, rssi: Int, elapsedNs: Long, mode: String = "evaluation") = Observation().apply {
        record_id = "synthetic-$sensor-$elapsedNs"; session_id = "synthetic-session"; this.mode = mode
        sensor_id = sensor; this.rssi = rssi; this.elapsed_ns = elapsedNs; utc_ms = 1_700_000_000_000L + elapsedNs / 1_000_000
        gps_lat = 0.0; gps_lon = 0.0 // GPS label must not influence the estimate
    }

    @Test fun windowIsEstimatedAndReturnedThroughPositionSink() {
        val (bridge, adapter) = connected()
        bridge.accept(observation("sensor 01", -64, 0L)) // first window: one sensor only
        bridge.accept(observation("sensor 07", -85, 1_000_000_000L))
        assertEquals(2, submitted.size)
        val estimate = submitted.last()
        assertEquals("synthetic-session", estimate.session_id)
        assertEquals(1_000_000_000L, estimate.elapsed_ns)
        assertEquals(1_700_000_001_000L, estimate.utc_ms)
        assertEquals("valid", estimate.status)
        assertEquals("synthetic-spec-example", estimate.model_version)
        assertTrue(haversineM(36.6290417, 127.4560834, estimate.latitude!!, estimate.longitude!!) <= 0.5)
        assertEquals(12.3, estimate.uncertainty_m!!, 0.1)
        assertTrue(adapter.tracker.state.value is BlePositionView.Estimated)
    }

    @Test fun guidanceWindowsNeverReachThePositionSink() {
        val (bridge, adapter) = connected()
        bridge.accept(observation("sensor 01", -64, 0L, mode = "guidance"))
        bridge.accept(observation("sensor 07", -85, 1_000_000_000L, mode = "guidance"))
        assertTrue(submitted.isEmpty())
        assertSame(BlePositionView.Inactive, adapter.tracker.state.value)
    }

    @Test fun stoppedCollectorNeverReachesThePositionSink() {
        val (bridge, adapter) = connected()
        running = false
        bridge.accept(observation("sensor 01", -64, 0L))
        assertTrue(submitted.isEmpty())
        assertSame(BlePositionView.Inactive, adapter.tracker.state.value)
    }

    @Test fun unknownEstimateIsSubmittedWithoutCoordinates() {
        val (bridge, _) = connected()
        bridge.accept(observation("sensor 01", -40, 0L))
        val estimate = submitted.single()
        assertEquals("unknown", estimate.status)
        assertNull(estimate.latitude); assertNull(estimate.longitude); assertNull(estimate.uncertainty_m)
    }

    @Test fun modelSizeLimitMatchesInstaller() {
        assertEquals(ReleaseInstaller.MAX_ASSET_BYTES, MAX_MODEL_FILE_BYTES)
    }
}
