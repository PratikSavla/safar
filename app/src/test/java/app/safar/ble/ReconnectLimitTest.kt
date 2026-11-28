package app.safar.ble

import app.safar.ble.ReconnectPolicy.Action
import app.safar.ble.ReconnectPolicy.State
import app.safar.protocol.ConnectTiming
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Reconnects stop after [ConnectTiming.MAX_RECONNECTS] failed tries in a row. */
class ReconnectLimitTest {
    private val mac = "00:11:22:33:44:55"
    private var t = 0L

    private fun connected(): ReconnectPolicy {
        val p = ReconnectPolicy(clock = { t }, findAfter = Int.MAX_VALUE)
        p.connect(mac)
        p.onLinkReady()
        return p
    }

    /** Fails reconnects 1..[count] after a drop; returns the actions of the last failure. */
    private fun ReconnectPolicy.failReconnects(count: Int): List<Action> {
        var last = onLinkLost()
        repeat(count) { i ->
            assertEquals(listOf(Action.Connect(mac, i + 1)), onTimer(), "reconnect ${i + 1}")
            t += 20_000
            last = onLinkLost()
        }
        return last
    }

    @Test
    fun givesUpOnceTheEleventhReconnectWouldStart() {
        assertEquals(10, ConnectTiming.MAX_RECONNECTS)
        val p = connected()
        assertEquals(listOf(Action.CloseLink, Action.StartTimer(10_000)), p.failReconnects(9), "reconnect 10 still waits")
        assertEquals(State.Waiting(mac, 10, 10_000), p.state)
        assertEquals(listOf(Action.Connect(mac, 10)), p.onTimer())
        t += 20_000
        assertEquals(listOf(Action.CloseLink, Action.GiveUp(mac, 200_000)), p.onLinkLost())
        assertEquals(State.Idle, p.state)
        assertNull(p.address)
        assertEquals(emptyList(), p.onTimer(), "no reconnect after giving up")
    }

    @Test
    fun aFirstConnectThatKeepsFailingAlsoGivesUp() {
        val p = ReconnectPolicy(clock = { t }, findAfter = Int.MAX_VALUE)
        p.connect(mac)
        assertEquals(listOf(Action.CloseLink, Action.StartTimer(2_000)), p.onLinkLost())
        repeat(9) { p.onTimer(); p.onLinkLost() }
        p.onTimer()
        assertEquals(Action.GiveUp(mac, 0), p.onLinkLost().last())
    }

    @Test
    fun aSuccessfulReconnectStartsTheCountAgain() {
        val p = connected()
        p.failReconnects(9)
        p.onTimer()
        p.onLinkReady()
        assertEquals(listOf(Action.CloseLink, Action.StartTimer(10_000)), p.failReconnects(9))
    }

    @Test
    fun riderConnectAfterGivingUpStartsOver() {
        val p = connected()
        p.failReconnects(10)
        assertEquals(State.Idle, p.state)
        assertEquals(listOf(Action.CancelTimer, Action.Connect(mac, 0)), p.connect(mac))
        assertEquals(listOf(Action.CloseLink, Action.StartTimer(2_000)), p.onLinkLost())
        assertEquals(State.Waiting(mac, 1, 2_000), p.state)
    }

    @Test
    fun bluetoothOffAndOnResumesWithFreshAttempts() {
        val p = connected()
        p.failReconnects(8)
        p.onBluetoothOff()
        assertEquals(State.BluetoothOff(mac), p.state)
        assertEquals(listOf(Action.Connect(mac, 0)), p.onBluetoothOn())
        p.onLinkReady()
        assertEquals(listOf(Action.CloseLink, Action.StartTimer(10_000)), p.failReconnects(9), "ten more tries")
    }
}
