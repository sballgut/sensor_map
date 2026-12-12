package kr.ac.campusroute.data.repository

import com.google.gson.JsonArray
import com.google.gson.JsonParser
import kr.ac.campusroute.domain.model.*
import kr.ac.campusroute.positioning.LoadedModel
import kr.ac.campusroute.positioning.loadInstalledModel
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt

/**
 * SYNTHETIC model.json and map.json made by tools/make_b_bundle_fixture.py from the B tools
 * (tools/test_b_bundle_fixture.py keeps them equal to a fresh build). They must pass the
 * app's real bundle check and load, and the map's coverage must arrive in Campus.coverage.
 */
class BBundleFixtureTest {
    @get:Rule val folder=TemporaryFolder()

    private fun resource(name: String)=requireNotNull(javaClass.getResourceAsStream("/b_bundle/$name")) { name }.use { it.readBytes() }

    private fun bundle(name: String): File {
        val directory=folder.newFolder(name)
        for(file in listOf("graph.json","destinations.json")) File("../data/bundle",file).copyTo(File(directory,file))
        File(directory,"map.json").writeBytes(resource("map.synthetic.json"))
        File(directory,"model.json").writeBytes(resource("model.synthetic.json"))
        return directory
    }

    /** Back to 25 m grid cells (ix0, iy0, ix1, iy1) with the B rule projection (R = 6,371,000 m). */
    private fun cells(zone: CoverageZone, campus: Campus): List<Int> {
        val radius=6_371_000.0
        val local=zone.outline.map {
            val x=radius*cos(campus.originLatitude*PI/180)*(it.longitude-campus.originLongitude)*PI/180
            val y=radius*(it.latitude-campus.originLatitude)*PI/180
            x/25.0 to y/25.0
        }
        for((x,y) in local) { assertEquals(x.roundToInt().toDouble(),x,1e-3); assertEquals(y.roundToInt().toDouble(),y,1e-3) }
        return listOf(local.minOf { it.first }.roundToInt(),local.minOf { it.second }.roundToInt(),
            local.maxOf { it.first }.roundToInt()-1,local.maxOf { it.second }.roundToInt()-1)
    }

    private fun assertExpectedCoverage(campus: Campus) {
        assertEquals(listOf(CoverageLevel.AVAILABLE,CoverageLevel.UNSTABLE,CoverageLevel.UNSTABLE,CoverageLevel.NONE),campus.coverage.map { it.level })
        assertTrue(campus.coverage.all { it.outline.size==4 })
        assertEquals(LatLon(36.6285,127.4565),campus.coverage[0].outline[0])
        // Same cells as tools/make_b_bundle_fixture.py CELLS after merging into rectangles.
        assertEquals(listOf(listOf(0,0,1,1),listOf(-1,0,-1,0),listOf(-2,1,-1,1),listOf(3,-2,5,-2)),campus.coverage.map { cells(it,campus) })
    }

    @Test fun syntheticBundlePassesAppCheckAndLoadsCoverage() {
        val directory=bundle("v")
        assertEquals(emptyList<String>(),checkBundle(directory))
        val campus=loadBundle(directory)
        assertExpectedCoverage(campus)
        assertEquals("gaesin-osm-2026-11-17-v1",campus.version)
        assertEquals(readSingleFileCampus(File("src/main/assets/gaesin_campus.json").readBytes()).boundary.size,campus.boundary.size)
    }

    @Test fun syntheticBundleLoadsWithInstallerNames() {
        val directory=bundle("synthetic-release")
        for(name in listOf("map","graph","destinations","model")) assertTrue(File(directory,"$name.json").renameTo(File(directory,name)))
        assertExpectedCoverage(loadBundle(directory,installerNames=true))
        val model=loadInstalledModel(directory)
        assertTrue("$model",model is LoadedModel.Ready)
        model as LoadedModel.Ready
        assertEquals("synthetic-b-bundle-001",model.model.modelVersion)
        assertEquals(34,model.model.fingerprints.size)
    }

    @Test fun coverageDefaultsToEmpty() {
        val plain=Campus("basic","basic",listOf(Node("z",Point(0.0,0.0),"z")),emptyList(),emptyList())
        assertEquals(emptyList<CoverageZone>(),plain.coverage)
        assertEquals(emptyList<CoverageZone>(),readSingleFileCampus(File("src/main/assets/gaesin_campus.json").readBytes()).coverage)
        val directory=folder.newFolder("plain")
        for(file in listOf("map.json","graph.json","destinations.json")) File("../data/bundle",file).copyTo(File(directory,file))
        File(directory,"model.json").writeBytes(resource("model.synthetic.json"))
        assertEquals(emptyList<CoverageZone>(),loadBundle(directory).coverage) // committed map has "coverage": []
    }

    /** A broken shape costs only that shape; the map and the other shapes still load. */
    @Test fun unusableShapesAreLeftOutAndTheMapStillLoads() {
        val map=JsonParser.parseString("""{"coverage":[
            {"zone":"available","outline":[[36.0,127.0],[36.1,127.0],[36.1,127.1]]},
            {"zone":"none","outline":[[36.0,127.0],[36.1,127.0]]},
            {"zone":"unstable","outline":[[36.0,127.0],[36.1,127.0],[91.0,127.1]]},
            {"zone":"unstable","outline":[[36.0,127.0],[36.1,"127"],[36.1,127.1]]},
            {"zone":"unstable","outline":[[36.0,127.0,1.0],[36.1,127.0],[36.1,127.1]]},
            {"zone":"unstable","outline":{"lat":36.0}},
            {"zone":"good","outline":[[36.0,127.0],[36.1,127.0],[36.1,127.1]]},
            {"outline":[[36.0,127.0],[36.1,127.0],[36.1,127.1]]},
            "available",
            {"zone":"unstable","outline":[[-90,-180],[90,180],[0,0]]}]}""").asJsonObject
        val zones=readCoverage(map)
        assertEquals(listOf(CoverageLevel.AVAILABLE,CoverageLevel.UNSTABLE),zones.map { it.level })
        assertEquals(LatLon(36.1,127.1),zones[0].outline[2])
        for(value in listOf(JsonArray(),JsonParser.parseString("\"none\""),null)) {
            val other=JsonParser.parseString("{}").asJsonObject.apply { if(value!=null) add("coverage",value) }
            assertEquals(emptyList<CoverageZone>(),readCoverage(other))
        }

        val directory=bundle("broken-shape")
        val json=parseJsonObject(File(directory,"map.json").readBytes())
        json.getAsJsonArray("coverage")[0].asJsonObject.add("outline",JsonArray())
        File(directory,"map.json").writeText(json.toString())
        assertEquals(emptyList<String>(),checkBundle(directory))
        assertEquals(listOf(CoverageLevel.UNSTABLE,CoverageLevel.UNSTABLE,CoverageLevel.NONE),loadBundle(directory).coverage.map { it.level })
    }
}
