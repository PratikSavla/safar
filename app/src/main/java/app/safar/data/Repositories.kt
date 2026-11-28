package app.safar.data

import app.safar.core.ClusterReading
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flowOf

/** DataStore-backed settings. [settings] is hot and always has a value (defaults until loaded). */
interface SettingsStore {
    val settings: StateFlow<Settings>
    suspend fun update(transform: (Settings) -> Settings)

    /** The stored settings, read from disk if [settings] may still hold defaults. Stores in memory return [settings]. */
    suspend fun current(): Settings = settings.value
}

/** Saved cluster for direct reconnect (docs 2.4). Kept apart from [Settings] because the BLE layer owns it. */
interface SavedBikeStore {
    val saved: StateFlow<SavedBikeRecord?>

    /**
     * True once [saved] holds the stored value, so a null [saved] then means "no bike", not "not read yet".
     * Stores that load synchronously keep the default (always loaded).
     */
    val loaded: StateFlow<Boolean> get() = ALWAYS_LOADED

    /**
     * The saved bike's last cluster reading, kept across app restarts and updates ("last seen on bike").
     * Holds the stored value once [loaded] is true. Null when no reading was kept; dropped with the bike
     * ([clear]) or when a bike of another name is saved. Stores that keep no readings stay null.
     */
    val lastReading: StateFlow<ClusterReading?> get() = NO_READING

    /** Saves the bike [record]. A record with another name than the stored one drops [lastReading]. */
    suspend fun save(record: SavedBikeRecord)

    /** Keeps [reading] as [lastReading]. Ignored while no bike is saved. */
    suspend fun saveReading(reading: ClusterReading) {}

    /** Deletes the saved bike and its [lastReading]. */
    suspend fun clear()
}

private val ALWAYS_LOADED: StateFlow<Boolean> = MutableStateFlow(true).asStateFlow()
private val NO_READING: StateFlow<ClusterReading?> = MutableStateFlow<ClusterReading?>(null).asStateFlow()

data class SavedBikeRecord(val name: String, val address: String)

interface FuelRepository {
    val fuelUps: Flow<List<FuelUp>>
    suspend fun add(fuelUp: FuelUp): Long
    suspend fun update(fuelUp: FuelUp)
    suspend fun delete(id: Long)
}

/** What ending a trip writes: everything the recorder measured, never the rider's title or note. */
data class TripEnd(
    val endMillis: Long,
    val distanceKm: Double,
    val topSpeedKmh: Float,
    val avgSpeedKmh: Float,
    val odoStartKm: Int?,
    val odoEndKm: Int?,
    val fuelBarsStart: Int?,
    val fuelBarsEnd: Int?,
)

fun Trip.ended(end: TripEnd) = copy(
    endMillis = end.endMillis,
    distanceKm = end.distanceKm,
    topSpeedKmh = end.topSpeedKmh,
    avgSpeedKmh = end.avgSpeedKmh,
    odoStartKm = end.odoStartKm,
    odoEndKm = end.odoEndKm,
    fuelBarsStart = end.fuelBarsStart,
    fuelBarsEnd = end.fuelBarsEnd,
)

interface TripRepository {
    /** Newest first. */
    val trips: Flow<List<Trip>>
    fun trip(id: Long): Flow<Trip?>
    fun track(tripId: Long): Flow<List<TrackPoint>>
    fun stops(tripId: Long): Flow<List<TripStop>> = flowOf(emptyList())
    suspend fun start(trip: Trip): Long
    suspend fun update(trip: Trip)

    /**
     * Writes [end]'s fields to trip [id], keeping the stored title and note (the rider may have changed them
     * during the ride). Returns the trip as now stored, or null when it no longer exists.
     */
    suspend fun finish(id: Long, end: TripEnd): Trip? {
        val done = trip(id).firstOrNull()?.ended(end) ?: return null
        update(done)
        return done
    }
    suspend fun addPoints(points: List<TrackPoint>)

    /**
     * Replaces trip [tripId]'s stored track with [points] in one transaction (used to thin a finished trip,
     * see [thinTrack]). Ignored when the trip no longer exists.
     */
    suspend fun replaceTrack(tripId: Long, points: List<TrackPoint>)
    suspend fun delete(id: Long)
    suspend fun setNote(id: Long, note: String?) {}
    /** Names one stop of a ride; null clears the name. */
    suspend fun renameStop(stopId: Long, label: String?) {}
    suspend fun merge(tripIds: List<Long>, title: String): Long = -1L
    /** Reverses a merge: deletes [mergedId] and re-inserts [originals] with their exact original IDs, tracks and stops. */
    suspend fun undoMerge(
        mergedId: Long,
        originals: List<Trip>,
        tracks: Map<Long, List<TrackPoint>>,
        stops: Map<Long, List<TripStop>> = emptyMap(),
    ) {}
}

interface ServiceRepository {
    val items: Flow<List<ServiceItem>>

    /** Services done, newest first. */
    val records: Flow<List<ServiceRecord>> get() = flowOf(emptyList())
    suspend fun upsert(item: ServiceItem): Long
    /** Logs a service at [odoKm] and [atMillis], ending any pending first service, and adds it to the history. */
    suspend fun markDone(id: Long, odoKm: Int, atMillis: Long)
    /** Removes item [id]. Its records stay in the history with no item (their itemId becomes null). */
    suspend fun delete(id: Long)

    /**
     * Adds an earlier service to the history. [item], when given, is the item updated to count from this
     * service (it was newer than the item's last one); both are written in one transaction. Returns the record's id.
     */
    suspend fun logPast(record: ServiceRecord, item: ServiceItem?): Long = 0L

    /**
     * Saves a changed history record. [items] are the logbook items whose last service moves with it (see
     * `itemsAfterEdit`); all are written in one transaction.
     */
    suspend fun updateRecord(record: ServiceRecord, items: List<ServiceItem>) {}

    /**
     * Removes a record from the history; its bills stay in Papers. An item that counted from it counts from its
     * newest remaining service, or keeps its values when none is left.
     */
    suspend fun deleteRecord(id: Long) {}
}

interface PlaceRepository {
    /** In rider order ([Place.sortOrder]). */
    val places: Flow<List<Place>>
    suspend fun add(place: Place): Long
    suspend fun update(place: Place)
    suspend fun delete(id: Long)
    /** Move a place up (-1) or down (+1). */
    suspend fun move(id: Long, direction: Int)
}

interface ParkedRepository {
    val parked: Flow<ParkedSpot?>
    suspend fun save(spot: ParkedSpot)
    suspend fun clear()
}

/** Bike papers. Rows only: the files are [DocumentFiles]'. */
interface DocumentRepository {
    /** Soonest expiry first, then papers without an expiry, newest first. */
    val documents: Flow<List<BikeDocument>>
    suspend fun get(id: Long): BikeDocument?
    suspend fun add(document: BikeDocument): Long
    suspend fun update(document: BikeDocument)
    suspend fun setRemindedStage(id: Long, stage: Int)
    suspend fun delete(id: Long)
}
