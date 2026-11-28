package app.safar.data

import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ServiceDueTest {
    private val utc = ZoneOffset.UTC
    private val now = Instant.parse("2026-11-02T12:00:00Z").toEpochMilli()
    private val oil = ServiceItem(1, "Engine oil", 3000, 9_200, 1_000L, ServiceIcon.OIL)
    private val chain = ServiceItem(2, "Chain clean & lube", 500, 11_820, 2_000L, ServiceIcon.CHAIN)
    private val air = ServiceItem(3, "Air filter", 6000, 9_200, 1_000L, ServiceIcon.AIR)
    private val items = listOf(oil, chain, air)

    private fun statuses(odo: Int, list: List<ServiceItem> = items) = serviceStatuses(list, odo, now, utc)

    @Test
    fun onlyItemsDueSoonOrOverdueAreToldMostUrgentFirst() {
        // At 12,300 km: oil overdue (due 12,200), chain due soon (20 km left), air on track.
        val plan = planServiceNotices(statuses(12_300), emptyMap(), on = true)
        assertEquals(listOf(1L, 2L), plan.notify.map { it.item.id })
        assertEquals(
            mapOf(1L to ServiceNoticeMark("1000@9200", ServiceState.OVERDUE), 2L to ServiceNoticeMark("2000@11820", ServiceState.DUE_SOON)),
            plan.marks,
        )
    }

    @Test
    fun eachStateIsToldOnceAndOverdueAfterDueSoon() {
        val first = planServiceNotices(statuses(12_000), emptyMap(), on = true)
        assertEquals(listOf(1L), first.notify.map { it.item.id }, "oil due soon at 200 km left")
        val again = planServiceNotices(statuses(12_050), first.marks, on = true)
        assertTrue(again.notify.isEmpty())
        assertEquals(first.marks, again.marks)
        val overdue = planServiceNotices(statuses(12_250), again.marks, on = true)
        assertEquals(listOf(1L to ServiceState.OVERDUE), overdue.notify.map { it.item.id to it.state })
    }

    @Test
    fun markingDoneStartsAfresh() {
        val told = planServiceNotices(statuses(12_300), emptyMap(), on = true).marks
        val done = oil.copy(lastDoneOdoKm = 12_300, lastDoneMillis = now)
        val after = planServiceNotices(statuses(12_300, listOf(done, chain, air)), told, on = true)
        assertTrue(after.notify.none { it.item.id == 1L })
        assertEquals(setOf(2L), after.marks.keys, "the oil mark is dropped once it is on track")
        val dueAgain = planServiceNotices(statuses(15_100, listOf(done)), after.marks, on = true)
        assertEquals(listOf(1L), dueAgain.notify.map { it.item.id })
    }

    @Test
    fun switchedOffSendsNothingButRemembersSoItDoesNotReplay() {
        val off = planServiceNotices(statuses(12_300), emptyMap(), on = false)
        assertTrue(off.notify.isEmpty())
        assertEquals(setOf(1L, 2L), off.marks.keys)
        assertTrue(planServiceNotices(statuses(12_300), off.marks, on = true).notify.isEmpty())
    }

    @Test
    fun aBlockedNotificationKeepsTheOldMarks() {
        val plan = planServiceNotices(statuses(12_300), emptyMap(), on = true)
        assertEquals(emptyMap(), marksAfter(plan, emptyMap(), posted = false))
        assertEquals(plan.marks, marksAfter(plan, emptyMap(), posted = true))
        val quiet = planServiceNotices(statuses(10_000), plan.marks, on = true)
        assertEquals(emptyMap(), marksAfter(quiet, plan.marks, posted = false), "nothing to send: marks tidy up")
    }

    @Test
    fun marksSurviveTheirPreferenceString() {
        val marks = mapOf(1L to ServiceNoticeMark("1000@9200", ServiceState.OVERDUE), 7L to ServiceNoticeMark("-@0", ServiceState.DUE_SOON))
        assertEquals(marks, decodeServiceMarks(encodeServiceMarks(marks)))
        assertEquals(mapOf(1L to ServiceNoticeMark("5@1", ServiceState.OVERDUE)), decodeServiceMarks("1:5@1:OVERDUE;x:1@2:OK;3:1@2:LATE;4"))
        assertEquals(emptyMap(), decodeServiceMarks(null))
    }
}
