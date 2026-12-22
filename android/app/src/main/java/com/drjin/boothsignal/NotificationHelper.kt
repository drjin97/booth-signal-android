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
        private const val STATUS_CHANNEL = "booth-status"
        private const val UPDATE_ID = -1
        private const val FAILURE_ID = -2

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
        manager.createNotificationChannel(NotificationChannel(STATUS_CHANNEL, "업데이트 및 다운로드 오류", NotificationManager.IMPORTANCE_DEFAULT))
    }

    private val notices = context.getSharedPreferences("status-notifications", Context.MODE_PRIVATE)

    fun notifyUpdate(update: AppUpdateInfo?) = synchronized(Companion) {
        if (update == null || update.latestVersionCode <= BuildConfig.VERSION_CODE) {
            NotificationManagerCompat.from(context).cancel(UPDATE_ID)
            return@synchronized
        }
        if (update.latestVersionCode <= notices.getInt("lastVersion", 0)) return@synchronized
        val title = if ((update.minimumVersionCode ?: 0) > BuildConfig.VERSION_CODE) {
            "앱 업데이트가 필요합니다"
        } else "새 앱 버전이 있습니다"
        val name = update.latestVersionName ?: update.latestVersionCode.toString()
        if (postStatus(UPDATE_ID, title, "BOOTH Signal $name 업데이트를 확인하세요.")) {
            notices.edit().putInt("lastVersion", update.latestVersionCode).apply()
        }
    }

    internal fun notifyFailure(eventId: String, failure: DownloadFailure) = synchronized(Companion) {
        val key = failure.reason.name + "." + failure.host.orEmpty()
        val last = notices.getLong(key, 0)
        if (failure.time - last in 0 until 24 * 60 * 60 * 1000L) return@synchronized
        if (postStatus(FAILURE_ID, "BOOTH 다운로드 실패", failure.detail(), eventId)) {
            notices.edit().putLong(key, failure.time).apply()
        }
    }

    private fun postStatus(id: Int, title: String, text: String, eventId: String? = null): Boolean {
        if (!SettingsStore(context).read().notifications) return false
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return false
        ensureChannel()
        val manager = context.getSystemService(NotificationManager::class.java)
        if (!manager.areNotificationsEnabled() ||
            manager.getNotificationChannel(STATUS_CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE
        ) return false
        val intent = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
        if (eventId != null) intent.putExtra(MainActivity.EVENT_ID_EXTRA, eventId)
        val pending = PendingIntent.getActivity(context, id, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(context, STATUS_CHANNEL)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title).setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true).setContentIntent(pending).build()
        return runCatching { manager.notify(id, notification) }.isSuccess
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
