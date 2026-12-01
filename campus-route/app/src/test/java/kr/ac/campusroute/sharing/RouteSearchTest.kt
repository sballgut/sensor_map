package kr.ac.campusroute.sharing

import kr.ac.campusroute.domain.model.*
import org.junit.Assert.*
import org.junit.Test

class RouteSearchTest {
    private val here=GeoPoint(36.6280,127.4560)
    private fun north(metres: Double)=GeoPoint(here.latitude+Math.toDegrees(metres/SEARCH_EARTH_RADIUS_METRES),here.longitude)
    private fun row(id: String, title: String, label: String="정문", destination: String="d1", start: GeoPoint?=north(100.0))=
        RouteSearchEntry(id,id,title,label,destination,start)
    private fun ids(rows: List<RouteSearchEntry<String>>, destination: String?=null, query: String="", from: GeoPoint?=null)=
        searchRoutes(rows,destination,query,from).map { it.item }

    private val rows=listOf(row("r-3","학군단 가는 길","북문 보행로","d1",north(300.0)),row("r-1","Library Shortcut","과학도서관 뒤","d2",north(100.0)),
        row("r-2","도서관 샛길","정문 앞","d2",north(200.0)))

    @Test fun destinationKeepsOnlyExactlyEqualIds() {
        assertEquals(listOf("r-1","r-2"),ids(rows,destination="d2"))
        assertEquals(emptyList<String>(),ids(rows,destination="d"))
        assertEquals(emptyList<String>(),ids(rows,destination="D2"))
        assertEquals(3,ids(rows,destination=null).size)
    }
    @Test fun queryMatchesPartOfTitleOrStartLabelIgnoringCase() {
        assertEquals(listOf("r-1"),ids(rows,query="library"))
        assertEquals(listOf("r-1"),ids(rows,query="SHORT"))
        assertEquals(listOf("r-3"),ids(rows,query="북문"))
        assertEquals(listOf("r-1","r-2"),ids(rows,query="도서관"))
    }
    @Test fun queryIsTrimmedAndEmptyQueryKeepsEverything() {
        assertEquals(listOf("r-3"),ids(rows,query="  학군단 \n"))
        assertEquals(3,ids(rows,query="").size)
        assertEquals(3,ids(rows,query="   ").size)
    }
    @Test fun queryDoesNotLookAtDestinationOrRouteId() {
        assertEquals(emptyList<String>(),ids(rows,query="d2"))
        assertEquals(emptyList<String>(),ids(rows,query="r-1"))
    }
    @Test fun destinationAndQueryMustBothMatch() {
        assertEquals(listOf("r-2"),ids(rows,destination="d2",query="샛길"))
        assertEquals(emptyList<String>(),ids(rows,destination="d1",query="샛길"))
    }
    @Test fun noMatchGivesEmptyList() {
        assertEquals(emptyList<RouteSearchHit<String>>(),searchRoutes(rows,null,"없는 이름",here))
        assertEquals(emptyList<RouteSearchHit<String>>(),searchRoutes(emptyList<RouteSearchEntry<String>>(),null,"",null))
    }

    @Test fun withPositionOrdersByStraightDistanceToStart() {
        val hits=searchRoutes(rows,null,"",here)
        assertEquals(listOf("r-1","r-2","r-3"),hits.map { it.item })
        assertEquals(listOf(100.0,200.0,300.0),hits.map { Math.round(it.distanceMetres!!).toDouble() })
    }
    @Test fun equalDistanceFallsBackToRouteId() {
        val same=listOf(row("r-b","가"),row("r-a","나"),row("r-c","다"))
        assertEquals(listOf("r-a","r-b","r-c"),ids(same,from=here))
    }
    @Test fun withoutPositionOrdersByTitleThenRouteIdAndReportsNoDistance() {
        val hits=searchRoutes(rows+row("r-0","도서관 샛길"),null,"",null)
        assertEquals(listOf("r-1","r-0","r-2","r-3"),hits.map { it.item })
        assertTrue(hits.all { it.distanceMetres==null })
    }
    @Test fun titleOrderIsByCodePointNotUtf16Unit() {
        // U+1F600 is above U+FF21 as a code point but below it as UTF-16 units.
        val wide=listOf(row("r-1","😀 길"),row("r-2","Ａ 길"),row("r-3","A 길"))
        assertEquals(listOf("r-3","r-2","r-1"),ids(wide))
        assertTrue("😀"<"Ａ")
    }
    @Test fun sameStartAndDestinationStayAsSeparateRows() {
        val twins=listOf(row("r-2","같은 길"),row("r-1","같은 길"))
        assertEquals(listOf("r-1","r-2"),ids(twins))
        assertEquals(listOf("r-1","r-2"),ids(twins,from=here))
    }
    @Test fun rowWithoutStartComesLastAndGetsNoInventedDistance() {
        val hits=searchRoutes(listOf(row("r-1","가",start=null),row("r-2","나",start=north(900.0))),null,"",here)
        assertEquals(listOf("r-2","r-1"),hits.map { it.item })
        assertNull(hits[1].distanceMetres)
    }

    @Test fun destinationChoicesListEachDestinationOnceInNameOrder() {
        val names=mapOf("d1" to "학군단","d2" to "도서관")
        assertEquals(listOf("d2" to "도서관","d1" to "학군단"),destinationChoices(rows) { names.getValue(it) })
        assertEquals(emptyList<Pair<String,String>>(),destinationChoices(emptyList<RouteSearchEntry<String>>()) { it })
        // Destinations this map does not know share one name and stay apart by ID.
        assertEquals(listOf("x1" to "?","x2" to "?"),destinationChoices(listOf(row("r-1","가",destination="x2"),row("r-2","나",destination="x1"))) { "?" })
    }

    @Test fun haversineUsesTheAgreedEarthRadius() {
        // One degree of latitude on a 6,371,000 m sphere.
        assertEquals(111194.93,haversineMetres(GeoPoint(36.0,127.0),GeoPoint(37.0,127.0)),.01)
        assertEquals(0.0,haversineMetres(here,here),0.0)
        assertEquals(haversineMetres(here,north(250.0)),haversineMetres(north(250.0),here),1e-9)
    }

    // The same rules over the server list and over routes already on the phone.
    @Test fun serverListingAndStoredRoutesUseTheSameRules() {
        val listing=RouteListing("r-9","학군단 가는 길","graph","d1","v","북문",north(50.0),5.4)
        assertEquals(listOf(listing),searchRoutes(listOf(listing.searchEntry()),"d1","북문",here).map { it.item })

        val campus=Campus("v","test",listOf(Node("a",Point(0.0,0.0),"A",here.latitude,here.longitude),Node("b",Point(0.0,100.0),"B",north(100.0).latitude,here.longitude)),
            listOf(Edge("a","b",100.0)),emptyList(),destinations=listOf(Destination("d1","Goal","b")))
        val graph=judgeStoredRoute(SharedRoute("r-g","지도 위 길","d1","v",listOf("a","b"),startLabel="A 앞"),campus,emptySet())
        val gone=judgeStoredRoute(SharedRoute("r-x","없어진 길","d1","v",listOf("zz","b"),startLabel="A 앞"),campus,emptySet())
        val unreadable=StoredRoute("#0",null,StoredRouteStatus.UNREADABLE)
        val entries=listOf(gone,graph,unreadable).mapNotNull { it.searchEntry() }
        assertEquals(listOf("r-g","r-x"),searchRoutes(entries,"d1","a 앞",north(10.0)).map { it.item.key })
        assertEquals(10.0,searchRoutes(entries,null,"지도",north(10.0)).single().distanceMetres!!,.01)
    }
}
