package app.safar.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.Upsert
import app.safar.data.mergeTrips
import kotlinx.coroutines.flow.Flow

@Dao
interface FuelUpDao {
    @Query("SELECT * FROM fuel_up ORDER BY atMillis DESC, id DESC")
    fun observeAll(): Flow<List<FuelUpEntity>>

    @Insert
    suspend fun insert(row: FuelUpEntity): Long

    @Update
    suspend fun update(row: FuelUpEntity)

    @Query("DELETE FROM fuel_up WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface TripDao {
    @Query("SELECT * FROM trip ORDER BY startMillis DESC, id DESC")
    fun observeAll(): Flow<List<TripEntity>>

    @Query("SELECT * FROM trip WHERE id = :id")
    fun observe(id: Long): Flow<TripEntity?>

    @Query("SELECT * FROM track_point WHERE tripId = :tripId ORDER BY atMillis, id")
    fun observeTrack(tripId: Long): Flow<List<TrackPointEntity>>

    @Query("SELECT * FROM trip_stop WHERE tripId = :tripId ORDER BY `index`")
    fun observeStops(tripId: Long): Flow<List<TripStopEntity>>

    @Insert
    suspend fun insert(row: TripEntity): Long

    @Insert
    suspend fun insertTrips(rows: List<TripEntity>)

    @Update
    suspend fun update(row: TripEntity)

    @Insert
    suspend fun insertPoints(rows: List<TrackPointEntity>)

    @Insert
    suspend fun insertStops(rows: List<TripStopEntity>)

    @Query("SELECT * FROM trip_stop WHERE tripId IN (:tripIds) ORDER BY tripId, `index`")
    suspend fun stopsByTripIds(tripIds: List<Long>): List<TripStopEntity>

    @Query(
        "UPDATE trip SET endMillis = :endMillis, distanceKm = :distanceKm, topSpeedKmh = :topSpeedKmh, " +
            "avgSpeedKmh = :avgSpeedKmh, odoStartKm = :odoStartKm, odoEndKm = :odoEndKm, " +
            "fuelBarsStart = :fuelBarsStart, fuelBarsEnd = :fuelBarsEnd WHERE id = :id",
    )
    suspend fun finish(
        id: Long,
        endMillis: Long,
        distanceKm: Double,
        topSpeedKmh: Float,
        avgSpeedKmh: Float,
        odoStartKm: Int?,
        odoEndKm: Int?,
        fuelBarsStart: Int?,
        fuelBarsEnd: Int?,
    ): Int

    @Query("SELECT * FROM trip WHERE id = :id")
    suspend fun byId(id: Long): TripEntity?

    @Query("UPDATE trip SET note = :note WHERE id = :id")
    suspend fun setNote(id: Long, note: String?)

    @Query("UPDATE trip_stop SET label = :label WHERE id = :id")
    suspend fun setStopLabel(id: Long, label: String?)

    @Query("SELECT * FROM trip WHERE id IN (:ids)")
    suspend fun byIds(ids: List<Long>): List<TripEntity>

    @Query("SELECT * FROM track_point WHERE tripId IN (:tripIds) ORDER BY atMillis, id")
    suspend fun tracksByTripIds(tripIds: List<Long>): List<TrackPointEntity>

    @Query("SELECT EXISTS(SELECT 1 FROM trip WHERE id = :id)")
    suspend fun exists(id: Long): Boolean

    @Query("DELETE FROM track_point WHERE tripId = :tripId")
    suspend fun deleteTrack(tripId: Long)

    /**
     * Replaces trip [tripId]'s track with [rows] in one transaction, so a reader sees the old track or the new
     * one, never a mix. Returns false, changing nothing, when the trip was deleted meanwhile.
     */
    @Transaction
    suspend fun replaceTrack(tripId: Long, rows: List<TrackPointEntity>): Boolean {
        if (!exists(tripId)) return false
        deleteTrack(tripId)
        if (rows.isNotEmpty()) insertPoints(rows)
        return true
    }

    /** Track points go with the trip through the foreign key's ON DELETE CASCADE. */
    @Query("DELETE FROM trip WHERE id = :id")
    suspend fun delete(id: Long)

    @Transaction
    suspend fun mergeTrips(sourceIds: List<Long>, mergedTitle: String): Long {
        val sources = byIds(sourceIds)
        if (sources.size != sourceIds.size) return -1L
        val trackRows = tracksByTripIds(sourceIds)
        val trackMap = trackRows.groupBy { it.tripId }.mapValues { (_, pts) -> pts.map { it.toModel() } }
        val stopMap = stopsByTripIds(sourceIds).groupBy { it.tripId }.mapValues { (_, rows) -> rows.map { it.toModel() } }
        val result = mergeTrips(sources.map { it.toModel() }, trackMap, mergedTitle, stopMap)
        val newTripId = insert(result.trip.toEntity().copy(id = 0))
        if (result.track.isNotEmpty()) {
            insertPoints(result.track.map { it.toEntity().copy(id = 0, tripId = newTripId) })
        }
        if (result.stops.isNotEmpty()) {
            insertStops(result.stops.map { it.toEntity().copy(id = 0, tripId = newTripId) })
        }
        sourceIds.forEach { delete(it) }
        return newTripId
    }

    /** Deletes [mergedId] (its track and stops cascade) and re-inserts the source trips with their tracks and stops. */
    @Transaction
    suspend fun undoMerge(
        mergedId: Long,
        originalTrips: List<TripEntity>,
        trackPoints: List<TrackPointEntity>,
        stops: List<TripStopEntity> = emptyList(),
    ) {
        delete(mergedId)
        insertTrips(originalTrips)
        if (trackPoints.isNotEmpty()) insertPoints(trackPoints)
        if (stops.isNotEmpty()) insertStops(stops)
    }
}

@Dao
interface ServiceItemDao {
    @Query("SELECT * FROM service_item ORDER BY id")
    fun observeAll(): Flow<List<ServiceItemEntity>>

    @Query("SELECT COUNT(*) FROM service_item")
    suspend fun count(): Int

    @Insert
    suspend fun insert(row: ServiceItemEntity): Long

    @Insert
    suspend fun insertAll(rows: List<ServiceItemEntity>)

    @Update
    suspend fun update(row: ServiceItemEntity)

    @Query("DELETE FROM service_item WHERE id = :id")
    suspend fun delete(id: Long)

    /** Inserts [rows] only when the table is empty. Returns true when it seeded. */
    @Transaction
    suspend fun seedIfEmpty(rows: List<ServiceItemEntity>): Boolean {
        if (count() > 0) return false
        insertAll(rows)
        return true
    }
}

@Dao
interface PlaceDao {
    @Query("SELECT * FROM place ORDER BY sortOrder, id")
    fun observeAll(): Flow<List<PlaceEntity>>

    @Query("SELECT * FROM place ORDER BY sortOrder, id")
    suspend fun all(): List<PlaceEntity>

    @Query("SELECT MAX(sortOrder) FROM place")
    suspend fun maxSortOrder(): Int?

    @Insert
    suspend fun insert(row: PlaceEntity): Long

    @Update
    suspend fun update(row: PlaceEntity)

    @Update
    suspend fun updateAll(rows: List<PlaceEntity>)

    @Query("DELETE FROM place WHERE id = :id")
    suspend fun delete(id: Long)

    /** Appends [row] after the last place. */
    @Transaction
    suspend fun append(row: PlaceEntity): Long = insert(row.copy(id = 0, sortOrder = (maxSortOrder() ?: -1) + 1))

    /**
     * Swaps place [id] with its neighbour in [direction] (-1 up, +1 down) and renumbers the list 0..n-1,
     * so equal or gapped sort orders cannot block a move. No-op at either end or for an unknown id.
     */
    @Transaction
    suspend fun move(id: Long, direction: Int) {
        val changed = reorderPlaces(all(), id, direction)
        if (changed.isNotEmpty()) updateAll(changed)
    }
}

@Dao
interface ParkedSpotDao {
    @Query("SELECT * FROM parked_spot WHERE id = ${ParkedSpotEntity.SINGLE_ID}")
    fun observe(): Flow<ParkedSpotEntity?>

    @Upsert
    suspend fun upsert(row: ParkedSpotEntity)

    @Query("DELETE FROM parked_spot")
    suspend fun clear()
}

@Dao
interface DocumentDao {
    /** Soonest expiry first; papers without one after, newest added first. */
    @Query("SELECT * FROM document ORDER BY expiryEpochDay IS NULL, expiryEpochDay, addedMillis DESC, id DESC")
    fun observeAll(): Flow<List<DocumentEntity>>

    @Query("SELECT * FROM document ORDER BY id")
    suspend fun all(): List<DocumentEntity>

    @Query("SELECT * FROM document WHERE id = :id")
    suspend fun byId(id: Long): DocumentEntity?

    @Insert
    suspend fun insert(row: DocumentEntity): Long

    @Update
    suspend fun update(row: DocumentEntity)

    @Query("UPDATE document SET remindedStage = :stage WHERE id = :id")
    suspend fun setRemindedStage(id: Long, stage: Int)

    @Query("DELETE FROM document WHERE id = :id")
    suspend fun delete(id: Long)
}
