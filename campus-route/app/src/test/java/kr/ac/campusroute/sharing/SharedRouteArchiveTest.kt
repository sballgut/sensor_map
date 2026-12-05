package kr.ac.campusroute.sharing

import com.google.gson.JsonParser
import kr.ac.campusroute.domain.model.*
import org.junit.Assert.*
import org.junit.Test

class SharedRouteArchiveTest {
    private class Memory(var routes: String? = null, var withdrawn: Set<String> = emptySet()) : SharedRouteStorage {
        override fun readRoutes()=routes
        override fun writeRoutes(text: String) { routes=text }
        override fun readWithdrawn()=withdrawn
        override fun writeWithdrawn(ids: Set<String>) { withdrawn=ids }
    }
    // Two walkable ways from A to D: over B (north) and over C (south). D is the destination.
    private val nodes=listOf(Node("A",Point(0.0,0.0),"A"),Node("B",Point(50.0,50.0),"B"),Node("C",Point(50.0,-50.0),"C"),Node("D",Point(100.0,0.0),"D"))
    private val edges=listOf(Edge("A","B",71.0),Edge("B","D",71.0),Edge("A","C",71.0),Edge("C","D",71.0))
    private val boundary=listOf(Point(-300.0,-300.0),Point(300.0,-300.0),Point(300.0,300.0),Point(-300.0,300.0))
    private val campus=Campus("v1","test",nodes,edges,emptyList(),boundary,destinations=listOf(Destination("dest","Goal","D")))
    /** The next map version: node B and its walkways are gone. */
    private val changed=campus.copy(version="v2",nodes=nodes.filterNot { it.id=="B" },edges=edges.filterNot { it.from=="B" || it.to=="B" })
    private fun geo(x: Double, y: Double)=GeoPoint(campus.originLatitude+Math.toDegrees(y/6371008.8),
        campus.originLongitude+Math.toDegrees(x/(6371008.8*Math.cos(Math.toRadians(campus.originLatitude)))))
    private val overB=SharedRoute("r-b","북쪽 길","dest","v1",listOf("A","B","D"),startLabel="A 앞")
    private val overC=SharedRoute("r-c","남쪽 길","dest","v1",listOf("A","C","D"),startLabel="A 앞")
    // Walks out, comes back part of the way, then goes on to the destination.
    private val shortcut=SharedRoute("r-p","샛길","dest","",emptyList(),listOf(geo(0.0,0.0),geo(60.0,10.0),geo(30.0,10.0),geo(100.0,5.0)),"A 앞","계단 없음")
    private fun archive(memory: Memory=Memory())=SharedRouteArchive(memory)
    private fun SharedRouteArchive.byKey(campus: Campus)=entries(campus).associateBy { it.key }

    @Test fun routesWithTheSameEndsAreStoredSeparatelyInTheirOwnOrder() {
        val archive=archive(); archive.save(overB,campus); archive.save(overC,campus)
        val stored=archive.entries(campus)
        assertEquals(listOf("r-c","r-b"),stored.map { it.key })
        assertEquals(listOf(overC,overB),stored.map { it.shared })
        assertTrue(stored.all { it.status==StoredRouteStatus.USABLE && it.reason==null })
        assertEquals(listOf(listOf("A","C","D"),listOf("A","B","D")),stored.map { entry -> entry.route!!.nodes.map { it.id } })
    }
    @Test fun polylineKeepsEveryCoordinateInOrderIncludingTheWayBack() {
        val archive=archive(); archive.save(shortcut,campus)
        val stored=archive.entries(campus).single()
        assertEquals(shortcut,stored.shared)
        assertEquals(StoredRouteStatus.USABLE,stored.status)
        assertEquals(listOf(0.0,60.0,30.0,100.0),stored.route!!.nodes.map { Math.round(it.position.x).toDouble() })
        assertEquals(RouteOrigin.SHARED,stored.route!!.origin)
    }
    @Test fun wholeBodyIsStoredSoTheRouteOpensWithoutAnyOtherSource() {
        val memory=Memory(); archive(memory).save(overB,campus)
        // A second archive over the same text stands for the next app start, with no server.
        assertEquals(overB,archive(Memory(memory.routes)).entries(campus).single().shared)
    }

    // With no server only what was saved can be found: a route the server merely listed is not on the phone.
    @Test fun routeThatWasOnlyListedIsNotFoundAmongStoredRoutesAfterRestart() {
        val memory=Memory(); archive(memory).save(overB,campus)   // overC was in the server list but was never saved
        val entries=archive(Memory(memory.routes)).entries(campus).mapNotNull { it.searchEntry() }
        assertEquals(listOf("r-b"),searchRoutes(entries,"dest","",null).map { it.item.key })
        assertEquals(emptyList<String>(),searchRoutes(entries,null,"남쪽",null).map { it.item.key })
        assertEquals(listOf("A","B","D"),searchRoutes(entries,null,"a 앞",null).single().item.route!!.nodes.map { it.id })
    }
    @Test fun afterMapChangeBrokenGraphRouteStaysStoredAndIsMarked() {
        val memory=Memory(); val archive=archive(memory)
        archive.save(overB,campus); archive.save(overC,campus); archive.save(shortcut,campus)
        val after=archive.byKey(changed)
        assertEquals(setOf("r-b","r-c","r-p"),after.keys)
        assertEquals(StoredRouteStatus.MAP_CHANGED,after.getValue("r-b").status)
        assertTrue(after.getValue("r-b").reason!!.startsWith("지도 변경으로 사용할 수 없습니다."))
        assertNull(after.getValue("r-b").route)
        assertEquals(overB,after.getValue("r-b").shared)
        // Still joined in order on the new map, so it is left as it was although it was saved under v1.
        assertEquals(StoredRouteStatus.USABLE,after.getValue("r-c").status)
        // A coordinate line does not depend on the map version.
        assertEquals(StoredRouteStatus.USABLE,after.getValue("r-p").status)
    }
    @Test fun unusableRouteSurvivesSavingAndDeletingOtherRoutes() {
        val memory=Memory(); val archive=archive(memory)
        archive.save(overB,campus); archive.save(overC,campus)
        val original=JsonParser.parseString(memory.routes).asJsonArray.single { it.asJsonObject["id"].asString=="r-b" }
        archive.save(SharedRoute("r-new","새 길","dest","v2",listOf("A","C","D")),changed)
        archive.delete("r-c")
        assertEquals(listOf("r-new","r-b"),archive.entries(changed).map { it.key })
        assertEquals(StoredRouteStatus.MAP_CHANGED,archive.byKey(changed).getValue("r-b").status)
        assertTrue(original in JsonParser.parseString(memory.routes).asJsonArray)
        // Back on a map where it fits, the untouched body is usable again.
        assertEquals(listOf("A","B","D"),archive.byKey(campus).getValue("r-b").route!!.nodes.map { it.id })
    }
    @Test fun savingStillRequiresTheCurrentMapVersion() {
        val problem=runCatching { archive().save(overC,changed) }.exceptionOrNull()
        assertTrue(problem is IllegalArgumentException)
        assertTrue(problem!!.message!!.contains("지도"))
    }

    @Test fun withdrawnRouteIsMarkedButKept() {
        val archive=archive(); archive.save(overB,campus); archive.save(overC,campus)
        archive.markWithdrawn(setOf("r-b")); archive.markWithdrawn(setOf("r-gone"))
        assertEquals(setOf("r-b","r-gone"),archive.withdrawn())
        val stored=archive.byKey(campus)
        assertEquals(StoredRouteStatus.WITHDRAWN,stored.getValue("r-b").status)
        assertNotNull(stored.getValue("r-b").reason)
        assertEquals(StoredRouteStatus.USABLE,stored.getValue("r-c").status)
        // Withdrawn wins over a map change: the admin's decision is what the user needs to know.
        assertEquals(StoredRouteStatus.WITHDRAWN,archive.byKey(changed).getValue("r-b").status)
    }

    @Test fun unreadableEntryIsShownKeptAndCanBeDeleted() {
        val odd="""{"schemaVersion":2,"id":"r-odd","title":"다음 형식"}"""
        val memory=Memory("[$odd]"); val archive=archive(memory)
        archive.save(overC,campus)
        val stored=archive.byKey(campus)
        assertEquals(StoredRouteStatus.UNREADABLE,stored.getValue("r-odd").status)
        assertNull(stored.getValue("r-odd").shared)
        assertEquals("읽을 수 없는 경로",stored.getValue("r-odd").title)
        assertTrue(JsonParser.parseString(odd) in JsonParser.parseString(memory.routes).asJsonArray)
        archive.delete("r-odd")
        assertEquals(listOf("r-c"),archive.entries(campus).map { it.key })
    }
    @Test fun storedTextThatIsNotAListIsKeptWholeAsOneUnreadableEntry() {
        val memory=Memory("{\"routes\": 깨진 내용"); val archive=archive(memory)
        assertEquals(listOf(StoredRouteStatus.UNREADABLE),archive.entries(campus).map { it.status })
        archive.save(overC,campus)
        assertTrue(memory.routes!!.contains("깨진 내용"))
        assertEquals(listOf(StoredRouteStatus.USABLE,StoredRouteStatus.UNREADABLE),archive.entries(campus).map { it.status })
        archive.delete(archive.entries(campus).last().key)
        assertEquals(listOf("r-c"),archive.entries(campus).map { it.key })
    }
    @Test fun emptyOrMissingStorageHasNoRoutes() {
        assertEquals(emptyList<StoredRoute>(),archive(Memory(null)).entries(campus))
        assertEquals(emptyList<StoredRoute>(),archive(Memory("[]")).entries(campus))
    }

    @Test fun dataWrittenByEarlierAppVersionsStillReads() {
        // First file-import format (no polyline, startLabel or note), then the later one. Android's JSON writer escaped "/".
        val first="""{"schemaVersion":1,"id":"old-1","title":"친구가 보내준 경로","destinationId":"dest","mapVersion":"v1","nodeIds":["A","B","D"]}"""
        val later="""{"schemaVersion":1,"id":"r-0009","title":"샛길","destinationId":"dest","mapVersion":"","nodeIds":[],"polyline":[[${geo(0.0,0.0).latitude},${geo(0.0,0.0).longitude}],[${geo(100.0,0.0).latitude},${geo(100.0,0.0).longitude}]],"startLabel":"도서관 뒤","note":"11\/28 확인"}"""
        val stored=archive(Memory("[$later,$first]")).entries(campus)
        assertEquals(listOf(StoredRouteStatus.USABLE,StoredRouteStatus.USABLE),stored.map { it.status })
        assertEquals(SharedRoute("old-1","친구가 보내준 경로","dest","v1",listOf("A","B","D")),stored[1].shared)
        assertEquals("11/28 확인",stored[0].shared!!.note); assertEquals("도서관 뒤",stored[0].shared!!.startLabel)
        assertEquals(2,stored[0].shared!!.polyline.size)
    }
    @Test fun writtenFormatKeepsTheOldKeys() {
        val memory=Memory(); archive(memory).save(overB,campus)
        val json=JsonParser.parseString(memory.routes).asJsonArray.single().asJsonObject
        assertEquals(setOf("schemaVersion","id","title","destinationId","mapVersion","nodeIds","polyline","startLabel","note"),json.keySet())
        assertEquals(1,json["schemaVersion"].asInt); assertEquals(listOf("A","B","D"),json.getAsJsonArray("nodeIds").map { it.asString })
    }

    @Test fun sameRouteIdIsRefusedAndNotOverwritten() {
        val archive=archive(); archive.save(overB,campus)
        val again=runCatching { archive.save(overB.copy(title="다른 이름",nodeIds=listOf("A","C","D")),campus) }.exceptionOrNull()
        assertEquals("이미 저장한 경로입니다.",again!!.message)
        assertEquals(overB,archive.entries(campus).single().shared)
    }
    @Test fun atMostOneHundredRoutesAreStored() {
        val archive=archive()
        repeat(100) { archive.save(overB.copy(id="r-$it"),campus) }
        val full=runCatching { archive.save(overB.copy(id="r-100"),campus) }.exceptionOrNull()
        assertTrue(full is IllegalArgumentException && full.message!!.contains("100"))
        assertEquals(100,archive.entries(campus).size)
        archive.delete("r-0"); archive.save(overB.copy(id="r-100"),campus)
        assertEquals("r-100",archive.entries(campus).first().key)
    }
    @Test fun unusableRoutesCountTowardsDuplicatesAndTheLimit() {
        val archive=archive(); archive.save(overB,campus)
        // On the changed map r-b cannot be used, yet the same ID may not be saved over it.
        assertNotNull(runCatching { archive.save(SharedRoute("r-b","새 길","dest","v2",listOf("A","C","D")),changed) }.exceptionOrNull())
        assertEquals(overB,archive.entries(changed).single().shared)
    }

    @Test fun importedFileIsCheckedAndStored() {
        val archive=archive()
        val text="""{"schemaVersion":1,"id":"file-1","title":"파일 경로","destinationId":"dest","mapVersion":"v1","nodeIds":["A","C","D"]}"""
        assertEquals("file-1",archive.import(text,campus).id)
        assertEquals(listOf("A","C","D"),archive.entries(campus).single().route!!.nodes.map { it.id })
        assertEquals("이미 받은 경로입니다. 기존 경로를 삭제한 뒤 다시 가져오세요.",runCatching { archive.import(text,campus) }.exceptionOrNull()!!.message)
    }
    @Test fun importRefusesBrokenOrUnfitFilesWithoutStoringThem() {
        val archive=archive()
        val cases=listOf("경로 아님","[]","""{"schemaVersion":2,"id":"x","title":"t","destinationId":"dest","mapVersion":"v1","nodeIds":["A","B","D"]}""",
            """{"schemaVersion":1,"id":"x","title":"t","destinationId":"dest","mapVersion":"v9","nodeIds":["A","B","D"]}""",
            """{"schemaVersion":1,"id":"x","title":"t","destinationId":"dest","mapVersion":"v1","nodeIds":["A","D"]}""")
        for(text in cases) assertTrue(text,runCatching { archive.import(text,campus) }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { archive.import(" ".repeat(256*1024+1),campus) }.exceptionOrNull()!!.message!!.contains("256KB"))
        assertEquals(emptyList<StoredRoute>(),archive.entries(campus))
    }
}
