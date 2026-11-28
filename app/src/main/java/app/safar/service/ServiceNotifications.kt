package app.safar.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import app.safar.R

/** The "Connection to your bike" channel and the ongoing notification of [SafarService]. */
object ServiceNotifications {
    const val CHANNEL_ID = "bike_link"
    const val NOTIFICATION_ID = 1001

    /** "Couldn't find your bike": left behind when the service stops because reconnects gave up. */
    private const val LOST_ID = 1003
    private const val CHANNEL_NAME = "Connection to your bike"
    private const val REQUEST_OPEN = 1
    private const val REQUEST_DISCONNECT = 2

    fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(CHANNEL_ID, CHANNEL_NAME, NotificationManager.IMPORTANCE_LOW).apply {
            description = "A quiet note while Safar stays connected to your bike."
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    fun build(context: Context, content: NotificationContent): Notification {
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_safar)
            .setContentTitle(content.title)
            .setContentText(content.text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(content.text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        openAppIntent(context)?.let(builder::setContentIntent)
        if (content.canDisconnect) builder.addAction(0, "Disconnect", disconnectIntent(context))
        return builder.build()
    }

    /** Updates the shown notification. Skipped without POST_NOTIFICATIONS (API 33+): nothing is visible anyway. */
    fun update(context: Context, notification: Notification) = notify(context, NOTIFICATION_ID, notification)

    private fun notify(context: Context, id: Int, notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        try {
            context.getSystemService(NotificationManager::class.java)?.notify(id, notification)
        } catch (e: SecurityException) {
            Log.w(TAG, "Updating the bike link notification was refused", e)
        }
    }

    /** A dismissible note in place of the ongoing one, which goes away with the service. Tapping opens the app. */
    fun showLost(context: Context, content: NotificationContent) {
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_safar)
            .setContentTitle(content.title)
            .setContentText(content.text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(content.text))
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
        openAppIntent(context)?.let(builder::setContentIntent)
        notify(context, LOST_ID, builder.build())
    }

    fun cancelLost(context: Context) {
        context.getSystemService(NotificationManager::class.java)?.cancel(LOST_ID)
    }

    private fun openAppIntent(context: Context): PendingIntent? {
        val launch = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return null
        return PendingIntent.getActivity(
            context,
            REQUEST_OPEN,
            launch,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    private fun disconnectIntent(context: Context): PendingIntent = PendingIntent.getService(
        context,
        REQUEST_DISCONNECT,
        Intent(context, SafarService::class.java).setAction(SafarService.ACTION_DISCONNECT),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}
