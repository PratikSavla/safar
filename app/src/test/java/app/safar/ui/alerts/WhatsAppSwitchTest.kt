package app.safar.ui.alerts

import app.safar.data.Settings
import org.junit.Test
import kotlin.test.assertEquals

class WhatsAppSwitchTest {
    private val on = Settings(alertWhatsAppCalls = true, alertWhatsAppMessages = false)

    @Test
    fun withWhatsAppTheSwitchesFollowTheSettings() {
        assertEquals(
            WhatsAppSwitch("WhatsApp calls", checked = true, enabled = true, subtitle = "Caller name while ringing"),
            whatsAppSwitch(WhatsAppAlert.CALLS, on, installed = true),
        )
        assertEquals(
            WhatsAppSwitch("WhatsApp messages", checked = false, enabled = true, subtitle = "Sender name and count, never the message"),
            whatsAppSwitch(WhatsAppAlert.MESSAGES, on, installed = true),
        )
    }

    @Test
    fun withoutWhatsAppBothShowOffAndDisabledWithANote() {
        val calls = whatsAppSwitch(WhatsAppAlert.CALLS, on, installed = false)
        assertEquals(WhatsAppSwitch("WhatsApp calls", checked = false, enabled = false, subtitle = "WhatsApp isn’t installed"), calls)
        val messages = whatsAppSwitch(WhatsAppAlert.MESSAGES, Settings(alertWhatsAppMessages = true), installed = false)
        assertEquals(false, messages.checked)
        assertEquals(false, messages.enabled)
        assertEquals("WhatsApp isn’t installed", messages.subtitle)
    }
}
