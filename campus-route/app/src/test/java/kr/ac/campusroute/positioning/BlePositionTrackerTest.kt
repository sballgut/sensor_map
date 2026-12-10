package kr.ac.campusroute.positioning

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class BlePositionTrackerTest {
    @get:Rule val folder = TemporaryFolder()

    private var running = true
    private var directory: File? = null
    private var loads = 0

    private fun tracker(isRunning: () -> Boolean = { running }) = BlePositionTracker(
        isRunning = isRunning,
        activeDirectory = { directory },
        loadModel = { loads++; loadInstalledModel(it) },
    )

    private fun installed(version: String = "synthetic-v1", model: String = BleTestSupport.modelJson().toString()) =
        BleTestSupport.release(folder.root, version, model).also { directory = it }

    private val row1 get() = BleTestSupport.knnCase(0)
    private val now = 100_000_000_000L

    @Test fun specRowsMatchFixtureThroughTracker() {
        installed()
        val tracker = tracker()
        for (index in 0..2) {
            val case = BleTestSupport.knnCase(index)
            val expected = case.getAsJsonObject("expected")
            val record = tracker.onWindow(BleTestSupport.observations(case), now)
            assertNotNull(case["name"].asString, record); record!!
            assertEquals(expected["status"].asString, record.status)
            if (expected["latitude"].isJsonNull) {
                assertNull(record.latitude); assertNull(record.longitude); assertNull(record.uncertaintyM)
            } else {
                val offset = haversineM(expected["latitude"].asDouble, expected["longitude"].asDouble, record.latitude!!, record.longitude!!)
                assertTrue("position off by $offset m", offset <= 0.5)
                assertEquals(expected["uncertainty_m"].asDouble, record.uncertaintyM!!, 0.1)
            }
            assertTrue(tracker.state.value is BlePositionView.Estimated)
        }
        assertEquals("one load for one installed version", 1, loads)
    }

    @Test fun recordFieldsComeFromNewestObservationOfWindow() {
        installed()
        fun obs(sensor: String, rssi: Int, utcMs: Long, elapsedNs: Long) =
            BleTestSupport.observation("s1", "collection", sensor, rssi, utcMs, elapsedNs)
        val older = obs("sensor 01", -64, 1_000L, 40_000_000_000L)
        val tieFirst = obs("sensor 07", -85, 2_000L, 45_000_000_000L)
        val tieLast = obs("sensor 07", -85, 3_000L, 45_000_000_000L)
        val record = tracker().onWindow(listOf(older, obs("sensor 07", -85, 2_500L, 45_000_000_000L), tieFirst, tieLast), now)!!
        assertEquals("s1", record.sessionId)
        assertEquals(3_000L, record.utcMs)
        assertEquals(45_000_000_000L, record.elapsedNs)
        assertEquals("synthetic-spec-example", record.modelVersion)
    }

    @Test fun absentModelVersionStaysNull() {
        installed(model = BleTestSupport.modelJson().apply { remove("model_version") }.toString())
        val record = tracker().onWindow(BleTestSupport.observations(row1), now)!!
        assertNull(record.modelVersion)
        assertEquals("valid", record.status)
    }

    @Test fun guidanceWindowsAreNeitherEstimatedNorShown() {
        installed()
        val tracker = tracker()
        tracker.onWindow(BleTestSupport.observations(row1, mode = "evaluation"), now)
        assertNull(tracker.onWindow(BleTestSupport.observations(row1, mode = "guidance"), now))
        assertSame(BlePositionView.Inactive, tracker.state.value)
        assertNull(tracker.onWindow(BleTestSupport.observations(row1, mode = "unknown-mode"), now))
        assertEquals("guidance never loads the model", 1, loads)
    }

    @Test fun stoppedCollectorIsNeitherEstimatedNorShown() {
        installed()
        running = false
        val tracker = tracker()
        assertNull(tracker.onWindow(BleTestSupport.observations(row1), now))
        assertSame(BlePositionView.Inactive, tracker.state.value)
        assertEquals(0, loads)
    }

    @Test fun stopDuringComputationDropsTheResult() {
        installed()
        var calls = 0
        val tracker = tracker(isRunning = { calls++ == 0 })
        assertNull(tracker.onWindow(BleTestSupport.observations(row1), now))
        assertSame(BlePositionView.Inactive, tracker.state.value)
    }

    @Test fun modelMissingSubmitsNothing() {
        val tracker = tracker()
        assertNull(tracker.onWindow(BleTestSupport.observations(row1), now))
        val state = tracker.state.value as BlePositionView.ModelMissing
        assertTrue(state.reason.contains("묶음 없음"))
        installed(model = BleTestSupport.modelJson().apply { remove("missing_rssi") }.toString())
        assertNull(tracker.onWindow(BleTestSupport.observations(row1), now))
        assertTrue((tracker.state.value as BlePositionView.ModelMissing).reason.contains("missing_rssi"))
    }

    @Test fun newSessionOrModeClearsPreviousEstimate() {
        installed()
        val tracker = tracker()
        tracker.onWindow(BleTestSupport.observations(row1, sessionId = "s1", mode = "evaluation"), now)
        assertEquals("s1", (tracker.state.value as BlePositionView.Estimated).sessionId)
        directory = null // next session sees no model
        tracker.onWindow(BleTestSupport.observations(row1, sessionId = "s2", mode = "collection"), now)
        val state = tracker.state.value
        assertTrue("old estimate must not survive: $state", state is BlePositionView.ModelMissing)
        assertEquals("s2", (state as BlePositionView.ModelMissing).sessionId)
    }

    @Test fun observationsOfOtherSessionsAreIgnored() {
        installed()
        val stray = BleTestSupport.observation("old", "evaluation", "sensor 02", -76, 0L, 49_000_000_000L)
        val record = tracker().onWindow(listOf(stray) + BleTestSupport.observations(row1, sessionId = "s1"), now)!!
        val expected = row1.getAsJsonObject("expected")
        // Counting the stray sensor 02 reading would move the estimate away from spec row 1.
        val offset = haversineM(expected["latitude"].asDouble, expected["longitude"].asDouble, record.latitude!!, record.longitude!!)
        assertTrue("position off by $offset m", offset <= 0.5)
        assertEquals("s1", record.sessionId)
    }

    @Test fun patternComesFromAsRssiPatternWithTheNewestObservationAsWindowEnd() {
        installed()
        // Spec row 1 (sensor 01 -64, sensor 07 -85) as medians of real windows: an even count
        // (-60, -68 -> -64), a packet exactly 10 s before the newest one (inside), and one 1 ms
        // earlier (outside, would pull the median away). GPS fields are set and must not matter.
        val end = 60_000_000_000L
        fun obs(sensor: String, rssi: Int, elapsedNs: Long) =
            BleTestSupport.observation("s1", "evaluation", sensor, rssi, 1_000L, elapsedNs).apply {
                gps_lat = 0.0; gps_lon = 0.0; gps_accuracy = 1.0; gps_age_ms = 0L; gps_provider = "gps"
            }
        val window = listOf(
            obs("sensor 01", -60, end - 3_000_000_000L),
            obs("sensor 01", -68, end - 10_000_000_000L),
            obs("sensor 01", -20, end - 10_001_000_000L),
            obs("sensor 07", -85, end),
        )
        val record = tracker().onWindow(window, now)!!
        val expected = row1.getAsJsonObject("expected")
        val offset = haversineM(expected["latitude"].asDouble, expected["longitude"].asDouble, record.latitude!!, record.longitude!!)
        assertTrue("position off by $offset m", offset <= 0.5)
        assertEquals(expected["uncertainty_m"].asDouble, record.uncertaintyM!!, 0.1)
        assertEquals("valid", record.status)
    }

    @Test fun weakOnlyWindowIsUnknownThroughTheTracker() {
        installed()
        // Fixture case "only weak sensors heard": every packet is below BLE_RSSI_MIN.
        val case = BleTestSupport.fixture.getAsJsonArray("rssi_filter_cases")[2].asJsonObject
        val window = case.getAsJsonArray("observations").map {
            val o = it.asJsonObject
            BleTestSupport.observation("s1", "evaluation", o["sensor_id"].asString, o["rssi"].asInt, 7_000L, o["elapsed_ns"].asLong)
        }
        val record = tracker().onWindow(window, now)!!
        assertEquals("unknown", record.status)
        assertNull(record.latitude); assertNull(record.uncertaintyM)
        // The window still ends at its newest packet, even though that packet was dropped.
        assertEquals(49_000_000_000L, record.elapsedNs)
        assertEquals(0, ((tracker().also { it.onWindow(window, now) }.state.value as BlePositionView.Estimated).estimate.receivedCount))
    }

    @Test fun weakPacketOfAHeardSensorIsLeftOutOfItsMedian() {
        installed()
        // Spec row 1 plus a -110 packet of sensor 01: unfiltered the median would be -87, not -64.
        val window = BleTestSupport.observations(row1) +
            BleTestSupport.observation("synthetic-session-1", "evaluation", "sensor 01", -110, 1_700_000_000_000L, 49_000_000_000L)
        val record = tracker().onWindow(window, now)!!
        val expected = row1.getAsJsonObject("expected")
        val offset = haversineM(expected["latitude"].asDouble, expected["longitude"].asDouble, record.latitude!!, record.longitude!!)
        assertTrue("position off by $offset m", offset <= 0.5)
    }

    @Test fun modelIsReloadedOnlyWhenInstalledVersionChanges() {
        installed("v1")
        val tracker = tracker()
        tracker.onWindow(BleTestSupport.observations(row1), now)
        tracker.onWindow(BleTestSupport.observations(row1), now)
        assertEquals(1, loads)
        installed("v2", BleTestSupport.modelJson().apply { addProperty("model_version", "synthetic-v2") }.toString())
        assertEquals("synthetic-v2", tracker.onWindow(BleTestSupport.observations(row1), now)!!.modelVersion)
        assertEquals(2, loads)
        directory = File(folder.root, "v1") // rollback
        assertEquals("synthetic-spec-example", tracker.onWindow(BleTestSupport.observations(row1), now)!!.modelVersion)
        assertEquals(3, loads)
    }

    @Test fun screenStateClearsOnStopSessionChangeAndExpiry() {
        installed()
        val tracker = tracker()
        val session = "synthetic-session-1"
        tracker.onWindow(BleTestSupport.observations(row1), now)
        assertTrue(tracker.currentFor(now + ESTIMATE_EXPIRY_NS, true, session) is BlePositionView.Estimated)
        assertSame(BlePositionView.Inactive, tracker.currentFor(now + ESTIMATE_EXPIRY_NS + 1, true, session))
        assertSame(BlePositionView.Inactive, tracker.state.value)

        tracker.onWindow(BleTestSupport.observations(row1), now)
        assertSame(BlePositionView.Inactive, tracker.currentFor(now, false, session))
        assertSame(BlePositionView.Inactive, tracker.state.value)

        tracker.onWindow(BleTestSupport.observations(row1), now)
        assertSame(BlePositionView.Inactive, tracker.currentFor(now, true, "another-session"))

        directory = null
        tracker.onWindow(BleTestSupport.observations(row1), now)
        assertTrue(tracker.currentFor(now, true, session) is BlePositionView.ModelMissing)
        assertSame(BlePositionView.Inactive, tracker.currentFor(now, false, session))
    }
}
