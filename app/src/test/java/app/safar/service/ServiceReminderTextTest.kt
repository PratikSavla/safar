package app.safar.service

import app.safar.core.BikeState
import app.safar.core.ClusterReading
import app.safar.data.FuelUp
import app.safar.data.OdoSource
import app.safar.data.ServiceIcon
import app.safar.data.ServiceItem
import app.safar.data.ServiceState
import org.junit.Test
import java.time.ZoneOffset
import kotlin.test.assertEquals

class ServiceReminderTextTest {
    private val oil = ServiceItem(1, "Engine oil", 3000, 9_200, null, ServiceIcon.OIL)
    private val chain = ServiceItem(2, "Chain clean & lube", 500, 11_820, null, ServiceIcon.CHAIN)
    private val air = ServiceItem(3, "Air filter", 6000, 6_000, null, ServiceIcon.AIR)

    private fun due(vararg items: ServiceItem, odo: Int = 12_400) =
        reminderStatuses(BikeState(), items.toList(), listOf(FuelUp(0, 1_000, odo, 10.0, 1_000.0, true, OdoSource.MANUAL)), 2_000, ZoneOffset.UTC)
            .filter { it.state != ServiceState.OK }

    @Test
    fun oneItemSaysItsState() {
        assertEquals("Engine oil is overdue", serviceReminderText(due(oil)).first)
        assertEquals("Engine oil is due soon", serviceReminderText(due(oil, odo = 12_000)).first)
    }

    @Test
    fun severalItemsAreGrouped() {
        assertEquals("Chain clean & lube and Engine oil are due", serviceReminderText(due(oil, chain)).first, "further past due first")
        assertEquals("3 services are due", serviceReminderText(due(oil, chain, air)).first)
    }

    @Test
    fun theOdometerIsTheLogbooksNewest() {
        // The kept bike reading (12,000) is older than the fuel-up typed later (12,400): oil is overdue, as in the logbook.
        val kept = BikeState(lastCluster = ClusterReading(0, 12_000, 0.0, 0.0, 4, 0, 500))
        val fill = FuelUp(0, 1_000, 12_400, 10.0, 1_000.0, true, OdoSource.MANUAL)
        val s = reminderStatuses(kept, listOf(oil), listOf(fill), 2_000, ZoneOffset.UTC).single()
        assertEquals(ServiceState.OVERDUE, s.state)
    }
}
