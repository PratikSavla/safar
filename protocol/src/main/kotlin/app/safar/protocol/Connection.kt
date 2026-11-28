package app.safar.protocol

import java.util.Locale
import java.util.UUID

/*
 * Scan and connection procedure values (docs 2.2) and the standard Device Information service the cluster
 * also has (docs 12.4 E1). Kept beside Gatt.kt so the app holds no protocol numbers of its own.
 */

object ConnectTiming {
    /** The original app scans for 10 s with no filter (docs 2.2 step 2). */
    const val SCAN_DURATION_MS = 10_000L

    /** connectGatt() gives up after 20 s (docs 2.2 step 4). */
    const val CONNECT_TIMEOUT_MS = 20_000L

    /** Wait after STATE_CONNECTED before discoverServices() (docs 2.2 step 4). 1 s gives older LCD clusters time to settle. */
    const val DISCOVER_DELAY_MS = 1_000L

    /** MTU the app asks for (docs 2.2 step 5). The bike answers 65; a frame needs [MIN_MTU_FOR_FRAME]. */
    const val REQUEST_MTU = 250

    /**
     * Safar's own reconnect fallback, not in the original app: after this many failed direct connects in a
     * row to the saved address, one scan looks for the bike by its advertised name (its address may rotate).
     */
    const val FIND_AFTER_FAILURES = 2

    /** How long that fallback scan looks for the bike. */
    const val FIND_SCAN_MS = 8_000L

    /** At most one fallback scan per this interval, to save battery. */
    const val FIND_MIN_INTERVAL_MS = 60_000L

    /**
     * Safar's own limit, not in the original app (which retries forever): after this many failed reconnects in
     * a row (2 s, 5 s, then every 10 s: about 1.5 minutes of waiting, up to 5 minutes with each connect's
     * [CONNECT_TIMEOUT_MS]) Safar stops trying and tells the rider, so the foreground service does not keep the
     * radio busy all day.
     */
    const val MAX_RECONNECTS = 10
}

/** Bluetooth SIG 16-bit UUID in the base UUID. */
fun uuid16(short: Int): UUID = UUID.fromString("0000%04x-0000-1000-8000-00805f9b34fb".format(Locale.ROOT, short))

/** Device Information service 0x180A and its characteristics 2A23..2A2A, 2A50 (docs 12.4 E1). */
object DeviceInformationUuids {
    val SERVICE: UUID = uuid16(0x180A)
    val SYSTEM_ID: UUID = uuid16(0x2A23)
    val MODEL_NUMBER: UUID = uuid16(0x2A24)
    val SERIAL_NUMBER: UUID = uuid16(0x2A25)
    val FIRMWARE_REVISION: UUID = uuid16(0x2A26)
    val HARDWARE_REVISION: UUID = uuid16(0x2A27)
    val SOFTWARE_REVISION: UUID = uuid16(0x2A28)
    val MANUFACTURER_NAME: UUID = uuid16(0x2A29)
    val REGULATORY_CERT: UUID = uuid16(0x2A2A)
    val PNP_ID: UUID = uuid16(0x2A50)

    /** Read order: text fields first, then the binary ones. */
    val ALL: List<UUID> = listOf(
        MANUFACTURER_NAME, MODEL_NUMBER, SERIAL_NUMBER, FIRMWARE_REVISION, HARDWARE_REVISION, SOFTWARE_REVISION,
        SYSTEM_ID, REGULATORY_CERT, PNP_ID,
    )
}
