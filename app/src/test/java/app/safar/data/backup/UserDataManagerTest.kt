package app.safar.data.backup

import app.safar.core.BikeStyle
import app.safar.data.BikePhotos
import app.safar.data.DocumentFiles
import app.safar.data.OneTimeFlags
import app.safar.data.SERVICE_HISTORY_SEED_FLAG
import app.safar.data.SavedBikeRecord
import app.safar.data.Settings
import app.safar.data.SettingsStore
import app.safar.data.TRACK_THINNING_FLAG
import app.safar.data.db.BackupDao
import app.safar.data.db.DatabaseRows
import app.safar.ui.testing.FakeSavedBike
import app.safar.ui.testing.FakeSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UserDataManagerTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val flags = MemoryFlags()

    private fun manager(dao: BackupDao, settings: SettingsStore, bike: FakeSavedBike, docs: File, photos: File? = null): UserDataManager =
        UserDataManager(dao, settings, bike, DocumentFiles(docs), tmp.root, Dispatchers.Unconfined, photos?.let(::BikePhotos), flags)

    private class MemoryFlags : OneTimeFlags {
        val set = mutableSetOf<String>()
        override suspend fun isSet(name: String) = name in set
        override suspend fun set(name: String) { set += name }
        override suspend fun clear(name: String) { set -= name }
    }

    /** A database whose import write fails, as a full disk would. */
    private class FailingDao(private val inner: FakeBackupDao) : BackupDao by inner {
        override suspend fun replaceAll(rows: DatabaseRows) = throw IOException("disk full")
    }

    /** Settings whose [settings] still holds defaults, as before DataStore has read its file. */
    private class LoadingSettings(private val stored: Settings) : SettingsStore {
        override val settings = MutableStateFlow(Settings())
        override suspend fun update(transform: (Settings) -> Settings) { settings.value = transform(settings.value) }
        override suspend fun current() = stored
    }

    private suspend fun exportOf(m: UserDataManager): ByteArray = ByteArrayOutputStream().also { m.export(it, "1.0", 1) }.toByteArray()

    @Test
    fun exportThenImportOnAnotherPhoneRestoresEverything() = runTest {
        val oldDocs = tmp.newFolder("old-docs").also {
            File(it, PDF_NAME).writeBytes("%PDF".toByteArray())
            File(it, JPG_NAME).writeBytes(byteArrayOf(1, 2, 3))
        }
        val oldSettings = FakeSettings(Settings(onboarded = true, riderName = "Alex", currencySymbol = "$"))
        val old = manager(FakeBackupDao(sampleRows()), oldSettings, FakeSavedBike(SavedBikeRecord("SUZUKI-TEST", "00:11")), oldDocs)
        val out = ByteArrayOutputStream()
        val counts = old.export(out, "1.0", 5_000)
        assertEquals(2, counts.documents)

        val newDao = FakeBackupDao()
        val newSettings = FakeSettings(Settings(onboarded = true, dismissedPermissions = setOf("phone")))
        val newBike = FakeSavedBike(SavedBikeRecord("SUZUKI-NEW", "AA:BB"))
        val newDocs = File(tmp.root, "documents")
        val fresh = manager(newDao, newSettings, newBike, newDocs)
        val staged = fresh.stage(ByteArrayInputStream(out.toByteArray()))
        fresh.restore(staged, todayEpochDay = 0)

        assertEquals(sampleRows().trips, newDao.trips)
        assertEquals(3, newDao.points.size)
        assertEquals(listOf("Main Rd", null), newDao.stops.map { it.label })
        assertEquals(listOf(4L, 4L), newDao.stops.map { it.tripId })
        assertEquals(sampleRows().places, newDao.placeRows)
        assertEquals(2, newDao.docs.size)
        assertContentEquals(byteArrayOf(1, 2, 3), File(newDocs, JPG_NAME).readBytes())
        assertFalse(staged.stagingDir.exists())
        val s = newSettings.settings.value
        assertEquals("Alex", s.riderName)
        assertEquals("$", s.currencySymbol)
        assertTrue(s.onboarded)
        assertEquals(setOf("phone"), s.dismissedPermissions)
        assertEquals("SUZUKI-NEW", newBike.saved.value?.name, "the phone's own pairing stays")
    }

    @Test
    fun importReplacesWhatWasThereInsteadOfAdding() = runTest {
        val docs = tmp.newFolder("docs").also { File(it, PDF_NAME).writeBytes(byteArrayOf(9)); File(it, JPG_NAME).writeBytes(byteArrayOf(8)) }
        val dao = FakeBackupDao(sampleRows())
        val m = manager(dao, FakeSettings(), FakeSavedBike(), docs)
        val out = ByteArrayOutputStream()
        m.export(out, "1.0", 1)
        m.restore(m.stage(ByteArrayInputStream(out.toByteArray())), 0)
        m.restore(m.stage(ByteArrayInputStream(out.toByteArray())), 0)
        assertEquals(2, dao.trips.size)
        assertEquals(1, dao.fuel.size)
        assertEquals(setOf(PDF_NAME, JPG_NAME), docs.list()!!.toSet())
    }

    @Test
    fun aPaperWhoseFileIsMissingIsLeftOutOfTheExport() = runTest {
        val docs = tmp.newFolder("docs").also { File(it, JPG_NAME).writeBytes(byteArrayOf(8)) }
        val counts = manager(FakeBackupDao(sampleRows()), FakeSettings(), FakeSavedBike(), docs).export(ByteArrayOutputStream(), "1.0", 1)
        assertEquals(1, counts.documents)
    }

    @Test
    fun wipeLeavesNothingBehind() = runTest {
        val docs = tmp.newFolder("docs").also { File(it, PDF_NAME).writeBytes(byteArrayOf(9)) }
        val dao = FakeBackupDao(sampleRows())
        val photos = tmp.newFolder("bike").also { File(it, JPG_NAME).writeBytes(byteArrayOf(7)) }
        val settings = FakeSettings(Settings(onboarded = true, riderName = "Alex", developerMode = true, bikePhoto = JPG_NAME))
        val bike = FakeSavedBike(SavedBikeRecord("SUZUKI-TEST", "00:11"))
        manager(dao, settings, bike, docs, photos).wipe()
        assertTrue(dao.trips.isEmpty() && dao.points.isEmpty() && dao.fuel.isEmpty() && dao.service.isEmpty())
        assertTrue(dao.records.isEmpty() && dao.stops.isEmpty())
        assertFalse(photos.exists())
        assertTrue(dao.placeRows.isEmpty() && dao.docs.isEmpty())
        assertNull(dao.parked)
        assertFalse(docs.exists())
        assertEquals(Settings(), settings.settings.value)
        assertNull(bike.saved.value)
    }

    @Test
    fun importKeepsThisPhonesBikePhotoAndTakesTheFilesDrawing() = runTest {
        val docs = tmp.newFolder("docs")
        val source = FakeSettings(Settings(riderName = "Alex", bikeStyle = BikeStyle.SPORT, bikePhoto = "other.jpg"))
        val out = ByteArrayOutputStream()
        manager(FakeBackupDao(), source, FakeSavedBike(), docs).export(out, "1.0", 1)
        val here = FakeSettings(Settings(onboarded = true, bikePhoto = JPG_NAME))
        val m = manager(FakeBackupDao(), here, FakeSavedBike(), tmp.newFolder("docs2"))
        m.restore(m.stage(ByteArrayInputStream(out.toByteArray())), 0)
        assertEquals(JPG_NAME, here.settings.value.bikePhoto)
        assertEquals(BikeStyle.SPORT, here.settings.value.bikeStyle)
    }

    @Test
    fun aCancelledImportLeavesNoStagedFiles() = runTest {
        val docs = tmp.newFolder("docs").also { File(it, PDF_NAME).writeBytes(byteArrayOf(9)); File(it, JPG_NAME).writeBytes(byteArrayOf(8)) }
        val m = manager(FakeBackupDao(sampleRows()), FakeSettings(), FakeSavedBike(), docs)
        val out = ByteArrayOutputStream()
        m.export(out, "1.0", 1)
        val staged = m.stage(ByteArrayInputStream(out.toByteArray()))
        assertTrue(staged.stagingDir.exists())
        m.discard(staged)
        assertFalse(staged.stagingDir.exists())
    }

    @Test
    fun aFailedDatabaseWriteKeepsTheOldPapersAndDropsTheStagedOnes() = runTest {
        val source = tmp.newFolder("source").also { File(it, PDF_NAME).writeBytes(byteArrayOf(1)); File(it, JPG_NAME).writeBytes(byteArrayOf(2)) }
        val bytes = exportOf(manager(FakeBackupDao(sampleRows()), FakeSettings(), FakeSavedBike(), source))
        val docs = tmp.newFolder("docs").also { File(it, PDF_NAME).writeBytes(byteArrayOf(9)) }
        val oldDao = FakeBackupDao(sampleRows().copy(documents = sampleRows().documents.take(1)))
        flags.set(TRACK_THINNING_FLAG)
        val m = manager(FailingDao(oldDao), FakeSettings(), FakeSavedBike(), docs)
        val staged = m.stage(ByteArrayInputStream(bytes))

        assertFailsWith<IOException> { m.restore(staged, 0) }
        assertEquals(listOf(PDF_NAME), docs.list()!!.toList())
        assertContentEquals(byteArrayOf(9), File(docs, PDF_NAME).readBytes())
        assertFalse(staged.stagingDir.exists())
        assertFalse(File(tmp.root, "docs-old").exists())
        assertEquals(1, oldDao.docs.size)
        assertTrue(TRACK_THINNING_FLAG in flags.set, "a failed import leaves the flag alone")
    }

    @Test
    fun exportWritesTheStoredSettingsAndNoBluetoothAddress() = runTest {
        val docs = tmp.newFolder("docs")
        val bike = FakeSavedBike(SavedBikeRecord("SUZUKI-TEST", "00:11:22:33:44:55"))
        val bytes = exportOf(manager(FakeBackupDao(), LoadingSettings(Settings(riderName = "Alex")), bike, docs))
        val staged = manager(FakeBackupDao(), FakeSettings(), FakeSavedBike(), tmp.newFolder("docs2")).stage(ByteArrayInputStream(bytes))
        assertEquals("Alex", staged.data.settings?.riderName)
        assertEquals(SavedBikeDto("SUZUKI-TEST", ""), staged.data.savedBike)
    }

    @Test
    fun importAndWipeAskForTracksToBeThinnedAgain() = runTest {
        val docs = tmp.newFolder("docs")
        val m = manager(FakeBackupDao(sampleRows().copy(documents = emptyList())), FakeSettings(), FakeSavedBike(), docs)
        val bytes = exportOf(m)
        flags.set(TRACK_THINNING_FLAG)
        m.restore(m.stage(ByteArrayInputStream(bytes)), 0)
        assertFalse(TRACK_THINNING_FLAG in flags.set)
        flags.set(TRACK_THINNING_FLAG)
        m.wipe()
        assertFalse(TRACK_THINNING_FLAG in flags.set)
    }

    @Test
    fun theServiceHistorySeedRunsAgainOnlyForAFileWithoutAHistory() = runTest {
        val docs = tmp.newFolder("docs")
        val withHistory = exportOf(manager(FakeBackupDao(sampleRows().copy(documents = emptyList())), FakeSettings(), FakeSavedBike(), docs))
        val noHistory = exportOf(manager(FakeBackupDao(sampleRows().copy(documents = emptyList(), serviceRecords = emptyList())), FakeSettings(), FakeSavedBike(), docs))
        val m = manager(FakeBackupDao(sampleRows()), FakeSettings(), FakeSavedBike(), docs)
        flags.set(SERVICE_HISTORY_SEED_FLAG)
        m.restore(m.stage(ByteArrayInputStream(withHistory)), 0)
        assertTrue(SERVICE_HISTORY_SEED_FLAG in flags.set, "a deleted record must not be seeded back")
        m.restore(m.stage(ByteArrayInputStream(noHistory)), 0)
        assertFalse(SERVICE_HISTORY_SEED_FLAG in flags.set, "an older file gets the one-time seed")
    }
}
