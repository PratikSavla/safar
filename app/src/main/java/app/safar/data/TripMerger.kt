package app.safar.data

/** Longest trip note the rider can type, and the cap on a merged trip's joined notes. */
const val TRIP_NOTE_MAX = 400

/**
 * Result of merging two or more trips. [trip] holds the combined statistics; [track] is the
 * concatenated GPS points in time order; [stops] holds the sources' own stops plus each join point.
 */
data class MergeResult(val trip: Trip, val track: List<TrackPoint>, val stops: List<TripStop>)

/**
 * Merges [trips] (≥ 2, any order) with their [tracks] and existing [stops] into one entry.
 *
 * Rules:
 * - distanceKm = sum of all source distances; topSpeedKmh = max of all source top speeds
 * - avgSpeedKmh = Σ distance / Σ moving time, a leg's moving time being distanceKm / avgSpeedKmh
 *   (legs with no average are skipped); 0 when no leg has one
 * - odoStartKm / fuelBarsStart = first known value in time order; odoEndKm / fuelBarsEnd = last known value
 * - note = the sources' non-blank notes in time order, joined by a blank line, capped at [TRIP_NOTE_MAX]
 * - stops = the sources' stops (labels kept) plus one per join point (last GPS fix of every leg but the last),
 *   sorted by time and numbered from 0. TripStop.tripId is 0: the caller sets the merged trip's real id.
 */
fun mergeTrips(
    trips: List<Trip>,
    tracks: Map<Long, List<TrackPoint>>,
    title: String,
    stops: Map<Long, List<TripStop>> = emptyMap(),
): MergeResult {
    require(trips.size >= 2) { "Need at least 2 trips to merge" }
    val sorted = trips.sortedBy { it.startMillis }
    val merged = Trip(
        id = 0,
        title = title,
        startMillis = sorted.first().startMillis,
        endMillis = sorted.last().endMillis,
        distanceKm = sorted.sumOf { it.distanceKm },
        topSpeedKmh = sorted.maxOf { it.topSpeedKmh },
        avgSpeedKmh = movingAvgSpeed(sorted),
        odoStartKm = sorted.firstNotNullOfOrNull { it.odoStartKm },
        odoEndKm = sorted.lastNotNullOfOrNull { it.odoEndKm },
        fuelBarsStart = sorted.firstNotNullOfOrNull { it.fuelBarsStart },
        fuelBarsEnd = sorted.lastNotNullOfOrNull { it.fuelBarsEnd },
        note = joinedNotes(sorted),
    )
    val track = sorted.flatMap { t -> (tracks[t.id] ?: emptyList()).sortedBy { it.atMillis } }
    return MergeResult(merged, track, mergedStops(sorted, tracks, stops))
}

private fun mergedStops(sorted: List<Trip>, tracks: Map<Long, List<TrackPoint>>, stops: Map<Long, List<TripStop>>): List<TripStop> {
    val joins = sorted.dropLast(1).mapNotNull { t ->
        val lastFix = (tracks[t.id] ?: emptyList()).maxByOrNull { it.atMillis } ?: return@mapNotNull null
        TripStop(tripId = 0, index = 0, lat = lastFix.lat, lng = lastFix.lng, atMillis = lastFix.atMillis)
    }
    val existing = sorted.flatMap { t -> (stops[t.id] ?: emptyList()).sortedBy { it.index } }
    return (existing + joins).sortedBy { it.atMillis }.mapIndexed { i, s -> s.copy(tripId = 0, index = i) }
}

private fun joinedNotes(sorted: List<Trip>): String? =
    sorted.mapNotNull { it.note?.trim()?.ifEmpty { null } }.joinToString("\n\n").take(TRIP_NOTE_MAX).trim().ifEmpty { null }

private fun <T, R : Any> List<T>.lastNotNullOfOrNull(transform: (T) -> R?): R? = asReversed().firstNotNullOfOrNull(transform)

private fun movingAvgSpeed(trips: List<Trip>): Float {
    val moving = trips.filter { it.avgSpeedKmh > 0f && it.distanceKm > 0.0 }
    val hours = moving.sumOf { it.distanceKm / it.avgSpeedKmh }
    if (hours <= 0.0) return 0f
    return (moving.sumOf { it.distanceKm } / hours).toFloat()
}
