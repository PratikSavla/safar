package app.safar.ble

import app.safar.core.ClusterReading
import org.junit.Test
import kotlin.test.assertEquals

class KeepKnownTest {
    private fun reading(bars: Int?, odo: Int = 12_345) =
        ClusterReading(42, odo, 10.5, 3.2, bars, raw25 = 0, receivedAtMillis = 1_000)

    @Test
    fun missingFuelBarsComeFromTheLastReading() {
        val kept = keepKnown(reading(null, odo = 12_346), reading(4))
        assertEquals(4, kept.fuelBars)
        assertEquals(12_346, kept.odometerKm, "everything sent is taken as sent")
    }

    @Test
    fun newValuesWinAndNothingIsInventedWithoutALastReading() {
        assertEquals(2, keepKnown(reading(2), reading(4)).fuelBars)
        assertEquals(null, keepKnown(reading(null), null).fuelBars)
    }
}
