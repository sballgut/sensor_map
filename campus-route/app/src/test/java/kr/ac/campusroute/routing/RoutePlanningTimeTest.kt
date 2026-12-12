package kr.ac.campusroute.routing

import kr.ac.campusroute.data.repository.readSingleFileCampus
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/**
 * NRF-09: a route on the packaged map is calculated within one second.
 *
 * Ten fixed origin and destination pairs across the campus, planned the way the app plans from the current position
 * (walkway approach, then A*). Each pair is timed on its own first call, without a warm-up round. The times are
 * those of the machine running the test: a PC reference only. The phone has to be measured separately.
 */
class RoutePlanningTimeTest {
    private val campus=readSingleFileCampus(File("src/main/assets/gaesin_campus.json").readBytes())
    private val pairs=listOf(
        "3957495734" to "6339086686", "3957495734" to "4397577802", "6339086686" to "4658273005", "4404190923" to "4658272706",
        "4658273005" to "4658272665", "4655489770" to "4397577799", "4437127637" to "4631157967", "4679578601" to "4655492867",
        "4655490528" to "4679586472", "4397573148" to "4402717707")

    @Test fun tenFixedPairsAreEachPlannedWithinOneSecond() {
        assertEquals(10,pairs.toSet().size)
        val times=pairs.map { (from,to) ->
            val origin=campus.byId.getValue(from).position
            val started=System.nanoTime()
            val result=planFromPosition(campus,origin,to)
            val millis=(System.nanoTime()-started)/1_000_000.0
            assertTrue("$from -> $to has a route",result is DepartureResult.Found)
            val metres=(result as DepartureResult.Found).distanceMetres
            assertTrue("$from -> $to is a real crossing of the campus, not a short hop ($metres m)",metres>=300)
            println("NRF-09 %s -> %s: %.0f m in %.1f ms".format(from,to,metres,millis))
            assertTrue("$from -> $to took $millis ms",millis<=1000.0)
            millis
        }
        println("NRF-09 slowest of ten: %.1f ms (PC reference, not a phone measurement)".format(times.max()))
    }
}
