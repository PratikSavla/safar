package app.safar.ui.trips

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import app.safar.ui.components.Kicker
import app.safar.ui.components.ListRow
import app.safar.ui.components.SectionHeader
import app.safar.ui.theme.Atlas

/** Where a merged ride stopped: "Stop 1" or the rider's name, with the time. A tap opens the name sheet. */
@Composable
internal fun StopsList(stops: List<TripStopUi>, onOpen: (TripStopUi) -> Unit) {
    if (stops.isEmpty()) return
    SectionHeader("Stops") { Kicker(if (stops.size == 1) "1 stop" else "${stops.size} stops") }
    Column {
        stops.forEachIndexed { i, stop ->
            ListRow(
                stop.name,
                subtitle = if (stop.label != null) "Stop ${stop.number}" else "Tap to name it",
                divider = i < stops.lastIndex,
                onClick = { onOpen(stop) },
            ) {
                BasicText(stop.time, style = Atlas.type.src.copy(color = Atlas.colors.ink3))
            }
        }
    }
}
