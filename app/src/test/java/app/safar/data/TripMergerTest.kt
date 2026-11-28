package app.safar.data

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TripMergerTest {
    private fun sampleTrip(
        id: Long,
        startMillis: Long,
        endMillis: Long?,
        distanceKm: Double = 10.0,
        topSpeedKmh: Float = 60f,
        avgSpeedKmh: Float = 40f,
        odoStartKm: Int? = 100,
        odoEndKm: Int? = 110,
        fuelBarsStart: Int? = 6,
        fuelBarsEnd: Int? = 5,
        note: String? = null,
    ) = Trip(
        id = id,
        title = "Trip $id",
        startMillis = startMillis,
        endMillis = endMillis,
        distanceKm = distanceKm,
        topSpeedKmh = topSpeedKmh,
        avgSpeedKmh = avgSpeedKmh,
        odoStartKm = odoStartKm,
        odoEndKm = odoEndKm,
        fuelBarsStart = fuelBarsStart,
        fuelBarsEnd = fuelBarsEnd,
        note = note,
    )

    private fun pt(tripId: Long, atMillis: Long, lat: Double = 12.0, lng: Double = 77.0, speed: Float = 30f) =
        TrackPoint(tripId = tripId, atMillis = atMillis, lat = lat, lng = lng, speedKmh = speed)

    @Test
    fun requiresAtLeastTwoTrips() {
        val trip = sampleTrip(1, 1000, 2000)
        assertFailsWith<IllegalArgumentException> {
            mergeTrips(listOf(trip), emptyMap(), "Merged")
        }
    }

    @Test
    fun twoTripsMergeBasicStatsAndTracks() {
        val t1 = sampleTrip(1, 1000, 2000, distanceKm = 10.0, topSpeedKmh = 50f, avgSpeedKmh = 40f, odoStartKm = 100, odoEndKm = 110)
        val t2 = sampleTrip(2, 3000, 5000, distanceKm = 15.0, topSpeedKmh = 70f, avgSpeedKmh = 55f, odoStartKm = 110, odoEndKm = 125)

        val pts1 = listOf(pt(1, 1200, 12.1, 77.1), pt(1, 1800, 12.2, 77.2))
        val pts2 = listOf(pt(2, 3200, 12.3, 77.3), pt(2, 4800, 12.4, 77.4))
        val tracks = mapOf(1L to pts1, 2L to pts2)

        val result = mergeTrips(listOf(t2, t1), tracks, "Combined Ride")
        val merged = result.trip

        assertEquals(0L, merged.id)
        assertEquals("Combined Ride", merged.title)
        assertEquals(1000L, merged.startMillis)
        assertEquals(5000L, merged.endMillis)
        assertEquals(25.0, merged.distanceKm, 0.001)
        assertEquals(70f, merged.topSpeedKmh)
        // Moving time: 10/40 h + 15/55 h = 0.5227 h; 25 km / 0.5227 h = 47.83 km/h
        assertEquals(47.83f, merged.avgSpeedKmh, 0.01f)
        assertEquals(100, merged.odoStartKm)
        assertEquals(125, merged.odoEndKm)
        assertNull(merged.note)

        assertEquals(4, result.track.size)
        assertEquals(listOf(1200L, 1800L, 3200L, 4800L), result.track.map { it.atMillis })

        assertEquals(1, result.stops.size)
        val stop = result.stops.first()
        assertEquals(0, stop.index)
        assertEquals(12.2, stop.lat, 0.001)
        assertEquals(77.2, stop.lng, 0.001)
        assertEquals(1800L, stop.atMillis)
        assertEquals(0L, stop.tripId)
    }

    @Test
    fun threeTripsProduceTwoStops() {
        val t1 = sampleTrip(1, 1000, 2000)
        val t2 = sampleTrip(2, 2500, 3500)
        val t3 = sampleTrip(3, 4000, 5000)

        val tracks = mapOf(
            1L to listOf(pt(1, 1900, 12.1, 77.1)),
            2L to listOf(pt(2, 3400, 12.2, 77.2)),
            3L to listOf(pt(3, 4900, 12.3, 77.3)),
        )

        val result = mergeTrips(listOf(t1, t2, t3), tracks, "Three legs")
        assertEquals(2, result.stops.size)
        assertEquals(0, result.stops[0].index)
        assertEquals(1900L, result.stops[0].atMillis)
        assertEquals(1, result.stops[1].index)
        assertEquals(3400L, result.stops[1].atMillis)
    }

    @Test
    fun tripWithoutGpsTrackGracefullySkipsStop() {
        val t1 = sampleTrip(1, 1000, 2000)
        val t2 = sampleTrip(2, 3000, 4000)
        // t1 has no track points
        val tracks = mapOf(2L to listOf(pt(2, 3500, 12.2, 77.2)))

        val result = mergeTrips(listOf(t1, t2), tracks, "Missing track")
        assertTrue(result.stops.isEmpty())
        assertEquals(1, result.track.size)
    }

    @Test
    fun noMovingLegFallsBackToZeroAvgSpeed() {
        val t1 = sampleTrip(1, 1000, 1000, distanceKm = 0.0, avgSpeedKmh = 0f)
        val t2 = sampleTrip(2, 1000, 1000, distanceKm = 0.0, avgSpeedKmh = 0f)

        val result = mergeTrips(listOf(t1, t2), emptyMap(), "Zero duration")
        assertEquals(0f, result.trip.avgSpeedKmh)
    }

    @Test
    fun avgSpeedUsesMovingTimeNotWallClock() {
        val hour = 3_600_000L
        // Leg 1: 30 km at 60 km/h (30 min moving) inside 60 min wall clock; leg 2: 15 km at 30 km/h (30 min).
        val t1 = sampleTrip(1, 0, hour, distanceKm = 30.0, avgSpeedKmh = 60f)
        val t2 = sampleTrip(2, 2 * hour, 2 * hour + hour / 2, distanceKm = 15.0, avgSpeedKmh = 30f)
        val t3 = sampleTrip(3, 3 * hour, 3 * hour, distanceKm = 0.0, avgSpeedKmh = 0f)

        val result = mergeTrips(listOf(t1, t2, t3), emptyMap(), "Moving")
        assertEquals(45f, result.trip.avgSpeedKmh, 0.01f)
    }

    @Test
    fun remergingKeepsEarlierStopsAndLabelsAndRenumbersByTime() {
        val earlier = sampleTrip(5, 1000, 3000)
        val later = sampleTrip(6, 4000, 5000)
        val tracks = mapOf(5L to listOf(pt(5, 1500), pt(5, 2900, 12.9, 77.9)), 6L to listOf(pt(6, 4500)))
        val stops = mapOf(5L to listOf(TripStop(5, 0, 12.5, 77.5, 2000, "Main Rd")))

        val result = mergeTrips(listOf(later, earlier), tracks, "Again", stops)

        assertEquals(listOf(0, 1), result.stops.map { it.index })
        assertEquals(listOf(2000L, 2900L), result.stops.map { it.atMillis })
        assertEquals(listOf("Main Rd", null), result.stops.map { it.label })
        assertEquals(12.9, result.stops[1].lat, 0.001)
        assertTrue(result.stops.all { it.tripId == 0L })
    }

    @Test
    fun notesJoinInTimeOrderSkippingBlanks() {
        val t1 = sampleTrip(1, 1000, 2000, note = "Tea at NH 48")
        val t2 = sampleTrip(2, 3000, 4000, note = "  ")
        val t3 = sampleTrip(3, 5000, 6000, note = "Rain on Main Rd")

        val result = mergeTrips(listOf(t3, t1, t2), emptyMap(), "Notes")
        assertEquals("Tea at NH 48\n\nRain on Main Rd", result.trip.note)
    }

    @Test
    fun joinedNotesAreCappedAtNoteMax() {
        val t1 = sampleTrip(1, 1000, 2000, note = "a".repeat(300))
        val t2 = sampleTrip(2, 3000, 4000, note = "b".repeat(300))

        val note = mergeTrips(listOf(t1, t2), emptyMap(), "Long").trip.note
        assertEquals(TRIP_NOTE_MAX, note?.length)
        assertTrue(note!!.startsWith("a".repeat(300) + "\n\n")) // non-null: asserted by the length check above
    }

    @Test
    fun odoAndFuelUseFirstAndLastKnownValues() {
        val t1 = sampleTrip(1, 1000, 2000, odoStartKm = null, odoEndKm = null, fuelBarsStart = null, fuelBarsEnd = null)
        val t2 = sampleTrip(2, 3000, 4000, odoStartKm = 120, odoEndKm = 130, fuelBarsStart = 6, fuelBarsEnd = 5)
        val t3 = sampleTrip(3, 5000, 6000, odoStartKm = null, odoEndKm = null, fuelBarsStart = null, fuelBarsEnd = null)

        val merged = mergeTrips(listOf(t1, t2, t3), emptyMap(), "Odo").trip
        assertEquals(120, merged.odoStartKm)
        assertEquals(130, merged.odoEndKm)
        assertEquals(6, merged.fuelBarsStart)
        assertEquals(5, merged.fuelBarsEnd)
    }
}
