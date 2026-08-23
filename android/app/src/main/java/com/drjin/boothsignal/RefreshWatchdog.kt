package com.drjin.boothsignal

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import java.util.concurrent.TimeUnit

/** A ten-minute fallback wake-up in addition to WorkManager's 15-minute periodic work. */
class RefreshWatchdog : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!SettingsStore(context).read().periodicRefresh) return
        RefreshWorker.enqueueNow(context)
        schedule(context)
    }

    companion object {
        private const val REQUEST_CODE = 3640
        private val INTERVAL_MS = TimeUnit.MINUTES.toMillis(10)

        fun schedule(context: Context) {
            val alarm = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            alarm.setAndAllowWhileIdle(
                AlarmManager.ELAPSED_REALTIME_WAKEUP,
                SystemClock.elapsedRealtime() + INTERVAL_MS,
                pendingIntent(context)
            )
        }

        fun cancel(context: Context) {
            (context.getSystemService(Context.ALARM_SERVICE) as AlarmManager).cancel(pendingIntent(context))
        }

        private fun pendingIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
            context,
            REQUEST_CODE,
            Intent(context, RefreshWatchdog::class.java).setAction("com.drjin.boothsignal.REFRESH_WATCHDOG"),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
