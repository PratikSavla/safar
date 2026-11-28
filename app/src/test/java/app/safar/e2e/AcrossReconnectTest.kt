package app.safar.e2e

import app.safar.core.AlertSource
import app.safar.core.LinkState
import app.safar.core.NavSnapshot
import app.safar.core.NavStatusCode
import app.safar.data.SavedBikeRecord
import app.safar.protocol.Timing
import app.safar.sim.BIKE_ADDRESS
import app.safar.sim.BikeRig
import app.safar.sim.CLOCK_BASE
import app.safar.sim.MOTO_NAME
import app.safar.sim.TxFrames
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.test.assertEquals

/** What the cluster and the app keep when the link drops and comes back. */
@OptIn(ExperimentalCoroutinesApi::class)
class AcrossReconnectTest {
    private fun TestScope.connectedRig(): BikeRig {
        val rig = BikeRig(this, savedBike = SavedBikeRecord(MOTO_NAME, BIKE_ADDRESS))
        rig.start()
        rig.awaitConnected()
        rig.advance(3_000)
        return rig
    }

    /** Drops the link for 10 s and waits for the next one; returns its start time. */
    private fun BikeRig.reconnect(whileDown: () -> Unit = {}): Long {
        bike.powerOff()
        advance(10_000)
        whileDown()
        bike.powerOn()
        return awaitConnected(limitMs = 60_000)
    }

    private fun snapshot(rig: BikeRig) = NavSnapshot(
        iconCode = 4, iconMatched = true, distanceToTurnM = 250, etaMillis = CLOCK_BASE + 15 * 60_000L,
        remainingM = 4_300, status = NavStatusCode.NORMAL, instruction = "Turn right onto Main Rd", receivedAtMillis = rig.now(),
    )

    @Test
    fun aRouteEndedWhileTheLinkWasDownGetsOneEndedFrameOnTheNextLink() = runTest {
        val rig = connectedRig()
        rig.navigation.show(snapshot(rig))
        rig.advance(1_000)
        val back = rig.reconnect { rig.navigation.end() }
        rig.advance(5_000)

        val after = rig.writes('1', from = back)
        assertEquals(1, after.size, "one ended frame, then nothing")
        assertEquals(TxFrames.Nav(4, "0250M", "04.3K", "0220PM", '1', '0'), rig.frames.nav(after.single().bytes))
        assertEquals(1, rig.recording.named("Navigation ended frame sent").size)
    }

    @Test
    fun noEndedFrameWhenNoRouteWasShown() = runTest {
        val rig = connectedRig()
        val back = rig.reconnect()
        rig.advance(5_000)
        assertEquals(emptyList(), rig.writes('1', from = back))
    }

    @Test
    fun missedCallAndMessageCountsAreSentAgainOnTheNextLink() = runTest {
        val rig = connectedRig()
        val back = rig.reconnect {
            rig.alerts.callMissed("Alex", AlertSource.PHONE)
            rig.alerts.messageReceived("Rider")
            rig.alerts.messageReceived("Rider")
        }
        rig.advance(5_000)

        assertEquals(TxFrames.Count("Alex", 1, 'N'), rig.frames.missed(rig.writes('4', from = back).last().bytes))
        assertEquals(TxFrames.Count("Rider", 2, 'W'), rig.frames.message(rig.writes('5', from = back).last().bytes))
        assertEquals(mapOf("missed" to "1", "messages" to "2"), rig.recording.named("Alert counts sent again").single().detail)
    }

    @Test
    fun theFirstFrameOfANewLinkKeepsTheKnownFuelBars() = runTest {
        val rig = connectedRig()
        rig.advance(Timing.CLUSTER_PERIOD_MS) // the second frame brings the fuel bars
        assertEquals(4, rig.manager.state.value.lastCluster?.fuelBars)
        rig.reconnect()
        while (rig.manager.state.value.framesReceived == 0) rig.advance(1)

        assertEquals(null, rig.manager.state.value.cluster?.fuelBars, "the first frame carries no fuel")
        assertEquals(4, rig.manager.state.value.lastCluster?.fuelBars, "the last known bars stay")
    }

    @Test
    fun grantingTheConnectPermissionLaterConnectsToTheSavedBike() = runTest {
        val rig = BikeRig(this, savedBike = SavedBikeRecord(MOTO_NAME, BIKE_ADDRESS))
        rig.radio.connectAllowed = false
        rig.start()
        rig.advance(1_000)
        assertEquals(LinkState.Idle, rig.link)
        assertEquals(1, rig.recording.named("Connect needs permission").size)

        rig.manager.permissionsChanged()
        rig.advance(0)
        assertEquals(LinkState.Idle, rig.link, "still not granted: nothing happens")

        rig.radio.connectAllowed = true
        rig.manager.permissionsChanged()
        rig.awaitConnected()
        assertEquals(LinkState.Connected, rig.link)
        rig.manager.permissionsChanged()
        rig.advance(1_000)
        assertEquals(1, rig.bike.connectRequests.size, "no second connect")
    }
}
