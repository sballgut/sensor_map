package kr.ac.campusroute.data.repository

import com.google.gson.JsonObject
import kr.ac.campusroute.domain.model.Campus
import kr.ac.campusroute.routing.GuidanceCriteria
import java.io.File
import java.io.IOException

private const val MAP="map.json"
private const val GRAPH="graph.json"
private const val DESTINATIONS="destinations.json"
private const val MODEL="model.json"
private val BUNDLE_FILES=listOf(MAP,GRAPH,DESTINATIONS,MODEL)
private val COVERAGE_ZONES=setOf("available","unstable","none")

class InvalidBundleException(val problems: List<String>) : IOException(problems.joinToString("\n"))

/** Structure check of an installed bundle folder. Each problem starts with the file it is in; empty means passed. */
fun checkBundle(directory: File): List<String> = inspect(directory).second

/** Checks the folder and builds the map. A map that passes the check but cannot be built is refused too. */
fun loadBundle(directory: File, installerNames: Boolean = false): Campus {
    val (files,problems)=inspect(directory, installerNames)
    if(problems.isNotEmpty()) throw InvalidBundleException(problems)
    return try { readCampus(files.getValue(MAP),files.getValue(GRAPH),files.getValue(DESTINATIONS)) }
        catch(e: RuntimeException) { throw InvalidBundleException(listOf("bundle: map cannot be built: ${e.message}")) }
}

private fun inspect(directory: File, installerNames: Boolean = false): Pair<Map<String,JsonObject>,List<String>> {
    val problems=mutableListOf<String>()
    val present=BUNDLE_FILES.associateWith { name ->
        File(directory, if (installerNames) name.removeSuffix(".json") else name)
    }.filter { (name,file) ->
        file.isFile.also { if(!it) problems+="$name: file is missing" }
    }
    val total=present.values.sumOf { it.length() }
    if(total>GuidanceCriteria.BUNDLE_MAX_TOTAL_BYTES) problems+="bundle: total size $total exceeds ${GuidanceCriteria.BUNDLE_MAX_TOTAL_BYTES} bytes"
    val parsed=mutableMapOf<String,JsonObject>()
    for((name,file) in present) {
        if(file.length()>GuidanceCriteria.BUNDLE_MAX_FILE_BYTES) {
            problems+="$name: size ${file.length()} exceeds ${GuidanceCriteria.BUNDLE_MAX_FILE_BYTES} bytes"; continue
        }
        try { parsed[name]=parseJsonObject(file.readBytes()) }
        catch(e: Exception) { problems+="$name: invalid JSON: ${e.message}" }
    }
    val graph=parsed[GRAPH]
    val nodeIds=graph?.let { checkGraph(it) { problem -> problems+="$GRAPH: $problem" } }
    val version=graph?.string("version")?.takeIf { it.isNotBlank() }
    parsed[DESTINATIONS]?.let { checkDestinations(it,version,nodeIds) { problem -> problems+="$DESTINATIONS: $problem" } }
    parsed[MAP]?.let { checkMap(it,version) { problem -> problems+="$MAP: $problem" } }
    parsed[MODEL]?.let { checkModel(it) { problem -> problems+="$MODEL: $problem" } }
    return parsed to problems
}

/** Null when the file has no usable node list, so that references to it are not reported as well. */
private fun checkGraph(graph: JsonObject, report: (String) -> Unit): Set<String>? {
    if(graph.string("version").isNullOrBlank()) report("version must be non-empty text")
    val nodes=graph.array("nodes")
    val ids=mutableSetOf<String>()
    if(nodes==null || nodes.isEmpty) report("nodes must contain at least one node")
    nodes?.forEachIndexed { index,element ->
        val node=element.obj()
        val id=node?.string("id")
        if(node==null || id.isNullOrEmpty()) { report("node at index $index has no id"); return@forEachIndexed }
        if(!ids.add(id)) report("duplicate node $id")
        if(node.number("latitude")?.let { it in -90.0..90.0 }!=true) report("node $id has invalid latitude")
        if(node.number("longitude")?.let { it in -180.0..180.0 }!=true) report("node $id has invalid longitude")
    }
    val known=ids.takeIf { nodes!=null && !nodes.isEmpty }
    val edges=graph.array("edges")
    if(edges==null) report("edges must be a list")
    edges?.forEachIndexed { index,element ->
        val edge=element.obj()
        if(edge==null) { report("edge at index $index is not an object"); return@forEachIndexed }
        for(end in listOf("from","to")) {
            val id=edge.string(end)
            if(id==null) report("edge at index $index has no $end")
            else if(known!=null && id !in known) report("edge references missing node $id")
        }
        if((edge.number("distance") ?: 0.0)<=0.0) report("edge ${edge.string("from")} -> ${edge.string("to")} distance must be greater than 0")
    }
    return known
}

private fun checkDestinations(file: JsonObject, graphVersion: String?, nodeIds: Set<String>?, report: (String) -> Unit) {
    checkVersion(file,graphVersion,report)
    val destinations=file.array("destinations")
    if(destinations==null) { report("destinations must be a list"); return }
    val ids=mutableSetOf<String>()
    destinations.forEachIndexed { index,element ->
        val destination=element.obj()
        val id=destination?.string("id")
        if(destination==null || id.isNullOrEmpty()) { report("destination at index $index has no id"); return@forEachIndexed }
        if(!ids.add(id)) report("duplicate destination $id")
        val nodeId=destination.string("nodeId")
        if(nodeId==null) report("destination $id has no nodeId")
        else if(nodeIds!=null && nodeId !in nodeIds) report("destination $id references missing node $nodeId")
    }
}

private fun checkMap(map: JsonObject, graphVersion: String?, report: (String) -> Unit) {
    checkVersion(map,graphVersion,report)
    if(map.get("origin").obj()==null) report("origin is missing")
    if(map.array("boundary")?.takeIf { !it.isEmpty }==null) report("boundary is missing")
    if(!map.has("coverage")) return
    val coverage=map.array("coverage")
    if(coverage==null) report("coverage must be a list")
    coverage?.forEachIndexed { index,element ->
        val zone=element.obj()?.string("zone")
        if(zone !in COVERAGE_ZONES) report("coverage at index $index has unknown zone $zone")
    }
}

private fun checkModel(model: JsonObject, report: (String) -> Unit) {
    if(model.string("type")!="knn") report("type must be knn")
    if((model.number("k") ?: 0.0)<1.0) report("k must be at least 1")
    val order=model.array("sensor_order")
    if(order==null) report("sensor_order must be a list")
    val fingerprints=model.array("fingerprints")
    if(fingerprints==null) report("fingerprints must be a list")
    if(order!=null) fingerprints?.forEachIndexed { index,element ->
        val size=element.obj()?.array("rssi")?.size()
        if(size!=order.size()) report("fingerprint at index $index rssi length $size differs from sensor_order length ${order.size()}")
    }
}

private fun checkVersion(file: JsonObject, graphVersion: String?, report: (String) -> Unit) {
    val version=file.string("version")
    if(version.isNullOrBlank()) report("version must be non-empty text")
    else if(graphVersion!=null && version!=graphVersion) report("version $version differs from graph.json version $graphVersion")
}
