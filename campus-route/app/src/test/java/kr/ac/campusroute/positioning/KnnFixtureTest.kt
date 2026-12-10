package kr.ac.campusroute.positioning

import com.example.sensorae.SensorIdentity
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Reads the SYNTHETIC shared fixture also read by tools/test_ble_positioning.py,
 * so the phone and PC implementations are checked against the same cases.
 */
class KnnFixtureTest {
    private val fixture: JsonObject =
        JsonParser.parseString(File("../../tools/fixtures/knn_cases.synthetic.json").readText(Charsets.UTF_8)).asJsonObject
    private val tolerance = fixture.getAsJsonObject("tolerance")
    private val positionTolM = tolerance["position_m"].asDouble
    private val uncertaintyTolM = tolerance["uncertainty_m"].asDouble
    private val distanceTolDb = tolerance["distance_db"].asDouble
    private val origin = fixture.getAsJsonObject("origin").let { GeoOrigin(it["latitude"].asDouble, it["longitude"].asDouble) }
    private val models = fixture.getAsJsonObject("models").entrySet().associate { (name, value) -> name to parseKnnModel(value.toString()) }

    private fun JsonElement?.isNull() = this == null || isJsonNull

    @Test fun knnCasesMatchFixture() {
        val cases = fixture.getAsJsonArray("knn_cases")
        assertTrue("fixture has no knn_cases", cases.size() > 0)
        for (element in cases) {
            val case = element.asJsonObject
            val name = case["name"].asString
            val pattern = RssiPattern(0L, case.getAsJsonArray("pattern").map {
                val s = it.asJsonObject
                PatternSensor(s["sensor_id"].asString, s["rssi_median"].asDouble, 1, 0L)
            })
            val expected = case.getAsJsonObject("expected")
            val actual = estimateKnn(models.getValue(case["model"].asString), pattern, origin)
            if (expected["status"].asString == "no_model") {
                assertNull("$name: no estimate expected", actual)
                continue
            }
            assertNotNull("$name: estimate expected", actual); actual!!
            assertEquals("$name status", expected["status"].asString, actual.status.wire)
            if (expected["latitude"].isNull()) {
                assertNull("$name latitude", actual.latitude); assertNull("$name longitude", actual.longitude)
                assertNull("$name uncertainty", actual.uncertaintyM)
            } else {
                val offset = haversineM(expected["latitude"].asDouble, expected["longitude"].asDouble, actual.latitude!!, actual.longitude!!)
                assertTrue("$name position off by $offset m", offset <= positionTolM)
                assertEquals("$name uncertainty", expected["uncertainty_m"].asDouble, actual.uncertaintyM!!, uncertaintyTolM)
            }
            assertEquals("$name neighbors", expected.getAsJsonArray("neighbors").map { it.asInt }, actual.neighbors)
            if (expected["distances_db"].isNull()) {
                assertTrue("$name: no compared distances", actual.distancesDb.all { it == null })
            } else {
                val want = expected.getAsJsonArray("distances_db")
                assertEquals("$name distance count", want.size(), actual.distancesDb.size)
                want.forEachIndexed { i, d ->
                    if (d.isJsonNull) assertNull("$name distance $i", actual.distancesDb[i])
                    else assertEquals("$name distance $i", d.asDouble, actual.distancesDb[i]!!, distanceTolDb)
                }
            }
            assertEquals("$name received", expected["received_count"].asInt, actual.receivedCount)
            assertEquals("$name ignored", expected["ignored_sensor_count"].asInt, actual.ignoredSensorCount)
            assertEquals("$name model version", models.getValue(case["model"].asString).modelVersion, actual.modelVersion)
        }
    }

    @Test fun patternCasesMatchFixture() {
        val cases = fixture.getAsJsonArray("pattern_cases")
        assertTrue("fixture has no pattern_cases", cases.size() > 0)
        for (element in cases) {
            val case = element.asJsonObject
            val name = case["name"].asString
            val readings = case.getAsJsonArray("observations").map {
                val o = it.asJsonObject
                BleReading(o["sensor_id"].takeUnless { e -> e.isNull() }?.asString, o["rssi"].asInt, o["elapsed_ns"].asLong)
            }
            val actual = buildRssiPattern(readings, case["end_ms"].asLong)
            val expected = case.getAsJsonObject("expected")
            assertEquals("$name window end", expected["window_end_ms"].asLong, actual.windowEndMs)
            val want = expected.getAsJsonArray("sensors").map {
                val s = it.asJsonObject
                PatternSensor(s["sensor_id"].asString, s["rssi_median"].asDouble, s["count"].asInt, s["age_ms"].asLong)
            }
            assertEquals("$name sensors", want, actual.sensors)
        }
    }

    @Test fun sensorIdCasesMatchJavaSensorIdentity() {
        val cases = fixture.getAsJsonArray("sensor_id_cases")
        assertTrue("fixture has no sensor_id_cases", cases.size() > 0)
        for (element in cases) {
            val case = element.asJsonObject
            val input = case["input"].takeUnless { it.isNull() }?.asString
            val expected = case["expected"].takeUnless { it.isNull() }?.asString
            assertEquals("input ${input?.let { "\"" + it.map { c -> if (c.code < 0x20 || c.code > 0x7e) "\\u%04x".format(c.code) else c.toString() }.joinToString("") + "\"" }}",
                expected, SensorIdentity.normalize(input))
        }
    }
}
