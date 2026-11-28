package app.safar.service

import app.safar.core.BikeState
import app.safar.data.FuelUp
import app.safar.data.ServiceItem
import app.safar.data.ServiceState
import app.safar.data.ServiceStatus
import app.safar.data.serviceStatuses
import app.safar.ui.service.odoNow
import java.time.ZoneId

// Pure parts of the service reminders: the statuses they judge and their words. Unit-tested.

/** Statuses as the logbook shows them: the same odometer ([odoNow]) and the same rule. */
internal fun reminderStatuses(bike: BikeState, items: List<ServiceItem>, fuelUps: List<FuelUp>, nowMillis: Long, zone: ZoneId): List<ServiceStatus> =
    serviceStatuses(items, odoNow(bike, items, fuelUps).km ?: 0, nowMillis, zone)

/**
 * Title and text for one notification about [due] (most urgent first, never empty): "Engine oil is overdue",
 * "Engine oil and Chain clean & lube are due", "3 services are due".
 */
internal fun serviceReminderText(due: List<ServiceStatus>): Pair<String, String> {
    val first = due.first()
    val title = when (due.size) {
        1 -> "${first.item.label} is ${if (first.state == ServiceState.OVERDUE) "overdue" else "due soon"}"
        2 -> "${first.item.label} and ${due[1].item.label} are due"
        else -> "${due.size} services are due"
    }
    val text = if (due.size == 1) "Open Service in Safar to see what’s left, and mark it done once it’s serviced."
    else "Open Service in Safar to see what each needs, and mark them done once serviced."
    return title to text
}
