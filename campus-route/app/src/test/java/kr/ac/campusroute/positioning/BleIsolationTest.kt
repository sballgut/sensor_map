package kr.ac.campusroute.positioning

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * BLE estimates are for comparison, evaluation and coverage only (B_TASK.md 2.1). Only the files
 * listed here may reference the positioning code, so guidance location policy, route progress and
 * movement recording cannot receive a BLE estimate. Extending the list needs a deliberate change.
 */
class BleIsolationTest {
    private val allowed = setOf(
        "app/src/main/java/kr/ac/campusroute/CampusApplication.kt",
        "app/src/main/java/com/example/sensorae/BlePositioningBridge.kt",
    )
    private val references = Regex(
        """kr\.ac\.campusroute\.positioning|BlePositioningBridge|BlePositionTracker|BlePositionView|BleEstimate|estimateKnn|PositionRecord"""
    )

    @Test fun onlyAllowedFilesReferencePositioning() {
        val app = File("..").canonicalFile
        val roots = listOf(File(app, "app/src/main/java"), File(app, "../android/app/src/main/java"))
        roots.forEach { assertTrue("missing source root $it", it.isDirectory) }
        val offenders = roots.flatMap { root ->
            root.walkTopDown().filter { it.isFile && (it.extension == "kt" || it.extension == "java") }.toList()
        }.filter { file ->
            val relative = file.canonicalFile.relativeTo(app).invariantSeparatorsPath
            !relative.startsWith("app/src/main/java/kr/ac/campusroute/positioning/") &&
                relative !in allowed && references.containsMatchIn(file.readText(Charsets.UTF_8))
        }.map { it.canonicalFile.relativeTo(app).invariantSeparatorsPath }
        assertEquals("BLE estimate referenced outside the comparison path", emptyList<String>(), offenders)
    }

    @Test fun guidanceLocationEntryPointsStayGpsOnly() {
        val app = File("src/main/java/kr/ac/campusroute")
        for (path in listOf("ui/CampusViewModel.kt", "location/LiveLocationGate.kt", "sharing/RouteRecordingService.kt")) {
            val text = File(app, path).readText(Charsets.UTF_8)
            assertTrue("$path must not mention BLE positioning", !references.containsMatchIn(text))
        }
    }
}
