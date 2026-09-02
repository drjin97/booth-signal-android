package com.drjin.boothsignal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PrivacyBoundaryTest {
    @Test fun feedRequestHasNoCookieHeaderAndCookieLogsAreRedacted() {
        assertTrue(BoothNetworkPolicy.feedHeaders().keys.none { it.equals("Cookie", true) })
        assertEquals("[REDACTED]", BoothNetworkPolicy.redactCookie("sid=secret"))
        assertNull(BoothNetworkPolicy.cookieForDownload("https://evil.example/file", "sid=secret"))
        assertEquals("sid=secret", BoothNetworkPolicy.cookieForDownload("https://downloads.booth.pm/file", "sid=secret"))
    }

    @Test fun downloadStateTransitionsAreBounded() {
        assertEquals(LocalState.DOWNLOADING, DownloadStateMachine.next(LocalState.PENDING, DownloadAction.ENQUEUE))
        assertEquals(LocalState.COMPLETED, DownloadStateMachine.next(LocalState.DOWNLOADING, DownloadAction.COMPLETE))
        assertEquals(LocalState.FAILED, DownloadStateMachine.next(LocalState.DOWNLOADING, DownloadAction.FAIL))
        assertEquals(LocalState.STOPPED, DownloadStateMachine.next(LocalState.DOWNLOADING, DownloadAction.STOP))
        assertEquals(LocalState.PENDING, DownloadStateMachine.next(LocalState.FAILED, DownloadAction.RETRY))
        assertEquals(LocalState.COMPLETED, DownloadStateMachine.next(LocalState.COMPLETED, DownloadAction.STOP))
        assertEquals(LocalState.DOWNLOADING, DownloadStateMachine.next(LocalState.RETRY_WAIT, DownloadAction.ENQUEUE))
        assertEquals(LocalState.STOPPED, DownloadStateMachine.next(LocalState.RETRY_WAIT, DownloadAction.STOP))
    }

    @Test fun transientFailuresUseThreeAttemptsThenRepeatAfterTenMinutes() {
        assertEquals(RetryStep(1, 5, false), BoothRetryPolicy.afterFailure(0))
        assertEquals(RetryStep(2, 5, false), BoothRetryPolicy.afterFailure(1))
        assertEquals(RetryStep(0, 600, true), BoothRetryPolicy.afterFailure(2))
    }

    @Test fun signalStateDoesNotApplyAClientSideLifetime() {
        val event = BoothEvent(
            eventId = "sha256:" + "a".repeat(64), sourcePageId = "dcinside-post:1",
            boothId = "123", title = "free", productUrl = "https://booth.pm/ko/items/123",
            detectedAt = "2026-08-22T00:00:00+00:00"
        )
        assertEquals(LocalState.PENDING, event.state())
    }

    @Test fun dateSuffixIsNotMistakenForAFileExtension() {
        assertEquals("8.24 오늘의 무료-8751909.zip", SafStorage.fileName("8.24 오늘의 무료-8751909", "application/zip"))
        assertEquals("already.zip", SafStorage.fileName("already.zip", "application/zip"))
    }

    @Test fun productNameRemovesOnlyTheBoothSiteSuffix() {
        val event = BoothEvent(
            eventId = "sha256:" + "b".repeat(64), sourcePageId = "dcinside-post:2",
            boothId = "8751909", title = "8.24 오늘의 무료",
            productUrl = "https://booth.pm/ko/items/8751909", detectedAt = "2026-08-24T00:00:00+09:00",
            displayTitle = "무료 여우 네온 - 상점 이름 - BOOTH"
        )
        assertEquals("무료 여우 네온 - 상점 이름", event.productName())
    }

    @Test fun productDirectoryCombinesSafeProductNameAndBoothId() {
        val event = BoothEvent(
            eventId = "folder", boothId = "8751909", title = "상품 / 이름 - BOOTH",
            productUrl = "https://booth.pm/ko/items/8751909", detectedAt = "2026-09-02T00:00:00+09:00"
        )
        assertEquals("상품 _ 이름-8751909", SafStorage.productDirectoryName(event))
    }
}
