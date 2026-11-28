package app.safar.ble

import app.safar.core.AlertSource
import app.safar.core.AlertsState
import app.safar.core.BikeModel
import app.safar.core.ClusterOutbox
import app.safar.core.ClusterReading
import app.safar.core.DebugLog
import app.safar.core.LogKind
import app.safar.core.NavSnapshot
import app.safar.core.NavState
import app.safar.core.PhoneSnapshot
import app.safar.data.Settings
import app.safar.protocol.CallStatus
import app.safar.protocol.ChecksumMode
import app.safar.protocol.MAX_COUNT
import app.safar.protocol.MessageSource
import app.safar.protocol.NavStatus
import app.safar.protocol.NavigationData
import app.safar.protocol.Timing
import app.safar.protocol.encodeCall
import app.safar.protocol.encodeMessage
import app.safar.protocol.encodeMissedCall
import app.safar.protocol.encodeNavigation
import app.safar.protocol.encodePhoneStatus
import app.safar.protocol.encodeRider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId

/** What the session reads every tick. Resolved when the session starts (other layers install after BLE). */
class SessionInputs(
    val settings: StateFlow<Settings>,
    val phone: StateFlow<PhoneSnapshot>,
    val alerts: StateFlow<AlertsState>,
    val navigation: StateFlow<NavState>,
)

/**
 * What the cluster shows that outlives one link: the last navigation sent. Owned by the [LinkRunner], so a
 * new session after a drop still sends the "ended" frame for a route Maps ended while the link was down.
 */
class ClusterMemory {
    @Volatile var navShown: NavSnapshot? = null
}

/** [firstConnection] = the bike differs from the saved one: rider frame 'F', else 'R' (docs 6.2). */
class SessionConfig(val mode: ChecksumMode, val model: BikeModel, val firstConnection: Boolean)

/**
 * Timers of one connection (docs 6.1, 4.5, 5.2), started after notify is on. [send] queues a frame for the
 * write queue. Cancel [scope] to stop everything; frames are only sent while it is active.
 */
class BikeSession(
    private val scope: CoroutineScope,
    private val config: SessionConfig,
    private val inputs: SessionInputs,
    private val send: (ByteArray) -> Unit,
    private val log: DebugLog,
    private val now: () -> Long,
    /** Read per frame: the phone's time zone can change mid-connection (crossing a border, Settings). */
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    /** Shared across sessions; a fresh one shows nothing yet. */
    private val memory: ClusterMemory = ClusterMemory(),
    private val onReading: (ClusterReading) -> Unit,
) : ClusterOutbox {
    private val mode = config.mode
    private val cleared = ClearedFlagTracker()
    private val navMapper = NavFrameMapper(zone)
    private var firstCluster = true
    private val jobsLock = Any()
    private var callJob: Job? = null
    /** Source of the call whose ringing frame [callJob] repeats; null while it sends answered frames or nothing. */
    private var ringingSource: AlertSource? = null
    private var missedJob: Job? = null
    private var messageJob: Job? = null

    fun start() {
        scope.launch { riderLoop() }
        scope.launch { statusLoop() }
        scope.launch { navigationLoop() }
        scope.launch { resendCounts() }
    }

    /** Counts the cluster may have missed while the link was down, after the rider frames (docs 5.3, 5.5). */
    private suspend fun resendCounts() {
        delay(STATUS_START_DELAY_MS)
        val alerts = inputs.alerts.value
        // Only the count: a call ringing right now keeps its repeats.
        alerts.missed.takeIf { it.count > 0 }?.let { repeatMissed(it.lastName.orEmpty(), it.count, it.source) }
        alerts.messages.takeIf { it.count > 0 }?.let { sendMessages(it.lastName.orEmpty(), it.count, it.source) }
        if (alerts.missed.count > 0 || alerts.messages.count > 0) {
            log.event("Alert counts sent again", mapOf("missed" to "${alerts.missed.count}", "messages" to "${alerts.messages.count}"))
        }
    }

    private fun emit(frame: ByteArray) {
        if (scope.isActive) send(frame)
    }

    private suspend fun riderLoop() {
        val frame = encodeRider(riderNameFor(inputs.settings.value), config.firstConnection, mode)
        repeatWithGap(RIDER_REPEAT, RIDER_GAP_MS) { emit(frame) }
    }

    private suspend fun statusLoop() {
        delay(STATUS_START_DELAY_MS)
        while (true) {
            emit(statusFrame())
            delay(Timing.STATUS_PERIOD_MS)
        }
    }

    internal fun statusFrame(): ByteArray {
        val alerts = inputs.alerts.value
        val flags = cleared.tick(alerts.messages.count, alerts.missed.count)
        val time = Instant.ofEpochMilli(now()).atZone(zone()).toLocalTime()
        val status = buildPhoneStatus(inputs.phone.value, inputs.settings.value, config.model, time, flags)
        return encodePhoneStatus(status, mode)
    }

    /**
     * Sends only after the first parsed update; one "ended" frame when navigation stops (docs 4.5), also when it
     * stopped while the link was down ([ClusterMemory]).
     */
    private suspend fun navigationLoop() {
        while (true) {
            val last = memory.navShown
            val nav = inputs.navigation.value
            val snapshot = nav.snapshot
            if (nav.active && snapshot != null) {
                emit(encodeNavigation(navMapper.map(snapshot, inputs.phone.value, active = true), mode))
                memory.navShown = snapshot
            } else if (last != null) {
                emit(encodeNavigation(navMapper.map(last, inputs.phone.value, active = false), mode))
                log.event("Navigation ended frame sent")
                memory.navShown = null
            }
            delay(Timing.NAVIGATION_PERIOD_MS)
        }
    }

    /** Handles one RX notification. Invalid frames are logged and dropped (docs 3.2). */
    fun onRx(frame: ByteArray) {
        when (val result = decodeRx(frame, mode, firstCluster, now())) {
            is RxResult.Reading -> {
                val note = if (firstCluster) "first frame: fuel ignored" else null
                firstCluster = false
                log.frame(LogKind.RX, frame, ok = true, note = note)
                onReading(result.reading)
            }
            is RxResult.Invalid -> log.frame(LogKind.RX, frame, ok = false, note = result.reason)
            is RxResult.Other -> log.frame(LogKind.RX, frame, ok = true, note = "unexpected type '${result.type}'")
        }
    }

    /** Debug: one navigation frame with [iconCode] (assignment task 4). */
    fun sendIconTest(iconCode: Int) {
        val eta = Instant.ofEpochMilli(now() + ICON_TEST_ETA_MS).atZone(zone()).toLocalTime()
        val data = NavigationData(iconCode, ICON_TEST_TURN_M, eta, ICON_TEST_LEFT_M, NavStatus.NORMAL, active = true)
        emit(encodeNavigation(data, mode))
    }

    /**
     * Ringing repeats every 1 s while the phone rings (docs 1.6): until answered, missed or [stopRinging], capped at
     * [CALL_RING_REPEAT]. Answered: 3 times, 200 ms apart (docs 5.2, Timing).
     */
    override fun sendCall(name: String, source: AlertSource, answered: Boolean) {
        val status = if (answered) CallStatus.ANSWERED else CallStatus.RINGING
        val frame = encodeCall(name, status, source.toProtocol(), mode)
        val times = if (answered) Timing.EVENT_REPEAT else CALL_RING_REPEAT
        val gap = if (answered) Timing.EVENT_GAP_MS else Timing.CALL_REPEAT_PERIOD_MS
        synchronized(jobsLock) {
            callJob?.cancel()
            ringingSource = source.takeIf { !answered }
            callJob = scope.launch { repeatWithGap(times, gap) { emit(frame) } }
        }
    }

    /** The call stopped ringing (declined, or answered on another device): no frame, the repeats just stop (docs 5.4). */
    override fun stopRinging(source: AlertSource) {
        synchronized(jobsLock) {
            if (ringingSource != source) return
            callJob?.cancel()
            ringingSource = null
        }
    }

    /** 2 writes, 200 ms apart. Also stops a ringing call's repeats: a missed call ended it. */
    override fun sendMissedCalls(name: String, count: Int, source: AlertSource) {
        synchronized(jobsLock) {
            callJob?.cancel()
            ringingSource = null
            repeatMissed(name, count, source)
        }
    }

    /** The missed-call frame, 2 writes 200 ms apart, leaving any ringing call alone. */
    private fun repeatMissed(name: String, count: Int, source: AlertSource) {
        val frame = encodeMissedCall(name, count.coerceIn(0, MAX_COUNT), source.toProtocol(), mode)
        synchronized(jobsLock) {
            missedJob?.cancel()
            missedJob = scope.launch {
                repeatWithGap(Timing.MISSED_CALL_REPEAT, Timing.MISSED_CALL_GAP_MS) { emit(frame) }
            }
        }
    }

    override fun sendMessages(name: String, count: Int, source: AlertSource) {
        val frame = encodeMessage(name, count.coerceIn(0, MAX_COUNT), source.toProtocol(), mode)
        synchronized(jobsLock) {
            messageJob?.cancel()
            messageJob = scope.launch { repeatWithGap(Timing.EVENT_REPEAT, Timing.EVENT_GAP_MS) { emit(frame) } }
        }
    }

    companion object {
        /** App v7.6 sends the rider frame several times after connect (docs 6.2). */
        const val RIDER_REPEAT = 3
        const val RIDER_GAP_MS = 1_000L
        /** First status frame about 2 s after the rider frame, as in the v7.6 capture (docs 2.2 step 8). */
        const val STATUS_START_DELAY_MS = 2_000L
        /**
         * Safety cap on ringing frames (60 s, longer than a normal ring before voicemail). 15 was only the count
         * seen in one v7.6 capture; the ring normally stops earlier, on answer, missed call or [stopRinging].
         */
        const val CALL_RING_REPEAT = 60
        private const val ICON_TEST_TURN_M = 100
        private const val ICON_TEST_LEFT_M = 1_200
        private const val ICON_TEST_ETA_MS = 10 * 60_000L
    }
}

private fun AlertSource.toProtocol(): MessageSource = when (this) {
    AlertSource.PHONE -> MessageSource.PHONE
    AlertSource.WHATSAPP -> MessageSource.WHATSAPP
}

private suspend inline fun repeatWithGap(times: Int, gapMs: Long, action: () -> Unit) {
    for (i in 0 until times) {
        action()
        if (i < times - 1) delay(gapMs)
    }
}
