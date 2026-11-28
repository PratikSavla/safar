package app.safar.data.prefs

import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import app.safar.core.ClusterReading
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class ReadingPrefsTest {
    private val gear = stringPreferencesKey("reading_gear")
    private val raw23 = intPreferencesKey("reading_raw23")

    @Test
    fun aReadingStoredWithGearByAnOlderVersionStillLoads() {
        val prefs = mutablePreferencesOf(
            intPreferencesKey("reading_odometer_km") to 12_305,
            longPreferencesKey("reading_received_at") to 1_000L,
            intPreferencesKey("reading_fuel_bars") to 4,
            intPreferencesKey("reading_raw25") to 0x1D,
            gear to "N",
            raw23 to 'N'.code,
        )
        assertEquals(ClusterReading(0, 12_305, 0.0, 0.0, 4, 0x1D, 1_000L), readReading(prefs))
    }

    @Test
    fun writingAReadingDropsTheOldGearKeys() {
        val prefs = mutablePreferencesOf(gear to "N", raw23 to 'N'.code)
        val reading = ClusterReading(0, 12_305, 128.7, 506.2, 4, 0x1D, 2_000L)
        writeReading(prefs, reading)
        assertFalse(gear in prefs)
        assertFalse(raw23 in prefs)
        assertEquals(reading, readReading(prefs))
    }
}
