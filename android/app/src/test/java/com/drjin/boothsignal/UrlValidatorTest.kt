package com.drjin.boothsignal

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UrlValidatorTest {
    @Test fun acceptsDefaultAndExplicitHttpsPort() {
        assertTrue(BoothUrlValidator.isAllowed("https://booth.pm/ko/items/123"))
        assertTrue(BoothUrlValidator.isAllowed("https://booth.pm:443/ko/items/123"))
    }

    @Test fun rejectsHostConfusionAndUnsafeParts() {
        listOf(
            "https://shop.booth.pm/items/123",
            "https://booth.pm.evil.example/items/123",
            "https://user:pass@booth.pm/items/123",
            "http://booth.pm/items/123",
            "javascript:alert(1)",
            "https://booth.pm:444/items/123",
            "https://booth.pm/items/123#fragment"
        ).forEach { assertFalse(it, BoothUrlValidator.isAllowed(it)) }
    }

    @Test fun handlesDnsHostCaseButRejectsMalformedHosts() {
        assertTrue(BoothUrlValidator.isAllowed("https://BOOTH.PM/items/123"))
        assertFalse(BoothUrlValidator.isAllowed("https://booth.pm./items/123"))
        assertTrue(BoothUrlValidator.isAllowed("https://booth.pm/items/123?ref=signal"))
    }

    @Test fun downloadAllowlistAcceptsBoothSubdomainsAndRejectsSuffixAttacks() {
        assertTrue(BoothUrlValidator.isAllowedDownload("https://downloads.booth.pm/file/1"))
        assertTrue(BoothUrlValidator.isAllowedDownload("https://booth.pm/file/1"))
        assertTrue(BoothUrlValidator.isAllowedDownload("https://s6.booth.pm/files/signed"))
        assertFalse(BoothUrlValidator.isAllowedDownload("https://cdn.booth.pm/file/1"))
        assertFalse(BoothUrlValidator.isAllowedDownload("https://s.booth.pm/file/1"))
        assertFalse(BoothUrlValidator.isAllowedDownload("https://s6.booth.pm.evil.test/file/1"))
        assertFalse(BoothUrlValidator.isAllowedDownload("https://booth.pm.evil.test/file/1"))
        assertFalse(BoothUrlValidator.isAllowedDownload("https://evilbooth.pm/file/1"))
        assertFalse(BoothUrlValidator.isAllowedDownload("http://downloads.booth.pm/file/1"))
        assertFalse(BoothUrlValidator.isAllowedDownload("https://downloads.booth.pm:444/file/1"))
    }

    @Test fun numberedCdnAndConfiguredDownloadHostsAreExactAndHttpsOnly() {
        val hosts = setOf("edge.booth.pm", "evil.test", "fakebooth.pm")
        for (host in listOf("cdn-s6.booth.pm", "CDN-S12.booth.pm", "edge.booth.pm")) {
            val url = "https://$host/file?x=1"
            assertTrue(url, BoothUrlValidator.isAllowedDownload(url, hosts))
            assertFalse(BoothUrlValidator.isAllowed(url))
            org.junit.Assert.assertNull(BoothNetworkPolicy.cookieForDownload(url, "session"))
        }
        for (url in listOf(
            "https://evil.test/a", "https://fakebooth.pm/a", "https://cdn-s.booth.pm/a",
            "https://cdn-s6.booth.pm.evil.test/a", "https://fake.edge.booth.pm/a",
            "https://edge.booth.pm:8443/a", "https://user@edge.booth.pm/a",
            "http://cdn-s6.booth.pm/file", "https://edge.booth.pm/a#fragment"
        )) assertFalse(url, BoothUrlValidator.isAllowedDownload(url, hosts))
    }

}
