package app.safar.data.backup

import app.safar.core.BikeStyle
import app.safar.data.SavedBikeRecord
import app.safar.data.Settings
import app.safar.data.ThemeMode
import app.safar.data.db.DatabaseRows
import app.safar.data.db.DocumentEntity
import app.safar.data.db.FuelUpEntity
import app.safar.data.db.ParkedSpotEntity
import app.safar.data.db.PlaceEntity
import app.safar.data.db.ServiceItemEntity
import app.safar.data.db.ServiceRecordEntity
import app.safar.data.db.TrackPointEntity
import app.safar.data.db.TripEntity
import app.safar.data.db.TripStopEntity
import app.safar.data.reminderStage
import java.time.LocalDate

// Room rows and settings <-> the export file's classes. Pure: unit-tested.

/** Everything Safar stores, read in one go for an export. */
data class UserSnapshot(val rows: DatabaseRows, val settings: Settings, val savedBike: SavedBikeRecord?)

fun UserSnapshot.toBackupData(): BackupData {
    val tracks = rows.trackPoints.groupBy { it.tripId }
    val stops = rows.stops.groupBy { it.tripId }
    return BackupData(
        trips = rows.trips.map { it.toDto(tracks[it.id].orEmpty(), stops[it.id].orEmpty()) },
        fuelUps = rows.fuelUps.map { it.toDto() },
        serviceItems = rows.serviceItems.map { it.toDto() },
        serviceRecords = rows.serviceRecords.map { ServiceRecordDto(it.id, it.itemId, it.label, it.icon, it.atMillis, it.odoKm, it.cost, it.note) },
        places = rows.places.map { it.toDto() },
        parkedSpot = rows.parkedSpot?.let { ParkedSpotDto(it.lat, it.lng, it.accuracyM, it.atMillis, it.label) },
        documents = rows.documents.map { it.toDto() },
        settings = settings.toDto(),
        // The bike's Bluetooth address stays on the phone: the file only says which bike it was.
        savedBike = savedBike?.let { SavedBikeDto(it.name, address = "") },
    )
}

fun BackupData.counts(): BackupCounts = BackupCounts(
    trips = trips.size,
    trackPoints = trips.sumOf { it.track.size },
    stops = trips.sumOf { it.stops.size },
    fuelUps = fuelUps.size,
    serviceItems = serviceItems.size,
    serviceRecords = serviceRecords.size,
    places = places.size,
    parkedSpot = parkedSpot != null,
    documents = documents.size,
)

/**
 * Rows to insert. Track points and stops get new ids; every other row keeps its id. Reminders already due on
 * [todayEpochDay] count as sent: the rider sees the warning in the app rather than a burst of notifications.
 * A link to a service item or record that is not in the file is dropped, so it never attaches to a later row.
 */
fun BackupData.toRows(todayEpochDay: Long): DatabaseRows = DatabaseRows(
    trips = trips.map { it.toEntity() },
    trackPoints = trips.flatMap { t -> t.track.map { TrackPointEntity(tripId = t.id, atMillis = it.atMillis, lat = it.lat, lng = it.lng, speedKmh = it.speedKmh) } },
    stops = trips.flatMap { t -> t.stops.map { TripStopEntity(tripId = t.id, index = it.index, lat = it.lat, lng = it.lng, atMillis = it.atMillis, label = it.label) } },
    fuelUps = fuelUps.map { FuelUpEntity(it.id, it.atMillis, it.odometerKm, it.litres, it.totalPaid, it.full, it.odoSource, it.barsBefore) },
    serviceItems = serviceItems.map {
        ServiceItemEntity(
            it.id, it.label, it.everyKm, it.lastDoneOdoKm, it.lastDoneMillis, it.icon,
            it.everyTimeCount, it.everyTimeUnit, it.firstAtKm, it.firstByEpochDay,
        )
    },
    places = places.map { PlaceEntity(it.id, it.label, it.detail, it.query, it.kind, it.source, it.sortOrder, it.lat, it.lng) },
    parkedSpot = parkedSpot?.let { ParkedSpotEntity(lat = it.lat, lng = it.lng, accuracyM = it.accuracyM, atMillis = it.atMillis, label = it.label) },
    documents = documentRows(todayEpochDay),
    serviceRecords = serviceRecordRows(),
)

private fun BackupData.serviceRecordRows(): List<ServiceRecordEntity> {
    val itemIds = serviceItems.mapTo(HashSet()) { it.id }
    return serviceRecords.map {
        val itemId = it.itemId?.takeIf { id -> id in itemIds }
        ServiceRecordEntity(it.id, itemId, it.label, it.icon, it.atMillis, it.odoKm, it.cost, it.note)
    }
}

private fun BackupData.documentRows(todayEpochDay: Long): List<DocumentEntity> {
    val recordIds = serviceRecords.mapTo(HashSet()) { it.id }
    return documents.map {
        val stage = reminderStage(todayEpochDay, it.expiryEpochDay)
        val recordId = it.serviceRecordId?.takeIf { id -> id in recordIds }
        DocumentEntity(it.id, it.title, it.kind, it.fileName, it.mimeType, it.sizeBytes, it.addedMillis, it.expiryEpochDay, it.note, stage, recordId)
    }
}

/** [this] applied over [base]: missing values keep [base]'s. Onboarding and dismissed cards stay [base]'s. */
fun SettingsDto.applyTo(base: Settings): Settings = applyFields(base).let { it.copy(debugLog = it.debugLog && it.developerMode) }

private fun SettingsDto.applyFields(base: Settings): Settings = base.copy(
    riderName = riderName ?: base.riderName,
    speedAlertOn = speedAlertOn ?: base.speedAlertOn,
    speedAlertKmh = speedAlertKmh ?: base.speedAlertKmh,
    alertCalls = alertCalls ?: base.alertCalls,
    alertWhatsAppCalls = alertWhatsAppCalls ?: base.alertWhatsAppCalls,
    alertWhatsAppMessages = alertWhatsAppMessages ?: base.alertWhatsAppMessages,
    debugLog = debugLog ?: base.debugLog,
    hideNames = hideNames ?: base.hideNames,
    theme = ThemeMode.entries.firstOrNull { it.name == theme } ?: base.theme,
    keepScreenOn = keepScreenOn ?: base.keepScreenOn,
    autoRideMode = autoRideMode ?: base.autoRideMode,
    serviceReminders = serviceReminders ?: base.serviceReminders,
    lowFuelAlert = lowFuelAlert ?: base.lowFuelAlert,
    documentReminders = documentReminders ?: base.documentReminders,
    tankLitres = tankLitres,
    currencySymbol = currencySymbol ?: base.currencySymbol,
    developerMode = developerMode ?: base.developerMode,
    bikeStyle = BikeStyle.entries.firstOrNull { it.name == bikeStyle } ?: base.bikeStyle,
)

fun Settings.toDto() = SettingsDto(
    riderName = riderName, speedAlertOn = speedAlertOn, speedAlertKmh = speedAlertKmh, alertCalls = alertCalls,
    alertWhatsAppCalls = alertWhatsAppCalls, alertWhatsAppMessages = alertWhatsAppMessages, debugLog = debugLog,
    hideNames = hideNames, theme = theme.name, keepScreenOn = keepScreenOn, autoRideMode = autoRideMode,
    serviceReminders = serviceReminders, lowFuelAlert = lowFuelAlert, documentReminders = documentReminders,
    tankLitres = tankLitres, currencySymbol = currencySymbol, developerMode = developerMode, bikeStyle = bikeStyle?.name,
)

private fun TripEntity.toDto(track: List<TrackPointEntity>, stops: List<TripStopEntity>) = TripDto(
    id, title, startMillis, endMillis, distanceKm, topSpeedKmh, avgSpeedKmh, odoStartKm, odoEndKm, fuelBarsStart, fuelBarsEnd,
    note = note, stops = stops.sortedBy { it.index }.map { TripStopDto(it.index, it.lat, it.lng, it.atMillis, it.label) },
    track = track.map { TrackPointDto(it.atMillis, it.lat, it.lng, it.speedKmh) },
)

private fun TripDto.toEntity() = TripEntity(
    id, title, startMillis, endMillis, distanceKm, topSpeedKmh, avgSpeedKmh, odoStartKm, odoEndKm, fuelBarsStart, fuelBarsEnd,
    note = note,
)

private fun FuelUpEntity.toDto() = FuelUpDto(id, atMillis, odometerKm, litres, totalPaid, full, odoSource, barsBefore)

private fun ServiceItemEntity.toDto() = ServiceItemDto(
    id, label, everyKm, lastDoneOdoKm, lastDoneMillis, icon, everyTimeCount, everyTimeUnit, firstAtKm, firstByEpochDay,
    firstByDate = firstByEpochDay?.let { LocalDate.ofEpochDay(it).toString() },
)

private fun PlaceEntity.toDto() = PlaceDto(id, label, detail, query, kind, source, sortOrder, lat, lng)

private fun DocumentEntity.toDto() = DocumentDto(
    id, title, kind, fileName, mimeType, sizeBytes, addedMillis, expiryEpochDay,
    expiryDate = expiryEpochDay?.let { LocalDate.ofEpochDay(it).toString() }, note = note, serviceRecordId = serviceRecordId,
)
