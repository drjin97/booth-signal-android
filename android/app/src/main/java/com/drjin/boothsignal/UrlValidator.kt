package com.drjin.boothsignal

import java.net.URI

/** Validates the only URLs the app is allowed to hand to another application. */
object BoothUrlValidator {
    fun isAllowed(raw: String): Boolean {
        val uri = runCatching { URI(raw) }.getOrNull() ?: return false
        if (!uri.scheme.equals("https", ignoreCase = true)) return false
        if (!uri.host.equals("booth.pm", ignoreCase = true)) return false
        if (uri.userInfo != null || uri.fragment != null) return false
        // URI.port == -1 means the scheme's default port. Explicit 443 is fine too.
        return uri.port == -1 || uri.port == 443
    }

    /** Login may redirect through BOOTH and pixiv's exact account hosts. */
    fun isAllowedLoginUrl(raw: String): Boolean {
        val uri = runCatching { URI(raw) }.getOrNull() ?: return false
        if (!uri.scheme.equals("https", true) || uri.userInfo != null || uri.fragment != null) return false
        if (uri.port != -1 && uri.port != 443) return false
        return when (uri.host?.lowercase()) {
            "booth.pm", "accounts.booth.pm", "accounts.pixiv.net", "oauth.secure.pixiv.net" -> true
            else -> false
        }
    }

    /** DownloadManager may receive only BOOTH-owned HTTPS URLs. */
    fun isAllowedDownload(raw: String): Boolean {
        val uri = runCatching { URI(raw) }.getOrNull() ?: return false
        if (!uri.scheme.equals("https", true) || uri.userInfo != null || uri.fragment != null) return false
        if (uri.port != -1 && uri.port != 443) return false
        val host = uri.host?.lowercase() ?: return false
        return host == "booth.pm" || host == "downloads.booth.pm" ||
            Regex("s[0-9]+\\.booth\\.pm").matches(host)
    }
}
