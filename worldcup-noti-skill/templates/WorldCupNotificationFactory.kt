package __PKG__.worldcup

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import __PKG__.R
import __ENTRY_ACTIVITY_FQCN__

/** Builds + posts a World Cup reminder via NotificationManagerCompat. One dedicated channel. */
class WorldCupNotificationFactory(private val context: Context) {

    private val manager = NotificationManagerCompat.from(context)

    fun areNotificationsAllowed(): Boolean = manager.areNotificationsEnabled()

    // Caller (worker) already gated on areNotificationsAllowed(); lint can't see that.
    @SuppressLint("MissingPermission")
    fun show(windowIndex: Int, message: WorldCupMessage) {
        if (!areNotificationsAllowed()) return
        ensureChannel()

        // Tap = "just open app": launch the entry activity. notiId rides along for click tracking.
        val intent = Intent(context, __ENTRY_ACTIVITY_SIMPLE__::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra(EXTRA_FROM_WORLDCUP, true)
            putExtra(EXTRA_NOTI_ID, message.id)
        }
        // Request code in the notification-id namespace so these PendingIntents don't collide with
        // other components targeting the same entry activity (e.g. a library's FCM notification).
        val pendingIntent = PendingIntent.getActivity(
            context, NOTIFICATION_ID_BASE + windowIndex, intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(__NOTI_ICON__)
            .setContentTitle(message.title)
            .setContentText(message.body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message.body))
            .setPriority(NotificationCompat.PRIORITY_HIGH) // heads-up on pre-O
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        // Per-window id -> windows don't overwrite each other.
        manager.notify(NOTIFICATION_ID_BASE + windowIndex, notification)
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.worldcup_channel_name),
            NotificationManager.IMPORTANCE_HIGH
        )
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(channel)
    }

    companion object {
        const val CHANNEL_ID = "wc"
        const val EXTRA_FROM_WORLDCUP = "wc_from_worldcup"
        const val EXTRA_NOTI_ID = "wc_noti_id"
        private const val NOTIFICATION_ID_BASE = 7100
    }
}
