package io.github.rudolfhk.audiosaver.update

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import io.github.rudolfhk.audiosaver.MainActivity
import io.github.rudolfhk.audiosaver.R

/** What "Install updates automatically" tells the user. Its own channel, quiet like the downloads. */
internal class UpdateNotifications(private val context: Context) {

    private val manager = NotificationManagerCompat.from(context)

    init {
        manager.createNotificationChannel(
            NotificationChannelCompat.Builder(CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_LOW)
                .setName(context.getString(R.string.update_channel))
                .setDescription(context.getString(R.string.update_channel_description))
                .build(),
        )
    }

    /** Android wants the user's OK: a tap opens its "Update Media Keep?" dialog. */
    fun ready(version: String, confirm: Intent) {
        // Opened from the notification, outside any task of ours.
        val dialog = Intent(confirm).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val tap = PendingIntent.getActivity(context, READY_ID, dialog, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        notify(
            READY_ID,
            base()
                .setContentTitle(context.getString(R.string.update_ready_title, version))
                .setContentText(context.getString(R.string.update_ready_text))
                .setContentIntent(tap)
                .build(),
        )
    }

    /** After an automatic update, once: what happened and where to turn it off. */
    fun updated(version: String) = notify(
        UPDATED_ID,
        base()
            .setContentTitle(context.getString(R.string.update_done_title, version))
            .setContentText(context.getString(R.string.update_done_text))
            .setContentIntent(openApp())
            .build(),
    )

    fun cancelReady() = manager.cancel(READY_ID)

    private fun base() = NotificationCompat.Builder(context, CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_notification)
        .setColor(ContextCompat.getColor(context, R.color.brand_orange))
        .setCategory(NotificationCompat.CATEGORY_STATUS)
        .setAutoCancel(true)

    private fun openApp(): PendingIntent = PendingIntent.getActivity(
        context,
        UPDATED_ID,
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    @SuppressLint("MissingPermission") // checked right here
    private fun notify(id: Int, notification: Notification) {
        // Without the permission the update card in the app still offers the update.
        val allowed = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (allowed) manager.notify(id, notification)
    }

    companion object {
        const val CHANNEL_ID = "updates"
        const val READY_ID = 0x5550
        const val UPDATED_ID = 0x5551
    }
}
