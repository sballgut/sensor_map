package kr.ac.campusroute.positioning

import kr.ac.campusroute.data.repository.checkBundle
import kr.ac.campusroute.data.repository.loadBundle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Every unusable model becomes "model missing" (LoadedModel.Missing) instead of an exception. */
class BundleModelLoaderTest {
    @get:Rule val folder = TemporaryFolder()

    private fun missing(result: LoadedModel): LoadedModel.Missing {
        assertTrue("expected Missing, got $result", result is LoadedModel.Missing)
        return result as LoadedModel.Missing
    }

    @Test fun readsModelAndMapOriginFromInstalledNames() {
        val result = loadInstalledModel(BleTestSupport.release(folder.root, "synthetic-v1"))
        assertTrue(result is LoadedModel.Ready)
        result as LoadedModel.Ready
        assertEquals("synthetic-v1", result.version)
        assertEquals(GeoOrigin(36.6285, 127.4565), result.origin)
        assertEquals("synthetic-spec-example", result.model.modelVersion)
        assertEquals(4, result.model.fingerprints.size)
    }

    @Test fun noInstalledBundleIsModelMissing() {
        val result = missing(loadInstalledModel(null))
        assertNull(result.version)
    }

    @Test fun missingModelOrMapFileIsModelMissing() {
        val noModel = BleTestSupport.release(folder.root, "no-model").also { File(it, "model").delete() }
        assertTrue(missing(loadInstalledModel(noModel)).reason.contains("model 파일 없음"))
        val noMap = BleTestSupport.release(folder.root, "no-map").also { File(it, "map").delete() }
        assertTrue(missing(loadInstalledModel(noMap)).reason.contains("map 파일 없음"))
    }

    /** The app bundle check passes this model, but the KNN parser needs missing_rssi. */
    @Test fun bundleAcceptedByAppCheckButRejectedByParserIsModelMissing() {
        val bundle = folder.newFolder("checked")
        for (name in listOf("map.json", "graph.json", "destinations.json")) File("../data/bundle", name).copyTo(File(bundle, name))
        val model = BleTestSupport.modelJson().apply { remove("missing_rssi") }
        File(bundle, "model.json").writeText(model.toString())
        assertEquals(emptyList<String>(), checkBundle(bundle))
        for (name in listOf("map", "graph", "destinations", "model")) assertTrue(File(bundle, "$name.json").renameTo(File(bundle, name)))
        loadBundle(bundle, installerNames = true) // the installer's validator accepts it

        val result = missing(loadInstalledModel(bundle))
        assertEquals("checked", result.version)
        assertTrue(result.reason, result.reason.contains("missing_rssi"))
    }

    @Test fun otherParserRejectionsAreModelMissing() {
        val cases = mapOf(
            "not-json" to "{",
            "fractional-k" to BleTestSupport.modelJson().apply { addProperty("k", 2.5) }.toString(),
            "no-max-distance" to BleTestSupport.modelJson().apply { remove("max_distance_db") }.toString(),
            "array" to "[]",
        )
        for ((version, text) in cases) {
            missing(loadInstalledModel(BleTestSupport.release(folder.root, version, text)))
        }
    }

    @Test fun emptyFingerprintsAreModelMissing() {
        val text = BleTestSupport.modelJson("empty").toString()
        assertTrue(missing(loadInstalledModel(BleTestSupport.release(folder.root, "empty", text))).reason.contains("0개"))
    }

    @Test fun mapWithoutOriginIsModelMissing() {
        val directory = BleTestSupport.release(folder.root, "no-origin")
        File(directory, "map").writeText("""{"version":"x","boundary":[[0,0]]}""")
        assertTrue(missing(loadInstalledModel(directory)).reason.contains("origin"))
    }

    @Test fun oversizedFileIsModelMissing() {
        val directory = BleTestSupport.release(folder.root, "big")
        assertTrue(missing(loadInstalledModel(directory, maxBytes = 10)).reason.contains("크기"))
    }
}
