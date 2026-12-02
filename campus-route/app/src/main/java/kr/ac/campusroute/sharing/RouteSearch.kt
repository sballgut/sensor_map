package kr.ac.campusroute.sharing

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** What the search rules look at. [start] is null when a stored route's first point cannot be placed. */
data class RouteSearchEntry<T>(val item: T, val routeId: String, val title: String, val startLabel: String, val destinationId: String, val start: GeoPoint?)

/** [distanceMetres] is the straight line from the current position to the start; null when either is unknown. */
data class RouteSearchHit<T>(val item: T, val distanceMetres: Double?)

const val SEARCH_EARTH_RADIUS_METRES = 6_371_000.0

/** Great-circle distance on a sphere of [SEARCH_EARTH_RADIUS_METRES]. */
fun haversineMetres(a: GeoPoint, b: GeoPoint): Double {
    val lat1=Math.toRadians(a.latitude); val lat2=Math.toRadians(b.latitude)
    val h=sin((lat2-lat1)/2).pow(2)+cos(lat1)*cos(lat2)*sin(Math.toRadians(b.longitude-a.longitude)/2).pow(2)
    return 2*SEARCH_EARTH_RADIUS_METRES*asin(sqrt(min(1.0,h)))
}

/** Unicode code point order, which differs from Kotlin's UTF-16 order for characters outside the BMP. */
val codePointOrder: Comparator<String> = Comparator { a,b ->
    var i=0; var j=0
    while(i<a.length && j<b.length) {
        val x=a.codePointAt(i); val y=b.codePointAt(j)
        if(x!=y) return@Comparator x.compareTo(y)
        i+=Character.charCount(x); j+=Character.charCount(y)
    }
    (a.length-i).compareTo(b.length-j)
}

/**
 * Filters and orders route rows on the phone; nothing here is sent to the server.
 * - [destinationId]: only rows with exactly this destination; null keeps all.
 * - [query]: trimmed, then a case-insensitive part of the title or the start label; empty keeps all.
 * - [here] is a valid current position or null. With it, rows are ordered by straight distance to their start,
 *   then by route ID. Without it, by title in code point order, then by route ID, and no distance is reported.
 */
fun <T> searchRoutes(entries: List<RouteSearchEntry<T>>, destinationId: String?, query: String, here: GeoPoint?): List<RouteSearchHit<T>> {
    val words=query.trim()
    val kept=entries.filter { entry ->
        (destinationId==null || entry.destinationId==destinationId) &&
            (words.isEmpty() || entry.title.contains(words,ignoreCase=true) || entry.startLabel.contains(words,ignoreCase=true))
    }
    val byId=compareBy<Pair<RouteSearchEntry<T>,Double?>,String>(codePointOrder) { it.first.routeId }
    val measured=kept.map { entry -> entry to if(here!=null && entry.start!=null) haversineMetres(here,entry.start) else null }
    val order=if(here!=null) compareBy<Pair<RouteSearchEntry<T>,Double?>> { it.second ?: Double.POSITIVE_INFINITY }.then(byId)
        else compareBy<Pair<RouteSearchEntry<T>,Double?>,String>(codePointOrder) { it.first.title }.then(byId)
    return measured.sortedWith(order).map { (entry,distance) -> RouteSearchHit(entry.item,distance) }
}

/** The destinations that occur in [entries], each once, as ID to display name, in name order and then ID order. */
fun <T> destinationChoices(entries: List<RouteSearchEntry<T>>, name: (String) -> String): List<Pair<String,String>> =
    entries.map { it.destinationId }.distinct().map { it to name(it) }
        .sortedWith(compareBy<Pair<String,String>,String>(codePointOrder) { it.second }.thenBy(codePointOrder) { it.first })

fun RouteListing.searchEntry(): RouteSearchEntry<RouteListing> = RouteSearchEntry(this,id,title,startLabel,destinationId,start)

/** Stored routes use the same rules when the server cannot be reached. Unreadable entries have nothing to match. */
fun StoredRoute.searchEntry(): RouteSearchEntry<StoredRoute>? = shared?.let { route ->
    val first=route.polyline.firstOrNull() ?: this.route?.nodes?.firstOrNull()?.let { node ->
        if(node.latitude!=null && node.longitude!=null) GeoPoint(node.latitude,node.longitude) else null
    }
    RouteSearchEntry(this,route.id,route.title,route.startLabel,route.destinationId,first)
}
