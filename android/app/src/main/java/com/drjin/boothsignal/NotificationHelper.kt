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
    companion object {
        private const val CHANNEL = "booth-events"

        internal fun stableNotificationId(sourcePageId: String): Int {
            var hash = 0x811c9dc5.toInt()
            sourcePageId.toByteArray(Charsets.UTF_8).forEach { byte ->
                hash = (hash xor (byte.toInt() and 0xff)) * 16777619
            }
            return hash and 0x7fffffff
        }
    }
    fun ensureChannel() {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "BOOTH events", NotificationManager.IMPORTANCE_DEFAULT))
    }
    fun notifyNew(events: List<BoothEvent>) {
        if (events.isEmpty() || android.os.Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        ensureChannel()
        events.groupBy { it.sourcePageId.ifBlank { "event:${it.eventId}" } }.forEach { (sourcePageId, grouped) ->
            val first = grouped.first()
            val intent = Intent(context, MainActivity::class.java).putExtra(MainActivity.EVENT_ID_EXTRA, first.eventId)
            val notificationId = stableNotificationId(sourcePageId)
            val pending = PendingIntent.getActivity(context, notificationId, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val inbox = NotificationCompat.InboxStyle()
                .setSummaryText("${grouped.size}개 상품")
            grouped.take(8).forEach { inbox.addLine(it.productName()) }
            val postNumber = sourcePageId.substringAfter("dcinside-post:", "")
            val title = if (postNumber.isNotBlank()) "디시글 #$postNumber" else "BOOTH 무료 상품"
            NotificationManagerCompat.from(context).notify(notificationId, NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(title)
                .setContentText("${grouped.size}개 상품이 도착했습니다")
                .setStyle(inbox)
                .setNumber(grouped.size)
                .setAutoCancel(true).setContentIntent(pending).build())
        }
    }

}
