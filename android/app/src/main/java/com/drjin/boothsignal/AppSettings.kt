package com.drjin.boothsignal

import android.content.Context

data class AppSettings(
    val notifications: Boolean = false,
    val periodicRefresh: Boolean = true,
    val wifiOnly: Boolean = true,
    val allowedBoothIds: Set<String> = emptySet(),
    val cursor: String? = null,
    val autoDownload: Boolean = false,
    val downloadWifiOnly: Boolean = true,
    val chargingOnly: Boolean = false,
    val saveLocation: String? = null,
    val appUpdate: AppUpdateInfo? = null
)

class SettingsStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)
    fun read(): AppSettings {
        val scope = prefs.getString("cursorScope", null)
        return AppSettings(
        notifications = prefs.getBoolean("notifications", false),
        periodicRefresh = prefs.getBoolean("periodic", true),
        wifiOnly = prefs.getBoolean("wifiOnly", true),
        allowedBoothIds = prefs.getStringSet("allowedIds", emptySet()).orEmpty(),
        cursor = prefs.getString("cursor", null).takeIf { scope == BuildConfig.SOURCE_PAGE_ID },
        autoDownload = prefs.getBoolean("autoDownload", false),
        downloadWifiOnly = prefs.getBoolean("downloadWifiOnly", true),
        chargingOnly = prefs.getBoolean("chargingOnly", false),
        saveLocation = prefs.getString("saveLocation", null),
        appUpdate = readUpdate()
        )
    }
    fun setNotifications(value: Boolean) = prefs.edit().putBoolean("notifications", value).apply()
    fun setPeriodic(value: Boolean) = prefs.edit().putBoolean("periodic", value).apply()
    fun setWifiOnly(value: Boolean) = prefs.edit().putBoolean("wifiOnly", value).apply()
    fun setAllowedBoothIds(value: Set<String>) = prefs.edit().putStringSet("allowedIds", value).apply()
    fun setCursor(value: String?) = prefs.edit().apply {
        if (value == null) remove("cursor") else putString("cursor", value)
        putString("cursorScope", BuildConfig.SOURCE_PAGE_ID)
        putBoolean("feedInitialized", true)
    }.apply()
    fun needsFeedBaseline(): Boolean =
        !prefs.getBoolean("feedInitialized", false) ||
            prefs.getString("cursorScope", null) != BuildConfig.SOURCE_PAGE_ID
    fun setAutoDownload(value: Boolean) = prefs.edit().putBoolean("autoDownload", value).apply()
    fun setDownloadWifiOnly(value: Boolean) = prefs.edit().putBoolean("downloadWifiOnly", value).apply()
    fun setChargingOnly(value: Boolean) = prefs.edit().putBoolean("chargingOnly", value).apply()
    fun downloadHosts(): Set<String> = prefs.getStringSet("downloadHosts", emptySet()).orEmpty()
    fun setDownloadHosts(hosts: Set<String>) = prefs.edit().putStringSet("downloadHosts", hosts).apply()
    fun setSaveLocation(value: String?) = prefs.edit().apply { if (value == null) remove("saveLocation") else putString("saveLocation", value) }.apply()

    fun setAppUpdate(value: AppUpdateInfo?) = prefs.edit().apply {
        if (value == null) {
            remove("updateLatestCode").remove("updateLatestName").remove("updateMinimumCode").remove("updateUrl")
        } else {
            putInt("updateLatestCode", value.latestVersionCode)
            putString("updateLatestName", value.latestVersionName)
            if (value.minimumVersionCode == null) remove("updateMinimumCode") else putInt("updateMinimumCode", value.minimumVersionCode)
            putString("updateUrl", value.url)
        }
    }.apply()

    private fun readUpdate(): AppUpdateInfo? {
        val latest = prefs.getInt("updateLatestCode", 0).takeIf { it > 0 } ?: return null
        val url = prefs.getString("updateUrl", null)?.takeIf(::isAllowedUpdateUrl) ?: return null
        return AppUpdateInfo(
            latestVersionCode = latest,
            latestVersionName = prefs.getString("updateLatestName", null),
            minimumVersionCode = prefs.getInt("updateMinimumCode", 0).takeIf { it > 0 },
            url = url
        )
    }
}

object InitialSetup {
    fun isComplete(context: Context): Boolean {
        val settings = SettingsStore(context).read()
        return !settings.saveLocation.isNullOrBlank() &&
            BoothSessionStore(context).hasSession()
    }
}
