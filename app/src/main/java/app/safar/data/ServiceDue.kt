package app.safar.data

// Which service items to notify about. Pure Kotlin, unit-tested; service/ServiceReminders.kt posts them.

/**
 * The reminder already sent for an item: [doneKey] names the last service it counted from ([serviceDoneKey]),
 * so marking the item done (or logging a newer service) starts afresh; [state] is the worst state notified.
 */
data class ServiceNoticeMark(val doneKey: String, val state: ServiceState)

/** Stores the [ServiceNoticeMark]s by item id. "Delete everything" clears them. */
interface ServiceNoticeStore {
    suspend fun load(): Map<Long, ServiceNoticeMark>
    suspend fun save(marks: Map<Long, ServiceNoticeMark>)
    suspend fun clear()
}

/** The last service an item counts from, as a key: time and odometer. */
fun serviceDoneKey(item: ServiceItem): String = "${item.lastDoneMillis ?: "-"}@${item.lastDoneOdoKm}"

/** Items to notify about now ([notify], most urgent first) and the marks to keep if they are posted. */
data class ServiceNoticePlan(val notify: List<ServiceStatus>, val marks: Map<Long, ServiceNoticeMark>)

/**
 * One notification per item per state: an item due soon is told once, and once more when it becomes overdue.
 * Items on track, removed, or whose mark belongs to an earlier service drop their mark. With reminders off
 * ([on] false) nothing is sent but the marks still move, so switching them on does not replay old news.
 */
fun planServiceNotices(statuses: List<ServiceStatus>, marks: Map<Long, ServiceNoticeMark>, on: Boolean): ServiceNoticePlan {
    val next = LinkedHashMap<Long, ServiceNoticeMark>()
    val notify = mutableListOf<ServiceStatus>()
    for (s in statuses) {
        if (s.state == ServiceState.OK) continue
        val key = serviceDoneKey(s.item)
        val old = marks[s.item.id]?.takeIf { it.doneKey == key }
        if (old != null && old.state >= s.state) {
            next[s.item.id] = old
            continue
        }
        if (on) notify += s
        next[s.item.id] = ServiceNoticeMark(key, s.state)
    }
    return ServiceNoticePlan(notify, next)
}

/**
 * The marks to store after [plan] ran: its own, unless a notification was due and could not be [posted]
 * (notifications blocked): then the old [marks] stay, so it is sent once the rider allows notifications.
 */
fun marksAfter(plan: ServiceNoticePlan, marks: Map<Long, ServiceNoticeMark>, posted: Boolean): Map<Long, ServiceNoticeMark> =
    if (plan.notify.isEmpty() || posted) plan.marks else marks

/** "12:1700000000000@9874:DUE_SOON;…": the marks as one preference string. Bad entries are dropped. */
fun encodeServiceMarks(marks: Map<Long, ServiceNoticeMark>): String =
    marks.entries.joinToString(";") { (id, m) -> "$id:${m.doneKey}:${m.state.name}" }

fun decodeServiceMarks(text: String?): Map<Long, ServiceNoticeMark> {
    if (text.isNullOrBlank()) return emptyMap()
    return text.split(';').mapNotNull { entry ->
        val parts = entry.split(':')
        if (parts.size != 3) return@mapNotNull null
        val id = parts[0].toLongOrNull() ?: return@mapNotNull null
        val state = ServiceState.entries.firstOrNull { it.name == parts[2] } ?: return@mapNotNull null
        id to ServiceNoticeMark(parts[1], state)
    }.toMap()
}
