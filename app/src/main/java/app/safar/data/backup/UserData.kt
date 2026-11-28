package app.safar.data.backup

import android.util.Log
import app.safar.data.BikePhotos
import app.safar.data.DocumentFiles
import app.safar.data.OneTimeFlags
import app.safar.data.SavedBikeStore
import app.safar.data.Settings
import app.safar.data.SettingsStore
import app.safar.data.SERVICE_HISTORY_SEED_FLAG
import app.safar.data.TRACK_THINNING_FLAG
import app.safar.data.db.BackupDao
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.io.OutputStream

/** Export, import and "Delete everything": the rider's whole data at once. */
interface UserData {
    /** Writes everything to [out] (an export zip). Returns what it holds. */
    suspend fun export(out: OutputStream, appVersion: String, nowMillis: Long): BackupCounts

    /** Reads and checks an export without changing anything. Throws [BackupRejected] for a file Safar won't take. */
    suspend fun stage(input: InputStream): StagedBackup

    /** Replaces everything on the phone with [staged]. The phone's paired bike stays as it is. */
    suspend fun restore(staged: StagedBackup, todayEpochDay: Long)

    /** Throws away a staged import the rider cancelled. */
    suspend fun discard(staged: StagedBackup)

    /** Deletes every trip, fuel-up, service item, place, parked spot, paper and setting (back to onboarding). */
    suspend fun wipe()
}

/**
 * [UserData] over the database ([dao]), settings, the saved bike and the papers' [files]. File work runs on
 * [io]; imports are staged in [workDir]/import-staging first. Android-free apart from logging.
 */
class UserDataManager(
    private val dao: BackupDao,
    private val settings: SettingsStore,
    private val savedBike: SavedBikeStore,
    private val files: DocumentFiles,
    private val workDir: File,
    private val io: CoroutineDispatcher,
    /** The rider's bike photo; deleted with everything else. Kept out of exports. */
    private val photos: BikePhotos? = null,
    /**
     * Cleared on wipe and import so tracks brought in unthinned are thinned on the next start. The service history
     * seed flag is cleared on import only when the file carries no history.
     */
    private val flags: OneTimeFlags? = null,
) : UserData {

    override suspend fun export(out: OutputStream, appVersion: String, nowMillis: Long): BackupCounts = coroutineScope {
        val rows = async { dao.snapshot() }
        val prefs = async { settings.current() }
        val bike = async {
            savedBike.loaded.first { it }
            savedBike.saved.value
        }
        val snapshot = UserSnapshot(rows.await(), prefs.await(), bike.await())
        withContext(io) {
            // A paper whose file went missing is left out rather than failing the whole export.
            val present = snapshot.rows.documents.filter { files.exists(it.fileName) }
            val data = snapshot.copy(rows = snapshot.rows.copy(documents = present)).toBackupData()
            val counts = data.counts()
            val manifest = BackupManifest(BACKUP_FORMAT, BACKUP_FORMAT_VERSION, appVersion, nowMillis, counts)
            writeBackup(out, manifest, data, files::file)
            counts
        }
    }

    override suspend fun stage(input: InputStream): StagedBackup = withContext(io) { readBackup(input, File(workDir, STAGING_DIR)) }

    /**
     * Papers first, rows second: the old papers folder stays aside until the rows are in, so a failed database
     * write puts the old papers back and the phone is left as it was.
     */
    override suspend fun restore(staged: StagedBackup, todayEpochDay: Long) {
        val rows = staged.data.toRows(todayEpochDay)
        val swap = withContext(io) { swapInPapers(staged) }
        try {
            dao.replaceAll(rows)
        } catch (e: Exception) {
            Log.e(TAG, "Writing the imported rows failed; putting the old papers back", e)
            withContext(io + NonCancellable) { rollBack(swap) }
            throw e
        }
        withContext(io) { commit(swap) }
        val imported = staged.data.settings
        if (imported != null) {
            // The photo is not in the file: the one on this phone stays.
            settings.update { current ->
                imported.applyTo(Settings(onboarded = current.onboarded, dismissedPermissions = current.dismissedPermissions, bikePhoto = current.bikePhoto))
            }
        }
        flags?.clear(TRACK_THINNING_FLAG)
        // A file with a history is the rider's own: seeding again would bring back a record they deleted.
        // Only a file without one (written before the history existed) gets the one-time seed.
        if (staged.data.serviceRecords.isEmpty()) flags?.clear(SERVICE_HISTORY_SEED_FLAG)
    }

    private fun swapInPapers(staged: StagedBackup): DocumentFiles.PapersSwap = try {
        files.swapIn(staged.stagingDir)
    } catch (e: Exception) {
        Log.e(TAG, "Moving imported papers into place failed; nothing was changed", e)
        staged.stagingDir.deleteRecursively()
        throw e
    }

    private fun rollBack(swap: DocumentFiles.PapersSwap) {
        try {
            swap.rollback()
        } catch (e: Exception) {
            Log.e(TAG, "Putting the old papers back failed", e)
        }
    }

    private fun commit(swap: DocumentFiles.PapersSwap) {
        try {
            swap.commit()
        } catch (e: Exception) {
            // The import worked; the leftover folder is cleared by the next import.
            Log.w(TAG, "Deleting the replaced papers failed", e)
        }
    }

    override suspend fun discard(staged: StagedBackup) {
        withContext(io) { staged.stagingDir.deleteRecursively() }
    }

    override suspend fun wipe() = coroutineScope {
        val db = async { dao.clearAll() }
        val papers = async(io) {
            files.deleteAll()
            photos?.deleteAll()
        }
        val prefs = async { settings.update { Settings() } }
        val bike = async { savedBike.clear() }
        val flag = async {
            flags?.clear(TRACK_THINNING_FLAG)
            flags?.clear(SERVICE_HISTORY_SEED_FLAG)
            Unit
        }
        db.await()
        papers.await()
        prefs.await()
        bike.await()
        flag.await()
    }

    private companion object {
        const val TAG = "SafarUserData"
        const val STAGING_DIR = "import-staging"
    }
}
