package app.safar.data.prefs

import app.safar.data.SavedBikeRecord
import app.safar.data.Settings
import app.safar.data.ThemeMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Real file-backed DataStores in a temp folder (JVM only, no device). */
class DataStoreStoresTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @After
    fun tearDown() = scope.cancel()

    private fun file(name: String) = tmp.root.resolve("$name.preferences_pb")

    private fun store(name: String) = createPreferencesStore(name, scope) { file(name) }

    @Test
    fun settingsUpdatePersistsAndEmits() = runBlocking {
        val store = DataStoreSettingsStore(store("settings"), scope)
        assertEquals(Settings(), store.settings.value)
        store.update { it.copy(riderName = "Rider", theme = ThemeMode.LIGHT, tankLitres = 11.0) }
        val s = withTimeout(5_000) { store.settings.first { it.riderName == "Rider" } }
        assertEquals(ThemeMode.LIGHT, s.theme)
        assertEquals(11.0, s.tankLitres)
        store.update { it.copy(tankLitres = null) }
        assertNull(withTimeout(5_000) { store.settings.first { it.tankLitres == null } }.tankLitres)
    }

    @Test
    fun savedBikeSaveAndClear() = runBlocking {
        val store = DataStoreSavedBikeStore(store("saved_bike"), scope)
        assertNull(store.saved.value)
        val record = SavedBikeRecord("SBM01A1B2C3D", "AA:BB:CC:00:11:22")
        store.save(record)
        assertEquals(record, withTimeout(5_000) { store.saved.first { it != null } })
        store.clear()
        assertNull(withTimeout(5_000) { store.saved.first { it == null } })
    }

    @Test
    fun savedBikeIsLoadedOnlyWithTheStoredValue() = runBlocking {
        val record = SavedBikeRecord("SBM01A1B2C3D", "AA:BB:CC:00:11:22")
        val writerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        DataStoreSavedBikeStore(createPreferencesStore("saved_bike", writerScope) { file("saved_bike") }, writerScope)
            .save(record)
        writerScope.coroutineContext.job.cancelAndJoin()

        val store = DataStoreSavedBikeStore(store("saved_bike"), scope)
        withTimeout(5_000) { store.loaded.first { it } }
        assertEquals(record, store.saved.value, "loaded means the stored bike is already in saved")
    }

    @Test
    fun corruptFileResetsToDefaultsAndAcceptsWrites() = runBlocking {
        tmp.root.resolve("settings.preferences_pb").writeBytes(ByteArray(64) { 0xFF.toByte() })
        val store = DataStoreSettingsStore(store("settings"), scope)
        store.update { it.copy(onboarded = true, riderName = "Alex") }
        val s = withTimeout(5_000) { store.settings.first { it.onboarded } }
        assertEquals("Alex", s.riderName)
        assertEquals(Settings().theme, s.theme)
    }

    @Test
    fun oneTimeFlagSurvivesSettingsUpdatesInTheSameFile() = runBlocking {
        val data = store("settings")
        val flags = DataStoreOneTimeFlags(data)
        val settings = DataStoreSettingsStore(data, scope)
        assertFalse(flags.isSet("once_test"))
        flags.set("once_test")
        settings.update { it.copy(riderName = "Rider") }
        withTimeout(5_000) { settings.settings.first { it.riderName == "Rider" } }
        assertTrue(flags.isSet("once_test"))
        assertFalse(flags.isSet("once_other"))
    }

    @Test
    fun currentReadsTheFileEvenBeforeTheStateFlowHasLoaded() = runBlocking {
        val data = store("settings")
        DataStoreSettingsStore(data, scope).update { it.copy(riderName = "Rider") }
        // A store whose stateIn never runs keeps defaults in [settings]; current() still reads the file.
        val idle = DataStoreSettingsStore(data, CoroutineScope(SupervisorJob().apply { cancel() }))
        assertEquals(Settings().riderName, idle.settings.value.riderName)
        assertEquals("Rider", idle.current().riderName)
    }

    @Test
    fun aClearedOneTimeFlagIsNoLongerSet() = runBlocking {
        val flags = DataStoreOneTimeFlags(store("settings"))
        flags.set("once_test")
        flags.clear("once_test")
        assertFalse(flags.isSet("once_test"))
    }
}
