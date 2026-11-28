package app.safar.ui.copy

/**
 * Subtitles for the switches that show on two screens (Settings and Alerts, Fuel or Service). One subtitle per
 * switch, so the same setting never reads as two different ones.
 */
object SwitchCopy {
    const val PHONE_CALLS = "Caller name while ringing, and missed calls"
    const val WHATSAPP_CALLS = "Caller name while ringing"
    const val WHATSAPP_MESSAGES = "Sender name and count, never the message"
    const val WHATSAPP_MISSING = "WhatsApp isn’t installed"
    const val SERVICE_REMINDERS = "A notification when an item is due soon or overdue"
    const val LOW_FUEL = "A phone notification when your bike shows 1 bar"
}
