package app.safar.data

import app.safar.core.ClusterReading

// The one "odometer now" for Home, Fuel, the logbook and service reminders. Pure Kotlin, unit-tested.

/** Where [OdometerNow] came from: the live bike, the reading kept after the last ride, or a typed fuel-up. */
enum class OdometerOrigin { BIKE, LAST_RIDE, FUEL_UP }

/** An odometer, when it was read or typed, and from where (the UI shows source and age). */
data class OdometerNow(val km: Int, val atMillis: Long, val origin: OdometerOrigin)

/**
 * The newest odometer known. A [live] bike [reading] always wins. Otherwise the newer by time of the bike's last
 * reading and the fuel-up with the highest odometer (the newest of those on a tie): a fuel-up typed after the
 * last ride is newer than the reading kept from it. Null when neither exists.
 */
fun newestOdometer(reading: ClusterReading?, live: Boolean, fuelUps: List<FuelUp>): OdometerNow? {
    if (reading != null && live) return OdometerNow(reading.odometerKm, reading.receivedAtMillis, OdometerOrigin.BIKE)
    val fuel = fuelUps.maxWithOrNull(compareBy<FuelUp> { it.odometerKm }.thenBy { it.atMillis })
    return when {
        reading != null && (fuel == null || reading.receivedAtMillis >= fuel.atMillis) ->
            OdometerNow(reading.odometerKm, reading.receivedAtMillis, OdometerOrigin.LAST_RIDE)
        fuel != null -> OdometerNow(fuel.odometerKm, fuel.atMillis, OdometerOrigin.FUEL_UP)
        else -> null
    }
}
