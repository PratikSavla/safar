package app.safar.ui.trips

import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min

// Projects GPS fixes into a drawing box (art.js `trackPath`), with no map tiles: an equirectangular
// projection around the track's middle latitude, north up, scaled to fit and centred. Pure Kotlin.

private const val METRES_PER_DEGREE = 111_320.0
private val NICE_METRES = intArrayOf(10, 20, 50, 100, 200, 500, 1_000, 2_000, 5_000, 10_000, 20_000, 50_000, 100_000, 200_000)

/** A point in box coordinates (pixels, y down). */
data class XY(val x: Float, val y: Float)

/** [points] in the box; [pxPerMetre] is the drawing scale (0 for an empty track). */
data class ProjectedTrack(val points: List<XY>, val pxPerMetre: Double)

/** A scale bar: [px] long on screen, standing for [metres] on the ground. */
data class ScaleBar(val metres: Int, val px: Float, val label: String)

/** Keeps at most [max] points, evenly spaced, always with the first and the last. */
fun <T> thin(points: List<T>, max: Int): List<T> {
    if (points.size <= max || max < 2) return points
    val step = (points.size - 1).toDouble() / (max - 1)
    return List(max) { i -> points[min(points.size - 1, (i * step + 0.5).toInt())] }
}

/**
 * Fits ([lat], [lng]) pairs into a [width] x [height] box with [pad] on every side. A single point (or a track
 * that never moved) lands in the centre.
 */
fun projectTrack(lat: List<Double>, lng: List<Double>, width: Float, height: Float, pad: Float): ProjectedTrack {
    val projection = trackProjection(lat, lng, width, height, pad) ?: return ProjectedTrack(emptyList(), 0.0)
    return ProjectedTrack(lat.indices.map { projection.at(lat[it], lng[it]) }, projection.pxPerMetre)
}

/** The box projection [projectTrack] fits a track with; [at] places any other fix (a stop) on the same map. */
class TrackProjection internal constructor(
    private val minLat: Double,
    private val maxLat: Double,
    private val minLng: Double,
    private val kx: Double,
    private val ox: Double,
    private val oy: Double,
    val pxPerMetre: Double,
) {
    fun at(lat: Double, lng: Double): XY =
        XY((ox + (lng - minLng) * kx * pxPerMetre).toFloat(), (oy + (maxLat - lat) * METRES_PER_DEGREE * pxPerMetre).toFloat())
}

/** The projection that fits ([lat], [lng]) into the box, or null for an empty track. */
fun trackProjection(lat: List<Double>, lng: List<Double>, width: Float, height: Float, pad: Float): TrackProjection? {
    if (lat.isEmpty() || lat.size != lng.size) return null
    val minLat = lat.min()
    val maxLat = lat.max()
    val minLng = lng.min()
    val kx = cos(Math.toRadians((minLat + maxLat) / 2)) * METRES_PER_DEGREE
    val spanX = (lng.max() - minLng) * kx
    val spanY = (maxLat - minLat) * METRES_PER_DEGREE
    val fitX = if (spanX > 0) (width - 2 * pad) / spanX else Double.MAX_VALUE
    val fitY = if (spanY > 0) (height - 2 * pad) / spanY else Double.MAX_VALUE
    val scale = min(fitX, fitY).let { if (it == Double.MAX_VALUE) 0.0 else max(0.0, it) }
    return TrackProjection(minLat, maxLat, minLng, kx, (width - spanX * scale) / 2, (height - spanY * scale) / 2, scale)
}

/** The longest round distance whose bar fits in [maxPx]; null when the scale is unknown or too small. */
fun scaleBar(pxPerMetre: Double, maxPx: Float): ScaleBar? {
    if (pxPerMetre <= 0.0) return null
    val metres = NICE_METRES.lastOrNull { it * pxPerMetre <= maxPx } ?: return null
    val label = if (metres >= 1000) "${metres / 1000} km" else "$metres m"
    return ScaleBar(metres, (metres * pxPerMetre).toFloat(), label)
}
