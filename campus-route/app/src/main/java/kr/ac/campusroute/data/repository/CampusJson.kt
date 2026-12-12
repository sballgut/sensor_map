package kr.ac.campusroute.data.repository

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import kr.ac.campusroute.domain.model.*
import java.io.StringReader
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

/** RFC 8259 JSON in valid UTF-8 with an object at the top. Throws on anything else. */
internal fun parseJsonObject(bytes: ByteArray): JsonObject {
    val text=Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
        .decode(ByteBuffer.wrap(bytes)).toString()
    val reader=JsonReader(StringReader(text)).apply { strictness=Strictness.STRICT }
    val value=JsonParser.parseReader(reader)
    if(reader.peek()!=JsonToken.END_DOCUMENT) throw JsonParseException("unexpected content after the JSON value")
    return value as? JsonObject ?: throw JsonParseException("top level must be an object")
}

// Null when the field is absent or has another type; numbers and strings are never converted.
internal fun JsonElement?.obj(): JsonObject? = this as? JsonObject
internal fun JsonObject.array(name: String): JsonArray? = get(name) as? JsonArray
internal fun JsonObject.string(name: String): String? = (get(name) as? JsonPrimitive)?.takeIf { it.isString }?.asString
internal fun JsonObject.number(name: String): Double? =
    (get(name) as? JsonPrimitive)?.takeIf { it.isNumber }?.asDouble?.takeIf { it.isFinite() }
internal fun JsonObject.flag(name: String): Boolean? = (get(name) as? JsonPrimitive)?.takeIf { it.isBoolean }?.asBoolean

private fun JsonObject.needString(name: String)=requireNotNull(string(name)) { "missing text: $name" }
private fun JsonObject.needNumber(name: String)=requireNotNull(number(name)) { "missing number: $name" }
private fun JsonObject.needObjects(name: String): List<JsonObject> =
    requireNotNull(array(name)) { "missing list: $name" }.map { requireNotNull(it.obj()) { "$name must contain objects" } }
private fun JsonObject.needPoints(name: String)=needObjects(name).map { Point(it.needNumber("x"),it.needNumber("y")) }
private fun JsonObject.optionalFlag(name: String, default: Boolean): Boolean =
    if(!has(name)) default else requireNotNull(flag(name)) { "not true or false: $name" }

/** The bundled map passes one object three times; a bundle passes its three files. */
internal fun readCampus(map: JsonObject, graph: JsonObject, destinations: JsonObject): Campus {
    val nodes=graph.needObjects("nodes").map {
        Node(it.needString("id"),Point(it.needNumber("x"),it.needNumber("y")),it.needString("name"),it.needNumber("latitude"),it.needNumber("longitude"))
    }
    require(nodes.isNotEmpty()) { "missing nodes" }
    val byId=nodes.associateBy { it.id }
    val edges=graph.needObjects("edges").map {
        val from=it.needString("from"); val to=it.needString("to")
        val distance=if(it.has("distance")) it.needNumber("distance") else byId.getValue(from).position.distance(byId.getValue(to).position)
        Edge(from,to,distance,it.optionalFlag("accessible",true),it.optionalFlag("directed",false))
    }
    val buildings=map.needObjects("buildings").map {
        Building(it.needString("name"),Point(it.needNumber("x"),it.needNumber("y")),it.needNumber("width"),it.needNumber("depth"),it.needNumber("height"),it.needPoints("footprint"),it.needString("id"))
    }
    val origin=requireNotNull(map.get("origin").obj()) { "missing origin" }
    return Campus(map.needString("version"),map.needString("name"),nodes,edges,buildings,map.needPoints("boundary"),
        startNodeId=map.string("startNodeId") ?: nodes.first().id,
        destinations=destinations.needObjects("destinations").map { Destination(it.needString("id"),it.needString("name"),it.needString("nodeId")) },
        originLatitude=origin.needNumber("latitude"),originLongitude=origin.needNumber("longitude"),
        coverage=readCoverage(map))
}

/**
 * Optional `coverage` (B_TASK.md 2.6). The bundle check only checks the zone names, and
 * coverage is a BLE display aid that must not cost the map: a shape with an unknown zone
 * or an outline without 3 valid [latitude, longitude] points is left out, and absent or
 * non-list coverage reads as empty (everything unsurveyed).
 */
internal fun readCoverage(map: JsonObject): List<CoverageZone> =
    (map.array("coverage") ?: JsonArray()).mapNotNull { element ->
        val shape=element.obj() ?: return@mapNotNull null
        val level=CoverageLevel.fromJson(shape.string("zone")) ?: return@mapNotNull null
        val points=shape.array("outline")?.map { point ->
            val pair=point as? JsonArray
            val latitude=pair?.takeIf { it.size()==2 }?.get(0)?.coordinate(90.0)
            val longitude=pair?.takeIf { it.size()==2 }?.get(1)?.coordinate(180.0)
            if(latitude==null || longitude==null) return@mapNotNull null
            LatLon(latitude,longitude)
        } ?: return@mapNotNull null
        if(points.size<3) null else CoverageZone(level,points)
    }

private fun JsonElement.coordinate(limit: Double): Double? =
    (this as? JsonPrimitive)?.takeIf { it.isNumber }?.asDouble?.takeIf { it.isFinite() && it in -limit..limit }

internal fun readSingleFileCampus(bytes: ByteArray): Campus = parseJsonObject(bytes).let { readCampus(it,it,it) }
