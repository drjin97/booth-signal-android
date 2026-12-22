package com.drjin.boothsignal

import android.net.Uri
import com.drjin.boothsignal.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException
import java.util.concurrent.TimeUnit

data class AppUpdateInfo(
    val latestVersionCode: Int,
    val latestVersionName: String?,
    val minimumVersionCode: Int?,
    val url: String
)

data class FeedPage(
    val events: List<BoothEvent>,
    val nextCursor: String?,
    val appUpdate: AppUpdateInfo? = null,
    val downloadHosts: Set<String> = emptySet()
)

data class BoothPageMetadata(val title: String?, val thumbnailUrl: String?)

class FeedException(message: String) : Exception(message)

class BoothFeedClient(
    private val baseUrl: String = BuildConfig.BACKEND_BASE_URL,
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build()
) {
    suspend fun fetch(after: String?, limit: Int = 100): FeedPage = withContext(Dispatchers.IO) {
        val base = Uri.parse(baseUrl)
        require(base.scheme.equals("https", true) && base.host != null) { "Backend must use HTTPS" }
        val endpoint = base.buildUpon().appendPath("api").appendPath("booth-signal")
            .appendPath("v1").appendPath("events").appendQueryParameter("limit", limit.coerceIn(1, 100).toString())
            .apply {
                if (!after.isNullOrBlank()) appendQueryParameter("after", after)
                if (BuildConfig.SOURCE_PAGE_ID.isNotBlank()) appendQueryParameter("sourcePageId", BuildConfig.SOURCE_PAGE_ID)
            }.build()
        val response = http.newCall(Request.Builder().url(endpoint.toString()).get().build()).execute()
        response.use {
            if (!it.isSuccessful) throw FeedException("Feed request failed (${it.code})")
            val root = JSONObject(it.body?.string() ?: throw FeedException("Empty feed response"))
            if (root.optInt("schemaVersion", -1) != 1) throw FeedException("Unsupported feed schema")
            val array = root.optJSONArray("events") ?: throw FeedException("Invalid feed events")
            val events = buildList {
                for (i in 0 until array.length()) {
                    val e = array.optJSONObject(i) ?: continue
                    parseEvent(e)?.let(::add)
                }
            }
            val cursor = if (root.isNull("nextCursor")) null else root.optString("nextCursor").takeIf { it.isNotBlank() }
            val hosts = root.optJSONArray("downloadHosts")
            val extraHosts = buildSet {
                if (hosts != null) for (index in 0 until minOf(32, hosts.length())) {
                    val host = hosts.optString(index).trim().lowercase()
                    if (BoothUrlValidator.isBoothSubdomain(host)) add(host)
                }
            }
            FeedPage(events, cursor, parseAppUpdate(root.optJSONObject("appUpdate")), extraHosts)
        }
    }

    private fun parseAppUpdate(raw: JSONObject?): AppUpdateInfo? {
        if (raw == null) return null
        val latest = raw.optInt("latestVersionCode", 0).takeIf { it > 0 } ?: return null
        val minimum = raw.optInt("minimumVersionCode", 0).takeIf { it > 0 }
        val url = raw.optString("url", "").trim()
        if (!isAllowedUpdateUrl(url)) return null
        return AppUpdateInfo(
            latestVersionCode = latest,
            latestVersionName = raw.optString("latestVersionName", "").trim().takeIf { it.isNotBlank() },
            minimumVersionCode = minimum,
            url = url
        )
    }

    private fun parseEvent(e: JSONObject): BoothEvent? {
        val id = e.optString("eventId", "")
        val boothId = e.optString("boothId", "")
        val sourcePageId = e.optString("sourcePageId", "legacy:$id")
        val title = e.optString("title", "")
        val displayTitle = e.optString("displayTitle", "").trim().takeIf { it.isNotBlank() }
        val thumbnailUrl = e.optString("thumbnailUrl", "").trim()
            .takeIf(::isAllowedThumbnail)
        val url = e.optString("productUrl", "")
        val detected = e.optString("detectedAt", "")
        if (!id.matches(Regex("sha256:[0-9a-f]{64}"))) return null
        if (!boothId.matches(Regex("[0-9]{1,32}"))) return null
        if (!sourcePageId.matches(Regex("[A-Za-z][A-Za-z0-9_-]{0,32}:[A-Za-z0-9][A-Za-z0-9._-]{0,95}"))) return null
        if (title.isBlank() || title.length > 240 || title.contains('<') || title.contains('>')) return null
        if (!BoothUrlValidator.isAllowed(url) || detected.offsetOrNull() == null) return null
        return BoothEvent(
            eventId = id, sourcePageId = sourcePageId, boothId = boothId, title = title,
            productUrl = url, detectedAt = detected, displayTitle = displayTitle,
            thumbnailUrl = thumbnailUrl
        )
    }

    /** Fetches only public BOOTH OpenGraph metadata, without forwarding cookies. */
    suspend fun fetchMetadata(productUrl: String): BoothPageMetadata? = withContext(Dispatchers.IO) {
        if (!BoothUrlValidator.isAllowed(productUrl)) return@withContext null
        val request = Request.Builder().url(productUrl)
            .header("Accept", "text/html")
            .header("User-Agent", "BoothSignal/1.0 (+https://booth.pm)")
            .get().build()
        runCatching {
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val html = response.body?.string().orEmpty()
                if (html.isBlank()) return@use null
                val title = metaContent(html, "og:title")
                    ?: metaContent(html, "twitter:title")
                val image = metaContent(html, "og:image")
                    ?: metaContent(html, "twitter:image")
                BoothPageMetadata(
                    title = title?.take(240)?.takeIf { it.isNotBlank() },
                    thumbnailUrl = image?.takeIf(::isAllowedThumbnail)
                )
            }
        }.getOrNull()
    }

    private fun metaContent(html: String, property: String): String? {
        val escaped = Regex.escape(property)
        val pattern = Regex(
            "<meta\\b[^>]*(?:property|name)\\s*=\\s*[\\\"']$escaped[\\\"'][^>]*content\\s*=\\s*[\\\"']([^\\\"']+)[\\\"'][^>]*>",
            RegexOption.IGNORE_CASE
        )
        val reverse = Regex(
            "<meta\\b[^>]*content\\s*=\\s*[\\\"']([^\\\"']+)[\\\"'][^>]*(?:property|name)\\s*=\\s*[\\\"']$escaped[\\\"'][^>]*>",
            RegexOption.IGNORE_CASE
        )
        return (pattern.find(html)?.groupValues?.getOrNull(1)
            ?: reverse.find(html)?.groupValues?.getOrNull(1))?.htmlDecode()?.trim()
    }
}

internal fun isAllowedThumbnail(raw: String): Boolean {
    val uri = runCatching { java.net.URI(raw) }.getOrNull() ?: return false
    if (!uri.scheme.equals("https", true) || uri.userInfo != null || uri.fragment != null) return false
    if (uri.port != -1 && uri.port != 443) return false
    val host = uri.host?.lowercase() ?: return false
    return host == "booth.pm" || host.endsWith(".booth.pm") || host == "booth.pximg.net" || host == "i.pximg.net"
}

internal fun isAllowedUpdateUrl(raw: String): Boolean {
    val uri = runCatching { java.net.URI(raw) }.getOrNull() ?: return false
    return uri.scheme.equals("https", true) && uri.userInfo == null && uri.fragment == null &&
        (uri.port == -1 || uri.port == 443) && !uri.host.isNullOrBlank()
}

private fun String.htmlDecode(): String = replace("&amp;", "&")
    .replace("&quot;", "\"").replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">")

private fun String.offsetOrNull(): OffsetDateTime? = try { OffsetDateTime.parse(this) } catch (_: DateTimeParseException) { null }
