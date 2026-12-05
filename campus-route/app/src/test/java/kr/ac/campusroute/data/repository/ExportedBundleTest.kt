package kr.ac.campusroute.data.repository

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Output of tools/export_bundle.py; tools/test_export_bundle.py keeps data/bundle equal to a fresh export. */
class ExportedBundleTest {
    @get:Rule val folder=TemporaryFolder()
    private val basic=readSingleFileCampus(File("src/main/assets/gaesin_campus.json").readBytes())
    private fun bundle(): File {
        for(name in listOf("map.json","graph.json","destinations.json")) File("../data/bundle",name).copyTo(File(folder.root,name))
        // The model owner supplies the real file; the structure allows zero fingerprints.
        File(folder.root,"model.json").writeText("""{"model_version":"test","type":"knn","k":3,"sensor_order":[],"fingerprints":[]}""")
        return folder.root
    }
    @Test fun exportedBundlePassesStructureCheck() { assertEquals(emptyList<String>(),checkBundle(bundle())) }
    @Test fun exportedBundleEqualsBasicMapExceptStartNode() {
        val exported=loadBundle(bundle())
        assertEquals(basic.version,exported.version)
        assertEquals(basic.nodes.size,exported.nodes.size); assertEquals(basic.edges.size,exported.edges.size); assertEquals(basic.destinations.size,exported.destinations.size)
        assertEquals(basic.nodes.first().id,exported.startNodeId)
        assertEquals(basic,exported.copy(startNodeId=basic.startNodeId))
    }
}
