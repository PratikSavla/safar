package app.safar.service

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.safar.MainActivity
import app.safar.R
import app.safar.core.AppContainer
import app.safar.core.LinkState
import app.safar.data.FuelUp
import app.safar.data.ServiceItem
import app.safar.data.ServiceNoticeMark
import app.safar.data.ServiceStatus
import app.safar.data.marksAfter
import app.safar.data.planServiceNotices
import app.safar.ui.shell.OpenTarget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.ZoneId
import java.util.concurrent.TimeUnit

/**
 * "Service reminders" (`Settings.serviceReminders`): one notification when logbook items come due soon or
 * overdue, each item and state told once ([planServiceNotices]). A daily [ServiceDueWorker] checks, and so
 * does a one-off run when the odometer may have moved: a bike link ends, or a fuel-up raises the odometer.
 */
object ServiceReminders {
    private const val TAG = "ServiceReminders"
    private const val CHANNEL_ID = "service_due"
    private const val WORK_NAME = "service-due-check"
    private const val NOW_WORK_NAME = "service-due-check-now"
    private const val NOTIFICATION_ID = 4000
    private const val REQUEST_OPEN = 6
    /** Lets the last reading of a closed link settle before the check reads it. */
    private const val SETTLE_SECONDS = 10L
    private val checking = Mutex()

    /** Starts the daily check (kept across restarts) and runs one now. */
    fun schedule(context: Context) {
        val work = WorkManager.getInstance(context)
        val daily = PeriodicWorkRequestBuilder<ServiceDueWorker>(1, TimeUnit.DAYS).build()
        work.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, daily)
        work.enqueueUniqueWork(NOW_WORK_NAME, ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<ServiceDueWorker>().build())
    }

    /** Runs a check shortly after a bike link ends or the highest fuel-up odometer changes. Call once at app start. */
    fun watch(context: Context, scope: CoroutineScope) {
        val app = context.applicationContext
        scope.launch {
            AppContainer.bike.state.map { it.link == LinkState.Connected }.distinctUntilChanged().drop(1).filter { !it }
                .collect { checkSoon(app) }
        }
        scope.launch {
            AppContainer.fuel.fuelUps.map { ups -> ups.maxOfOrNull { it.odometerKm } }.distinctUntilChanged().drop(1)
                .collect { checkSoon(app) }
        }
    }

    private fun checkSoon(context: Context) {
        val run = OneTimeWorkRequestBuilder<ServiceDueWorker>().setInitialDelay(SETTLE_SECONDS, TimeUnit.SECONDS).build()
        WorkManager.getInstance(context).enqueueUniqueWork(NOW_WORK_NAME, ExistingWorkPolicy.REPLACE, run)
    }

    /** Removes the reminder on screen ("Delete everything"). */
    fun cancelAll(context: Context) {
        context.getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID)
    }

    /** Forgets which items were already told ("Delete everything"), after any check in flight has saved its marks. */
    suspend fun clearMarks() = checking.withLock { AppContainer.serviceNotices.clear() }

    /** Sends what came due since the last check and remembers it. Returns how many items were told. */
    internal suspend fun check(context: Context, nowMillis: Long, zone: ZoneId = ZoneId.systemDefault()): Int = checking.withLock {
        AppContainer.savedBike.loaded.first { it }
        val (on, items, fuelUps, marks) = coroutineScope {
            val on = async { AppContainer.settings.current().serviceReminders }
            val items = async { AppContainer.service.items.first() }
            val fuelUps = async { AppContainer.fuel.fuelUps.first() }
            val marks = async { AppContainer.serviceNotices.load() }
            Inputs(on.await(), items.await(), fuelUps.await(), marks.await())
        }
        val state = AppContainer.bike.state.value
        val bike = if (state.cluster == null && state.lastCluster == null) state.copy(lastCluster = AppContainer.savedBike.lastReading.value) else state
        val plan = planServiceNotices(reminderStatuses(bike, items, fuelUps, nowMillis, zone), marks, on)
        val posted = plan.notify.isNotEmpty() && post(context, plan.notify)
        AppContainer.serviceNotices.save(marksAfter(plan, marks, posted))
        if (posted) plan.notify.size else 0
    }

    private data class Inputs(
        val on: Boolean,
        val items: List<ServiceItem>,
        val fuelUps: List<FuelUp>,
        val marks: Map<Long, ServiceNoticeMark>,
    )

    private fun post(context: Context, due: List<ServiceStatus>): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            Log.i(TAG, "Service reminder not shown: notifications are off")
            return false
        }
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Service reminders", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "A notification when an item is due soon or overdue."
            },
        )
        val (title, text) = serviceReminderText(due)
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_safar)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setContentIntent(openService(context))
        return try {
            manager.notify(NOTIFICATION_ID, builder.build())
            true
        } catch (e: SecurityException) {
            Log.w(TAG, "Posting the service reminder for ${due.size} item(s) was refused", e)
            false
        }
    }

    private fun openService(context: Context): PendingIntent {
        val intent = MainActivity.openIntent(context, OpenTarget.SERVICE)
        return PendingIntent.getActivity(context, REQUEST_OPEN, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }
}

/** The service due check. Failures are logged and retried by WorkManager. */
class ServiceDueWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = try {
        val sent = ServiceReminders.check(applicationContext, System.currentTimeMillis())
        if (sent > 0) Log.i("ServiceReminders", "Sent a service reminder for $sent item(s)")
        Result.success()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.e("ServiceReminders", "Checking service items failed", e)
        Result.retry()
    }
}
