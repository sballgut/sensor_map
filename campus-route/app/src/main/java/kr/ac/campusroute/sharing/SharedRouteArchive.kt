package kr.ac.campusroute.sharing

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import kr.ac.campusroute.domain.model.Campus
import kr.ac.campusroute.domain.model.Route
import kr.ac.campusroute.routing.GuidanceCriteria

/** Whether a stored route can be opened on the current map. A route is never dropped for being unusable. */
enum class StoredRouteStatus { USABLE, WITHDRAWN, MAP_CHANGED, UNREADABLE }

/**
 * One stored route and its state on the current map. [key] identifies the entry for deletion even when it cannot
 * be read. [shared] is null only when UNREADABLE. [route] is the guidance line whenever the stored body still fits
 * the map (also when WITHDRAWN, for display only); guidance may start only when [status] is USABLE.
 */
data class StoredRoute(val key: String, val shared: SharedRoute?, val status: StoredRouteStatus, val reason: String? = null, val route: Route? = null) {
    val title: String get() = shared?.title ?: "읽을 수 없는 경로"
}

/**
 * State of a route that is already on the phone. Unlike the check before saving, the map version is not compared:
 * after a map change a graph route stays usable when all its nodes exist and are still joined in order.
 */
fun judgeStoredRoute(shared: SharedRoute, campus: Campus, withdrawn: Set<String>, key: String = shared.id): StoredRoute {
    val resolved=runCatching { shared.resolve(campus,requireMapVersion=false) }
    return when {
        shared.id in withdrawn -> StoredRoute(key,shared,StoredRouteStatus.WITHDRAWN,"관리자가 철회한 경로입니다. 안내를 시작할 수 없습니다.",resolved.getOrNull())
        resolved.isFailure -> StoredRoute(key,shared,StoredRouteStatus.MAP_CHANGED,
            "지도 변경으로 사용할 수 없습니다." + (resolved.exceptionOrNull()?.message?.let { " ($it)" } ?: ""))
        else -> StoredRoute(key,shared,StoredRouteStatus.USABLE,route=resolved.getOrThrow())
    }
}

/** Where the stored text lives. The phone uses SharedPreferences; tests use memory. */
interface SharedRouteStorage {
    fun readRoutes(): String?
    fun writeRoutes(text: String)
    fun readWithdrawn(): Set<String>
    fun writeWithdrawn(ids: Set<String>)
}

/**
 * Stored shared routes, newest first, as a JSON array in the format the app has always written
 * (`schemaVersion`, `id`, `title`, `destinationId`, `mapVersion`, `nodeIds`, `polyline`, `startLabel`, `note`).
 * Entries are kept as raw JSON, so one that cannot be read or used is written back unchanged.
 */
class SharedRouteArchive(private val storage: SharedRouteStorage) {
    /** Everything stored, each with its state on [campus]. Also the re-check to run after the map is replaced. */
    fun entries(campus: Campus): List<StoredRoute> {
        val withdrawn=withdrawn()
        val raw=raw()
        return raw.indices.map { index ->
            val key=keyOf(raw,index)
            runCatching { decode(raw[index]) }.fold(
                { judgeStoredRoute(it,campus,withdrawn,key) },
                { StoredRoute(key,null,StoredRouteStatus.UNREADABLE,"저장된 내용을 읽을 수 없습니다." + (it.message?.let { m -> " ($m)" } ?: "")) })
        }
    }

    /** A route received from the server. Runs the full check before saving, map version included. */
    fun save(route: SharedRoute, campus: Campus) = add(route,campus,"이미 저장한 경로입니다.","최대 ${GuidanceCriteria.SHARED_MAX_STORED_ROUTES}개까지 보관합니다.")

    /** A route file picked by the user, in the stored format. */
    fun import(text: String, campus: Campus): SharedRoute {
        require(text.toByteArray(Charsets.UTF_8).size<=MAX_IMPORT_BYTES) { "경로 파일이 너무 큽니다. 최대 256KB입니다." }
        val json=runCatching { JsonParser.parseString(text) }.getOrNull() as? JsonObject
        require(json!=null) { "공유 경로 JSON 형식이 올바르지 않습니다." }
        return decode(json).also {
            add(it,campus,"이미 받은 경로입니다. 기존 경로를 삭제한 뒤 다시 가져오세요.","최대 ${GuidanceCriteria.SHARED_MAX_STORED_ROUTES}개까지 보관할 수 있습니다. 사용하지 않는 경로를 삭제하세요.")
        }
    }

    /** Removes only the entry with this [StoredRoute.key]; every other entry is written back as it was. */
    fun delete(key: String) {
        val raw=raw()
        storage.writeRoutes(serialize(raw.filterIndexed { index,_ -> keyOf(raw,index)!=key }))
    }

    fun withdrawn(): Set<String> = storage.readWithdrawn()
    fun markWithdrawn(ids: Set<String>) { storage.writeWithdrawn(withdrawn()+ids) }

    private fun add(route: SharedRoute, campus: Campus, duplicate: String, full: String) {
        route.resolve(campus)
        val raw=raw()
        require(raw.none { idOf(it)==route.id }) { duplicate }
        require(raw.size<GuidanceCriteria.SHARED_MAX_STORED_ROUTES) { full }
        storage.writeRoutes(serialize(listOf(encode(route))+raw))
    }

    private fun raw(): List<JsonElement> = parseStored(storage.readRoutes())

    companion object {
        const val MAX_IMPORT_BYTES=256*1024

        /** Stored text that is not a JSON array is kept whole as a single unreadable entry rather than discarded. */
        internal fun parseStored(text: String?): List<JsonElement> {
            if(text.isNullOrBlank()) return emptyList()
            val parsed=runCatching { JsonParser.parseString(text) }.getOrNull()
            return if(parsed is JsonArray) parsed.toList() else listOf(JsonPrimitive(text))
        }
        internal fun serialize(entries: List<JsonElement>): String = JsonArray().apply { entries.forEach { add(it) } }.toString()

        private fun idOf(entry: JsonElement): String? = ((entry as? JsonObject)?.get("id") as? JsonPrimitive)?.asString
        /** The route ID, or the position for an entry without one or repeating an earlier ID. */
        private fun keyOf(raw: List<JsonElement>, index: Int): String {
            val id=idOf(raw[index])
            return if(id.isNullOrBlank() || (0 until index).any { idOf(raw[it])==id }) "#$index" else id
        }

        internal fun encode(route: SharedRoute): JsonObject = JsonObject().apply {
            addProperty("schemaVersion",1); addProperty("id",route.id); addProperty("title",route.title)
            addProperty("destinationId",route.destinationId); addProperty("mapVersion",route.mapVersion)
            add("nodeIds",JsonArray().apply { route.nodeIds.forEach { add(it) } })
            add("polyline",JsonArray().apply { route.polyline.forEach { point -> add(JsonArray().apply { add(point.latitude); add(point.longitude) }) } })
            addProperty("startLabel",route.startLabel); addProperty("note",route.note)
        }

        /** Reads the stored format, including entries written before `polyline`, `startLabel` and `note` existed. */
        internal fun decode(entry: JsonElement): SharedRoute {
            val json=entry as? JsonObject ?: throw IllegalArgumentException("경로 항목이 JSON 객체가 아닙니다.")
            fun value(key: String)=json.get(key) as? JsonPrimitive
            fun text(key: String)=value(key)?.asString ?: throw IllegalArgumentException("$key 항목이 없습니다.")
            require(runCatching { value("schemaVersion")?.asInt }.getOrNull()==1) { "지원하지 않는 공유 파일 버전입니다." }
            val nodeIds=(json.get("nodeIds") as? JsonArray ?: throw IllegalArgumentException("nodeIds 항목이 없습니다."))
                .map { (it as? JsonPrimitive)?.asString ?: throw IllegalArgumentException("nodeIds 형식이 올바르지 않습니다.") }
            val polyline=(json.get("polyline") as? JsonArray)?.map { element ->
                val pair=(element as? JsonArray)?.takeIf { it.size()==2 && it.all { v -> v is JsonPrimitive && v.isNumber } }
                    ?: throw IllegalArgumentException("polyline 형식이 올바르지 않습니다.")
                GeoPoint(pair[0].asDouble,pair[1].asDouble).also {
                    require(it.latitude in -90.0..90.0 && it.longitude in -180.0..180.0) { "polyline 좌표가 올바르지 않습니다." }
                }
            } ?: emptyList()
            return SharedRoute(text("id"),text("title"),text("destinationId"),text("mapVersion"),nodeIds,polyline,
                value("startLabel")?.asString ?: "",value("note")?.asString ?: "")
        }
    }
}
