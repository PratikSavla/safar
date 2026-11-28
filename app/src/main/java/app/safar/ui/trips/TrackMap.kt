package app.safar.ui.trips

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.safar.ui.art.splinePath
import app.safar.ui.theme.Atlas
import app.safar.ui.theme.AtlasColors

/**
 * A GPS track drawn in ink on squared paper (art.js `trackSvg`), no map tiles. [big] adds START / END labels,
 * tick marks and stop labels for the trip page. [stops] are drawn as rust dots. [trackPad] is the margin around
 * the track ([projectTrack] `pad`).
 */
@Composable
fun TrackMap(
    lat: List<Double>,
    lng: List<Double>,
    modifier: Modifier = Modifier,
    big: Boolean = false,
    gridStep: Dp = if (big) 30.dp else 16.dp,
    description: String = "Map of the route",
    stops: List<TripStopUi> = emptyList(),
) {
    val c = Atlas.colors
    val measurer = rememberTextMeasurer()
    val labelStyle = Atlas.type.src.copy(color = c.ink3, fontSize = Atlas.type.src.fontSize * 0.82f)
    Canvas(modifier.semantics { contentDescription = description }) {
        drawGrid(c.rule, gridStep.toPx())
        val projection = trackProjection(lat, lng, size.width, size.height, trackPad(big).toPx()) ?: return@Canvas
        val track = lat.indices.map { projection.at(lat[it], lng[it]) }
        val pts = track.map { Offset(it.x, it.y) }
        val stopPts = stops.map { projection.at(it.lat, it.lng) }
        drawInk(pts, c, big)
        if (big) {
            drawTicks(pts, c)
            val spec = endLabelSpec(measurer, labelStyle)
            val ends = drawLabelledEnds(measurer, track, labelStyle, spec, c)
            drawStops(stopPts, c, big = true)
            drawStopLabels(measurer, stops, stopPts, track, labelStyle.copy(color = c.rust), spec, ends)
        } else {
            drawEnds(pts.first(), pts.last(), c, big = false)
            drawStops(stopPts, c, big = false)
        }
    }
}

/** The merged label for a ride that ends where it began. */
private const val START_AND_END = "START · END"

/** Margin between the box edge and the track. */
fun trackPad(big: Boolean): Dp = if (big) 34.dp else 10.dp

private fun DrawScope.drawGrid(color: Color, step: Float) {
    val w = 1.dp.toPx()
    var x = step
    while (x < size.width) {
        drawLine(color, Offset(x, 0f), Offset(x, size.height), w)
        x += step
    }
    var y = step
    while (y < size.height) {
        drawLine(color, Offset(0f, y), Offset(size.width, y), w)
        y += step
    }
}

private fun DrawScope.drawInk(pts: List<Offset>, c: AtlasColors, big: Boolean) {
    if (pts.size < 2) return
    val path = splinePath(pts, closed = false)
    drawPath(path, c.card, style = Stroke(7.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    val ink = (if (big) 3f else 2.2f).dp.toPx()
    drawPath(path, c.ink, style = Stroke(ink, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

private fun DrawScope.drawTicks(pts: List<Offset>, c: AtlasColors) {
    val every = maxOf(10, pts.size / 12)
    pts.forEachIndexed { i, p ->
        if (i % every != every / 2) return@forEachIndexed
        drawCircle(c.card, 2.2.dp.toPx(), p)
        drawCircle(c.ink2, 2.2.dp.toPx(), p, style = Stroke(1.2.dp.toPx()))
    }
}

private fun DrawScope.drawEnds(start: Offset, end: Offset, c: AtlasColors, big: Boolean) {
    drawCircle(c.moss, (if (big) 6.dp else 3.5.dp).toPx(), start)
    val half = (if (big) 5 else 3).dp.toPx()
    rotate(45f, pivot = end) {
        drawRect(c.rust, Offset(end.x - half, end.y - half), Size(half * 2, half * 2))
    }
}

private fun TextLayoutResult.labelSize() = LabelSize(size.width.toFloat(), size.height.toFloat())

private fun DrawScope.endLabelSpec(measurer: TextMeasurer, style: TextStyle) = EndLabelSpec(
    start = measurer.measure("START", style).labelSize(),
    end = measurer.measure("END", style).labelSize(),
    merged = measurer.measure(START_AND_END, style).labelSize(),
    gap = 10.dp.toPx(),
    mergeWithin = 16.dp.toPx(),
    markerHalf = 7.dp.toPx(),
    routeClearance = 3.5.dp.toPx(),
)

/** Markers and START / END labels placed by [placeEndLabels], so the two labels never overlap. */
private fun DrawScope.drawLabelledEnds(measurer: TextMeasurer, track: List<XY>, style: TextStyle, spec: EndLabelSpec, c: AtlasColors): EndLabels? {
    val ends = placeEndLabels(track, spec, size.width, size.height) ?: return null
    drawEnds(Offset(ends.startMarker.x, ends.startMarker.y), Offset(ends.endMarker.x, ends.endMarker.y), c, big = true)
    if (ends.end == null) {
        drawText(measurer.measure(START_AND_END, style), topLeft = Offset(ends.start.x, ends.start.y))
    } else {
        drawText(measurer.measure("START", style), topLeft = Offset(ends.start.x, ends.start.y))
        drawText(measurer.measure("END", style), topLeft = Offset(ends.end.x, ends.end.y))
    }
    return ends
}

private fun DrawScope.drawStops(pts: List<XY>, c: AtlasColors, big: Boolean) {
    val r = (if (big) 4.dp else 2.5.dp).toPx()
    for (p in pts) {
        drawCircle(c.card, r + 1.dp.toPx(), Offset(p.x, p.y))
        drawCircle(c.rust, r, Offset(p.x, p.y))
    }
}

/** Each stop's name (or number) beside its dot, where [placeStopLabels] finds room clear of everything else. */
private fun DrawScope.drawStopLabels(
    measurer: TextMeasurer,
    stops: List<TripStopUi>,
    pts: List<XY>,
    track: List<XY>,
    style: TextStyle,
    spec: EndLabelSpec,
    ends: EndLabels?,
) {
    if (stops.isEmpty()) return
    val texts = stops.map { measurer.measure(it.mapLabel, style, maxLines = 1) }
    val avoid = ends?.let {
        listOfNotNull(it.start, it.end, markerBox(it.startMarker, spec.markerHalf), markerBox(it.endMarker, spec.markerHalf))
    }.orEmpty()
    val stopSpec = spec.copy(markerHalf = 5.dp.toPx(), gap = 7.dp.toPx())
    val boxes = placeStopLabels(pts, texts.map { it.labelSize() }, track, stopSpec, size.width, size.height, avoid)
    boxes.forEachIndexed { i, box -> if (box != null) drawText(texts[i], topLeft = Offset(box.x, box.y)) }
}
