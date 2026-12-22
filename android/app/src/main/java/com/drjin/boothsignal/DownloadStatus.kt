package com.drjin.boothsignal

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager

fun downloadStatusDetail(context: Context, event: BoothEvent, settings: AppSettings): String? = when (event.state()) {
    LocalState.PENDING -> when {
        !settings.autoDownload -> "자동 저장이 꺼져 있습니다."
        !BoothSessionStore(context).hasSession() -> "BOOTH 로그인 세션을 확인하는 중입니다."
        else -> pendingConstraintMessage(context, settings)
    }
    LocalState.RETRY_WAIT -> "일시적인 오류로 재시도 대기 중입니다."
    LocalState.FAILED -> DownloadFailures(context).read(event.eventId)?.detail()
        ?: "다운로드에 실패했습니다. 상품 상세에서 다시 시도할 수 있습니다."
    LocalState.STOPPED -> "다운로드가 중지되었습니다."
    LocalState.NOT_FREE -> "BOOTH 페이지에서 무료 상품으로 확인되지 않았습니다."
    LocalState.SERVER_REMOVED -> "서버의 현재 무료·다운로드 가능 목록에서 제외되었습니다."
    LocalState.EXPIRED -> "이전 버전에서 만료 처리된 기록입니다. 서버 목록을 다시 확인합니다."
    LocalState.SKIPPED -> "자동 저장에서 건너뛴 상품입니다."
    else -> null
}

private fun pendingConstraintMessage(context: Context, settings: AppSettings): String {
    val reasons = buildList {
        val network = networkState(context)
        if (!network.hasInternet) {
            add(if (settings.downloadWifiOnly) "Wi-Fi 연결 대기" else "네트워크 연결 대기")
        } else if (settings.downloadWifiOnly && !network.isUnmetered) {
            add("Wi-Fi 연결 대기")
        }
        if (settings.chargingOnly && !isCharging(context)) add("충전 연결 대기")
    }
    return reasons.takeIf { it.isNotEmpty() }?.joinToString(" · ")
        ?: "자동 저장 큐에서 처리 대기 중입니다."
}

private data class NetworkState(val hasInternet: Boolean, val isUnmetered: Boolean)

private fun networkState(context: Context): NetworkState {
    val manager = context.getSystemService(ConnectivityManager::class.java)
        ?: return NetworkState(false, false)
    val capabilities = manager.activeNetwork?.let(manager::getNetworkCapabilities)
        ?: return NetworkState(false, false)
    return NetworkState(
        hasInternet = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET),
        isUnmetered = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    )
}

private fun isCharging(context: Context): Boolean =
    context.getSystemService(BatteryManager::class.java)?.isCharging == true
