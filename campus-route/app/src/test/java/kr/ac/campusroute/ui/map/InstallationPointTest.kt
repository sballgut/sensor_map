package kr.ac.campusroute.ui.map

import kr.ac.campusroute.domain.model.Point
import org.junit.Assert.*
import org.junit.Test

class InstallationPointTest {
    @Test fun projectsEastAndRejectsOutsideBoundary() {
        val boundary = listOf(Point(-50.0,-50.0), Point(50.0,-50.0), Point(50.0,50.0), Point(-50.0,50.0))
        val point = installationPoint(36.0,127.0001,36.0,127.0,boundary)!!
        assertTrue(point.x in 8.0..10.0)
        assertEquals(0.0, point.y, 0.01)
        assertNull(installationPoint(36.0,127.01,36.0,127.0,boundary))
    }
}
