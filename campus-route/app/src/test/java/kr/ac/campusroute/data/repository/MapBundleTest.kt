package kr.ac.campusroute.data.repository

import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import kr.ac.campusroute.domain.model.*
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.RandomAccessFile

class MapBundleTest {
    @get:Rule val folder=TemporaryFolder()
    private val directory get()=folder.root
    private fun write(name: String, text: String)=File(directory,name).writeText(text)
    private fun edit(name: String, change: (JsonObject) -> Unit) {
        val json=parseJsonObject(File(directory,name).readBytes()); change(json); write(name,json.toString())
    }
    private fun JsonObject.item(list: String, index: Int)=getAsJsonArray(list)[index].asJsonObject
    private fun assertProblem(expected: String) {
        val problems=checkBundle(directory)
        assertTrue("$expected not in $problems",expected in problems)
        assertThrows(InvalidBundleException::class.java) { loadBundle(directory) }
    }
    private fun assertOnlyProblem(expected: String) { assertProblem(expected); assertEquals(listOf(expected),checkBundle(directory)) }

    @Before fun validBundle() {
        write("graph.json","""{"version":"v1","nodes":[
            {"id":"n1","x":0.0,"y":0.0,"name":"가","latitude":36.6285,"longitude":127.4565},
            {"id":"n2","x":10.0,"y":0.0,"name":"나","latitude":36.6285,"longitude":127.4566}],
            "edges":[{"from":"n1","to":"n2","distance":10.0,"directed":true,"verification":"osm-only"}]}""")
        write("destinations.json","""{"version":"v1","destinations":[{"id":"d1","name":"건물 인근","nodeId":"n2","approachDistance":4.3,"entranceVerified":false}]}""")
        write("map.json","""{"version":"v1","name":"캠퍼스","origin":{"latitude":36.6285,"longitude":127.4565},
            "boundary":[{"x":-50,"y":-50},{"x":50,"y":-50},{"x":0,"y":50}],
            "buildings":[{"id":"b1","name":"건물","x":20.0,"y":20.0,"width":4.0,"depth":5.0,"height":6.0,"footprint":[{"x":18,"y":18},{"x":22,"y":18},{"x":20,"y":22}]}],
            "coverage":[{"zone":"available","outline":[[36.6288,127.4555],[36.6295,127.4555],[36.6295,127.4565]]}]}""")
        write("model.json","""{"model_version":"m1","type":"knn","k":3,"window_s":10,"missing_rssi":-105,"max_distance_db":12,
            "sensor_order":["sensor 01","sensor 02"],"fingerprints":[{"lat":36.629,"lon":127.456,"rssi":[-62,-105]}]}""")
    }

    @Test fun installerAssetNamesLoadAndRejectBrokenReferences() {
        for (name in listOf("map", "graph", "destinations", "model")) {
            assertTrue(File(directory, "$name.json").renameTo(File(directory, name)))
        }
        assertEquals("v1", loadBundle(directory, installerNames = true).version)
        edit("destinations") { it.item("destinations", 0).addProperty("nodeId", "missing") }
        val error = assertThrows(InvalidBundleException::class.java) { loadBundle(directory, installerNames = true) }
        assertTrue("destinations.json: destination d1 references missing node missing" in error.problems)
    }

    @Test fun validBundleBecomesCampus() {
        assertEquals(emptyList<String>(),checkBundle(directory))
        val campus=loadBundle(directory)
        assertEquals("v1",campus.version); assertEquals("캠퍼스",campus.name)
        assertEquals(listOf("n1","n2"),campus.nodes.map { it.id }); assertEquals(Point(10.0,0.0),campus.nodes[1].position)
        assertEquals(listOf(Edge("n1","n2",10.0,accessible=true,directed=true)),campus.edges)
        assertEquals(listOf(Destination("d1","건물 인근","n2")),campus.destinations)
        assertEquals("b1",campus.buildings.single().id); assertEquals(3,campus.boundary.size)
        assertEquals("n1",campus.startNodeId); assertEquals(127.4565,campus.originLongitude,0.0)
    }
    @Test fun emptyFingerprintsAndEmptyOrAbsentCoveragePass() {
        edit("model.json") { it.add("fingerprints",com.google.gson.JsonArray()) }
        edit("map.json") { it.add("coverage",com.google.gson.JsonArray()) }
        assertEquals(emptyList<String>(),checkBundle(directory))
        edit("map.json") { it.remove("coverage") }
        assertEquals(emptyList<String>(),checkBundle(directory))
    }

    @Test fun everyFileIsRequired() {
        for(name in listOf("map.json","graph.json","destinations.json","model.json")) {
            validBundle(); assertTrue(File(directory,name).delete()); assertOnlyProblem("$name: file is missing")
        }
        assertEquals(4,checkBundle(File(directory,"nowhere")).size)
    }
    @Test fun namesWithoutExtensionAreNotUsed() {
        File(directory,"map.json").renameTo(File(directory,"map")); assertOnlyProblem("map.json: file is missing")
    }
    private fun grow(name: String, size: Long)=RandomAccessFile(File(directory,name),"rw").use { it.setLength(size) }
    @Test fun oversizedFileIsRefused() {
        grow("model.json",20L*1024*1024+1)
        assertOnlyProblem("model.json: size 20971521 exceeds 20971520 bytes")
    }
    @Test fun oversizedTotalIsRefused() {
        grow("model.json",81L*1024*1024)
        assertTrue(checkBundle(directory).any { it.startsWith("bundle: total size ") })
    }
    @Test fun syntaxIsStrict() {
        for(text in listOf("{","","[]","null","{type:\"knn\"}","{'type':'knn'}","{\"k\":NaN}","{\"k\":1,}","{} {}","{} x","// c\n{}")) {
            write("model.json",text)
            assertTrue(text,checkBundle(directory).single().startsWith("model.json: invalid JSON"))
        }
        File(directory,"model.json").writeBytes(byteArrayOf('{'.code.toByte(),'"'.code.toByte(),0xFF.toByte(),'"'.code.toByte(),':'.code.toByte(),'1'.code.toByte(),'}'.code.toByte()))
        assertTrue(checkBundle(directory).single().startsWith("model.json: invalid JSON"))
    }

    @Test fun removedEdgeEndNodeIsReported() {
        edit("graph.json") { it.getAsJsonArray("nodes").remove(0) }
        assertOnlyProblem("graph.json: edge references missing node n1")
    }
    @Test fun graphRules() {
        val cases=listOf<Pair<(JsonObject) -> Unit,String>>(
            Pair({ it.addProperty("version","") },"version must be non-empty text"),
            Pair({ it.addProperty("version",1) },"version must be non-empty text"),
            Pair({ it.remove("version") },"version must be non-empty text"),
            Pair({ it.add("nodes",com.google.gson.JsonArray()) },"nodes must contain at least one node"),
            Pair({ it.remove("nodes") },"nodes must contain at least one node"),
            Pair({ it.getAsJsonArray("nodes").add(it.item("nodes",0).deepCopy()) },"duplicate node n1"),
            Pair({ it.item("nodes",0).remove("id") },"node at index 0 has no id"),
            Pair({ it.item("nodes",0).addProperty("latitude",90.1) },"node n1 has invalid latitude"),
            Pair({ it.item("nodes",0).addProperty("longitude",-180.1) },"node n1 has invalid longitude"),
            Pair({ it.item("nodes",0).addProperty("latitude","36.6") },"node n1 has invalid latitude"),
            Pair({ it.remove("edges") },"edges must be a list"),
            Pair({ it.item("edges",0).addProperty("to","gone") },"edge references missing node gone"),
            Pair({ it.item("edges",0).remove("from") },"edge at index 0 has no from"),
            Pair({ it.item("edges",0).addProperty("distance",0) },"edge n1 -> n2 distance must be greater than 0"),
            Pair({ it.item("edges",0).addProperty("distance",-1) },"edge n1 -> n2 distance must be greater than 0"),
            Pair({ it.item("edges",0).remove("distance") },"edge n1 -> n2 distance must be greater than 0"))
        cases.forEach { (change,problem) -> validBundle(); edit("graph.json",change); assertProblem("graph.json: $problem") }
    }
    @Test fun infiniteDistanceIsRefused() {
        write("graph.json",File(directory,"graph.json").readText().replace("\"distance\":10.0","\"distance\":1e999"))
        assertOnlyProblem("graph.json: edge n1 -> n2 distance must be greater than 0")
    }
    @Test fun destinationRules() {
        val cases=listOf<Pair<(JsonObject) -> Unit,String>>(
            Pair({ it.item("destinations",0).addProperty("nodeId","gone") },"destination d1 references missing node gone"),
            Pair({ it.item("destinations",0).remove("nodeId") },"destination d1 has no nodeId"),
            Pair({ it.getAsJsonArray("destinations").add(it.item("destinations",0).deepCopy()) },"duplicate destination d1"),
            Pair({ it.remove("destinations") },"destinations must be a list"),
            Pair({ it.addProperty("version","v2") },"version v2 differs from graph.json version v1"))
        cases.forEach { (change,problem) -> validBundle(); edit("destinations.json",change); assertOnlyProblem("destinations.json: $problem") }
    }
    @Test fun mapRules() {
        val cases=listOf<Pair<(JsonObject) -> Unit,String>>(
            Pair({ it.addProperty("version","v2") },"version v2 differs from graph.json version v1"),
            Pair({ it.remove("version") },"version must be non-empty text"),
            Pair({ it.remove("origin") },"origin is missing"),
            Pair({ it.remove("boundary") },"boundary is missing"),
            Pair({ it.add("boundary",com.google.gson.JsonArray()) },"boundary is missing"),
            Pair({ it.item("coverage",0).addProperty("zone","good") },"coverage at index 0 has unknown zone good"),
            Pair({ it.add("coverage",JsonPrimitive("none")) },"coverage must be a list"))
        cases.forEach { (change,problem) -> validBundle(); edit("map.json",change); assertOnlyProblem("map.json: $problem") }
    }
    @Test fun allCoverageZonesPass() {
        for(zone in listOf("available","unstable","none")) {
            edit("map.json") { it.item("coverage",0).addProperty("zone",zone) }; assertEquals(emptyList<String>(),checkBundle(directory))
        }
    }
    @Test fun threeDifferentVersionsAreReportedPerFile() {
        edit("destinations.json") { it.addProperty("version","v2") }; edit("map.json") { it.addProperty("version","v3") }
        assertEquals(setOf("destinations.json: version v2 differs from graph.json version v1","map.json: version v3 differs from graph.json version v1"),checkBundle(directory).toSet())
    }
    @Test fun modelRules() {
        val cases=listOf<Pair<(JsonObject) -> Unit,String>>(
            Pair({ it.addProperty("type","svm") },"type must be knn"),
            Pair({ it.addProperty("k",0) },"k must be at least 1"),
            Pair({ it.remove("k") },"k must be at least 1"),
            Pair({ it.remove("sensor_order") },"sensor_order must be a list"),
            Pair({ it.remove("fingerprints") },"fingerprints must be a list"),
            Pair({ it.item("fingerprints",0).getAsJsonArray("rssi").add(-70) },"fingerprint at index 0 rssi length 3 differs from sensor_order length 2"),
            Pair({ it.item("fingerprints",0).remove("rssi") },"fingerprint at index 0 rssi length null differs from sensor_order length 2"))
        cases.forEach { (change,problem) -> validBundle(); edit("model.json",change); assertOnlyProblem("model.json: $problem") }
    }

    private val basic=Campus("basic","basic",listOf(Node("z",Point(0.0,0.0),"z")),emptyList(),emptyList())
    private fun choose(installed: File?)=BundleCampusRepository({ installed },object: CampusRepository { override fun load()=basic }).load().version
    @Test fun installedBundleIsPreferred() { assertEquals("v1",choose(directory)) }
    @Test fun nothingInstalledUsesBasicMap() { assertEquals("basic",choose(null)); assertEquals("basic",choose(File(directory,"nowhere"))) }
    @Test fun failedCheckUsesBasicMap() {
        edit("destinations.json") { it.addProperty("version","v2") }; assertEquals("basic",choose(directory))
    }
    @Test fun bundleThatPassesCheckButCannotBeBuiltUsesBasicMap() {
        val changes=listOf<Pair<String,(JsonObject) -> Unit>>(
            Pair("graph.json") { it.item("nodes",0).remove("x") },
            Pair("destinations.json") { it.add("destinations",com.google.gson.JsonArray()) },
            Pair("map.json") { it.remove("buildings") },
            Pair("map.json") { it.getAsJsonObject("origin").remove("latitude") })
        changes.forEach { (name,change) ->
            validBundle(); edit(name,change)
            assertEquals(emptyList<String>(),checkBundle(directory))
            assertThrows(InvalidBundleException::class.java) { loadBundle(directory) }
            assertEquals("basic",choose(directory))
        }
    }
}
