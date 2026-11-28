package app.safar.phone

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Bundle
import app.safar.core.AppContainer
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Wires the phone layer into [AppContainer]: navigation, alerts, phone and ride. Call once from
 * `SafarApp.onCreate` on the main thread, after the other modules. Other layers' singletons (log, outbox, bike,
 * settings, trips, parked) are read lazily when an event needs them.
 *
 * Runtime permissions can be granted after install: each activity resume re-checks them ([refresh]).
 * The objects held here keep the application context only, which lives as long as the process.
 */
@SuppressLint("StaticFieldLeak")
object PhoneModule {
    private val installed = AtomicBoolean(false)

    /** Set by [install]; the notification listener routes through it. */
    @Volatile
    internal var router: NotificationRouter? = null
        private set

    private var status: PhoneStatusMonitor? = null
    private var calls: CallMonitor? = null
    private var ride: RideTrackerImpl? = null
    private var app: Context? = null

    /** The Maps bridge; also `AppContainer.navigation`. */
    @Volatile
    var maps: MapsNavigationBridge? = null
        private set

    fun install(context: Context) {
        if (!installed.compareAndSet(false, true)) return
        val app = context.applicationContext
        this.app = app
        val scope = AppContainer.appScope
        val log: PhoneEventLog = ContainerLog

        val phone = PhoneStatusMonitor(app).also { it.start() }
        val alerts = AlertCenterImpl(::outboxOrNull, { AppContainer.settings.settings.value }, log)
        val bridge = MapsNavigationBridge(app, phone.state, scope, MapsManeuverIcons(app, log, scope), log)
        router = NotificationRouter(bridge, WhatsAppAlerts(alerts), { PhoneAccess.defaultDialer(app) }, alerts::phoneMissedRead)
        calls = CallMonitor(app, alerts, scope, log).also { it.start() }
        val tracker = RideTrackerImpl(app, scope, log).also { it.start() }
        status = phone
        maps = bridge
        ride = tracker

        AppContainer.navigation = bridge
        AppContainer.alerts = alerts
        AppContainer.phone = phone
        AppContainer.ride = tracker
        (app as? Application)?.registerActivityLifecycleCallbacks(ResumeRefresher)
    }

    /** Re-checks permissions and providers. Called on each activity resume; safe to call any time on main. */
    fun refresh() {
        status?.refresh()
        calls?.refresh()
        ride?.refresh()
        bikeOrNull()?.permissionsChanged()
        val context = app ?: return
        // Granted but not bound (the system dropped the binding): ask for it again.
        if (!SafarNotificationListener.connected && PhoneAccess.hasNotificationAccess(context)) {
            SafarNotificationListener.rebind(context)
        }
    }

    private object ResumeRefresher : Application.ActivityLifecycleCallbacks {
        override fun onActivityResumed(activity: Activity) = refresh()
        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
        override fun onActivityStarted(activity: Activity) = Unit
        override fun onActivityPaused(activity: Activity) = Unit
        override fun onActivityStopped(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
        override fun onActivityDestroyed(activity: Activity) = Unit
    }
}
