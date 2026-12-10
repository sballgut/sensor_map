package kr.ac.campusroute.positioning

import com.example.sensorae.Observation
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.File

/** SYNTHETIC shared fixture (also read by tools/test_ble_positioning.py). Paths are relative to app/. */
internal object BleTestSupport {
    val fixture: JsonObject by lazy {
        JsonParser.parseString(File("../../tools/fixtures/knn_cases.synthetic.json").readText(Charsets.UTF_8)).asJsonObject
    }
    val mapFile = File("../data/bundle/map.json")

    fun modelJson(name: String = "spec_example"): JsonObject = fixture.getAsJsonObject("models").getAsJsonObject(name).deepCopy()

    fun knnCase(index: Int): JsonObject = fixture.getAsJsonArray("knn_cases")[index].asJsonObject

    /** Writes an installed-style release folder (`model`, `map`; no extension) named [version]. */
    fun release(parent: File, version: String, model: String = modelJson().toString()): File {
        val directory = File(parent, version).apply { mkdirs() }
        File(directory, "model").writeText(model, Charsets.UTF_8)
        mapFile.copyTo(File(directory, "map"), overwrite = true)
        return directory
    }

    /** A SYNTHETIC collector observation (A's Observation) with only the fields the tracker reads. */
    fun observation(sessionId: String?, mode: String?, sensorId: String?, rssi: Int, utcMs: Long, elapsedNs: Long) =
        Observation().apply {
            session_id = sessionId; this.mode = mode; sensor_id = sensorId
            this.rssi = rssi; utc_ms = utcMs; elapsed_ns = elapsedNs
        }

    /** One observation per pattern sensor at the same instant, so each median equals its RSSI. */
    fun observations(
        case: JsonObject,
        sessionId: String = "synthetic-session-1",
        mode: String = "evaluation",
        elapsedNs: Long = 50_000_000_000L,
        utcMs: Long = 1_700_000_000_000L,
    ): List<Observation> = case.getAsJsonArray("pattern").map {
        val sensor = it.asJsonObject
        observation(sessionId, mode, sensor["sensor_id"].asString, sensor["rssi_median"].asInt, utcMs, elapsedNs)
    }
}
