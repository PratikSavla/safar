package app.safar.ble

import app.safar.core.BikeState
import app.safar.service.shouldRunService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Publishes the reconnect policy's state for [BikeManager]: the link state in [state], whether the reconnects
 * gave up, and whether the foreground service should run. Called on the manager's serial dispatcher only.
 */
internal class LinkPublisher(private val state: MutableStateFlow<BikeState>) {
    private val _serviceWanted = MutableStateFlow<Boolean?>(null)

    /** [shouldRunService]; null until [restored], so the empty start-up state never stops a restarted service. */
    val serviceWanted: StateFlow<Boolean?> = _serviceWanted.asStateFlow()

    /** Set once the saved bike is loaded and acted on, or the rider connects. */
    var restored = false

    /** Reconnects gave up; stays until the policy leaves Idle or [clearGaveUp]. */
    private var gaveUp = false

    fun onGaveUp() {
        gaveUp = true
    }

    fun clearGaveUp() {
        gaveUp = false
    }

    fun publish(policy: ReconnectPolicy.State, name: String, nextAttemptAt: Long) {
        if (policy != ReconnectPolicy.State.Idle) gaveUp = false
        val link = linkStateFor(policy, state.value.scanning, name, nextAttemptAt)
        state.update { it.copy(link = link, reconnectGaveUp = gaveUp) }
        if (restored) _serviceWanted.value = shouldRunService(policy)
    }
}
