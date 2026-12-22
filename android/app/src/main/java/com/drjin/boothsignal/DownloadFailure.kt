package com.drjin.boothsignal

import android.content.Context
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

class BoothDownloadHostException(val host: String?) : Exception("Unsupported BOOTH download host")

internal enum class FailureReason(val description: String) {
    HOST("허용되지 않은 다운로드 주소입니다."),
    LOGIN("BOOTH 로그인을 다시 확인해 주세요."),
    LINK("사용 가능한 파일 링크를 찾지 못했습니다."),
    TRANSFER("파일을 내려받지 못했습니다."),
    STORAGE("저장 폴더와 남은 공간을 확인해 주세요."),
    OTHER("다운로드에 실패했습니다. 다시 시도해 주세요.")
}

internal data class DownloadFailure(val reason: FailureReason, val time: Long, val host: String?) {
    fun detail(): String {
        val date = Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault())
            .format(DateTimeFormatter.ofPattern("MM/dd HH:mm"))
        return listOfNotNull(reason.description, host, date).joinToString(" · ")
    }

    companion object {
        fun from(error: Throwable): DownloadFailure {
            val reason = when (error) {
                is BoothDownloadHostException -> FailureReason.HOST
                is BoothAuthenticationException -> FailureReason.LOGIN
                is BoothLinkGoneException -> FailureReason.LINK
                else -> FailureReason.OTHER
            }
            val host = (error as? BoothDownloadHostException)?.host?.takeIf(BoothUrlValidator::isBoothSubdomain)
            return DownloadFailure(reason, System.currentTimeMillis(), host)
        }
    }
}

// 1.1.2 and earlier stored no reason. Only unresolved failures in the current
// feed qualify. Each new failure gets a reason before it becomes FAILED.
internal fun shouldRecover(failure: DownloadFailure?, hosts: Set<String>): Boolean =
    failure == null || (failure.reason == FailureReason.HOST && failure.host != null &&
        BoothUrlValidator.isDownloadHost(failure.host, hosts))

internal class DownloadFailures(private val context: Context) {
    private val prefs = context.getSharedPreferences("download-failures", Context.MODE_PRIVATE)

    fun read(id: String): DownloadFailure? {
        val reason = prefs.getString(id, null) ?: return null
        return DownloadFailure(
            FailureReason.entries.find { it.name == reason } ?: FailureReason.OTHER,
            prefs.getLong("$id.time", 0), prefs.getString("$id.host", null)
        )
    }

    suspend fun record(id: String, failure: DownloadFailure) {
        prefs.edit().putString(id, failure.reason.name).putLong("$id.time", failure.time)
            .putString("$id.host", failure.host).apply()
        BoothDatabase.get(context).events().setState(id, LocalState.FAILED.name)
        if (failure.reason == FailureReason.HOST || failure.reason == FailureReason.LOGIN) {
            NotificationHelper(context).notifyFailure(id, failure)
        }
    }

    suspend fun record(id: String, reason: FailureReason) =
        record(id, DownloadFailure(reason, System.currentTimeMillis(), null))
}
