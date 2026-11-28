package app.safar.phone

import app.safar.core.AlertSource
import app.safar.data.Settings
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The listener reconnects mid-call: the call notifications posted now decide whether the cluster still rings. */
class WhatsAppSeedCallTest {
    private val ring = WaNotification(key = "call", category = CATEGORY_CALL, title = "Alex", text = "Incoming voice call")

    @Test
    fun aCallThatEndedWhileTheListenerWasAwayStopsRinging() {
        val rig = AlertRig()
        val alerts = WhatsAppAlerts(rig.center, rig.clock)
        alerts.posted(ring)
        assertEquals(listOf("2:Alex:ringing:W"), rig.outbox.frames)
        alerts.seed(emptyList())
        assertEquals(listOf(AlertSource.WHATSAPP), rig.outbox.stops)
        assertNull(rig.center.state.value.call, "no ringing call left on screen")
        assertEquals(listOf("2:Alex:ringing:W"), rig.outbox.frames, "no frame for the end")
    }

    @Test
    fun aCallStillRingingKeepsRingingAndItsRemovalEndsIt() {
        val rig = AlertRig()
        val alerts = WhatsAppAlerts(rig.center, rig.clock)
        alerts.posted(ring)
        alerts.seed(listOf(ring))
        assertEquals(emptyList(), rig.outbox.stops)
        assertEquals("Alex", rig.center.state.value.call?.name)
        alerts.removed("call")
        assertEquals(listOf(AlertSource.WHATSAPP), rig.outbox.stops)
    }

    @Test
    fun seedingWithNoCallEverSendsNoStop() {
        val rig = AlertRig()
        WhatsAppAlerts(rig.center, rig.clock).seed(emptyList())
        assertEquals(emptyList(), rig.outbox.stops)
    }

    @Test
    fun answeredWithTheSwitchOffStopsTheRingingWithoutAnAnsweredFrame() {
        val rig = AlertRig()
        rig.center.callRinging("Alex", AlertSource.WHATSAPP)
        rig.settings = Settings(alertWhatsAppCalls = false)
        rig.center.callAnswered("Alex", AlertSource.WHATSAPP)
        assertEquals(listOf("2:Alex:ringing:W"), rig.outbox.frames)
        assertEquals(listOf(AlertSource.WHATSAPP), rig.outbox.stops)
        assertNull(rig.center.state.value.call)
    }
}
