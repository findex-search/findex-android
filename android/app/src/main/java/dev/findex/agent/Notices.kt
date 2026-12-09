package dev.findex.agent

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat

/**
 * Notifications about background syncs that failed. They have a channel of their own
 * ("Background sync errors"), so they can be muted or turned off in Android's settings without
 * touching the "Sync" progress notification.
 */
object Notices {
    private const val CHANNEL = "sync-errors"
    private const val ID = 2

    /** Shows (or replaces) the error notification; tapping it opens the app. */
    fun error(context: Context, text: String) {
        val nm = NotificationManagerCompat.from(context)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Background sync errors", NotificationManager.IMPORTANCE_DEFAULT),
        )
        // Without the notification permission (or with the channel off) there is nothing to show.
        if (!nm.areNotificationsEnabled()) return
        val open = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle("findex background sync failed")
            .setContentText(text.lineSequence().first())
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .build()
        try {
            nm.notify(ID, n)
        } catch (_: SecurityException) {
            // The permission was taken away between the check and here.
        }
    }

    /** Removes the error notification: a background sync worked again. */
    fun clearError(context: Context) = NotificationManagerCompat.from(context).cancel(ID)
}
