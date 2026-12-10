package kr.ac.campusroute.ui.map

import kr.ac.campusroute.data.repository.loadBundle
import kr.ac.campusroute.domain.model.Campus
import kr.ac.campusroute.domain.model.Point
import kr.ac.campusroute.location.containsPoint
import kr.ac.campusroute.location.projectWgs84
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.math.PI
import kotlin.math.cos

/**
 * What the reception-zone layer shows where (B_TASK.md 3.3), on the SYNTHETIC b_bundle fixture
 * (tools/make_b_bundle_fixture.py). The drawing itself needs a device; this checks the rule it draws.
 */
class CoverageLayerTest {
    @get:Rule val folder = TemporaryFolder()

    private fun campus(map: ByteArray): Campus {
        val directory = folder.newFolder()
        for (file in listOf("graph.json", "destinations.json")) File("../data/bundle", file).copyTo(File(directory, file))
        File(directory, "map.json").writeBytes(map)
        File(directory, "model.json").writeBytes(resource("model.synthetic.json"))
        return loadBundle(directory)
    }

    private fun resource(name: String) = requireNotNull(javaClass.getResourceAsStream("/b_bundle/$name")) { name }.use { it.readBytes() }

    private fun syntheticCampus() = campus(resource("map.synthetic.json"))

    /** Centre of 25 m cell (ix, iy) of the B grid (R = 6,371,000 m), in map metres. */
    private fun cellCentre(campus: Campus, ix: Int, iy: Int): Point {
        val radius = 6_371_000.0
        val x = (ix + .5) * 25.0
        val y = (iy + .5) * 25.0
        val latitude = campus.originLatitude + y / radius * 180 / PI
        val longitude = campus.originLongitude + x / (radius * cos(campus.originLatitude * PI / 180)) * 180 / PI
        return projectWgs84(latitude, longitude, campus.originLatitude, campus.originLongitude)
    }

    @Test fun fixtureCellsShowTheirZoneAndTheRestIsUnsurveyed() {
        val campus = syntheticCampus()
        val expected = mapOf(
            (0 to 0) to CoverageStyle.AVAILABLE, (1 to 1) to CoverageStyle.AVAILABLE,
            (-1 to 0) to CoverageStyle.UNSTABLE, (-2 to 1) to CoverageStyle.UNSTABLE, (-1 to 1) to CoverageStyle.UNSTABLE,
            (3 to -2) to CoverageStyle.NONE, (5 to -2) to CoverageStyle.NONE,
            // No zone here: unsurveyed, as long as it is inside the boundary.
            (2 to 0) to CoverageStyle.UNSURVEYED, (-3 to 0) to CoverageStyle.UNSURVEYED,
        )
        for ((cell, style) in expected) {
            val point = cellCentre(campus, cell.first, cell.second)
            assertTrue("cell $cell must be inside the boundary", containsPoint(point, campus.boundary))
            assertEquals("cell $cell", style, coverageAt(point, campus))
        }
    }

    @Test fun nothingOutsideTheBoundary() {
        val campus = syntheticCampus()
        assertNull(coverageAt(Point(50_000.0, 50_000.0), campus))
    }

    @Test fun emptyCoverageIsAllUnsurveyed() {
        val campus = campus(File("../data/bundle/map.json").readBytes())
        assertEquals(emptyList<Any>(), campus.coverage)
        assertEquals(CoverageStyle.UNSURVEYED, coverageAt(cellCentre(campus, 0, 0), campus))
        assertNull(coverageAt(Point(50_000.0, 50_000.0), campus))
    }

    @Test fun withoutABoundaryOnlyZonesShow() {
        val campus = syntheticCampus().copy(boundary = emptyList())
        assertEquals(CoverageStyle.AVAILABLE, coverageAt(cellCentre(campus, 0, 0), campus))
        assertNull(coverageAt(cellCentre(campus, 2, 0), campus))
    }

    @Test fun zonesDifferByMoreThanColour() {
        val styles = CoverageStyle.entries
        assertEquals(listOf("수신 가능", "불안정", "미수신", "미조사"), styles.map { it.label })
        assertEquals(styles.size, styles.map { it.pattern }.toSet().size)
        assertEquals(styles.size, styles.map { it.argb }.toSet().size)
        // Kept apart from the map's own colours: own route/position blue, shared green, greys.
        val taken = setOf(0xFF2166F3, 0xFF16834A, 0xFF777777, 0xFF999999, 0xFF303030, 0xFFF5F5F5, 0xFFEEEEEE, 0xFFC6C6C6, 0xFFDADADA, 0xFFD0D0D0, 0xFFFAFAFA)
        for (style in styles) assertTrue("$style", style.argb !in taken)
        assertTrue(BLE_MARKER_ARGB !in taken)
    }
}
