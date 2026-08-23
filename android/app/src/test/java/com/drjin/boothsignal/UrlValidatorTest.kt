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

    @Test fun loginAllowlistDoesNotOpenArbitraryRedirects() {
        assertTrue(BoothUrlValidator.isAllowedLoginUrl("https://booth.pm/login"))
        assertTrue(BoothUrlValidator.isAllowedLoginUrl("https://accounts.booth.pm/login"))
        assertTrue(BoothUrlValidator.isAllowedLoginUrl("https://accounts.pixiv.net/login"))
        assertTrue(BoothUrlValidator.isAllowedLoginUrl("https://oauth.secure.pixiv.net/auth/token"))
        assertFalse(BoothUrlValidator.isAllowedLoginUrl("https://evil.example/login"))
        assertFalse(BoothUrlValidator.isAllowedLoginUrl("https://booth.pm.evil.example/login"))
        assertFalse(BoothUrlValidator.isAllowedLoginUrl("https://accounts.pixiv.net.evil.example/login"))
    }
}
