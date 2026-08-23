package com.drjin.boothsignal

/**
 * Conservative client-side price check.  A signal is only downloadable when
 * the freshly fetched page contains an explicit zero/free marker.  Absence of
 * a marker is treated as NOT_FREE; the detector never infers free from a
 * missing price or from a zero shipping amount.
 */
object BoothFreeItemDetector {
    private val structuredZero = Regex(
        "(?:\\\"(?:price|amount|unit_price|itemPrice)\\\"|(?:price|amount|unit_price|itemPrice))\\s*[:=]\\s*\\\"?0(?:[.]0+)?\\\"?\\b",
        RegexOption.IGNORE_CASE
    )
    private val visibleFree = Regex("(?:^|[^A-Za-z0-9])(?:무료|free|0\\s*円|¥\\s*0|￥\\s*0)(?:[^A-Za-z0-9]|$)", RegexOption.IGNORE_CASE)
    private val shippingZero = Regex("(?:shipping|delivery|送料|배송)\\s*[^<]{0,24}0\\s*(?:円|원|yen)", RegexOption.IGNORE_CASE)

    fun isFree(html: String): Boolean {
        if (html.isBlank()) return false
        if (structuredZero.containsMatchIn(html)) return true
        return visibleFree.findAll(html).any { match ->
            val start = (match.range.first - 80).coerceAtLeast(0)
            val end = (match.range.last + 81).coerceAtMost(html.length)
            !shippingZero.containsMatchIn(html.substring(start, end))
        }
    }
}
