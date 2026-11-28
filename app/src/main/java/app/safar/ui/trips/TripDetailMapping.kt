package app.safar.ui.trips

import app.safar.data.TrackPoint
import app.safar.data.Trip
import app.safar.data.TripStop
import app.safar.data.avgMovingSpeedKmh
import app.safar.data.filterTrack
import app.safar.data.toFix
import app.safar.data.withTrackStats
import app.safar.ui.format.Formatters
import java.time.ZoneId
import kotlin.math.roundToInt

// Pure state mapping for one journal entry (trips.js `trip`). No Android imports.

/** Fuel bars at connect and disconnect, with the line the page prints under them. */
data class TripFuelUi(val start: Int, val end: Int, val max: Int, val aside: String, val note: String)

/**
 * A stop on the ride: a dot on the map and a row in the stops list. [label] is the rider's name for it, [number]
 * counts from 1 in time order and [time] is when the rider got there.
 */
data class TripStopUi(
    val lat: Double,
    val lng: Double,
    val label: String?,
    val id: Long = 0,
    val number: Int = 0,
    val time: String = "",
) {
    /** The list's title: the rider's name, else "Stop 2". */
    val name: String get() = label ?: "Stop $number"

    /** The map's short label: the rider's name, else the number the list shows. */
    val mapLabel: String get() = label ?: number.toString()
}

/** Longest stop name, as for a ride title. */
const val STOP_LABEL_MAX = 40

data class TripDetailUi(
    val id: Long,
    val number: Int,
    val day: String,
    val title: String,
    val km: Double,
    /** Developer mode only: where [km] came from, see [distanceSource]. */
    val distanceSource: String,
    val minutes: Long,
    val avgKmh: Float,
    val topKmh: Float,
    val odoStart: Int?,
    val odoEnd: Int?,
    val fuel: TripFuelUi?,
    /** Jitter-filtered fixes as (lat, lng), thinned for drawing. */
    val trackLat: List<Double>,
    val trackLng: List<Double>,
    val fixes: Int,
    val recording: Boolean,
    val note: String?,
    val stops: List<TripStopUi>,
)

sealed interface TripDetailState {
    data object Loading : TripDetailState
    data object Missing : TripDetailState
    data class Ready(val trip: TripDetailUi) : TripDetailState
}

private const val MAX_DRAWN_POINTS = 600

/** Aside and note for the fuel row (trips.js): bars used, km per bar, or a fill-up on the way. */
fun tripFuel(start: Int?, end: Int?, max: Int, km: Double): TripFuelUi? {
    if (start == null || end == null) return null
    val used = start - end
    val aside = when {
        used > 0 -> "$used bar${if (used > 1) "s" else ""} used"
        end > start -> "filled up"
        else -> "no change"
    }
    val note = when {
        end > start -> "You filled up on the way"
        used > 0 -> "About ${(km / used).roundToInt()} km per bar"
        else -> "Less than one bar used"
    }
    return TripFuelUi(start, end, max, aside, note)
}

/** Stored average, else the moving average from the track. */
fun tripAverage(trip: Trip, track: List<TrackPoint>): Float =
    if (trip.avgSpeedKmh > 0f) trip.avgSpeedKmh else avgMovingSpeedKmh(track.map { it.toFix() }).toFloat()

/** [trips] newest first (for the entry number), [track] in time order, [fuelBarsMax] from the paired model. */
fun tripDetail(
    trip: Trip,
    trips: List<Trip>,
    track: List<TrackPoint>,
    stops: List<TripStop> = emptyList(),
    fuelBarsMax: Int,
    recordingTripId: Long?,
    nowMillis: Long,
    zone: ZoneId,
    is24h: Boolean,
): TripDetailUi {
    // An open trip's row holds zeros until it ends: count it from the track saved so far.
    val trip = if (trip.endMillis == null) trip.withTrackStats(track) else trip
    val index = trips.indexOfFirst { it.id == trip.id }
    val kept = thin(filterTrack(track.map { it.toFix() }), MAX_DRAWN_POINTS)
    return TripDetailUi(
        id = trip.id,
        number = if (index < 0) trips.size + 1 else trips.size - index,
        day = dayTimeLabel(trip.startMillis, zone, is24h),
        title = trip.title,
        km = trip.distanceKm,
        distanceSource = distanceSource(trip, track),
        minutes = tripMinutes(trip, nowMillis),
        avgKmh = tripAverage(trip, track),
        topKmh = trip.topSpeedKmh,
        odoStart = trip.odoStartKm,
        odoEnd = trip.odoEndKm,
        fuel = tripFuel(trip.fuelBarsStart, trip.fuelBarsEnd, fuelBarsMax, trip.distanceKm),
        trackLat = kept.map { it.lat },
        trackLng = kept.map { it.lng },
        fixes = track.size,
        recording = recordingTripId == trip.id && trip.endMillis == null,
        note = trip.note,
        stops = stopsUi(stops, zone, is24h),
    )
}

/**
 * Matches [app.safar.phone.tripDistanceKm]: GPS distance is used whenever GPS moved, the odometer difference
 * only when it did not. A track of two or more points means GPS measured the ride.
 */
internal fun distanceSource(trip: Trip, track: List<TrackPoint>): String =
    if (track.size < 2 && trip.odoStartKm != null && trip.odoEndKm != null) "bike odometer" else "phone GPS"

/** Stops in time order, numbered from 1, with their arrival time on the phone's clock. */
fun stopsUi(stops: List<TripStop>, zone: ZoneId, is24h: Boolean): List<TripStopUi> =
    stops.sortedBy { it.index }.mapIndexed { i, s ->
        TripStopUi(s.lat, s.lng, s.label, s.id, i + 1, Formatters.clock(s.atMillis, zone, is24h))
    }

/** A stop name is saved trimmed, at most [STOP_LABEL_MAX] characters; blank clears it. */
fun cleanStopLabel(input: String): String? = input.trim().take(STOP_LABEL_MAX).trim().ifEmpty { null }

/** A rename is saved trimmed, at most [max] characters; blank keeps the old title. */
fun cleanTitle(input: String, old: String, max: Int = 40): String = input.trim().take(max).ifEmpty { old }
