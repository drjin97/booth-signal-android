package com.drjin.boothsignal

import android.app.NotificationManager
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class UpdateNotificationDeviceTest {
    @Test fun updateAppearsInNotificationShadeOncePerVersion() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        // The runner can stop the process before an asynchronous restore reaches
        // disk. Never write a simulated version to the user's notification history.
        val context = object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this

            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                app.getSharedPreferences("update-notification-test-$name", mode)
        }
        val manager = context.getSystemService(NotificationManager::class.java)
        assumeTrue("Requires notification permission on the test emulator", manager.areNotificationsEnabled())
        val settings = SettingsStore(context)
        val notices = context.getSharedPreferences("status-notifications", Context.MODE_PRIVATE)
        notices.edit().clear().apply()
        val update = AppUpdateInfo(
            BuildConfig.VERSION_CODE + 1, "test", BuildConfig.VERSION_CODE,
            "https://github.com/drjin97/booth-signal-android/releases"
        )
        val helper = NotificationHelper(context)
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        try {
            settings.setNotifications(true)
            helper.notifyUpdate(update)
            device.openNotification()
            assertTrue(device.wait(Until.hasObject(By.textContains("BOOTH Signal test")), 5_000))
            val posted = manager.activeNotifications.single { it.id == -1 }
            assertTrue(posted.notification.contentIntent != null)
            manager.cancel(posted.id)
            helper.notifyUpdate(update)
            SystemClock.sleep(500)
            assertTrue(manager.activeNotifications.none { it.id == posted.id })
        } finally {
            device.pressBack()
            manager.cancel(-1)
            notices.edit().clear().commit()
            context.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().clear().commit()
        }
    }
}
