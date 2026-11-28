package app.safar.phone

import app.safar.protocol.ManeuverRef
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

@OptIn(ExperimentalCoroutinesApi::class)
class ManeuverRefCacheTest {
    private class FakeSource : ManeuverSource {
        var version: Long? = 1_100L
        var ids = listOf("maneuver_turn_right" to 0x7f080001, "maneuver_turn_left" to 0x7f080002)
        var walks = 0
        var renderNothing = false
        val renders = mutableListOf<String>()

        override fun version(): Long? = version
        override fun ids(): List<Pair<String, Int>> = ids.also { walks++ }
        override fun render(ids: List<Pair<String, Int>>, width: Int, height: Int): List<ManeuverRef> {
            renders += "${width}x$height"
            if (renderNothing) return emptyList()
            return ids.map { (name, _) -> ManeuverRef(name, IntArray(width * height)) }
        }
    }

    private val source = FakeSource()
    private val log = RecordingLog()

    private var nowMs = 0L

    private fun TestScope.cache() = ManeuverRefCache(source, backgroundScope, log, clock = { nowMs })

    @Test
    fun theFirstRequestDoesNotBlockAndTheNextUsesTheLoadedRefs() = runTest {
        val cache = cache()
        assertNull(cache.refsOrNull(48, 48), "not loaded yet: text fallback")
        assertEquals(0, source.walks, "nothing ran on the caller's thread")
        runCurrent()
        assertEquals(listOf("maneuver_turn_right", "maneuver_turn_left"), cache.refsOrNull(48, 48)?.map { it.name })
        assertEquals(1, source.walks)
        assertEquals(listOf("48x48"), source.renders)
    }

    @Test
    fun aNewSizeRendersAgainWithoutWalkingAgain() = runTest {
        val cache = cache()
        cache.refsOrNull(48, 48)
        runCurrent()
        assertNull(cache.refsOrNull(96, 96))
        runCurrent()
        assertEquals(2, cache.refsOrNull(96, 96)?.size)
        assertEquals(2, cache.refsOrNull(48, 48)?.size)
        assertEquals(1, source.walks)
        assertEquals(listOf("48x48", "96x96"), source.renders)
    }

    @Test
    fun prewarmWalksBeforeTheFirstTurn() = runTest {
        val cache = cache()
        cache.prewarm()
        runCurrent()
        assertEquals(1, source.walks)
        assertEquals(emptyList(), source.renders, "sizes are rendered when a turn asks for them")
        cache.prewarm()
        runCurrent()
        assertEquals(1, source.walks, "the ids are kept")
    }

    @Test
    fun anEmptyIdListIsNotKeptSoTheNextRequestTriesAgain() = runTest {
        val cache = cache()
        source.ids = emptyList()
        cache.refsOrNull(48, 48)
        runCurrent()
        assertNull(cache.refsOrNull(48, 48))
        runCurrent()
        assertEquals(2, source.walks)
        source.ids = listOf("maneuver_straight" to 0x7f080003)
        cache.refsOrNull(48, 48)
        runCurrent()
        assertEquals(listOf("maneuver_straight"), cache.refsOrNull(48, 48)?.map { it.name })
    }

    @Test
    fun aNewMapsVersionWalksAgain() = runTest {
        val cache = cache()
        cache.refsOrNull(48, 48)
        runCurrent()
        source.version = 1_200L
        assertNull(cache.refsOrNull(48, 48), "refs of the old Maps are dropped")
        runCurrent()
        assertEquals(2, cache.refsOrNull(48, 48)?.size)
        assertEquals(2, source.walks)
    }

    @Test
    fun withoutMapsNothingLoads() = runTest {
        val cache = cache()
        source.version = null
        assertNull(cache.refsOrNull(48, 48))
        cache.prewarm()
        runCurrent()
        assertEquals(0, source.walks)
    }

    @Test
    fun anEmptyRenderIsNotKeptAndIsRetriedAfterTheGap() = runTest {
        val cache = cache()
        source.renderNothing = true
        cache.refsOrNull(48, 48)
        runCurrent()
        assertNull(cache.refsOrNull(48, 48), "empty: not cached as the answer")
        runCurrent()
        assertEquals(listOf("48x48"), source.renders, "no render again before the gap")
        source.renderNothing = false
        nowMs += ManeuverRefCache.EMPTY_RETRY_MS
        assertNull(cache.refsOrNull(48, 48))
        runCurrent()
        assertEquals(listOf("48x48", "48x48"), source.renders)
        assertEquals(2, cache.refsOrNull(48, 48)?.size)
    }
}
