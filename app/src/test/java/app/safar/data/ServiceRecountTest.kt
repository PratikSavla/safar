package app.safar.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ServiceRecountTest {
    private val older = ServiceRecord(1, 1, "Engine oil", ServiceIcon.OIL, 1_000L, 6_874, 1380.0)
    private val sameDay = ServiceRecord(4, 1, "Engine oil", ServiceIcon.OIL, 1_000L, 6_900)
    private val last = ServiceRecord(2, 1, "Engine oil", ServiceIcon.OIL, 5_000L, 9_874, 1450.0)
    private val oil = ServiceItem(1, "Engine oil", 3000, 9_874, last.atMillis, ServiceIcon.OIL)

    @Test
    fun removingTheServiceAnItemCountsFromRecountsFromTheNewestLeft() {
        val moved = itemAfterRemoval(oil, last, listOf(older, sameDay, last))
        assertEquals(oil.copy(lastDoneMillis = 1_000L, lastDoneOdoKm = 6_900), moved, "same time: the higher odometer wins")
    }

    @Test
    fun removingAnOlderServiceLeavesTheItemAlone() {
        assertNull(itemAfterRemoval(oil, older, listOf(older, last)))
    }

    @Test
    fun removingTheOnlyServiceKeepsTheItemsValues() {
        assertNull(itemAfterRemoval(oil, last, listOf(last)))
    }

    @Test
    fun aRecordWithoutOdometerDoesNotCountForADistanceItem() {
        val noOdo = older.copy(odoKm = null)
        assertNull(itemAfterRemoval(oil, last, listOf(noOdo, last)))
        val byTime = oil.copy(everyKm = null, everyTime = TimeSpan(6, SpanUnit.MONTHS))
        assertEquals(byTime.copy(lastDoneMillis = 1_000L), itemAfterRemoval(byTime, last, listOf(noOdo, last)))
    }

    private class MemoryFlags : OneTimeFlags {
        val set = mutableSetOf<String>()
        override suspend fun isSet(name: String) = name in set
        override suspend fun set(name: String) { set += name }
        override suspend fun clear(name: String) { set -= name }
    }

    private class FakeService(items: List<ServiceItem>, records: List<ServiceRecord>) : ServiceRepository {
        override val items = MutableStateFlow(items)
        override val records = MutableStateFlow(records)
        override suspend fun upsert(item: ServiceItem): Long = error("not used")
        override suspend fun markDone(id: Long, odoKm: Int, atMillis: Long) = error("not used")
        override suspend fun delete(id: Long) = error("not used")
        override suspend fun logPast(record: ServiceRecord, item: ServiceItem?): Long {
            val id = records.value.size + 100L
            records.value += record.copy(id = id)
            return id
        }
    }

    @Test
    fun theHistorySeedRunsOnceAndSkipsItemsWithRecords() = runTest {
        val chain = ServiceItem(2, "Chain clean & lube", 500, 11_655, 8_000L, ServiceIcon.CHAIN)
        val never = ServiceItem(3, "Air filter", 6000, 0, null, ServiceIcon.AIR)
        val repo = FakeService(listOf(oil, chain, never), listOf(last))
        val flags = MemoryFlags()
        assertEquals(1, repo.seedHistoryOnce(flags))
        val added = repo.records.value.single { it.itemId == 2L }
        assertEquals(ServiceRecord(added.id, 2, "Chain clean & lube", ServiceIcon.CHAIN, 8_000L, 11_655, null, null), added)
        assertEquals(2, repo.records.value.size, "oil already has a record, the air filter was never done")
        assertTrue(SERVICE_HISTORY_SEED_FLAG in flags.set)
        repo.records.value = listOf(last)
        assertNull(repo.seedHistoryOnce(flags))
        assertEquals(listOf(last), repo.records.value)
    }
}
