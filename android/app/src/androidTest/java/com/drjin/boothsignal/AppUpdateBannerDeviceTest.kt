package com.drjin.boothsignal

import androidx.activity.ComponentActivity
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test

class AppUpdateBannerDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun installedLowerVersionShowsRequiredUpdateBanner() {
        val feedMode = InstrumentationRegistry.getArguments().getString("appUpdateFeed") ?: "fake"
        val update = when (feedMode) {
            "public" -> requireNotNull(runBlocking { BoothFeedClient().fetch(null, 1).appUpdate })
            "fake" -> fakeUpdate(BuildConfig.VERSION_CODE + 1)
            else -> error("Unsupported appUpdateFeed=$feedMode")
        }
        check(update.latestVersionCode > BuildConfig.VERSION_CODE) { "Expected a newer version" }
        val required = (update.minimumVersionCode ?: 0) > BuildConfig.VERSION_CODE
        check(feedMode == "public" || required)
        showFeed(update)
        compose.onNodeWithText(if (required) "앱 업데이트가 필요합니다" else "새 앱 버전이 있습니다")
            .assertIsDisplayed()
        compose.onNodeWithText("업데이트").assertIsDisplayed()
    }

    @Test fun optionalUpdateShowsBanner() {
        showFeed(fakeUpdate(BuildConfig.VERSION_CODE))
        compose.onNodeWithText("새 앱 버전이 있습니다").assertIsDisplayed()
    }

    @Test fun currentVersionHidesBanner() {
        showFeed(fakeUpdate(BuildConfig.VERSION_CODE).copy(latestVersionCode = BuildConfig.VERSION_CODE))
        compose.onNodeWithText("업데이트").assertDoesNotExist()
    }

    private fun fakeUpdate(minimum: Int) = AppUpdateInfo(
        latestVersionCode = BuildConfig.VERSION_CODE + 1,
        latestVersionName = "test",
        minimumVersionCode = minimum,
        url = "https://github.com/drjin97/booth-signal-android/releases"
    )

    // Render the actual feed without an account, storage changes or a competing live refresh.
    private fun showFeed(update: AppUpdateInfo) {
        val activity = compose.activity
        compose.setContent {
            BoothSignalTheme {
                FeedScreen(
                    events = emptyList(), settings = AppSettings(appUpdate = update),
                    context = activity, refreshing = false, error = null,
                    onRefresh = {}, onOpen = {}, onSkip = {},
                    modifier = Modifier, activity = activity
                )
            }
        }
    }
}
