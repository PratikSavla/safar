package app.safar.phone

import android.util.Log
import app.safar.protocol.ManeuverRef
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Where [ManeuverRefCache] gets Google Maps' turn drawables. [ids] and [render] are slow: never on main. */
interface ManeuverSource {
    /** Maps' version code, or null when Maps is not installed. Cheap. */
    fun version(): Long?

    /** Name and resource id of every `maneuver_*` drawable; empty when Maps cannot be read. */
    fun ids(): List<Pair<String, Int>>

    /** [ids] rendered at [width] x [height]. */
    fun render(ids: List<Pair<String, Int>>, width: Int, height: Int): List<ManeuverRef>
}

/**
 * Maps' turn icons, loaded in the background on [scope] (a background dispatcher): the drawable ids once per
 * Maps version, the rendered references once per icon size. [refsOrNull] never blocks; while a load runs it
 * returns null and the caller falls back to the instruction text. An empty id list is never kept, so the
 * next request tries again; an empty render is not kept either, and is retried [EMPTY_RETRY_MS] later (rendering
 * on every notification would be wasted work). Thread-safe; at most one load runs at a time.
 */
class ManeuverRefCache(
    private val source: ManeuverSource,
    private val scope: CoroutineScope,
    private val log: PhoneEventLog,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val lock = Any()
    private var version: Long? = null
    private var ids: List<Pair<String, Int>>? = null
    private val refs = HashMap<Long, List<ManeuverRef>>()
    private val wanted = LinkedHashSet<Long>()
    /** Sizes whose render came back empty, with when to try them again. */
    private val retryAt = HashMap<Long, Long>()

    /** Generation of the running load, or null when none runs. */
    private var loading: Int? = null
    private var generation = 0

    /** References at [width] x [height], or null while they are not loaded yet (a load starts). */
    fun refsOrNull(width: Int, height: Int): List<ManeuverRef>? {
        val v = source.version() ?: return null
        val key = sizeKey(width, height)
        synchronized(lock) {
            useVersion(v)
            refs[key]?.let { return it }
            if ((retryAt[key] ?: 0L) > clock()) return null
            wanted += key
            startLoad()
        }
        return null
    }

    /** Walks Maps' drawables now, so the first turn of a route can already match its icon. */
    fun prewarm() {
        val v = source.version() ?: return
        synchronized(lock) {
            useVersion(v)
            if (ids == null) startLoad()
        }
    }

    /** Caller holds [lock]. A new Maps version drops everything loaded for the old one. */
    private fun useVersion(v: Long) {
        if (v == version) return
        version = v
        ids = null
        refs.clear()
        retryAt.clear()
        wanted.clear()
        loading = null
    }

    /** Caller holds [lock]. */
    private fun startLoad() {
        if (loading != null) return
        val gen = ++generation
        loading = gen
        val v = version
        scope.launch {
            try {
                load(gen, v)
            } catch (e: RuntimeException) {
                Log.e(TAG, "Loading Google Maps turn icons failed", e)
                log.error("maps.icons.failed", mapOf("error" to e.javaClass.simpleName))
                synchronized(lock) { if (loading == gen) loading = null }
            }
        }
    }

    private fun load(gen: Int, v: Long?) {
        val known = synchronized(lock) { if (loading != gen) return else ids }
        val found = known ?: source.ids()
        synchronized(lock) {
            if (loading != gen || version != v) return
            if (found.isEmpty()) {
                loading = null // not kept: the next notification walks again
                return
            }
            ids = found
        }
        while (true) {
            val key = synchronized(lock) {
                if (loading != gen) return
                val next = wanted.firstOrNull { it !in refs }
                if (next == null) loading = null
                next
            } ?: return
            val rendered = source.render(found, (key shr 32).toInt(), key.toInt())
            synchronized(lock) {
                if (loading != gen) return
                if (rendered.isEmpty()) retryAt[key] = clock() + EMPTY_RETRY_MS else refs[key] = rendered
                wanted -= key
            }
        }
    }

    private fun sizeKey(width: Int, height: Int): Long = (width.toLong() shl 32) or (height.toLong() and 0xFFFFFFFFL)

    companion object {
        /** How long a size whose render came back empty waits before it is rendered again. */
        const val EMPTY_RETRY_MS = 60_000L
    }
}
