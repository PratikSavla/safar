package app.safar.data

import app.safar.data.FuelFixtures.cluster
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class OdometerNowTest {
    private fun fill(odo: Int, at: Long) = FuelUp(0, at, odo, 10.0, 1_000.0, true, OdoSource.MANUAL)

    @Test
    fun aLiveBikeAlwaysWins() {
        val now = newestOdometer(cluster(12_100, 3, at = 1_000), live = true, listOf(fill(12_300, 2_000)))
        assertEquals(OdometerNow(12_100, 1_000, OdometerOrigin.BIKE), now)
    }

    @Test
    fun aFuelUpTypedAfterTheLastRideBeatsTheKeptReading() {
        val now = newestOdometer(cluster(12_100, 3, at = 1_000), live = false, listOf(fill(12_000, 500), fill(12_300, 2_000)))
        assertEquals(OdometerNow(12_300, 2_000, OdometerOrigin.FUEL_UP), now)
    }

    @Test
    fun theKeptReadingBeatsAnOlderFuelUp() {
        val now = newestOdometer(cluster(12_400, 3, at = 3_000), live = false, listOf(fill(12_300, 2_000)))
        assertEquals(OdometerNow(12_400, 3_000, OdometerOrigin.LAST_RIDE), now)
    }

    @Test
    fun theHighestFuelUpCountsNotTheNewestTyped() {
        // A back-dated fill typed today has an older time and a lower odometer than the last one.
        val now = newestOdometer(null, live = false, listOf(fill(12_300, 2_000), fill(11_900, 1_500)))
        assertEquals(OdometerNow(12_300, 2_000, OdometerOrigin.FUEL_UP), now)
        assertNull(newestOdometer(null, live = false, emptyList()))
    }
}
