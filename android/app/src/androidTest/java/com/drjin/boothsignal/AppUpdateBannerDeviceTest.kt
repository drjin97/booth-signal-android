package com.drjin.boothsignal

import android.content.Context
import android.util.Log
import java.io.File
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AppUpdateBannerDeviceTest {
    @Test
    fun installedLowerVersionShowsRequiredUpdateBanner() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val settings = SettingsStore(context)
        val session = BoothSessionStore(context)
        val previous = settings.read()
        val previousCookies = session.cookies()
        val installedCode = context.packageManager
            .getPackageInfo(context.packageName, 0).longVersionCode.toInt()
        val feedMode = InstrumentationRegistry.getArguments().getString("appUpdateFeed")
            .orEmpty().ifBlank { "fake" }
        val serverUpdate = when (feedMode) {
            "public" -> runBlocking { BoothFeedClient().fetch(after = null, limit = 1).appUpdate }
            "fake" -> AppUpdateInfo(
                latestVersionCode = installedCode + 1,
                latestVersionName = "test",
                minimumVersionCode = installedCode + 1,
                url = "https://github.com/drjin97/booth-signal-android/releases/download/v1.1.0/booth-signal-1.1.0.apk"
            )
            else -> error("Unsupported appUpdateFeed=$feedMode; use public or fake")
        }
        assertTrue(
            "The $feedMode update feed did not advertise an update",
            serverUpdate != null
        )
        assertTrue(
            "The $feedMode update feed did not require an update for the installed client",
            serverUpdate?.minimumVersionCode?.let { it > installedCode } == true
        )
        val scenario = try {
            // InitialSetup only needs non-empty local values for this UI check;
            // no real account or storage permission is created by the test.
            settings.setSaveLocation("content://booth-signal/device-test")
            settings.setAutoDownload(false)
            settings.setPeriodic(false)
            settings.setAppUpdate(requireNotNull(serverUpdate))
            session.saveCookies("device-test-session")
            ActivityScenario.launch(MainActivity::class.java)
        } catch (throwable: Throwable) {
            restore(context, settings, session, previous, previousCookies)
            throw throwable
        }

        try {
            // A battery dialog may be present on a new device.  It is unrelated
            // to the update banner and is optional, so dismiss it when shown.
            val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
            device.findObject(By.text("나중에"))?.click()
            val visible = device.wait(Until.hasObject(By.text("앱 업데이트가 필요합니다")), 10_000)
            if (!visible) {
                val screenshot = File(context.cacheDir, "update-banner-failure.png")
                val hierarchy = File(context.cacheDir, "update-banner-failure.xml")
                device.takeScreenshot(screenshot)
                device.dumpWindowHierarchy(hierarchy)
                Log.e("AppUpdateBannerTest", "screenshot=${screenshot.absolutePath} hierarchy=${hierarchy.absolutePath}")
            }
            assertTrue("Required update banner was not visible", visible)
        } finally {
            scenario.close()
            restore(context, settings, session, previous, previousCookies)
        }
    }

    private fun restore(
        context: Context,
        settings: SettingsStore,
        session: BoothSessionStore,
        previous: AppSettings,
        previousCookies: String?
    ) {
        settings.setSaveLocation(previous.saveLocation)
        settings.setAutoDownload(previous.autoDownload)
        settings.setPeriodic(previous.periodicRefresh)
        settings.setAppUpdate(previous.appUpdate)
        if (previousCookies == null) session.clear() else session.saveCookies(previousCookies)
        RefreshWorker.schedule(context, settings.read())
    }
}
