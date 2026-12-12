package kr.ac.campusroute.ui.map

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.foundation.clickable
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import kr.ac.campusroute.domain.model.*
import kr.ac.campusroute.routing.routePose
import kr.ac.campusroute.routing.hasUnmappedApproach
import kr.ac.campusroute.ui.*
import kr.ac.campusroute.location.*
import kotlin.math.*

internal fun installationPoint(latitude: Double, longitude: Double, originLat: Double, originLon: Double, boundary: List<Point>): Point? {
    val point = projectWgs84(latitude, longitude, originLat, originLon)
    return point.takeIf { containsPoint(it, boundary) }
}

@Composable
fun CampusMapPanel(
    campus: Campus, route: Route?, selectedDestinationId: String?,
    location: MapLocationState, modifier: Modifier = Modifier,
    onDestinationSelected: (String) -> Unit,
    onRequestLocation: () -> Unit, onOpenLocationSettings: () -> Unit,
    permissionDenied: Boolean = false, headingDegrees: Double? = null, initiallyFollowing: Boolean = true,
    initially3d: Boolean = false, on3dChanged: (Boolean) -> Unit = {},
    bottomOverlayInset: androidx.compose.ui.unit.Dp = 0.dp, showControls: Boolean = true, showSensors: Boolean = false, bleLayers: BleMapLayers = BleMapLayers.Off
) {
    var show3d by remember { mutableStateOf(initially3d) }
    val context = androidx.compose.ui.platform.LocalContext.current.applicationContext
    var loadingSensors by remember { mutableStateOf(false) }
    var sensors by remember(campus) { mutableStateOf(emptyList<Pair<String, Point>>()) }
    LaunchedEffect(showSensors, show3d, campus) {
        if (!showSensors || show3d) return@LaunchedEffect
        val api = com.example.sensorae.PublicApi(context)
        loadingSensors = true
        fun markers(rows: List<com.example.sensorae.PublicApi.SensorSnapshot>) = rows.mapNotNull { row ->
            val lat = row.latitude ?: return@mapNotNull null
            val lon = row.longitude ?: return@mapNotNull null
            installationPoint(lat, lon, campus.originLatitude, campus.originLongitude, campus.boundary)?.let { row.sensor_id to it }
        }
        sensors = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { markers(api.cachedMap()) }
        val updated = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            try { markers(api.refreshMap()) } catch (_: java.io.IOException) { null }
        }
        if (updated != null) sensors = updated
        loadingSensors = false
    }
    val previewPoints=if(!initiallyFollowing) route?.nodes?.map { it.position }.orEmpty() else emptyList()
    val initialCenter=if(previewPoints.isEmpty()) campus.center else Point((previewPoints.minOf { it.x }+previewPoints.maxOf { it.x })/2,(previewPoints.minOf { it.y }+previewPoints.maxOf { it.y })/2)
    val initialZoom=if(previewPoints.isEmpty()) { if(initiallyFollowing && location.canFollow) 6f else 1f } else min(campus.mapWidth/(previewPoints.maxOf { it.x }-previewPoints.minOf { it.x }+150),campus.mapHeight/(previewPoints.maxOf { it.y }-previewPoints.minOf { it.y }+150)).toFloat().coerceIn(.5f,8f)
    var zoom by remember { mutableFloatStateOf(initialZoom) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    var center by remember(campus) { mutableStateOf(initialCenter) }
    var following by remember { mutableStateOf(initiallyFollowing) }
    val fix=location.fix
    val current=fix?.let { projectWgs84(it.latitude,it.longitude,campus.originLatitude,campus.originLongitude) }
    // Drawn only: the camera never follows it and nothing is planned from it.
    val lastKnown=location.lastKnown?.let { projectWgs84(it.latitude,it.longitude,campus.originLatitude,campus.originLongitude) }
    LaunchedEffect(current,location.canFollow,following) {
        if (following && location.canFollow && current != null) { center=current; pan=Offset.Zero }
    }
    var saved2d by remember { mutableStateOf<Triple<Point,Float,Offset>?>(null) }
    var saved2dFollowing by remember { mutableStateOf(initiallyFollowing) }
    // Only 3D enters the closest permitted view, anchored on a usable measured position.
    LaunchedEffect(show3d) {
        if(show3d) {
            saved2d=Triple(center,zoom,pan);saved2dFollowing=following
            if(location.canFollow && current!=null) {
                center=current; pan=Offset.Zero; zoom=12f; following=true
            }
        } else saved2d?.let { previous ->
            center=previous.first;zoom=previous.second;pan=previous.third;following=saved2dFollowing
            saved2d=null
        }
    }
    val transform: (Offset,Float) -> Unit = { move,scale ->
        if(show3d && abs(scale-1f)>=.001f && location.canFollow && current!=null) {
            center=current;pan=Offset.Zero;following=true
        } else if(!following || abs(scale-1f)<.001f) {
            if(move.getDistance()>1f) following=false
            pan+=move
        }
        zoom=(zoom*scale).coerceIn(.5f,12f)
    }
    BoxWithConstraints(modifier.clipToBounds()) {
        val statusLimit=maxHeight*.38f
        if (show3d) CampusOverview(campus,route,current,selectedDestinationId,center,zoom,pan,transform,fix?.accuracyMetres,location.canFollow,headingDegrees,lastKnown)
        else CampusMap(campus,route,current,fix?.accuracyMetres,location.canFollow,selectedDestinationId,center,zoom,pan,transform,onDestinationSelected,headingDegrees, if(showSensors) sensors else emptyList(), bleLayers.coverageOn, bleMarkerOverlay(campus,bleLayers.comparison,location), lastKnown)
        if(showControls) Row(Modifier.align(Alignment.TopCenter).fillMaxWidth().horizontalScroll(rememberScrollState()).padding(6.dp), horizontalArrangement=Arrangement.spacedBy(4.dp)) {
            MapControl(if(show3d) "2D" else "3D", "2D/3D 전환") { show3d=!show3d; on3dChanged(show3d); pan=Offset.Zero }
            MapControl("내 위치", "내 위치 또는 위치 설정") {
                when {
                    location.condition==LocationCondition.PERMISSION_REQUIRED -> if(permissionDenied) onOpenLocationSettings() else onRequestLocation()
                    location.condition==LocationCondition.DISABLED -> onOpenLocationSettings()
                    current!=null -> { center=current; pan=Offset.Zero; zoom=if(show3d) 12f else 6f; following=location.canFollow }
                    lastKnown!=null -> { center=lastKnown; pan=Offset.Zero; zoom=if(show3d) 12f else 6f; following=false }
                }
            }
            MapControl("전체", "캠퍼스 전체 보기") { center=campus.center; pan=Offset.Zero; zoom=1f; following=false }
            if(bleLayers.enabled && !show3d) MapControl(if(bleLayers.coverageVisible) "구역 끄기" else "수신 구역", if(bleLayers.coverageVisible) "BLE 수신 구역 표시 끄기" else "BLE 수신 구역 표시 켜기") { bleLayers.onCoverageToggle() }
        }
        Column(Modifier.align(Alignment.BottomStart).padding(bottom=bottomOverlayInset).padding(4.dp)) {
            BleMapStatus(campus, bleLayers, show3d, location)
            if(location.condition==LocationCondition.PERMISSION_REQUIRED) {
                FilledTonalButton(onClick=if(permissionDenied) onOpenLocationSettings else onRequestLocation) { Text(if(permissionDenied) "위치 권한 설정" else "내 위치 표시 허용") }
            } else if(location.condition==LocationCondition.DISABLED) {
                FilledTonalButton(onClick=onOpenLocationSettings) { Text("기기 위치 켜기") }
            }
            if (showSensors && !show3d && sensors.isEmpty()) Text(if(loadingSensors) "센서 목록 확인 중" else "센서 목록 없음")
            MapAttribution()
        }
    }
}

@Composable
private fun MapControl(label: String, description: String, onClick: () -> Unit) {
    FilledTonalButton(onClick=onClick,modifier=Modifier.heightIn(min=48.dp).widthIn(min=48.dp).semantics { contentDescription=description },contentPadding=PaddingValues(horizontal=10.dp,vertical=4.dp)) {
        Text(label,maxLines=1,style=MaterialTheme.typography.labelLarge)
    }
}

/** Wall-clock time of a measurement, as shown beside the last known position. */
fun lastFixClock(utcMs: Long, zone: java.util.TimeZone = java.util.TimeZone.getDefault()): String =
    java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).apply { timeZone = zone }.format(java.util.Date(utcMs))

fun locationMessage(state: MapLocationState, denied: Boolean = false, zone: java.util.TimeZone = java.util.TimeZone.getDefault()): String {
    // RF-11: while the position cannot be confirmed, say when it was last measured instead of "no position".
    val last=state.lastKnown?.let { " · 마지막 위치 ${lastFixClock(it.measuredAtUtcMs,zone)}" }
    val accuracy=state.fix?.accuracyMetres?.let { " · 정확도 반경 약 ${ceil(it).toInt()}m" }.orEmpty()
    val sourceLabel=if(state.fix?.isMock==true) "시험 위치 (Mock)" else when(state.fix?.source) {
        "gps" -> "GPS 위치"
        "network" -> "네트워크 위치"
        else -> "현재 위치"
    }
    return when(state.condition) {
        LocationCondition.PERMISSION_REQUIRED -> if(denied) "위치 권한 거부됨 · 현재 위치 없음" else "위치 권한 필요 · 현재 위치 없음"
        // RF-51: until a position is received the text starts with "위치 확인 중".
        LocationCondition.WAITING -> if(last!=null) "위치 확인 중$last" else "위치 확인 중 · 실외에서 잠시 기다려 주세요"
        LocationCondition.VALID -> "$sourceLabel · ${state.ageSeconds ?: 0}초 전$accuracy"
        LocationCondition.UNCERTAIN -> "위치 불확실${if(state.fix?.approximate==true) " (대략적 위치)" else ""}$accuracy"
        LocationCondition.STALE -> "위치 오래됨 · 최근 위치를 기다리는 중"
        LocationCondition.DISABLED -> if(last!=null) "기기 위치 서비스 꺼짐 · 위치 확인 불가$last" else "기기 위치 서비스 꺼짐 · 실시간 위치 아님"
        LocationCondition.UNAVAILABLE -> if(last!=null) "위치 확인 불가$last" else "위치 확인 불가 · 현재 위치 없음"
        LocationCondition.PAUSED -> if(last!=null) "위치 갱신 일시 중지$last" else "위치 갱신 일시 중지 · 실시간 위치 아님"
    }
}

@Composable
private fun CampusMap(campus: Campus, route: Route?, current: Point?, accuracy: Double?, reliable: Boolean, selected: String?, center: Point, zoom: Float, pan: Offset, onTransform: (Offset, Float) -> Unit, onSelect: (String) -> Unit, headingDegrees: Double?, sensors: List<Pair<String, Point>>, coverageOn: Boolean = false, bleOverlay: BleMapOverlay = NoBleOverlay, lastKnown: Point? = null) {
    Canvas(Modifier.fillMaxSize().clipToBounds()
        .pointerInput(Unit) { detectTransformGestures { _, move, scale, _ -> onTransform(move, scale) } }
        .pointerInput(zoom, pan, center, campus) {
            detectTapGestures { tap ->
                val scale = min(size.width / campus.mapWidth, size.height / campus.mapHeight) * zoom
                fun point(p: Point) = Offset(size.width / 2f + (p.x - center.x).toFloat() * scale, size.height / 2f - (p.y - center.y).toFloat() * scale) + pan
                campus.destinations.minByOrNull { (point(campus.byId.getValue(it.nodeId).position) - tap).getDistance() }?.takeIf { (point(campus.byId.getValue(it.nodeId).position) - tap).getDistance() < 28.dp.toPx() }?.let { onSelect(it.id) }
            }
        }) {
        drawRect(Color(0xFFF5F5F5))
        val scale = min(size.width / campus.mapWidth, size.height / campus.mapHeight) * zoom
        fun point(p: Point) = Offset(size.width / 2 + (p.x - center.x).toFloat() * scale, size.height / 2 - (p.y - center.y).toFloat() * scale) + pan
        if (campus.boundary.isNotEmpty()) {
            val boundaryPath = Path().apply {
                campus.boundary.forEachIndexed { index, p -> val q = point(p); if (index == 0) moveTo(q.x, q.y) else lineTo(q.x, q.y) }; close()
            }
            drawPath(boundaryPath, Color(0xFFEEEEEE))
            drawPath(boundaryPath, Color(0xFFC6C6C6), style = Stroke(1.5.dp.toPx()))
        }
        if (coverageOn) drawCoverage(campus, ::point)
        // Complete each layer before the next so adjoining segments have no scalloped borders.
        for ((color, width) in listOf(Color(0xFFDADADA) to 9f, Color.White to 7f)) {
            for (edge in campus.edges.filter { it.accessible }) {
                val a = point(campus.byId.getValue(edge.from).position)
                val b = point(campus.byId.getValue(edge.to).position)
                drawLine(color, a, b, width * scale, StrokeCap.Round)
            }
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.rgb(80, 80, 80); textSize = 11.dp.toPx(); textAlign = Paint.Align.CENTER }
        campus.buildings.forEach { b ->
            val c = point(b.center); val dim = Size(b.width.toFloat() * scale, b.depth.toFloat() * scale)
            if (b.footprint.isNotEmpty()) {
                val outline = Path().apply { b.footprint.forEachIndexed { i, p -> val q = point(p); if (i == 0) moveTo(q.x, q.y) else lineTo(q.x, q.y) }; close() }
                // A small neutral shadow separates white footprints from the pale ground.
                val shadowOffset = 1.5.dp.toPx()
                withTransform({ translate(shadowOffset, shadowOffset) }) {
                    drawPath(outline, Color(0x1A000000))
                }
                drawPath(outline, Color(0xFFFAFAFA))
                drawPath(outline, Color(0xFFD0D0D0), style = Stroke(1f))
            } else drawRect(Color(0xFFF8F8F8), c - Offset(dim.width / 2, dim.height / 2), dim)
            if (zoom >= 2.5f && b.name.isNotBlank()) drawContext.canvas.nativeCanvas.drawText(b.name, c.x, c.y + 4.dp.toPx(), paint)
        }
        route?.nodes?.zipWithNext()?.forEachIndexed { index,(a,b) ->
            drawLine(if (route.origin == RouteOrigin.SHARED) Color(0xFF16834A) else Color(0xFF2166F3), point(a.position), point(b.position), 4.dp.toPx(), StrokeCap.Round,
                pathEffect=if(index==0 && route.hasUnmappedApproach()) PathEffect.dashPathEffect(floatArrayOf(8.dp.toPx(),6.dp.toPx())) else null)
        }
        campus.destinations.forEach { drawCircle(Color(0xFF999999), 2.dp.toPx(), point(campus.byId.getValue(it.nodeId).position)) }
        campus.destinations.firstOrNull { it.id == selected }?.let {
            val destination = point(campus.byId.getValue(it.nodeId).position)
            drawCircle(Color(0xFF303030), 11.dp.toPx(), destination)
            drawCircle(Color.White, 4.dp.toPx(), destination)
        }
        // A shared route shows where it begins and where it ends: a green ring at its start, a green dot at its end.
        // The end of a coordinate route is where arrival is announced, and may lie a little off the destination.
        if (route != null && route.origin == RouteOrigin.SHARED && route.nodes.size >= 2) {
            val green = Color(0xFF16834A)
            val start = point(route.nodes.first().position); val end = point(route.nodes.last().position)
            drawCircle(Color.White, 7.dp.toPx(), start)
            drawCircle(green, 7.dp.toPx(), start, style = Stroke(3.dp.toPx()))
            drawCircle(green, 6.dp.toPx(), end)
            drawCircle(Color.White, 7.dp.toPx(), end, style = Stroke(2.dp.toPx()))
        }
        sensors.forEach { (id, position) ->
            val c = point(position)
            drawCircle(Color.DarkGray, 4.dp.toPx(), c)
            drawContext.canvas.nativeCanvas.drawText(id.takeLast(2), c.x + 6.dp.toPx(), c.y, paint)
        }
        // RF-11: where the phone was last located, while the current position cannot be confirmed. A faded hollow
        // ring with no accuracy circle and no heading, so it is not taken for the live dot; it stays where it is.
        if (current == null) lastKnown?.let { position ->
            val marker = point(position)
            val grey = Color(0xFF777777)
            drawCircle(Color.White.copy(alpha=.70f), 9.dp.toPx(), marker)
            drawCircle(grey.copy(alpha=.55f), 9.dp.toPx(), marker, style=Stroke(2.dp.toPx(), pathEffect=PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(),3.dp.toPx()))))
            drawCircle(grey.copy(alpha=.45f), 3.dp.toPx(), marker)
        }
        current?.let { position ->
            val marker = point(position)
            val color = if (reliable) Color(0xFF2166F3) else Color(0xFF777777)
            accuracy?.let { metres ->
                val radius=(metres * scale).toFloat()
                drawCircle(color.copy(alpha=.10f), radius, marker)
                drawCircle(color.copy(alpha=.45f), radius, marker, style=Stroke(1.dp.toPx()))
            }
            headingDegrees?.takeIf { reliable }?.let { heading ->
                val angle=Math.toRadians(heading)
                val forward=Offset(sin(angle).toFloat(),-cos(angle).toFloat())
                val right=Offset(cos(angle).toFloat(),sin(angle).toFloat())
                val tip=marker+forward*27.dp.toPx()
                val left=marker+forward*12.dp.toPx()-right*7.dp.toPx()
                val side=marker+forward*12.dp.toPx()+right*7.dp.toPx()
                val pointer=Path().apply { moveTo(tip.x,tip.y); lineTo(left.x,left.y); lineTo(side.x,side.y); close() }
                drawPath(pointer,Color.White,style=Stroke(3.dp.toPx(),join=androidx.compose.ui.graphics.StrokeJoin.Round))
                drawPath(pointer,color)
            }
            drawCircle(color.copy(alpha=.20f),17.dp.toPx(),marker)
            drawCircle(color,8.dp.toPx(),marker)
            drawCircle(Color.White,9.dp.toPx(),marker,style=Stroke(2.dp.toPx()))
        }
        bleOverlay(::point, scale)
    }
}

@Composable
fun MapAttribution() {
    val uri = LocalUriHandler.current
    val context=androidx.compose.ui.platform.LocalContext.current
    val preferences=remember { context.getSharedPreferences("appearance",android.content.Context.MODE_PRIVATE) }
    var expanded by remember { mutableStateOf(preferences.getBoolean("attributionExpanded",false)) }
    var open by remember { mutableStateOf(false) }
    DisposableEffect(preferences) {
        val listener=android.content.SharedPreferences.OnSharedPreferenceChangeListener { _,key ->
            if(key=="attributionExpanded") expanded=preferences.getBoolean(key,false)
        }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        onDispose { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    Surface(color = Color.Transparent) {
        Row(verticalAlignment=Alignment.CenterVertically) {
            if(expanded) {
                Text("© OpenStreetMap contributors · ODbL",
                    Modifier.weight(1f,fill=false).clickable { open=true }.padding(6.dp),style=MaterialTheme.typography.labelSmall)
                IconButton(onClick={expanded=false;preferences.edit().putBoolean("attributionExpanded",false).apply()},
                    modifier=Modifier.semantics { contentDescription="지도 출처 접기" }) { Text("‹") }
            } else {
                TextButton(onClick={expanded=true;preferences.edit().putBoolean("attributionExpanded",true).apply()},
                    contentPadding=PaddingValues(horizontal=8.dp,vertical=0.dp)) {
                    Text("ⓘ 지도 출처 ›",style=MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
    if(open) AlertDialog(onDismissRequest={open=false},title={Text("지도 출처")},
        text={Text("© OpenStreetMap contributors · ODbL")},
        confirmButton={TextButton(onClick={uri.openUri("https://www.openstreetmap.org/copyright")}) { Text("출처·라이선스 보기") }},
        dismissButton={TextButton(onClick={open=false}) { Text("닫기") }})
}
