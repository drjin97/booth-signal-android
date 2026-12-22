package com.drjin.boothsignal

import java.net.URI

/** Validates the only URLs the app is allowed to hand to another application. */
object BoothUrlValidator {
    private val numberedCdn = Regex("""(?:cdn-)?s[0-9]+\.booth\.pm""")
    private val boothSubdomain = Regex("""(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)+booth\.pm""")

    fun isAllowed(raw: String): Boolean = httpsHost(raw) == "booth.pm"

    internal fun httpsHost(raw: String): String? {
        val uri = runCatching { URI(raw) }.getOrNull() ?: return null
        if (!uri.scheme.equals("https", true) || uri.userInfo != null || uri.fragment != null) return null
        if (uri.port != -1 && uri.port != 443) return null
        return uri.host?.lowercase()
    }

    internal fun isBoothSubdomain(host: String) = host.length <= 253 && boothSubdomain.matches(host)

    internal fun isDownloadHost(host: String, extraHosts: Set<String>): Boolean =
        host == "booth.pm" || host == "downloads.booth.pm" || numberedCdn.matches(host) ||
            (host in extraHosts && isBoothSubdomain(host))

    fun isAllowedDownload(raw: String, extraHosts: Set<String> = emptySet()): Boolean {
        val host = httpsHost(raw) ?: return false
        return isDownloadHost(host, extraHosts)
    }
}
