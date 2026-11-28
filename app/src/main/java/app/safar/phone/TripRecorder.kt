package app.safar.phone

import app.safar.core.ClusterReading
import app.safar.data.GpsFix
import app.safar.data.TrackFilter
import app.safar.data.TrackPoint
import app.safar.data.Trip
import app.safar.data.TripEnd
import app.safar.data.TripRepository
import app.safar.data.autoTripTitle
import app.safar.data.avgMovingSpeedKmh
import app.safar.data.withTrackStats
import kotlinx.coroutines.flow.first
import java.time.ZoneId

/** Track points written per repository call. */
const val TRACK_BATCH = 20

/** Open trips found by [TripRecorder.closeOpenTrips]: [kept] were finished, [deleted] were too short. */
data class OpenTrips(val kept: Int, val deleted: Int)

/**
 * Records one trip at a time (docs 12.4 E5): the Trip row at start, filtered track points in batches, and
 * distance, speeds, odometer and fuel bars at the end. Trips under [MIN_TRIP_KM] are deleted. A trip left open
 * by a process that died is finished from its saved points on the next start ([closeOpenTrips]). Pure Kotlin;
 * not thread-safe (the ride tracker calls it from one coroutine). [trips] is read lazily.
 */
class TripRecorder(
    private val trips: () -> TripRepository,
    private val zone: ZoneId = ZoneId.systemDefault(),
) {
    private var trip: Trip? = null
    private var filter = TrackFilter()
    private val fixes = ArrayList<GpsFix>()
    private val pending = ArrayList<TrackPoint>()

    var topSpeedKmh: Float = 0f
        private set

    val tripId: Long? get() = trip?.id

    /** Saves a new Trip row. [reading] is the current cluster frame, if the bike is connected. */
    suspend fun start(nowMillis: Long, reading: ClusterReading?): Long {
        val draft = Trip(
            title = autoTripTitle(nowMillis, zone),
            startMillis = nowMillis,
            endMillis = null,
            distanceKm = 0.0,
            topSpeedKmh = 0f,
            avgSpeedKmh = 0f,
            odoStartKm = reading?.odometerKm,
            odoEndKm = null,
            fuelBarsStart = reading?.fuelBars,
            fuelBarsEnd = null,
        )
        val id = trips().start(draft)
        trip = draft.copy(id = id)
        filter = TrackFilter()
        fixes.clear()
        pending.clear()
        topSpeedKmh = 0f
        return id
    }

    /** Fills the start odometer and fuel bars from the first cluster frame after a movement start. */
    fun onReading(reading: ClusterReading) {
        trip = trip?.let { t ->
            t.copy(odoStartKm = t.odoStartKm ?: reading.odometerKm, fuelBarsStart = t.fuelBarsStart ?: reading.fuelBars)
        }
    }

    /** Adds a fix that passes [TrackFilter]. [speedKmh] counts for the top speed when plausible. */
    suspend fun onFix(fix: GpsFix, speedKmh: Float?) {
        val t = trip ?: return
        if (filter.accept(fix) == null) return
        fixes += fix
        if (speedKmh != null && speedKmh <= MAX_GPS_KMH) topSpeedKmh = maxOf(topSpeedKmh, speedKmh)
        pending += TrackPoint(t.id, fix.atMillis, fix.lat, fix.lng, speedKmh ?: 0f)
        if (pending.size >= TRACK_BATCH) flush()
    }

    /** Ends the trip. Returns the saved trip, or null when it was too short and deleted (or none was running). */
    suspend fun end(nowMillis: Long, reading: ClusterReading?): Trip? {
        val t = trip ?: return null
        val odoEnd = reading?.odometerKm
        val distance = tripDistanceKm(filter.distanceM / 1000.0, t.odoStartKm, odoEnd)
        if (!keepTrip(distance)) {
            pending.clear()
            trip = null
            trips().delete(t.id)
            return null
        }
        flush()
        trip = null
        val end = TripEnd(
            endMillis = nowMillis,
            distanceKm = distance,
            topSpeedKmh = topSpeedKmh,
            avgSpeedKmh = avgMovingSpeedKmh(fixes).toFloat(),
            odoStartKm = t.odoStartKm,
            odoEndKm = odoEnd,
            fuelBarsStart = t.fuelBarsStart,
            fuelBarsEnd = reading?.fuelBars ?: t.fuelBarsEnd,
        )
        // The rider may have renamed the ride or added a note meanwhile: write only the measured fields.
        return trips().finish(t.id, end)
    }

    /**
     * Finishes trips left open (no end time) by a process that died mid-trip, other than the one recording:
     * distance and speeds from their saved track points, end time from the last point. The last unsaved batch
     * is lost. Trips under [MIN_TRIP_KM] are deleted. [onClosed] runs with the id of each trip kept.
     */
    suspend fun closeOpenTrips(onClosed: suspend (Long) -> Unit = {}): OpenTrips {
        val repo = trips()
        val open = repo.trips.first().filter { it.endMillis == null && it.id != trip?.id }
        var kept = 0
        for (t in open) {
            val points = repo.track(t.id).first()
            val counted = t.withTrackStats(points)
            if (!keepTrip(counted.distanceKm)) {
                repo.delete(t.id)
                continue
            }
            repo.finish(t.id, counted.endOf(points.maxOfOrNull { it.atMillis } ?: t.startMillis))
            kept++
            onClosed(t.id)
        }
        return OpenTrips(kept, open.size - kept)
    }

    private fun Trip.endOf(endMillis: Long) =
        TripEnd(endMillis, distanceKm, topSpeedKmh, avgSpeedKmh, odoStartKm, odoEndKm, fuelBarsStart, fuelBarsEnd)

    private suspend fun flush() {
        if (pending.isEmpty()) return
        val batch = pending.toList()
        pending.clear()
        trips().addPoints(batch)
    }
}
