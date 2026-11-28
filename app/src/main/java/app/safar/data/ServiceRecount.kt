package app.safar.data

import kotlinx.coroutines.flow.first

// Which service a logbook item counts from when its history changes. Pure Kotlin, unit-tested.

/** True when [item]'s reminder counts from [record] (the service it was marked done or logged with). */
fun countsFrom(item: ServiceItem, record: ServiceRecord): Boolean =
    record.itemId == item.id && record.atMillis == item.lastDoneMillis

/**
 * [item] counting from its newest usable record in [records] (newest by date, then by odometer), or null when
 * none is left or nothing changes. A record without an odometer is not usable for an item counted by distance.
 * When nothing is left the item keeps the values it has: what it counted from before that service is not stored.
 */
fun recountFromNewest(item: ServiceItem, records: List<ServiceRecord>): ServiceItem? {
    val newest = records
        .filter { it.itemId == item.id && (it.odoKm != null || item.everyKm == null) }
        .maxWithOrNull(compareBy<ServiceRecord> { it.atMillis }.thenBy { it.odoKm ?: Int.MIN_VALUE }) ?: return null
    val moved = item.copy(
        lastDoneMillis = newest.atMillis, lastDoneOdoKm = newest.odoKm ?: item.lastDoneOdoKm, firstAtKm = null, firstByDate = null,
    )
    return moved.takeIf { it != item }
}

/** [item] after [removed] left its history ([remaining] is the rest), or null when the item does not change. */
fun itemAfterRemoval(item: ServiceItem, removed: ServiceRecord, remaining: List<ServiceRecord>): ServiceItem? =
    if (countsFrom(item, removed)) recountFromNewest(item, remaining.filter { it.id != removed.id }) else null

/**
 * Records for the history that started empty in database version 5: one per item that was done ([ServiceItem.lastDoneMillis]
 * set) and has no record yet. Without cost or note, as nothing more is known.
 */
fun missingHistory(items: List<ServiceItem>, records: List<ServiceRecord>): List<ServiceRecord> {
    val logged = records.mapNotNullTo(HashSet()) { it.itemId }
    return items.filter { it.lastDoneMillis != null && it.id !in logged }.mapNotNull { item ->
        val at = item.lastDoneMillis ?: return@mapNotNull null
        ServiceRecord(itemId = item.id, label = item.label, icon = item.icon, atMillis = at, odoKm = item.lastDoneOdoKm, cost = null, note = null)
    }
}

/** Set once the items done before version 5 have their last service in the history. */
const val SERVICE_HISTORY_SEED_FLAG = "once_service_history_v1"

/**
 * Adds [missingHistory] to the history, once. Returns the records added, or null when [flags] says it already ran.
 * Safe to repeat when cut short: items that got a record are skipped, and the flag is set at the end.
 */
suspend fun ServiceRepository.seedHistoryOnce(flags: OneTimeFlags): Int? {
    if (flags.isSet(SERVICE_HISTORY_SEED_FLAG)) return null
    val missing = missingHistory(items.first(), records.first())
    missing.forEach { logPast(it, null) }
    flags.set(SERVICE_HISTORY_SEED_FLAG)
    return missing.size
}
