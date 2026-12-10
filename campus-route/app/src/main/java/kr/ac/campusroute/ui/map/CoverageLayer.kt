package kr.ac.campusroute.ui.map

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.unit.dp
import kr.ac.campusroute.domain.model.Campus
import kr.ac.campusroute.domain.model.CoverageLevel
import kr.ac.campusroute.domain.model.Point
import kr.ac.campusroute.location.containsPoint
import kr.ac.campusroute.location.projectWgs84

/*
 * BLE reception zones of map.json `coverage` (B_TASK.md 3.3). Drawn on the 2D map under roads,
 * buildings, route and current position, clipped to the campus boundary. Zones differ by colour,
 * pattern and border, and the legend names each, so colour is never the only cue. The colours keep
 * clear of the map's blue (own route, current position), green (shared route) and greys.
 */

enum class CoveragePattern { FILL, STRIPES, CROSSHATCH, DOTTED_STRIPES }
enum class CoverageBorder { SOLID, DASHED, NONE }

/** Legend order. [UNSURVEYED] is every place inside the boundary that no zone covers. */
enum class CoverageStyle(val label: String, val argb: Long, val pattern: CoveragePattern, val border: CoverageBorder, val fillAlpha: Float) {
    AVAILABLE("수신 가능", 0xFFE65100, CoveragePattern.FILL, CoverageBorder.SOLID, .22f),
    UNSTABLE("불안정", 0xFFF9A825, CoveragePattern.STRIPES, CoverageBorder.DASHED, .22f),
    NONE("미수신", 0xFFC62828, CoveragePattern.CROSSHATCH, CoverageBorder.SOLID, .18f),
    UNSURVEYED("미조사", 0xFF9E9E9E, CoveragePattern.DOTTED_STRIPES, CoverageBorder.NONE, 0f);

    companion object {
        fun of(level: CoverageLevel) = when (level) {
            CoverageLevel.AVAILABLE -> AVAILABLE
            CoverageLevel.UNSTABLE -> UNSTABLE
            CoverageLevel.NONE -> NONE
        }
    }
}

/** Zone outlines in map metres, with the same projection as the boundary and the drawn map. */
internal fun coverageShapes(campus: Campus): List<Pair<CoverageStyle, List<Point>>> = campus.coverage.map { zone ->
    CoverageStyle.of(zone.level) to zone.outline.map { projectWgs84(it.latitude, it.longitude, campus.originLatitude, campus.originLongitude) }
}

/**
 * What the layer shows at [point]: the first zone containing it, else [CoverageStyle.UNSURVEYED]
 * inside the boundary; null outside the boundary (nothing is drawn there). Without a boundary only
 * zones are drawn, so places in no zone are null too.
 */
fun coverageAt(point: Point, campus: Campus): CoverageStyle? {
    if (campus.boundary.isNotEmpty() && !containsPoint(point, campus.boundary)) return null
    coverageShapes(campus).firstOrNull { (_, outline) -> containsPoint(point, outline) }?.let { return it.first }
    return if (campus.boundary.isNotEmpty()) CoverageStyle.UNSURVEYED else null
}

private fun polygon(points: List<Point>, toScreen: (Point) -> Offset) = Path().apply {
    points.forEachIndexed { index, p -> val q = toScreen(p); if (index == 0) moveTo(q.x, q.y) else lineTo(q.x, q.y) }
    close()
}

/** Fills the current clip with the style's tint and pattern; lines span the whole canvas. */
private fun DrawScope.fillPattern(style: CoverageStyle) {
    val color = Color(style.argb)
    if (style.fillAlpha > 0f) drawRect(color.copy(alpha = style.fillAlpha))
    val spacing = 8.dp.toPx()
    val width = 1.dp.toPx()
    val line = color.copy(alpha = if (style.pattern == CoveragePattern.DOTTED_STRIPES) .7f else .55f)
    val dots = if (style.pattern == CoveragePattern.DOTTED_STRIPES) PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 3.dp.toPx())) else null
    fun stripes(rising: Boolean) {
        var c = -size.height
        while (c < size.width) {
            if (rising) drawLine(line, Offset(c, size.height), Offset(c + size.height, 0f), width, pathEffect = dots)
            else drawLine(line, Offset(c, 0f), Offset(c + size.height, size.height), width, pathEffect = dots)
            c += spacing
        }
    }
    when (style.pattern) {
        CoveragePattern.FILL -> Unit
        CoveragePattern.STRIPES, CoveragePattern.DOTTED_STRIPES -> stripes(rising = true)
        CoveragePattern.CROSSHATCH -> { stripes(rising = true); stripes(rising = false) }
    }
}

private fun DrawScope.drawBorder(path: Path, style: CoverageStyle) {
    val effect = when (style.border) {
        CoverageBorder.NONE -> return
        CoverageBorder.DASHED -> PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))
        CoverageBorder.SOLID -> null
    }
    drawPath(path, Color(style.argb).copy(alpha = .8f), style = Stroke(1.5.dp.toPx(), pathEffect = effect))
}

/**
 * Draws every zone and, inside the boundary, the unsurveyed rest: boundary clip, then a Difference
 * clip with all zone outlines. Zones are clipped to the boundary too, so nothing outside campus shows.
 */
fun DrawScope.drawCoverage(campus: Campus, toScreen: (Point) -> Offset) {
    val zones = coverageShapes(campus).map { (style, outline) -> style to polygon(outline, toScreen) }
    val body: DrawScope.() -> Unit = {
        zones.forEach { (style, path) -> clipPath(path) { fillPattern(style) } }
        zones.forEach { (style, path) -> drawBorder(path, style) }
        if (campus.boundary.isNotEmpty()) {
            val covered = Path().apply { zones.forEach { addPath(it.second) } }
            clipPath(covered, ClipOp.Difference) { fillPattern(CoverageStyle.UNSURVEYED) }
        }
    }
    if (campus.boundary.isEmpty()) body() else clipPath(polygon(campus.boundary, toScreen)) { body() }
}

/** Legend with a pattern swatch per zone; colour, pattern and name together. */
@Composable
fun CoverageLegend(campus: Campus, modifier: Modifier = Modifier) {
    Surface(modifier, color = Color.White.copy(alpha = .92f), shape = MaterialTheme.shapes.small) {
        Column(Modifier.padding(horizontal = 8.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("BLE 수신 구역", style = MaterialTheme.typography.labelMedium)
            CoverageStyle.entries.forEach { style ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Canvas(Modifier.size(width = 22.dp, height = 12.dp)) {
                        fillPattern(style)
                        val border = Path().apply { addRect(androidx.compose.ui.geometry.Rect(Offset.Zero, size)) }
                        if (style.border == CoverageBorder.NONE) drawPath(border, Color(style.argb), style = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 2.dp.toPx()))))
                        else drawBorder(border, style)
                    }
                    Text(style.label, style = MaterialTheme.typography.labelSmall)
                }
            }
            if (campus.coverage.isEmpty()) Text("수신 구역 자료 없음 · 전부 미조사", style = MaterialTheme.typography.labelSmall)
        }
    }
}
