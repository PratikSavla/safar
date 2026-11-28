package app.safar.phone

import app.safar.data.GpsFix
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ParkWatchTest {
    private val atBike = GpsFix(12.97, 77.59, 1_000L, 6f)

    @Test
    fun shortDropOutMidRideSavesNothing() {
        val watch = ParkWatch()
        assertNull(watch.onLink(BikeLink.CONNECTED, BikeLink.LOST, 10_000, atBike))
        assertNull(watch.onTick(40_000))
        assertNull(watch.onLink(BikeLink.LOST, BikeLink.CONNECTED, 45_000, null))
        assertNull(watch.onTick(200_000), "the reconnect cancelled the pending save")
    }

    @Test
    fun linkLostForTheGracePeriodSavesTheSpotWhereItWasLost() {
        val watch = ParkWatch()
        assertNull(watch.onLink(BikeLink.CONNECTED, BikeLink.LOST, 10_000, atBike))
        assertNull(watch.onTick(10_000 + PARK_GRACE_MS - 1))
        assertEquals(ParkSave(10_000, atBike), watch.onTick(10_000 + PARK_GRACE_MS))
        assertNull(watch.onTick(10_000 + 2 * PARK_GRACE_MS), "saved once")
    }

    @Test
    fun riderDisconnectSavesAtOnce() {
        val watch = ParkWatch()
        assertEquals(ParkSave(10_000, atBike), watch.onLink(BikeLink.CONNECTED, BikeLink.OFF, 10_000, atBike))
        assertNull(watch.onTick(10_000 + PARK_GRACE_MS))
    }

    @Test
    fun disconnectDuringTheGracePeriodSavesTheFixFromTheLoss() {
        val watch = ParkWatch()
        watch.onLink(BikeLink.CONNECTED, BikeLink.LOST, 10_000, atBike)
        val later = GpsFix(12.98, 77.60, 30_000L, 6f)
        assertEquals(ParkSave(10_000, atBike), watch.onLink(BikeLink.LOST, BikeLink.OFF, 30_000, later))
    }

    @Test
    fun offWithoutAnEarlierConnectionSavesNothing() {
        assertNull(ParkWatch().onLink(BikeLink.OFF, BikeLink.OFF, 10_000, atBike))
    }
}
