package app.safar.phone

import app.safar.data.GpsFix

/** A lost bike link counts as parking only after it has stayed lost this long (a short drop-out mid-ride does not). */
const val PARK_GRACE_MS = 60_000L

/** Save the parked spot: [fix] was the best fix when the link went ([atMillis]); null when there was none. */
data class ParkSave(val atMillis: Long, val fix: GpsFix?)

/**
 * When to mark the parked spot (docs 12.4 E8). The rider disconnecting saves it at once. A lost link saves it
 * once it has been lost for [graceMs], with the fix from the moment it was lost; a reconnect inside the grace
 * period cancels it. Pure Kotlin; not thread-safe.
 */
class ParkWatch(private val graceMs: Long = PARK_GRACE_MS) {
    private var pending: ParkSave? = null

    /** The link went from [previous] to [next] at [nowMillis]; [fix] is the best recent fix. */
    fun onLink(previous: BikeLink, next: BikeLink, nowMillis: Long, fix: GpsFix?): ParkSave? {
        if (next == BikeLink.CONNECTED) {
            pending = null
            return null
        }
        if (previous == BikeLink.CONNECTED) pending = ParkSave(nowMillis, fix)
        return if (next == BikeLink.OFF) take() else null
    }

    /** Call once a second: returns the spot to save once the link has been lost for [graceMs]. */
    fun onTick(nowMillis: Long): ParkSave? {
        val p = pending ?: return null
        return if (nowMillis - p.atMillis >= graceMs) take() else null
    }

    private fun take(): ParkSave? = pending.also { pending = null }
}
