package kr.ac.campusroute.positioning

import com.example.sensorae.Observation
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import com.example.sensorae.RssiPattern as JavaRssiPattern

/**
 * A's android RssiPattern.java (copied into this app at build time) and B's Kotlin [buildRssiPattern]
 * must give the same pattern. Both are checked against the pattern_cases of the SYNTHETIC shared
 * fixture, which tools/test_ble_positioning.py also reads, and against each other.
 */
class RssiPatternParityTest {
    private val cases = JsonParser.parseString(File("../../tools/fixtures/knn_cases.synthetic.json").readText(Charsets.UTF_8))
        .asJsonObject.getAsJsonArray("pattern_cases").map { it.asJsonObject }

    private fun expected(case: JsonObject): RssiPattern {
        val e = case.getAsJsonObject("expected")
        return RssiPattern(e["window_end_ms"].asLong, e.getAsJsonArray("sensors").map {
            val s = it.asJsonObject
            PatternSensor(s["sensor_id"].asString, s["rssi_median"].asDouble, s["count"].asInt, s["age_ms"].asLong)
        })
    }

    private fun observations(case: JsonObject) = case.getAsJsonArray("observations").map {
        val o = it.asJsonObject
        Observation().apply {
            sensor_id = o["sensor_id"].takeUnless { e -> e.isJsonNull }?.asString
            rssi = o["rssi"].asInt
            elapsed_ns = o["elapsed_ns"].asLong
        }
    }

    private fun JavaRssiPattern.asKotlin() =
        RssiPattern(window_end_ms, sensors.map { PatternSensor(it.sensor_id, it.rssi_median, it.count, it.age_ms) })

    @Test fun javaAndKotlinPatternsMatchTheSharedFixtureAndEachOther() {
        assertTrue("fixture has too few pattern_cases", cases.size >= 5)
        for (case in cases) {
            val name = case["name"].asString
            val endMs = case["end_ms"].asLong
            val rows = observations(case)
            val java = JavaRssiPattern.from(ArrayList(rows), endMs).asKotlin()
            val kotlin = buildRssiPattern(rows.map { BleReading(it.sensor_id, it.rssi, it.elapsed_ns) }, endMs)
            assertEquals("$name: Java RssiPattern vs fixture", expected(case), java)
            assertEquals("$name: Kotlin buildRssiPattern vs Java RssiPattern", java, kotlin)
            // Exact equality is intended (no tolerance): medians are halves of integers.
            java.sensors.zip(kotlin.sensors).forEach { (a, b) ->
                assertEquals("$name ${a.sensorId} median bits", a.rssiMedian.toRawBits(), b.rssiMedian.toRawBits())
            }
        }
    }
}
