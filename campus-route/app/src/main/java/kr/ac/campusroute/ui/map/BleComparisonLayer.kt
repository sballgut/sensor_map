package kr.ac.campusroute.ui.map

import android.graphics.Paint
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.dp
import kr.ac.campusroute.domain.model.Campus
import kr.ac.campusroute.domain.model.Point
import kr.ac.campusroute.location.MapLocationState
import kr.ac.campusroute.location.projectWgs84

/** Dark neutral for the BLE marker: told apart from the blue GPS circle by its diamond shape and label. */
const val BLE_MARKER_ARGB = 0xFF212121

/**
 * Extra drawing on top of the 2D map, given the map's own map-to-screen function and metres-to-pixels
 * scale. CampusMap calls it last, so whatever is drawn follows zoom and pan exactly like the map.
 */
typealias BleMapOverlay = DrawScope.(toScreen: (Point) -> Offset, scale: Float) -> Unit

val NoBleOverlay: BleMapOverlay = { _, _ -> }

/**
 * BLE estimate over the 2D map: a hollow diamond (dashed and labelled "BLE?" when uncertain), its
 * range circle, and a dashed line to the GPS dot only while a distance is shown.
 */
fun bleMarkerOverlay(campus: Campus, comparison: BleComparison?, gps: MapLocationState): BleMapOverlay {
    val marker = comparison as? BleComparison.Marker ?: return NoBleOverlay
    val position = projectWgs84(marker.latitude, marker.longitude, campus.originLatitude, campus.originLongitude)
    val gpsPoint = gps.fix?.takeIf { bleGpsReadout(marker, gps).distanceM != null }
        ?.let { projectWgs84(it.latitude, it.longitude, campus.originLatitude, campus.originLongitude) }
    return { toScreen, scale -> drawBleMarker(marker, toScreen(position), gpsPoint?.let(toScreen), (marker.rangeM * scale).toFloat()) }
}

private fun DrawScope.drawBleMarker(marker: BleComparison.Marker, c: Offset, gps: Offset?, radius: Float) {
    val dark = Color(BLE_MARKER_ARGB)
    val dashed = if (marker.uncertain) PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx())) else null
    gps?.let { drawLine(dark.copy(alpha = .7f), it, c, 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))) }
    drawCircle(dark.copy(alpha = .06f), radius, c)
    drawCircle(dark.copy(alpha = .45f), radius, c, style = Stroke(1.dp.toPx(), pathEffect = dashed))
    val r = 9.dp.toPx()
    val diamond = Path().apply { moveTo(c.x, c.y - r); lineTo(c.x + r, c.y); lineTo(c.x, c.y + r); lineTo(c.x - r, c.y); close() }
    drawPath(diamond, Color.White, style = Stroke(5.dp.toPx(), join = StrokeJoin.Round))
    drawPath(diamond, dark, style = Stroke(2.dp.toPx(), join = StrokeJoin.Round, pathEffect = if (marker.uncertain) PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())) else null))
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.rgb(33, 33, 33); textSize = 11.dp.toPx(); isFakeBoldText = true
        setShadowLayer(2.dp.toPx(), 0f, 0f, android.graphics.Color.WHITE)
    }
    drawContext.canvas.nativeCanvas.drawText(if (marker.uncertain) "BLE?" else "BLE", c.x + r + 3.dp.toPx(), c.y + 4.dp.toPx(), paint)
}

/** Card and legend at the map's bottom-left. Shows nothing unless the layers are enabled. */
@Composable
fun BleMapStatus(campus: Campus, layers: BleMapLayers, show3d: Boolean, gps: MapLocationState) {
    if (!layers.enabled) return
    Column(Modifier.padding(bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (layers.coverageOn && !show3d) CoverageLegend(campus)
        layers.comparison?.let { comparison ->
            Surface(color = Color.White.copy(alpha = .92f), shape = MaterialTheme.shapes.small) {
                Column(Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
                    Text("BLE 비교 (평가 모드) · ● GPS  ◇ BLE", style = MaterialTheme.typography.labelMedium)
                    if (show3d) Text("BLE 비교는 2D 지도에서만 표시", style = MaterialTheme.typography.labelSmall)
                    else bleComparisonLines(comparison, gps).forEach { Text(it, style = MaterialTheme.typography.labelSmall) }
                }
            }
        }
    }
}
