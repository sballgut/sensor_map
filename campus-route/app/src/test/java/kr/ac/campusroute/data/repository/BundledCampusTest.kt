package kr.ac.campusroute.data.repository

import kr.ac.campusroute.routing.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** The real map packaged in the app. Unit tests run in the app module directory. */
class BundledCampusTest {
    private val campus=readSingleFileCampus(File("src/main/assets/gaesin_campus.json").readBytes())

    @Test fun readsWholeMap() {
        assertEquals("gaesin-osm-2026-11-17-v1",campus.version); assertEquals("충북대학교 개신캠퍼스",campus.name)
        assertEquals(1572,campus.nodes.size); assertEquals(1745,campus.edges.size)
        assertEquals(157,campus.buildings.size); assertEquals(98,campus.destinations.size); assertEquals(165,campus.boundary.size)
        assertEquals("3957495734",campus.startNodeId)
        assertEquals(36.6285,campus.originLatitude,0.0); assertEquals(127.4565,campus.originLongitude,0.0)
        val node=campus.byId.getValue("3957495729")
        assertEquals(192.251,node.position.x,0.0); assertEquals(11.297,node.position.y,0.0); assertEquals(36.6286016,node.latitude!!,0.0)
        assertTrue(campus.edges.all { it.accessible && !it.directed })
        val building=campus.buildings.first()
        assertEquals("way/442065034",building.id); assertEquals(30.0,building.height,0.0); assertEquals(6,building.footprint.size)
    }
    /** Expected metres come from a separate Dijkstra over the JSON file, not from this app's A*. */
    @Test fun shortestDistancesOnRealMap() {
        val expected=listOf(
            Triple("3957495734","6339086686",1174.604634), Triple("3957495734","4402717707",582.024443),
            Triple("3957495734","4658273029",634.243526), Triple("3957495734","4397577802",1387.527425),
            Triple("3957495734","4679586472",1169.240475), Triple("3957495734","4397573148",997.047229),
            Triple("3957495734","4658273117",583.557293), Triple("6339086686","4658273005",1367.762307),
            Triple("4658273005","6339086686",1367.762307), Triple("4404190923","4658272706",1206.305332),
            Triple("4658272706","4404190923",1206.305332), Triple("4397573148","4658273119",340.696524))
        expected.forEach { (from,to,metres) ->
            assertEquals("$from -> $to",metres,(planFromNode(campus,from,to) as DepartureResult.Found).distanceMetres,.001)
        }
    }
    @Test fun disconnectedRealDestinations() {
        for(id in listOf("4631157952","4658272719","6232825694"))
            assertEquals(id,DepartureResult.NoConnectedPath,planFromNode(campus,"3957495734",id))
    }
    @Test fun missingStartNodeUsesCampusDefault() {
        val json=parseJsonObject(File("src/main/assets/gaesin_campus.json").readBytes()); json.remove("startNodeId")
        val read=readCampus(json,json,json)
        assertEquals(read.nodes.first().id,read.startNodeId)
    }
}
