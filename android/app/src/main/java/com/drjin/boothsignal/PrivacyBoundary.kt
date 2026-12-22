package com.drjin.boothsignal

/** Keeps session headers scoped to BOOTH downloads and out of feed requests. */
object BoothNetworkPolicy {
    fun cookieForDownload(url: String, cookie: String): String? =
        cookie.takeIf {
            it.isNotBlank() && BoothUrlValidator.httpsHost(url) in setOf("booth.pm", "downloads.booth.pm")
        }

    fun feedHeaders(): Map<String, String> = emptyMap()
    fun redactCookie(cookie: String?): String = if (cookie.isNullOrBlank()) "<none>" else "[REDACTED]"
}

enum class DownloadAction { ENQUEUE, COMPLETE, FAIL, STOP, RETRY }

/** Pure state transition table used by UI/worker tests; persistence remains in Room. */
object DownloadStateMachine {
    fun next(current: LocalState, action: DownloadAction): LocalState = when (action) {
        DownloadAction.ENQUEUE -> if (current == LocalState.PENDING || current == LocalState.RETRY_WAIT) LocalState.DOWNLOADING else current
        DownloadAction.COMPLETE -> if (current == LocalState.DOWNLOADING) LocalState.COMPLETED else current
        DownloadAction.FAIL -> if (current == LocalState.DOWNLOADING || current == LocalState.PENDING || current == LocalState.RETRY_WAIT) LocalState.FAILED else current
        DownloadAction.STOP -> if (current == LocalState.DOWNLOADING || current == LocalState.PENDING || current == LocalState.RETRY_WAIT) LocalState.STOPPED else current
        DownloadAction.RETRY -> if (current == LocalState.FAILED || current == LocalState.STOPPED || current == LocalState.RETRY_WAIT) LocalState.PENDING else current
    }
}
