package com.drjin.boothsignal

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat

class NotificationHelper(private val context: Context) {
    companion object { private const val CHANNEL = "booth-events" }
    fun ensureChannel() {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "BOOTH events", NotificationManager.IMPORTANCE_DEFAULT))
    }
    fun notifyNew(events: List<BoothEvent>) {
        if (events.isEmpty() || android.os.Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        ensureChannel()
        events.take(3).forEach { event ->
            val intent = Intent(context, MainActivity::class.java).putExtra(MainActivity.EVENT_ID_EXTRA, event.eventId)
            val pending = PendingIntent.getActivity(context, event.eventId.hashCode(), intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            NotificationManagerCompat.from(context).notify(event.eventId.hashCode(), NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle("New BOOTH signal")
                .setContentText(event.productName()).setAutoCancel(true).setContentIntent(pending).build())
        }
    }
}
